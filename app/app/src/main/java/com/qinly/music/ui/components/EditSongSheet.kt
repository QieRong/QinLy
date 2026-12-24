package com.qinly.music.ui.components

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.qinly.music.data.SongEdit
import com.qinly.music.data.SongEdits
import com.qinly.music.data.Track
import com.qinly.music.i18n.ActionText
import com.qinly.music.i18n.ExtraStrings
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.playback.LocalTagWriter
import com.qinly.music.playback.Lyrics
import com.qinly.music.playback.TagWriteJournal
import com.qinly.music.ui.Hints
import com.qinly.music.ui.LocalAudioCatalog
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun EditSongSheet(
    track: Track,
    existing: SongEdit?,
    currentLyrics: String,
    palette: Palette,
    onSave: (SongEdit) -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    val extra = ExtraStrings.current
    val context = LocalContext.current
    val catalog = LocalAudioCatalog.current
    val scope = rememberCoroutineScope()
    var title by rememberSaveable(track.id) { mutableStateOf(existing?.title ?: track.title) }
    var artist by rememberSaveable(track.id) { mutableStateOf(existing?.artist ?: track.artist) }
    var album by rememberSaveable(track.id) { mutableStateOf(existing?.album ?: track.album) }
    val initialLyrics = remember(track.id) { existing?.lyrics ?: currentLyrics }
    var lyrics by rememberSaveable(track.id) { mutableStateOf(initialLyrics) }
    var matching by rememberSaveable(track.id) { mutableStateOf(false) }
    var appliedInEditor by rememberSaveable(track.id) { mutableStateOf(false) }
    var artwork by rememberSaveable(track.id) { mutableStateOf(existing?.artworkUri) }
    var artworkError by rememberSaveable(track.id) { mutableStateOf(false) }
    var importingLyrics by remember(track.id) { mutableStateOf(false) }
    var lyricsError by rememberSaveable(track.id) { mutableStateOf(false) }
    var target by remember(track.id) { mutableStateOf<TagWriteJournal.Target?>(null) }
    var recovery by remember(track.id) { mutableStateOf<TagWriteJournal.Entry?>(null) }
    var confirmWrite by remember(track.id) { mutableStateOf(false) }
    var writeFailed by remember(track.id) { mutableStateOf(false) }
    // 快速连点只启动一次。系统授权回调最多重试一次，取消或页面销毁后不会自动重新发起写入。
    var attempt by remember(track.id) { mutableStateOf(0) }
    val writingMp3 = attempt != 0
    val busy = importingLyrics || writingMp3

    fun draft() = SongEdit(
        title.trim(), artist.trim(), album.trim(),
        if (!appliedInEditor && lyrics == initialLyrics && existing?.lyrics == null) null else lyrics, artwork,
    )

    LaunchedEffect(track.id, track.uri) {
        val pending = LocalTagWriter.pendingRecovery(context)
        recovery = pending.getOrNull()
        writeFailed = pending.isFailure
        if (!writeFailed && recovery == null) target = LocalTagWriter.inspect(context, track)
    }

    fun permissionResult(accepted: Boolean) {
        if (attempt != 1) return
        attempt = if (accepted) 2 else 0
        writeFailed = !accepted
    }
    val writePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { permissionResult(it.resultCode == Activity.RESULT_OK) }
    val legacyPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(), ::permissionResult,
    )
    LaunchedEffect(attempt) {
        if (attempt == 0) return@LaunchedEffect
        if (attempt == 1 && Build.VERSION.SDK_INT <= 28 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            try {
                legacyPermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } catch (_: RuntimeException) {
                permissionResult(false)
            }
            return@LaunchedEffect
        }
        val restore = recovery
        val edit = draft()
        val result = when {
            restore != null -> LocalTagWriter.restore(context, restore)
            target != null -> LocalTagWriter.commit(
                context, track, checkNotNull(target), edit.copy(lyrics = lyrics),
                lyricsEdited = edit.lyrics != null,
            )
            else -> LocalTagWriter.CommitResult.Failed
        }
        when {
            result == LocalTagWriter.CommitResult.Success -> {
                catalog.refresh()
                if (restore != null) {
                    recovery = null
                    target = LocalTagWriter.inspect(context, track)
                } else {
                    Hints.show(s.tagsWrittenToMp3)
                    onSave(edit)
                }
                attempt = 0
            }
            result is LocalTagWriter.CommitResult.NeedsPermission && attempt == 1 -> {
                try {
                    writePermissionLauncher.launch(result.request)
                } catch (_: RuntimeException) {
                    permissionResult(false)
                }
            }
            else -> {
                val pending = LocalTagWriter.pendingRecovery(context)
                recovery = pending.getOrNull()
                if (pending.isFailure) target = null
                writeFailed = true
                attempt = 0
            }
        }
    }
    val actionLabel = if (recovery != null) extra.tagsRestore else s.writeTagsToMp3
    val canWrite = !busy && (recovery != null || (target != null && title.isNotBlank()))
    if (confirmWrite) {
        AlertDialog(
            onDismissRequest = { confirmWrite = false },
            title = { Text(actionLabel) },
            text = {
                val fileName = recovery?.target?.name ?: target?.name.orEmpty()
                Text(if (recovery != null) fileName else "$fileName\n\n${extra.tagsConfirmWrite}")
            },
            containerColor = palette.background,
            titleContentColor = palette.onBackground,
            textContentColor = palette.onBackground,
            confirmButton = {
                TextButton(
                    onClick = {
                        if (attempt == 0 && confirmWrite) {
                            confirmWrite = false
                            writeFailed = false
                            attempt = 1
                        }
                    },
                    enabled = canWrite,
                ) { Text(actionLabel, color = palette.accent) }
            },
            dismissButton = {
                TextButton(onClick = { confirmWrite = false }) { Text(s.cancel, color = palette.onBackground) }
            },
        )
    }

    val chooseLyrics = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            // 单次导入只更新草稿，读文件时暂时停用保存和再次导入。
            importingLyrics = true
            scope.launch {
                val text = Lyrics.readDocument(context, uri)
                lyricsError = text == null || Lyrics.parseLrc(text).isEmpty()
                if (text != null && !lyricsError) lyrics = text
                importingLyrics = false
            }
        }
    }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                artwork = uri.toString()
                artworkError = false
            } catch (_: SecurityException) {
                artworkError = true
            }
        }
    }
    val formScroll = rememberScrollState()
    if (matching) {
        val actions = ActionText.current
        LyricsSearchSheet(
            track = track.copy(title = title.trim(), artist = artist.trim(), album = album.trim()),
            palette = palette,
            appliedLyrics = existing?.lyrics,
            onUseLyrics = { selected ->
                // 只更新进入编辑时的曲目。歌名、艺人、封面等草稿仍由原保存按钮提交。
                SongEdits.saveLyrics(context, track, selected)
                lyrics = selected
                appliedInEditor = true
                lyricsError = false
                matching = false
                Hints.show(actions.lyricsChosen)
            },
            onDismiss = { matching = false },
        )
        return
    }
    val metrics = rememberWindowMetrics()
    val editorBody: @Composable (Boolean) -> Unit = { isBottomSheet ->
        Column(
            Modifier
                .fillMaxWidth()
                .then(if (isBottomSheet) Modifier.navigationBarsPadding().imePadding() else Modifier)
                .padding(horizontal = 16.dp, vertical = if (isBottomSheet) 0.dp else 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (writingMp3) Spacer(Modifier.width(48.dp))
                else IconAction(Lucide.X, palette, s.close, onClick = onDismiss)
                Text(s.editSong, Modifier.weight(1f), style = AppTypography.bodyLarge, color = palette.onBackground)
                TextButton(
                    enabled = title.isNotBlank() && !busy,
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = { onSave(draft()) },
                ) { Text(s.save, color = if (title.isNotBlank() && !busy) palette.accent else palette.onBackgroundMuted) }
            }
            Hairline(palette)
            Column(Modifier.weight(1f, fill = false).verticalScroll(formScroll)) {
                Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TrackArtwork(track, size = 56, preview = artwork?.let(Uri::parse))
                    TextButton(
                        enabled = !busy,
                        modifier = Modifier.heightIn(min = 48.dp),
                        onClick = { choose.launch(arrayOf("image/*")) },
                    ) {
                        Text(s.chooseArtwork, color = if (!busy) palette.accent else palette.onBackgroundMuted)
                    }
                }
                if (artworkError) Text(s.permissionNeeded, color = palette.onBackground)
                val colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = palette.onBackground, unfocusedTextColor = palette.onBackground,
                    focusedLabelColor = palette.accent, unfocusedLabelColor = palette.onBackground,
                    focusedBorderColor = palette.accent, unfocusedBorderColor = palette.divider,
                    cursorColor = palette.accent,
                )
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text(s.songTitle) }, colors = colors, singleLine = true, enabled = !busy)
                OutlinedTextField(artist, { artist = it }, Modifier.fillMaxWidth(), label = { Text(s.songArtist) }, colors = colors, singleLine = true, enabled = !busy)
                OutlinedTextField(album, { album = it }, Modifier.fillMaxWidth(), label = { Text(s.songAlbum) }, colors = colors, singleLine = true, enabled = !busy)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = { matching = true }, enabled = !busy,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(s.searchLyrics, color = if (!busy) palette.accent else palette.onBackgroundMuted) }
                    TextButton(
                        onClick = { chooseLyrics.launch(arrayOf("*/*")) }, enabled = !busy,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(s.importLyrics, color = if (!busy) palette.accent else palette.onBackgroundMuted) }
                }
                OutlinedTextField(
                    lyrics, { lyrics = it; lyricsError = false }, Modifier.fillMaxWidth(),
                    label = { Text(s.lyrics) }, colors = colors, minLines = 3, maxLines = 8,
                    enabled = !busy,
                    supportingText = if (lyricsError) {{ Text(s.invalidLyrics, color = palette.onBackground) }} else null,
                )
                if (recovery != null || target != null || writeFailed) {
                    Spacer(Modifier.height(14.dp))
                    if (recovery != null) Text(extra.tagsRecoveryPending, color = palette.onBackground)
                    if (writeFailed) Text(s.tagsWriteFailed, color = palette.onBackground)
                    OutlinedButton(
                        onClick = { if (canWrite) confirmWrite = true },
                        enabled = canWrite,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        border = BorderStroke(1.dp, palette.divider),
                    ) {
                        Text(
                            if (writingMp3) s.writingTagsToMp3 else actionLabel,
                            color = if (canWrite) palette.accent else palette.onBackgroundMuted,
                        )
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }

    if (metrics.useCenteredSheetDialog) {
        Dialog(
            onDismissRequest = { if (!writingMp3) onDismiss() },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
                dismissOnBackPress = !writingMp3,
                dismissOnClickOutside = !writingMp3,
            ),
        ) {
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .imePadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier
                        .widthIn(max = 540.dp)
                        .fillMaxWidth(0.92f)
                        .heightIn(max = (maxHeight * 0.92f).coerceAtMost(680.dp)),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = palette.background,
                    contentColor = palette.onBackground,
                ) {
                    editorBody(false)
                }
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = { if (!writingMp3) onDismiss() },
            sheetState = rememberModalBottomSheetState(
                skipPartiallyExpanded = true,
                confirmValueChange = { it != SheetValue.Hidden || attempt == 0 },
            ),
            containerColor = palette.background,
            contentColor = palette.onBackground,
        ) {
            editorBody(true)
        }
    }
}
