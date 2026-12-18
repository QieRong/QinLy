package com.qinly.music.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qinly.music.i18n.AppLanguage
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.playback.Quality
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette

/** 在线播放音质偏好六语种文案（严禁出现商业平台名）。 */
internal object StreamQualityLabels {

    fun titleFor(lang: String): String = when (AppLanguage.resolve(lang)) {
        AppLanguage.ZhHans -> "在线播放音质"
        AppLanguage.ZhHant -> "線上播放音質"
        AppLanguage.Ja -> "オンライン再生音質"
        AppLanguage.Ko -> "온라인 재생 음질"
        AppLanguage.Es -> "Calidad de reproducción"
        AppLanguage.En, AppLanguage.System -> "Streaming quality"
    }

    fun shortLabelFor(lang: String, quality: Quality): String = when (AppLanguage.resolve(lang)) {
        AppLanguage.ZhHans -> when (quality) {
            Quality.LOSSLESS -> "最高可用（无损）"
            Quality.HIGH -> "高品 320k"
            else -> "标准 128k"
        }
        AppLanguage.ZhHant -> when (quality) {
            Quality.LOSSLESS -> "最高可用（無損）"
            Quality.HIGH -> "高品 320k"
            else -> "標準 128k"
        }
        AppLanguage.Ja -> when (quality) {
            Quality.LOSSLESS -> "最高（ロスレス）"
            Quality.HIGH -> "高音質 320k"
            else -> "標準 128k"
        }
        AppLanguage.Ko -> when (quality) {
            Quality.LOSSLESS -> "최고 음질 (무손실)"
            Quality.HIGH -> "고음질 320k"
            else -> "표준 128k"
        }
        AppLanguage.Es -> when (quality) {
            Quality.LOSSLESS -> "Máxima (sin pérdida)"
            Quality.HIGH -> "Alta 320k"
            else -> "Estándar 128k"
        }
        AppLanguage.En, AppLanguage.System -> when (quality) {
            Quality.LOSSLESS -> "Highest (Lossless)"
            Quality.HIGH -> "High 320k"
            else -> "Standard 128k"
        }
    }

    fun subtitleFor(lang: String, quality: Quality): String = when (AppLanguage.resolve(lang)) {
        AppLanguage.ZhHans -> when (quality) {
            Quality.LOSSLESS -> "音源支持多高就播多高（无损优先，缺档自动向下兼容）"
            Quality.HIGH -> "默认中档，兼顾音质与流量，缺档自动回落 128k"
            else -> "省流量稳定缓冲，适合弱网环境"
        }
        AppLanguage.ZhHant -> when (quality) {
            Quality.LOSSLESS -> "音源支援多高即播多高（無損優先，缺檔自動向下相容）"
            Quality.HIGH -> "預設中檔，兼顧音質與流量，缺檔自動回落 128k"
            else -> "省流量穩定緩衝，適合弱網環境"
        }
        AppLanguage.Ja -> when (quality) {
            Quality.LOSSLESS -> "音源が対応する最高音質を優先し、不足時は自動で下位互換"
            Quality.HIGH -> "既定の中位設定（音質と通信量のバランス）"
            else -> "通信量を抑えた安定再生"
        }
        AppLanguage.Ko -> when (quality) {
            Quality.LOSSLESS -> "음원이 지원하는 최고 음질 우선, 미지원 시 자동 하향"
            Quality.HIGH -> "기본 중간 단계 (음질과 데이터 균형)"
            else -> "데이터 절약 및 안정적 버퍼링"
        }
        AppLanguage.Es -> when (quality) {
            Quality.LOSSLESS -> "Usa la máxima calidad que soporte la fuente con respaldo automático"
            Quality.HIGH -> "Nivel medio predeterminado (equilibrio entre calidad y datos)"
            else -> "Menor consumo de datos y carga estable"
        }
        AppLanguage.En, AppLanguage.System -> when (quality) {
            Quality.LOSSLESS -> "Play up to the highest tier the source supports, with automatic fallback"
            Quality.HIGH -> "Default medium tier balancing clarity and data usage"
            else -> "Lower data usage with faster buffering"
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StreamQualityDialog(
    palette: Palette,
    lang: String,
    current: Quality,
    onSelect: (Quality) -> Unit,
    onDismiss: () -> Unit,
) {
    val metrics = rememberWindowMetrics()
    if (metrics.useCenteredSheetDialog) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier
                        .widthIn(max = 460.dp)
                        .fillMaxWidth(0.92f),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    contentColor = palette.onBackground,
                ) {
                    StreamQualityBody(palette, lang, current, onSelect, onDismiss, isBottomSheet = false)
                }
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            contentColor = palette.onBackground,
        ) {
            StreamQualityBody(palette, lang, current, onSelect, onDismiss, isBottomSheet = true)
        }
    }
}

@Composable
private fun StreamQualityBody(
    palette: Palette,
    lang: String,
    current: Quality,
    onSelect: (Quality) -> Unit,
    onDismiss: () -> Unit,
    isBottomSheet: Boolean,
) {
    val s = LocalStrings.current
    val options = listOf(Quality.NORMAL, Quality.HIGH, Quality.LOSSLESS)

    Column(
        Modifier
            .fillMaxWidth()
            .then(if (isBottomSheet) Modifier.navigationBarsPadding() else Modifier),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = if (isBottomSheet) 0.dp else 12.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = StreamQualityLabels.titleFor(lang),
                modifier = Modifier.weight(1f).semantics { heading() },
                style = AppTypography.titleLarge,
                color = palette.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconAction(Lucide.X, palette, s.close, onClick = onDismiss)
        }
        Hairline(palette)
        Column(
            Modifier
                .fillMaxWidth()
                .selectableGroup()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            options.forEach { tier ->
                val selected = (current == tier) || (current == Quality.LOW && tier == Quality.NORMAL)
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .selectable(selected = selected, role = Role.RadioButton) {
                            onSelect(tier)
                        },
                    shape = RoundedCornerShape(14.dp),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    else MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, if (selected) palette.accent else palette.divider),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = StreamQualityLabels.shortLabelFor(lang, tier),
                                style = AppTypography.titleMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) palette.accent else palette.onBackground,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = StreamQualityLabels.subtitleFor(lang, tier),
                                style = AppTypography.bodySmall,
                                color = palette.onBackgroundMuted,
                            )
                        }
                        if (selected) {
                            LineIcon(Lucide.Check, palette, Modifier.size(20.dp), tint = palette.accent)
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}
