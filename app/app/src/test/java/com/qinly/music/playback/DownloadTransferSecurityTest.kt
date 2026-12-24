package com.qinly.music.playback

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import kotlin.io.path.createTempDirectory

class DownloadTransferSecurityTest {

    private val publicDns: (String) -> Array<InetAddress> = {
        arrayOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
    }

    private class FakeHttpConnection(
        url: URL,
        private val code: Int,
        private val body: ByteArray = ByteArray(0),
        private val headers: Map<String, String> = emptyMap(),
        private val delayPerReadMs: Long = 0L,
        private val reportLength: Long = body.size.toLong(),
    ) : HttpURLConnection(url) {
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = code
        override fun getContentLengthLong(): Long = reportLength
        override fun getHeaderField(name: String?): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

        override fun getInputStream(): InputStream {
            if (delayPerReadMs <= 0L) return ByteArrayInputStream(body)
            return object : InputStream() {
                private var offset = 0
                override fun read(): Int = if (offset >= body.size) -1 else body[offset++].toInt() and 0xFF
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (offset >= body.size) return -1
                    Thread.sleep(delayPerReadMs)
                    val n = minOf(len, 16, body.size - offset)
                    System.arraycopy(body, offset, b, off, n)
                    offset += n
                    return n
                }
            }
        }
    }

    @Test
    fun qinlyHttpValidatesSchemeAndBlocksPrivateHosts() {
        assertNull(QinlyHttp.validateUrl("https://example.com/api", allowHttp = false, allowPrivateHosts = false))
        assertNull(QinlyHttp.validateUrl("https://fc2.com/video", allowHttp = false, allowPrivateHosts = false))
        assertNull(QinlyHttp.validateUrl("https://fdroid.org/repo", allowHttp = false, allowPrivateHosts = false))
        assertEquals(HttpErrorKind.RedirectBlocked, QinlyHttp.validateUrl("http://example.com/api", allowHttp = false, allowPrivateHosts = false))
        assertEquals(HttpErrorKind.PrivateHostBlocked, QinlyHttp.validateUrl("https://127.0.0.1/api", allowHttp = true, allowPrivateHosts = false))
        assertEquals(HttpErrorKind.PrivateHostBlocked, QinlyHttp.validateUrl("http://192.168.1.1/a.mp3", allowHttp = true, allowPrivateHosts = false))
        assertEquals(HttpErrorKind.PrivateHostBlocked, QinlyHttp.validateUrl("http://localhost:8080/a", allowHttp = true, allowPrivateHosts = false))
        assertEquals(HttpErrorKind.PrivateHostBlocked, QinlyHttp.validateUrl("http://[::ffff:127.0.0.1]/a", allowHttp = true, allowPrivateHosts = false))
        assertEquals(HttpErrorKind.PrivateHostBlocked, QinlyHttp.validateUrl("http://[::ffff:10.0.0.1]/a", allowHttp = true, allowPrivateHosts = false))
        assertEquals(HttpErrorKind.PrivateHostBlocked, QinlyHttp.validateUrl("http://[::ffff:c0a8:101]/a", allowHttp = true, allowPrivateHosts = false))
        assertEquals(HttpErrorKind.PrivateHostBlocked, QinlyHttp.validateUrl("http://[fc00::1]/a", allowHttp = true, allowPrivateHosts = false))
        assertNull(QinlyHttp.validateUrl("http://127.0.0.1/a.mp3", allowHttp = true, allowPrivateHosts = true))
        // 建连前 DNS 解析到私网 IP 必须拦截
        val dnsPrivate = QinlyHttp.resolveAndValidateHost(
            host = "rebind.example.com",
            allowPrivateHosts = false,
            dnsResolver = { arrayOf(InetAddress.getByAddress(byteArrayOf(10, 0, 0, 5))) },
        )
        assertEquals(HttpErrorKind.PrivateHostBlocked, dnsPrivate)
    }

    @Test
    fun circuitBreakerOpensAfterThresholdAndRecoversAfterCooldown() {
        var now = 1_000L
        val breaker = HostCircuitBreaker(failureThreshold = 3, cooldownMs = 5_000L, clock = { now })
        val host = "api.test.example"
        assertTrue(breaker.allow(host))
        breaker.recordFailure(host)
        breaker.recordFailure(host)
        assertTrue(breaker.allow(host))
        breaker.recordFailure(host)
        assertFalse(breaker.allow(host))
        now += 4_999L
        assertFalse(breaker.allow(host))
        now += 2L
        assertTrue(breaker.allow(host))
        breaker.recordSuccess(host)
        assertTrue(breaker.allow(host))
    }

    @Test
    fun fetchResultRejectsUnknownLengthStreamExceedingMaxBytes() = runBlocking {
        val dir = createTempDirectory("qinly-dl-limit").toFile()
        try {
            val part = File(dir, "big.part")
            val res = DownloadTransfer.fetchResult(
                url = "https://cdn.example.com/big.mp3",
                part = part,
                maxBytes = 100L,
                allowPrivateHosts = false,
                dnsResolver = publicDns,
                open = { url -> FakeHttpConnection(url, 200, ByteArray(256) { 0x55 }, reportLength = -1L) },
            )
            assertFalse(res.ok)
            assertEquals(TransferFailure.TooLarge, res.failure)
            assertFalse(part.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun fetchResultBlocksRedirectToPrivateNetworkAndEnforcesMaxHops() = runBlocking {
        val dir = createTempDirectory("qinly-dl-redir").toFile()
        try {
            val part = File(dir, "redir.part")
            val blocked = DownloadTransfer.fetchResult(
                url = "https://cdn.example.com/start.mp3",
                part = part,
                allowPrivateHosts = false,
                dnsResolver = publicDns,
                open = { url ->
                    FakeHttpConnection(url, 302, headers = mapOf("Location" to "http://127.0.0.1/secret.mp3"))
                },
            )
            assertFalse(blocked.ok)
            assertEquals(TransferFailure.InvalidRedirect, blocked.failure)

            val loop = DownloadTransfer.fetchResult(
                url = "https://cdn.example.com/loop0",
                part = part,
                maxRedirects = 2,
                allowPrivateHosts = false,
                dnsResolver = publicDns,
                open = { url ->
                    FakeHttpConnection(url, 302, headers = mapOf("Location" to "https://cdn.example.com/next"))
                },
            )
            assertFalse(loop.ok)
            assertEquals(TransferFailure.InvalidRedirect, loop.failure)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun fetchResultEnforcesTotalDurationTimeout() = runBlocking {
        val dir = createTempDirectory("qinly-dl-timeout").toFile()
        try {
            val part = File(dir, "slow.part")
            val res = DownloadTransfer.fetchResult(
                url = "https://cdn.example.com/slow.mp3",
                part = part,
                maxDurationMs = 25L,
                allowPrivateHosts = false,
                dnsResolver = publicDns,
                open = { url -> FakeHttpConnection(url, 200, ByteArray(128), delayPerReadMs = 20L) },
            )
            assertFalse(res.ok)
            assertEquals(TransferFailure.Timeout, res.failure)
            assertNotNull(Downloader.mapTransferError(res, lengthMismatch = false, networkAllowed = true))
            assertEquals(Downloader.DOWNLOAD_TIMEOUT, Downloader.mapTransferError(res, lengthMismatch = false, networkAllowed = true))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun customOpenFactoryStillBlocksPrivateHostsAndRedirectsByDefault() = runBlocking {
        val dir = createTempDirectory("qinly-dl-custom-open").toFile()
        try {
            val part = File(dir, "private.part")
            var opened = false
            val directPrivate = DownloadTransfer.fetchResult(
                url = "http://127.0.0.1:8080/internal.mp3",
                part = part,
                open = { url ->
                    opened = true
                    FakeHttpConnection(url, 200, ByteArray(16))
                },
            )
            assertFalse("自定义连接工厂下默认仍须拦截环回地址", directPrivate.ok)
            assertEquals(TransferFailure.InvalidRedirect, directPrivate.failure)
            assertFalse("拦截私网时不应建立连接", opened)

            val redirectPrivate = DownloadTransfer.fetchResult(
                url = "https://cdn.example.com/start.mp3",
                part = part,
                dnsResolver = publicDns,
                open = { url ->
                    FakeHttpConnection(url, 302, headers = mapOf("Location" to "http://192.168.1.2/leak.mp3"))
                },
            )
            assertFalse("自定义连接工厂下默认仍须拦截重定向至私网", redirectPrivate.ok)
            assertEquals(TransferFailure.InvalidRedirect, redirectPrivate.failure)

            var dnsOpened = false
            val dnsPrivate = DownloadTransfer.fetchResult(
                url = "https://rebind.example.com/file.mp3",
                part = part,
                dnsResolver = { arrayOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) },
                open = { url ->
                    dnsOpened = true
                    FakeHttpConnection(url, 200, ByteArray(16))
                },
            )
            assertFalse("DNS 解析到环回地址必须被拦截", dnsPrivate.ok)
            assertEquals(TransferFailure.InvalidRedirect, dnsPrivate.failure)
            assertFalse("DNS 私网拦截前绝不可打开连接", dnsOpened)
        } finally {
            dir.deleteRecursively()
        }
    }
}
