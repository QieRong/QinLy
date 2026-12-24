package com.qinly.music.ui.screens

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import com.qinly.music.data.ArtistListenStat
import com.qinly.music.data.ListeningRange
import com.qinly.music.data.ListeningSummary
import com.qinly.music.data.TrackListenStat
import com.qinly.music.i18n.ListeningStatsStrings
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.listeningStats
import com.qinly.music.qinlyContainer
import com.qinly.music.ui.HintTone
import com.qinly.music.ui.Hints
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.components.Hairline
import com.qinly.music.ui.components.IconAction
import com.qinly.music.ui.components.LineIcon
import com.qinly.music.ui.components.ReviewOverviewSkeleton
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion

/**
 * 「听歌回顾」二级页：
 * - 全部统计纯本机生成（实听 ≥ 30s 记一次），支持本月 / 近 90 天 / 累计切换与一键清除；
 * - 使用原生 `ViewModelProvider` + `AppContainer.viewModelFactory`，配置变更不丢状态；
 * - 视觉延续青律暖纸阶梯与 1dp 分隔线，无硬编码色值，平板宽屏自动两栏排布。
 */
@Composable
internal fun ListeningReviewScreen(
    palette: Palette,
    onBack: () -> Unit,
    onOpenLocal: () -> Unit,
) {
    val context = LocalContext.current
    val s = LocalStrings.current
    val ls = s.listeningStats
    val viewModel = remember(context) {
        val container = context.qinlyContainer()
        val owner = context.findViewModelStoreOwner()
        if (owner != null) {
            ViewModelProvider(owner, container.viewModelFactory)[ListeningReviewViewModel::class.java]
        } else {
            ListeningReviewViewModel(store = container.listeningStatsStore)
        }
    }
    val state by viewModel.uiState.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val metrics = rememberWindowMetrics(maxWidth, maxHeight)
        val contentMax = maxWidth.coerceAtMost(960.dp)
        Column(
            Modifier
                .widthIn(max = contentMax)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 8.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconAction(Lucide.ChevronLeft, palette, s.back, onClick = onBack)
                Spacer(Modifier.weight(1f))
                if (!state.loading && !state.summary.isEmpty) {
                    TextButton(
                        enabled = !state.clearing,
                        onClick = { confirmClear = true },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(ls.clearAction, color = palette.onBackgroundMuted)
                    }
                }
            }

            Text(
                text = ls.reviewTitle,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .semantics { heading() },
                style = AppTypography.displayLarge,
                color = palette.onBackground,
            )
            Text(
                text = ls.reviewSubtitle,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                style = AppTypography.bodyMedium,
                color = palette.onBackgroundMuted,
            )

            Spacer(Modifier.height(14.dp))
            RangeSegmentedControl(
                selected = state.range,
                palette = palette,
                ls = ls,
                onSelect = viewModel::selectRange,
            )

            Spacer(Modifier.height(12.dp))
            when {
                state.loading -> ReviewOverviewSkeleton(palette = palette)
                state.summary.isEmpty -> EmptyReviewBlock(
                    palette = palette,
                    ls = ls,
                    goLocalLabel = s.goLocal,
                    onOpenLocal = onOpenLocal,
                )
                metrics.useTwoPaneDetail -> {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            SummaryMetricsCard(state.summary, palette, ls)
                            ActiveHoursCard(state.summary, palette, ls)
                            PrivacyFooterNote(ls.privacyFooter, palette)
                        }
                        Column(Modifier.weight(1.1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            if (state.summary.topTracks.isNotEmpty()) {
                                TopTracksCard(state.summary.topTracks, palette, ls)
                            }
                            if (state.summary.topArtists.isNotEmpty()) {
                                TopArtistsCard(state.summary.topArtists, palette, ls)
                            }
                        }
                    }
                }
                else -> {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        SummaryMetricsCard(state.summary, palette, ls)
                        ActiveHoursCard(state.summary, palette, ls)
                        if (state.summary.topTracks.isNotEmpty()) {
                            TopTracksCard(state.summary.topTracks, palette, ls)
                        }
                        if (state.summary.topArtists.isNotEmpty()) {
                            TopArtistsCard(state.summary.topArtists, palette, ls)
                        }
                        PrivacyFooterNote(ls.privacyFooter, palette)
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { if (!state.clearing) confirmClear = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            titleContentColor = palette.onBackground,
            textContentColor = palette.onBackgroundMuted,
            title = { Text(ls.clearConfirmTitle) },
            text = { Text(ls.clearConfirmBody, style = AppTypography.bodyMedium) },
            confirmButton = {
                TextButton(
                    enabled = !state.clearing,
                    onClick = {
                        confirmClear = false
                        // 快速连点由 ViewModel clearing 锁保护，仅执行单次清空。
                        viewModel.clearAll { ok ->
                            Hints.show(
                                if (ok) ls.clearDone else ls.clearFailed,
                                tone = if (ok) HintTone.Info else HintTone.Error,
                            )
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(ls.clearAction, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !state.clearing,
                    onClick = { confirmClear = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(s.cancel, color = palette.onBackgroundMuted)
                }
            },
        )
    }
}

/** 自适应三区间分段器：复用 `computeSegmentedLayout` 纯函数，窄屏或放大字号自动整组纵排防孤字换行。 */
@Composable
private fun RangeSegmentedControl(
    selected: ListeningRange,
    palette: Palette,
    ls: ListeningStatsStrings,
    onSelect: (ListeningRange) -> Unit,
) {
    val items = listOf(
        ListeningRange.Month to ls.rangeMonth,
        ListeningRange.Last90Days to ls.range90Days,
        ListeningRange.AllTime to ls.rangeAll,
    )
    val labelStyle = AppTypography.bodyMedium
    val measurer = rememberTextMeasurer()
    val reducedMotion = rememberReducedMotion()
    val checkSize = 16.dp
    val gap = 4.dp
    val regularPad = 16.dp
    val compactPad = 6.dp

    @Composable
    fun SegmentItem(
        range: ListeningRange,
        label: String,
        modifier: Modifier,
        compact: Boolean,
        singleLine: Boolean,
    ) {
        val isSelected = selected == range
        // 快速连点只切最新区间，取消选中立即还原，选中轻缩放反馈。
        val checkScale by animateFloatAsState(
            targetValue = if (isSelected) 1f else 0f,
            animationSpec = tween(if (reducedMotion || !isSelected) 0 else 150),
            label = "reviewRangeCheck",
        )
        Surface(
            selected = isSelected,
            onClick = { onSelect(range) },
            shape = RoundedCornerShape(10.dp),
            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else palette.background,
            modifier = modifier
                .heightIn(min = 48.dp)
                .semantics { role = Role.RadioButton },
        ) {
            Row(
                Modifier.padding(
                    horizontal = if (compact) compactPad / 2 else regularPad / 2,
                    vertical = 8.dp,
                ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                if (isSelected) {
                    LineIcon(
                        Lucide.Check,
                        palette,
                        Modifier
                            .size(checkSize)
                            .graphicsLayer {
                                scaleX = 0.7f + 0.3f * checkScale
                                scaleY = scaleX
                            },
                        tint = palette.accent,
                    )
                    Spacer(Modifier.width(4.dp))
                } else {
                    Spacer(Modifier.width(checkSize + 4.dp))
                }
                Text(
                    text = label,
                    style = labelStyle,
                    fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                    color = if (isSelected) palette.accent else palette.onBackground,
                    textAlign = TextAlign.Center,
                    maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                    softWrap = !singleLine,
                )
            }
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(4.dp)
            .selectableGroup(),
    ) {
        val density = LocalDensity.current
        val textWidths = items.map { (_, label) ->
            measurer.measure(label, labelStyle, softWrap = false, maxLines = 1).size.width
        }
        val layout = computeSegmentedLayout(
            textWidthsPx = textWidths,
            maxWidthPx = constraints.maxWidth,
            checkPx = with(density) { (checkSize + 4.dp).roundToPx() },
            gapPx = with(density) { gap.roundToPx() },
            minTouchPx = with(density) { 48.dp.roundToPx() },
            regularPaddingPx = with(density) { regularPad.roundToPx() },
            compactPaddingPx = with(density) { compactPad.roundToPx() },
        )
        if (layout.stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                items.forEach { (range, label) ->
                    SegmentItem(range, label, Modifier.fillMaxWidth(), compact = false, singleLine = false)
                }
            }
        } else {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                items.forEachIndexed { idx, (range, label) ->
                    val width = with(density) { layout.itemWidthsPx[idx].toDp() }
                    SegmentItem(
                        range = range,
                        label = label,
                        modifier = Modifier
                            .width(width)
                            .fillMaxHeight(),
                        compact = layout.compact,
                        singleLine = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryMetricsCard(
    summary: ListeningSummary,
    palette: Palette,
    ls: ListeningStatsStrings,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, palette.divider),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = ls.totalPlaysLabel,
                        style = AppTypography.bodySmall,
                        color = palette.onBackgroundMuted,
                    )
                    Text(
                        text = ls.playsCount(summary.totalPlays),
                        style = AppTypography.displayMedium,
                        color = palette.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = ls.totalTimeLabel,
                        style = AppTypography.bodySmall,
                        color = palette.onBackgroundMuted,
                    )
                    Text(
                        text = ls.formatDuration(summary.totalMinutes),
                        style = AppTypography.displayMedium,
                        color = palette.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Hairline(palette)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LineIcon(Lucide.Clock, palette, Modifier.size(16.dp), tint = palette.onBackgroundMuted)
                Text(
                    text = ls.uniqueSummary(summary.uniqueTracks, summary.uniqueArtists),
                    style = AppTypography.bodySmall,
                    color = palette.onBackgroundMuted,
                )
            }
        }
    }
}

@Composable
private fun ActiveHoursCard(
    summary: ListeningSummary,
    palette: Palette,
    ls: ListeningStatsStrings,
) {
    val maxBucket = remember(summary.hourBuckets) { summary.hourBuckets.maxOrNull()?.coerceAtLeast(1) ?: 1 }
    val barActiveColor = palette.accent
    val barNormalColor = palette.onBackgroundMuted.copy(alpha = 0.28f)
    val baselineColor = palette.divider

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, palette.divider),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = ls.activeHoursTitle,
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = AppTypography.titleMedium,
                    color = palette.onBackground,
                )
                summary.peakHour?.let { peak ->
                    Text(
                        text = ls.peakHourSummary(peak),
                        style = AppTypography.bodySmall,
                        color = palette.accent,
                    )
                }
            }
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp),
            ) {
                val count = 24
                val gapPx = 3.dp.toPx()
                val barW = ((size.width - gapPx * (count - 1)) / count).coerceAtLeast(2f)
                val maxH = (size.height - 4.dp.toPx()).coerceAtLeast(8f)
                drawLine(
                    color = baselineColor,
                    start = Offset(0f, size.height - 1f),
                    end = Offset(size.width, size.height - 1f),
                    strokeWidth = 1.dp.toPx(),
                )
                for (h in 0 until count) {
                    val v = summary.hourBuckets.getOrElse(h) { 0 }
                    val ratio = v.toFloat() / maxBucket.toFloat()
                    val hPx = if (v == 0) 3.dp.toPx() else (ratio * maxH).coerceAtLeast(6.dp.toPx())
                    val left = h * (barW + gapPx)
                    val top = (size.height - 2.dp.toPx() - hPx).coerceAtLeast(0f)
                    drawRoundRect(
                        color = if (summary.peakHour == h && v > 0) barActiveColor else barNormalColor,
                        topLeft = Offset(left, top),
                        size = Size(barW, hPx),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("00", "06", "12", "18", "24").forEach { tick ->
                    Text(tick, style = AppTypography.bodySmall, color = palette.onBackgroundMuted)
                }
            }
        }
    }
}

@Composable
private fun TopTracksCard(
    tracks: List<TrackListenStat>,
    palette: Palette,
    ls: ListeningStatsStrings,
) {
    val maxPlays = remember(tracks) { tracks.maxOfOrNull(TrackListenStat::playCount)?.coerceAtLeast(1) ?: 1 }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, palette.divider),
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            Text(
                text = ls.topTracksTitle,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .semantics { heading() },
                style = AppTypography.titleMedium,
                color = palette.onBackground,
            )
            tracks.forEachIndexed { idx, item ->
                if (idx > 0) Hairline(palette, Modifier.padding(horizontal = 16.dp))
                RankBarRow(
                    rank = idx + 1,
                    title = item.title,
                    subtitle = item.artist,
                    trailing = ls.playsCount(item.playCount),
                    fraction = item.playCount.toFloat() / maxPlays.toFloat(),
                    highlight = idx == 0,
                    palette = palette,
                )
            }
        }
    }
}

@Composable
private fun TopArtistsCard(
    artists: List<ArtistListenStat>,
    palette: Palette,
    ls: ListeningStatsStrings,
) {
    val maxPlays = remember(artists) { artists.maxOfOrNull(ArtistListenStat::playCount)?.coerceAtLeast(1) ?: 1 }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, palette.divider),
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            Text(
                text = ls.topArtistsTitle,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .semantics { heading() },
                style = AppTypography.titleMedium,
                color = palette.onBackground,
            )
            artists.forEachIndexed { idx, item ->
                if (idx > 0) Hairline(palette, Modifier.padding(horizontal = 16.dp))
                val minutes = (item.totalMs + 30_000L) / 60_000L
                RankBarRow(
                    rank = idx + 1,
                    title = item.artist,
                    subtitle = ls.artistDetail(item.trackCount, ls.formatDuration(minutes)),
                    trailing = ls.playsCount(item.playCount),
                    fraction = item.playCount.toFloat() / maxPlays.toFloat(),
                    highlight = idx == 0,
                    palette = palette,
                )
            }
        }
    }
}

@Composable
private fun RankBarRow(
    rank: Int,
    title: String,
    subtitle: String,
    trailing: String,
    fraction: Float,
    highlight: Boolean,
    palette: Palette,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = rank.toString().padStart(2, '0'),
                style = AppTypography.bodySmall,
                fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal,
                color = if (highlight) palette.accent else palette.onBackgroundMuted,
                modifier = Modifier.width(24.dp),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = AppTypography.bodyLarge,
                    color = palette.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = AppTypography.bodySmall,
                        color = palette.onBackgroundMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = trailing,
                style = AppTypography.bodySmall,
                color = if (highlight) palette.accent else palette.onBackgroundMuted,
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(start = 34.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(palette.divider),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction.coerceIn(0.06f, 1f))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (highlight) palette.accent else palette.onBackgroundMuted.copy(alpha = 0.45f)),
            )
        }
    }
}

@Composable
private fun EmptyReviewBlock(
    palette: Palette,
    ls: ListeningStatsStrings,
    goLocalLabel: String,
    onOpenLocal: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow),
            contentAlignment = Alignment.Center,
        ) {
            LineIcon(Lucide.ChartNoAxesColumn, palette, Modifier.size(26.dp), tint = palette.accent)
        }
        Text(
            text = ls.emptyTitle,
            style = AppTypography.titleMedium,
            color = palette.onBackground,
            textAlign = TextAlign.Center,
        )
        Text(
            text = ls.emptyHint,
            style = AppTypography.bodyMedium,
            color = palette.onBackgroundMuted,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Button(
            onClick = onOpenLocal,
            modifier = Modifier.heightIn(min = 48.dp),
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.accent,
                contentColor = palette.onAccent,
            ),
        ) {
            Text(goLocalLabel)
        }
    }
}

@Composable
private fun PrivacyFooterNote(text: String, palette: Palette) {
    Text(
        text = text,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        style = AppTypography.bodySmall,
        color = palette.onBackgroundMuted,
    )
}

private tailrec fun Context.findViewModelStoreOwner(): ViewModelStoreOwner? = when (this) {
    is ViewModelStoreOwner -> this
    is ContextWrapper -> baseContext.findViewModelStoreOwner()
    else -> null
}
