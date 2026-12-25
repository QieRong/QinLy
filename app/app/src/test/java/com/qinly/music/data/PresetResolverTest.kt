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
    private val customA = LxSourceEntry(id = "lx:custom-a", name = "自选 A", platforms = listOf("kw", "wy"))
    private val customB = LxSourceEntry(id = "lx:custom-b", name = "自选 B", platforms = listOf("kg"))
    private val locales = listOf(ZhStrings, ZhHantStrings, EnStrings, JaStrings, KoStrings, EsStrings)

    @Test fun publicBuildHasNoBuiltinPresetsOrChannelsByDefault() {
        val state = MusicSourceSelection()
        assertTrue(PresetResolver.entries.isEmpty())
        assertTrue(state.visibleResolvers.isEmpty())
        assertTrue(state.visibleBuiltins.isEmpty())
        assertTrue(state.lxSources.isEmpty())
        assertNull(state.loadingResolverId)
        assertNull(state.activeLxSource)
        assertNull(state.selected)
        assertFalse(state.hasAnyOnlineSource)
    }

    @Test fun addingUpdatingAndRemovingCustomResolversWorkCleanly() {
        val added = MusicSourceSelection()
            .withResolver(customA, activate = true)
            .withResolver(customB, activate = false)
        assertEquals(listOf(customA, customB), added.visibleResolvers)
        assertEquals(customA, added.activeLxSource)

        val updated = added.withResolver(customB.copy(version = "2"), activate = false)
        assertEquals("2", updated.visibleResolvers.single { it.id == customB.id }.version)
        assertEquals(customA, updated.activeLxSource)

        val deleted = updated.copy(loadingResolverId = customA.id).withoutResolver(customA.id)
        assertEquals(listOf(customB.copy(version = "2")), deleted.visibleResolvers)
        assertNull(deleted.activeLxSourceId)
        assertNull(deleted.loadingResolverId)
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

    @Test fun localizedLabelsRetainUserNamesAndSixLocalesCoverAllErrors() {
        val privateNames = MusicSourceSelection.ALL_PLATFORMS.map { it.id.removePrefix("builtin:") }
        for (strings in locales) {
            assertEquals(customA.name, strings.resolverName(customA))
            assertNull(strings.resolverError(ResolverResult.Ready))
            assertNull(strings.resolverError(ResolverResult.Busy))
            assertEquals(strings.wbUi.offlineModeBlocked, strings.resolverError(ResolverResult.Offline))
            assertEquals(strings.musicSourceLinkUnavailable, strings.resolverError(ResolverResult.Unavailable))
            val errors = ResolverResult.entries.mapNotNull { strings.resolverError(it) }
            assertEquals(5, errors.distinct().size)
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

    @Test fun catalogSourceLabelUsesOwnNamesForCustomSources() {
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
        for (strings in locales) {
            assertEquals("极光曲库", strings.catalogSourceLabel(namedCustom))
            assertEquals("music.example.com", strings.catalogSourceLabel(unnamedCustom))
        }
    }
}
