package com.qinly.music.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qinly.music.data.AppPrefs
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.wbUi
import com.qinly.music.playback.LyricLine
import com.qinly.music.playback.LyricRecenterState
import com.qinly.music.playback.LyricScrollPolicy
import com.qinly.music.playback.Lyrics
import com.qinly.music.playback.PlaybackController
import com.qinly.music.i18n.ActionText
import com.qinly.music.ui.Hints
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.screens.LyricModeToggle
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay

@Composable
internal fun LyricsPane(
    palette: Palette,
    trackId: String,
    lines: List<LyricLine>,
    plain: List<String>,
    positionMs: Long? = null,
    lyricOffsetMs: Long = 0L,
    matching: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    canSeek: Boolean,
    onPlayLine: (Long) -> Unit,
    onImport: () -> Unit,
    onSelectFolder: () -> Unit,
    importFailed: Boolean,
    onOpenWorkbench: (() -> Unit)? = null,
) {
    val s = LocalStrings.current
    val wb = s.wbUi
    val noSeek = com.qinly.music.i18n.ExtraStrings.current.noSeek
    val context = LocalContext.current
    val actions = ActionText.current
    val reducedMotion = rememberReducedMotion()
    val showTranslation by remember(context) { AppPrefs.lyricTranslationFlow(context) }.collectAsState()
    val showRomaji by remember(context) { AppPrefs.lyricRomajiFlow(context) }.collectAsState()
    val livePos by PlaybackController.position.collectAsStateWithLifecycle()
    val effectivePositionMs = positionMs ?: livePos.positionFor(trackId)
    val lyricPositionMs = LyricScrollPolicy.effectivePositionMs(effectivePositionMs, lyricOffsetMs)
    val list = rememberLazyListState()
    var recenterState by remember(trackId, lines) { mutableStateOf(LyricRecenterState()) }
    var programmaticScrolling by remember(trackId, lines) { mutableStateOf(false) }
    val outside = remember { MutableInteractionSource() }
    val timed = lines.isNotEmpty()
    val hasRomaji = remember(lines) { Lyrics.hasRomaji(lines) }
    val hasTranslation = remember(lines) { Lyrics.hasTranslation(lines) }
    val current = Lyrics.indexAt(lines, lyricPositionMs)
    fun collapse() { onExpandedChange(false); recenterState = recenterState.onManualRecenter() }
    BackHandler(enabled = expanded) { collapse() }
    // 快速拖动/甩动只浏览，惯性停稳 1.2 秒后递增 recenterTick 强制平滑回当前句；点句或定位图标立即回跟。
    LaunchedEffect(list, timed) {
        if (!timed) return@LaunchedEffect
        list.interactionSource.interactions.collect {
            if (it is DragInteraction.Start) {
                recenterState = recenterState.onUserScrollStart()
                onExpandedChange(true)
            }
        }
    }
    LaunchedEffect(outside, timed) {
        if (!timed) return@LaunchedEffect
        outside.interactions.collect {
            if (it is DragInteraction.Start) {
                recenterState = recenterState.onUserScrollStart()
                onExpandedChange(true)
            }
        }
    }
    LaunchedEffect(list, timed) {
        if (!timed) return@LaunchedEffect
        snapshotFlow { list.isScrollInProgress }.collect { scrolling ->
            if (scrolling && !programmaticScrolling) {
                recenterState = recenterState.onUserScrollStart()
            }
        }
    }
    LaunchedEffect(recenterState.browsing, list.isScrollInProgress, timed) {
        if (timed && recenterState.browsing && !list.isScrollInProgress) {
            delay(LyricScrollPolicy.RECENTER_DELAY_MS)
            recenterState = recenterState.onIdleRecenterTimeout()
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (hasRomaji || hasTranslation || (expanded && timed) || onOpenWorkbench != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (hasRomaji) {
                    LyricModeToggle(
                        icon = Lucide.Type,
                        checked = showRomaji,
                        palette = palette,
                        contentDescription = s.toggleRomaji,
                        onCheckedChange = {
                            AppPrefs.setShowLyricRomaji(context, it)
                            Hints.show(if (it) actions.readingOn else actions.readingOff)
                        },
                    )
                }
                if (hasTranslation) {
                    LyricModeToggle(
                        icon = Lucide.Languages,
                        checked = showTranslation,
                        palette = palette,
                        contentDescription = s.toggleTranslation,
                        onCheckedChange = {
                            AppPrefs.setShowLyricTranslation(context, it)
                            Hints.show(if (it) actions.translationOn else actions.translationOff)
                        },
                    )
                }
                if (expanded && recenterState.browsing && timed) {
                    IconAction(Lucide.LocateFixed, palette, s.followLyrics, tint = palette.accent,
                        onClick = { recenterState = recenterState.onManualRecenter() })
                }
                if (onOpenWorkbench != null) {
                    IconAction(
                        icon = Lucide.SlidersHorizontal,
                        palette = palette,
                        contentDescription = wb.lyricWorkbenchTitle,
                        tint = if (lyricOffsetMs != 0L) palette.accent else palette.onBackgroundMuted,
                        onClick = onOpenWorkbench,
                    )
                }
                // 回跟按钮临时出现时保持歌词视口高度，拖动中不跳行。
                if (expanded && timed && !recenterState.browsing && !hasRomaji && !hasTranslation && onOpenWorkbench == null) Spacer(Modifier.height(48.dp))
            }
        }
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().clickable(
                onClickLabel = if (expanded) s.collapseLyrics else s.lyrics,
            ) { if (expanded) collapse() else onExpandedChange(true) },
            contentAlignment = Alignment.Center,
        ) {
            if (!timed && plain.isEmpty()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(when { importFailed -> s.invalidLyrics; matching -> s.matchingLyrics; else -> s.noLyrics },
                        color = palette.onBackgroundMuted, style = AppTypography.bodyLarge)
                    if (!matching) {
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onSelectFolder, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(s.chooseLyricsFolder, color = palette.accent)
                        }
                        TextButton(onClick = onImport, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(s.importLyrics, color = palette.accent)
                        }
                    }
                }
            } else {
                val height = if (expanded) maxHeight else minOf(maxHeight, 336.dp)
                val pad = ((height - 48.dp) / 2).coerceAtLeast(0.dp)
                val rowPx = with(LocalDensity.current) { 48.dp.roundToPx() }
                // 正常切行或松手 1.2s 回正时平滑滚动；拖动分隔线引起 height 连续变化时分开处理，避免每帧重启动画抖动。
                LaunchedEffect(current, lines, recenterState.browsing, recenterState.recenterTick, rowPx) {
                    if (timed && !recenterState.browsing) {
                        val index = current.coerceAtLeast(0)
                        val measured = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.size ?: rowPx
                        programmaticScrolling = true
                        try {
                            list.animateScrollToItem(index, (measured - rowPx) / 2)
                        } finally {
                            programmaticScrolling = false
                        }
                    }
                }
                LaunchedEffect(height) {
                    if (timed && !recenterState.browsing) {
                        val index = current.coerceAtLeast(0)
                        val measured = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.size ?: rowPx
                        programmaticScrolling = true
                        try {
                            list.scrollToItem(index, (measured - rowPx) / 2)
                        } finally {
                            programmaticScrolling = false
                        }
                    }
                }
                // 字区外的留白同样可以开始拖动；前景列表保留原生滚动与无障碍节点。
                Box(Modifier.fillMaxSize().scrollable(list, Orientation.Vertical,
                    reverseDirection = true, interactionSource = outside))
                Box(Modifier.fillMaxWidth().height(height)) {
                    // 离屏 DstIn 透明渐隐保留底部封面氛围光晕，避免平板宽屏歌词上下边缘出现色块断层。
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                            .drawWithContent {
                                drawContent()
                                val fadePx = 36.dp.toPx().coerceAtMost(size.height * 0.25f)
                                val opaqueMask = palette.onBackground.copy(alpha = 1f)
                                val clearMask = palette.onBackground.copy(alpha = 0f)
                                if (list.canScrollBackward && fadePx > 0f) {
                                    drawRect(
                                        brush = Brush.verticalGradient(
                                            colors = listOf(clearMask, opaqueMask),
                                            startY = 0f,
                                            endY = fadePx,
                                        ),
                                        size = Size(size.width, fadePx),
                                        blendMode = BlendMode.DstIn,
                                    )
                                }
                                if (list.canScrollForward && fadePx > 0f) {
                                    drawRect(
                                        brush = Brush.verticalGradient(
                                            colors = listOf(opaqueMask, clearMask),
                                            startY = size.height - fadePx,
                                            endY = size.height,
                                        ),
                                        topLeft = Offset(0f, size.height - fadePx),
                                        size = Size(size.width, fadePx),
                                        blendMode = BlendMode.DstIn,
                                    )
                                }
                            },
                        state = list,
                        contentPadding = PaddingValues(vertical = if (timed) pad else 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        items(if (timed) lines.size else plain.size) { index ->
                            val active = timed && index == current
                            val ink by animateColorAsState(if (active || !timed) palette.onBackground else palette.onBackgroundMuted,
                                tween(if (reducedMotion) 0 else 180), label = "lyricInk")
                            val scale by animateFloatAsState(
                                targetValue = if (active) 1.03f else 1f,
                                animationSpec = tween(if (reducedMotion) 0 else 220),
                                label = "paneLyricScale",
                            )
                            val action = if (timed) Modifier.clickable(onClickLabel = if (canSeek) s.playLyric else noSeek) {
                                if (!canSeek) {
                                    com.qinly.music.ui.Hints.show(noSeek)
                                    return@clickable
                                }
                                onExpandedChange(true)
                                recenterState = recenterState.onTapLine()
                                onPlayLine(LyricScrollPolicy.seekTargetForLine(lines[index].timeMs, lyricOffsetMs))
                            } else Modifier
                            Column(
                                Modifier
                                    .widthIn(min = 48.dp)
                                    .heightIn(min = 48.dp)
                                    .graphicsLayer { scaleX = scale; scaleY = scale }
                                    .then(action)
                                    .semantics { if (timed) selected = active }
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                val line = if (timed) lines[index] else null
                                val romaji = if (showRomaji) line?.romaji?.takeIf(String::isNotBlank) else null
                                val translation = if (showTranslation) line?.effectiveTranslation else null
                                val primaryTexts = when {
                                    line == null -> listOf(plain[index])
                                    line.effectiveTranslation != null -> listOf(line.primaryText)
                                    else -> line.texts
                                }
                                if (romaji != null) {
                                    Text(
                                        romaji,
                                        style = AppTypography.bodySmall,
                                        color = if (active) ink.copy(alpha = 0.80f) else palette.onBackgroundMuted,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(bottom = 2.dp),
                                    )
                                }
                                primaryTexts.forEach { text ->
                                    Text(text, style = AppTypography.titleMedium, color = ink,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        textAlign = TextAlign.Center)
                                }
                                if (translation != null) {
                                    Text(
                                        translation,
                                        style = AppTypography.bodyMedium,
                                        color = if (active) ink.copy(alpha = 0.90f) else palette.onBackgroundMuted,
                                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(top = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
