package com.qinly.music.data

import com.qinly.music.i18n.*
import com.qinly.music.playback.KuwoSource
import com.qinly.music.playback.OnlineMusicSources
import com.qinly.music.ui.components.VersionHistoryData
import com.qinly.music.ui.components.sourceButtonFits
import com.qinly.music.ui.screens.SourceFilterMode
import com.qinly.music.ui.screens.countUserImportedSources
import com.qinly.music.ui.screens.filterSourceOptions
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class SourceOptionTest {
    private val catalog = MusicSourceConfig("test", "晴天", "https://example.invalid", "/q", "/p", null, null)
    private val script = LxSourceEntry("lx:test", "晴天", platforms = listOf("kw"))
    private val locales = listOf(ZhStrings, ZhHantStrings, JaStrings, KoStrings, EnStrings, EsStrings)

    private fun cfg(
        id: String,
        name: String = id,
        origin: String = "https://${id.replace('_', '-')}.example.invalid",
    ) = MusicSourceConfig(id, name, origin, "/search", "/play", "/download", null)

    private fun customScript(
        id: String,
        name: String = id,
        platforms: List<String> = listOf("kw"),
    ) = LxSourceEntry(id = id, name = name, platforms = platforms)

    @Test fun importsAreUnlimitedAndUpdatesPreserveExistingSwitches() {
        // 批量 105 个 v1 JSON 全部成功导入，超过旧 10/24 上限也不再出现 Full
        var configs = emptyList<MusicSourceConfig>()
        repeat(105) { i ->
            val item = cfg("bulk$i", "批量 $i")
            val result = MusicSourcePrefs.importResult(configs, item, userScripts = i)
            assertEquals(MusicSourcePrefs.ImportResult.Imported, result)
            assertNotEquals(MusicSourcePrefs.ImportResult.Full, result)
            configs = configs + item
        }
        assertEquals(105, configs.size)
        val updates = configs.take(12).map { it.copy(name = it.name + " 更新", searchPath = "/v2/search") }
        updates.forEach { updated ->
            assertEquals(
                MusicSourcePrefs.ImportResult.Updated,
                MusicSourcePrefs.importResult(configs, updated, userScripts = 105),
            )
        }
        assertEquals(
            MusicSourcePrefs.ImportResult.Conflict,
            MusicSourcePrefs.importResult(configs, updates.first().copy(origin = "https://other.example.invalid")),
        )

        // 多条 JS 脚本同样不限，acceptsScript 恒接受导入
        val scripts = List(105) { customScript("lx:bulk$it", "脚本 $it") }
        val scriptState = MusicSourceSelection(lxSources = scripts)
        assertTrue(scripts.all { scriptState.acceptsScript(it.id) })
        assertTrue(scriptState.acceptsScript("lx:brand-new"))
        assertEquals(105, scriptState.userScriptCount)
        assertEquals(105, scriptState.sourceOptions.count { it.resolver != null && PresetResolver.find(it.key) == null })
        assertTrue(scriptState.sourceOptions.none { it.enabled })
        assertEquals(210, countUserImportedSources(MusicSourceSelection(configs = configs, lxSources = scripts)))

        // v1 JSON：导入默认关闭，启用后更新保留原开关
        val first = cfg("v1_keep", "旧名称")
        val imported = MusicSourceSelection(
            configs = listOf(first),
            disabledUnlockedBuiltins = setOf(first.id),
        )
        assertFalse(imported.sourceOptions.single { it.key == first.id }.enabled)
        val enabled = imported.changeOptionWithQuota(first.id, true, false)
        assertFalse(enabled.quotaBlocked)
        assertTrue(enabled.selection.sourceOptions.single { it.key == first.id }.enabled)
        val updated = first.copy(name = "新名称", searchPath = "/v2/search")
        assertEquals(MusicSourcePrefs.ImportResult.Updated, MusicSourcePrefs.importResult(enabled.selection.configs, updated))
        val afterUpdate = enabled.selection.copy(
            configs = enabled.selection.configs.map { if (it.id == updated.id) updated else it },
        )
        assertTrue(afterUpdate.sourceOptions.single { it.key == first.id }.enabled)
        assertTrue(first.id !in afterUpdate.disabledUnlockedBuiltins)

        // JS 脚本：新导入默认关闭；更新已启用脚本保留原开关与当前激活解析器
        val s1 = customScript("lx:s1", "脚本一")
        val s2 = customScript("lx:s2", "脚本二")
        val fresh = MusicSourceSelection(lxSources = listOf(s1, s2))
        val onlyS1 = fresh.withResolver(s1.copy(version = "2"), activate = false)
        assertFalse(onlyS1.sourceOptions.single { it.key == s1.id }.enabled)
        assertNull(onlyS1.activeLxSourceId)
        var both = fresh.changeOptionWithQuota(s1.id, true, false).selection
        both = both.changeOptionWithQuota(s2.id, true, false).selection
        assertEquals(s2.id, both.activeLxSourceId)
        val updatedInactive = both.withResolver(s1.copy(version = "2"), activate = both.activeLxSourceId == s1.id)
        assertTrue(updatedInactive.sourceOptions.single { it.key == s1.id }.enabled)
        assertEquals(s2.id, updatedInactive.activeLxSourceId)
        val updatedActive = updatedInactive.withResolver(
            s2.copy(version = "3"),
            activate = updatedInactive.activeLxSourceId == s2.id,
        )
        assertTrue(updatedActive.sourceOptions.single { it.key == s2.id }.enabled)
        assertEquals(s2.id, updatedActive.activeLxSourceId)
        assertEquals(2, updatedActive.enabledSourceCount)
    }

    @Test fun allSourceTypesShareTenQuotaAndDisableReleasesSlot() {
        val scriptA = customScript("lx:script-a", "脚本 A", listOf("kw", "wy"))
        val scriptB = customScript("lx:script-b", "脚本 B", listOf("kg", "mg"))
        val multi = customScript("lx:multi", "合集脚本", listOf("kw", "wy", "tx", "kg", "mg"))
        val extraScript = customScript("lx:extra", "额外脚本", listOf("kw"))
        val customList = List(7) { idx -> cfg("custom_$idx", "自导 $idx") }
        val base = MusicSourceSelection(
            configs = customList,
            disabledUnlockedBuiltins = customList.map { it.id }.toSet(),
            lxSources = listOf(scriptA, scriptB, multi, extraScript),
        )
        assertEquals(0, base.enabledSourceCount)
        val enableOrder = listOf(
            OpenCatalogCatalog.OPEN_G.id,
            OpenCatalogCatalog.OPEN_H.id,
            scriptA.id,
            scriptB.id,
            multi.id,
            customList[0].id,
            customList[1].id,
            customList[2].id,
            customList[3].id,
            customList[4].id,
        )
        var state = base
        enableOrder.forEachIndexed { index, key ->
            val result = state.changeOptionWithQuota(key, enabled = true, select = false)
            assertFalse("第 ${index + 1} 项不应被名额拦截：$key", result.quotaBlocked)
            assertEquals(index + 1, result.selection.enabledSourceCount)
            assertTrue(key in result.selection.enabledSourceKeys)
            state = result.selection
        }
        assertEquals(10, state.enabledSourceCount)
        assertEquals(enableOrder.toSet(), state.enabledSourceKeys)
        assertEquals(1, state.enabledSourceKeys.count { it == multi.id })
        assertEquals(1, state.sourceOptions.count { it.key == multi.id })
        assertEquals(listOf("kw", "wy", "tx", "kg", "mg"), multi.platforms)

        val snapshot = state
        for (candidate in listOf(extraScript.id, customList[5].id)) {
            val blocked = state.changeOptionWithQuota(candidate, enabled = true, select = false)
            assertTrue(blocked.quotaBlocked)
            assertSame(snapshot, blocked.selection)
            assertFalse(candidate in blocked.selection.enabledSourceKeys)
            assertEquals(snapshot.enabledSourceKeys, blocked.selection.enabledSourceKeys)
            assertEquals(snapshot.selectedId, blocked.selection.selectedId)
            assertEquals(snapshot.activeLxSourceId, blocked.selection.activeLxSourceId)
        }
        val tenEnabled = MusicSourceSelection(configs = List(10) { cfg("ten$it") })
        assertEquals(10, tenEnabled.enabledSourceCount)
        val blockedOpen = tenEnabled.changeOptionWithQuota(OpenCatalogCatalog.OPEN_G.id, enabled = true, select = false)
        assertTrue(blockedOpen.quotaBlocked)
        assertSame(tenEnabled, blockedOpen.selection)

        for (key in listOf(OpenCatalogCatalog.OPEN_G.id, scriptB.id, customList[0].id)) {
            val off = snapshot.changeOptionWithQuota(key, enabled = false, select = false)
            assertFalse(off.quotaBlocked)
            assertEquals(9, off.selection.enabledSourceCount)
            assertFalse(key in off.selection.enabledSourceKeys)
            val candidate = if (key == customList[0].id) customList[6].id else customList[5].id
            val on = off.selection.changeOptionWithQuota(candidate, enabled = true, select = false)
            assertFalse(on.quotaBlocked)
            assertEquals(10, on.selection.enabledSourceCount)
            assertTrue(candidate in on.selection.enabledSourceKeys)
        }
        val multiOff = snapshot.changeOptionWithQuota(multi.id, enabled = false, select = false)
        assertFalse(multiOff.quotaBlocked)
        assertEquals(9, multiOff.selection.enabledSourceCount)
        assertEquals(scriptA.id, multiOff.selection.activeLxSourceId)
    }

    @Test fun zeroNineTenElevenQuotaBoundaryAndIdempotentReEnable() {
        val configs = List(12) { cfg("quota$it", "名额 $it") }
        val empty = MusicSourceSelection(
            configs = configs,
            disabledUnlockedBuiltins = configs.map { it.id }.toSet(),
        )
        assertEquals(0, empty.enabledSourceCount)
        assertTrue(empty.canEnableSource("quota0"))
        var state = empty
        repeat(9) { index ->
            val result = state.changeOptionWithQuota("quota$index", enabled = true, select = false)
            assertFalse(result.quotaBlocked)
            assertEquals(index + 1, result.selection.enabledSourceCount)
            state = result.selection
        }
        assertEquals(9, state.enabledSourceCount)
        assertTrue(state.canEnableSource("quota9"))
        val tenth = state.changeOptionWithQuota("quota9", enabled = true, select = false)
        assertFalse(tenth.quotaBlocked)
        assertEquals(10, tenth.selection.enabledSourceCount)
        assertFalse(tenth.selection.canEnableSource("quota10"))
        assertTrue(tenth.selection.canEnableSource("quota0"))
        val eleventh = tenth.selection.changeOptionWithQuota("quota10", enabled = true, select = false)
        assertTrue(eleventh.quotaBlocked)
        assertSame(tenth.selection, eleventh.selection)
        assertEquals(10, eleventh.selection.enabledSourceCount)
        assertEquals((0 until 10).map { "quota$it" }.toSet(), eleventh.selection.enabledSourceKeys)
        assertFalse("quota10" in eleventh.selection.enabledSourceKeys)
        // 已启用项重复开启幂等：不误报满额、不额外占用名额
        val again = tenth.selection.changeOptionWithQuota("quota3", enabled = true, select = false)
        assertFalse(again.quotaBlocked)
        assertEquals(10, again.selection.enabledSourceCount)
        assertEquals(tenth.selection.enabledSourceKeys, again.selection.enabledSourceKeys)
    }

    @Test fun concurrentEnableAtNineHasExactlyOneWinnerAndNeverExceedsTen() {
        val configs = List(11) { cfg("race$it", "并发 $it") }
        val nine = MusicSourceSelection(
            configs = configs,
            disabledUnlockedBuiltins = setOf("race9", "race10"),
        )
        assertEquals(9, nine.enabledSourceCount)
        repeat(10) {
            val shared = AtomicReference(nine)
            val start = CountDownLatch(1)
            val done = CountDownLatch(2)
            val successes = AtomicInteger(0)
            val blocked = AtomicInteger(0)
            val keys = listOf("race9", "race10")
            val workers = keys.map { key ->
                Thread {
                    try {
                        start.await()
                        while (true) {
                            val current = shared.get()
                            val result = current.changeOptionWithQuota(key, enabled = true, select = false)
                            if (result.quotaBlocked) {
                                blocked.incrementAndGet()
                                break
                            }
                            if (shared.compareAndSet(current, result.selection)) {
                                successes.incrementAndGet()
                                break
                            }
                        }
                    } finally {
                        done.countDown()
                    }
                }
            }
            workers.forEach { it.start() }
            start.countDown()
            assertTrue("并发启用线程超时", done.await(5, TimeUnit.SECONDS))
            workers.forEach { it.join() }
            val finalState = shared.get()
            assertEquals(1, successes.get())
            assertEquals(1, blocked.get())
            assertEquals(10, finalState.enabledSourceCount)
            assertTrue(finalState.enabledSourceCount <= MAX_ENABLED_SOURCES)
            assertTrue(("race9" in finalState.enabledSourceKeys) xor ("race10" in finalState.enabledSourceKeys))
        }
        // 串行原子状态转换路径同样只成功一个
        val first = nine.changeOptionWithQuota("race9", enabled = true, select = false)
        assertFalse(first.quotaBlocked)
        val second = first.selection.changeOptionWithQuota("race10", enabled = true, select = false)
        assertTrue(second.quotaBlocked)
        assertEquals(10, second.selection.enabledSourceCount)
    }

    @Test fun scriptActivationNeverUnlocksClosedOrDeletedBuiltinsAndKeepsSingleActiveResolver() {
        val kwScript = customScript("lx:kw", "KW 脚本", listOf("kw", "wy", "tx"))
        val second = customScript("lx:second", "第二脚本", listOf("kg"))
        val third = customScript("lx:third", "第三脚本", listOf("mg"))
        val closed = MusicSourceSelection(lxSources = listOf(kwScript, second))
        val activated = closed.changeOptionWithQuota(kwScript.id, enabled = true, select = false)
        assertFalse(activated.quotaBlocked)
        val s = activated.selection
        assertEquals(kwScript.id, s.activeLxSourceId)
        assertEquals(kwScript, s.activeLxSource)
        assertTrue(s.activeSearchSources.isEmpty())
        assertFalse(s.hasAnyOnlineSource)
        for (builtin in MusicSourceSelection.ALL_BUILTINS) {
            assertFalse(builtin.id, s.isBuiltinEnabled(builtin.id))
            assertFalse(builtin.id, s.isChannelEnabled(builtin))
            assertFalse(builtin.id, builtin in s.activeSearchSources)
        }
        assertEquals(setOf(kwScript.id), s.enabledSourceKeys)
        assertEquals(1, s.enabledSourceCount)
        assertNull(s.selected)
        assertNull(s.selectedOptionKey)
        assertTrue(s.searchableSourceOptions.isEmpty())

        // 已删除自带 A-D 同样不会被激活脚本复活
        val deleted = MusicSourceSelection(
            lxSources = listOf(kwScript),
            deletedBuiltins = MusicSourceSelection.ALL_BUILTINS.map { it.id }.toSet(),
        )
        val deletedActive = deleted.changeOptionWithQuota(kwScript.id, enabled = true, select = false).selection
        assertEquals(kwScript.id, deletedActive.activeLxSourceId)
        assertTrue(deletedActive.visibleBuiltins.isEmpty())
        assertTrue(deletedActive.activeSearchSources.isEmpty())
        assertEquals(
            MusicSourceSelection.ALL_BUILTINS.map { it.id }.toSet(),
            deletedActive.deletedBuiltins,
        )
        for (builtin in MusicSourceSelection.ALL_BUILTINS) {
            assertFalse(builtin.id, builtin.id in deletedActive.enabledBuiltins)
            assertFalse(builtin.id, deletedActive.isBuiltinEnabled(builtin.id))
            assertFalse(builtin.id, deletedActive.sourceOptions.any { it.key == builtin.id })
        }
        val resurrectAttempt = deletedActive.changeOptionWithQuota(
            MusicSourceSelection.KUWO.id,
            enabled = true,
            select = false,
        )
        assertFalse(resurrectAttempt.quotaBlocked)
        assertSame(deletedActive, resurrectAttempt.selection)

        // 显式启用的开放源保持；关闭项不被脚本改写
        val explicit = MusicSourceSelection(
            enabledBuiltins = setOf(OpenCatalogCatalog.OPEN_G.id),
            lxSources = listOf(kwScript, second),
        )
        val withScript = explicit.changeOptionWithQuota(kwScript.id, enabled = true, select = false).selection
        assertEquals(listOf(OpenCatalogCatalog.OPEN_G), withScript.activeSearchSources)
        assertEquals(OpenCatalogCatalog.OPEN_G.id, withScript.selected?.id)
        assertFalse(OpenCatalogCatalog.OPEN_H.id in withScript.enabledBuiltins)

        // 多脚本启用：同一时刻只有一个 activeLxSourceId
        var multi = MusicSourceSelection(lxSources = listOf(kwScript, second, third))
        multi = multi.changeOptionWithQuota(kwScript.id, enabled = true, select = false).selection
        assertEquals(kwScript.id, multi.activeLxSourceId)
        multi = multi.changeOptionWithQuota(second.id, enabled = true, select = false).selection
        assertEquals(second.id, multi.activeLxSourceId)
        assertEquals(setOf(kwScript.id, second.id), multi.enabledSourceKeys)
        multi = multi.changeOptionWithQuota(third.id, enabled = true, select = false).selection
        assertEquals(third.id, multi.activeLxSourceId)
        assertEquals(3, multi.enabledSourceKeys.size)
        assertEquals(1, multi.enabledSourceKeys.count { it == multi.activeLxSourceId })
        val afterDisableActive = multi.changeOptionWithQuota(third.id, enabled = false, select = false).selection
        assertEquals(kwScript.id, afterDisableActive.activeLxSourceId)
        var none = afterDisableActive.changeOptionWithQuota(kwScript.id, enabled = false, select = false).selection
        assertEquals(second.id, none.activeLxSourceId)
        none = none.changeOptionWithQuota(second.id, enabled = false, select = false).selection
        assertNull(none.activeLxSourceId)
        assertNull(none.activeLxSource)
    }

    @Test fun selectedOptionKeyAndSearchableOptionsNeverExposeResolverAsSearchTarget() {
        val catA = cfg("cat_a", "曲库 A")
        val catB = cfg("cat_b", "曲库 B")
        val kwScript = customScript("lx:kw", "关键词脚本", listOf("kw", "wy", "tx"))
        val otherScript = customScript("lx:other", "另一脚本", listOf("kg"))
        val configOnly = MusicSourceSelection(
            configs = listOf(catA, catB),
            selectedId = catB.id,
            disabledUnlockedBuiltins = setOf(catA.id),
            lxSources = listOf(kwScript),
        )
        val withScript = configOnly.changeOptionWithQuota(kwScript.id, enabled = true, select = false).selection
        assertEquals(kwScript.id, withScript.activeLxSourceId)
        assertEquals(catB.id, withScript.selectedOptionKey)
        assertEquals(withScript.selected?.id, withScript.selectedOptionKey)
        assertNotEquals(kwScript.id, withScript.selectedOptionKey)

        val withBoth = withScript.copy(lxSources = withScript.lxSources + otherScript)
            .changeOptionWithQuota(otherScript.id, enabled = true, select = false).selection
        assertEquals(otherScript.id, withBoth.activeLxSourceId)
        assertEquals(catB.id, withBoth.selectedOptionKey)
        val scriptsOff = withBoth.changeOptionWithQuota(otherScript.id, enabled = false, select = false).selection
            .changeOptionWithQuota(kwScript.id, enabled = false, select = false).selection
        assertNull(scriptsOff.activeLxSourceId)
        assertEquals(catB.id, scriptsOff.selectedOptionKey)
        assertFalse(kwScript.id in scriptsOff.searchableSourceOptions.map { it.key })
        assertFalse(otherScript.id in scriptsOff.searchableSourceOptions.map { it.key })

        // 仅有解析脚本、没有任何可搜索曲库时 selected 与 selectedOptionKey 为空
        val resolverOnly = MusicSourceSelection(
            lxSources = listOf(kwScript),
            activeLxSourceId = kwScript.id,
            enabledBuiltins = setOf(kwScript.id),
        )
        assertNull(resolverOnly.selected)
        assertNull(resolverOnly.selectedOptionKey)
        assertTrue(resolverOnly.searchableSourceOptions.isEmpty())

        // searchableSourceOptions 只含显式启用的可搜索曲库（开放扩展/自定义 v1），不含任何脚本
        val withOpen = withBoth.copy(
            enabledBuiltins = withBoth.enabledBuiltins + setOf(OpenCatalogCatalog.OPEN_G.id),
        )
        val searchable = withOpen.searchableSourceOptions
        assertTrue(searchable.isNotEmpty())
        assertTrue(searchable.all { it.resolver == null && it.isSearchable && it.config != null })
        assertEquals(
            setOf(OpenCatalogCatalog.OPEN_G.id, catB.id),
            searchable.map { it.key }.toSet(),
        )
        assertFalse(catA.id in searchable.map { it.key })
        assertTrue(withOpen.allSourceOptions.any { it.resolver?.id == kwScript.id })
        val openSelected = withOpen.copy(selectedId = OpenCatalogCatalog.OPEN_G.id)
        assertEquals(OpenCatalogCatalog.OPEN_G.id, openSelected.selectedOptionKey)
        assertEquals(openSelected.selected?.id, openSelected.selectedOptionKey)
        val fallback = withOpen.copy(selectedId = "missing")
        assertEquals(catB.id, fallback.selected?.id)
        assertEquals(fallback.selected?.id, fallback.selectedOptionKey)
    }

    @Test fun legacyEnabledExcessReconcileKeepsAllConfigsSnapshotPriorityAndIsIdempotent() {
        val lxA = customScript("lx:legacy-a", "旧脚本 A", listOf("kw", "wy"))
        val lxB = customScript("lx:legacy-b", "旧脚本 B", listOf("kg", "mg"))
        val lx1 = customScript("lx:legacy1", "旧脚本一")
        val lx2 = customScript("lx:legacy2", "旧脚本二")
        val configs = List(9) { cfg("legacy$it", "旧源 $it") }
        val enabledBuiltins = setOf(
            OpenCatalogCatalog.OPEN_G.id,
            OpenCatalogCatalog.OPEN_H.id,
            lxA.id,
            lxB.id,
            lx1.id,
            lx2.id,
        )
        val legacy = MusicSourceSelection(
            configs = configs,
            selectedId = "legacy2",
            enabledBuiltins = enabledBuiltins,
            disabledUnlockedBuiltins = setOf("legacy8"),
            lxSources = listOf(lxA, lxB, lx1, lx2),
            activeLxSourceId = lx2.id,
        )
        val expectedOriginalEnabled = enabledBuiltins + (0..7).map { "legacy$it" }.toSet()
        assertEquals(14, legacy.enabledSourceCount)
        assertEquals(expectedOriginalEnabled, legacy.enabledSourceKeys)
        assertEquals("legacy2", legacy.selected?.id)

        val result = legacy.reconcileLegacyEnabledQuota()
        assertEquals(expectedOriginalEnabled, result.originalEnabledKeys)
        assertEquals(14, result.originalEnabledKeys.size)
        assertEquals(4, result.disabledExcessKeys.size)
        val reconciled = result.selection
        assertEquals(configs, reconciled.configs)
        assertEquals(listOf(lxA, lxB, lx1, lx2), reconciled.lxSources)
        assertEquals("legacy2", reconciled.selectedId)
        assertEquals(lx2.id, reconciled.activeLxSourceId)
        assertEquals(10, reconciled.enabledSourceCount)
        assertTrue("legacy2" in reconciled.enabledSourceKeys)
        assertTrue(lx2.id in reconciled.enabledSourceKeys)
        assertFalse(OpenCatalogCatalog.OPEN_G.id in reconciled.enabledSourceKeys)
        assertFalse(OpenCatalogCatalog.OPEN_H.id in reconciled.enabledSourceKeys)
        assertTrue(reconciled.sourceOptions.single { it.key == "legacy2" }.enabled)
        assertFalse(reconciled.sourceOptions.single { it.key == "legacy8" }.enabled)
        val second = reconciled.reconcileLegacyEnabledQuota()
        assertSame(reconciled, second.selection)
        assertTrue(second.disabledExcessKeys.isEmpty())
        assertEquals(reconciled.enabledSourceKeys, second.originalEnabledKeys)
        assertEquals(reconciled, reconciled.reconcileLegacyEnabledQuota().selection)
    }

    @Test fun filterSourceOptionsCombinesThreeStateTabsWithNameAndMetadataQuery() {
        val cat1 = cfg("filter1", "晴天")
        val cat2 = cfg("filter2", "晴天二")
        val filterScript = LxSourceEntry(
            id = "lx:filter",
            name = "晴天脚本",
            version = "2.0",
            author = "测试作者",
            platforms = listOf("kw"),
        )
        val state = MusicSourceSelection(
            configs = listOf(cat1, cat2),
            enabledBuiltins = setOf(filterScript.id),
            disabledUnlockedBuiltins = setOf(cat2.id),
            lxSources = listOf(filterScript),
            activeLxSourceId = filterScript.id,
        )
        val options = state.sourceOptions
        val labelOf = { option: SourceOption -> ZhStrings.sourceOptionLabel(option) }
        assertEquals(options, filterSourceOptions(options, "", SourceFilterMode.All, labelOf))
        val enabled = filterSourceOptions(options, "  ", SourceFilterMode.Enabled, labelOf)
        val disabled = filterSourceOptions(options, "", SourceFilterMode.Disabled, labelOf)
        assertEquals(
            setOf(filterScript.id, cat1.id),
            enabled.map { it.key }.toSet(),
        )
        assertTrue(enabled.all { it.enabled })
        assertTrue(disabled.all { !it.enabled })
        assertEquals(options.size, enabled.size + disabled.size)
        assertEquals(options.map { it.key }.toSet(), (enabled + disabled).map { it.key }.toSet())
        assertTrue(enabled.map { it.key }.toSet().intersect(disabled.map { it.key }.toSet()).isEmpty())
        val allNamed = filterSourceOptions(options, " 晴天 ", SourceFilterMode.All, labelOf)
        assertEquals(setOf(filterScript.id, cat1.id, cat2.id), allNamed.map { it.key }.toSet())
        val enabledNamed = filterSourceOptions(options, " 晴天 ", SourceFilterMode.Enabled, labelOf)
        assertEquals(setOf(filterScript.id, cat1.id), enabledNamed.map { it.key }.toSet())
        val disabledNamed = filterSourceOptions(options, " 晴天 ", SourceFilterMode.Disabled, labelOf)
        assertEquals(setOf(cat2.id), disabledNamed.map { it.key }.toSet())
        assertEquals(allNamed, filterSourceOptions(options, " 晴天 ") { labelOf(it) })
        assertEquals(
            listOf(filterScript.id),
            filterSourceOptions(options, "测试作者", SourceFilterMode.Enabled, labelOf).map { it.key },
        )
        assertEquals(
            listOf(filterScript.id),
            filterSourceOptions(options, "2.0", SourceFilterMode.Enabled, labelOf).map { it.key },
        )
        assertTrue(filterSourceOptions(options, "版本不存在", SourceFilterMode.All, labelOf).isEmpty())
    }

    @Test fun sharedOrderAndLabelsAndUnnamedEntries() {
        val state = MusicSourceSelection(configs = listOf(catalog), lxSources = listOf(script))
        val list = state.sourceOptions
        assertEquals(listOf("晴天", "晴天 · 2"), list.map { ZhStrings.sourceOptionLabel(it) })
        assertEquals("音源 E", state.nextSourceName())
        assertEquals("音源 F", state.copy(configs = listOf(catalog.copy(name = "音源 E"))).nextSourceName())
        assertEquals(2, filterSourceOptions(list, " 晴天 ") { ZhStrings.sourceOptionLabel(it) }.size)
        assertEquals(list.size, list.distinctBy { it.key }.size)
    }

    @Test fun switchingIsSingleAndRetainsOtherEnabledOptions() {
        val openG = OpenCatalogCatalog.OPEN_G
        var state = MusicSourceSelection(configs = listOf(catalog), lxSources = listOf(script))
        state = state.changeOption(openG.id, true, false).changeOption(script.id, true, false)
        assertEquals(script, state.activeLxSource)
        assertEquals(catalog.id, state.selected?.id)
        state = state.changeOption(openG.id, true, true)
        assertEquals(openG.id, state.selected?.id)
        assertEquals(openG.id, state.selectedOptionKey)
        repeat(10) { state = state.changeOption(openG.id, true, true) }
        assertEquals(script, state.activeLxSource)
        assertEquals(openG.id, state.selectedOptionKey)
        assertEquals(openG.id, state.selected?.id)
        assertTrue(state.sourceOptions.single { it.key == script.id }.enabled)
        state = state.changeOption(catalog.id, false, false)
        assertFalse(catalog in state.activeSearchSources)
        assertEquals(state, state.changeOption(catalog.id, true, true))
        val reenabled = state.changeOption(catalog.id, true, false)
        assertTrue(catalog in reenabled.activeSearchSources)
        val selectedCatalog = reenabled.changeOption(catalog.id, true, true)
        assertTrue(catalog in selectedCatalog.activeSearchSources)
        assertEquals(catalog.id, selectedCatalog.selectedOptionKey)
        assertFalse(state.withoutResolver(script.id).sourceOptions.any { it.key == script.id })
    }

    @Test fun labelsFitAcrossSizesAndLocales() {
        for (locale in locales) for (scale in listOf(1f, 1.3f, 1.5f, 2f)) {
            val minSearch = 192
            val button = (48 + locale.musicSources.length * 14 * scale).toInt().coerceIn(72, 148)
            for (width in listOf(280, 320, 360, 414, 600, 720, 1024, minSearch + button + 9, minSearch + button + 10)) {
                assertEquals(width - button - 8 >= minSearch + 2, sourceButtonFits(width, minSearch, button, 8))
            }
            assertTrue(locale.musicSourcesFull.contains("10"))
        }
    }

    @Test fun versionHistoryIsLocalizedForEveryRelease() {
        val hans = VersionHistoryData.notesFor(AppLanguage.ZhHans.code)
        val hant = VersionHistoryData.notesFor(AppLanguage.ZhHant.code)
        assertEquals(hans.map { it.version }, hant.map { it.version })
        for ((cn, tw) in hans.zip(hant)) {
            assertNotEquals(cn.highlights, tw.highlights)
            assertFalse(tw.highlights.any { Regex("[简体后备录载页开关单选辑词乐档寻还设览]").containsMatchIn(it) })
            assertFalse((cn.highlights + tw.highlights).any { "音源" in it || "修复" in it || "修復" in it })
        }
    }

    @Test fun closingBuiltinDoesNotBlockScriptAndDisabledV1CannotResolve() {
        val a = MusicSourceSelection.KUWO
        var state = MusicSourceSelection(configs = listOf(catalog), lxSources = listOf(script))
        // D2：关闭自带音源 A 后再启用仅支持 kw 的脚本，不得隐式重新放开 A。
        state = state.changeOption(a.id, true, false)
            .changeOption(a.id, false, false)
            .changeOption(script.id, true, false)
        assertFalse(a.id in state.disabledUnlockedBuiltins)
        assertFalse(a.id in state.enabledBuiltins)
        assertFalse(a in state.activeSearchSources)
        assertFalse(state.isChannelEnabled(a))
        assertEquals(script, state.activeLxSource)
        assertEquals(catalog.id, state.selected?.id)
        assertEquals(catalog.id, state.selectedOptionKey)

        // 自定义 v1 源关闭后不可解析通道。
        assertTrue(OnlineMusicSources.canResolveChannel(state, catalog))
        val disabledV1 = state.changeOption(catalog.id, false, false)
        assertFalse(OnlineMusicSources.canResolveChannel(disabledV1, catalog))

        // 历史超额占满 E..Z 时自动递增至 AA 不抛异常。
        val fullLetters = MusicSourceSelection(
            configs = ('E'..'Z').map { ch -> catalog.copy(id = "c$ch", name = "音源 $ch") },
        )
        assertEquals("音源 AA", fullLetters.nextSourceName())

        // convert_url3：rid 匹配放行、rid 失配拒绝、rid 为 null 放行。
        assertEquals(
            "https://example.invalid/a.mp3",
            KuwoSource.parseConvertUrl3("""{"code":200,"rid":"12345","url":"https://example.invalid/a.mp3"}""", "12345"),
        )
        assertNull(
            KuwoSource.parseConvertUrl3("""{"code":200,"rid":"99999","url":"https://example.invalid/a.mp3"}""", "12345"),
        )
        assertEquals(
            "https://example.invalid/b.mp3",
            KuwoSource.parseConvertUrl3("""{"code":200,"rid":null,"url":"https://example.invalid/b.mp3"}""", "12345"),
        )
    }
}
