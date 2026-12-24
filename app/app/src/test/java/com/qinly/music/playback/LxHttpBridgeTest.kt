package com.qinly.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

class LxHttpBridgeTest {

    private val publicDns: (String) -> Array<InetAddress> = {
        arrayOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
    }

    private data class RecordedCall(
        val url: String,
        val method: String,
        val headers: Map<String, String>,
        val body: String,
    )

    private class MockBridgeConnection(
        url: URL,
        private val code: Int,
        private val respBody: String = "",
        private val respHeaders: Map<String, List<String>> = emptyMap(),
        private val onRecord: (RecordedCall) -> Unit = {},
    ) : HttpURLConnection(url) {
        private val reqHeaders = linkedMapOf<String, String>()
        private val bodyOut = ByteArrayOutputStream()
        private var recorded = false

        override fun setRequestProperty(key: String?, value: String?) {
            if (key != null && value != null) reqHeaders[key] = value
            super.setRequestProperty(key, value)
        }

        override fun getOutputStream(): OutputStream = bodyOut

        override fun getResponseCode(): Int {
            if (!recorded) {
                recorded = true
                onRecord(RecordedCall(url.toExternalForm(), requestMethod, reqHeaders.toMap(), bodyOut.toString(Charsets.UTF_8.name())))
            }
            return code
        }

        override fun getResponseMessage(): String = if (code in 200..299) "OK" else "Redirect"
        override fun getHeaderFields(): MutableMap<String, MutableList<String>> =
            respHeaders.mapValues { it.value.toMutableList() }.toMutableMap()
        override fun getHeaderField(name: String?): String? =
            respHeaders.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
        override fun getInputStream(): InputStream = ByteArrayInputStream(respBody.toByteArray(Charsets.UTF_8))
        override fun getErrorStream(): InputStream = ByteArrayInputStream(respBody.toByteArray(Charsets.UTF_8))
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy(): Boolean = false
    }

    @Test
    fun followMaxZeroReturnsRaw3xxWithLocationHeader() {
        val calls = mutableListOf<RecordedCall>()
        val resp = LxHttpBridge.executeStructured(
            request = LxHttpRequest(
                url = "https://api.example.com/resolve",
                method = "GET",
                followMax = 0,
            ),
            dnsResolver = publicDns,
            open = { url ->
                MockBridgeConnection(
                    url = url,
                    code = 302,
                    respHeaders = mapOf("Location" to listOf("https://cdn.example.com/final.flac")),
                    onRecord = { calls += it },
                )
            },
        )
        assertNull(resp.error)
        assertEquals(302, resp.statusCode)
        assertEquals("https://cdn.example.com/final.flac", resp.headers["location"])
        assertEquals(1, calls.size)
    }

    @Test
    fun redirect302DowngradesPostToGetStripsCrossHostSensitiveHeadersWhile307PreservesMethodAndBody() {
        val calls302 = mutableListOf<RecordedCall>()
        val resp302 = LxHttpBridge.executeStructured(
            request = LxHttpRequest(
                url = "https://origin.example.com/step1",
                method = "POST",
                followMax = 3,
                headers = mapOf(
                    "Authorization" to "Bearer secret",
                    "Cookie" to "sid=1",
                    "Content-Type" to "application/json",
                    "X-Trace" to "keep-me",
                ),
                bodyBytes = """{"id":"1"}""".toByteArray(Charsets.UTF_8),
            ),
            dnsResolver = publicDns,
            open = { url ->
                if (url.host == "origin.example.com") {
                    MockBridgeConnection(
                        url = url,
                        code = 302,
                        respHeaders = mapOf("Location" to listOf("https://other.example.com/step2")),
                        onRecord = { calls302 += it },
                    )
                } else {
                    MockBridgeConnection(url = url, code = 200, respBody = "done", onRecord = { calls302 += it })
                }
            },
        )
        assertNull(resp302.error)
        assertEquals(200, resp302.statusCode)
        assertEquals("done", resp302.raw)
        assertEquals(2, calls302.size)
        assertEquals("POST", calls302[0].method)
        assertEquals("GET", calls302[1].method)
        assertEquals("", calls302[1].body)
        assertFalse(calls302[1].headers.keys.any { it.equals("Content-Type", ignoreCase = true) })
        assertFalse(calls302[1].headers.keys.any { it.equals("Authorization", ignoreCase = true) })
        assertFalse(calls302[1].headers.keys.any { it.equals("Cookie", ignoreCase = true) })
        assertEquals("keep-me", calls302[1].headers["X-Trace"])

        val calls307 = mutableListOf<RecordedCall>()
        val resp307 = LxHttpBridge.executeStructured(
            request = LxHttpRequest(
                url = "https://origin.example.com/post1",
                method = "POST",
                followMax = 3,
                headers = mapOf("Authorization" to "Bearer same-host", "Content-Type" to "application/json"),
                bodyBytes = """{"k":"v"}""".toByteArray(Charsets.UTF_8),
            ),
            dnsResolver = publicDns,
            open = { url ->
                if (url.path == "/post1") {
                    MockBridgeConnection(
                        url = url,
                        code = 307,
                        respHeaders = mapOf("Location" to listOf("/post2")),
                        onRecord = { calls307 += it },
                    )
                } else {
                    MockBridgeConnection(url = url, code = 200, respBody = "ok307", onRecord = { calls307 += it })
                }
            },
        )
        assertNull(resp307.error)
        assertEquals("ok307", resp307.raw)
        assertEquals("POST", calls307[1].method)
        assertEquals("""{"k":"v"}""", calls307[1].body)
        assertEquals("Bearer same-host", calls307[1].headers["Authorization"])
    }

    @Test
    fun blocksPrivateHostLiteralRedirectAndDnsRebindingWithoutOpeningSocket() {
        var opened = 0
        val literalBlocked = LxHttpBridge.executeStructured(
            request = LxHttpRequest(url = "http://127.0.0.1:9000/secret"),
            dnsResolver = publicDns,
            open = { url ->
                opened++
                MockBridgeConnection(url, 200)
            },
        )
        assertNotNull(literalBlocked.error)
        assertEquals(0, opened)

        val dnsBlocked = LxHttpBridge.executeStructured(
            request = LxHttpRequest(url = "https://evil.example.com/rebind"),
            dnsResolver = { arrayOf(InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 9))) },
            open = { url ->
                opened++
                MockBridgeConnection(url, 200)
            },
        )
        assertNotNull(dnsBlocked.error)
        assertEquals(0, opened)

        var secondHopOpened = false
        val redirectBlocked = LxHttpBridge.executeStructured(
            request = LxHttpRequest(url = "https://public.example.com/go", followMax = 3),
            dnsResolver = { host ->
                if (host == "internal.example.com") {
                    arrayOf(InetAddress.getByAddress(byteArrayOf(10, 0, 0, 1)))
                } else {
                    publicDns(host)
                }
            },
            open = { url ->
                if (url.host == "public.example.com") {
                    MockBridgeConnection(
                        url = url,
                        code = 302,
                        respHeaders = mapOf("Location" to listOf("https://internal.example.com/steal")),
                    )
                } else {
                    secondHopOpened = true
                    MockBridgeConnection(url, 200)
                }
            },
        )
        assertNotNull(redirectBlocked.error)
        assertFalse("重定向目标 DNS 解析到私网 IP 时绝不可建连", secondHopOpened)
    }

    @Test
    fun nativeTextAndProbeValidateEveryHopBeforeOpening() {
        val first = "https://catalog.example/one"
        val next = "https://other.example/two"
        var calls = 0
        val factory: (URL) -> HttpURLConnection = {
            calls++
            if (it.host == "catalog.example") MockBridgeConnection(
                it, 302, respHeaders = mapOf("Location" to listOf(next)),
            ) else MockBridgeConnection(it, 200, "reply")
        }
        val mixedDns: (String) -> Array<InetAddress> = { host ->
            if (host == "catalog.example") publicDns(host) else arrayOf(InetAddress.getLoopbackAddress())
        }
        assertNull(QinlyHttp.requestTextBlocking(first, emptyMap(), dnsResolver = mixedDns, open = factory))
        assertEquals(1, calls)
        assertNull(kotlinx.coroutines.runBlocking {
            DownloadMediaImporter.probeRemoteFile(first, "test", mixedDns, factory)
        })
        assertEquals(2, calls)
        assertEquals("reply", QinlyHttp.requestTextBlocking(first, emptyMap(), dnsResolver = publicDns, open = factory))
        assertEquals(4, calls)
        assertNull(QinlyHttp.requestTextBlocking(next, emptyMap(), maxBytes = 4, dnsResolver = publicDns, open = factory))
        assertEquals(5, calls)
    }

    @Test
    fun playbackGuardsRedirectsAndOfflineBeforeOpeningAndRetainsByteRange() {
        val calls = mutableListOf<RecordedCall>()
        val first = "https://catalog.example/start"
        val factory: (URL) -> HttpURLConnection = { url ->
            if (url.host == "catalog.example") MockBridgeConnection(
                url, 302, respHeaders = mapOf("Location" to listOf("https://other.example/end")),
            ) { calls.add(it) } else MockBridgeConnection(url, 206) { calls.add(it) }
        }
        val headers = mapOf("Authorization" to "test")
        var lookups = 0
        val disabled = runCatching {
            openPlaybackStream(first, 5, 4, headers, { false }, { lookups++; publicDns(it) }, factory)
        }
        assertTrue(disabled.exceptionOrNull() is java.io.IOException)
        assertTrue(calls.isEmpty() && lookups == 0)
        val blocked = runCatching {
            openPlaybackStream(first, 5, 4, headers, resolve = {
                if (it == "catalog.example") publicDns(it) else arrayOf(InetAddress.getLoopbackAddress())
            }, open = factory)
        }
        assertTrue(blocked.exceptionOrNull() is java.io.IOException)
        assertEquals(1, calls.size)
        val stream = openPlaybackStream(first, 5, 4, headers, resolve = publicDns, open = factory)
        assertFalse(stream.instanceFollowRedirects)
        assertEquals(3, calls.size)
        assertEquals("bytes=5-8", calls.last().headers["Range"])
        assertFalse(calls.last().headers.containsKey("Authorization"))
        stream.disconnect()
        val input = ByteArrayInputStream(byteArrayOf(0, 1, 2, 3))
        skipPlaybackPrefix(input, 2)
        assertEquals(2, input.read())
        assertTrue(runCatching { skipPlaybackPrefix(input, 2) }.exceptionOrNull() is java.io.EOFException)
    }
}
