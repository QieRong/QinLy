package com.qinly.music.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.BackupLocalMatchPlan
import com.qinly.music.data.BackupManager
import com.qinly.music.data.BackupMatchSkipReason
import com.qinly.music.data.BackupTooLarge
import com.qinly.music.data.BackupParseResult
import com.qinly.music.data.BackupPayload
import com.qinly.music.data.RestoreStrategy
import com.qinly.music.data.SongEdits
import com.qinly.music.data.UserPlaylists
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.listeningStats
import com.qinly.music.i18n.wbUi
import com.qinly.music.qinlyContainer
import com.qinly.music.ui.HintTone
import com.qinly.music.ui.Hints
import com.qinly.music.ui.LocalAudioCatalog
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.components.Hairline
import com.qinly.music.ui.components.IconAction
import com.qinly.music.ui.components.LineIcon
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.ThemeMode
import com.qinly.music.ui.theme.rememberReducedMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MAX_BACKUP_FILE_BYTES = BackupManager.FILE_LIMIT

/**
 * 「数据备份与恢复」独立二级页面：
 * - 展示本机歌单、收藏、手工歌词/编辑、时间轴偏移计数；
 * - SAF JSON 导出（防连点重入、记录上次导出时间）；
 * - SAF JSON 恢复三步安全闭环：读取校验 → 预览与合并/覆盖策略确认 → 事务快照写入与失败自动回滚。
 */
@Composable
internal fun BackupRestoreScreen(
    palette: Palette,
    onBack: () -> Unit,
    onApplyTheme: (ThemeMode) -> Unit,
    onApplyLang: (String) -> Unit,
) {
    val s = LocalStrings.current
    val wb = s.wbUi
    val ls = s.listeningStats
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val catalog = LocalAudioCatalog.current
    val localTracks = catalog.tracks.orEmpty()

    val playlists by remember(context) { UserPlaylists.observe(context) }.collectAsState()
    val favorites by remember(context) { AppPrefs.favoritesFlow(context) }.collectAsState()
    val editRevision by SongEdits.revision.collectAsState()
    val (editsCount, offsetsCount) = remember(context, editRevision) { SongEdits.counts(context) }
    val statsStore = remember(context) { context.qinlyContainer().listeningStatsStore }
    val statsRevision by statsStore.revision.collectAsState()
    val statsCount by produceState(initialValue = 0, statsStore, statsRevision) {
        value = withContext(Dispatchers.IO) { statsStore.readAll().size }
    }
    val playlistTrackCount = remember(playlists) { playlists.sumOf { it.tracks.size } }
    var lastExportMs by remember(context) { mutableLongStateOf(AppPrefs.lastBackupExportMs(context)) }

    var exporting by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(false) }
    var pendingPreview by remember { mutableStateOf<Pair<BackupPayload, BackupLocalMatchPlan>?>(null) }
    val hasLocalPermission = catalog.canRead || catalog.tracks != null
    val isCatalogReady = catalog.tracks != null && !catalog.scanning

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri == null || exporting) return@rememberLauncherForActivityResult
        exporting = true
        scope.launch {
            try {
                val (time, count) = withContext(Dispatchers.IO) {
                    val payload = BackupManager.capture(context, localTracks)
                    BackupManager.writeLimited(payload) {
                        checkNotNull(context.contentResolver.openOutputStream(uri, "wt"))
                    }
                    AppPrefs.setLastBackupExportMs(context, payload.exportedAtMs)
                    payload.exportedAtMs to payload.listeningRecords.size
                }
                lastExportMs = time
                Hints.show("${wb.backupExportSuccess} · ${ls.backupStatsCount(count)}")
            } catch (_: BackupTooLarge) {
                Hints.show(wb.backupTooLarge, tone = HintTone.Error)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                Hints.show(wb.backupExportFailed, tone = HintTone.Error)
            } finally {
                exporting = false
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null || reading || restoring) return@rememberLauncherForActivityResult
        reading = true
        scope.launch {
            val parseResult = withContext(Dispatchers.IO) {
                try {
                    val raw = context.contentResolver.openInputStream(uri)?.use { input ->
                        BackupManager.readUtf8Limited(input, MAX_BACKUP_FILE_BYTES)
                    } ?: return@withContext BackupParseResult.InvalidFormat
                    BackupManager.decode(raw)
                } catch (_: Exception) {
                    BackupParseResult.InvalidFormat
                }
            }
            reading = false
            when (parseResult) {
                is BackupParseResult.Valid -> {
                    val plan = withContext(Dispatchers.Default) {
                        BackupManager.previewLocalMatchPlan(
                            payload = parseResult.payload,
                            localCatalog = localTracks,
                            catalogReady = isCatalogReady,
                            hasPermission = hasLocalPermission,
                        )
                    }
                    pendingPreview = parseResult.payload to plan
                }
                is BackupParseResult.UnsupportedVersion ->
                    Hints.show(wb.backupUnsupportedVersion(parseResult.version), tone = HintTone.Error)
                BackupParseResult.ChecksumMismatch ->
                    Hints.show(wb.backupChecksumMismatch, tone = HintTone.Error)
                BackupParseResult.InvalidFormat ->
                    Hints.show(wb.backupInvalidFile, tone = HintTone.Error)
            }
        }
    }

    val reducedMotion = rememberReducedMotion()
    val exportInteraction = remember { MutableInteractionSource() }
    val exportPressed by exportInteraction.collectIsPressedAsState()
    val exportScale by animateFloatAsState(
        targetValue = if (exportPressed && !reducedMotion && !exporting) 0.94f else 1f,
        animationSpec = tween(if (reducedMotion) 0 else 120),
        label = "backupExportPress",
    )

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val contentMax = maxWidth.coerceAtMost(840.dp)
        Column(
            Modifier
                .widthIn(max = contentMax)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconAction(Lucide.ChevronLeft, palette, s.back, onClick = onBack)
            }
            Text(
                text = wb.backupTitle,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).semantics { heading() },
                style = AppTypography.displayLarge,
                color = palette.onBackground,
            )
            Text(
                text = wb.backupSubtitle,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                style = AppTypography.bodyMedium,
                color = palette.onBackgroundMuted,
            )

            Spacer(Modifier.height(14.dp))

            // 区域 A：本机数据概览
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(MaterialTheme.shapes.large)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Text(
                    text = wb.backupOverviewGroup,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp),
                    style = AppTypography.labelLarge,
                    color = palette.accent,
                )
                OverviewRow(wb.backupPlaylistsCount(playlists.size, playlistTrackCount), palette)
                Hairline(palette)
                OverviewRow(wb.backupFavoritesCount(favorites.size), palette)
                Hairline(palette)
                OverviewRow(wb.backupEditsCount(editsCount), palette)
                Hairline(palette)
                OverviewRow(wb.backupOffsetsCount(offsetsCount), palette)
                Hairline(palette)
                OverviewRow(ls.backupStatsCount(statsCount), palette)
                Hairline(palette)
                Text(
                    text = wb.backupExcludedNote,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    style = AppTypography.bodySmall,
                    color = palette.onBackgroundMuted,
                )
            }

            Spacer(Modifier.height(20.dp))

            // 区域 B：导出备份
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !exporting && !reading && !restoring,
                    interactionSource = exportInteraction,
                    onClick = {
                        // 快速连点防重入：由 exporting 锁定单次导出。
                        val fileName = defaultBackupFileName()
                        try {
                            exportLauncher.launch(fileName)
                        } catch (_: android.content.ActivityNotFoundException) {
                            Hints.show(wb.backupExportFailed, tone = HintTone.Error)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .graphicsLayer { scaleX = exportScale; scaleY = exportScale },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = palette.onAccent,
                        disabledContainerColor = palette.divider,
                        disabledContentColor = palette.onBackgroundMuted,
                    ),
                ) {
                    Icon(Lucide.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (exporting) wb.backupExporting else wb.backupExportAction, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (lastExportMs > 0L) {
                    Text(
                        text = wb.backupLastExport(formatBackupTime(lastExportMs)),
                        modifier = Modifier.padding(horizontal = 4.dp),
                        style = AppTypography.bodySmall,
                        color = palette.onBackgroundMuted,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // 区域 C：从备份恢复
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                OutlinedButton(
                    enabled = !exporting && !reading && !restoring,
                    onClick = {
                        try {
                            importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        } catch (_: android.content.ActivityNotFoundException) {
                            Hints.show(wb.backupInvalidFile, tone = HintTone.Error)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, palette.divider),
                ) {
                    Icon(Lucide.RotateCw, contentDescription = null, tint = palette.onBackground, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = when {
                            reading -> wb.backupReading
                            restoring -> wb.backupRestoring
                            else -> wb.backupRestoreAction
                        },
                        color = palette.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    pendingPreview?.let { (payload, matchPlan) ->
        BackupRestorePreviewDialog(
            palette = palette,
            payload = payload,
            matchPlan = matchPlan,
            restoring = restoring,
            onDismiss = { if (!restoring) pendingPreview = null },
            onConfirm = { strategy, restoreSettings ->
                if (restoring) return@BackupRestorePreviewDialog
                restoring = true
                scope.launch {
                    val latestTracks = catalog.tracks.orEmpty()
                    val latestReady = catalog.tracks != null && !catalog.scanning
                    val latestPerm = catalog.canRead || catalog.tracks != null
                    val outcome = BackupManager.restore(
                        context = context,
                        rawPayload = payload,
                        localCatalog = latestTracks,
                        strategy = strategy,
                        onApplyTheme = onApplyTheme,
                        onApplyLang = onApplyLang,
                        restoreSettings = restoreSettings,
                        matchPlan = matchPlan,
                        catalogReady = latestReady,
                        hasPermission = latestPerm,
                    )
                    restoring = false
                    if (outcome.catalogChanged) {
                        // 提交前曲库变化时重算匹配表并留停弹窗，要求用户再次确认。
                        val refreshedPlan = withContext(Dispatchers.Default) {
                            BackupManager.previewLocalMatchPlan(
                                payload = payload,
                                localCatalog = latestTracks,
                                catalogReady = latestReady,
                                hasPermission = latestPerm,
                            )
                        }
                        pendingPreview = payload to refreshedPlan
                        Hints.show(wb.backupCatalogChangedNotice)
                    } else {
                        pendingPreview = null
                        if (outcome.ok) {
                            Hints.show(wb.backupRestoreSuccess(outcome.playlistsCount, outcome.favoritesCount, outcome.editsCount))
                        } else {
                            val message = if (outcome.rollbackFailed) wb.backupRollbackFailed else wb.backupRestoreFailed
                            Hints.show(message, tone = HintTone.Error)
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun OverviewRow(text: String, palette: Palette) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = AppTypography.bodyLarge, color = palette.onBackground)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BackupRestorePreviewDialog(
    palette: Palette,
    payload: BackupPayload,
    matchPlan: BackupLocalMatchPlan,
    restoring: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (RestoreStrategy, Boolean) -> Unit,
) {
    val metrics = rememberWindowMetrics()
    if (metrics.useCenteredSheetDialog) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier
                        .widthIn(max = 480.dp)
                        .fillMaxWidth(0.92f)
                        .heightIn(max = (maxHeight * 0.90f).coerceAtMost(640.dp)),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    contentColor = palette.onBackground,
                ) {
                    RestorePreviewBody(palette, payload, matchPlan, restoring, onDismiss, onConfirm, isBottomSheet = false)
                }
            }
        }
    } else {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            contentColor = palette.onBackground,
        ) {
            RestorePreviewBody(palette, payload, matchPlan, restoring, onDismiss, onConfirm, isBottomSheet = true)
        }
    }
}

@Composable
private fun RestorePreviewBody(
    palette: Palette,
    payload: BackupPayload,
    matchPlan: BackupLocalMatchPlan,
    restoring: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (RestoreStrategy, Boolean) -> Unit,
    isBottomSheet: Boolean,
) {
    val s = LocalStrings.current
    val wb = s.wbUi
    val ls = s.listeningStats
    var strategy by remember { mutableStateOf(RestoreStrategy.Merge) }
    var restoreSettings by remember { mutableStateOf(false) }
    val matchPreview = matchPlan.toPreview()
    val playlistTracks = payload.playlists.sumOf { it.tracks.size }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .then(if (isBottomSheet) Modifier.navigationBarsPadding() else Modifier)
            .padding(bottom = 20.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = if (isBottomSheet) 0.dp else 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = wb.backupPreviewTitle,
                modifier = Modifier.weight(1f).semantics { heading() },
                style = AppTypography.titleLarge,
                color = palette.onBackground,
            )
            IconAction(Lucide.X, palette, s.close, onClick = onDismiss)
        }

        Text(
            text = wb.backupPreviewMeta(payload.appVersion, formatBackupTime(payload.exportedAtMs)),
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
            style = AppTypography.bodySmall,
            color = palette.onBackgroundMuted,
        )

        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, palette.divider),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(wb.backupPlaylistsCount(payload.playlists.size, playlistTracks), style = AppTypography.bodyMedium, color = palette.onBackground)
                Text(wb.backupFavoritesCount(payload.favoriteIds.size), style = AppTypography.bodyMedium, color = palette.onBackground)
                Text(wb.backupEditsCount(payload.songEdits.size), style = AppTypography.bodyMedium, color = palette.onBackground)
                if (payload.hasListeningRecords) {
                    Text(ls.backupStatsCount(payload.listeningRecords.size), style = AppTypography.bodyMedium, color = palette.onBackground)
                }
                if (matchPreview.totalLocalTracks > 0) {
                    Text(
                        wb.backupPreviewMatchedLocal(matchPreview.matchedLocalTracks, matchPreview.totalLocalTracks),
                        style = AppTypography.bodySmall,
                        color = palette.accent,
                    )
                    if (matchPreview.skippedCount > 0) {
                        Text(
                            wb.backupSkippedLocalSummary(matchPreview.skippedCount),
                            style = AppTypography.bodySmall,
                            color = palette.onBackgroundMuted,
                        )
                        val reasonLine = matchPreview.skippedByReason.entries.joinToString(" · ") { (reason, count) ->
                            val label = when (reason) {
                                BackupMatchSkipReason.CatalogNotReady -> wb.backupSkipCatalogNotReady
                                BackupMatchSkipReason.NoPermission -> wb.backupSkipNoPermission
                                BackupMatchSkipReason.AmbiguousTie -> wb.backupSkipAmbiguous
                                BackupMatchSkipReason.DifferentRecording -> wb.backupSkipDifferentRecording
                                BackupMatchSkipReason.MissingFingerprint,
                                BackupMatchSkipReason.EmptyTitle -> wb.backupSkipMissingFingerprint
                                BackupMatchSkipReason.NoCandidate -> wb.backupSkipNoCandidate
                            }
                            "$label ($count)"
                        }
                        if (reasonLine.isNotEmpty()) {
                            Text(reasonLine, style = AppTypography.bodySmall, color = palette.onBackgroundMuted)
                        }
                    }
                }
            }
        }

        // 设备设置独立勾选（默认关闭，保留本机离线、仅 Wi-Fi、主题与语言）。
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (restoreSettings) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(if (restoreSettings) 1.5.dp else 1.dp, if (restoreSettings) palette.accent else palette.divider),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp)
                .heightIn(min = 48.dp)
                .toggleable(
                    value = restoreSettings,
                    enabled = !restoring,
                    role = Role.Checkbox,
                    onValueChange = { restoreSettings = it },
                ),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(wb.backupRestoreSettingsTitle, style = AppTypography.bodyMedium, color = palette.onBackground)
                    Text(wb.backupRestoreSettingsDesc, style = AppTypography.bodySmall, color = palette.onBackgroundMuted)
                }
                if (restoreSettings) {
                    LineIcon(Lucide.Check, palette, Modifier.size(18.dp), tint = palette.accent)
                }
            }
        }

        Text(
            text = wb.backupStrategyGroup,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            style = AppTypography.labelLarge,
            color = palette.accent,
        )
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StrategyOptionCard(
                title = wb.backupStrategyMergeTitle,
                desc = wb.backupStrategyMergeDesc,
                selected = strategy == RestoreStrategy.Merge,
                palette = palette,
                onClick = { strategy = RestoreStrategy.Merge },
            )
            StrategyOptionCard(
                title = wb.backupStrategyOverwriteTitle,
                desc = if (payload.hasListeningRecords) {
                    listOf(wb.backupStrategyOverwriteDesc, wb.backupOverwriteStats).joinToString("\n")
                } else {
                    wb.backupStrategyOverwriteDesc
                },
                selected = strategy == RestoreStrategy.Overwrite,
                palette = palette,
                onClick = { strategy = RestoreStrategy.Overwrite },
            )
        }

        Spacer(Modifier.height(16.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                enabled = !restoring,
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(s.cancel, color = palette.onBackgroundMuted) }
            Button(
                enabled = !restoring,
                onClick = { onConfirm(strategy, restoreSettings) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = palette.onAccent,
                ),
            ) {
                Text(if (restoring) wb.backupRestoring else wb.backupStartRestore)
            }
        }
    }
}

@Composable
private fun StrategyOptionCard(
    title: String,
    desc: String,
    selected: Boolean,
    palette: Palette,
    onClick: () -> Unit,
) {
    Surface(
        selected = selected,
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) palette.accent else palette.divider),
        modifier = Modifier.fillMaxWidth().semantics { role = Role.RadioButton },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = AppTypography.bodyLarge, color = palette.onBackground)
                Text(desc, style = AppTypography.bodySmall, color = palette.onBackgroundMuted)
            }
            if (selected) {
                LineIcon(Lucide.Check, palette, Modifier.size(18.dp), tint = palette.accent)
            }
        }
    }
}

private fun defaultBackupFileName(): String {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date())
    return "qinly-backup-$stamp.json"
}

private fun formatBackupTime(ms: Long): String {
    if (ms <= 0L) return "--"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date(ms))
}
