package com.qinly.music.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.SongEdits
import com.qinly.music.playback.PlaybackController
import com.qinly.music.data.Track
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.MotionSpec
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion
import kotlinx.coroutines.launch
import kotlin.math.abs

internal fun miniSubtitle(artist: String, enabled: Boolean, playing: Boolean, line: String?): String =
    if (enabled && playing && !line.isNullOrBlank()) line.trim() else artist

@Composable
internal fun MiniSubtitle(artist: String, playing: Boolean, palette: Palette, tablet: Boolean = false) {
    val context = LocalContext.current
    val enabled by remember(context) { AppPrefs.desktopLyricsFlow(context) }.collectAsState()
    val line by PlaybackController.systemLyricLine.collectAsState()
    Text(
        text = miniSubtitle(artist, enabled, playing, line),
        style = if (tablet) AppTypography.bodyLarge else AppTypography.bodySmall,
        color = palette.onBackgroundMuted,
        minLines = if (tablet) 2 else 1,
        maxLines = if (tablet) 2 else 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * 迷你播放条。顶部 2dp 进度线是识别特征；整条可点进全屏播放页；
 * 同时支持左右轻滑手势直接切上一首/下一首（带阻尼位移、触觉反馈与 220ms 节流防连跳）。
 */
@Composable
fun MiniPlayer(
    track: Track,
    palette: Palette,
    progress: Float? = null,
    fallbackDurationMs: Long = 0L,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    canSkip: Boolean = true,
    onClick: () -> Unit = {},
    onTogglePlay: () -> Unit = {},
    onNext: () -> Unit,
    onPrevious: () -> Unit,
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val reducedMotion = rememberReducedMotion()
    val scope = rememberCoroutineScope()
    val revision by SongEdits.revision.collectAsState()
    val display = remember(track, revision) { SongEdits.get(context, track)?.applyTo(track) ?: track }
    val density = LocalDensity.current
    val maxOffsetPx = with(density) { 52.dp.toPx() }
    val triggerPx = with(density) { 38.dp.toPx() }
    val dragOffset = remember { Animatable(0f) }
    var crossedThreshold by remember { mutableStateOf(false) }
    var lastSwipeAt by remember { mutableLongStateOf(0L) }

    Column(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(onClick = onClick),
    ) {
        MiniPlayerProgressBar(
            trackId = track.id,
            fallbackDurationMs = fallbackDurationMs,
            fixedProgress = progress,
            palette = palette,
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = if (compact) 4.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 仅在左侧信息区响应水平滑动切歌，不影响右侧三枚独立按钮点击；快速连续横滑按 220ms 节流。
            Row(
                Modifier
                    .weight(1f)
                    .clipToBounds()
                    .pointerInput(canSkip, track.id) {
                        if (!canSkip) return@pointerInput
                        var accumulated = 0f
                        detectHorizontalDragGestures(
                            onDragStart = {
                                accumulated = 0f
                                crossedThreshold = false
                            },
                            onDragEnd = {
                                val finalOffset = accumulated
                                val now = System.currentTimeMillis()
                                if (abs(finalOffset) >= triggerPx && now - lastSwipeAt >= 220L) {
                                    lastSwipeAt = now
                                    if (finalOffset < 0f) onNext() else onPrevious()
                                }
                                accumulated = 0f
                                crossedThreshold = false
                                scope.launch {
                                    if (reducedMotion) dragOffset.snapTo(0f)
                                    else dragOffset.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 460f))
                                }
                            },
                            onDragCancel = {
                                accumulated = 0f
                                crossedThreshold = false
                                scope.launch {
                                    if (reducedMotion) dragOffset.snapTo(0f)
                                    else dragOffset.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 460f))
                                }
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                accumulated = (accumulated + dragAmount * 0.45f).coerceIn(-maxOffsetPx, maxOffsetPx)
                                val nowCrossed = abs(accumulated) >= triggerPx
                                if (nowCrossed && !crossedThreshold) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                crossedThreshold = nowCrossed
                                val target = accumulated
                                scope.launch { dragOffset.snapTo(target) }
                            },
                        )
                    }
                    .graphicsLayer {
                        translationX = dragOffset.value
                        alpha = 1f - (abs(dragOffset.value) / maxOffsetPx) * 0.22f
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TrackArtwork(track, size = if (compact) 36 else 40)
                Crossfade(
                    targetState = Triple(track.id, display.title, display.artist),
                    animationSpec = tween(if (reducedMotion) 0 else 300, easing = MotionSpec.SoftDecelerate),
                    modifier = Modifier.weight(1f).padding(start = 10.dp),
                    label = "miniTrackInfo",
                ) { (id, title, artist) ->
                    Column {
                        Text(
                            text = title,
                            style = AppTypography.bodyMedium,
                            color = palette.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // 快速切歌只让当前曲目显示歌词。换句不触发标题淡入，也不改变布局。
                        MiniSubtitle(artist, id == track.id && isPlaying, palette)
                    }
                }
            }
            Row {
                IconAction(Lucide.SkipBack, palette, s.previous, onClick = onPrevious)
                IconAction(
                    if (isPlaying) Lucide.Pause else Lucide.Play,
                    palette,
                    if (isPlaying) s.pause else s.play,
                    onClick = onTogglePlay,
                )
                IconAction(Lucide.SkipForward, palette, s.next, onClick = onNext)
            }
        }
    }
}

/** 仅此 2dp 进度线订阅 100ms 进度流，避免迷你播放条封面、文字与按钮随之高频重组。 */
@Composable
private fun MiniPlayerProgressBar(
    trackId: String,
    fallbackDurationMs: Long,
    fixedProgress: Float?,
    palette: Palette,
) {
    val progress = if (fixedProgress != null) {
        fixedProgress
    } else {
        val pos by PlaybackController.position.collectAsStateWithLifecycle()
        val dur = pos.takeIf { it.trackId == trackId && it.durationMs > 0L }?.durationMs ?: fallbackDurationMs
        if (dur > 0L) (pos.positionFor(trackId).toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(2.dp)
            .background(palette.divider),
    ) {
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(2.dp)
                .background(palette.accent),
        )
    }
}
