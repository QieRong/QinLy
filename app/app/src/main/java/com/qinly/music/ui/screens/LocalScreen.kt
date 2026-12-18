package com.qinly.music.ui.screens

import android.Manifest
import android.app.Activity
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.SongEdits
import com.qinly.music.data.Track
import com.qinly.music.i18n.ActionText
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.localManage
import com.qinly.music.ui.Hints
import com.qinly.music.ui.LocalAudioCatalog
import com.qinly.music.ui.components.GroupLabel
import com.qinly.music.ui.components.Hairline
import com.qinly.music.ui.components.IconAction
import com.qinly.music.ui.components.LinkedFoldersSheet
import com.qinly.music.ui.components.LocalDeleteDialog
import com.qinly.music.ui.components.QinlyDropdownMenu
import com.qinly.music.ui.components.ScrollLocateCurrentFab
import com.qinly.music.ui.components.ThinScrollbarInternal
import com.qinly.music.ui.components.TrackActionsMenu
import com.qinly.music.ui.components.TrackMenuAction
import com.qinly.music.ui.components.TrackRow
import com.qinly.music.ui.components.rememberScrollAssistState
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import java.text.Collator
import java.util.Locale

private const val SORT_BY_ADDED = "local_sort_by_added"

/** 悬浮准星按钮静止时自动隐藏，无需在列表底部强加 72dp 留白黑边。 */
internal fun localJumpSpace(selecting: Boolean, scrolling: Boolean, currentIndex: Int, currentVisible: Boolean) = 0.dp

/** 仅在非多选态且正在播放的本地曲目位于当前列表视野外时允许唤出右下角悬浮准星。 */
internal fun shouldShowLocalLocateAction(selecting: Boolean, currentIndex: Int, currentVisible: Boolean): Boolean =
    !selecting && currentIndex >= 0 && !currentVisible

/** 结合滚动唤出与自动隐藏状态计算悬浮准星最终显隐：不滑动且未处于唤出窗口时隐藏。 */
internal fun shouldDisplayLocalJumpFab(
    selecting: Boolean,
    currentIndex: Int,
    currentVisible: Boolean,
    scrolling: Boolean,
    revealActive: Boolean,
): Boolean = com.qinly.music.ui.components.shouldDisplayLocateFab(
    enabled = !selecting,
    targetIndex = currentIndex,
    targetVisible = currentVisible,
    scrolling = scrolling,
    revealActive = revealActive,
)

/**
 * 本地音乐页：申请权限或关联外部目录 → 扫 MediaStore + SAF 目录 → 列表 → 点一首开始播。
 * 顶栏提供「搜索 / 随机 / 排序 / 更多」四个图标：排序点开精致小选单，更多菜单瘦身为关联目录、扫描、多选与紧凑短音频过滤胶囊。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocalScreen(
    pageActive: Boolean,
    isPlaying: Boolean,
    onOpenSearch: () -> Unit,
    palette: Palette,
    currentId: String?,
    favorites: Set<String>,
    onPlay: (Track, List<Track>) -> Unit,
    onPlayNext: (Track) -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onShuffle: (List<Track>) -> Unit,
    onFilesDeleted: (Set<String>) -> Unit,
) {
    val s = LocalStrings.current
    val lm = s.localManage
    val actions = ActionText.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val permission = if (Build.VERSION.SDK_INT >= 33) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    val catalog = LocalAudioCatalog.current
    val granted = catalog.canRead
    val scannedTracks = catalog.tracks.orEmpty()
    val scanned = catalog.tracks != null
    val prefs = remember(context) { AppPrefs.prefs(context) }
    val minDurationSec by remember(context) { AppPrefs.minLocalDurationSecFlow(context) }.collectAsState()
    val linkedFolders by remember(context) { AppPrefs.linkedFoldersFlow(context) }.collectAsState()
    var sortByAdded by remember { mutableStateOf(prefs.getBoolean(SORT_BY_ADDED, false)) }
    var sortMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var showLinkedFolders by remember { mutableStateOf(false) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable(stateSaver = com.qinly.music.ui.components.StringListSaver) {
        mutableStateOf(emptyList())
    }
    var confirmUris by rememberSaveable(stateSaver = com.qinly.music.ui.components.StringListSaver) {
        mutableStateOf(emptyList())
    }
    var permissionRequested by rememberSaveable { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val revision by SongEdits.revision.collectAsState()
    val displayTracks = remember(scannedTracks, revision) {
        scannedTracks.associate { track -> track.id to (SongEdits.get(context, track)?.applyTo(track) ?: track) }
    }
    val tracks = remember(scannedTracks, sortByAdded, displayTracks) {
        val collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE).apply { strength = Collator.PRIMARY }
        val byTitle = compareBy(collator) { track: Track -> displayTracks.getValue(track.id).title }.thenBy { it.id }
        if (sortByAdded) scannedTracks.sortedWith(compareByDescending<Track> { it.dateAdded }.then(byTitle))
        else scannedTracks.sortedWith(byTitle)
    }
    val results = remember(tracks, query, displayTracks) {
        val term = query.trim()
        if (term.isEmpty()) tracks else tracks.filter { track ->
            val display = displayTracks.getValue(track.id)
            display.title.contains(term, ignoreCase = true) || display.artist.contains(term, ignoreCase = true) ||
                display.album.contains(term, ignoreCase = true)
        }
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { ok ->
        permissionRequested = true
        if (ok) catalog.refresh()
    }

    // 列表状态提到标题行之前：筛选与排序切换后复用同一份滚动状态。
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val scrollAssist = rememberScrollAssistState(listState)
    val trackIndex = remember(results, currentId) { results.indexOfFirst { it.id == currentId } }
    val currentIndex = if (trackIndex < 0) -1 else trackIndex + 1 // 首项是曲目计数。
    var landing by remember { mutableIntStateOf(-1) }

    fun closeSearch() {
        focusManager.clearFocus()
        searchOpen = false
        query = ""
        listState.requestScrollToItem(0)
    }
    fun endSelection() {
        selecting = false
        selected = emptyList()
    }
    LaunchedEffect(pageActive) {
        if (pageActive) {
            // 每次切回本地音乐页均触发防抖轻刷，确保青律与外部下载的新歌及时显示且不闪屏。
            catalog.refreshOnTabActive()
        } else {
            sortMenu = false
            moreMenu = false
            focusManager.clearFocus()
            endSelection()
            confirmUris = emptyList()
        }
    }
    BackHandler(pageActive && (searchOpen || selecting || confirmUris.isNotEmpty())) {
        when {
            confirmUris.isNotEmpty() -> Unit
            selecting -> endSelection()
            else -> closeSearch()
        }
    }

    if (confirmUris.isNotEmpty()) {
        val requested = confirmUris
        val track = requested.singleOrNull()?.let { uri -> tracks.firstOrNull { it.uri == uri } }
        LocalDeleteDialog(requested, track?.let { displayTracks[it.id]?.title }.orEmpty(), palette) { deleted ->
            if (confirmUris != requested) return@LocalDeleteDialog
            confirmUris = emptyList()
            if (deleted.isNotEmpty()) {
                catalog.removeUris(deleted)
                onFilesDeleted(deleted)
                endSelection()
                // 取消不报成功，部分失败沿用删除弹窗的原因，数量只取系统已确认的 URI。
                if (deleted == requested.toSet()) Hints.show(actions.filesDeleted(deleted.size))
            }
        }
    }

    if (showLinkedFolders) {
        LinkedFoldersSheet(palette = palette, onDismiss = { showLinkedFolders = false })
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selecting) IconAction(Lucide.X, palette, s.cancel, onClick = { endSelection() })
            Text(
                text = when {
                    !selecting -> s.localMusic
                    selected.isEmpty() -> s.selectTracks
                    else -> s.selectedTracks(selected.size)
                },
                style = when {
                    LocalDensity.current.fontScale > 1.3f -> AppTypography.titleMedium
                    selecting || androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 380 ||
                        LocalDensity.current.fontScale > 1.15f -> AppTypography.displaySmall
                    else -> AppTypography.displayLarge
                },
                color = palette.onBackground,
                modifier = Modifier.weight(1f).semantics {
                    if (selecting) liveRegion = LiveRegionMode.Polite
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (selecting) {
                if (selected.isNotEmpty()) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        TextButton(
                            modifier = Modifier.heightIn(min = 48.dp),
                            onClick = { if (confirmUris.isEmpty()) confirmUris = selected },
                        ) {
                            Text(s.deleteFiles(selected.size), color = palette.accent)
                        }
                    }
                }
            } else {
                if (tracks.isNotEmpty()) {
                    IconAction(
                        Lucide.Search, palette,
                        if (searchOpen) "${s.close} · ${s.searchLocal}" else s.searchLocal,
                        onClick = { if (searchOpen) closeSearch() else searchOpen = true },
                        modifier = Modifier.semantics { this.selected = searchOpen },
                        tint = if (searchOpen) palette.accent else null,
                    )
                    if (results.isNotEmpty()) {
                        IconAction(Lucide.Shuffle, palette, s.shuffle, onClick = {
                            focusManager.clearFocus()
                            onShuffle(results)
                        })
                    }
                    // 排序恢复至顶栏独立图标，点开双主题边框浮层小菜单勾选「歌名 / 添加时间」。
                    Box {
                        IconAction(
                            icon = Lucide.ListOrdered,
                            palette = palette,
                            contentDescription = "${s.sortTracks} · ${if (sortByAdded) s.dateAdded else s.songTitle}",
                            tint = if (sortMenu || sortByAdded) palette.accent else null,
                            modifier = Modifier.semantics { this.selected = sortMenu || sortByAdded },
                            onClick = {
                                focusManager.clearFocus()
                                moreMenu = false
                                sortMenu = true
                            },
                        )
                        QinlyDropdownMenu(
                            expanded = sortMenu,
                            onDismissRequest = { sortMenu = false },
                            palette = palette,
                            modifier = Modifier.widthIn(min = 172.dp),
                        ) {
                            Text(
                                text = s.sortTracks,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                style = AppTypography.bodySmall,
                                color = palette.onBackgroundMuted,
                            )
                            listOf(s.songTitle to false, s.dateAdded to true).forEach { (label, added) ->
                                val current = sortByAdded == added
                                DropdownMenuItem(
                                    modifier = Modifier.heightIn(min = 48.dp).semantics { this.selected = current },
                                    text = {
                                        Text(
                                            text = label,
                                            style = AppTypography.bodyLarge,
                                            color = if (current) palette.accent else palette.onBackground,
                                        )
                                    },
                                    trailingIcon = {
                                        if (current) Icon(Lucide.Check, null, tint = palette.accent, modifier = Modifier.size(18.dp))
                                    },
                                    onClick = {
                                        sortMenu = false
                                        if (sortByAdded != added) {
                                            sortByAdded = added
                                            prefs.edit().putBoolean(SORT_BY_ADDED, added).apply()
                                            listState.requestScrollToItem(0)
                                            Hints.show("${s.sortTracks} · $label")
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
                Box {
                    IconAction(
                        icon = Lucide.EllipsisVertical,
                        palette = palette,
                        contentDescription = lm.moreActions,
                        tint = if (moreMenu) palette.accent else null,
                        onClick = {
                            focusManager.clearFocus()
                            sortMenu = false
                            moreMenu = true
                        },
                    )
                    QinlyDropdownMenu(
                        expanded = moreMenu,
                        onDismissRequest = { moreMenu = false },
                        palette = palette,
                        modifier = Modifier.widthIn(min = 240.dp, max = 296.dp),
                    ) {
                        DropdownMenuItem(
                            modifier = Modifier.heightIn(min = 48.dp),
                            leadingIcon = { Icon(Lucide.ListPlus, null, tint = palette.accent, modifier = Modifier.size(20.dp)) },
                            text = { Text(lm.linkedFoldersTitle, color = palette.onBackground) },
                            onClick = {
                                moreMenu = false
                                showLinkedFolders = true
                            },
                        )
                        DropdownMenuItem(
                            modifier = Modifier.heightIn(min = 48.dp),
                            leadingIcon = { Icon(Lucide.RotateCw, null, tint = palette.onBackground, modifier = Modifier.size(20.dp)) },
                            text = { Text(lm.rescanLibrary, color = palette.onBackground) },
                            onClick = {
                                moreMenu = false
                                catalog.rescanStorage()
                                Hints.show(lm.rescanningToast)
                            },
                        )
                        if (results.isNotEmpty()) {
                            DropdownMenuItem(
                                modifier = Modifier.heightIn(min = 48.dp),
                                leadingIcon = { Icon(Lucide.ListTodo, null, tint = palette.onBackground, modifier = Modifier.size(20.dp)) },
                                text = { Text(s.selectTracks, color = palette.onBackground) },
                                onClick = {
                                    moreMenu = false
                                    selecting = true
                                },
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                            color = palette.divider,
                        )
                        Column(
                            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = lm.durationFilterTitle,
                                style = AppTypography.bodySmall,
                                color = palette.onBackgroundMuted,
                            )
                            FlowRow(
                                modifier = Modifier.selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(0, 30, 60).forEach { sec ->
                                    val current = minDurationSec == sec
                                    val label = lm.durationFilterSummary(sec)
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (current) palette.accent.copy(alpha = 0.16f) else palette.surface,
                                        border = BorderStroke(
                                            width = if (current) 1.5.dp else 1.dp,
                                            color = if (current) palette.accent else palette.divider,
                                        ),
                                        modifier = Modifier
                                            .heightIn(min = 40.dp)
                                            .selectable(
                                                selected = current,
                                                role = androidx.compose.ui.semantics.Role.RadioButton,
                                                onClick = {
                                                    moreMenu = false
                                                    if (minDurationSec != sec) {
                                                        AppPrefs.setMinLocalDurationSec(context, sec)
                                                        Hints.show("${lm.durationFilterTitle} · $label")
                                                    }
                                                },
                                            ),
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = label,
                                                style = AppTypography.bodySmall,
                                                color = if (current) palette.accent else palette.onBackground,
                                                maxLines = 1,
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

        if (searchOpen) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { if (pageActive && !selecting) focus.requestFocus() }
            OutlinedTextField(
                value = query,
                onValueChange = {
                    // 每次输入只按当前查询过滤，列表立即回到新结果开头。
                    query = it
                    listState.requestScrollToItem(0)
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).focusRequester(focus),
                label = { Text(s.searchLocal) },
                singleLine = true,
                trailingIcon = { IconAction(Lucide.X, palette, s.close, onClick = { closeSearch() }) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = palette.onBackground, unfocusedTextColor = palette.onBackground,
                    focusedLabelColor = palette.accent, unfocusedLabelColor = palette.onBackground,
                    focusedBorderColor = palette.accent, unfocusedBorderColor = palette.divider,
                    cursorColor = palette.accent,
                ),
            )
        }

        if (!granted && linkedFolders.isEmpty()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    s.permissionNeeded,
                    style = AppTypography.bodyLarge,
                    color = palette.onBackground,
                )
                Spacer(Modifier.height(8.dp))
                val hostActivity = remember(context) {
                    generateSequence(context) { (it as? ContextWrapper)?.baseContext }
                        .filterIsInstance<Activity>().firstOrNull()
                }
                val permanentlyDenied = permissionRequested && hostActivity != null &&
                    !ActivityCompat.shouldShowRequestPermissionRationale(hostActivity, permission)
                Text(
                    if (permanentlyDenied) s.permissionDeniedPermanently else s.permissionHint,
                    style = AppTypography.bodyMedium,
                    color = palette.onBackgroundMuted,
                )
                Spacer(Modifier.height(16.dp))
                TextButton(
                    onClick = {
                        if (permanentlyDenied) {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null),
                                    )
                                )
                            }.onFailure {
                                Hints.show(s.permissionDeniedPermanently)
                            }
                        } else {
                            launcher.launch(permission)
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(
                        if (permanentlyDenied) s.openAppSettings else s.grant,
                        style = AppTypography.bodyLarge,
                        color = palette.accent,
                    )
                }
                TextButton(
                    onClick = { showLinkedFolders = true },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(lm.linkedFoldersTitle, style = AppTypography.bodyMedium, color = palette.onBackgroundMuted)
                }
            }
            return@Column
        }

        if (tracks.isNotEmpty() && results.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(s.noLocalMatches, color = palette.onBackground)
                TextButton(onClick = {
                    query = ""
                    listState.requestScrollToItem(0)
                }) { Text(s.clearSearch, color = palette.accent) }
            }
            return@Column
        }

        if (scanned && tracks.isEmpty()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(s.noAudio, style = AppTypography.bodyLarge, color = palette.onBackground)
                Spacer(Modifier.height(8.dp))
                Text(s.noAudioHint, style = AppTypography.bodyMedium, color = palette.onBackgroundMuted)
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = { showLinkedFolders = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(lm.linkedFoldersTitle, color = palette.accent)
                }
                TextButton(onClick = onOpenSearch, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(s.tabSearch, color = palette.onBackgroundMuted)
                }
            }
            return@Column
        }

        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
            ) {
                item(contentType = "groupHeader") {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        GroupLabel(s.songCount(results.size), palette)
                    }
                }
                itemsIndexed(results, key = { _, track -> track.id }, contentType = { _, _ -> "track" }) { index, track ->
                    val landingAlpha by androidx.compose.animation.core.animateFloatAsState(
                        targetValue = if (landing == index + 1) 0.14f else 0f,
                        animationSpec = androidx.compose.animation.core.tween(500),
                        label = "landingAlpha",
                    )
                    Box {
                        TrackRow(
                            index = index + 1,
                            track = track,
                            palette = palette,
                            isCurrent = track.id == currentId,
                            // 脉冲画在行自己的底色上：父容器的 tint 会被当前行的不透明底色盖住
                            highlight = landingAlpha, isPlaying = isPlaying,
                            onClick = {
                                if (selecting) track.uri?.let { uri ->
                                    selected = if (uri in selected) selected - uri else selected + uri
                                } else {
                                    focusManager.clearFocus()
                                    onPlay(track, results)
                                }
                            },
                            selected = if (selecting) track.uri in selected else null,
                            trailing = {
                                TrackActionsMenu(
                                    title = displayTracks.getValue(track.id).title,
                                    palette = palette,
                                    isCurrent = track.id == currentId,
                                    isFavorite = track.id in favorites,
                                    onOpen = { focusManager.clearFocus() },
                                    onPlayNext = { onPlayNext(track) },
                                    onToggleFavorite = { onToggleFavorite(track) },
                                    onAddToPlaylist = { onAddToPlaylist(track) },
                                    extra = TrackMenuAction(Lucide.Trash2, s.deleteFile, enabled = track.uri != null) {
                                        track.uri?.let { confirmUris = listOf(it) }
                                    },
                                )
                            },
                        )
                    }
                    Hairline(palette)
                }
            }
            ThinScrollbarInternal(
                listState = listState,
                palette = palette,
                assist = scrollAssist,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 2.dp),
            )
            ScrollLocateCurrentFab(
                palette = palette,
                listState = listState,
                targetIndex = currentIndex,
                lastIndex = results.size,
                enabled = pageActive && !selecting,
                scrollAssist = scrollAssist,
                onLandingChange = { landing = it },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = 16.dp),
            )
        }
    }
}
