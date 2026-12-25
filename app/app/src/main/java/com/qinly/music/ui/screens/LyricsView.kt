package com.qinly.music.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.Track
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.wbUi
import com.qinly.music.playback.LyricRecenterState
import com.qinly.music.playback.LyricScrollPolicy
import com.qinly.music.playback.Lyrics
import com.qinly.music.playback.PlaybackController
import com.qinly.music.playback.TrackLyrics
import com.qinly.music.ui.components.CollapseButton
import com.qinly.music.ui.components.IconAction
import com.qinly.music.ui.components.TrackArtwork
import com.qinly.music.i18n.ActionText
import com.qinly.music.ui.Hints
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay

/**
 * 全屏歌词（播放页的第二态）。
 *
 * 与平板歌词保持同一套自然手势，且界面纯净无绿色滚动条与定位横线：
 * - 当前句加粗提亮，其余句压暗；
 * - 拖动/快速甩动仅浏览，惯性停稳 1.2 秒后无条件平滑滚回当前播放句（含暂停/未切行），或点顶栏定位图标立刻回跟；
 * - 点击带时间戳的歌词句立即取消倒计时并扣除曲目偏移精准起播；点击空白处、纯文本或顶部返回回到封面页。
 */
@Composable
fun LyricsView(
    palette: Palette,
    auraColor: Color = palette.accent,
    track: Track,
    lyrics: TrackLyrics?,
    positionMs: Long? = null,
    lyricOffsetMs: Long = 0L,
    isPlaying: Boolean,
    onBack: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    canSeek: Boolean,
    onPlayLine: (Long) -> Unit,
    onImport: () -> Unit,
    onSelectFolder: () -> Unit,
    importFailed: Boolean,
    matching: Boolean,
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
    val effectivePositionMs = positionMs ?: livePos.positionFor(track.id)
    val lyricPositionMs = LyricScrollPolicy.effectivePositionMs(effectivePositionMs, lyricOffsetMs)
    val lines = lyrics?.timed.orEmpty()
    val plain = lyrics?.plain.orEmpty()
    val timed = lines.isNotEmpty()
    val hasRomaji = remember(lines) { Lyrics.hasRomaji(lines) }
    val hasTranslation = remember(lines) { Lyrics.hasTranslation(lines) }
    val current = remember(lines, lyricPositionMs) { Lyrics.indexAt(lines, lyricPositionMs) }
    val listState = rememberLazyListState()
    var recenterState by remember(track.id, lines) { mutableStateOf(LyricRecenterState()) }
    var programmaticScrolling by remember(track.id, lines) { mutableStateOf(false) }

    // 快速拖动/甩动只进入浏览态，惯性停稳 1.2 秒后递增 recenterTick 强制平滑回当前句；中途再触碰自动取消倒计时。
    LaunchedEffect(lines, listState, timed) {
        if (!timed) return@LaunchedEffect
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) {
                recenterState = recenterState.onUserScrollStart()
            }
        }
    }
    LaunchedEffect(lines, listState, timed) {
        if (!timed) return@LaunchedEffect
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling && !programmaticScrolling) {
                recenterState = recenterState.onUserScrollStart()
            }
        }
    }
    LaunchedEffect(recenterState.browsing, listState.isScrollInProgress, timed) {
        if (timed && recenterState.browsing && !listState.isScrollInProgress) {
            delay(LyricScrollPolicy.RECENTER_DELAY_MS)
            recenterState = recenterState.onIdleRecenterTimeout()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(palette.background)
            .pointerInput(Unit) { detectTapGestures(onTap = {}) },
    ) {
        ArtworkAuraBackdrop(auraColor = auraColor, palette = palette)
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val compactLandscape = maxHeight < 500.dp
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 8.dp, top = 2.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CollapseButton(palette = palette, contentDescription = s.back, onClick = onBack)
                TrackArtwork(
                    track = track,
                    size = 40,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)),
                )
                Column(
                    Modifier
                        .weight(1f)
                        .padding(start = 12.dp, end = 4.dp)
                ) {
                    Text(
                        track.title,
                        style = AppTypography.bodyLarge,
                        color = palette.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val metaLine = remember(track.artist, track.album) {
                        listOf(track.artist, track.album).filter(String::isNotBlank).joinToString(" · ")
                    }
                    if (metaLine.isNotEmpty()) {
                        Text(
                            metaLine,
                            style = AppTypography.bodySmall,
                            color = palette.onBackgroundMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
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
                if (recenterState.browsing && timed) {
                    IconAction(
                        icon = Lucide.LocateFixed,
                        palette = palette,
                        contentDescription = s.followLyrics,
                        tint = palette.accent,
                        onClick = { recenterState = recenterState.onManualRecenter() },
                    )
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
            }

            BoxWithConstraints(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(onBack) { detectTapGestures(onTap = { onBack() }) },
            ) {
                if (!timed && plain.isEmpty()) {
                    Column(
                        Modifier.align(Alignment.Center).padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val message = when {
                            importFailed -> s.invalidLyrics
                            matching -> s.matchingLyrics
                            else -> s.noLyrics
                        }
                        Text(message, color = palette.onBackground)
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onSelectFolder, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(s.chooseLyricsFolder, color = palette.accent)
                        }
                        TextButton(onClick = onImport, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(s.importLyrics, color = palette.accent)
                        }
                    }
                } else {
                    val rowPx = with(LocalDensity.current) { 48.dp.roundToPx() }
                    val centerPadding = ((maxHeight - 48.dp) / 2).coerceAtLeast(0.dp)
                    LaunchedEffect(lines, current, recenterState.browsing, recenterState.recenterTick, rowPx) {
                        if (timed && !recenterState.browsing) {
                            val index = current.coerceAtLeast(0)
                            val measured = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.size ?: rowPx
                            programmaticScrolling = true
                            try {
                                listState.animateScrollToItem(index, (measured - rowPx) / 2)
                            } finally {
                                programmaticScrolling = false
                            }
                        }
                    }
                    // 离屏 DstIn 透明渐隐只淡出歌词文字自身，不盖住下方 ArtworkAuraBackdrop 氛围光，消除顶栏下方断层带。
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                            .drawWithContent {
                                drawContent()
                                val topFade = 44.dp.toPx().coerceAtMost(size.height * 0.25f)
                                val bottomFade = 48.dp.toPx().coerceAtMost(size.height * 0.25f)
                                val opaqueMask = palette.onBackground.copy(alpha = 1f)
                                val clearMask = palette.onBackground.copy(alpha = 0f)
                                if (listState.canScrollBackward && topFade > 0f) {
                                    drawRect(
                                        brush = Brush.verticalGradient(
                                            colors = listOf(clearMask, opaqueMask),
                                            startY = 0f,
                                            endY = topFade,
                                        ),
                                        size = Size(size.width, topFade),
                                        blendMode = BlendMode.DstIn,
                                    )
                                }
                                if (listState.canScrollForward && bottomFade > 0f) {
                                    drawRect(
                                        brush = Brush.verticalGradient(
                                            colors = listOf(opaqueMask, clearMask),
                                            startY = size.height - bottomFade,
                                            endY = size.height,
                                        ),
                                        topLeft = Offset(0f, size.height - bottomFade),
                                        size = Size(size.width, bottomFade),
                                        blendMode = BlendMode.DstIn,
                                    )
                                }
                            }
                            .padding(horizontal = 24.dp),
                        contentPadding = if (!timed) PaddingValues(vertical = 32.dp)
                        else PaddingValues(vertical = centerPadding),
                    ) {
                        items(if (timed) lines.size else plain.size) { index ->
                            val active = timed && index == current
                            val ink by animateColorAsState(
                                targetValue = if (active || !timed) palette.onBackground else palette.onBackgroundMuted,
                                animationSpec = tween(if (reducedMotion) 0 else 180),
                                label = "phoneLyricInk",
                            )
                            val lineScale by animateFloatAsState(
                                targetValue = if (active) 1.03f else 1f,
                                animationSpec = tween(if (reducedMotion) 0 else 220),
                                label = "phoneLyricScale",
                            )
                            val line = if (timed) lines[index] else null
                            val romaji = if (showRomaji) line?.romaji?.takeIf(String::isNotBlank) else null
                            val translation = if (showTranslation) line?.effectiveTranslation else null
                            val primaryTexts = when {
                                line == null -> listOf(plain[index])
                                line.effectiveTranslation != null -> listOf(line.primaryText)
                                else -> line.texts
                            }
                            val interaction = remember { MutableInteractionSource() }
                            val pressed by interaction.collectIsPressedAsState()
                            val pressAlpha by animateFloatAsState(if (pressed) 1f else 0f, tween(120), label = "lyricLinePress")
                            Column(
                                modifier = Modifier
                                    .widthIn(min = 48.dp)
                                    .heightIn(min = 48.dp)
                                    .graphicsLayer {
                                        scaleX = lineScale
                                        scaleY = lineScale
                                        transformOrigin = TransformOrigin(0f, 0.5f)
                                    }
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(palette.onBackground.copy(alpha = 0.06f * pressAlpha))
                                    .clickable(
                                        interactionSource = interaction,
                                        indication = null,
                                        onClickLabel = if (!timed) s.back else if (canSeek) s.playLyric else noSeek,
                                        onClick = {
                                            if (timed && !canSeek) com.qinly.music.ui.Hints.show(noSeek)
                                            else if (timed) {
                                                recenterState = recenterState.onTapLine()
                                                onPlayLine(LyricScrollPolicy.seekTargetForLine(lines[index].timeMs, lyricOffsetMs))
                                            } else {
                                                onBack()
                                            }
                                        },
                                    )
                                    .semantics { if (timed) selected = active }
                                    .padding(horizontal = 6.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                if (romaji != null) {
                                    Text(
                                        text = romaji,
                                        style = AppTypography.bodySmall,
                                        color = if (active) ink.copy(alpha = 0.80f) else palette.onBackgroundMuted,
                                        modifier = Modifier.padding(bottom = 2.dp),
                                    )
                                }
                                primaryTexts.forEach { lineText ->
                                    Text(
                                        text = lineText,
                                        style = AppTypography.titleMedium,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        color = ink,
                                    )
                                }
                                if (translation != null) {
                                    Text(
                                        text = translation,
                                        style = AppTypography.bodyMedium,
                                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                        color = if (active) ink.copy(alpha = 0.90f) else palette.onBackgroundMuted,
                                        modifier = Modifier.padding(top = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                    if (!timed) {
                        TextButton(
                            onClick = onImport,
                            modifier = Modifier.align(Alignment.BottomEnd).heightIn(min = 48.dp),
                        ) {
                            Text(s.importLyrics, color = palette.accent)
                        }
                    }
                }
            }

            val playInteraction = remember { MutableInteractionSource() }
            val playPressed by playInteraction.collectIsPressedAsState()
            val playScale by animateFloatAsState(if (playPressed) 0.94f else 1f, tween(if (reducedMotion) 0 else 120), label = "lyricPlayPress")
            val playCorner by animateDpAsState(
                targetValue = if (isPlaying) 18.dp else 28.dp,
                animationSpec = tween(if (reducedMotion) 0 else 220),
                label = "lyricPlayMorph",
            )
            val playBtnSize = if (compactLandscape) 48.dp else 56.dp
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = if (compactLandscape) 8.dp else 28.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconAction(Lucide.SkipBack, palette, s.previous, onClick = onPrevious)
                Spacer(Modifier.size(24.dp))
                Box(
                    Modifier
                        .size(playBtnSize)
                        .graphicsLayer { scaleX = playScale; scaleY = playScale }
                        .clip(RoundedCornerShape(playCorner))
                        .background(palette.accent.copy(alpha = 0.14f))
                        .clickable(interactionSource = playInteraction, indication = null, onClick = onTogglePlay),
                    contentAlignment = Alignment.Center,
                ) {
                    Crossfade(
                        targetState = isPlaying,
                        animationSpec = tween(if (reducedMotion) 0 else 140),
                        label = "lyricPlayIcon",
                    ) { playing ->
                        Icon(
                            imageVector = if (playing) Lucide.PauseFilled else Lucide.PlayFilled,
                            contentDescription = if (playing) s.pause else s.play,
                            tint = palette.accent,
                            modifier = Modifier.size(if (compactLandscape) 26.dp else 30.dp),
                        )
                    }
                }
                Spacer(Modifier.size(24.dp))
                IconAction(Lucide.SkipForward, palette, s.next, onClick = onNext)
            }
        }
        }
    }
}

/**
 * 歌词辅助轨即时开关（罗马音 / 外文翻译）：48×48dp 热区，开启态带胶囊底色与青绿强调，
 * 仅在当前歌曲实际存在对应轨时按需显示，按下给 120ms 轻缩反馈。
 */
@Composable
internal fun LyricModeToggle(
    icon: ImageVector,
    checked: Boolean,
    palette: Palette,
    contentDescription: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reduced = rememberReducedMotion()
    val scale by animateFloatAsState(if (pressed && !reduced) 0.92f else 1f,
        tween(if (reduced) 0 else 120), label = "lyricToggleScale")
    val tint by animateColorAsState(
        if (checked) palette.accent else palette.onBackgroundMuted,
        tween(if (reduced) 0 else 150),
        label = "lyricToggleTint",
    )
    Box(
        modifier = Modifier
            .size(48.dp)
            .toggleable(
                value = checked,
                interactionSource = interaction,
                indication = null,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(RoundedCornerShape(10.dp))
                .background(if (checked) palette.accent.copy(alpha = 0.14f) else palette.background.copy(alpha = 0f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
            if (checked) {
                Icon(
                    imageVector = Lucide.Check,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.align(Alignment.BottomEnd).size(12.dp),
                )
            }
        }
    }
}
