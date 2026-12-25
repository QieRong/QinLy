package com.qinly.music.data

import com.qinly.music.i18n.EnStrings
import com.qinly.music.i18n.EsStrings
import com.qinly.music.i18n.JaStrings
import com.qinly.music.i18n.KoStrings
import com.qinly.music.i18n.ZhHantStrings
import com.qinly.music.i18n.ZhStrings
import com.qinly.music.i18n.sourceManagerExtras
import com.qinly.music.i18n.sourceOptionLabel
import com.qinly.music.playback.MusicFreeJsEngine
import com.qinly.music.playback.Quality
import com.qinly.music.playback.canSourceDownload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicFreePluginTest {

    @Test
    fun presetPluginsAreEmptyInPublicBuildAndLabelsAreBrandFreeAcrossSixLocales() {
        assertTrue(PresetMusicFreePlugin.entries.isEmpty())

        // 公开版默认无内置预置插件，初始 0 启用名额
        val fresh = MusicSourceSelection()
        assertEquals(0, fresh.enabledSourceCount)
        assertTrue(fresh.visibleMusicFreePlugins.isEmpty())
        assertTrue(fresh.musicFreeSourceOptions.isEmpty())

        val samplePlugin = MusicFreePluginEntry(
            id = MusicFreeStore.stableId("https://example.com/demo.js", "示例插件"),
            name = "示例插件",
            sourceUrl = "https://example.com/demo.js",
        )
        val withCustom = MusicSourceSelection(mfPlugins = listOf(samplePlugin))
        assertEquals(1, withCustom.visibleMusicFreePlugins.size)
        assertEquals(1, withCustom.musicFreeSourceOptions.size)
        assertTrue(withCustom.musicFreeSourceOptions.none { it.enabled })

        // 六语种标签绝不出现任何商业平台实名
        val forbiddenBrands = listOf(
            "网易云", "网易", "酷我", "酷狗", "QQ音乐", "QQ", "咪咕", "汽水",
            "哔哩哔哩", "bilibili", "5sing", "千千", "猫耳", "audiomack",
            "Spotify", "Apple Music", "NetEase", "Kuwo", "Kugou", "Migu", "Qishui",
        )
        val locales = listOf(ZhStrings, ZhHantStrings, EnStrings, JaStrings, KoStrings, EsStrings)
        for (strings in locales) {
            val labels = listOf(strings.sourceManagerExtras.presetPluginLabel("P01")) +
                withCustom.musicFreeSourceOptions.map { strings.sourceOptionLabel(it) }
            for (label in labels) {
                assertTrue(label.isNotBlank())
                for (brand in forbiddenBrands) {
                    assertFalse("标签泄露商业实名 '$brand': $label", label.contains(brand, ignoreCase = true))
                }
            }
        }
    }

    @Test
    fun parseCollectionJsonEncodesChineseSpacesDedupesAndFiltersInvalidLinks() {
        val raw = """
            {"plugins":[
              {"name":"中文 插件","url":"https://example.com/音乐 目录/插件.js","version":"1.2.3"},
              {"name":"重复项","url":"https://EXAMPLE.com/音乐 目录/插件.js","version":"9.9"},
              {"name":"非 HTTP","url":"ftp://example.com/x.js"},
              {"name":"空链接","url":"   "},
              {"name":"带认证","url":"https://user:pass@example.com/x.js"},
              {"name":"带片段","url":"https://example.com/x.js#frag"},
              {"name":"无主机","url":"https:///only-path.js"},
              {"name":"","url":"https://example.com/fallback-name.js?download=1"},
              {"name":"JSON 文件","url":"https://example.com/config.json"},
              123,
              {"name":"缺链接"}
            ]}
        """.trimIndent()
        val parsed = MusicFreeStore.parseCollectionJson(raw)
        assertNotNull(parsed)
        val items = parsed!!
        assertEquals(3, items.size)
        val first = items[0]
        assertEquals("中文 插件", first.name)
        assertEquals("1.2.3", first.version)
        assertEquals(
            "https://example.com/%E9%9F%B3%E4%B9%90%20%E7%9B%AE%E5%BD%95/%E6%8F%92%E4%BB%B6.js",
            first.url,
        )
        assertNotNull(MusicSourceConfig.httpOrHttpsUri(first.url))
        assertEquals(first.url, MusicFreeStore.encodeRemoteUrl(first.url))
        assertEquals(1, items.count { it.url.equals(first.url, ignoreCase = true) })
        assertTrue(items.any { it.url.startsWith("https://example.com/fallback-name.js") && it.name == "fallback-name" })
        assertTrue(items.any { it.name == "JSON 文件" && it.url == "https://example.com/config.json" })

        // BOM 兼容与非法合集格式
        val bom = "\uFEFF" + """{"plugins":[{"name":"BOM","url":"https://example.com/bom.js"}]}"""
        assertEquals(listOf("BOM"), MusicFreeStore.parseCollectionJson(bom)?.map { it.name })
        assertNull(MusicFreeStore.parseCollectionJson("not json"))
        assertNull(MusicFreeStore.parseCollectionJson("[]"))
        assertNull(MusicFreeStore.parseCollectionJson("""{"plugins":"bad"}"""))
        assertNull(MusicFreeStore.parseCollectionJson("""{"plugins":[]}"""))
        assertNull(MusicFreeStore.parseCollectionJson("""{"plugins":[{"url":"ftp://example.com/a.js"}]}"""))

        // 合集容器本身不占 10 个启用名额，导入插件全部默认关闭
        val mergedOnce = MusicFreeSourceOps.mergeCollectionItems(emptyList(), items, "https://example.com/list.json")
        val state = MusicSourceSelection(mfPlugins = mergedOnce.first)
        assertEquals(0, state.enabledSourceCount)
        assertTrue(state.musicFreeSourceOptions.none { it.enabled })
        assertEquals(3, state.musicFreeSourceOptions.size)
        val mergedIds = mergedOnce.first.map { it.id }.toSet()
        assertEquals(3, state.musicFreeSourceOptions.count { it.key in mergedIds })
    }

    @Test
    fun mergeCollectionItemsReportsImportedUpdatedDuplicatesAndKeepsNewOff() {
        val firstItem = MusicFreeCollectionItem(name = "扩展一", url = "https://example.com/plugin-one.js", version = "1.0")
        val newItem = MusicFreeCollectionItem("本地新增", "https://example.com/new-plugin.js", "0.1")
        val dupNew = newItem.copy(name = "重复")

        val (first, s1) = MusicFreeSourceOps.mergeCollectionItems(
            existing = emptyList(),
            items = listOf(firstItem, newItem, dupNew),
            collectionUrl = "https://example.com/collection.json",
            nowMs = 1000L,
        )
        assertEquals(2, first.size)
        assertEquals(2, s1.imported)
        assertEquals(0, s1.updated)
        assertEquals(1, s1.skippedDuplicate)
        assertEquals(3, s1.totalInManifest)

        val firstEntry = first.single { it.sourceUrl == firstItem.url }
        assertEquals("扩展一", firstEntry.name)
        assertEquals("https://example.com/collection.json", firstEntry.collectionUrl)
        assertEquals("1.0", firstEntry.version)
        assertEquals(1000L, firstEntry.updatedAt)

        val customEntry = first.single { it.sourceUrl == newItem.url }
        assertTrue(customEntry.id.startsWith("mf:"))
        assertEquals(MusicFreeStore.stableId(newItem.url, newItem.name), customEntry.id)
        assertEquals("本地新增", customEntry.name)
        assertEquals("0.1", customEntry.version)
        assertNull(customEntry.sha256)
        assertEquals(1000L, customEntry.updatedAt)

        val state = MusicSourceSelection(mfPlugins = first)
        assertEquals(0, state.enabledSourceCount)
        assertTrue(state.musicFreeSourceOptions.none { it.enabled })

        // 二次合并：既有项算更新，清单内重复才算跳过；保留作者、摘要与合集来源
        val existing = first.map { if (it.id == customEntry.id) it.copy(author = "原作者") else it }
        val (second, s2) = MusicFreeSourceOps.mergeCollectionItems(
            existing = existing,
            items = listOf(firstItem.copy(version = "2.0"), newItem.copy(version = "0.2"), newItem.copy(version = "0.3")),
            collectionUrl = null,
            nowMs = 2000L,
        )
        assertEquals(2, second.size)
        assertEquals(0, s2.imported)
        assertEquals(2, s2.updated)
        assertEquals(1, s2.skippedDuplicate)
        assertEquals(3, s2.totalInManifest)
        val updatedFirst = second.single { it.id == firstEntry.id }
        assertEquals("2.0", updatedFirst.version)
        assertEquals(2000L, updatedFirst.updatedAt)
        assertEquals("https://example.com/collection.json", updatedFirst.collectionUrl)
        val updatedCustom = second.single { it.id == customEntry.id }
        assertEquals("0.2", updatedCustom.version)
        assertEquals("原作者", updatedCustom.author)
        assertEquals(2000L, updatedCustom.updatedAt)

        // 更新已启用插件保留原开关状态
        val enabledState = state.copy(enabledBuiltins = setOf(customEntry.id))
        assertEquals(1, enabledState.enabledSourceCount)
        val afterUpdate = enabledState.copy(mfPlugins = second)
        assertEquals(setOf(customEntry.id), afterUpdate.enabledSourceKeys)
        assertEquals(1, afterUpdate.enabledSourceCount)
        assertTrue(afterUpdate.musicFreeSourceOptions.single { it.key == customEntry.id }.enabled)
    }

    @Test
    fun looksLikeMusicFreeScriptDistinguishesJsonLxCommonJsAndObfuscatedExports() {
        val musicFree = """
            /* @name Demo */
            function search(query, page, type) { return { data: [], isEnd: true }; }
            function getMediaSource(item, quality) { return { url: "https://example.com/a.mp3" }; }
            module.exports = { platform: "demo", search: search, getMediaSource: getMediaSource };
        """.trimIndent()
        assertTrue(MusicFreeStore.looksLikeMusicFreeScript(musicFree))
        assertTrue(MusicFreeStore.looksLikeMusicFreeScript("exports.search = function(){}; exports.platform = 'demo';"))
        val obfuscated = "var _0x1=['getMediaSource','url'];Object.defineProperty(exports,'__esModule',{value:!0});" +
            "function _0x2(a,b){return _0x1[0];}exports.default={platform:'x',search:_0x2,getMediaSource:_0x2};"
        assertTrue(MusicFreeStore.looksLikeMusicFreeScript(obfuscated))
        assertTrue(MusicFreeStore.looksLikeMusicFreeScript("\uFEFF  \n" + musicFree))

        // JSON 对象/数组不是脚本
        assertFalse(MusicFreeStore.looksLikeMusicFreeScript("""{"plugins":[{"url":"https://example.com/a.js"}]}"""))
        assertFalse(MusicFreeStore.looksLikeMusicFreeScript("""[{"url":"https://example.com/a.js"}]"""))
        assertFalse(MusicFreeStore.looksLikeMusicFreeScript("\uFEFF [1,2,3]"))

        // 洛雪脚本必须被区分，即使文本中夹带 CommonJS/API 关键词也不误判
        val lxScript = """
            /**
             * @name 测试洛雪源
             * @version 1.0.0
             */
            const { EVENT_NAMES } = globalThis.lx;
            const actions = ['musicUrl'];
            window.lx.on(EVENT_NAMES.request, () => 'https://example.com/a.mp3');
        """.trimIndent()
        assertTrue(LxSourceStore.looksLikeLxScript(lxScript))
        assertFalse(MusicFreeStore.looksLikeMusicFreeScript(lxScript))
        val lxWithMarkers = lxScript + "\n// module.exports exports.search platform getMediaSource"
        assertTrue(LxSourceStore.looksLikeLxScript(lxWithMarkers))
        assertFalse(MusicFreeStore.looksLikeMusicFreeScript(lxWithMarkers))

        // 缺 CommonJS、缺插件 API、空白与 NUL 均拒绝
        assertFalse(MusicFreeStore.looksLikeMusicFreeScript("function search(){} var platform='x'; function getMediaSource(){}"))
        assertFalse(MusicFreeStore.looksLikeMusicFreeScript("module.exports = { hello: 'world' };"))
        assertFalse(MusicFreeStore.looksLikeMusicFreeScript(""))
        assertFalse(MusicFreeStore.looksLikeMusicFreeScript("   \n\t "))
        assertFalse(MusicFreeStore.looksLikeMusicFreeScript("module.exports = { getMediaSource(){} }\u0000"))

        // 1 MiB 上限：恰好等于上限兼容，超过 1 字节拒绝
        val marker = "module.exports={platform:'x',search:function(){},getMediaSource:function(){}};"
        val exact = marker + " ".repeat(MusicFreeStore.MAX_PLUGIN_BYTES - marker.length)
        assertEquals(MusicFreeStore.MAX_PLUGIN_BYTES, exact.length)
        assertTrue(MusicFreeStore.looksLikeMusicFreeScript(exact))
        assertFalse(MusicFreeStore.looksLikeMusicFreeScript(exact + " "))
    }

    @Test
    fun musicFreeJsEngineParsesSearchMediaLyricInitAndQualityOrder() {
        val pluginId = "mf:abcdef0123456789"
        val searchJson = """
            {
              "data": [
                {"id":"remote 1","title":"晴天","artist":"周杰伦","album":"叶惠美","duration":269,"artwork":"https://img.example.com/a.jpg"},
                {"id":"remote2","title":"七里香","artist":"周杰伦","album":"七里香","duration":299000,"artwork":"http://img.example.com/b.jpg"},
                {"id":"bad-artwork","title":"夜曲","artist":"周杰伦","album":"萧邦","duration":226,"artwork":"ftp://img.example.com/c.jpg"},
                {"id":"missing-title","artist":"周杰伦","duration":180},
                {"title":"缺 ID","artist":"周杰伦","duration":180}
              ],
              "isEnd": false
            }
        """.trimIndent()
        val page = MusicFreeJsEngine.parseSearchResponse(pluginId, searchJson, currentPage = 0)
        assertNotNull(page)
        assertEquals(3, page!!.tracks.size)
        val firstTrack = page.tracks[0]
        assertEquals("晴天", firstTrack.title)
        assertEquals("周杰伦", firstTrack.artist)
        assertEquals("叶惠美", firstTrack.album)
        assertEquals(269_000L, firstTrack.durationMs)
        assertEquals("4:29", firstTrack.duration)
        assertEquals("https://img.example.com/a.jpg", firstTrack.artworkUrl)
        assertTrue(firstTrack.downloadable)
        assertEquals(TrackSource.Imported, firstTrack.source)
        assertEquals(pluginId, MusicFreeStore.parseTrackId(firstTrack.id)?.first)
        assertEquals("remote 1", MusicFreeStore.parseTrackId(firstTrack.id)?.second)
        assertEquals(299_000L, page.tracks[1].durationMs)
        assertEquals("4:59", page.tracks[1].duration)
        assertEquals("http://img.example.com/b.jpg", page.tracks[1].artworkUrl)
        assertNull(page.tracks[2].artworkUrl)
        assertEquals(1, page.nextPage)

        val ended = MusicFreeJsEngine.parseSearchResponse(pluginId, """{"data":[{"id":"1","title":"A"}],"isEnd":true}""", 2)
        assertNotNull(ended)
        assertNull(ended!!.nextPage)
        assertEquals("", ended.tracks.single().artist)
        assertEquals(0L, ended.tracks.single().durationMs)
        val empty = MusicFreeJsEngine.parseSearchResponse(pluginId, """{"data":[]}""", 3)
        assertNotNull(empty)
        assertTrue(empty!!.tracks.isEmpty())
        assertNull(empty.nextPage)
        val badPlugin = MusicFreeJsEngine.parseSearchResponse("bad-plugin-id", """{"data":[{"id":"1","title":"A"}]}""", 0)
        assertNotNull(badPlugin)
        assertTrue(badPlugin!!.tracks.isEmpty())
        assertNull(badPlugin.nextPage)
        assertNull(MusicFreeJsEngine.parseSearchResponse(pluginId, "not json", 0))
        assertNull(MusicFreeJsEngine.parseSearchResponse(pluginId, """{"data":{}}""", 0))

        // 媒体解析：白名单头缓存 + 忽略 Cookie + 拦截私网/非法链接
        val mediaUrl = "https://cdn.example.com/media/a.mp3"
        val mediaJson = BackupJson.stringify(
            linkedMapOf(
                "url" to mediaUrl,
                "headers" to linkedMapOf(
                    "Referer" to "https://music.example.com/",
                    "User-Agent" to "QinlyTest/1.0",
                    "Origin" to "https://music.example.com",
                    "Cookie" to "session=secret",
                    "Authorization" to "Bearer secret",
                    "X-Unknown" to "ignored",
                ),
            ),
            pretty = false,
        )
        assertEquals(mediaUrl, MusicFreeJsEngine.parseMediaResponse(mediaJson))
        assertEquals(
            mapOf(
                "Referer" to "https://music.example.com/",
                "User-Agent" to "QinlyTest/1.0",
                "Origin" to "https://music.example.com",
            ),
            MusicFreeJsEngine.headersForMediaUrl(mediaUrl),
        )
        assertFalse(
            MusicFreeJsEngine.headersForMediaUrl(mediaUrl).keys.any {
                it.equals("Cookie", ignoreCase = true) || it.equals("Authorization", ignoreCase = true)
            },
        )
        val cookieOnlyUrl = "https://cdn.example.com/media/cookie-only.mp3"
        assertEquals(
            cookieOnlyUrl,
            MusicFreeJsEngine.parseMediaResponse("""{"url":"$cookieOnlyUrl","headers":{"Cookie":"a=b"}}"""),
        )
        assertTrue(MusicFreeJsEngine.headersForMediaUrl(cookieOnlyUrl).isEmpty())

        val blockedUrls = listOf(
            "http://127.0.0.1/a.mp3",
            "http://10.0.0.1/a.mp3",
            "http://192.168.1.10/a.mp3",
            "http://localhost/a.mp3",
            "http://[::1]/a.mp3",
            "ftp://cdn.example.com/a.mp3",
            "https://user:pass@cdn.example.com/a.mp3",
        )
        for (blocked in blockedUrls) {
            assertNull("应拦截不安全媒体地址: $blocked", MusicFreeJsEngine.parseMediaResponse("""{"url":"$blocked"}"""))
            assertTrue(MusicFreeJsEngine.headersForMediaUrl(blocked).isEmpty())
        }
        assertNull(MusicFreeJsEngine.parseMediaResponse("""{"url":"   "}"""))
        assertNull(MusicFreeJsEngine.parseMediaResponse("""{}"""))
        assertNull(MusicFreeJsEngine.parseMediaResponse("broken"))
        val plainUrl = "https://cdn.example.com/media/plain.mp3"
        assertEquals(plainUrl, MusicFreeJsEngine.parseMediaResponse("""{"url":"$plainUrl"}"""))
        val sanitizedUrl = "https://cdn.example.com/media/sanitized.mp3"
        assertEquals(
            sanitizedUrl,
            MusicFreeJsEngine.parseMediaResponse(
                """{"url":"$sanitizedUrl","headers":{"Referer":"https://ok.example.com/\nX","Cookie":"a=b"}}""",
            ),
        )
        assertEquals(mapOf("Referer" to "https://ok.example.com/X"), MusicFreeJsEngine.headersForMediaUrl(sanitizedUrl))

        // 歌词解析
        assertEquals(
            "[00:01.00]晴天",
            MusicFreeJsEngine.parseLyricResponse("""{"rawLRC":"  [00:01.00]晴天  ","translation":"译"}"""),
        )
        assertEquals(
            "译文",
            MusicFreeJsEngine.parseLyricResponse("""{"rawLRC":"   ","translation":" 译文 "}"""),
        )
        assertNull(MusicFreeJsEngine.parseLyricResponse("""{"rawLRC":"","translation":" "}"""))
        assertNull(MusicFreeJsEngine.parseLyricResponse("""{}"""))
        assertNull(MusicFreeJsEngine.parseLyricResponse("bad json"))

        // 初始化报告解析
        val okReport = MusicFreeJsEngine.parseInitReport(
            """{"ok":true,"platform":"P01","version":"1.2","canSearch":true,"canGetMedia":true}""",
        )
        assertTrue(okReport.ok)
        assertEquals("P01", okReport.platform)
        assertEquals("1.2", okReport.version)
        assertTrue(okReport.canSearch && okReport.canGetMedia)
        assertNull(okReport.error)
        val partial = MusicFreeJsEngine.parseInitReport(
            """{"ok":true,"canSearch":true,"canGetMedia":false,"error":"no_media"}""",
        )
        assertFalse(partial.ok)
        assertTrue(partial.canSearch)
        assertFalse(partial.canGetMedia)
        assertEquals("no_media", partial.error)
        val invalid = MusicFreeJsEngine.parseInitReport("not json")
        assertFalse(invalid.ok)
        assertEquals("invalid_init", invalid.error)
        val blankError = MusicFreeJsEngine.parseInitReport("""{"ok":false,"error":"   "}""")
        assertFalse(blankError.ok)
        assertNull(blankError.error)

        // 音质回退顺序
        assertEquals(listOf("super", "high", "standard", "low"), MusicFreeJsEngine.qualityOrder(Quality.LOSSLESS))
        assertEquals(listOf("high", "standard", "low"), MusicFreeJsEngine.qualityOrder(Quality.HIGH))
        assertEquals(listOf("standard", "low", "high"), MusicFreeJsEngine.qualityOrder(Quality.NORMAL))
        assertEquals(listOf("low", "standard"), MusicFreeJsEngine.qualityOrder(Quality.LOW))
    }

    @Test
    fun extensionPluginsShareTenQuotaDisableReleaseDeleteRestoreAndCanDownload() {
        val plugins = List(14) { idx ->
            val url = "https://example.com/plugin-$idx.js"
            MusicFreePluginEntry(
                id = MusicFreeStore.stableId(url, "插件 $idx"),
                name = "插件 $idx",
                sourceUrl = url,
            )
        }
        val fresh = MusicSourceSelection(mfPlugins = plugins)
        assertEquals(0, fresh.enabledSourceCount)

        // 启用 10 个扩展插件占满共享名额
        var state = fresh
        plugins.take(10).forEachIndexed { index, plugin ->
            val result = state.changeOptionWithQuota(plugin.id, enabled = true, select = false)
            assertFalse(result.quotaBlocked)
            state = result.selection
            assertEquals(index + 1, state.enabledSourceCount)
            assertTrue(state.isBuiltinEnabled(plugin.id))
            assertTrue(state.enabledSourceKeys.contains(plugin.id))
            assertTrue(state.activeSearchSources.any { it.id == plugin.id })
            assertTrue(state.searchableSourceOptions.any { it.key == plugin.id })
        }
        assertEquals(10, state.enabledSourceCount)

        // 第 11 个扩展插件被拒且不暗换已有启用项
        val snapshot = state
        val eleventh = plugins[10]
        val blocked = state.changeOptionWithQuota(eleventh.id, enabled = true, select = false)
        assertTrue(blocked.quotaBlocked)
        assertSame(snapshot, blocked.selection)
        assertFalse(state.isBuiltinEnabled(eleventh.id))
        assertEquals(snapshot.enabledSourceKeys, blocked.selection.enabledSourceKeys)

        // 停用释放名额，随后可启用第 11 项
        val disabled = state.changeOptionWithQuota(plugins[0].id, enabled = false, select = false)
        assertFalse(disabled.quotaBlocked)
        assertEquals(9, disabled.selection.enabledSourceCount)
        assertFalse(disabled.selection.isBuiltinEnabled(plugins[0].id))
        val nowAllowed = disabled.selection.changeOptionWithQuota(eleventh.id, enabled = true, select = false)
        assertFalse(nowAllowed.quotaBlocked)
        assertEquals(10, nowAllowed.selection.enabledSourceCount)
        assertTrue(nowAllowed.selection.isBuiltinEnabled(eleventh.id))

        // 与开放扩展、兼容脚本、自定义 v1 混合时同样共用 10 个名额
        val customs = List(5) { idx ->
            MusicSourceConfig("custom_mix_$idx", "自导混合 $idx", "https://mix$idx.example.com", "/s", "/p", "/d", null)
        }
        val script = LxSourceEntry("lx:mix", "混合脚本", platforms = listOf("kw"))
        val mixedBase = MusicSourceSelection(
            configs = customs,
            disabledUnlockedBuiltins = customs.map { it.id }.toSet(),
            lxSources = listOf(script),
            mfPlugins = listOf(plugins[11], plugins[12], plugins[13]),
        )
        val mixedKeys = listOf(
            OpenCatalogCatalog.OPEN_G.id,
            OpenCatalogCatalog.OPEN_H.id,
            script.id,
            customs[0].id,
            customs[1].id,
            customs[2].id,
            customs[3].id,
            customs[4].id,
            plugins[11].id,
        )
        var mixed = mixedBase
        mixedKeys.forEach { key ->
            val result = mixed.changeOptionWithQuota(key, enabled = true, select = false)
            assertFalse("混合启用不应被拒: $key", result.quotaBlocked)
            mixed = result.selection
        }
        assertEquals(9, mixed.enabledSourceCount)
        val tenth = mixed.changeOptionWithQuota(plugins[12].id, enabled = true, select = false)
        assertFalse(tenth.quotaBlocked)
        assertEquals(10, tenth.selection.enabledSourceCount)
        val mixedBlocked = tenth.selection.changeOptionWithQuota(plugins[13].id, enabled = true, select = false)
        assertTrue(mixedBlocked.quotaBlocked)
        assertEquals(10, mixedBlocked.selection.enabledSourceCount)

        // 删除启用项：移除并释放名额
        val target = plugins[0]
        val deletedState = snapshot.copy(
            mfPlugins = snapshot.mfPlugins.filterNot { it.id == target.id },
            enabledBuiltins = snapshot.enabledBuiltins - target.id,
            selectedId = snapshot.selectedId.takeUnless { it == target.id },
        )
        assertEquals(9, deletedState.enabledSourceCount)
        assertFalse(deletedState.visibleMusicFreePlugins.any { it.id == target.id })
        assertEquals(13, deletedState.musicFreeSourceOptions.size)
        assertFalse(deletedState.isBuiltinEnabled(target.id))

        // canSourceDownload 仅对已启用且未删除的扩展插件放行
        val p01 = plugins[0]
        val cfg = p01.toSourceConfig()
        assertTrue(cfg.id.startsWith("mf:"))
        assertTrue(cfg.isMusicFreePlugin)
        assertEquals("plugin.qinly.local", p01.copy(sourceUrl = null).toSourceConfig().displayHost)
        assertFalse(canSourceDownload(fresh, cfg))
        assertFalse(canSourceDownload(fresh, null))
        assertTrue(canSourceDownload(snapshot, cfg))
        assertFalse(canSourceDownload(deletedState, cfg))
        assertTrue(canSourceDownload(nowAllowed.selection, plugins[10].toSourceConfig()))
        assertTrue(canSourceDownload(nowAllowed.selection, plugins[1].toSourceConfig()))
    }
}
