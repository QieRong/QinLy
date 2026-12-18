package com.qinly.music.ui.components

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollAssistSyncTest {

    @Test
    fun scrollAssistTimingMatchesThinScrollbarExactly() {
        assertEquals(100, ScrollAssistTiming.FADE_IN_MS)
        assertEquals(1_200L, ScrollAssistTiming.HOLD_MS)
        assertEquals(220, ScrollAssistTiming.FADE_OUT_MS)
        assertEquals(ScrollAssistTiming.HOLD_MS, SCROLL_LOCATE_AUTO_HIDE_MS)
        assertEquals(100, ScrollAssistTiming.animationDurationMs(visible = true, reducedMotion = false))
        assertEquals(220, ScrollAssistTiming.animationDurationMs(visible = false, reducedMotion = false))
        assertEquals(0, ScrollAssistTiming.animationDurationMs(visible = true, reducedMotion = true))
        assertEquals(0, ScrollAssistTiming.animationDurationMs(visible = false, reducedMotion = true))
    }

    @Test
    fun draggingScrollbarKeepsAssistActiveUntilReleasedAndHoldElapsed() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val state = ScrollAssistState()
            assertFalse(state.active)

            // 开始拖动滚动条：立刻激活，调用 scheduleHide 也不提前隐藏
            state.onScrollbarDragStart()
            assertTrue(state.active)
            assertTrue(state.draggingScrollbar)
            state.scheduleHide(scope)
            delay(200L)
            assertTrue(state.active)

            // 松手后进入 1200ms 倒计时，中途保持可见，结束后同步淡出
            state.onScrollbarDragEnd(scope)
            assertFalse(state.draggingScrollbar)
            assertTrue(state.active)
            delay(1_350L)
            assertFalse(state.active)
        } finally {
            scope.cancel()
        }
    }
}
