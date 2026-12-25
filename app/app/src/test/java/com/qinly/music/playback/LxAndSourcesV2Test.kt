package com.qinly.music.playback

import com.qinly.music.data.LxSourceEntry
import com.qinly.music.data.LxSourceStore
import com.qinly.music.data.MusicSourceConfig
import com.qinly.music.data.MusicSourceSelection
import com.qinly.music.data.OpenCatalogCatalog
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.data.enabledSourceCount
import com.qinly.music.data.enabledSourceKeys
import com.qinly.music.data.searchableSourceOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LxAndSourcesV2Test {

    @Test fun publicBuildStartsWithZeroBuiltinsAndLxNeverImplicitlyOpensCatalogs() {
        val empty = MusicSourceSelection()
        assertFalse(empty.hasAnyOnlineSource)
        assertTrue(empty.activeSearchSources.isEmpty())
        assertTrue(empty.visibleBuiltins.isEmpty())
        assertTrue(empty.visibleCatalogChannels.isEmpty())
        assertTrue(empty.unlockedExtraChannels.isEmpty())
        assertEquals("E", MusicSourceSelection.QQ.displayCode)
        assertEquals("F", MusicSourceSelection.MIGU.displayCode)

        val lx = LxSourceEntry(
            id = "lx:demo",
            name = "示例脚本",
            version = "1",
            platforms = listOf("wy", "tx", "kw", "kg", "mg"),
            qualities = mapOf("wy" to listOf("128k", "320k", "flac")),
        )
        val lxOnly = empty.copy(
            lxSources = listOf(lx),
            activeLxSourceId = lx.id,
            enabledBuiltins = setOf(lx.id),
        )
        assertFalse(lxOnly.hasAnyOnlineSource)
        assertTrue(lxOnly.unlockedExtraChannels.isEmpty())
        assertTrue(lxOnly.activeSearchSources.isEmpty())
        assertNull(lxOnly.selected)
        assertTrue(lxOnly.searchableSourceOptions.isEmpty())
        assertEquals(setOf(lx.id), lxOnly.enabledSourceKeys)
        assertEquals(1, lxOnly.enabledSourceCount)

        // 显式开启开放扩展或自定义曲库后才进入搜索源，脚本仍只占 1 个名额
        val custom = MusicSourceConfig(
            id = "demo-v1",
            name = "示例曲库",
            origin = "https://music.example.com",
            searchPath = "/search",
            playPath = "/play",
            downloadPath = "/download",
            recordingPath = null,
        )
        val explicit = empty.copy(
            configs = listOf(custom),
            lxSources = listOf(lx),
            activeLxSourceId = lx.id,
            enabledBuiltins = setOf(lx.id, OpenCatalogCatalog.OPEN_G.id),
        )
        assertTrue(explicit.hasAnyOnlineSource)
        assertEquals(listOf(custom, OpenCatalogCatalog.OPEN_G), explicit.activeSearchSources)
        assertEquals(custom.id, explicit.selected?.id)
        assertEquals(3, explicit.enabledSourceCount)
    }

    @Test fun lxScriptHeaderAndObfuscatedDetectionWorks() {
        val obfuscated = """
            /**
             * @name 示例脚本
             * @version 1.2
             * @author test
             */
            const x = globalThis['\x6c\x78'];
        """.trimIndent()
        assertTrue(LxSourceStore.looksLikeLxScript(obfuscated))
        val header = LxSourceStore.parseHeader(obfuscated)
        assertEquals("示例脚本", header.name)
        assertEquals("1.2", header.version)
        assertEquals("test", header.author)

        assertFalse(LxSourceStore.looksLikeLxScript("""{"version":1,"id":"a"}"""))
    }

    @Test fun lxInitReportAndQualityCandidatesWork() {
        val report = LxJsEngine.buildInitReport(
            status = true,
            sources = linkedMapOf(
                "wy" to (listOf("musicUrl") to listOf("128k", "320k", "flac")),
                "tx" to (listOf("musicUrl", "lyric") to listOf("128k", "320k")),
                "unsupported" to (listOf("otherAction") to emptyList()),
            ),
        )
        assertTrue(report.ok)
        assertEquals(listOf("wy", "tx"), report.platforms)
        assertEquals(listOf("flac", "320k", "128k"), LxJsEngine.lxQualityCandidates(Quality.LOSSLESS, report.qualities["wy"].orEmpty()))
        assertEquals(listOf("320k", "128k"), LxJsEngine.lxQualityCandidates(Quality.HIGH, report.qualities["tx"].orEmpty()))
    }

    @Test fun buildMusicInfoCoversAllPlatformKeyFields() {
        val track = Track("source:id:0:abc", "七里香", "周杰伦", "七里香", "4:59", durationMs = 299_000L, source = TrackSource.Imported)
        val kg = LxJsEngine.buildMusicInfoFields("kg", "HASH123", track)
        assertEquals("HASH123", kg["hash"])
        assertEquals("04:59", kg["interval"])
        val mg = LxJsEngine.buildMusicInfoFields("mg", "60054701934", track)
        assertEquals("60054701934", mg["copyrightId"])
        val tx = LxJsEngine.buildMusicInfoFields("tx", "0027oMO61wWi55", track)
        assertEquals("0027oMO61wWi55", tx["songmid"])
    }

    @Test fun nativeCatalogHtmlCleanAndTrackNamespaceWork() {
        assertEquals("孤勇者", NativeCatalogs.cleanHtml("<em>孤勇者</em> &amp; 伴奏").substringBefore(" &"))

        val qqId = MusicSourceSelection.QQ.trackId("0027oMO61wWi55")
        assertNotNull(qqId)
        assertEquals("0027oMO61wWi55", MusicSourceSelection.QQ.remoteTrackId(qqId!!))
        val fsId = MusicSourceSelection.FIVESING.trackId("43210|yc")
        assertNotNull(fsId)
        assertEquals("43210|yc", MusicSourceSelection.FIVESING.remoteTrackId(fsId!!))
    }
}
