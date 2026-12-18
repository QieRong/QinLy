package com.qinly.music.ui.adaptive

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowMetricsTest {
    @Test fun portraitDoesNotSplitEvenAtTabletWidth() {
        for ((w,h) in listOf(400 to 890, 800 to 1280, 1200 to 1920, 800 to 800)) {
            val metrics = WindowMetrics(w.dp, h.dp, w)
            assertFalse(metrics.showRail || metrics.showSidePlayer || metrics.isTabletPlayer)
            assertFalse(metrics.useTwoPaneDetail || metrics.useTwoPaneSettings || metrics.useSideQueueDrawer)
        }
    }

    @Test fun landscapeKeepsTabletPanesAndCompactPhoneRail() {
        val wide = WindowMetrics(1280.dp, 800.dp, 800)
        assertTrue(wide.showRail && wide.showSidePlayer && wide.isTabletPlayer)
        val short = WindowMetrics(800.dp, 390.dp, 390)
        assertTrue(short.showRail && short.isPhoneLandscape)
        assertFalse(short.showSidePlayer || short.isTabletPlayer)
    }
}
