package com.qinly.music.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qinly.music.data.Track
import com.qinly.music.data.UserPlaylist
import com.qinly.music.data.UserPlaylists
import com.qinly.music.i18n.ActionText
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.ui.components.TrackArtwork
import com.qinly.music.ui.theme.AppTypography

@Composable
internal fun PlaylistNameDialog(
    playlists: List<UserPlaylist>,
    onDismiss: () -> Unit,
    track: Track? = null,
    onCreate: (String) -> Unit,
) {
    val s = LocalStrings.current
    var title by rememberSaveable(track?.id) { mutableStateOf("") }
    var submitted by remember { mutableStateOf(false) }
    val valid = UserPlaylists.validTitle(title, playlists)
    val duplicate = title.isNotBlank() && !valid
    // 快速按完成和点创建共用同一次提交，关闭或重开后才开始下一次。
    fun submit() {
        if (!submitted && UserPlaylists.validTitle(title, playlists)) {
            submitted = true
            onCreate(title.trim())
        }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val focus = remember { FocusRequester() }
        val colors = MaterialTheme.colorScheme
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
                    .widthIn(max = 460.dp)
                    .fillMaxWidth(0.92f)
                    .heightIn(max = maxHeight * 0.92f),
                shape = MaterialTheme.shapes.large,
                color = colors.surfaceContainerLowest,
            ) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(s.newPlaylist, style = AppTypography.displaySmall)
                    if (track != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TrackArtwork(track, size = 44)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(track.title, style = AppTypography.titleMedium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(track.artist, style = AppTypography.bodyMedium, color = colors.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it.take(UserPlaylists.MAX_TITLE_LENGTH) },
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        label = { Text(s.playlistName) },
                        shape = MaterialTheme.shapes.small,
                        isError = duplicate,
                        supportingText = {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                if (duplicate) Text(ActionText.current.duplicatePlaylistName, Modifier.weight(1f))
                                Text("${title.length} / ${UserPlaylists.MAX_TITLE_LENGTH}")
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                    )
                    val labelStyle = MaterialTheme.typography.labelLarge
                    val btnPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                    @Composable fun cancelBtn(modifier: Modifier, singleLine: Boolean) {
                        TextButton(
                            onClick = onDismiss,
                            contentPadding = btnPadding,
                            modifier = modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                text = s.cancel,
                                color = colors.onSurface,
                                style = labelStyle,
                                textAlign = TextAlign.Center,
                                maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                                softWrap = !singleLine,
                            )
                        }
                    }
                    @Composable fun createBtn(modifier: Modifier, singleLine: Boolean) {
                        Button(
                            onClick = ::submit,
                            enabled = valid && !submitted,
                            contentPadding = btnPadding,
                            modifier = modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                text = s.createPlaylist,
                                style = labelStyle,
                                textAlign = TextAlign.Center,
                                maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                                softWrap = !singleLine,
                            )
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val measure = rememberTextMeasurer()
                        val density = LocalDensity.current
                        val leftPx = measure.measure(s.cancel, labelStyle, maxLines = 1, softWrap = false).size.width
                        val rightPx = measure.measure(s.createPlaylist, labelStyle, maxLines = 1, softWrap = false).size.width
                        val layout = computeAgreementButtonsLayout(
                            leftTextPx = leftPx,
                            rightTextPx = rightPx,
                            maxWidthPx = constraints.maxWidth,
                            horizontalPaddingPx = with(density) { 28.dp.roundToPx() },
                            gapPx = with(density) { 10.dp.roundToPx() },
                            minButtonPx = with(density) { 64.dp.roundToPx() },
                        )
                        if (!layout.stacked) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                cancelBtn(Modifier.weight(layout.leftMinPx.toFloat()), singleLine = true)
                                createBtn(Modifier.weight(layout.rightMinPx.toFloat()), singleLine = true)
                            }
                        } else {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                cancelBtn(Modifier.fillMaxWidth(), singleLine = false)
                                createBtn(Modifier.fillMaxWidth(), singleLine = false)
                            }
                        }
                    }
                }
            }
        }
        LaunchedEffect(focus) { focus.requestFocus() }
    }
}

@Composable
internal fun AddToPlaylistDialog(
    track: Track,
    playlists: List<UserPlaylist>,
    onDismiss: () -> Unit,
    onChoose: (String) -> Unit,
    onCreate: (String) -> Unit,
) {
    val s = LocalStrings.current
    val actions = ActionText.current
    var creating by rememberSaveable(track.id) { mutableStateOf(false) }
    if (creating || playlists.isEmpty()) {
        PlaylistNameDialog(
            playlists, track = track, onCreate = onCreate,
            onDismiss = { if (creating && playlists.isNotEmpty()) creating = false else onDismiss() },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.addToPlaylist) },
        text = {
            LazyColumn(Modifier.heightIn(max = 264.dp)) {
                items(playlists, key = UserPlaylist::id) { playlist ->
                    val alreadyAdded = playlist.containsTrack(track.id)
                    DropdownMenuItem(
                        enabled = !alreadyAdded,
                        text = {
                            Column {
                                Text(playlist.title)
                                if (alreadyAdded) Text(actions.alreadyAdded, style = MaterialTheme.typography.bodySmall)
                            }
                        },
                        onClick = { onChoose(playlist.id) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { creating = true }) { Text(s.newPlaylist) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(s.cancel) } },
    )
}
