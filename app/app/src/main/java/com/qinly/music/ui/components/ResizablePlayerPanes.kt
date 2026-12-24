package com.qinly.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.qinly.music.data.AppPrefs
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.ui.theme.MotionSpec
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 计算平板双栏分隔缝双击复位目标比例：优先均分 50%，并受当前窗口最小栏宽边界钳位。 */
internal fun computeSplitResetRatio(low: Float, high: Float): Float =
    0.50f.coerceIn(minOf(low, high), maxOf(low, high))

@Composable
internal fun ResizablePlayerPanes(
    palette: Palette,
    stacked: Boolean,
    modifier: Modifier = Modifier,
    cover: @Composable () -> Unit,
    lyrics: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember(context) { AppPrefs.prefs(context) }
    val key = if (stacked) "player_split_vertical" else "player_split_horizontal"
    val initialRatio = remember(key) { prefs.getFloat(key, if (stacked) 0.50f else 0.535f) }
    val ratioAnim = remember(key) { Animatable(initialRatio) }
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotion()
    val latestLyrics by rememberUpdatedState(lyrics)
    val lyricContent = remember { movableContentOf { latestLyrics() } }
    val label = LocalStrings.current.resizePlayerPanes

    BoxWithConstraints(modifier) {
        val space = ((if (stacked) maxHeight else maxWidth) - 48.dp).coerceAtLeast(1.dp)
        val pixels = with(LocalDensity.current) { space.toPx() }
        val low = minOf(if (stacked) 352.dp else 264.dp, space * 0.63f) / space
        val high = 1f - minOf(if (stacked) 172.dp else 152.dp, space * 0.35f) / space
        val split = ratioAnim.value.coerceIn(low, high)
        val interaction = remember { MutableInteractionSource() }
        val dragging by interaction.collectIsDraggedAsState()
        val pressed by interaction.collectIsPressedAsState()
        var tapPressed by remember { mutableStateOf(false) }
        val active = dragging || pressed || tapPressed

        LaunchedEffect(low, high) {
            val clamped = ratioAnim.value.coerceIn(low, high)
            if (clamped != ratioAnim.value) ratioAnim.snapTo(clamped)
        }

        val gripColor by animateColorAsState(
            targetValue = if (active) palette.accent else palette.onBackgroundMuted.copy(alpha = 0.28f),
            animationSpec = tween(if (reducedMotion) 0 else 140),
            label = "splitGripColor",
        )
        val guideAlpha by animateFloatAsState(
            targetValue = if (active) 0.55f else 0f,
            animationSpec = tween(if (reducedMotion) 0 else 150),
            label = "splitGuideAlpha",
        )

        fun save(value: Float) {
            prefs.edit().putFloat(key, value.coerceIn(low, high)).apply()
        }

        val handle: @Composable () -> Unit = {
            Box(
                (if (stacked) Modifier.fillMaxWidth().height(48.dp) else Modifier.width(48.dp).fillMaxHeight())
                    .pointerInput(key, low, high, reducedMotion) {
                        // 快速双击平滑复位至 50/50；若用户立即上手拖动，snapTo 自动打断复位动画直跟手指。
                        detectTapGestures(
                            onPress = {
                                tapPressed = true
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    tapPressed = false
                                }
                            },
                            onDoubleTap = {
                                val target = computeSplitResetRatio(low, high)
                                save(target)
                                scope.launch {
                                    if (reducedMotion) {
                                        ratioAnim.snapTo(target)
                                    } else {
                                        ratioAnim.animateTo(target, tween(240, easing = MotionSpec.SoftDecelerate))
                                    }
                                }
                            },
                        )
                    }
                    .draggable(
                        orientation = if (stacked) Orientation.Vertical else Orientation.Horizontal,
                        // 快速拖动直接 snapTo 跟手零滞后，撞到边界即停；不在每个指针事件写偏好。
                        state = rememberDraggableState { delta ->
                            val next = (ratioAnim.value.coerceIn(low, high) + delta / pixels).coerceIn(low, high)
                            scope.launch { ratioAnim.snapTo(next) }
                        },
                        interactionSource = interaction,
                        onDragStopped = { save(ratioAnim.value) },
                    )
                    .semantics {
                        contentDescription = label
                        stateDescription = "${(split * 100).roundToInt()}%"
                        progressBarRangeInfo = ProgressBarRangeInfo(split, low..high)
                        setProgress { value ->
                            val clamped = value.coerceIn(low, high)
                            scope.launch { ratioAnim.snapTo(clamped) }
                            save(clamped)
                            true
                        }
                    }
                    .focusable(),
                contentAlignment = Alignment.Center,
            ) {
                // 常态去除通长分割线，仅在按住或拖动时淡入居中参考线，保持双栏呼吸感。
                if (guideAlpha > 0.01f) {
                    Box(
                        (if (stacked) Modifier.fillMaxWidth().height(1.dp) else Modifier.width(1.dp).fillMaxHeight())
                            .background(palette.accent.copy(alpha = guideAlpha)),
                    )
                }
                Box(
                    (if (stacked) Modifier.size(28.dp, 3.dp) else Modifier.size(3.dp, 28.dp))
                        .background(gripColor, CircleShape),
                )
            }
        }
        if (stacked) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.height(space * split).fillMaxWidth().clipToBounds()) { cover() }
                handle()
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) { lyricContent() }
            }
        } else {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(space * split).fillMaxHeight().clipToBounds()) { cover() }
                handle()
                Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) { lyricContent() }
            }
        }
    }
}
