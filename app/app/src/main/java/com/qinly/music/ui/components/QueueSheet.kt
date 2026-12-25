package com.qinly.music.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import com.qinly.music.data.Track
import com.qinly.music.data.SongEdits
import com.qinly.music.i18n.ExtraStrings
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.ui.Hints
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import kotlin.math.roundToInt

private val ROW_HEIGHT = 64.dp

/**
 * 播放队列。底部弹层，不是独立页面。
 *
 * 两种手势分轴，互不抢占：
 * - **长按后上下拖** = 排序。每个事件最多换一行，随机时只交换待播项。
 * - **左滑** = 移除。移除当前项时保留播停意图，其他项不动播放器。
 *
 * 当前曲目用「绿色文字 + 左侧竖条 + 律动指示」三重标记，不靠单一颜色。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueSheet(
    palette: Palette,
    queue: List<Track>,
    currentIndex: Int,
    isShuffled: Boolean,
    nextShuffleTitle: String?,
    listState: LazyListState,
    isPlaying: Boolean,
    onSelect: (String) -> Unit,
    onMove: (String, Int) -> Boolean,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit,
    useSideDrawer: Boolean = rememberWindowMetrics().useSideQueueDrawer,
) {
    val s = LocalStrings.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var dragIndex by remember { mutableIntStateOf(-1) }
    var fingerY by remember { mutableFloatStateOf(0f) }
    val rowPx = with(LocalDensity.current) { ROW_HEIGHT.toPx() }
    val edgePx = with(LocalDensity.current) { 48.dp.toPx() }
    val firstMovableIndex = if (isShuffled) currentIndex + 1 else 0
    val lastIndex by rememberUpdatedState(queue.lastIndex)
    val move by rememberUpdatedState(onMove)

    fun endDrag() {
        draggingId = null
        dragIndex = -1
        dragOffset = 0f
    }

    fun dragBy(distance: Float) {
        val id = draggingId ?: return
        val minOffset = if (dragIndex > firstMovableIndex) -rowPx else 0f
        val maxOffset = if (dragIndex < lastIndex) rowPx else 0f
        dragOffset = (dragOffset + distance).coerceIn(minOffset, maxOffset)
        val step = when {
            dragOffset >= rowPx * 0.7f -> 1
            dragOffset <= -rowPx * 0.7f -> -1
            else -> 0
        }
        if (step == 0) return
        // 快拖及滚动每帧最多交换一行，曲目已切走或被移除时由控制器拒绝移动。
        if (move(id, step)) {
            dragIndex += step
            dragOffset -= step * rowPx
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        } else {
            endDrag()
        }
    }

    LaunchedEffect(draggingId, isShuffled, firstMovableIndex, rowPx) {
        if (draggingId == null) return@LaunchedEffect
        var lastFrame = withFrameNanos { it }
        while (draggingId != null) {
            val frame = withFrameNanos { it }
            val seconds = ((frame - lastFrame) / 1_000_000_000f).coerceAtMost(0.05f)
            lastFrame = frame
            val viewportHeight = listState.layoutInfo.viewportSize.height
            val edge = when {
                fingerY < edgePx && dragIndex > firstMovableIndex -> (fingerY - edgePx) / edgePx
                fingerY > viewportHeight - edgePx && dragIndex < lastIndex ->
                    (fingerY - viewportHeight + edgePx) / edgePx
                else -> 0f
            }
            if (edge != 0f) {
                dragBy(listState.scrollBy(edge.coerceIn(-1f, 1f) * rowPx * 7f * seconds))
            }
        }
    }

    LaunchedEffect(isShuffled) {
        if (isShuffled && currentIndex > 0) listState.scrollToItem(currentIndex)
    }
    LaunchedEffect(isShuffled, currentIndex) {
        if (isShuffled && currentIndex == 0) listState.scrollToItem(0)
    }

    @Composable
    fun QueueBody(fillHeight: Boolean) {
        Box(if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
        var landing by remember { mutableIntStateOf(-1) }
        val maxListHeight = (LocalConfiguration.current.screenHeightDp * 0.56f).dp.coerceIn(220.dp, 540.dp)

        Column(if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s.queue, style = AppTypography.displaySmall, color = palette.onBackground)
                    Text(
                        s.queueCount(queue.size),
                        style = AppTypography.bodySmall,
                        color = palette.onBackgroundMuted,
                    )
                    if (nextShuffleTitle != null) {
                        Text(
                            "${s.next} · $nextShuffleTitle",
                            style = AppTypography.bodySmall,
                            color = palette.onBackground,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                // 定位当前曲目：放在标题栏而不是浮动层——浮在列表上会被行抢命中
                if (currentIndex >= 0) {
                    IconAction(
                        icon = Lucide.LocateFixed,
                        palette = palette,
                        contentDescription = s.locateCurrent,
                        onClick = {
                            scope.launch {
                                val vp = listState.layoutInfo.viewportSize.height
                                landing = currentIndex
                                listState.animateScrollToItem(
                                    currentIndex,
                                    -(vp / 2 - rowPx / 2).toInt(),
                                )
                                kotlinx.coroutines.delay(700)
                                landing = -1
                            }
                        },
                        tint = palette.accent,
                    )
                }
                IconAction(Lucide.X, palette, s.close, onClick = onDismiss)
            }
            Hairline(palette)

            val listContainerMod = if (fillHeight) {
                Modifier.weight(1f).fillMaxWidth()
            } else {
                Modifier.heightIn(min = 200.dp, max = maxListHeight)
            }
            Box(listContainerMod) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().pointerInput(isShuffled, firstMovableIndex, rowPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val hold = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                            val item = listState.layoutInfo.visibleItemsInfo.firstOrNull {
                                hold.position.y >= it.offset && hold.position.y < it.offset + it.size
                            } ?: return@awaitEachGesture
                            if (item.index < firstMovableIndex) return@awaitEachGesture

                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            draggingId = item.key as String
                            dragIndex = item.index
                            fingerY = hold.position.y
                            dragOffset = 0f
                            try {
                                // 长按后先消费移动，避免列表顶端下拖被弹层当成关闭手势。
                                while (draggingId != null) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == hold.id } ?: break
                                    change.consume()
                                    if (!change.pressed) break
                                    val dy = change.position.y - fingerY
                                    fingerY = change.position.y
                                    dragBy(dy)
                                }
                            } finally {
                                endDrag()
                            }
                        }
                    },
                ) {
                    itemsIndexed(queue, key = { _, track -> track.id }) { index, track ->
                        val dragging = draggingId == track.id
                        QueueRow(
                            palette = palette,
                            track = track,
                            index = index,
                            active = index == currentIndex,
                            isPlaying = isPlaying,
                            dragging = dragging,
                            dragOffset = if (dragging) dragOffset else 0f,
                            canMoveUp = index > firstMovableIndex,
                            canMoveDown = index >= firstMovableIndex && index < queue.lastIndex,
                            onMove = { step -> onMove(track.id, step) },
                            onSelect = { onSelect(track.id) },
                            onRemove = { onRemove(track.id) },
                            landing = landing == index,
                            modifier = Modifier.animateItem(
                                fadeInSpec = null,
                                placementSpec = if (dragging) null else tween(170),
                                fadeOutSpec = null,
                            ),
                        )
                    }
                }
                ThinScrollbar(
                    listState = listState,
                    palette = palette,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 2.dp),
                )
            }
        }
        // 对话框覆盖了主界面提示层，撤销入口需要在当前窗口内可见且可点击。
        val hint by Hints.state.collectAsState()
        if (hint?.message == ExtraStrings.current.removedFromQueue) {
            HintHost(palette, Modifier.align(Alignment.BottomCenter).padding(12.dp))
        }
        }
    }

    if (useSideDrawer) {
        // 宽屏/平板 S4：右侧全高停靠抽屉，复用同一队列手势与状态，点击左侧遮罩关闭。
        val drawerWidth = (LocalConfiguration.current.screenWidthDp * 0.48f).dp.coerceIn(320.dp, 420.dp)
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(palette.onBackground.copy(alpha = 0.24f))
                        .clickable(onClick = onDismiss)
                )
                Row(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .width(drawerWidth)
                        .fillMaxHeight()
                        .background(palette.background)
                        .systemBarsPadding(),
                ) {
                    VerticalDivider(color = palette.divider)
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        QueueBody(fillHeight = true)
                    }
                }
            }
        }
    } else {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            containerColor = palette.background,
            contentColor = palette.onBackground,
        ) {
            QueueBody(fillHeight = false)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QueueRow(
    palette: Palette,
    track: Track,
    index: Int,
    active: Boolean,
    isPlaying: Boolean,
    dragging: Boolean,
    dragOffset: Float,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMove: (Int) -> Boolean,
    onSelect: () -> Unit,
    onRemove: () -> Unit,
    landing: Boolean,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    val extra = ExtraStrings.current
    val remove by rememberUpdatedState(onRemove)
    val rowScope = rememberCoroutineScope()
    val dismissState = rememberSwipeToDismissBoxState(
        positionalThreshold = { distance -> distance * 0.35f },
    )
    val context = LocalContext.current
    val revision by SongEdits.revision.collectAsState()
    val display = remember(track, revision) { SongEdits.get(context, track)?.applyTo(track) ?: track }
    val visualDragOffset = animateFloatAsState(
        targetValue = dragOffset,
        animationSpec = if (dragging) snap() else tween(150),
        label = "queueDragOffset",
    )
    val dragTint by animateFloatAsState(
        targetValue = if (dragging) 0.08f else 0f,
        animationSpec = tween(if (dragging) 120 else 150),
        label = "queueDragTint",
    )
    val dragScale by animateFloatAsState(if (dragging) 1.015f else 1f, tween(140), label = "queueDragScale")

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        // 快速左滑删除后立即复位到 Settled，避免复用的槽位停留在已滑动状态露出背景。
        onDismiss = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) {
                remove()
                rowScope.launch { dismissState.snapTo(SwipeToDismissBoxValue.Settled) }
            }
        },
        modifier = modifier
            .zIndex(if (dragging || visualDragOffset.value != 0f) 1f else 0f)
            .drawWithContent {
                drawContent()
                if (dragging) {
                    // 插入线锚定排序后的槽位，行本身随指尖移动。
                    val y = if (dragOffset < 0f) size.height else 0f
                    drawLine(palette.accent, Offset(12.dp.toPx(), y), Offset(size.width - 12.dp.toPx(), y), 2.dp.toPx())
                }
            }
            // 整行一起跟手，纵拖不会露出下面的左滑移除背景。
            .graphicsLayer {
                translationY = visualDragOffset.value
                scaleY = dragScale
            },
        backgroundContent = {
            Row(
                Modifier
                    .fillMaxSize()
                    .background(palette.accent.copy(alpha = 0.16f))
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(s.remove, style = AppTypography.bodyMedium, color = palette.accent)
            }
        },
    ) {
        // 跳转落点：一层短暂的强调底色，等于告诉用户「到了」
        val landingAlpha by androidx.compose.animation.core.animateFloatAsState(
            targetValue = if (landing) 0.14f else 0f,
            animationSpec = androidx.compose.animation.core.tween(500),
            label = "landingAlpha",
        )
        Row(
            Modifier
                .fillMaxWidth()
                .height(ROW_HEIGHT)
                .background(palette.background)
                .background(palette.accent.copy(alpha = maxOf(landingAlpha, dragTint)))
                .semantics {
                    selected = active
                    customActions = buildList {
                        if (canMoveUp) add(CustomAccessibilityAction(extra.moveUp) { onMove(-1) })
                        if (canMoveDown) add(CustomAccessibilityAction(extra.moveDown) { onMove(1) })
                        add(CustomAccessibilityAction(s.remove) { remove(); true })
                    }
                }
                .onPreviewKeyEvent { event ->
                    // 只在松键时执行，避免长按删除或排序造成多次提交。
                    val release = event.type == KeyEventType.KeyUp
                    when {
                        event.key == Key.Delete -> {
                            if (release) remove()
                            true
                        }
                        event.isAltPressed && event.key == Key.DirectionUp && canMoveUp -> !release || onMove(-1)
                        event.isAltPressed && event.key == Key.DirectionDown && canMoveDown -> !release || onMove(1)
                        else -> false
                    }
                }
                .clickable(onClick = onSelect),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .width(2.dp)
                    .height(ROW_HEIGHT)
                    .background(if (active) palette.accent else Color.Transparent)
            )
            Text(
                (index + 1).toString().padStart(2, '0'),
                modifier = Modifier
                    .width(34.dp)
                    .padding(start = 10.dp),
                style = AppTypography.bodySmall,
                color = if (active) palette.accent else palette.onBackgroundMuted,
            )
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 4.dp)
            ) {
                Text(
                    display.title,
                    style = AppTypography.bodyLarge,
                    color = if (active) palette.accent else palette.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOf(display.artist, display.album).filter(String::isNotBlank).joinToString(" · "),
                    style = AppTypography.bodySmall,
                    color = palette.onBackgroundMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (active) {
                PlayingIndicator(palette = palette, active = isPlaying)
            }
            Spacer(Modifier.width(12.dp))
            Text(
                track.duration,
                modifier = Modifier.padding(end = 16.dp),
                style = AppTypography.bodySmall,
                color = palette.onBackgroundMuted,
            )
        }
    }
}
