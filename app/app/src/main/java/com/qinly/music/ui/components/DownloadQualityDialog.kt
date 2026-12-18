package com.qinly.music.ui.components

import android.text.format.Formatter
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qinly.music.data.MusicSourceConfig
import com.qinly.music.data.MusicSourceSelection
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.i18n.ExtraStrings
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.catalogSourceLabel
import com.qinly.music.i18n.downloadCenter
import com.qinly.music.playback.DownloadChannelChoice
import com.qinly.music.playback.Downloader
import com.qinly.music.playback.OnlineMusicSources
import com.qinly.music.playback.Quality
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion
import kotlin.math.roundToInt

/**
 * 判断高品请求是否实际回落到了 128k 档：
 * 只把实测为 128 kbps 的降档标为 128k，其他码率按实测值显示。
 */
internal fun isQualityFallbackTo128k(
    requested: Quality,
    details: Downloader.FileDetails?,
): Boolean {
    return requested == Quality.HIGH && details?.bitrateBps == 128_000
}

/**
 * 下载确认弹层（竖屏底部舒展抽屉 / 横屏平板居中卡片）：
 * - 音源排列规则：当前来源置顶（标「当前」）→ 激活洛雪 JS 通道 → 自定义 v1 源 → 其余已启用自带源 A→B→C→D；
 * - 切到其他音源时自动按「歌名 + 歌手 + 时长校验」匹配同录音并探测真实容器（MP3/FLAC/M4A/OGG）、码率与大小；
 * - 音质选项动态呈现真实支持档位（标准 128k / 高品 320k / 支持源提供无损 FLAC）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadQualityDialog(
    tracks: List<Track>,
    batchMode: Boolean,
    sources: MusicSourceSelection,
    palette: Palette,
    onDismiss: () -> Unit,
    onConfirm: (Track?, Quality, String?) -> Unit,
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
                        .heightIn(max = (maxHeight * 0.90f).coerceAtMost(620.dp)),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    DownloadSheetBody(
                        tracks = tracks,
                        batchMode = batchMode,
                        sources = sources,
                        palette = palette,
                        showClose = true,
                        onDismiss = onDismiss,
                        onConfirm = onConfirm,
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
            DownloadSheetBody(
                tracks = tracks,
                batchMode = batchMode,
                sources = sources,
                palette = palette,
                showClose = false,
                onDismiss = onDismiss,
                onConfirm = onConfirm,
                modifier = Modifier.navigationBarsPadding().padding(bottom = 16.dp),
            )
        }
    }
}

@Composable
private fun DownloadSheetBody(
    tracks: List<Track>,
    batchMode: Boolean,
    sources: MusicSourceSelection,
    palette: Palette,
    showClose: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Track?, Quality, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    val dc = s.downloadCenter
    val context = LocalContext.current
    val track = if (batchMode) null else tracks.singleOrNull()

    // 单曲按当前源置顶排列；批量模式同样提供「自动（原来源优先）」+ 全部已启用可下载音源供一键切换。
    val channels = remember(track, batchMode, tracks, sources) {
        if (track != null) {
            OnlineMusicSources.orderDownloadChannels(sources, track)
        } else {
            val sample = tracks.firstOrNull()
            if (sample != null) OnlineMusicSources.orderDownloadChannels(sources, sample) else emptyList()
        }
    }
    var selectedSourceId by remember(track?.id, batchMode, channels) {
        mutableStateOf(if (batchMode) null else channels.firstOrNull()?.source?.id)
    }
    val selectedChannel = if (batchMode) {
        selectedSourceId?.let { id -> channels.firstOrNull { it.source.id == id } }
    } else {
        channels.firstOrNull { it.source.id == selectedSourceId } ?: channels.firstOrNull()
    }

    // 缓存切源后的跨源同录音匹配结果（key = sourceId），避免来回切换重复打网络。
    val matchedBySource = remember(track?.id, sources.activeLxSourceId) { mutableStateMapOf<String, Track?>() }
    val resolvedSources = remember(track?.id, sources.activeLxSourceId) { mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(track?.id, selectedChannel?.source?.id) {
        if (track == null || selectedChannel == null) return@LaunchedEffect
        val sid = selectedChannel.source.id
        if (selectedChannel.isCurrentSource) {
            matchedBySource[sid] = track
            resolvedSources[sid] = true
            return@LaunchedEffect
        }
        if (resolvedSources[sid] == true) return@LaunchedEffect
        val matched = OnlineMusicSources.findSameTrackInSource(selectedChannel.source, track, sources.activeLxSource)
        matchedBySource[sid] = matched
        resolvedSources[sid] = true
    }

    val matchingSource = track != null && selectedChannel != null &&
        !selectedChannel.isCurrentSource && resolvedSources[selectedChannel.source.id] != true
    val chosen: Track? = when {
        track == null -> null
        selectedChannel == null -> track.takeIf(Track::downloadable)
        selectedChannel.isCurrentSource -> track
        else -> matchedBySource[selectedChannel.source.id]
    }

    val supportedQualities: List<Quality> = remember(batchMode, selectedChannel, tracks, channels, sources) {
        if (batchMode) {
            if (selectedChannel != null) {
                OnlineMusicSources.supportedQualitiesFor(sources, selectedChannel.source)
            } else {
                val union = linkedSetOf<Quality>()
                tracks.forEach { t ->
                    union += OnlineMusicSources.supportedQualitiesFor(sources, OnlineMusicSources.sourceOfTrack(sources, t))
                }
                channels.forEach { ch ->
                    union += OnlineMusicSources.supportedQualitiesFor(sources, ch.source)
                }
                listOf(Quality.NORMAL, Quality.HIGH, Quality.LOSSLESS).filter { it in union }.ifEmpty { listOf(Quality.NORMAL) }
            }
        } else {
            val cfg = selectedChannel?.source ?: chosen?.let { OnlineMusicSources.sourceOfTrack(sources, it) }
            OnlineMusicSources.supportedQualitiesFor(sources, cfg)
        }
    }
    val showHigh = Quality.HIGH in supportedQualities
    val showLossless = Quality.LOSSLESS in supportedQualities
    val supportsQuality = supportedQualities.size > 1

    // 下载默认优先选中档 HIGH（320k）；若当前源不支持高品，自动落回其支持的最高档位。
    var selectedQuality by remember(track?.id, batchMode) {
        mutableStateOf(
            if (Quality.HIGH in supportedQualities) Quality.HIGH else supportedQualities.last(),
        )
    }
    LaunchedEffect(supportedQualities) {
        if (selectedQuality !in supportedQualities) {
            selectedQuality = if (Quality.HIGH in supportedQualities) Quality.HIGH else supportedQualities.last()
        }
    }

    var checking by remember(chosen?.id, selectedQuality) { mutableStateOf(chosen != null) }
    var fileDetails by remember(chosen?.id, selectedQuality) { mutableStateOf<Downloader.FileDetails?>(null) }
    LaunchedEffect(chosen?.id, selectedQuality) {
        // 快速连点切源或切档时自动取消旧探测，先清旧数据防止串档展示。
        if (chosen != null) {
            checking = true
            fileDetails = null
            fileDetails = Downloader.inspectFile(context, chosen, selectedQuality)
            checking = false
        } else {
            checking = false
            fileDetails = null
        }
    }

    val fileInfo = listOfNotNull(
        fileDetails?.container?.label,
        fileDetails?.bitrateBps?.let { "${(it / 1000.0).roundToInt()} kbps" },
        fileDetails?.sizeBytes?.let { Formatter.formatShortFileSize(context, it) },
    ).joinToString(" · ").takeIf { it.isNotEmpty() }
    val fellBack128k = supportsQuality && !checking && isQualityFallbackTo128k(selectedQuality, fileDetails)

    val subtitle = if (track == null) {
        s.songCount(tracks.size)
    } else {
        val durationLabel = track.duration.takeIf { it.isNotBlank() && it != "--:--" }
        listOfNotNull(track.title, track.artist.takeIf(String::isNotBlank), durationLabel).joinToString(" · ")
    }

    fun channelDisplayName(choice: DownloadChannelChoice): String {
        val base = s.catalogSourceLabel(choice.source)
        return if (choice.isCurrentSource) "$base · ${dc.currentSourceTag}" else base
    }

    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = if (showClose) 8.dp else 20.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(s.download, style = AppTypography.titleLarge, color = palette.onBackground)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = AppTypography.bodyMedium,
                    color = palette.onBackgroundMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (showClose) {
                IconAction(Lucide.X, palette, s.close, onClick = onDismiss)
            }
        }

        Column(
            Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
        ) {
            if (channels.isNotEmpty()) {
                Text(
                    text = dc.chooseDownloadSource,
                    style = AppTypography.bodySmall,
                    color = palette.onBackgroundMuted,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (batchMode) {
                        SourceChip(
                            label = dc.autoSourceOption,
                            subTag = null,
                            selected = selectedSourceId == null,
                            palette = palette,
                            onClick = { selectedSourceId = null },
                        )
                    }
                    channels.forEach { choice ->
                        val chipLabel = if (batchMode) {
                            s.catalogSourceLabel(choice.source)
                        } else {
                            channelDisplayName(choice)
                        }
                        SourceChip(
                            label = chipLabel,
                            subTag = choice.poweredByLxName ?: choice.host,
                            selected = choice.source.id == selectedChannel?.source?.id,
                            palette = palette,
                            onClick = { selectedSourceId = choice.source.id },
                        )
                    }
                }
                if (batchMode) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (selectedSourceId == null) dc.batchAutoSourceHint else dc.batchForceSourceHint,
                        style = AppTypography.bodySmall,
                        color = palette.onBackgroundMuted,
                    )
                }
                Spacer(Modifier.height(14.dp))
            }

            if (matchingSource) {
                Text(
                    text = dc.matchingInSource,
                    style = AppTypography.bodyMedium,
                    color = palette.onBackgroundMuted,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else if (track != null && chosen == null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.surface,
                    border = BorderStroke(1.dp, palette.divider),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(dc.noMatchInSource, style = AppTypography.bodyMedium, color = palette.onBackground)
                        if (channels.size > 1) {
                            Spacer(Modifier.height(4.dp))
                            Text(dc.switchAnotherSource, style = AppTypography.bodySmall, color = palette.onBackgroundMuted)
                        }
                    }
                }
            } else if (batchMode || chosen != null) {
                if (supportsQuality) {
                    Text(
                        text = dc.chooseQuality,
                        style = AppTypography.bodySmall,
                        color = palette.onBackgroundMuted,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        QualityOptionCard(
                            title = s.qualityStandard,
                            bitrateLabel = "128k MP3",
                            selected = selectedQuality == Quality.NORMAL,
                            palette = palette,
                            modifier = Modifier.weight(1f),
                            onClick = { selectedQuality = Quality.NORMAL },
                        )
                        if (showHigh) {
                            QualityOptionCard(
                                title = s.qualityHigh,
                                bitrateLabel = "320k MP3",
                                selected = selectedQuality == Quality.HIGH,
                                palette = palette,
                                modifier = Modifier.weight(1f),
                                onClick = { selectedQuality = Quality.HIGH },
                            )
                        }
                        if (showLossless) {
                            QualityOptionCard(
                                title = dc.qualityLossless,
                                bitrateLabel = "FLAC",
                                selected = selectedQuality == Quality.LOSSLESS,
                                palette = palette,
                                modifier = Modifier.weight(1f),
                                onClick = { selectedQuality = Quality.LOSSLESS },
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                if (chosen != null || !supportsQuality) {
                    QualitySummaryCard(
                        checking = checking,
                        supportsQuality = supportsQuality,
                        actualQuality = fileDetails?.actualQuality,
                        fellBack128k = fellBack128k,
                        fileInfo = fileInfo,
                        palette = palette,
                    )
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(s.cancel, color = palette.onBackgroundMuted)
            }
            val canConfirm = batchMode || (chosen != null && !matchingSource)
            Button(
                enabled = canConfirm,
                onClick = {
                    val q = if (supportsQuality) selectedQuality else Downloader.DEFAULT_QUALITY
                    onConfirm(chosen, q, if (batchMode) selectedSourceId else null)
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = palette.onAccent,
                    disabledContainerColor = palette.divider,
                    disabledContentColor = palette.onBackgroundMuted,
                ),
            ) {
                Icon(Lucide.Download, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (batchMode) dc.downloadCount(tracks.size) else s.download,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun QualityOptionCard(
    title: String,
    bitrateLabel: String,
    selected: Boolean,
    palette: Palette,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val reducedMotion = rememberReducedMotion()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = tween(if (reducedMotion) 0 else 120),
        label = "qualityCardPress",
    )
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) palette.accent.copy(alpha = 0.14f) else palette.background,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) palette.accent else palette.divider),
        modifier = modifier
            .heightIn(min = 58.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .selectable(
                selected = selected,
                interactionSource = interaction,
                indication = null,
                role = Role.RadioButton,
                onClick = onClick,
            ),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = AppTypography.bodyMedium,
                    color = if (selected) palette.accent else palette.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (selected) {
                    Spacer(Modifier.width(3.dp))
                    Icon(
                        imageVector = Lucide.CircleCheck,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = bitrateLabel,
                style = AppTypography.bodySmall,
                color = if (selected) palette.accent.copy(alpha = 0.85f) else palette.onBackgroundMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SourceChip(
    label: String,
    subTag: String?,
    selected: Boolean,
    palette: Palette,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) palette.accent.copy(alpha = 0.15f) else palette.background,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) palette.accent else palette.divider),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) {
                Icon(Lucide.Check, null, tint = palette.accent, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
            }
            Column {
                Text(
                    text = label,
                    style = AppTypography.bodyMedium,
                    color = if (selected) palette.accent else palette.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subTag.isNullOrBlank()) {
                    Text(
                        text = subTag,
                        style = AppTypography.bodySmall,
                        color = palette.onBackgroundMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun QualitySummaryCard(
    checking: Boolean,
    supportsQuality: Boolean,
    actualQuality: Quality?,
    fellBack128k: Boolean,
    fileInfo: String?,
    palette: Palette,
) {
    val strings = LocalStrings.current
    val extra = ExtraStrings.current
    val dc = strings.downloadCenter
    val reducedMotion = rememberReducedMotion()
    val qualityTitle = when {
        checking -> strings.qualityChecking
        !supportsQuality -> extra.sourceQuality
        actualQuality == Quality.LOSSLESS -> dc.qualityLossless
        actualQuality == Quality.HIGH -> strings.qualityHigh
        actualQuality == Quality.NORMAL -> strings.qualityStandard
        else -> extra.unknownQuality
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.accent.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, palette.divider),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Crossfade(
                targetState = Triple(qualityTitle, fellBack128k, fileInfo),
                animationSpec = tween(if (reducedMotion) 0 else 160),
                label = "downloadActualQuality",
            ) { (title, fellBack, detail) ->
                Column {
                    Text(
                        text = title,
                        style = AppTypography.bodyLarge,
                        color = if (checking) palette.onBackgroundMuted else palette.onBackground,
                    )
                    if (!checking && fellBack) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = strings.qualityFallback128k,
                            style = AppTypography.bodySmall,
                            color = palette.accent,
                        )
                    }
                    if (!checking && detail != null) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = detail,
                            style = AppTypography.bodySmall,
                            color = palette.onBackgroundMuted,
                        )
                    }
                }
            }
        }
    }
}
