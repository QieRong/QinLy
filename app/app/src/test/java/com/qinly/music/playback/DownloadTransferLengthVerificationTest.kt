package com.qinly.music.playback

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.nio.file.Files

/**
 * 覆盖下载落盘长度校验（Content-Length / Content-Range 一致性、断点续传、提前截断拒绝）
 * 与酷我 `/nf/` 占位直链拦截回落 128kmp3。
 */
class DownloadTransferLengthVerificationTest {

    private val publicDns: (String) -> Array<InetAddress> = {
        arrayOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
    }

    private class FakeHttpURLConnection(
        url: URL,
        private val status: Int,
        private val body: ByteArray,
        private val headers: Map<String, String> = emptyMap(),
        private val declaredContentLength: Long = body.size.toLong(),
    ) : HttpURLConnection(url) {

        val sentHeaders = linkedMapOf<String, String>()
        var disconnected = false

        override fun setRequestProperty(key: String?, value: String?) {
            if (key != null && value != null) sentHeaders[key] = value
            super.setRequestProperty(key, value)
        }

        override fun connect() = Unit
        override fun disconnect() {
            disconnected = true
        }
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = status
        override fun getContentLengthLong(): Long = declaredContentLength
        override fun getContentEncoding(): String? = headerIgnoreCase("Content-Encoding")
        override fun getHeaderField(name: String?): String? = name?.let(::headerIgnoreCase)
        override fun getInputStream(): InputStream = ByteArrayInputStream(body)

        private fun headerIgnoreCase(name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }

    @Test
    fun fullDownload_diskFileLengthEqualsContentLength() = runBlocking {
        val dir = Files.createTempDirectory("qinly-dl-full").toFile()
        try {
            val part = File(dir, "track-full.part")
            val payload = ByteArray(256 * 1024 + 321) { index -> (index * 31 + 7).toByte() }
            val result = DownloadTransfer.fetchResult(
                url = "https://cdn.example.invalid/mock/resource/track-full.mp3",
                part = part,
                userAgent = "QinlyTest/1.0",
                networkAllowed = { true },
                onProgress = {},
                dnsResolver = publicDns,
                open = { url ->
                    FakeHttpURLConnection(
                        url = url,
                        status = HttpURLConnection.HTTP_OK,
                        body = payload,
                        headers = mapOf("ETag" to "\"etag-full-sample\""),
                        declaredContentLength = payload.size.toLong(),
                    )
                },
            )
            assertTrue("完整下载应返回成功", result.ok)
            assertFalse(result.resumed)
            assertEquals(payload.size.toLong(), result.contentLength)
            assertEquals(payload.size.toLong(), result.writtenBytes)
            // 核心契约：落盘文件实际长度必须严格等于服务端声明的 Content-Length
            assertEquals(result.contentLength, part.length())
            assertArrayEquals(payload, part.readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun truncatedStream_rejectedWhenDiskLengthLessThanContentLength() = runBlocking {
        val dir = Files.createTempDirectory("qinly-dl-trunc").toFile()
        try {
            val part = File(dir, "track-trunc.part")
            val declaredTotal = 3_003_229L
            val truncatedBody = ByteArray(181_521) { (it % 251).toByte() }
            val result = DownloadTransfer.fetchResult(
                url = "https://cdn.example.invalid/mock/resource/track-trunc.mp3",
                part = part,
                userAgent = "QinlyTest/1.0",
                networkAllowed = { true },
                onProgress = {},
                dnsResolver = publicDns,
                open = { url ->
                    FakeHttpURLConnection(
                        url = url,
                        status = HttpURLConnection.HTTP_OK,
                        body = truncatedBody,
                        headers = mapOf("ETag" to "\"etag-trunc\""),
                        declaredContentLength = declaredTotal,
                    )
                },
            )
            assertFalse("响应提前截断时必须判定失败", result.ok)
            assertEquals(declaredTotal, result.contentLength)
            assertEquals(truncatedBody.size.toLong(), part.length())
            assertTrue("截断后的 .part 应保留以便后续断点续传", part.isFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun resume206_appendsRemainingBytesAndMatchesTotalContentLength() = runBlocking {
        val dir = Files.createTempDirectory("qinly-dl-resume").toFile()
        try {
            val part = File(dir, "track-resume.part")
            val fullPayload = ByteArray(180 * 1024 + 99) { (it * 13 + 3).toByte() }
            val splitAt = 64 * 1024
            val etag = "\"etag-resume-sample\""
            part.writeBytes(fullPayload.copyOfRange(0, splitAt))
            File(part.path + ".etag").writeText("$etag\n${fullPayload.size}")

            val remaining = fullPayload.copyOfRange(splitAt, fullPayload.size)
            var capturedConn: FakeHttpURLConnection? = null
            val result = DownloadTransfer.fetchResult(
                url = "https://cdn.example.invalid/new-sig/resource/track-resume.mp3",
                part = part,
                userAgent = "QinlyTest/1.0",
                networkAllowed = { true },
                onProgress = {},
                dnsResolver = publicDns,
                open = { url ->
                    FakeHttpURLConnection(
                        url = url,
                        status = HttpURLConnection.HTTP_PARTIAL,
                        body = remaining,
                        headers = mapOf(
                            "ETag" to " $etag ",
                            "Content-Range" to " bytes $splitAt-${fullPayload.size - 1}/${fullPayload.size} ",
                        ),
                        declaredContentLength = remaining.size.toLong(),
                    ).also { capturedConn = it }
                },
            )
            assertTrue("206 续传应成功", result.ok)
            assertTrue("应标记为断点续传", result.resumed)
            assertEquals("bytes=$splitAt-", capturedConn?.sentHeaders?.get("Range"))
            assertEquals(etag, capturedConn?.sentHeaders?.get("If-Range"))
            assertEquals(fullPayload.size.toLong(), result.contentLength)
            assertEquals(fullPayload.size.toLong(), part.length())
            assertArrayEquals(fullPayload, part.readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun resume206WithMismatchedChunkContentLength_fallsBackToFullDownload() = runBlocking {
        val dir = Files.createTempDirectory("qinly-dl-fallback").toFile()
        try {
            val part = File(dir, "track-fallback.part")
            val fullPayload = ByteArray(100 * 1024) { (it % 127).toByte() }
            val splitAt = 32 * 1024
            val etag = "\"etag-same\""
            part.writeBytes(fullPayload.copyOfRange(0, splitAt))
            File(part.path + ".etag").writeText("$etag\n${fullPayload.size}")

            var attempt = 0
            val result = DownloadTransfer.fetchResult(
                url = "https://cdn.example.invalid/mock/song.mp3",
                part = part,
                userAgent = "QinlyTest/1.0",
                networkAllowed = { true },
                onProgress = {},
                dnsResolver = publicDns,
                open = { url ->
                    attempt += 1
                    if (attempt == 1) {
                        // 模拟异常 206：声明范围 32K..100K-1，但 Content-Length 错误给出 1024
                        FakeHttpURLConnection(
                            url = url,
                            status = HttpURLConnection.HTTP_PARTIAL,
                            body = ByteArray(1024),
                            headers = mapOf(
                                "ETag" to etag,
                                "Content-Range" to "bytes $splitAt-${fullPayload.size - 1}/${fullPayload.size}",
                            ),
                            declaredContentLength = 1024L,
                        )
                    } else {
                        FakeHttpURLConnection(
                            url = url,
                            status = HttpURLConnection.HTTP_OK,
                            body = fullPayload,
                            headers = mapOf("ETag" to etag),
                            declaredContentLength = fullPayload.size.toLong(),
                        )
                    }
                },
            )
            assertEquals(2, attempt)
            assertTrue(result.ok)
            assertFalse(result.resumed)
            assertEquals(fullPayload.size.toLong(), part.length())
            assertArrayEquals(fullPayload, part.readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun kuwoResolveDownloadUrl_rejectsNfPlaceholderAndFallsBackTo128k() {
        val placeholderUrl = "https://cdn.example.invalid/hash/ts/nf/resource/placeholder.mp3"
        val realUrl = "https://cdn.example.invalid/hash/ts/resource/track-full.mp3"
        val normalNyUrl = "https://cdn.example.invalid/hash/ts/ny/resource/track-normal.mp3"
        val filenameWithNf = "https://cdn.example.invalid/hash/ts/resource/track-nf12345.mp3"

        assertTrue(KuwoSource.isPlaceholderAudioUrl(placeholderUrl))
        assertFalse(KuwoSource.isPlaceholderAudioUrl(realUrl))
        assertFalse(KuwoSource.isPlaceholderAudioUrl(normalNyUrl))
        assertFalse(KuwoSource.isPlaceholderAudioUrl(filenameWithNf))

        val requested = mutableListOf<String>()
        val resolved = KuwoSource.resolveDownloadUrl("351583919", Quality.HIGH) { br ->
            requested += br
            if (br == "320kmp3") """{"code":200,"msg":"success","url":"$placeholderUrl"}"""
            else """{"code":200,"msg":"success","url":"$realUrl"}"""
        }
        assertEquals(listOf("320kmp3", "128kmp3"), requested)
        assertEquals(realUrl, resolved)

        val bothPlaceholder = KuwoSource.resolveDownloadUrl("26445261", Quality.HIGH) {
            """{"code":200,"msg":"success","url":"$placeholderUrl"}"""
        }
        assertNull("320k 与 128k 均返回 /nf/ 占位直链时应返回 null", bothPlaceholder)
    }
}
