package com.qinly.music.playback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

class LxPageTest {
    private val ok = LxInitReport(true, listOf("kw"), actions = listOf("musicUrl"))

    @Test fun lateInitCannotReviveReleasedOrFailedPage() = runBlocking {
        val page = LxPage("a", "1", 1) { true }
        page.close()
        page.finish(ok)
        assertNull(page.ready)
        assertFalse(page.initialized.await().ok)
        val failed = LxPage("b", "1", 1) { true }
        failed.finish(LxInitReport(false))
        failed.finish(ok)
        assertNull(failed.ready)
        assertFalse(failed.initialized.await().ok)
    }

    @Test fun replacingPageClosesOnlyItsOwnCallsAndHttpHandles() = runBlocking {
        val first = LxPage("a", "1", 2) { true }
        val next = LxPage("a", "1", 2) { true }
        val pending = CompletableDeferred<String?>()
        first.pendingCalls["c_1"] = pending
        val oldHttp = FakeHttp()
        val newHttp = FakeHttp()
        first.activeHttp["r_1"] = oldHttp
        next.activeHttp["r_1"] = newHttp
        first.finish(ok)
        assertFalse(first.isCurrent(next, 2))
        first.close()
        assertTrue(pending.isCompleted)
        assertNull(pending.await())
        assertTrue(oldHttp.closed)
        assertTrue(first.activeHttp.isEmpty())
        assertFalse(newHttp.closed)
        assertEquals(newHttp, next.activeHttp["r_1"])
    }

    @Test fun offlineOrReleaseInvalidatesReadyPageBeforeDelayedCallback() {
        var online = true
        val page = LxPage("a", "1", 3) { online }
        page.finish(ok)
        assertEquals(ok, page.ready)
        assertTrue(page.isCurrent(page, 3))
        assertFalse(page.isCurrent(page, 4))
        online = false
        assertFalse(page.isCurrent(page, 3))
    }

    @Test fun initTimeoutAndSupportedTiersKeepImportedSourceDefaults() {
        assertEquals(8_000L, LxJsEngine.initTimeoutMs("lx:custom"))
        val tiers = listOf("128k", "192k", "320k", "flac", "flac24bit")
        assertEquals(tiers.reversed(), LxJsEngine.lxQualityCandidates(Quality.LOSSLESS, tiers))
        assertEquals(listOf("128k"), LxJsEngine.lxQualityCandidates(Quality.NORMAL, tiers))
    }

    @Test fun nonAsciiHeadersFromThirdPartyScriptsAreSanitizedForHttpUrlConnection() {
        assertEquals("User-Agent", LxJsEngine.sanitizeHeaderName(" User-Agent:\r\n "))
        assertEquals("LX-Music-Mobile/", LxJsEngine.sanitizeHeaderValue("LX-Music-Mobile/自定义脚本"))
        assertEquals("application/json", LxJsEngine.sanitizeHeaderValue(" application/json\r\n"))
        assertEquals("", LxJsEngine.sanitizeHeaderValue("纯中文头"))
    }

    private class FakeHttp : HttpURLConnection(URL("https://example.invalid/")) {
        var closed = false
        override fun connect() = error("Unexpected network access")
        override fun usingProxy() = false
        override fun disconnect() { closed = true }
    }
}
