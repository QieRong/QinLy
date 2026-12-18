package com.qinly.music.playback

import com.qinly.music.data.LxSourceEntry
import com.qinly.music.data.LxSourceStore
import com.qinly.music.data.MusicSourceSelection
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LxAndSourcesV2Test {

    @Test fun builtinsDefaultOffAndCanBeDeletedWhileLxUsesDefaultChannelsOnly() {
        val empty = MusicSourceSelection()
        assertFalse(empty.hasAnyOnlineSource)
        assertTrue(empty.activeSearchSources.isEmpty())
        // 自带内置固定保留 A~D 四个默认通道；额外音源交由用户自行导入，不再自动解锁 E/F。
        assertEquals(4, empty.visibleBuiltins.size)
        assertEquals(listOf("A", "B", "C", "D"), empty.visibleBuiltins.map { it.displayCode })
        assertEquals(listOf("A", "B", "C", "D"), empty.visibleCatalogChannels.map { it.displayCode })
        assertTrue(empty.unlockedExtraChannels.isEmpty())
        assertEquals("E", MusicSourceSelection.QQ.displayCode)
        assertEquals("F", MusicSourceSelection.MIGU.displayCode)

        val enabledKuwo = empty.copy(enabledBuiltins = setOf(MusicSourceSelection.KUWO.id))
        assertTrue(enabledKuwo.hasAnyOnlineSource)
        assertEquals(listOf(MusicSourceSelection.KUWO), enabledKuwo.activeSearchSources)

        val allDeleted = empty.copy(
            deletedBuiltins = MusicSourceSelection.ALL_BUILTINS.map { it.id }.toSet(),
        )
        assertTrue(allDeleted.visibleBuiltins.isEmpty())
        assertFalse(allDeleted.hasAnyOnlineSource)

        val lx = LxSourceEntry(
            id = "lx:demo",
            name = "示例源",
            version = "1",
            platforms = listOf("wy", "tx", "kw", "kg", "mg"),
            qualities = mapOf("wy" to listOf("128k", "320k", "flac")),
        )
        val lxOnly = allDeleted.copy(lxSources = listOf(lx), activeLxSourceId = lx.id)
        assertTrue(lxOnly.hasAnyOnlineSource)
        assertTrue(lxOnly.unlockedExtraChannels.isEmpty())
        assertEquals(3, lxOnly.activeSearchSources.size)
        assertEquals(listOf("A", "B", "C"), lxOnly.activeSearchSources.map { it.displayCode })
        assertEquals(MusicSourceSelection.KUWO.id, lxOnly.selected?.id)
    }

    @Test fun lxScriptHeaderAndObfuscatedDetectionWorks() {
        val obfuscated = """
            /**
             * @name 示例源A
             * @version 1.2
             * @author test
             */
            const x = globalThis['\x6c\x78'];
        """.trimIndent()
        assertTrue(LxSourceStore.looksLikeLxScript(obfuscated))
        val header = LxSourceStore.parseHeader(obfuscated)
        assertEquals("示例源A", header.name)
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

    @Test fun nativeCatalogSignAndTrackNamespaceWork() {
        val sign = NativeCatalogs.qqSign("""{"comm":{"ct":"19"}}""".toByteArray(Charsets.UTF_8))
        assertTrue(sign.startsWith("zzc"))
        assertTrue(sign.length >= 25)
        assertEquals("孤勇者", NativeCatalogs.cleanHtml("<em>孤勇者</em> &amp; 伴奏").substringBefore(" &"))

        val qqId = MusicSourceSelection.QQ.trackId("0027oMO61wWi55")
        assertNotNull(qqId)
        assertEquals("0027oMO61wWi55", MusicSourceSelection.QQ.remoteTrackId(qqId!!))
        val fsId = MusicSourceSelection.FIVESING.trackId("43210|yc")
        assertNotNull(fsId)
        assertEquals("43210|yc", MusicSourceSelection.FIVESING.remoteTrackId(fsId!!))
    }
}
