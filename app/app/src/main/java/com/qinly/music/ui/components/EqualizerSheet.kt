package com.qinly.music.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qinly.music.data.AppPrefs
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.replayGainUi
import com.qinly.music.playback.AudioEffectsEngine
import com.qinly.music.playback.EqPreset
import com.qinly.music.playback.EqualizerSettings
import com.qinly.music.playback.ReplayGainMode
import com.qinly.music.playback.ReplayGainResult
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 原生多段均衡器与音效弹层：
 * 8 档预设胶囊 + 5 段频率响应曲线与滑块 + 低音增强 + 响度均衡 + 播停微淡入淡出。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EqualizerSheet(
    palette: Palette,
    replayGain: ReplayGainResult = ReplayGainResult(),
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    val rg = s.replayGainUi
    val context = LocalContext.current
    val eq by AudioEffectsEngine.settings.collectAsState()
    val supported by AudioEffectsEngine.supported.collectAsState()
    val microFade by remember(context) { AppPrefs.microFadeFlow(context) }.collectAsState()
    val rgSettings by remember(context) { AppPrefs.replayGainFlow(context) }.collectAsState()
    var showReplayGainDialog by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val sliderColors = SliderDefaults.colors(
        thumbColor = palette.accent,
        activeTrackColor = palette.accent,
        inactiveTrackColor = palette.divider,
        disabledThumbColor = palette.onBackgroundMuted,
        disabledActiveTrackColor = palette.onBackgroundMuted.copy(alpha = 0.35f),
        disabledInactiveTrackColor = palette.divider.copy(alpha = 0.5f),
    )

    val metrics = rememberWindowMetrics()
    val body: @Composable (Boolean) -> Unit = { isBottomSheet ->
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .then(if (isBottomSheet) Modifier.navigationBarsPadding() else Modifier)
                .padding(bottom = if (isBottomSheet) 24.dp else 16.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = if (isBottomSheet) 6.dp else 12.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(s.soundEffects, style = AppTypography.displaySmall, color = palette.onBackground)
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { AudioEffectsEngine.reset(context) },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(s.eqReset, color = palette.accent)
                }
                IconAction(Lucide.X, palette, s.close, onClick = onDismiss)
            }
            Hairline(palette)

            if (!supported) {
                Text(
                    text = s.eqUnsupported,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    style = AppTypography.bodySmall,
                    color = palette.onBackgroundMuted,
                )
            }

            // 均衡器总开关
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .toggleable(value = eq.enabled, role = Role.Switch) { enabled ->
                        AudioEffectsEngine.update(context) { it.copy(enabled = enabled) }
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(s.equalizer, style = AppTypography.bodyLarge, color = palette.onBackground)
                    if (eq.enabled) {
                        Text(
                            text = s.eqPresetLabel(eq.preset),
                            style = AppTypography.bodySmall,
                            color = palette.accent,
                        )
                    }
                }
                Switch(checked = eq.enabled, onCheckedChange = null)
            }

            // 8 档内置预设横向胶囊（拖动任意频段后自动高亮「自定义」）
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .selectableGroup()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val visiblePresets = if (eq.preset == EqPreset.Custom) {
                    listOf(EqPreset.Custom) + EqPreset.BUILT_IN
                } else {
                    EqPreset.BUILT_IN
                }
                visiblePresets.forEach { preset ->
                    val selected = eq.enabled && eq.preset == preset
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (selected) palette.accent.copy(alpha = 0.14f) else palette.background,
                        border = BorderStroke(1.dp, if (selected) palette.accent else palette.divider),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .selectable(selected = selected, role = Role.RadioButton) {
                                AudioEffectsEngine.selectPreset(context, preset)
                            },
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = s.eqPresetLabel(preset),
                                style = AppTypography.bodyMedium,
                                color = if (selected) palette.accent else palette.onBackground,
                            )
                        }
                    }
                }
            }

            // 实时频率响应曲线预览
            EqCurvePreview(
                bandsDb = eq.bandsDb,
                enabled = eq.enabled,
                palette = palette,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .height(72.dp),
            )

            // 5 段曲线滑块（60Hz / 230Hz / 910Hz / 3.6kHz / 14kHz）
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                EqualizerSettings.BAND_LABELS.forEachIndexed { idx, freqLabel ->
                    val db = eq.bandsDb.getOrElse(idx) { 0f }
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = freqLabel,
                            modifier = Modifier.width(56.dp),
                            style = AppTypography.bodySmall,
                            color = palette.onBackgroundMuted,
                        )
                        Slider(
                            value = db,
                            onValueChange = { AudioEffectsEngine.setBandDb(context, idx, (it * 2f).roundToInt() / 2f) },
                            valueRange = EqualizerSettings.MIN_DB..EqualizerSettings.MAX_DB,
                            enabled = eq.enabled,
                            colors = sliderColors,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = formatDb(db),
                            modifier = Modifier.width(56.dp),
                            style = AppTypography.bodySmall,
                            color = if (eq.enabled) palette.onBackground else palette.onBackgroundMuted,
                        )
                    }
                }
            }

            Hairline(palette)

            // 低音增强滑块（0..1000）
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(s.bassBoost, Modifier.weight(1f), style = AppTypography.bodyLarge, color = palette.onBackground)
                    Text(
                        text = "${(eq.bassBoostStrength / 10)}%",
                        style = AppTypography.bodyMedium,
                        color = if (eq.enabled && eq.bassBoostStrength > 0) palette.accent else palette.onBackgroundMuted,
                    )
                }
                Slider(
                    value = eq.bassBoostStrength.toFloat(),
                    onValueChange = { v ->
                        AudioEffectsEngine.update(context) { it.copy(bassBoostStrength = v.roundToInt()) }
                    },
                    valueRange = 0f..1000f,
                    enabled = eq.enabled,
                    colors = sliderColors,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Hairline(palette)

            // 响度均衡开关
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .toggleable(value = eq.loudnessEnabled, enabled = eq.enabled, role = Role.Switch) { on ->
                        AudioEffectsEngine.update(context) { it.copy(loudnessEnabled = on) }
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = s.loudnessEnhancer,
                    modifier = Modifier.weight(1f),
                    style = AppTypography.bodyLarge,
                    color = if (eq.enabled) palette.onBackground else palette.onBackgroundMuted,
                )
                Switch(checked = eq.loudnessEnabled, enabled = eq.enabled, onCheckedChange = null)
            }

            Hairline(palette)

            // 播停微淡入淡出开关（与设置页共享同一偏好）
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .toggleable(value = microFade, role = Role.Switch) { on ->
                        AppPrefs.setMicroFade(context, on)
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = s.microFade,
                    modifier = Modifier.weight(1f),
                    style = AppTypography.bodyLarge,
                    color = palette.onBackground,
                )
                Switch(checked = microFade, onCheckedChange = null)
            }

            Hairline(palette)

            // 独立回放增益入口（不绑定均衡器开关，展示当前曲目实际生效的 dB 值）
            val rgDisplay = if (rgSettings.mode == ReplayGainMode.Off) {
                rg.modeOff
            } else {
                replayGain.formatDb()?.let { "RG $it" } ?: rg.summaryFor(rgSettings)
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable { showReplayGainDialog = true }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = rg.title,
                    modifier = Modifier.weight(1f),
                    style = AppTypography.bodyLarge,
                    color = palette.onBackground,
                )
                Text(
                    text = rgDisplay,
                    style = AppTypography.bodyMedium,
                    color = if (rgSettings.mode != ReplayGainMode.Off) palette.accent else palette.onBackgroundMuted,
                )
                LineIcon(Lucide.ChevronRight, palette, tint = palette.onBackgroundMuted)
            }
        }
    }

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
                        .widthIn(max = 520.dp)
                        .fillMaxWidth(0.92f)
                        .heightIn(max = (maxHeight * 0.90f).coerceAtMost(660.dp)),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = palette.background,
                    contentColor = palette.onBackground,
                ) {
                    body(false)
                }
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            containerColor = palette.background,
            contentColor = palette.onBackground,
        ) {
            body(true)
        }
    }

    if (showReplayGainDialog) {
        ReplayGainSettingsDialog(
            palette = palette,
            settings = rgSettings,
            currentResult = replayGain,
            onUpdate = { AppPrefs.setReplayGain(context, it) },
            onDismiss = { showReplayGainDialog = false },
        )
    }
}

@Composable
private fun EqCurvePreview(
    bandsDb: List<Float>,
    enabled: Boolean,
    palette: Palette,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.accent.copy(alpha = if (enabled) 0.08f else 0.03f),
        border = BorderStroke(1.dp, palette.divider),
        modifier = modifier,
    ) {
        Canvas(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            val midY = size.height / 2f
            drawLine(
                color = palette.divider,
                start = Offset(0f, midY),
                end = Offset(size.width, midY),
                strokeWidth = 1.dp.toPx(),
            )
            val count = EqualizerSettings.BAND_FREQS_HZ.size
            if (count < 2) return@Canvas
            val stepX = size.width / (count - 1)
            val points = List(count) { idx ->
                val db = bandsDb.getOrElse(idx) { 0f }.coerceIn(EqualizerSettings.MIN_DB, EqualizerSettings.MAX_DB)
                val normalized = (EqualizerSettings.MAX_DB - db) / (EqualizerSettings.MAX_DB - EqualizerSettings.MIN_DB)
                Offset(idx * stepX, normalized * size.height)
            }
            val lineColor = if (enabled) palette.accent else palette.onBackgroundMuted.copy(alpha = 0.5f)
            val path = Path().apply {
                moveTo(points.first().x, points.first().y)
                for (i in 0 until points.lastIndex) {
                    val p0 = points[i]
                    val p1 = points[i + 1]
                    val cx = (p0.x + p1.x) / 2f
                    cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                }
            }
            drawPath(
                path = path,
                color = lineColor,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            val radius = 3.5.dp.toPx()
            points.forEach { pt ->
                drawCircle(color = lineColor, radius = radius, center = pt)
            }
        }
    }
}

private fun formatDb(db: Float): String {
    val sign = if (db > 0.05f) "+" else ""
    return "$sign${String.format(Locale.ROOT, "%.1f", db)} dB"
}
