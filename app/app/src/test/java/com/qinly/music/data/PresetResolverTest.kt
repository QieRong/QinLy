package com.qinly.music.data

import com.qinly.music.i18n.EnStrings
import com.qinly.music.i18n.EsStrings
import com.qinly.music.i18n.JaStrings
import com.qinly.music.i18n.KoStrings
import com.qinly.music.i18n.ZhHantStrings
import com.qinly.music.i18n.ZhStrings
import com.qinly.music.i18n.catalogSourceLabel
import com.qinly.music.i18n.resolverError
import com.qinly.music.i18n.resolverName
import com.qinly.music.i18n.wbUi
import com.qinly.music.playback.LxInitReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetResolverTest {
    private val firstReady = LxSourceEntry(
        id = "lx:demo_first",
        name = "自定义源一",
        version = "1.0",
        sourceUrl = "https://example.invalid/source-a.js",
        platforms = listOf("kw", "wy", "tx"),
    )
    private val secondReady = LxSourceEntry(
        id = "lx:demo_second",
        name = "自定义源二",
        version = "2.0",
        sourceUrl = "https://example.invalid/source-b.js",
        platforms = listOf("kg", "mg"),
    )
    private val custom = LxSourceEntry(id = "lx:local", name = "自选", platforms = listOf("kw"))
    private val locales = listOf(ZhStrings, ZhHantStrings, EnStrings, JaStrings, KoStrings, EsStrings)

    @Test fun freshInstallHasNoPresetThirdPartyResolversAndNoActiveChannels() {
        val state = MusicSourceSelection()
        assertTrue(PresetResolver.entries.isEmpty())
        assertTrue(state.visibleResolvers.isEmpty())
        assertTrue(state.lxSources.isEmpty())
        assertNull(state.loadingResolverId)
        assertNull(state.activeLxSource)
        assertNull(state.selected)
        assertFalse(state.hasAnyOnlineSource)
    }

    @Test fun importingAndUpdatingCustomResolversKeepsIdentityWithoutDuplicates() {
        val state = MusicSourceSelection(lxSources = listOf(custom, firstReady), activeLxSourceId = custom.id)
        assertEquals(listOf(custom, firstReady), state.visibleResolvers)
        assertEquals(custom, state.activeLxSource)
        val updated = state.withResolver(firstReady.copy(version = "1.1"), activate = false)
        assertEquals("1.1", updated.visibleResolvers.single { it.id == firstReady.id }.version)
        assertEquals(2, updated.lxSources.size)
        assertEquals(custom, updated.activeLxSource)
    }

    @Test fun removingActiveResolverClearsSelectionAndLoading() {
        val active = MusicSourceSelection(lxSources = listOf(custom))
            .withResolver(firstReady, activate = true)
            .copy(loadingResolverId = firstReady.id)
        val deleted = active.withoutResolver(firstReady.id)
        assertEquals(listOf(custom), deleted.visibleResolvers)
        assertNull(deleted.activeLxSourceId)
        assertNull(deleted.loadingResolverId)
        assertFalse(deleted.hasAnyOnlineSource)
    }

    @Test fun activationSwitchAndDeactivationRespectManualChannelChoicesWithoutUnlockingExtraBuiltins() {
        val state = MusicSourceSelection(disabledUnlockedBuiltins = setOf(MusicSourceSelection.KUWO.id))
        val active = state.withResolver(firstReady, activate = true)
        assertEquals(firstReady, active.activeLxSource)
        // 默认仅开放自带 A~D 内支持通道，不再因外部音源自动解锁 E/F。
        assertEquals(listOf("B"), active.activeSearchSources.map { it.displayCode })
        assertEquals("B", active.selected?.displayCode)
        val switched = active.withResolver(secondReady, activate = true)
        assertEquals(secondReady, switched.activeLxSource)
        assertEquals(listOf("C"), switched.activeSearchSources.map { it.displayCode })
        assertEquals("C", switched.selected?.displayCode)
        val off = switched.copy(activeLxSourceId = null)
        assertEquals(listOf(firstReady, secondReady), off.visibleResolvers)
        assertTrue(off.activeSearchSources.isEmpty())
        assertNull(off.selected)
    }

    @Test fun testingAnotherResolverDoesNotChangeActiveResolverOrSelectedCatalog() {
        val tested = MusicSourceSelection().withResolver(secondReady, activate = false)
        assertNull(tested.activeLxSource)
        assertFalse(tested.hasAnyOnlineSource)
        val active = tested.withResolver(firstReady, activate = true)
            .copy(selectedId = MusicSourceSelection.NET_EASE.id)
        val afterTest = active.withResolver(secondReady.copy(version = "2.1"), activate = false)
        assertEquals(firstReady, afterTest.activeLxSource)
        assertEquals(active.selected, afterTest.selected)
        assertEquals(active.activeSearchSources, afterTest.activeSearchSources)
        val shared = secondReady.copy(platforms = listOf("kg", "wy"))
        assertEquals(active.selected, afterTest.withResolver(shared, activate = true).selected)
    }

    @Test fun initMustAdvertisePlaybackAndARecognizedChannel() {
        val good = LxInitReport(ok = true, platforms = listOf("kw"), actions = listOf("musicUrl"))
        assertTrue(good.canResolvePreset())
        assertFalse(good.copy(ok = false).canResolvePreset())
        assertFalse(good.copy(platforms = emptyList()).canResolvePreset())
        assertFalse(good.copy(platforms = listOf("unrecognized")).canResolvePreset())
        assertFalse(good.copy(actions = listOf("musicSearch", "lyric")).canResolvePreset())
        assertFalse(good.copy(actions = emptyList()).canResolvePreset())
    }

    @Test fun resolverNameRetainsUserImportedNamesAcrossLocales() {
        for (strings in locales) {
            assertEquals(firstReady.name, strings.resolverName(firstReady))
            assertEquals(secondReady.name, strings.resolverName(secondReady))
            assertEquals(custom.name, strings.resolverName(custom))
        }
    }

    @Test fun sixLocalesDistinguishVerificationAndInitializationFailuresWithoutDisclosingOrigins() {
        val privateNames = MusicSourceSelection.ALL_PLATFORMS.map { it.id.removePrefix("builtin:") }
        for (strings in locales) {
            assertNull(strings.resolverError(ResolverResult.Ready))
            assertNull(strings.resolverError(ResolverResult.Busy))
            assertEquals(strings.wbUi.offlineModeBlocked, strings.resolverError(ResolverResult.Offline))
            assertEquals(strings.musicSourceLinkUnavailable, strings.resolverError(ResolverResult.Unavailable))
            val errors = ResolverResult.entries.mapNotNull { strings.resolverError(it) }
            assertEquals(4, errors.distinct().size)
            for (text in errors) {
                assertTrue(text.isNotBlank())
                assertFalse("://" in text)
                assertFalse(privateNames.any { text.contains(it, ignoreCase = true) })
            }
        }
        for (result in listOf(ResolverResult.Changed, ResolverResult.Invalid)) {
            assertEquals(6, locales.mapNotNull { it.resolverError(result) }.distinct().size)
        }
    }

    @Test fun catalogSourceLabelUsesAnonymousCodesForBuiltinsAndOwnNamesForCustomSources() {
        val namedCustom = MusicSourceConfig(
            id = "my-custom-source",
            name = "极光曲库",
            origin = "https://music.example.com",
            searchPath = "/search",
            playPath = "/play",
            downloadPath = "/download",
            recordingPath = null,
        )
        val unnamedCustom = namedCustom.copy(id = "unnamed", name = "   ")
        val privateNames = MusicSourceSelection.ALL_PLATFORMS.map { it.id.removePrefix("builtin:") }
        for (strings in locales) {
            for (builtin in MusicSourceSelection.ALL_BUILTINS) {
                val label = strings.catalogSourceLabel(builtin)
                assertTrue(label.contains(builtin.displayCode))
                assertFalse(privateNames.any { label.contains(it, ignoreCase = true) })
            }
            assertEquals("极光曲库", strings.catalogSourceLabel(namedCustom))
            assertEquals("music.example.com", strings.catalogSourceLabel(unnamedCustom))
        }
    }
}
