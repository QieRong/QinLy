package com.qinly.music.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qinly.music.data.AppPrefs
import com.qinly.music.i18n.AppLanguage
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.downloadCenter
import com.qinly.music.i18n.replayGainUi
import com.qinly.music.i18n.wbUi
import com.qinly.music.playback.DesktopLyricsOverlay
import com.qinly.music.playback.Downloader
import com.qinly.music.playback.PlaybackController
import com.qinly.music.ui.Hints
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.components.Hairline
import com.qinly.music.ui.components.IconAction
import com.qinly.music.ui.components.LanguagePickerDialog
import com.qinly.music.ui.components.LineIcon
import com.qinly.music.ui.components.LyricsSettingsDialog
import com.qinly.music.ui.components.ReplayGainSettingsDialog
import com.qinly.music.ui.components.StreamQualityDialog
import com.qinly.music.ui.components.StreamQualityLabels
import com.qinly.music.ui.components.VersionHistoryData
import com.qinly.music.ui.components.VersionHistoryDialog
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.ThemeMode
import com.qinly.music.ui.theme.rememberReducedMotion

/**
 * 设置页：紧致分组一屏览尽，无多余右侧常驻滚动条。
 * - 主题选项局部反馈，标题、正文与背景始终使用同一色板。
 * - 语言与更多歌词细项（翻译、音译、锁屏、车载与蓝牙歌词）各自收纳进自适应弹层；
 * - 桌面歌词留在主屏直达开关，未授权时跳转系统悬浮窗设置并返回自动生效。
 */
@Composable
internal fun SettingsScreen(
    palette: Palette,
    lang: String,
    themeMode: ThemeMode,
    scroll: ScrollState,
    onBack: (() -> Unit)? = null,
    onSelectLang: ((String) -> Unit)? = null,
    onSelectTheme: ((ThemeMode) -> Unit)? = null,
    onOpenSources: (() -> Unit)? = null,
    onOpenDownloads: (() -> Unit)? = null,
    onOpenBackup: (() -> Unit)? = null,
) {
    val s = LocalStrings.current
    val dc = s.downloadCenter
    val rg = s.replayGainUi
    val wb = s.wbUi
    val context = LocalContext.current
    val downloadTasks by Downloader.tasks.collectAsState()
    val activeDownloadCount = downloadTasks.count { it.isActive }
    var wifiOnly by remember(context) { mutableStateOf(AppPrefs.wifiDownloadsOnly(context)) }
    val showTranslation by remember(context) { AppPrefs.lyricTranslationFlow(context) }.collectAsState()
    val showRomaji by remember(context) { AppPrefs.lyricRomajiFlow(context) }.collectAsState()
    val desktopLyrics by remember(context) { AppPrefs.desktopLyricsFlow(context) }.collectAsState()
    val desktopLyricColor by remember(context) { AppPrefs.desktopLyricColorFlow(context) }.collectAsState()
    val lockScreenLyrics by remember(context) { AppPrefs.lockScreenLyricsFlow(context) }.collectAsState()
    val bluetoothLyrics by remember(context) { AppPrefs.bluetoothLyricsFlow(context) }.collectAsState()
    val microFade by remember(context) { AppPrefs.microFadeFlow(context) }.collectAsState()
    val replayGainSettings by remember(context) { AppPrefs.replayGainFlow(context) }.collectAsState()
    val streamQuality by remember(context) { AppPrefs.streamQualityFlow(context) }.collectAsState()
    val playbackState by PlaybackController.state.collectAsStateWithLifecycle()
    var awaitingOverlayPermission by rememberSaveable { mutableStateOf(false) }
    val extra = com.qinly.music.i18n.ExtraStrings.current
    var showCache by rememberSaveable { mutableStateOf(false) }
    var showAgreement by rememberSaveable { mutableStateOf(false) }
    var showVersionHistory by rememberSaveable { mutableStateOf(false) }
    var showStreamQuality by rememberSaveable { mutableStateOf(false) }
    var showLanguagePicker by rememberSaveable { mutableStateOf(false) }
    var showLyricsSettings by rememberSaveable { mutableStateOf(false) }
    var showReplayGain by rememberSaveable { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    if (onBack != null) {
        DisposableEffect(lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    if (awaitingOverlayPermission) {
                        awaitingOverlayPermission = false
                        if (DesktopLyricsOverlay.hasOverlayPermission(context)) {
                            AppPrefs.setDesktopLyrics(context, true)
                        } else {
                            AppPrefs.setDesktopLyrics(context, false)
                            Hints.show(extra.permissionFailed)
                        }
                    } else {
                        DesktopLyricsOverlay.refreshPermissionState(context)
                    }
                }
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
    }

    fun onToggleDesktopLyrics(target: Boolean) {
        if (!target) {
            awaitingOverlayPermission = false
            AppPrefs.setDesktopLyrics(context, false)
            return
        }
        if (DesktopLyricsOverlay.hasOverlayPermission(context)) {
            AppPrefs.setDesktopLyrics(context, true)
            return
        }
        // 未授悬浮窗权限时先提示并跳转系统授权页，回到设置页自动生效。
        awaitingOverlayPermission = true
        Hints.show(s.desktopLyricsPermissionHint)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val specific = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(specific)
            } catch (_: ActivityNotFoundException) {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }.onFailure {
                    awaitingOverlayPermission = false
                    Hints.show(extra.permissionFailed)
                }
            } catch (_: SecurityException) {
                awaitingOverlayPermission = false
                Hints.show(extra.permissionFailed)
            }
        }
    }

    val versionName = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull().orEmpty().ifBlank { "0.7.0.3" }
    }
    val languageSummary = remember(lang, s) { AppLanguage.displaySummary(lang, s) }

    @Composable
    fun SettingsGroup(content: @Composable () -> Unit) {
        Column(
            Modifier
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            content()
        }
    }

    @Composable
    fun AppearanceColumn(modifier: Modifier = Modifier) {
        Column(modifier) {
            SettingsGroup {
                ThemeSegmentedRow(
                    themeMode = themeMode,
                    palette = palette,
                    onSelectTheme = onSelectTheme,
                )
                Hairline(palette)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable(enabled = onSelectLang != null) { showLanguagePicker = true }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(s.language, Modifier.weight(1f), style = AppTypography.bodyLarge, color = palette.onBackground)
                    Text(
                        text = languageSummary,
                        style = AppTypography.bodyMedium,
                        color = palette.onBackgroundMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    LineIcon(Lucide.ChevronRight, palette, tint = palette.onBackgroundMuted)
                }
            }

            SettingsGroup {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .toggleable(value = desktopLyrics, enabled = onBack != null, role = Role.Switch) {
                            onToggleDesktopLyrics(it)
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(s.desktopLyrics, Modifier.weight(1f), style = AppTypography.bodyLarge, color = palette.onBackground)
                    Switch(checked = desktopLyrics, onCheckedChange = null)
                }
                Hairline(palette)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable(enabled = onBack != null) { showLyricsSettings = true }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(s.lyricsSettings, Modifier.weight(1f), style = AppTypography.bodyLarge, color = palette.onBackground)
                    LineIcon(Lucide.ChevronRight, palette, tint = palette.onBackgroundMuted)
                }
                Hairline(palette)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .toggleable(value = microFade, enabled = onBack != null, role = Role.Switch) {
                            AppPrefs.setMicroFade(context, it)
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(s.microFade, Modifier.weight(1f), style = AppTypography.bodyLarge, color = palette.onBackground)
                    Switch(checked = microFade, onCheckedChange = null)
                }
                Hairline(palette)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable(enabled = onBack != null) { showReplayGain = true }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(rg.title, Modifier.weight(1f), style = AppTypography.bodyLarge, color = palette.onBackground)
                    Text(
                        text = rg.summaryFor(replayGainSettings),
                        style = AppTypography.bodyMedium,
                        color = if (replayGainSettings.mode != com.qinly.music.playback.ReplayGainMode.Off) palette.accent else palette.onBackgroundMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    LineIcon(Lucide.ChevronRight, palette, tint = palette.onBackgroundMuted)
                }
            }
        }
    }

    @Composable
    fun ServiceColumn(modifier: Modifier = Modifier) {
        Column(modifier) {
            SettingsGroup {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable(enabled = onOpenSources != null) { onOpenSources?.invoke() }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(s.musicSources, Modifier.weight(1f), style = AppTypography.bodyLarge, color = palette.onBackground)
                    LineIcon(Lucide.ChevronRight, palette, tint = palette.onBackgroundMuted)
                }
                Hairline(palette)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable(enabled = onBack != null) { showStreamQuality = true }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        StreamQualityLabels.titleFor(lang),
                        Modifier.weight(1f),
                        style = AppTypography.bodyLarge,
                        color = palette.onBackground,
                    )
                    Text(
                        StreamQualityLabels.shortLabelFor(lang, streamQuality),
                        style = AppTypography.bodyMedium,
                        color = palette.onBackgroundMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    LineIcon(Lucide.ChevronRight, palette, tint = palette.onBackgroundMuted)
                }
                Hairline(palette)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .toggleable(value = wifiOnly, enabled = onBack != null, role = Role.Switch) {
                            wifiOnly = it
                            AppPrefs.setWifiDownloadsOnly(context, it)
                            if (it && !com.qinly.music.playback.isDownloadWifiAllowed(context)) {
                                Downloader.pauseActiveForPolicy(Downloader.WIFI_REQUIRED)
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(s.wifiDownloadsOnly, Modifier.weight(1f), style = AppTypography.bodyLarge, color = palette.onBackground)
                    Switch(checked = wifiOnly, onCheckedChange = null)
                }
                Hairline(palette)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable(enabled = onOpenDownloads != null) { onOpenDownloads?.invoke() }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(dc.downloadManager, Modifier.weight(1f), style = AppTypography.bodyLarge, color = palette.onBackground)
                    if (activeDownloadCount > 0) {
                        Text(
                            text = dc.activeCountSummary(activeDownloadCount),
                            style = AppTypography.bodyMedium,
                            color = palette.accent,
                            maxLines = 1,
                        )
                    }
                    LineIcon(Lucide.ChevronRight, palette, tint = palette.onBackgroundMuted)
                }
                Hairline(palette)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .clickable(enabled = onBack != null) { showCache = true }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(extra.cacheSettings, Modifier.weight(1f), style = AppTypography.bodyLarge, color = palette.onBackground)
                    LineIcon(Lucide.ChevronRight, palette, tint = palette.onBackgroundMuted)
                }
                Hairline(palette)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .clickable(enabled = onOpenBackup != null) { onOpenBackup?.invoke() }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(wb.backupTitle, Modifier.weight(1f), style = AppTypography.bodyLarge, color = palette.onBackground)
                    LineIcon(Lucide.ChevronRight, palette, tint = palette.onBackgroundMuted)
                }
            }

            SettingsGroup {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable(enabled = onBack != null) { showVersionHistory = true }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        VersionHistoryData.titleFor(lang),
                        Modifier.weight(1f),
                        style = AppTypography.bodyLarge,
                        color = palette.onBackground,
                    )
                    Text(
                        "v$versionName",
                        style = AppTypography.bodyMedium,
                        color = palette.onBackgroundMuted,
                    )
                    LineIcon(Lucide.ChevronRight, palette, tint = palette.onBackgroundMuted)
                }
                Hairline(palette)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable(enabled = onBack != null) { showAgreement = true }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(s.agreementTitle, Modifier.weight(1f), style = AppTypography.bodyLarge, color = palette.onBackground)
                    LineIcon(Lucide.ChevronRight, palette, tint = palette.onBackgroundMuted)
                }
            }
            Text(
                "${s.appName} · $versionName",
                modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 24.dp),
                style = AppTypography.bodySmall,
                color = palette.onBackgroundMuted,
            )
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val metrics = rememberWindowMetrics(maxWidth, maxHeight)
        val twoPane = metrics.useTwoPaneSettings
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll, enabled = onBack != null),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconAction(Lucide.ChevronLeft, palette, s.back, onClick = { onBack?.invoke() })
            }
            Text(
                text = s.settingsTitle,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = if (metrics.isPhoneLandscape) 2.dp else 6.dp),
                style = if (metrics.isPhoneLandscape) AppTypography.titleLarge else AppTypography.displayLarge,
                color = palette.onBackground,
            )
            if (twoPane) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                    AppearanceColumn(Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    ServiceColumn(Modifier.weight(1f))
                }
            } else {
                AppearanceColumn(Modifier.fillMaxWidth())
                ServiceColumn(Modifier.fillMaxWidth())
            }
        }
    }

    if (showLanguagePicker && onSelectLang != null) {
        LanguagePickerDialog(
            palette = palette,
            currentCode = lang,
            onSelect = { code ->
                onSelectLang(code)
                showLanguagePicker = false
            },
            onDismiss = { showLanguagePicker = false },
        )
    }

    if (showLyricsSettings && onBack != null) {
        LyricsSettingsDialog(
            palette = palette,
            showTranslation = showTranslation,
            showRomaji = showRomaji,
            lockScreenLyrics = lockScreenLyrics,
            bluetoothLyrics = bluetoothLyrics,
            desktopLyricColor = desktopLyricColor,
            onToggleTranslation = { AppPrefs.setShowLyricTranslation(context, it) },
            onToggleRomaji = { AppPrefs.setShowLyricRomaji(context, it) },
            onToggleLockScreen = { AppPrefs.setLockScreenLyrics(context, it) },
            onToggleBluetooth = { AppPrefs.setBluetoothLyrics(context, it) },
            onSelectDesktopColor = { AppPrefs.setDesktopLyricColor(context, it) },
            onDismiss = { showLyricsSettings = false },
        )
    }

    if (showReplayGain && onBack != null) {
        ReplayGainSettingsDialog(
            palette = palette,
            settings = replayGainSettings,
            currentResult = playbackState.replayGain,
            onUpdate = { AppPrefs.setReplayGain(context, it) },
            onDismiss = { showReplayGain = false },
        )
    }

    if (showCache && onBack != null) {
        com.qinly.music.ui.components.CacheSettingsDialog(palette) { showCache = false }
    }
    if (showAgreement && onBack != null) {
        UserAgreementDialog(palette = palette, lang = lang, onDismiss = { showAgreement = false })
    }
    if (showVersionHistory && onBack != null) {
        VersionHistoryDialog(palette = palette, lang = lang, onDismiss = { showVersionHistory = false })
    }
    if (showStreamQuality && onBack != null) {
        StreamQualityDialog(
            palette = palette,
            lang = lang,
            current = streamQuality,
            onSelect = { quality ->
                AppPrefs.setStreamQuality(context, quality)
                showStreamQuality = false
            },
            onDismiss = { showStreamQuality = false },
        )
    }
}

internal data class SegmentedLayout(
    val stacked: Boolean,
    val compact: Boolean,
    val itemWidthsPx: List<Int>,
)

/**
 * 主题三选项自适应排版算法（纯函数便于边界回归）：
 * 优先按常规内边距横排，装不下再尝试紧凑内边距横排，仍放不下时整组改为竖排。
 * 每项宽度计入勾选图标、内边距、最小触控区及 2px 亚像素容错，防止临界宽度孤字换行。
 */
internal fun computeSegmentedLayout(
    textWidthsPx: List<Int>,
    maxWidthPx: Int,
    checkPx: Int,
    gapPx: Int,
    minTouchPx: Int,
    regularPaddingPx: Int,
    compactPaddingPx: Int,
    safetyPx: Int = 2,
): SegmentedLayout {
    if (textWidthsPx.isEmpty()) return SegmentedLayout(stacked = false, compact = false, itemWidthsPx = emptyList())
    val content = textWidthsPx.map { it + safetyPx + checkPx }
    val available = maxWidthPx - gapPx * (textWidthsPx.size - 1)
    val compact = content.sumOf { maxOf(minTouchPx, it + regularPaddingPx) } > available
    val padding = if (compact) compactPaddingPx else regularPaddingPx
    val baseWidths = content.map { maxOf(minTouchPx, it + padding) }
    val extra = available - baseWidths.sum()
    if (extra < 0) return SegmentedLayout(stacked = true, compact = false, itemWidthsPx = emptyList())
    val share = extra / textWidthsPx.size
    val remainder = extra % textWidthsPx.size
    val finalWidths = baseWidths.mapIndexed { index, width -> width + share + if (index < remainder) 1 else 0 }
    return SegmentedLayout(stacked = false, compact = compact, itemWidthsPx = finalWidths)
}

/** 先留好勾选图标的位置，快速切换时标签、行高和滚动位置保持不动。 */
@Composable
private fun ThemeSegmentedRow(
    themeMode: ThemeMode,
    palette: Palette,
    onSelectTheme: ((ThemeMode) -> Unit)?,
) {
    val s = LocalStrings.current
    val items = listOf(
        ThemeMode.System to s.systemTheme,
        ThemeMode.Light to s.lightTheme,
        ThemeMode.Dark to s.darkTheme,
    )
    val labelStyle = AppTypography.bodyMedium
    val measure = rememberTextMeasurer()
    val checkSize = 18.dp
    val gap = 4.dp
    val startPadding = 4.dp
    val endPadding = 12.dp
    val compactPadding = 2.dp

    @Composable
    fun ThemeOption(
        mode: ThemeMode,
        label: String,
        modifier: Modifier,
        compact: Boolean = false,
        singleLine: Boolean = false,
    ) {
        val selected = themeMode == mode
        // 快速重选只让最新的勾就位；文字不淡出，取消选择立即移除旧勾。
        val progress by animateFloatAsState(
            targetValue = if (selected) 1f else 0f,
            animationSpec = tween(if (rememberReducedMotion() || !selected) 0 else 160),
            label = "themeCheck",
        )
        Surface(
            selected = selected,
            onClick = { onSelectTheme?.invoke(mode) },
            enabled = onSelectTheme != null,
            shape = RoundedCornerShape(10.dp),
            color = if (selected) MaterialTheme.colorScheme.primaryContainer else palette.background,
            modifier = modifier.heightIn(min = 48.dp).semantics { role = Role.RadioButton },
        ) {
            Row(
                Modifier.padding(
                    start = if (compact) compactPadding else startPadding,
                    end = if (compact) compactPadding else endPadding,
                    top = 8.dp, bottom = 8.dp,
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                if (selected) {
                    LineIcon(
                        Lucide.Check, palette,
                        Modifier.size(checkSize).graphicsLayer {
                            scaleX = 0.65f + 0.35f * progress
                            scaleY = scaleX
                        },
                        tint = palette.accent,
                    )
                } else {
                    Spacer(Modifier.size(checkSize))
                }
                Text(
                    text = label,
                    style = labelStyle,
                    color = palette.onBackground,
                    textAlign = TextAlign.Center,
                    maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                    softWrap = !singleLine,
                )
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(s.theme, style = AppTypography.bodyLarge, color = palette.onBackground)
        Spacer(Modifier.height(10.dp))
        BoxWithConstraints(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                .background(palette.background).padding(4.dp).selectableGroup(),
        ) {
            val density = LocalDensity.current
            val textWidths = items.map { (_, label) ->
                measure.measure(label, labelStyle, softWrap = false, maxLines = 1).size.width
            }
            val layout = computeSegmentedLayout(
                textWidthsPx = textWidths,
                maxWidthPx = constraints.maxWidth,
                checkPx = with(density) { checkSize.roundToPx() },
                gapPx = with(density) { gap.roundToPx() },
                minTouchPx = with(density) { 48.dp.roundToPx() },
                regularPaddingPx = with(density) { startPadding.roundToPx() + endPadding.roundToPx() },
                compactPaddingPx = with(density) { 2 * compactPadding.roundToPx() },
            )
            if (layout.stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    items.forEach { (mode, label) -> ThemeOption(mode, label, Modifier.fillMaxWidth()) }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    items.forEachIndexed { index, (mode, label) ->
                        val width = with(density) { layout.itemWidthsPx[index].toDp() }
                        ThemeOption(
                            mode = mode,
                            label = label,
                            modifier = Modifier.width(width).fillMaxHeight(),
                            compact = layout.compact,
                            singleLine = true,
                        )
                    }
                }
            }
        }
    }
}
