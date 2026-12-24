package com.qinly.music.ui.screens

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.qinly.music.data.SongEdit
import com.qinly.music.data.SongEdits
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.i18n.ActionText
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.wbUi
import com.qinly.music.playback.LyricLine
import com.qinly.music.playback.LyricOrigin
import com.qinly.music.playback.LyricScrollPolicy
import com.qinly.music.playback.Lyrics
import com.qinly.music.playback.PlayMode
import com.qinly.music.playback.PlaybackController
import com.qinly.music.playback.ReplayGainResult
import com.qinly.music.playback.SleepTimer
import com.qinly.music.playback.TrackLyrics
import com.qinly.music.ui.Hints
import com.qinly.music.ui.components.EditSongSheet
import com.qinly.music.ui.components.EqualizerSheet
import com.qinly.music.ui.components.LyricsSearchSheet
import com.qinly.music.ui.components.LyricsWorkbenchSheet
import com.qinly.music.ui.components.PlayerMenuSheet
import com.qinly.music.ui.components.QueueSheet
import com.qinly.music.ui.components.invalidateArtwork
import com.qinly.music.ui.theme.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 播放页底部弹层托管群（从 `PlayerScreen.kt` 拆薄，纯搬移零行为变化）：
 * 包含更多菜单、硬件均衡器、歌词搜索、歌曲信息编辑、歌词工作台与播放队列。
 */
@Composable
internal fun PlayerOverlays(
    palette: Palette,
    track: Track,
    display: Track,
    edit: SongEdit?,
    revision: Int,
    lyrics: TrackLyrics?,
    lines: List<LyricLine>,
    lyricOffsetMs: Long,
    speed: Float,
    sleepMinutes: Int,
    sleepRemainingMs: Long,
    soundSummary: String,
    outputSummary: String,
    trackOwnedLocally: Boolean,
    replayGain: ReplayGainResult,
    queue: List<Track>,
    currentIndex: Int,
    mode: PlayMode,
    nextShuffleTitle: String?,
    queueListState: LazyListState,
    isPlaying: Boolean,
    scope: CoroutineScope,
    showMenu: Boolean,
    onDismissMenu: () -> Unit,
    showEqualizer: Boolean,
    onOpenEqualizer: () -> Unit,
    onDismissEqualizer: () -> Unit,
    showLyricsSearch: Boolean,
    onOpenLyricsSearch: () -> Unit,
    onDismissLyricsSearch: () -> Unit,
    editTrack: Track?,
    onOpenEditTrack: (Track) -> Unit,
    onDismissEditTrack: () -> Unit,
    showLyricsWorkbench: Boolean,
    onDismissLyricsWorkbench: () -> Unit,
    showQueue: Boolean,
    onDismissQueue: () -> Unit,
    onSetSpeed: (Float) -> Unit,
    onOpenOutput: () -> Unit,
    onRequestDownload: (Track) -> Unit,
    onRematch: () -> Unit,
    onChooseLyrics: () -> Unit,
    onChooseFolder: () -> Unit,
    onSelectTrack: (String) -> Unit,
    onMoveInQueue: (String, Int) -> Boolean,
    onRemoveFromQueue: (String) -> Unit,
) {
    val context = LocalContext.current
    val s = LocalStrings.current
    val wb = s.wbUi
    val actions = ActionText.current

    if (showMenu) {
        PlayerMenuSheet(
            palette = palette,
            speed = speed,
            sleepMinutes = sleepMinutes,
            sleepRemainingMs = sleepRemainingMs,
            onSelectSpeed = { onSetSpeed(it); onDismissMenu() },
            onSelectSleep = { minutes ->
                if (minutes == 0) SleepTimer.cancel() else SleepTimer.start(minutes)
            },
            soundSummary = soundSummary,
            outputSummary = outputSummary,
            onOpenSoundEffects = { onDismissMenu(); onOpenEqualizer() },
            onOpenAudioOutput = { onDismissMenu(); onOpenOutput() },
            onDownloadTrack = if (track.source != TrackSource.Local && !trackOwnedLocally) ({
                onDismissMenu()
                onRequestDownload(track)
            }) else null,
            onEditSong = { onDismissMenu(); onOpenEditTrack(track) },
            onSearchLyrics = { onDismissMenu(); onOpenLyricsSearch() },
            onRematch = { onDismissMenu(); onRematch() },
            onChooseLyricsFolder = {
                onDismissMenu()
                onChooseFolder()
            },
            onDismiss = onDismissMenu,
        )
    }

    if (showEqualizer) {
        EqualizerSheet(
            palette = palette,
            replayGain = replayGain,
            onDismiss = onDismissEqualizer,
        )
    }

    if (showLyricsSearch) {
        LyricsSearchSheet(display, palette, appliedLyrics = edit?.lyrics, onUseLyrics = { selectedLyrics ->
            SongEdits.saveLyrics(context, track, selectedLyrics)
            Hints.show(actions.lyricsChosen + " · " + track.title)
            onDismissLyricsSearch()
        }, onDismiss = onDismissLyricsSearch)
    }

    editTrack?.let { selected ->
        val selectedEdit = remember(selected, revision) { SongEdits.get(context, selected) }
        val existingLyrics = remember(selected, lyrics) {
            if (selected.id != track.id) "" else lyrics?.let { data ->
                if (data.timed.isEmpty()) data.plain.joinToString("\n") else Lyrics.formatTimedLrc(data.timed)
            }.orEmpty()
        }
        EditSongSheet(selected, selectedEdit, existingLyrics, palette, onSave = { changed ->
            val oldArtwork = selectedEdit?.artworkUri
            SongEdits.save(context, selected, changed)
            scope.launch {
                invalidateArtwork(context, selected, oldArtwork ?: changed.artworkUri)
                if (changed.artworkUri != null && changed.artworkUri != oldArtwork) {
                    invalidateArtwork(context, selected, changed.artworkUri)
                }
                PlaybackController.refreshMetadata(selected.id)
            }
            onDismissEditTrack()
        }, onDismiss = onDismissEditTrack)
    }

    if (showLyricsWorkbench) {
        LyricsWorkbenchSheet(
            palette = palette,
            origin = lyrics?.origin ?: LyricOrigin.Unknown,
            hasAnyLyrics = lines.isNotEmpty() || !lyrics?.plain.isNullOrEmpty(),
            hasTimedLyrics = lines.isNotEmpty(),
            hasRomaji = Lyrics.hasRomaji(lines),
            hasTranslation = Lyrics.hasTranslation(lines),
            offsetMs = lyricOffsetMs,
            onStepOffset = { delta ->
                val next = LyricScrollPolicy.stepOffset(lyricOffsetMs, delta)
                SongEdits.setLyricOffsetMs(context, track, next)
                Hints.show(wb.lyricOffsetUpdated(LyricScrollPolicy.formatOffsetSeconds(next)))
            },
            onResetOffset = {
                SongEdits.setLyricOffsetMs(context, track, 0L)
                Hints.show(wb.lyricOffsetUpdated(LyricScrollPolicy.formatOffsetSeconds(0L)))
            },
            onSearchLyrics = onOpenLyricsSearch,
            onImportLyrics = onChooseLyrics,
            onRematch = onRematch,
            onDismiss = onDismissLyricsWorkbench,
        )
    }

    if (showQueue) {
        QueueSheet(
            palette = palette,
            queue = queue,
            currentIndex = currentIndex,
            isShuffled = mode == PlayMode.Shuffle,
            nextShuffleTitle = nextShuffleTitle,
            listState = queueListState,
            isPlaying = isPlaying,
            // 选歌后不关闭弹层：用户通常要在队列里连挑几首
            onSelect = onSelectTrack,
            onMove = onMoveInQueue,
            onRemove = onRemoveFromQueue,
            onDismiss = onDismissQueue,
        )
    }
}
