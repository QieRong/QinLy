package com.qinly.music.ui.components

import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.qinly.music.i18n.ExtraStrings
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.wbUi
import com.qinly.music.playback.MatchCache
import com.qinly.music.playback.TempCacheEvictor
import com.qinly.music.ui.Hints
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 缓存与联网设置四形态自适应弹层：
 * 1. 联网控制：一键仅离线模式、自动匹配封面/歌词（离线开启时自动灰化）；
 * 2. 已保存的歌曲信息：永久保留在 filesDir/matched-meta/，只读展示条数与占用，清理缓存不删除；
 * 3. 临时缓存：四档软上限（50/100/200/500 MB）LRU 自动裁剪 + 二次确认手动清理。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CacheSettingsDialog(palette: Palette, onDismiss: () -> Unit) {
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
                        .heightIn(max = (maxHeight * 0.90f).coerceAtMost(660.dp)),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    contentColor = palette.onBackground,
                ) {
                    CacheSettingsBody(palette = palette, onDismiss = onDismiss, isBottomSheet = false)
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
            CacheSettingsBody(palette = palette, onDismiss = onDismiss, isBottomSheet = true)
        }
    }
}

@Composable
private fun CacheSettingsBody(
    palette: Palette,
    onDismiss: () -> Unit,
    isBottomSheet: Boolean,
) {
    val s = LocalStrings.current
    val extra = ExtraStrings.current
    val wb = s.wbUi
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val offlineOnly by remember(context) { AppPrefs.offlineOnlyFlow(context) }.collectAsState()
    val limitMb by remember(context) { AppPrefs.tempCacheLimitMbFlow(context) }.collectAsState()
    var art by remember { mutableStateOf(MatchCache.autoArtwork(context)) }
    var lyrics by remember { mutableStateOf(MatchCache.autoLyrics(context)) }
    var savedStats by remember { mutableStateOf<MatchCache.MatchedMetaStats?>(null) }
    var tempBytes by remember { mutableStateOf<Long?>(null) }
    var busy by remember { mutableStateOf(true) }
    var confirmClear by remember { mutableStateOf(false) }

    suspend fun reloadStats() {
        savedStats = MatchCache.matchedStats(context)
        tempBytes = MatchCache.size(context)
    }

    LaunchedEffect(context) {
        reloadStats()
        busy = false
    }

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
                .padding(start = 20.dp, end = 8.dp, top = if (isBottomSheet) 0.dp else 12.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = extra.cacheSettings,
                modifier = Modifier.weight(1f).semantics { heading() },
                style = AppTypography.titleLarge,
                color = palette.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconAction(Lucide.X, palette, s.close, onClick = onDismiss)
        }

        // 第 1 组：联网控制
        SectionHeader(wb.cacheNetworkGroup, palette)
        ToggleOptionRow(
            title = wb.offlineModeTitle,
            subtitle = wb.offlineModeHint,
            checked = offlineOnly,
            enabled = true,
            palette = palette,
            onCheckedChange = { AppPrefs.setOfflineOnly(context, it) },
        )
        ToggleOptionRow(
            title = extra.autoArt,
            subtitle = null,
            checked = art && !offlineOnly,
            enabled = !offlineOnly,
            palette = palette,
            onCheckedChange = {
                art = it
                MatchCache.setArtwork(context, it)
            },
        )
        ToggleOptionRow(
            title = extra.autoLyric,
            subtitle = null,
            checked = lyrics && !offlineOnly,
            enabled = !offlineOnly,
            palette = palette,
            onCheckedChange = {
                lyrics = it
                MatchCache.setLyrics(context, it)
            },
        )

        Spacer(Modifier.height(6.dp))
        Hairline(palette)

        // 第 2 组：永久保留的已匹配歌曲信息（只读统计，清理缓存绝不删除）
        SectionHeader(wb.cacheSavedGroup, palette)
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, palette.divider),
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val stats = savedStats
                Text(
                    text = if (busy || stats == null) extra.loading else wb.cacheSavedSummary(
                        stats.lyricsCount,
                        stats.artworkCount,
                        Formatter.formatFileSize(context, stats.totalBytes),
                    ),
                    style = AppTypography.bodyLarge,
                    color = palette.onBackground,
                )
                Text(
                    text = wb.cacheSavedProtectedHint,
                    style = AppTypography.bodySmall,
                    color = palette.onBackgroundMuted,
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Hairline(palette)

        // 第 3 组：临时缓存与 LRU 软上限
        SectionHeader(wb.cacheTempGroup, palette)
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(wb.cacheTempLimitLabel, style = AppTypography.bodyMedium, color = palette.onBackground)
            Row(
                Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TempCacheEvictor.LIMIT_OPTIONS_MB.forEach { option ->
                    val selected = limitMb == option
                    Surface(
                        selected = selected,
                        onClick = {
                            if (!selected) {
                                AppPrefs.setTempCacheLimitMb(context, option)
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        MatchCache.trimTempCache(context.cacheDir, option)
                                    }
                                    tempBytes = MatchCache.size(context)
                                }
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, if (selected) palette.accent else palette.divider),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { role = Role.RadioButton },
                    ) {
                        Row(
                            Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (selected) {
                                LineIcon(Lucide.Check, palette, Modifier.size(14.dp), tint = palette.accent)
                                Spacer(Modifier.width(3.dp))
                            }
                            Text(
                                text = "${option}M",
                                style = AppTypography.bodySmall,
                                color = if (selected) palette.accent else palette.onBackground,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            val sizeText = when {
                busy -> extra.loading
                tempBytes == null -> extra.cacheFailed
                else -> wb.cacheTempSize(Formatter.formatFileSize(context, tempBytes ?: 0L))
            }
            Text(sizeText, style = AppTypography.bodySmall, color = palette.onBackgroundMuted)

            OutlinedButton(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                enabled = !busy && tempBytes != 0L,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, palette.divider),
                onClick = {
                    if (tempBytes != null) {
                        confirmClear = true
                    } else {
                        busy = true
                        scope.launch {
                            reloadStats()
                            busy = false
                        }
                    }
                },
            ) {
                Text(
                    text = if (tempBytes == null && !busy) s.retry else wb.cacheTempClear,
                    color = if (!busy && tempBytes != 0L) palette.onBackground else palette.onBackgroundMuted,
                )
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text(wb.cacheTempClearConfirmTitle, color = palette.onBackground) },
            text = { Text(wb.cacheTempClearConfirmBody, color = palette.onBackgroundMuted) },
            confirmButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = {
                        // 快速连点只执行一次清理，先关闭弹窗再锁住状态。
                        confirmClear = false
                        if (!busy) {
                            busy = true
                            scope.launch {
                                val ok = MatchCache.clear(context)
                                reloadStats()
                                busy = false
                                Hints.show(if (ok) wb.cacheTempCleared else extra.cacheFailed)
                            }
                        }
                    },
                ) { Text(wb.cacheTempClear, color = palette.accent) }
            },
            dismissButton = {
                TextButton(
                    modifier = Modifier.heightIn(min = 48.dp),
                    onClick = { confirmClear = false },
                ) { Text(s.cancel, color = palette.onBackground) }
            },
        )
    }
}

@Composable
private fun SectionHeader(title: String, palette: Palette) {
    Text(
        text = title,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp).semantics { heading() },
        style = AppTypography.labelLarge,
        color = palette.accent,
    )
}

@Composable
private fun ToggleOptionRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    enabled: Boolean,
    palette: Palette,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = AppTypography.bodyLarge,
                color = if (enabled) palette.onBackground else palette.onBackgroundMuted,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = AppTypography.bodySmall,
                    color = palette.onBackgroundMuted,
                )
            }
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = null)
    }
}
