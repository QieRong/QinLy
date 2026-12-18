package com.qinly.music.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.qinly.music.ui.theme.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 细滚动条：4dp 宽，强调色 thumb，低对比度轨道。
 *
 * 三条规则，缺一条都会让「拖一下」变成「点不动」：
 * 1. 静止不占位。只有滚动中或刚停手 1.2 秒内才存在，其它时候不挡列表右侧的点击。
 * 2. 显示期间可抓。手指落在右侧 12dp 内即接管——按在 thumb 上保持相对位置，
 *    按在轨道空白处则让 thumb 中心吸附到手指（iOS 的做法，不会跳一大截）。
 * 3. 拖动期间以手指为准。绘制进度用本地 [dragProgress]，不跟列表状态，
 *    否则列表每帧回写会让 thumb 抖；拖到底/顶则停在边上，不越界。
 *
 * 动效：按下 thumb 4dp→5.5dp（120ms），松手先停 1.2 秒再 220ms 淡出，
 * 这样「拖一下看看」不会刚抬手就消失。
 */
@Composable
fun ThinScrollbar(
    listState: LazyListState,
    palette: Palette,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
) {
    ThinScrollbarInternal(listState = listState, palette = palette, modifier = modifier, interactive = interactive, assist = null)
}

@Composable
internal fun ThinScrollbarInternal(
    listState: LazyListState,
    palette: Palette,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    assist: ScrollAssistState? = null,
) {
    val scope = rememberCoroutineScope()
    val ownAssist = assist ?: rememberScrollAssistState(listState)
    var dragProgress by remember { mutableStateOf<Float?>(null) }
    // 快速甩动时一帧会产生好几个目标位置。这里只留最后一个，
    // 旧目标被 collectLatest 取消，不会排成一串让列表追着手指跑。
    var pendingTarget by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(listState) {
        snapshotFlow { pendingTarget }
            .filterNotNull()
            .collectLatest { target -> listState.scrollToItem(target) }
    }

    // 仅在组合阶段监听是否可滚；滚动像素进度推迟到 Canvas 绘制阶段读取，120Hz 滑行全程 0 重组。
    val scrollable by remember(listState) {
        derivedStateOf { listState.canScrollBackward || listState.canScrollForward }
    }
    val readMetrics: () -> Pair<Float, Float> = remember(listState) {
        {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            val shown = info.visibleItemsInfo.size
            val canScroll = listState.canScrollBackward || listState.canScrollForward
            val thumbFraction = if (total > 0 && shown > 0) {
                (shown.toFloat() / total).coerceIn(0.08f, if (canScroll) 0.95f else 1f)
            } else 1f
            val firstVisible = listState.firstVisibleItemIndex
            val firstOffset = listState.firstVisibleItemScrollOffset
            val itemH = info.visibleItemsInfo.firstOrNull()?.size?.toFloat()?.coerceAtLeast(1f) ?: 1f
            val scrolled = ((firstVisible + firstOffset / itemH) / total.coerceAtLeast(1)).coerceIn(0f, 1f)
            val progress = if (!listState.canScrollForward) 1f
            else (scrolled / (1f - thumbFraction).coerceAtLeast(0.0001f)).coerceIn(0f, 1f)
            thumbFraction to progress
        }
    }

    ScrollbarVisual(
        palette = palette,
        modifier = modifier,
        alphaTarget = if (ownAssist.active) 1f else 0f,
        readMetrics = readMetrics,
        dragProgressProvider = { dragProgress },
        dragging = ownAssist.draggingScrollbar,
        scrollable = scrollable,
        interactive = interactive,
        onDragStart = { ownAssist.onScrollbarDragStart() },
        onDragProgress = { fraction ->
            dragProgress = fraction
            val count = listState.layoutInfo.totalItemsCount
            if (count > 0) {
                pendingTarget = (fraction * count).roundToInt().coerceIn(0, count - 1)
            }
        },
        onDragEnd = {
            // 松手即停：滚动条是绝对定位，不给惯性，避免「甩出去拉不住」
            dragProgress = null
            ownAssist.onScrollbarDragEnd(scope)
        },
    )
}

/** 普通 Column + verticalScroll 的滚动条，手势与动效同上。 */
@Composable
fun ThinScrollbar(
    scrollState: ScrollState,
    palette: Palette,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var visible by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableStateOf<Float?>(null) }
    var hideJob by remember { mutableStateOf<Job?>(null) }
    var pendingScroll by remember { mutableStateOf<Int?>(null) }

    fun reveal() {
        hideJob?.cancel()
        hideJob = null
        visible = true
    }

    fun scheduleHide() {
        if (dragging) return
        hideJob?.cancel()
        hideJob = scope.launch {
            delay(1200)
            visible = false
        }
    }

    LaunchedEffect(scrollState) {
        snapshotFlow { pendingScroll }
            .filterNotNull()
            .collectLatest { value -> scrollState.scrollTo(value) }
    }

    LaunchedEffect(scrollState) {
        snapshotFlow { scrollState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) reveal() else if (visible) scheduleHide()
        }
    }

    LaunchedEffect(scrollState) {
        var last = scrollState.value
        snapshotFlow { scrollState.value }.collect { value ->
            if (value == last) return@collect
            last = value
            if (!dragging) {
                reveal()
                if (!scrollState.isScrollInProgress) scheduleHide()
            }
        }
    }

    val scrollable by remember(scrollState) { derivedStateOf { scrollState.maxValue > 0 } }
    val readMetrics: () -> Pair<Float, Float> = remember(scrollState) {
        {
            val max = scrollState.maxValue
            val viewport = scrollState.viewportSize
            val thumbFraction = if (max > 0 && viewport > 0) {
                (viewport.toFloat() / (viewport + max)).coerceIn(0.08f, 1f)
            } else 1f
            val progress = if (max > 0) (scrollState.value.toFloat() / max).coerceIn(0f, 1f) else 0f
            thumbFraction to progress
        }
    }

    ScrollbarVisual(
        palette = palette,
        modifier = modifier,
        alphaTarget = if (visible || dragging) 1f else 0f,
        readMetrics = readMetrics,
        dragProgressProvider = { dragProgress },
        dragging = dragging,
        scrollable = scrollable,
        onDragStart = {
            reveal()
            dragging = true
        },
        onDragProgress = { fraction ->
            dragProgress = fraction
            val distance = scrollState.maxValue
            if (distance > 0) {
                pendingScroll = (fraction * distance).roundToInt()
            }
        },
        onDragEnd = {
            dragging = false
            dragProgress = null
            scheduleHide()
        },
    )
}

@Composable
private fun ScrollbarVisual(
    palette: Palette,
    modifier: Modifier,
    alphaTarget: Float,
    readMetrics: () -> Pair<Float, Float>,
    dragProgressProvider: () -> Float?,
    dragging: Boolean,
    scrollable: Boolean,
    interactive: Boolean = true,
    onDragStart: () -> Unit,
    onDragProgress: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val alpha by animateFloatAsState(
        targetValue = alphaTarget,
        animationSpec = tween(if (alphaTarget > 0f) ScrollAssistTiming.FADE_IN_MS else ScrollAssistTiming.FADE_OUT_MS),
        label = "scrollbarAlpha",
    )
    val thumbWidth by animateDpAsState(
        targetValue = if (dragging) 5.5.dp else 4.dp,
        animationSpec = tween(120),
        label = "scrollbarWidth",
    )
    val latestReadMetrics = rememberUpdatedState(readMetrics)

    if (alpha <= 0.01f || !scrollable) return

    Box(
        modifier
            // 触摸区比视觉宽，便于抓住滑块。
            .width(12.dp)
            .fillMaxHeight()
            .padding(vertical = 6.dp)
            .then(if (interactive) Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val trackH = size.height.toFloat()
                    if (trackH <= 0f) return@awaitEachGesture
                    val (curThumbFraction, curProgress) = latestReadMetrics.value()
                    val thumbH = (trackH * curThumbFraction).coerceAtLeast(24.dp.toPx())
                    val maxTravel = (trackH - thumbH).coerceAtLeast(1f)
                    val thumbTop = maxTravel * curProgress
                    // 按在 thumb 上就保持抓握点，按在空白处则把 thumb 中心吸到手指
                    val grab = if (down.position.y in thumbTop..(thumbTop + thumbH)) {
                        down.position.y - thumbTop
                    } else {
                        thumbH / 2f
                    }
                    down.consume()
                    onDragStart()
                    var fraction = ((down.position.y - grab) / maxTravel).coerceIn(0f, 1f)
                    onDragProgress(fraction)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (!change.pressed) break
                        fraction = ((change.position.y - grab) / maxTravel).coerceIn(0f, 1f)
                        change.consume()
                        onDragProgress(fraction)
                    }
                    onDragEnd()
                }
            } else Modifier),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Canvas(
            Modifier
                .width(thumbWidth)
                .fillMaxSize()
        ) {
            // 在绘制阶段延迟读取滚动快照，避免每像素滑行引发父级 Recomposition。
            val (thumbFraction, progress) = readMetrics()
            val shown = dragProgressProvider() ?: progress
            val trackH = size.height
            val thumbH = (trackH * thumbFraction).coerceAtLeast(24.dp.toPx())
            val maxOffset = (trackH - thumbH).coerceAtLeast(0f)
            val top = maxOffset * shown
            val r = CornerRadius(size.width / 2f, size.width / 2f)

            drawRoundRect(
                color = palette.onBackgroundMuted.copy(alpha = 0.30f * alpha),
                topLeft = Offset.Zero,
                size = Size(size.width.coerceAtLeast(1.dp.toPx()), trackH),
                cornerRadius = r,
            )
            drawRoundRect(
                color = palette.accent.copy(alpha = alpha),
                topLeft = Offset(0f, top),
                size = Size(size.width, thumbH),
                cornerRadius = r,
            )
        }
    }
}
