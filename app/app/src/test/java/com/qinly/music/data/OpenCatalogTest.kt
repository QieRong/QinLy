package com.qinly.music.data

import com.qinly.music.i18n.EnStrings
import com.qinly.music.i18n.EsStrings
import com.qinly.music.i18n.JaStrings
import com.qinly.music.i18n.KoStrings
import com.qinly.music.i18n.ZhHantStrings
import com.qinly.music.i18n.ZhStrings
import com.qinly.music.i18n.catalogSourceLabel
import com.qinly.music.i18n.sourceManagerExtras
import com.qinly.music.i18n.sourceOptionLabel
import com.qinly.music.playback.OnlineMusicSources
import com.qinly.music.playback.OpenCatalogParsers
import com.qinly.music.playback.OpenCatalogRegistry
import com.qinly.music.playback.Quality
import com.qinly.music.ui.screens.filterSourceOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCatalogTest {

    @Test
    fun openSourcesDefaultOffShareTenQuotaAndSkipReservedNames() {
        val fresh = MusicSourceSelection()
        assertEquals(2, fresh.visibleOpenSources.size)
        assertEquals(listOf("open:g", "open:h"), fresh.visibleOpenSources.map { it.id })
        assertTrue(fresh.activeSearchSources.isEmpty())
        assertFalse(fresh.hasAnyOnlineSource)
        assertTrue(fresh.openSourceOptions.all { !it.enabled })
        assertEquals(0, fresh.enabledSourceCount)
        assertEquals(0, fresh.userScriptCount)
        assertTrue(fresh.acceptsScript("user_script_1"))
        // D2：开放扩展 G/H 与自带/脚本/自定义 v1 共用 10 个独立启用名额。
        val enabledG = fresh.changeOptionWithQuota(OpenCatalogCatalog.OPEN_G.id, enabled = true, select = false)
        assertFalse(enabledG.quotaBlocked)
        assertEquals(1, enabledG.selection.enabledSourceCount)
        val enabledGH = enabledG.selection.changeOptionWithQuota(
            OpenCatalogCatalog.OPEN_H.id,
            enabled = true,
            select = false,
        )
        assertFalse(enabledGH.quotaBlocked)
        assertEquals(2, enabledGH.selection.enabledSourceCount)
        val eight = List(8) {
            MusicSourceConfig("oq$it", "配额 $it", "https://oq$it.example.com", "/s", "/p", null, null)
        }
        val extra = MusicSourceConfig("oq_extra", "超额", "https://oq-extra.example.com", "/s", "/p", null, null)
        val full = MusicSourceSelection(
            configs = eight + extra,
            enabledBuiltins = setOf(OpenCatalogCatalog.OPEN_G.id, OpenCatalogCatalog.OPEN_H.id),
            disabledUnlockedBuiltins = setOf(extra.id),
        )
        assertEquals(10, full.enabledSourceCount)
        val blocked = full.changeOptionWithQuota(extra.id, enabled = true, select = false)
        assertTrue(blocked.quotaBlocked)
        assertEquals(10, blocked.selection.enabledSourceCount)
        // 停用开放扩展释放名额后可启用新项。
        val released = full.changeOptionWithQuota(OpenCatalogCatalog.OPEN_G.id, enabled = false, select = false)
        assertFalse(released.quotaBlocked)
        assertEquals(9, released.selection.enabledSourceCount)
        val nowAllowed = released.selection.changeOptionWithQuota(extra.id, enabled = true, select = false)
        assertFalse(nowAllowed.quotaBlocked)
        assertEquals(10, nowAllowed.selection.enabledSourceCount)

        // 无名导入源依次取 E -> F -> I，自动避开保留位 G/H
        val usedE = MusicSourceSelection(
            configs = listOf(
                MusicSourceConfig("c1", "音源 E", "https://example.com", "/s", "/p", null, null),
                MusicSourceConfig("c2", "音源 F", "https://example.org", "/s", "/p", null, null),
            ),
        )
        assertEquals("音源 I", usedE.nextSourceName())
    }

    @Test
    fun enableDisableDeleteRestoreAndChannelCapabilities() {
        val init = MusicSourceSelection()
        val enabledG = init.changeOption(OpenCatalogCatalog.OPEN_G.id, enabled = true, select = false)
        assertTrue(enabledG.isBuiltinEnabled(OpenCatalogCatalog.OPEN_G.id))
        assertTrue(enabledG.activeSearchSources.any { it.id == OpenCatalogCatalog.OPEN_G.id })
        assertTrue(OnlineMusicSources.canResolveChannel(enabledG, OpenCatalogCatalog.OPEN_G))
        assertFalse(OnlineMusicSources.canResolveChannel(enabledG, OpenCatalogCatalog.OPEN_H))
        assertEquals(listOf(Quality.NORMAL, Quality.HIGH), OnlineMusicSources.supportedQualitiesFor(enabledG, OpenCatalogCatalog.OPEN_G))
        assertEquals(listOf(Quality.NORMAL, Quality.HIGH, Quality.LOSSLESS), OnlineMusicSources.supportedQualitiesFor(enabledG, OpenCatalogCatalog.OPEN_H))

        // 关闭后立即不可取链，且不会污染 disabledUnlockedBuiltins
        val disabledG = enabledG.changeOption(OpenCatalogCatalog.OPEN_G.id, enabled = false, select = false)
        assertFalse(disabledG.isBuiltinEnabled(OpenCatalogCatalog.OPEN_G.id))
        assertFalse(OnlineMusicSources.canResolveChannel(disabledG, OpenCatalogCatalog.OPEN_G))
        assertTrue(disabledG.disabledUnlockedBuiltins.isEmpty())
        assertEquals(0, disabledG.enabledSourceCount)

        // 删除后从可见与活跃列表隐藏，清空 deletedBuiltins 即恢复默认关闭态
        val deleted = enabledG.copy(
            enabledBuiltins = enabledG.enabledBuiltins - OpenCatalogCatalog.OPEN_G.id,
            deletedBuiltins = setOf(OpenCatalogCatalog.OPEN_G.id),
        )
        assertEquals(listOf(OpenCatalogCatalog.OPEN_H.id), deleted.visibleOpenSources.map { it.id })
        val restored = deleted.copy(deletedBuiltins = emptySet())
        assertEquals(2, restored.visibleOpenSources.size)
        assertFalse(restored.isBuiltinEnabled(OpenCatalogCatalog.OPEN_G.id))
    }

    @Test
    fun parsersDecodeOpenGAndOpenHAndEnforceRefererAndZeroBrandLeak() {
        val gJson = """
            {
              "data": [
                {
                  "id": "O6bw9pR",
                  "title": "Piano Fala",
                  "duration": 76,
                  "genre": "Classical",
                  "is_streamable": true,
                  "user": { "name": "wn6" },
                  "artwork": { "480x480": "https://cdn.example.net/art.jpg" }
                },
                {
                  "id": "blocked1",
                  "title": "Not Streamable",
                  "duration": 100,
                  "is_streamable": false,
                  "user": { "name": "x" }
                }
              ]
            }
        """.trimIndent()
        val gPage = OpenCatalogParsers.parseOpenGSearch(gJson, "piano", 0, 20)
        assertNotNull(gPage)
        assertEquals(1, gPage!!.tracks.size)
        assertEquals("Piano Fala", gPage.tracks[0].title)
        assertEquals("wn6", gPage.tracks[0].artist)
        assertEquals("1:16", gPage.tracks[0].duration)
        assertEquals("https://cdn.example.net/art.jpg", gPage.tracks[0].artworkUrl)
        val gRemote = OpenCatalogCatalog.OPEN_G.remoteTrackId(gPage.tracks[0].id)
        assertEquals("O6bw9pR", gRemote)
        assertEquals(
            "https://api.audius.co/v1/tracks/O6bw9pR/stream?app_name=Qinly",
            OpenCatalogParsers.buildOpenGStreamUrl(gRemote!!),
        )
        assertNull(OpenCatalogParsers.buildOpenGStreamUrl("../bad"))

        val hJson = """
            [
              {
                "upload_id": 71611,
                "upload_name": "Warm December Breeze",
                "user_name": "speck",
                "files": [
                  {
                    "download_url": "https://ccmixter.org/content/speck/breeze.mp3",
                    "file_format_info": { "ps": "3:45" }
                  },
                  {
                    "download_url": "https://ccmixter.org/content/speck/breeze.flac",
                    "file_format_info": { "ps": "3:45" }
                  }
                ]
              }
            ]
        """.trimIndent()
        val hPage = OpenCatalogParsers.parseOpenHSearch(hJson, "breeze", 0, 20)
        assertNotNull(hPage)
        assertEquals(1, hPage!!.tracks.size)
        assertEquals("Warm December Breeze", hPage.tracks[0].title)
        assertEquals("3:45", hPage.tracks[0].duration)
        assertEquals(
            "https://ccmixter.org/content/speck/breeze.mp3",
            OpenCatalogParsers.resolveOpenHStreamFromJson(hJson, Quality.HIGH),
        )
        assertEquals(
            "https://ccmixter.org/content/speck/breeze.flac",
            OpenCatalogParsers.resolveOpenHStreamFromJson(hJson, Quality.LOSSLESS),
        )

        // Referer 仅注入到 ccmixter.org 主机
        assertEquals(
            mapOf("Referer" to "https://ccmixter.org/"),
            OpenCatalogRegistry.streamHeadersFor("https://ccmixter.org/content/speck/breeze.mp3"),
        )
        assertTrue(OpenCatalogRegistry.streamHeadersFor("https://api.audius.co/v1/tracks/O6bw9pR/stream").isEmpty())

        // 下载通道排序不外泄公开扩展源真实域名
        val enabledH = MusicSourceSelection(enabledBuiltins = setOf(OpenCatalogCatalog.OPEN_H.id))
        val choices = OnlineMusicSources.orderDownloadChannels(enabledH, hPage.tracks[0])
        assertEquals(1, choices.size)
        assertNull(choices[0].host)

        // 六语种文案与筛选均不暴露真实平台名或域名
        val forbidden = listOf("audius", "ccmixter", "jamendo", "wikimedia", "freemusicarchive")
        val locales = listOf(ZhStrings, ZhHantStrings, EnStrings, JaStrings, KoStrings, EsStrings)
        val openOpts = MusicSourceSelection().openSourceOptions
        locales.forEach { strings ->
            val ex = strings.sourceManagerExtras
            assertTrue(ex.openExtensionsHeading.isNotBlank())
            assertTrue(ex.openExtensionDetail.isNotBlank())
            val labels = openOpts.map { strings.sourceOptionLabel(it) } +
                OpenCatalogCatalog.ALL_OPEN_SOURCES.map { strings.catalogSourceLabel(it) }
            val joined = (labels + listOf(ex.openExtensionsHeading, ex.openExtensionDetail)).joinToString(" ").lowercase()
            forbidden.forEach { word -> assertFalse("Forbidden token $word leaked", joined.contains(word)) }
        }
        // 搜真实域名不能命中匿名扩展源
        assertTrue(filterSourceOptions(openOpts, "audius") { ZhStrings.sourceOptionLabel(it) }.isEmpty())
        assertTrue(filterSourceOptions(openOpts, "ccmixter") { ZhStrings.sourceOptionLabel(it) }.isEmpty())
        assertEquals(1, filterSourceOptions(openOpts, "G") { ZhStrings.sourceOptionLabel(it) }.size)
    }
}
