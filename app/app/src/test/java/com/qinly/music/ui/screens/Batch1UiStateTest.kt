package com.qinly.music.ui.screens

import com.qinly.music.i18n.EnStrings
import com.qinly.music.i18n.EsStrings
import com.qinly.music.i18n.JaStrings
import com.qinly.music.i18n.KoStrings
import com.qinly.music.i18n.ZhHantStrings
import com.qinly.music.i18n.ZhStrings
import com.qinly.music.i18n.listeningStats
import com.qinly.music.ui.components.computeSplitResetRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Batch1UiStateTest {

    @Test
    fun computeSplitResetRatioCentersAt50PercentAndClampsToWindowBounds() {
        assertEquals(0.50f, computeSplitResetRatio(0.30f, 0.70f), 0.0001f)
        assertEquals(0.55f, computeSplitResetRatio(0.55f, 0.75f), 0.0001f)
        assertEquals(0.45f, computeSplitResetRatio(0.25f, 0.45f), 0.0001f)
        // 反序参数同样安全钳位
        assertEquals(0.50f, computeSplitResetRatio(0.68f, 0.32f), 0.0001f)
    }

    @Test
    fun discoverSessionIsolatesScrollChartsExpandedAndCategoryScrollPerPlatform() {
        val session = DiscoverSession()
        assertEquals(0 to 0, session.browseScroll("wy"))
        assertFalse(session.isChartsExpanded("wy"))

        session.saveBrowseScroll("wy", 6, 148)
        session.setChartsExpanded("wy", true)
        session.saveCategoryScroll("wy:cat", 4, 32)

        session.saveBrowseScroll("kw", 2, 12)
        session.setChartsExpanded("kw", false)
        session.saveCategoryScroll("kw:cat", 1, 8)

        assertEquals(6 to 148, session.browseScroll("wy"))
        assertTrue(session.isChartsExpanded("wy"))
        assertEquals(4 to 32, session.categoryScroll("wy:cat"))

        assertEquals(2 to 12, session.browseScroll("kw"))
        assertFalse(session.isChartsExpanded("kw"))
        assertEquals(1 to 8, session.categoryScroll("kw:cat"))

        // 负值坐标自动夹紧到 0
        session.saveBrowseScroll("wy", -5, -10)
        assertEquals(0 to 0, session.browseScroll("wy"))
    }

    @Test
    fun listeningStatsDurationFormattingWorksAcrossAllSixLocales() {
        val locales = listOf(ZhStrings, ZhHantStrings, EnStrings, JaStrings, KoStrings, EsStrings)
        for (locale in locales) {
            val ls = locale.listeningStats
            assertTrue(ls.formatDuration(0L).isNotBlank())
            assertTrue(ls.formatDuration(45L).isNotBlank())
            assertTrue(ls.formatDuration(60L).isNotBlank())
            assertTrue(ls.formatDuration(125L).isNotBlank())
            assertTrue(ls.peakHourSummary(23).contains("23:00–00:00"))
        }
        assertEquals("45 分钟", ZhStrings.listeningStats.formatDuration(45L))
        assertEquals("2 小时", ZhStrings.listeningStats.formatDuration(120L))
        assertEquals("2 小时 5 分钟", ZhStrings.listeningStats.formatDuration(125L))
        assertEquals("2h 5m", EnStrings.listeningStats.formatDuration(125L))
    }
}
