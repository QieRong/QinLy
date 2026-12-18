package com.qinly.music.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** 右侧细滚动条与右下角悬浮定位按钮共享同一套显隐时间轴，确保同帧一起淡入/常亮/淡出。 */
internal object ScrollAssistTiming {
    const val FADE_IN_MS: Int = 100
    const val HOLD_MS: Long = 1_200L
    const val FADE_OUT_MS: Int = 220

    fun animationDurationMs(visible: Boolean, reducedMotion: Boolean): Int = when {
        reducedMotion -> 0
        visible -> FADE_IN_MS
        else -> FADE_OUT_MS
    }
}

/**
 * 列表辅助控件共享显隐控制器（ThinScrollbar + ScrollLocateCurrentFab 唯一真相源）：
 * - 列表滚动或拖动滚动条时立刻显形并取消隐藏倒计时；
 * - 拖动滚动条期间保持常亮，绝不中途消失；
 * - 停稳后共享唯一 1200ms 倒计时，归零后同一帧 220ms 淡出。
 */
@Stable
internal class ScrollAssistState {
    var visible by mutableStateOf(false)
        private set
    var draggingScrollbar by mutableStateOf(false)
        private set
    private var hideJob: Job? = null

    val active: Boolean
        get() = visible || draggingScrollbar

    fun reveal() {
        hideJob?.cancel()
        hideJob = null
        visible = true
    }

    fun scheduleHide(scope: CoroutineScope) {
        if (draggingScrollbar) return
        hideJob?.cancel()
        hideJob = scope.launch {
            delay(ScrollAssistTiming.HOLD_MS)
            if (!draggingScrollbar) visible = false
        }
    }

    fun onScrollbarDragStart() {
        draggingScrollbar = true
        reveal()
    }

    fun onScrollbarDragEnd(scope: CoroutineScope) {
        draggingScrollbar = false
        scheduleHide(scope)
    }

    fun dismissNow() {
        hideJob?.cancel()
        hideJob = null
        if (!draggingScrollbar) visible = false
    }
}

@Composable
internal fun rememberScrollAssistState(listState: LazyListState): ScrollAssistState {
    val scope = rememberCoroutineScope()
    val state = remember(listState) { ScrollAssistState() }

    // 快速连续甩动只保留最后一次停稳后的 1200ms 倒计时，绝不堆积旧协程导致提前淡出。
    LaunchedEffect(listState, state) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) state.reveal() else if (state.visible) state.scheduleHide(scope)
        }
    }
    LaunchedEffect(listState, state) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .drop(1)
            .collect {
                state.reveal()
                if (!listState.isScrollInProgress && !state.draggingScrollbar) {
                    state.scheduleHide(scope)
                }
            }
    }
    return state
}
