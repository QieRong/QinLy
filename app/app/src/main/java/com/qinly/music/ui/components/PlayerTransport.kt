package com.qinly.music.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.playback.PlayMode
import com.qinly.music.playback.PlaybackController
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion
import java.util.Locale

@Composable
internal fun TransportBlock(
    palette: Palette,
    trackId: String,
    mode: PlayMode,
    isPlaying: Boolean,
    positionMs: Long? = null,
    durationMs: Long,
    canSeek: Boolean,
    playbackFailed: Boolean,
    onSeek: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onCycleMode: () -> Unit,
    onOpenQueue: () -> Unit,
    /** 横屏/矮栏用紧凑间距：400dp 高的屏上 28+40dp 会把 64dp 的播放键挤出屏外。 */
    compact: Boolean = false,
    /** 进度条下方时间行正中央槽位（放置音质/均衡器胶囊，不割裂歌名与歌词整体）。 */
    centerBadge: (@Composable () -> Unit)? = null,
    /** 主播控行正下方槽位（仅外接蓝牙/有线/USB 设备时展示输出切换胶囊）。 */
    bottomAccessory: (@Composable () -> Unit)? = null,
) {
    val s = LocalStrings.current
    val reducedMotion = rememberReducedMotion()
    val livePos by PlaybackController.position.collectAsStateWithLifecycle()
    val effectivePositionMs = positionMs ?: livePos.positionFor(trackId)
    val effectiveDurationMs = livePos.takeIf { it.trackId == trackId && it.durationMs > 0L }?.durationMs ?: durationMs
    val effectiveCanSeek = if (positionMs != null) canSeek else (livePos.takeIf { it.trackId == trackId }?.canSeek ?: canSeek)
    Spacer(Modifier.height(if (compact) 4.dp else 8.dp))
    if (playbackFailed) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(s.playbackFailed, Modifier.weight(1f), color = palette.onBackground)
            androidx.compose.material3.TextButton(onClick = onTogglePlay, modifier = Modifier.height(48.dp)) {
                Text(s.retry, color = palette.accent)
            }
        }
    }
    // 进度条统一 48dp 触控高度，支持点击跳转与拖动预览；快速拖动拖出边界自动 clamp，松手才 seek。
    val extra = com.qinly.music.i18n.ExtraStrings.current
    val seekEnabled = effectiveCanSeek && effectiveDurationMs > 0L
    val total = if (effectiveDurationMs > 0) effectiveDurationMs else 1L
    var drag by remember(trackId, seekEnabled) { mutableStateOf<Float?>(null) }
    val shown = if (effectiveDurationMs <= 0) 0f else drag ?: (effectivePositionMs.toFloat() / total).coerceIn(0f, 1f)
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .semantics {
                contentDescription = extra.progress
                if (!seekEnabled) {
                    disabled()
                    stateDescription = extra.noSeek
                }
                progressBarRangeInfo = ProgressBarRangeInfo(shown, 0f..1f)
                if (seekEnabled) setProgress { value ->
                    onSeek((value.coerceIn(0f, 1f) * total).toLong())
                    true
                }
            }
            .pointerInput(trackId, total, seekEnabled) {
                if (!seekEnabled) return@pointerInput
                detectTapGestures { offset ->
                    val target = (offset.x / size.width).coerceIn(0f, 1f)
                    onSeek((target * total).toLong())
                }
            }
            .pointerInput(trackId, total, seekEnabled) {
                if (!seekEnabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragEnd = {
                        drag?.let { onSeek((it * total).toLong()) }
                        drag = null
                    },
                    onDragCancel = { drag = null },
                ) { change, _ ->
                    drag = (change.position.x / size.width).coerceIn(0f, 1f)
                }
            },
    ) {
        val trackWidth = maxWidth
        val thumbSize by animateDpAsState(
            targetValue = if (drag != null) 18.dp else 12.dp,
            animationSpec = tween(if (reducedMotion) 0 else 120),
            label = "seekThumbSize",
        )
        val trackHeight by animateDpAsState(
            targetValue = if (drag != null) 4.dp else 2.5.dp,
            animationSpec = tween(if (reducedMotion) 0 else 120),
            label = "seekTrackHeight",
        )
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth()
                .height(trackHeight)
                .clip(CircleShape)
                .background(palette.divider),
        )
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth(shown)
                .height(trackHeight)
                .clip(CircleShape)
                .background(palette.accent),
        )
        // 手柄独立定位，使用 lambda offset 将高频进度变化推迟到布局阶段。
        if (seekEnabled) Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset { IntOffset(((trackWidth - thumbSize) * shown).roundToPx(), 0) }
                .size(thumbSize)
                .clip(CircleShape)
                .background(palette.accent),
        )
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = if (centerBadge != null) 48.dp else 20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            formatMs(if (drag != null) (drag!! * total).toLong() else effectivePositionMs),
            style = AppTypography.bodySmall,
            color = palette.onBackgroundMuted,
        )
        if (centerBadge != null) {
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                centerBadge()
            }
            Spacer(Modifier.width(8.dp))
        }
        Text(
            if (effectiveDurationMs > 0) formatMs(effectiveDurationMs) else "--:--",
            style = AppTypography.bodySmall,
            color = palette.onBackgroundMuted,
        )
    }

    Spacer(Modifier.height(if (compact) 6.dp else if (centerBadge != null) 8.dp else 20.dp))

    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = if (bottomAccessory != null) 6.dp else if (compact) 16.dp else 40.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val (modeIcon, modeLabel) = when (mode) {
            PlayMode.Sequential -> Lucide.Repeat to s.sequential
            PlayMode.RepeatOne -> Lucide.Repeat1 to s.repeatOne
            PlayMode.Shuffle -> Lucide.Shuffle to s.shuffle
        }
        val modeInteraction = remember { MutableInteractionSource() }
        val modePressed by modeInteraction.collectIsPressedAsState()
        val modeScale by animateFloatAsState(
            targetValue = if (modePressed) 0.92f else 1f,
            animationSpec = tween(if (reducedMotion) 0 else 120),
            label = "modePress",
        )
        Box(
            Modifier
                .size(48.dp)
                .graphicsLayer { scaleX = modeScale; scaleY = modeScale }
                .clip(CircleShape)
                .clickable(interactionSource = modeInteraction, indication = null, onClick = onCycleMode),
            contentAlignment = Alignment.Center,
        ) {
            Crossfade(
                targetState = modeIcon,
                animationSpec = tween(if (reducedMotion) 0 else 150),
                label = "playMode",
            ) { icon ->
                Icon(icon, modeLabel, tint = palette.accent, modifier = Modifier.size(24.dp))
            }
        }
        IconAction(Lucide.SkipBack, palette, s.previous, onClick = onPrevious)
        val playInteraction = remember { MutableInteractionSource() }
        val playPressed by playInteraction.collectIsPressedAsState()
        val playScale by animateFloatAsState(
            targetValue = if (playPressed) 0.94f else 1f,
            animationSpec = tween(if (reducedMotion) 0 else 120),
            label = "playPress",
        )
        // Material 3 Expressive 主控形变：播放态柔方圆角(20dp) ↔ 暂停态纯圆(32dp)，一眼区分状态。
        val playCorner by animateDpAsState(
            targetValue = if (isPlaying) 20.dp else 32.dp,
            animationSpec = tween(if (reducedMotion) 0 else 220),
            label = "playCornerMorph",
        )
        Box(
            Modifier
                .size(64.dp)
                .graphicsLayer { scaleX = playScale; scaleY = playScale }
                .clip(RoundedCornerShape(playCorner))
                .background(palette.accent)
                .clickable(interactionSource = playInteraction, indication = null, onClick = onTogglePlay),
            contentAlignment = Alignment.Center,
        ) {
            Crossfade(
                targetState = isPlaying,
                animationSpec = tween(if (reducedMotion) 0 else 140),
                label = "playPauseIcon",
            ) { playing ->
                Icon(
                    imageVector = if (playing) Lucide.PauseFilled else Lucide.PlayFilled,
                    contentDescription = if (playing) s.pause else s.play,
                    tint = palette.onAccent,
                    modifier = Modifier.size(40.dp),
                )
            }
        }
        IconAction(Lucide.SkipForward, palette, s.next, onClick = onNext)
        IconAction(Lucide.ListMusic, palette, s.queue, onClick = onOpenQueue)
    }
    if (bottomAccessory != null) {
        Box(
            Modifier
                .fillMaxWidth()
                .padding(bottom = if (compact) 4.dp else 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            bottomAccessory()
        }
    }
}

private fun formatMs(ms: Long): String {
    if (ms <= 0) return "0:00"
    val total = ms / 1000
    return "%d:%02d".format(Locale.ROOT, total / 60, total % 60)
}
