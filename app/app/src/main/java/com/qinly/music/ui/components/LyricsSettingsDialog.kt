package com.qinly.music.ui.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.desktopLyricUi
import com.qinly.music.playback.DesktopLyricColor
import com.qinly.music.playback.DesktopLyricsOverlay
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette

/**
 * 收纳式歌词细节设置弹层：
 * 集中管理外文翻译、音译、锁屏与通知歌词、车载蓝牙歌词、纯净无底桌面歌词 5 色预设，
 * 以及跨机型（OriginOS / HyperOS / 全厂商）通知/悬浮窗/电池后台白名单权限自检。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyricsSettingsDialog(
    palette: Palette,
    showTranslation: Boolean,
    showRomaji: Boolean,
    lockScreenLyrics: Boolean,
    bluetoothLyrics: Boolean,
    desktopLyricColor: DesktopLyricColor,
    onToggleTranslation: (Boolean) -> Unit,
    onToggleRomaji: (Boolean) -> Unit,
    onToggleLockScreen: (Boolean) -> Unit,
    onToggleBluetooth: (Boolean) -> Unit,
    onSelectDesktopColor: (DesktopLyricColor) -> Unit,
    onDismiss: () -> Unit,
) {
    val metrics = rememberWindowMetrics()
    val useCenteredDialog = metrics.useCenteredSheetDialog
    if (useCenteredDialog) {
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
                        .widthIn(max = 460.dp)
                        .fillMaxWidth(0.92f)
                        .heightIn(max = (maxHeight * 0.90f).coerceAtMost(620.dp)),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    LyricsSettingsContent(
                        palette = palette,
                        showTranslation = showTranslation,
                        showRomaji = showRomaji,
                        lockScreenLyrics = lockScreenLyrics,
                        bluetoothLyrics = bluetoothLyrics,
                        desktopLyricColor = desktopLyricColor,
                        onToggleTranslation = onToggleTranslation,
                        onToggleRomaji = onToggleRomaji,
                        onToggleLockScreen = onToggleLockScreen,
                        onToggleBluetooth = onToggleBluetooth,
                        onSelectDesktopColor = onSelectDesktopColor,
                        showClose = true,
                        onDismiss = onDismiss,
                    )
                }
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = {
                Box(
                    Modifier
                        .padding(top = 10.dp, bottom = 4.dp)
                        .size(width = 36.dp, height = 4.dp)
                        .background(palette.divider, RoundedCornerShape(2.dp)),
                )
            },
        ) {
            LyricsSettingsContent(
                palette = palette,
                showTranslation = showTranslation,
                showRomaji = showRomaji,
                lockScreenLyrics = lockScreenLyrics,
                bluetoothLyrics = bluetoothLyrics,
                desktopLyricColor = desktopLyricColor,
                onToggleTranslation = onToggleTranslation,
                onToggleRomaji = onToggleRomaji,
                onToggleLockScreen = onToggleLockScreen,
                onToggleBluetooth = onToggleBluetooth,
                onSelectDesktopColor = onSelectDesktopColor,
                showClose = false,
                onDismiss = onDismiss,
                modifier = Modifier.navigationBarsPadding().padding(bottom = 16.dp),
            )
        }
    }
}

@Composable
private fun LyricsSettingsContent(
    palette: Palette,
    showTranslation: Boolean,
    showRomaji: Boolean,
    lockScreenLyrics: Boolean,
    bluetoothLyrics: Boolean,
    desktopLyricColor: DesktopLyricColor,
    onToggleTranslation: (Boolean) -> Unit,
    onToggleRomaji: (Boolean) -> Unit,
    onToggleLockScreen: (Boolean) -> Unit,
    onToggleBluetooth: (Boolean) -> Unit,
    onSelectDesktopColor: (DesktopLyricColor) -> Unit,
    showClose: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    val dl = s.desktopLyricUi
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var permTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) permTick++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val hasNotification = remember(context, permTick) { hasNotificationPermission(context) }
    val hasOverlay = remember(context, permTick) { DesktopLyricsOverlay.hasOverlayPermission(context) }
    val ignoringBattery = remember(context, permTick) { isIgnoringBatteryOptimizations(context) }

    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = if (showClose) 8.dp else 20.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = s.lyricsSettings,
                style = AppTypography.titleLarge,
                color = palette.onBackground,
                modifier = Modifier.semantics { heading() },
            )
            if (showClose) {
                IconAction(Lucide.X, palette, s.close, onClick = onDismiss)
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            LyricSwitchRow(s.lyricTranslation, null, showTranslation, palette, onToggleTranslation)
            Hairline(palette, Modifier.padding(horizontal = 20.dp))
            LyricSwitchRow(s.lyricRomaji, null, showRomaji, palette, onToggleRomaji)
            Hairline(palette, Modifier.padding(horizontal = 20.dp))
            LyricSwitchRow(s.lockScreenLyrics, null, lockScreenLyrics, palette, onToggleLockScreen)
            Hairline(palette, Modifier.padding(horizontal = 20.dp))
            LyricSwitchRow(s.bluetoothLyrics, s.bluetoothLyricsHint, bluetoothLyrics, palette, onToggleBluetooth)

            // ---------- 桌面歌词字色（纯净无底 + 5 色单选 + 实时预览） ----------
            Hairline(palette, Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            Text(
                text = dl.styleSection,
                style = AppTypography.titleMedium,
                color = palette.onBackground,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
            DesktopLyricPreviewBar(
                sample = dl.previewSample,
                color = desktopLyricColor,
                palette = palette,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .selectableGroup(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DesktopLyricColor.entries.forEach { preset ->
                    val selected = preset == desktopLyricColor
                    val swatchColor = Color(preset.textArgb)
                    val label = dl.colorLabel(preset)
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .selectable(selected = selected, role = Role.RadioButton) {
                                onSelectDesktopColor(preset)
                            }
                            .semantics { contentDescription = label },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (selected) 34.dp else 28.dp)
                                .clip(CircleShape)
                                .background(swatchColor)
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) palette.accent else palette.divider,
                                    shape = CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(
                                    imageVector = Lucide.Check,
                                    contentDescription = null,
                                    tint = Color(preset.strokeArgb),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }

            // ---------- 跨机型系统权限与保活自检 ----------
            Hairline(palette, Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            Text(
                text = dl.systemCheckSection,
                style = AppTypography.titleMedium,
                color = palette.onBackground,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
            PermissionCheckRow(
                title = dl.notificationPerm,
                subtitle = dl.notificationPermHint,
                ready = hasNotification,
                readyText = dl.statusReady,
                fixText = dl.statusFix,
                palette = palette,
                onClick = { openNotificationSettings(context) },
            )
            Hairline(palette, Modifier.padding(horizontal = 20.dp))
            PermissionCheckRow(
                title = dl.overlayPerm,
                subtitle = null,
                ready = hasOverlay,
                readyText = dl.statusReady,
                fixText = dl.statusFix,
                palette = palette,
                onClick = { openOverlaySettings(context) },
            )
            Hairline(palette, Modifier.padding(horizontal = 20.dp))
            PermissionCheckRow(
                title = dl.batteryPerm,
                subtitle = dl.batteryPermHint,
                ready = ignoringBattery,
                readyText = dl.statusReady,
                fixText = dl.statusFix,
                palette = palette,
                onClick = { openBatterySettings(context) },
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun DesktopLyricPreviewBar(
    sample: String,
    color: DesktopLyricColor,
    palette: Palette,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(palette.background)
            .border(1.dp, palette.divider, RoundedCornerShape(14.dp))
            .padding(vertical = 12.dp, horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = sample,
            style = AppTypography.bodyMedium.copy(
                shadow = Shadow(
                    color = Color(color.strokeArgb),
                    offset = Offset(0f, 1.5f),
                    blurRadius = 4f,
                ),
            ),
            color = Color(color.textArgb),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PermissionCheckRow(
    title: String,
    subtitle: String?,
    ready: Boolean,
    readyText: String,
    fixText: String,
    palette: Palette,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, style = AppTypography.bodyLarge, color = palette.onBackground)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(text = subtitle, style = AppTypography.bodySmall, color = palette.onBackgroundMuted)
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = if (ready) readyText else fixText,
            style = AppTypography.bodyMedium,
            color = if (ready) palette.onBackgroundMuted else palette.accent,
        )
        Spacer(Modifier.width(4.dp))
        LineIcon(if (ready) Lucide.CircleCheck else Lucide.ChevronRight, palette, tint = if (ready) palette.accent else palette.onBackgroundMuted)
    }
}

@Composable
private fun LyricSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    palette: Palette,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, style = AppTypography.bodyLarge, color = palette.onBackground)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(text = subtitle, style = AppTypography.bodySmall, color = palette.onBackgroundMuted)
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

private fun hasNotificationPermission(context: Context): Boolean {
    val managerEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
    if (!managerEnabled) return false
    return Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
}

private fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}

private fun openNotificationSettings(context: Context) {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    } else {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
    }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

private fun openOverlaySettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        val specific = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(specific) }.onFailure {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }
}

private fun openBatterySettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        val direct = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(direct) }.onFailure {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }
}
