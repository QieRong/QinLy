package com.qinly.music.data

import com.qinly.music.i18n.*
import com.qinly.music.playback.KuwoSource
import com.qinly.music.playback.OnlineMusicSources
import com.qinly.music.ui.components.VersionHistoryData
import com.qinly.music.ui.components.sourceButtonFits
import com.qinly.music.ui.screens.countUserImportedSources
import com.qinly.music.ui.screens.filterSourceOptions
import org.junit.Assert.*
import org.junit.Test

class SourceOptionTest {
    private val catalog = MusicSourceConfig("test", "晴天", "https://example.invalid", "/q", "/p", null, null)
    private val script = LxSourceEntry("lx:test", "晴天", platforms = listOf("kw"))
    private val locales = listOf(ZhStrings, ZhHantStrings, JaStrings, KoStrings, EnStrings, EsStrings)

    @Test fun mixedQuotaEnforcesTenAndAllowsUpdatesAboveLimit() {
        for (size in listOf(9, 10, 11, 24)) {
            val state = MusicSourceSelection(
                configs = List(size - 1) { catalog.copy(id = "c$it") },
                lxSources = listOf(script),
            )
            assertEquals(size, countUserImportedSources(state))
            assertEquals(size < 10, state.acceptsScript("lx:new"))
            assertTrue(state.acceptsScript(script.id))
            assertEquals(if (size < 10) MusicSourcePrefs.ImportResult.Imported else MusicSourcePrefs.ImportResult.Full,
                MusicSourcePrefs.importResult(state.configs, catalog, state.userScriptCount))
            assertEquals(MusicSourcePrefs.ImportResult.Updated,
                MusicSourcePrefs.importResult(state.configs, state.configs.first(), state.userScriptCount))
            assertEquals(size, state.sourceOptions.size)
        }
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
        var state = MusicSourceSelection(configs = listOf(catalog), lxSources = listOf(script))
        state = state.changeOption(script.id, true, false)
        assertEquals(script.id, state.selectedOptionKey)
        repeat(10) { state = state.changeOption(catalog.id, true, true) }
        assertNull(state.activeLxSource)
        assertEquals(catalog.id, state.selectedOptionKey)
        assertTrue(state.sourceOptions.single { it.key == script.id }.enabled)
        state = state.changeOption(catalog.id, false, false)
        assertFalse(catalog in state.activeSearchSources)
        assertEquals(state, state.changeOption(catalog.id, true, true))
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

    @Test fun disabledV1CannotResolveAndLetterSequenceNeverThrows() {
        val state = MusicSourceSelection(configs = listOf(catalog), lxSources = listOf(script))
        assertTrue(OnlineMusicSources.canResolveChannel(state, catalog))
        val disabledV1 = state.changeOption(catalog.id, false, false)
        assertFalse(OnlineMusicSources.canResolveChannel(disabledV1, catalog))

        val fullLetters = MusicSourceSelection(
            configs = ('E'..'Z').map { ch -> catalog.copy(id = "c$ch", name = "音源 $ch") },
        )
        assertEquals("音源 AA", fullLetters.nextSourceName())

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
