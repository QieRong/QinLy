package com.qinly.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.lyricPicker
import com.qinly.music.playback.LyricRecenterState
import com.qinly.music.playback.LyricScrollPolicy
import com.qinly.music.playback.Lyrics
import com.qinly.music.playback.OnlineLyrics
import com.qinly.music.playback.PlaybackController
import com.qinly.music.playback.PlaybackPosition
import com.qinly.music.playback.TrackLyrics
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal fun previewLineIndex(data: TrackLyrics, position: PlaybackPosition, trackId: String, offset: Long): Int {
    if (data.timed.isEmpty() || position.trackId != trackId) return -1
    return Lyrics.indexAt(data.timed, LyricScrollPolicy.effectivePositionMs(position.positionMs, offset))
}

@Composable
internal fun LyricCandidateCard(
    candidate: OnlineLyrics.Candidate,
    trackId: String,
    offset: Long,
    palette: Palette,
    visible: Boolean,
) {
    val s = LocalStrings.current
    val data by produceState<TrackLyrics?>(null, candidate.lyrics) {
        value = withContext(Dispatchers.Default) { Lyrics.fromEmbedded(candidate.lyrics) }
    }
    val shape = RoundedCornerShape(28.dp)
    BoxWithConstraints(
        Modifier.fillMaxSize().clip(shape).background(palette.surface),
        contentAlignment = Alignment.Center,
    ) {
        val parsed = data
        if (parsed == null) {
            Text(s.searching, color = palette.onBackgroundMuted)
            return@BoxWithConstraints
        }
        val timed = parsed.timed.isNotEmpty()
        val lineCount = if (timed) parsed.timed.size else parsed.plain.size
        val current = if (timed && visible) {
            val position = PlaybackController.position.collectAsStateWithLifecycle()
            val index by remember(position, parsed, trackId, offset) {
                derivedStateOf { previewLineIndex(parsed, position.value, trackId, offset) }
            }
            index
        } else -1
        val list = rememberLazyListState()
        val reduced = rememberReducedMotion()
        var recenter by remember { mutableStateOf(LyricRecenterState()) }
        val viewport = with(LocalDensity.current) { maxHeight.roundToPx() }
        // 快速连续拖动等惯性停稳才回正。翻页、切歌和纯文本不会改动播放进度。
        LaunchedEffect(list, timed) {
            if (timed) list.interactionSource.interactions.collect {
                if (it is DragInteraction.Start) recenter = recenter.onUserScrollStart()
            }
        }
        LaunchedEffect(recenter.browsing, list.isScrollInProgress, current >= 0) {
            if (recenter.browsing && !list.isScrollInProgress && current >= 0) {
                delay(LyricScrollPolicy.RECENTER_DELAY_MS)
                recenter = recenter.onIdleRecenterTimeout()
            }
        }
        LaunchedEffect(current, recenter, viewport) {
            if (current <= 0 || recenter.browsing) return@LaunchedEffect
            val row = current + 1
            val targetOffset = -(viewport / 3)
            if (reduced) list.scrollToItem(row, targetOffset)
            else list.animateScrollToItem(row, targetOffset)
        }
        val bottomInset = if (timed) (maxHeight / 3).coerceAtLeast(24.dp) else 20.dp
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = bottomInset),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item {
                val timing = if (timed) s.timedLyrics else s.plainLyrics
                val source = when (candidate.source) {
                    "NetEase" -> s.sourceNetease
                    "Kugou" -> s.sourceKugou
                    else -> s.lyricPicker.sourceA
                }
                val duration = candidate.durationMs?.let { "%d:%02d".format(java.util.Locale.ROOT, it / 60000, it / 1000 % 60) }
                Text(listOf(candidate.title, candidate.artist).filter(String::isNotBlank).joinToString(" · "),
                    style = AppTypography.bodyMedium, color = palette.onBackground, textAlign = TextAlign.Center)
                Text(listOfNotNull(source, duration, timing, candidate.album.takeIf(String::isNotBlank)).joinToString(" · "),
                    style = AppTypography.bodySmall, color = palette.onBackgroundMuted, textAlign = TextAlign.Center)
                if (candidate.versionConflict) {
                    Text(s.lyricsVersionConflict, color = palette.accent, style = AppTypography.bodySmall)
                }
                Spacer(Modifier.height(12.dp))
            }
            items(lineCount) { index ->
                val active = current == index
                val ink by animateColorAsState(
                    if (active || !timed) palette.onBackground else palette.onBackgroundMuted,
                    tween(if (reduced) 0 else 160), label = "previewLine",
                )
                val line = parsed.timed.getOrNull(index)
                Column(
                    Modifier.fillMaxWidth().semantics { if (timed) selected = active }.padding(vertical = 9.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    line?.romaji?.let { Text(it, color = ink, style = AppTypography.bodySmall, textAlign = TextAlign.Center) }
                    Text(
                        line?.text ?: parsed.plain[index], style = AppTypography.titleMedium, color = ink,
                        textAlign = TextAlign.Center, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    )
                    line?.translation?.let { Text(it, color = ink, style = AppTypography.bodyMedium, textAlign = TextAlign.Center) }
                }
            }
        }
    }
}
