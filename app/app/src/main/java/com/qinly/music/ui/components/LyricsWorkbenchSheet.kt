package com.qinly.music.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.wbUi
import com.qinly.music.playback.LyricOrigin
import com.qinly.music.playback.LyricScrollPolicy
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion

/**
 * 歌词工作台四形态自适应弹层：
 * - 展示当前歌词来源与辅助轨概况（绝不出现任何商业平台名称）；
 * - 逐曲 ±0.5s 时间轴偏移实时微调与一键复位；
 * - 提供手动搜索、导入本地 .lrc、重新匹配三个快捷入口。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyricsWorkbenchSheet(
    palette: Palette,
    origin: LyricOrigin,
    hasAnyLyrics: Boolean,
    hasTimedLyrics: Boolean,
    hasRomaji: Boolean,
    hasTranslation: Boolean,
    offsetMs: Long,
    onStepOffset: (Long) -> Unit,
    onResetOffset: () -> Unit,
    onSearchLyrics: () -> Unit,
    onImportLyrics: () -> Unit,
    onRematch: () -> Unit,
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
                        .heightIn(max = (maxHeight * 0.90f).coerceAtMost(580.dp)),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    contentColor = palette.onBackground,
                ) {
                    LyricsWorkbenchBody(
                        palette = palette,
                        origin = origin,
                        hasAnyLyrics = hasAnyLyrics,
                        hasTimedLyrics = hasTimedLyrics,
                        hasRomaji = hasRomaji,
                        hasTranslation = hasTranslation,
                        offsetMs = offsetMs,
                        onStepOffset = onStepOffset,
                        onResetOffset = onResetOffset,
                        onSearchLyrics = onSearchLyrics,
                        onImportLyrics = onImportLyrics,
                        onRematch = onRematch,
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
            LyricsWorkbenchBody(
                palette = palette,
                origin = origin,
                hasAnyLyrics = hasAnyLyrics,
                hasTimedLyrics = hasTimedLyrics,
                hasRomaji = hasRomaji,
                hasTranslation = hasTranslation,
                offsetMs = offsetMs,
                onStepOffset = onStepOffset,
                onResetOffset = onResetOffset,
                onSearchLyrics = onSearchLyrics,
                onImportLyrics = onImportLyrics,
                onRematch = onRematch,
                onDismiss = onDismiss,
                isBottomSheet = true,
            )
        }
    }
}

@Composable
private fun LyricsWorkbenchBody(
    palette: Palette,
    origin: LyricOrigin,
    hasAnyLyrics: Boolean,
    hasTimedLyrics: Boolean,
    hasRomaji: Boolean,
    hasTranslation: Boolean,
    offsetMs: Long,
    onStepOffset: (Long) -> Unit,
    onResetOffset: () -> Unit,
    onSearchLyrics: () -> Unit,
    onImportLyrics: () -> Unit,
    onRematch: () -> Unit,
    onDismiss: () -> Unit,
    isBottomSheet: Boolean,
) {
    val s = LocalStrings.current
    val wb = s.wbUi
    val reducedMotion = rememberReducedMotion()
    val clamped = LyricScrollPolicy.clampOffset(offsetMs)
    val trackAux = wb.lyricTracksSummary(hasRomaji, hasTranslation)

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .then(if (isBottomSheet) Modifier.navigationBarsPadding() else Modifier)
            .padding(bottom = 18.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = if (isBottomSheet) 0.dp else 12.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = wb.lyricWorkbenchTitle,
                modifier = Modifier.weight(1f).semantics { heading() },
                style = AppTypography.titleLarge,
                color = palette.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconAction(Lucide.X, palette, s.close, onClick = onDismiss)
        }

        // 来源与轨道概况只读条
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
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
                    text = wb.lyricSourceLabel,
                    style = AppTypography.bodySmall,
                    color = palette.onBackgroundMuted,
                )
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    Text(
                        text = wb.lyricOriginLabel(origin, hasAnyLyrics),
                        style = AppTypography.bodyMedium,
                        color = palette.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (trackAux.isNotEmpty()) {
                        Text(
                            text = trackAux,
                            style = AppTypography.bodySmall,
                            color = palette.onBackgroundMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // 时间轴偏移微调（-0.5s / 当前偏移 / +0.5s + 复位）
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = wb.lyricOffsetTitle,
                    modifier = Modifier.weight(1f),
                    style = AppTypography.bodyLarge,
                    color = if (hasTimedLyrics) palette.onBackground else palette.onBackgroundMuted,
                )
                if (hasTimedLyrics && clamped != 0L) {
                    TextButton(onClick = onResetOffset, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(wb.lyricOffsetReset, color = palette.accent, style = AppTypography.bodySmall)
                    }
                }
            }
            Text(
                text = wb.lyricOffsetHint,
                style = AppTypography.bodySmall,
                color = palette.onBackgroundMuted,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OffsetStepButton(
                    label = wb.lyricOffsetLater,
                    enabled = hasTimedLyrics && clamped > LyricScrollPolicy.OFFSET_MIN_MS,
                    palette = palette,
                    reducedMotion = reducedMotion,
                    modifier = Modifier.weight(1f),
                    onClick = { onStepOffset(-LyricScrollPolicy.OFFSET_STEP_MS) },
                )
                Text(
                    text = LyricScrollPolicy.formatOffsetSeconds(clamped),
                    modifier = Modifier.widthIn(min = 76.dp),
                    style = AppTypography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = when {
                        !hasTimedLyrics -> palette.onBackgroundMuted
                        clamped != 0L -> palette.accent
                        else -> palette.onBackground
                    },
                    textAlign = TextAlign.Center,
                )
                OffsetStepButton(
                    label = wb.lyricOffsetEarlier,
                    enabled = hasTimedLyrics && clamped < LyricScrollPolicy.OFFSET_MAX_MS,
                    palette = palette,
                    reducedMotion = reducedMotion,
                    modifier = Modifier.weight(1f),
                    onClick = { onStepOffset(LyricScrollPolicy.OFFSET_STEP_MS) },
                )
            }
        }

        Hairline(palette)
        Spacer(Modifier.height(4.dp))

        WorkbenchActionRow(Lucide.Search, wb.lyricActionSearch, palette) {
            onDismiss()
            onSearchLyrics()
        }
        WorkbenchActionRow(Lucide.ListPlus, wb.lyricActionImport, palette) {
            onDismiss()
            onImportLyrics()
        }
        WorkbenchActionRow(Lucide.RotateCw, wb.lyricActionRematch, palette) {
            onDismiss()
            onRematch()
        }
    }
}

@Composable
private fun OffsetStepButton(
    label: String,
    enabled: Boolean,
    palette: Palette,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    // 快速连点只按步长累加并钳位到 ±30s，按下 120ms 轻缩后即刻回弹。
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 0.94f else 1f,
        animationSpec = tween(if (reducedMotion) 0 else 120),
        label = "lyricOffsetStepScale",
    )
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        shape = RoundedCornerShape(12.dp),
        color = if (enabled) MaterialTheme.colorScheme.surfaceContainerLow else palette.divider.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, if (enabled) palette.divider else palette.divider.copy(alpha = 0.4f)),
        modifier = modifier
            .heightIn(min = 48.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale },
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = AppTypography.bodyLarge,
                color = if (enabled) palette.onBackground else palette.onBackgroundMuted,
            )
        }
    }
}

@Composable
private fun WorkbenchActionRow(
    icon: ImageVector,
    label: String,
    palette: Palette,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(icon, palette, Modifier.size(20.dp), tint = palette.onBackgroundMuted)
        Spacer(Modifier.width(14.dp))
        Text(
            text = label,
            style = AppTypography.bodyLarge,
            color = palette.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
