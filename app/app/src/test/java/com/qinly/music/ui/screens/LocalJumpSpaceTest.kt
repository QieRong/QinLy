package com.qinly.music.ui.screens

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalJumpSpaceTest {
    @Test fun bottomPaddingAlwaysRemainsZeroBecauseFabAutoHides() {
        assertEquals(0.dp, localJumpSpace(false, false, 335, true))
        assertEquals(0.dp, localJumpSpace(false, false, -1, false))
        assertEquals(0.dp, localJumpSpace(false, false, 1, false))
        assertEquals(0.dp, localJumpSpace(true, false, 1, false))
        assertEquals(0.dp, localJumpSpace(false, true, 1, false))
    }

    @Test fun locateActionOnlyAllowedWhenCurrentTrackIsOffScreenAndNotSelecting() {
        assertTrue(shouldShowLocalLocateAction(selecting = false, currentIndex = 1, currentVisible = false))
        assertFalse(shouldShowLocalLocateAction(selecting = false, currentIndex = 1, currentVisible = true))
        assertFalse(shouldShowLocalLocateAction(selecting = true, currentIndex = 1, currentVisible = false))
        assertFalse(shouldShowLocalLocateAction(selecting = false, currentIndex = -1, currentVisible = false))
    }

    @Test fun floatingFabHidesWhenIdleAndAppearsWhileScrollingOrWithinAutoHideWindow() {
        // 静止且未滑动唤出时隐藏
        assertFalse(shouldDisplayLocalJumpFab(false, currentIndex = 20, currentVisible = false, scrolling = false, revealActive = false))
        // 滑动且离屏时立刻显现
        assertTrue(shouldDisplayLocalJumpFab(false, currentIndex = 20, currentVisible = false, scrolling = true, revealActive = false))
        // 停滑但在 1.2s 同步自动隐藏窗口内保持可见以便点击
        assertTrue(shouldDisplayLocalJumpFab(false, currentIndex = 20, currentVisible = false, scrolling = false, revealActive = true))
        // 当前曲目回到屏幕内或进入多选时即使仍在滑动也隐藏
        assertFalse(shouldDisplayLocalJumpFab(false, currentIndex = 20, currentVisible = true, scrolling = true, revealActive = true))
        assertFalse(shouldDisplayLocalJumpFab(true, currentIndex = 20, currentVisible = false, scrolling = true, revealActive = true))
    }
}
