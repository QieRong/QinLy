package com.qinly.music.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.replayGainUi
import com.qinly.music.playback.ReplayGainMode
import com.qinly.music.playback.ReplayGainResult
import com.qinly.music.playback.ReplayGainSettings
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 回放增益（ReplayGain）收纳式自适应设置弹层：
 * - 竖屏走 ModalBottomSheet，横屏与平板走居中限高限宽 Dialog；
 * - 完全独立于均衡器总开关及播停淡入淡出，修改实时下发至 ReplayGainAudioProcessor；
 * - 展示当前曲目的真实标签生效增益（dB / 来源 / 是否防削波限幅）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReplayGainSettingsDialog(
    palette: Palette,
    settings: ReplayGainSettings,
    currentResult: ReplayGainResult,
    onUpdate: (ReplayGainSettings) -> Unit,
    onDismiss: () -> Unit,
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
                        .widthIn(max = 460.dp)
                        .fillMaxWidth(0.92f)
                        .heightIn(max = (maxHeight * 0.90f).coerceAtMost(620.dp)),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    contentColor = palette.onBackground,
                ) {
                    ReplayGainSettingsBody(
                        palette = palette,
                        settings = settings,
                        currentResult = currentResult,
                        onUpdate = onUpdate,
                        onDismiss = onDismiss,
                        isBottomSheet = false,
                    )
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
            ReplayGainSettingsBody(
                palette = palette,
                settings = settings,
                currentResult = currentResult,
                onUpdate = onUpdate,
                onDismiss = onDismiss,
                isBottomSheet = true,
            )
        }
    }
}

@Composable
private fun ReplayGainSettingsBody(
    palette: Palette,
    settings: ReplayGainSettings,
    currentResult: ReplayGainResult,
    onUpdate: (ReplayGainSettings) -> Unit,
    onDismiss: () -> Unit,
    isBottomSheet: Boolean,
) {
    val s = LocalStrings.current
    val rg = s.replayGainUi
    val active = settings.mode != ReplayGainMode.Off
    val reducedMotion = rememberReducedMotion()
    val sliderColors = SliderDefaults.colors(
        thumbColor = palette.accent,
        activeTrackColor = palette.accent,
        inactiveTrackColor = palette.divider,
        disabledThumbColor = palette.onBackgroundMuted,
        disabledActiveTrackColor = palette.onBackgroundMuted.copy(alpha = 0.35f),
        disabledInactiveTrackColor = palette.divider.copy(alpha = 0.5f),
    )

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
                text = rg.title,
                modifier = Modifier.weight(1f).semantics { heading() },
                style = AppTypography.titleLarge,
                color = palette.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconAction(Lucide.X, palette, s.close, onClick = onDismiss)
        }
        Text(
            text = rg.description,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            style = AppTypography.bodySmall,
            color = palette.onBackgroundMuted,
        )
        Spacer(Modifier.height(10.dp))
        Hairline(palette)

        // 模式三段单选胶囊：关 / 曲目 / 专辑（视觉与设置页主题胶囊完全一致）
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
            Text(rg.modeSection, style = AppTypography.bodyLarge, color = palette.onBackground)
            Spacer(Modifier.height(10.dp))
            ReplayGainModeRow(
                selectedMode = settings.mode,
                palette = palette,
                reducedMotion = reducedMotion,
                onSelect = { mode -> onUpdate(settings.copy(mode = mode)) },
            )
        }

        Hairline(palette)

        // 预放大滑块（-6.0 ~ +6.0 dB，0.5 dB 步进）
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = rg.preamp,
                    modifier = Modifier.weight(1f),
                    style = AppTypography.bodyLarge,
                    color = if (active) palette.onBackground else palette.onBackgroundMuted,
                )
                if (active && abs(settings.preampDb) > 0.05f) {
                    TextButton(
                        onClick = { onUpdate(settings.copy(preampDb = 0f)) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(rg.preampReset, color = palette.accent, style = AppTypography.bodySmall)
                    }
                }
                Text(
                    text = formatSignedDb(settings.preampDb),
                    style = AppTypography.bodyMedium,
                    color = if (active) palette.accent else palette.onBackgroundMuted,
                )
            }
            Slider(
                value = settings.preampDb,
                onValueChange = { raw ->
                    val snapped = ((raw * 2f).roundToInt() / 2f)
                        .coerceIn(ReplayGainSettings.MIN_PREAMP_DB, ReplayGainSettings.MAX_PREAMP_DB)
                    if (snapped != settings.preampDb) onUpdate(settings.copy(preampDb = snapped))
                },
                valueRange = ReplayGainSettings.MIN_PREAMP_DB..ReplayGainSettings.MAX_PREAMP_DB,
                steps = 23,
                enabled = active,
                colors = sliderColors,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("-6.0 dB", style = AppTypography.bodySmall, color = palette.onBackgroundMuted)
                Text("0.0 dB", style = AppTypography.bodySmall, color = palette.onBackgroundMuted)
                Text("+6.0 dB", style = AppTypography.bodySmall, color = palette.onBackgroundMuted)
            }
        }

        Hairline(palette)

        // 防削波保护开关
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .toggleable(value = settings.preventClipping, enabled = active, role = Role.Switch) { on ->
                    onUpdate(settings.copy(preventClipping = on))
                }
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = rg.preventClipping,
                    style = AppTypography.bodyLarge,
                    color = if (active) palette.onBackground else palette.onBackgroundMuted,
                )
                Text(
                    text = rg.preventClippingHint,
                    style = AppTypography.bodySmall,
                    color = palette.onBackgroundMuted,
                )
            }
            Switch(checked = settings.preventClipping, enabled = active, onCheckedChange = null)
        }

        Spacer(Modifier.height(6.dp))

        // 当前曲目实时状态只读条
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, palette.divider),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = rg.currentStatusLabel,
                    style = AppTypography.bodySmall,
                    color = palette.onBackgroundMuted,
                )
                Text(
                    text = rg.liveStatus(settings, currentResult),
                    modifier = Modifier.weight(1f),
                    style = AppTypography.bodyMedium,
                    color = if (active && currentResult.isActive) palette.accent else palette.onBackground,
                    textAlign = TextAlign.End,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ReplayGainModeRow(
    selectedMode: ReplayGainMode,
    palette: Palette,
    reducedMotion: Boolean,
    onSelect: (ReplayGainMode) -> Unit,
) {
    val rg = LocalStrings.current.replayGainUi
    val items = listOf(
        ReplayGainMode.Off to rg.modeOff,
        ReplayGainMode.Track to rg.modeTrack,
        ReplayGainMode.Album to rg.modeAlbum,
    )

    @Composable
    fun ModeOption(mode: ReplayGainMode, label: String, modifier: Modifier) {
        val selected = selectedMode == mode
        // 快速连点只让最新选中项的勾平滑展开，取消项立即复位不残留。
        val progress by animateFloatAsState(
            targetValue = if (selected) 1f else 0f,
            animationSpec = tween(if (reducedMotion || !selected) 0 else 160),
            label = "rgModeCheck",
        )
        Surface(
            selected = selected,
            onClick = { onSelect(mode) },
            shape = RoundedCornerShape(10.dp),
            color = if (selected) MaterialTheme.colorScheme.primaryContainer else palette.background,
            modifier = modifier.heightIn(min = 48.dp).semantics { role = Role.RadioButton },
        ) {
            Row(
                Modifier.padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                if (selected) {
                    LineIcon(
                        Lucide.Check,
                        palette,
                        Modifier.size(18.dp).graphicsLayer {
                            scaleX = 0.65f + 0.35f * progress
                            scaleY = scaleX
                        },
                        tint = palette.accent,
                    )
                } else {
                    Spacer(Modifier.width(18.dp))
                }
                Text(
                    text = label,
                    style = AppTypography.bodyMedium,
                    color = palette.onBackground,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(palette.background)
            .padding(4.dp)
            .selectableGroup(),
    ) {
        if (maxWidth < 248.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items.forEach { (mode, label) -> ModeOption(mode, label, Modifier.fillMaxWidth()) }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items.forEach { (mode, label) -> ModeOption(mode, label, Modifier.weight(1f).fillMaxHeight()) }
            }
        }
    }
}

private fun formatSignedDb(db: Float): String {
    val clean = if (abs(db) < 0.05f) 0f else db
    val sign = if (clean > 0f) "+" else ""
    return "$sign${String.format(Locale.ROOT, "%.1f", clean)} dB"
}
