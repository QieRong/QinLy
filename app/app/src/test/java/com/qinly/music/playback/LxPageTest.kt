package com.qinly.music.playback

import com.qinly.music.data.PresetResolver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

    @Test fun presetBudgetsAndSupportedTiersKeepImportedSourceDefaults() {
        assertEquals(8_000L, LxJsEngine.initTimeoutMs("lx:custom"))
        val tiers = listOf("128k", "192k", "320k", "flac", "flac24bit")
        assertEquals(tiers.reversed(), LxJsEngine.lxQualityCandidates(Quality.LOSSLESS, tiers))
        assertEquals(listOf("128k"), LxJsEngine.lxQualityCandidates(Quality.NORMAL, tiers))
    }

    @Test fun nonAsciiHeadersFromThirdPartyScriptsAreSanitizedForHttpUrlConnection() {
        assertEquals("User-Agent", LxJsEngine.sanitizeHeaderName(" User-Agent:\r\n "))
        assertEquals("LX-Music-Mobile/", LxJsEngine.sanitizeHeaderValue("LX-Music-Mobile/示例中文源"))
        assertEquals("application/json", LxJsEngine.sanitizeHeaderValue(" application/json\r\n"))
        assertEquals("", LxJsEngine.sanitizeHeaderValue("纯中文头"))
    }

    @Test fun rendererGoneEndsInitWaitersPendingCallsAndOnlyOwnHttp() = runBlocking {
        val lifecycle = LxRendererLifecycle<String>()
        val page = LxPage("a", "1", 1) { true }
        val slot = lifecycle.activate(page, "wv-a")
        val call = CompletableDeferred<String?>()
        page.pendingCalls["c_1"] = call
        val http = FakeHttp()
        page.activeHttp["r_1"] = http
        val offlineJob = Job()
        page.offlineJob = offlineJob

        val destroyed = mutableListOf<Any>()
        assertTrue(lifecycle.onRendererGone(slot, didCrash = true) { destroyed += it.view })
        assertTrue(page.closed)
        assertEquals(listOf<Any>("wv-a"), destroyed)
        assertTrue(call.isCompleted)
        assertNull(call.await())
        assertTrue(http.closed)
        assertTrue(page.activeHttp.isEmpty())
        assertTrue(offlineJob.isCancelled)
        assertNull(lifecycle.activePage())
        assertNull(lifecycle.activeView())
        assertFalse(lifecycle.isCurrent(page, 1))

        val crashReport = withTimeout(500L) { page.initialized.await() }
        assertFalse(crashReport.ok)
        assertEquals(LX_RENDERER_CRASHED, crashReport.error)

        val reclaimed = LxPage("a", "1", 1) { true }
        val reclaimedSlot = lifecycle.activate(reclaimed, "wv-b")
        val reclaimedDestroyed = mutableListOf<Any>()
        assertTrue(lifecycle.onRendererGone(reclaimedSlot, didCrash = false) { reclaimedDestroyed += it.view })
        val reclaimedReport = withTimeout(500L) { reclaimed.initialized.await() }
        assertFalse(reclaimedReport.ok)
        assertEquals(LX_RENDERER_RECLAIMED, reclaimedReport.error)
        assertTrue(reclaimed.closed)
        assertEquals(listOf<Any>("wv-b"), reclaimedDestroyed)

        val warm = LxPage("warm", "1", 1) { true }
        warm.finish(ok)
        val warmSlot = lifecycle.activate(warm, "wv-c")
        val warmDestroyed = mutableListOf<Any>()
        assertTrue(lifecycle.onRendererGone(warmSlot, didCrash = false) { warmDestroyed += it.view })
        assertNull(warm.ready)
        assertNull(lifecycle.activePage())
        assertFalse(lifecycle.isCurrent(warm, 1))
        assertEquals(listOf<Any>("wv-c"), warmDestroyed)
    }

    @Test fun repeatedAndStaleRendererGoneNeverClearsRebuiltPage() = runBlocking {
        val lifecycle = LxRendererLifecycle<String>()
        val stalePage = LxPage("older", "0", 0) { true }
        val staleSlot = lifecycle.activate(stalePage, "wv-0")
        val first = LxPage("a", "1", 1) { true }
        val firstSlot = lifecycle.activate(first, "wv-1")
        val destroyed = mutableListOf<Any>()
        assertTrue(lifecycle.onRendererGone(firstSlot, didCrash = true) { destroyed += it.view })
        assertEquals(listOf<Any>("wv-1"), destroyed)

        val rebuilt = LxPage("a", "1", 1) { true }
        val rebuiltSlot = lifecycle.activate(rebuilt, "wv-2")
        val rebuiltCall = CompletableDeferred<String?>()
        rebuilt.pendingCalls["c_9"] = rebuiltCall
        val rebuiltHttp = FakeHttp()
        rebuilt.activeHttp["r_9"] = rebuiltHttp
        rebuilt.finish(ok)
        assertTrue(lifecycle.isCurrent(rebuilt, 1))
        assertTrue(lifecycle.isCurrent(rebuiltSlot.page, 1))
        assertFalse(lifecycle.isCurrent(rebuilt, 2))
        assertFalse(lifecycle.isCurrent(first, 1))
        assertEquals("wv-2", lifecycle.activeViewFor(rebuilt, 1))
        assertNull(lifecycle.activeViewFor(rebuilt, 2))
        assertNull(lifecycle.activeViewFor(first, 1))

        // 重复回调与共享渲染进程下旧槽位晚到，都只清理自身且不二次销毁
        assertFalse(lifecycle.onRendererGone(firstSlot, didCrash = true) { destroyed += it.view })
        assertFalse(lifecycle.onRendererGone(staleSlot, didCrash = false) { destroyed += it.view })
        assertEquals(listOf<Any>("wv-1", "wv-0"), destroyed)
        assertTrue(lifecycle.activeSlot() === rebuiltSlot)
        assertTrue(lifecycle.activePage() === rebuilt)
        assertEquals("wv-2", lifecycle.activeViewFor(rebuilt, 1))
        assertFalse(rebuilt.closed)
        assertTrue(rebuiltCall === rebuilt.pendingCalls["c_9"])
        assertFalse(rebuiltCall.isCompleted)
        assertFalse(rebuiltHttp.closed)
        assertTrue(stalePage.closed)

        // 旧页迟到初始化与旧回调不能复活或影响新页
        first.finish(ok)
        assertNull(first.ready)
        assertEquals(ok, rebuilt.ready)
        assertFalse(first.isCurrent(lifecycle.activePage(), 1))

        val destroyedRebuilt = mutableListOf<Any>()
        assertTrue(lifecycle.onRendererGone(rebuiltSlot, didCrash = false) { destroyedRebuilt += it.view })
        assertTrue(rebuilt.closed)
        assertTrue(rebuiltCall.isCompleted)
        assertNull(rebuiltCall.await())
        assertTrue(rebuiltHttp.closed)
        assertNull(lifecycle.activePage())
        assertEquals(listOf<Any>("wv-2"), destroyedRebuilt)
    }

    @Test fun lateRendererCallbackAfterNormalReleaseDoesNotTouchRebuiltPage() {
        val lifecycle = LxRendererLifecycle<String>()
        val old = LxPage("a", "1", 1) { true }
        val oldSlot = lifecycle.activate(old, "wv-old")
        old.finish(ok)
        val detached = requireNotNull(lifecycle.detachActive())
        assertTrue(detached === oldSlot)
        assertNull(lifecycle.detachActive())
        detached.page.close()
        assertTrue(detached.markDestroyed())
        assertFalse(detached.markDestroyed())
        assertTrue(old.closed)

        val next = LxPage("a", "1", 1) { true }
        val nextSlot = lifecycle.activate(next, "wv-new")
        next.finish(ok)
        val destroyed = mutableListOf<Any>()
        assertFalse(lifecycle.onRendererGone(oldSlot, didCrash = true) { destroyed += it.view })
        assertTrue(destroyed.isEmpty())
        assertTrue(lifecycle.activeSlot() === nextSlot)
        assertTrue(lifecycle.activePage() === next)
        assertEquals("wv-new", lifecycle.activeViewFor(next, 1))
        assertNull(lifecycle.activeViewFor(old, 1))
        assertFalse(next.closed)
        assertEquals(ok, next.ready)
        assertFalse(lifecycle.isCurrent(old, 1))
        assertTrue(lifecycle.isCurrent(next, 1))
    }

    private class FakeHttp : HttpURLConnection(URL("https://example.invalid/")) {
        var closed = false
        override fun connect() = error("Unexpected network access")
        override fun usingProxy() = false
        override fun disconnect() { closed = true }
    }
}
