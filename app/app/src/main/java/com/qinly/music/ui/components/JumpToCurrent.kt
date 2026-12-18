package com.qinly.music.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs

internal const val SCROLL_LOCATE_AUTO_HIDE_MS = ScrollAssistTiming.HOLD_MS

/**
 * 统一的「滚动唤出 + 静止自动隐藏」悬浮定位状态判定（纯函数，JVM 单测可覆盖）。
 *
 * - 静止不动且未在滑动唤出窗口内时隐藏，不常驻抢视觉、也无需在列表底部硬加留白黑边；
 * - 滑动列表或拖动右侧细滚动条且当前曲目不在可视区时同帧浮现，停稳 1.2s 后与滚动条同帧淡出；
 * - 回到可视区、进入多选态或切离页面时立即隐藏。
 */
internal fun shouldDisplayLocateFab(
    enabled: Boolean,
    targetIndex: Int,
    targetVisible: Boolean,
    scrolling: Boolean,
    revealActive: Boolean,
): Boolean = enabled && targetIndex >= 0 && !targetVisible && (scrolling || revealActive)

/**
 * 「回到正在播的那首」右下角圆形悬浮准星按钮（双主题高辨识适配）。
 *
 * - 浅色暖纸主题：使用更柔亮的 `surfaceContainerLowest`（96% 不透明）+ `divider` 1dp 细边 + 轻阴影；
 * - 深色夜幕主题：使用抬升层 `surfaceContainerHigh`（96% 不透明）+ 强调色微透细边 + 柔和阴影；
 * - 两套主题下准星图标均为 `palette.accent`，对比度均稳定超过 5:1，且与右侧细滚动条共用 100ms 淡入 / 220ms 淡出节奏。
 */
@Composable
fun JumpToCurrentButton(
    palette: Palette,
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = rememberReducedMotion()
    val duration = ScrollAssistTiming.animationDurationMs(visible = visible, reducedMotion = reducedMotion)
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(duration),
        label = "jumpAlpha",
    )
    val rise by animateDpAsState(
        targetValue = if (visible) 0.dp else 8.dp,
        animationSpec = tween(duration),
        label = "jumpRise",
    )
    if (alpha <= 0.01f) return

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    // 快速连点或按住后移出热区时及时回弹，减少动画模式下无缩放延迟。
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.92f else 1f,
        animationSpec = tween(if (reducedMotion) 0 else 120),
        label = "jumpPressScale",
    )
    val containerColor = if (palette.isDark) {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.96f)
    }
    val borderColor = if (palette.isDark) {
        palette.accent.copy(alpha = 0.34f)
    } else {
        palette.divider
    }

    Surface(
        onClick = onClick,
        enabled = visible,
        interactionSource = interaction,
        modifier = modifier
            .zIndex(2f)
            .offset { IntOffset(0, rise.roundToPx()) }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .alpha(alpha)
            .size(48.dp),
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = if (palette.isDark) 6.dp else 4.dp,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Lucide.LocateFixed,
                contentDescription = LocalStrings.current.locateCurrent,
                tint = palette.accent,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

/**
 * 通用歌曲列表「与右侧细滚动条同帧同步显隐」悬浮定位控制器（供本地音乐页与各类歌单页统一复用）。
 */
@Composable
internal fun ScrollLocateCurrentFab(
    palette: Palette,
    listState: LazyListState,
    targetIndex: Int,
    lastIndex: Int,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    scrollAssist: ScrollAssistState? = null,
    onLandingChange: (Int) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val rowPx = with(LocalDensity.current) { TRACK_ROW_HEIGHT.toPx() }
    val assist = scrollAssist ?: rememberScrollAssistState(listState)
    var locateJob by remember { mutableStateOf<Job?>(null) }

    val targetVisible by remember(targetIndex, listState) {
        derivedStateOf {
            targetIndex >= 0 && listState.layoutInfo.visibleItemsInfo.any { it.index == targetIndex }
        }
    }

    val visible = shouldDisplayLocateFab(
        enabled = enabled,
        targetIndex = targetIndex,
        targetVisible = targetVisible,
        scrolling = listState.isScrollInProgress || assist.draggingScrollbar,
        revealActive = assist.active,
    )

    JumpToCurrentButton(
        palette = palette,
        visible = visible,
        onClick = {
            // 快速连点取消前一次定位协程，只执行最新目标滚动并立即收起悬浮按钮。
            locateJob?.cancel()
            locateJob = scope.launch {
                val vp = listState.layoutInfo.viewportSize.height
                if (targetIndex !in 0..lastIndex) return@launch
                val delta = targetIndex - listState.firstVisibleItemIndex
                if (abs(delta) > 8) {
                    val coarse = if (delta > 0) (targetIndex - 8).coerceAtLeast(0)
                    else (targetIndex + 8).coerceAtMost(lastIndex)
                    listState.scrollToItem(coarse)
                }
                onLandingChange(targetIndex)
                listState.animateScrollToItem(targetIndex, -(vp / 2 - rowPx / 2).toInt())
                delay(400)
                onLandingChange(-1)
            }
        },
        modifier = modifier,
    )
}
