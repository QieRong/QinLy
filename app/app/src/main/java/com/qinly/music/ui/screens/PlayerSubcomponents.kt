package com.qinly.music.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import kotlin.math.abs
import kotlin.math.hypot
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.playback.AudioOutputRoute
import com.qinly.music.playback.AudioOutputType
import com.qinly.music.playback.AudioSpec
import com.qinly.music.playback.Downloader
import com.qinly.music.playback.LyricLine
import com.qinly.music.playback.LyricScrollPolicy
import com.qinly.music.playback.Lyrics
import com.qinly.music.playback.PlaybackController
import com.qinly.music.ui.components.FavoriteButton
import com.qinly.music.ui.components.IconAction
import com.qinly.music.ui.components.OnlineTrackDownloadAction
import com.qinly.music.ui.components.TrackArtwork
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.MotionSpec
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance

/** 歌名、专辑、预览与中间留白共享一个歌词入口，按下时保留轻量文字高亮反馈。 */
@Composable
internal fun TrackTitleLyricsTrigger(
    title: String,
    subtitle: String,
    palette: Palette,
    actionLabel: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    preview: (@Composable (Palette) -> Unit)? = null,
) {
    val reducedMotion = rememberReducedMotion()
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val response = remember { Animatable(0f) }
    // 快速连点仅续接最新一次按压。横屏滚动接管或移出热区时只复位，导航只由 clickable 提交。
    LaunchedEffect(interaction, reducedMotion) {
        interaction.interactions.filterIsInstance<PressInteraction>().collectLatest { event ->
            when (event) {
                is PressInteraction.Press -> {
                    response.snapTo(if (reducedMotion) 1f else maxOf(0.55f, response.value))
                    if (!reducedMotion) response.animateTo(1f, tween(95))
                }
                is PressInteraction.Release -> {
                    if (!reducedMotion && response.value < 0.8f) response.snapTo(0.8f)
                    response.animateTo(0f, tween(if (reducedMotion) 0 else 150))
                }
                is PressInteraction.Cancel -> response.snapTo(0f)
                else -> Unit
            }
        }
    }
    val strength = maxOf(response.value, if (enabled && focused) 0.6f else 0f)
    val ink = if (strength == 0f) palette else palette.copy(
        onBackground = lerp(palette.onBackground, palette.accent, 0.36f * strength),
        onBackgroundMuted = lerp(palette.onBackgroundMuted, lerp(palette.onBackground, palette.accent, 0.6f), 0.65f * strength),
    )
    Column(
        modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClickLabel = actionLabel,
                onClick = onClick,
            ),
    ) {
        Crossfade(
            targetState = title to subtitle,
            animationSpec = tween(if (reducedMotion) 0 else 340, easing = MotionSpec.SoftDecelerate),
            label = "playerTitleSwap",
        ) { (shownTitle, shownSubtitle) ->
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(
                    shownTitle,
                    style = AppTypography.displayLarge,
                    color = ink.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (shownSubtitle.isNotEmpty()) {
                    Text(
                        shownSubtitle,
                        modifier = Modifier.padding(top = 4.dp),
                        style = AppTypography.bodyLarge,
                        color = ink.onBackgroundMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        preview?.invoke(ink)
    }
}

/**
 * 播放页真实音质规格与均衡器胶囊（居中置于进度条下方时间行正中央）：
 * 既不插在歌名与歌词之间割裂歌词点击区，又零额外纵向空间开销。
 */
@Composable
internal fun AudioSpecEqChip(
    spec: AudioSpec?,
    eqActive: Boolean,
    palette: Palette,
    onOpenEq: () -> Unit,
) {
    val s = LocalStrings.current
    val badge = spec?.badgeText()
    if (badge == null && !eqActive) return
    val highlight = spec?.isHighRes == true || eqActive
    val pillShape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = s.soundEffects, onClick = onOpenEq),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(pillShape)
                .background(palette.accent.copy(alpha = if (highlight) 0.14f else 0.08f))
                .border(1.dp, if (highlight) palette.accent.copy(alpha = 0.5f) else palette.divider, pillShape)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Lucide.SlidersHorizontal,
                contentDescription = null,
                tint = if (highlight) palette.accent else palette.onBackgroundMuted,
                modifier = Modifier.size(12.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = badge ?: s.equalizer,
                style = AppTypography.bodySmall,
                color = if (highlight) palette.accent else palette.onBackgroundMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 外接音频输出设备胶囊（置于主播控行正下方居中，平时外放不占位，连上蓝牙/有线/USB 外设时浮现）。
 */
@Composable
internal fun AudioOutputRouteChip(
    route: AudioOutputRoute,
    palette: Palette,
    onOpenOutput: () -> Unit,
) {
    if (!route.isExternal) return
    val s = LocalStrings.current
    val routeLabel = route.deviceName ?: when (route.type) {
        AudioOutputType.Bluetooth -> s.outputBluetooth
        AudioOutputType.WiredHeadset -> s.outputWiredHeadset
        AudioOutputType.UsbAudio -> s.outputUsbAudio
        AudioOutputType.Speaker -> s.outputSpeaker
    }
    val routeIcon = when (route.type) {
        AudioOutputType.Bluetooth -> Lucide.Bluetooth
        AudioOutputType.WiredHeadset -> Lucide.Headphones
        AudioOutputType.UsbAudio -> Lucide.Usb
        AudioOutputType.Speaker -> Lucide.Volume2
    }
    val pillShape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = s.audioOutput, onClick = onOpenOutput),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(pillShape)
                .background(palette.onBackground.copy(alpha = 0.06f))
                .border(1.dp, palette.divider, pillShape)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = routeIcon,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(13.dp),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = routeLabel,
                style = AppTypography.bodySmall,
                color = palette.onBackgroundMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 顶栏：收起、收藏、（仅在线曲目）下载、可选平板扩展动作、更多；始终保持单排克制。 */
@Composable
internal fun PlayerTopBar(
    palette: Palette,
    track: Track,
    isFavorite: Boolean,
    downloadState: Downloader.State?,
    ownedLocally: Boolean,
    onBack: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onRetryDownload: () -> Unit,
    onMore: () -> Unit,
    extraActions: (@Composable RowScope.() -> Unit)? = null,
) {
    val s = LocalStrings.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconAction(Lucide.ChevronDown, palette, s.back, onClick = onBack)
        Row(verticalAlignment = Alignment.CenterVertically) {
            FavoriteButton(
                palette = palette,
                favorite = isFavorite,
                descriptionOn = s.unfavorite,
                descriptionOff = s.favorite,
                onClick = onToggleFavorite,
            )
            if (track.source != TrackSource.Local) {
                OnlineTrackDownloadAction(
                    track = track,
                    state = downloadState,
                    owned = ownedLocally,
                    palette = palette,
                    onDownload = onDownload,
                    onCancel = onCancelDownload,
                    onRetry = onRetryDownload,
                    showDoneBadge = true,
                )
            }
            extraActions?.invoke(this)
            IconAction(
                icon = Lucide.EllipsisVertical,
                palette = palette,
                contentDescription = s.more,
                tint = palette.onBackgroundMuted,
                onClick = onMore,
            )
        }
    }
}

/** 歌词预览只排版，使用歌曲信息区统一的文字颜色和点击语义；内部按需订阅 100ms 进度流不连带外层重组。 */
@Composable
internal fun LyricsPreviewBlock(
    palette: Palette,
    trackId: String,
    lines: List<LyricLine>,
    plain: List<String>?,
    positionMs: Long? = null,
    lyricOffsetMs: Long = 0L,
    matchingLyrics: Boolean,
    maxRows: Int = 2,
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val showTranslation by remember(context) { AppPrefs.lyricTranslationFlow(context) }.collectAsState()
    val showRomaji by remember(context) { AppPrefs.lyricRomajiFlow(context) }.collectAsState()
    val livePos by PlaybackController.position.collectAsStateWithLifecycle()
    val effectivePositionMs = positionMs ?: livePos.positionFor(trackId)
    val lyricPositionMs = LyricScrollPolicy.effectivePositionMs(effectivePositionMs, lyricOffsetMs)
    val currentLine = Lyrics.indexAt(lines, lyricPositionMs)
    val previewLineHeight = with(LocalDensity.current) { AppTypography.bodyLarge.lineHeight.toDp() }
    val shown = remember(lines, currentLine, maxRows, plain, showTranslation, showRomaji) {
        val out = mutableListOf<Pair<String, Boolean>>()
        if (lines.isEmpty()) {
            plain.orEmpty().take(maxRows).forEachIndexed { index, text ->
                out += text to (index == 0)
            }
        } else {
            val idx = currentLine.coerceAtLeast(0)
            val cur = lines[idx]
            val primary = cur.primaryText.ifEmpty { cur.text }
            out += primary to (idx == currentLine)
            if (out.size < maxRows) {
                val aux = when {
                    showTranslation && !cur.effectiveTranslation.isNullOrBlank() -> cur.effectiveTranslation
                    showRomaji && !cur.romaji.isNullOrBlank() -> cur.romaji
                    else -> null
                }
                if (aux != null) {
                    out += aux to false
                } else if (idx + 1 < lines.size) {
                    val next = lines[idx + 1]
                    out += next.primaryText.ifEmpty { next.text } to false
                }
            }
        }
        out
    }
    val reducedMotion = rememberReducedMotion()
    val previewStatus = when {
        shown.isNotEmpty() -> ""
        matchingLyrics -> s.matchingLyrics
        else -> s.noLyricsPreview
    }
    Crossfade(
        targetState = shown to previewStatus,
        animationSpec = tween(if (reducedMotion) 0 else 300, easing = MotionSpec.SoftDecelerate),
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        label = "playerLyricsPreviewSwap",
    ) { (previewLines, statusText) ->
        Column(Modifier.fillMaxWidth()) {
            if (previewLines.isEmpty()) {
                Text(
                    text = statusText,
                    modifier = Modifier.fillMaxWidth().height(previewLineHeight),
                    style = AppTypography.bodyLarge,
                    color = palette.onBackgroundMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                previewLines.forEachIndexed { index, (text, emphasis) ->
                    if (index > 0) Spacer(Modifier.height(6.dp))
                    Text(
                        text = text,
                        modifier = Modifier.fillMaxWidth().height(previewLineHeight),
                        style = AppTypography.bodyLarge,
                        color = if (emphasis) palette.onBackground else palette.onBackgroundMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * 封面呼吸缩放容器：播放态饱满舒展(1.0f + 柔和投影)，暂停态优雅微收(0.94f + 投影收敛)；
 * 切歌采用 420ms 柔和淡换微缩（可随时打断连切、减少动画下 0ms 直切），给人眼舒适适应过程。
 */
@Composable
internal fun BreathingPlayerCover(
    track: Track,
    size: Dp,
    isPlaying: Boolean,
    palette: Palette,
    reducedMotion: Boolean,
    onCollapse: () -> Unit,
    onBitmapLoaded: (String, Bitmap?) -> Unit,
    onClick: (() -> Unit)? = null,
    clickEnabled: Boolean = true,
    clickLabel: String? = null,
) {
    val coverScale by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0.94f,
        animationSpec = if (reducedMotion) tween(0) else spring(dampingRatio = 0.85f, stiffness = 320f),
        label = "coverBreathScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (isPlaying) (if (palette.isDark) 14.dp else 10.dp) else 3.dp,
        animationSpec = tween(if (reducedMotion) 0 else 280),
        label = "coverBreathShadow",
    )
    var pull by remember(track.id) { mutableFloatStateOf(0f) }
    val collapse by rememberUpdatedState(onCollapse)
    val tapAction by rememberUpdatedState(onClick)
    val tapEnabled by rememberUpdatedState(clickEnabled)
    val a11yModifier = if (onClick != null && clickEnabled && clickLabel != null) {
        Modifier.semantics {
            onClick(label = clickLabel) {
                tapAction?.invoke()
                true
            }
        }
    } else Modifier
    AnimatedContent(
        modifier = Modifier
            .then(a11yModifier)
            .graphicsLayer { translationY = pull * 0.55f }
            .pointerInput(track.id) {
                val threshold = 80.dp.toPx()
                val slop = viewConfiguration.touchSlop
                // 封面轻点进全屏歌词与下滑 80dp 收起在同一手势状态机内互斥：超出 touchSlop 立即取消轻点判定。
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val pointerId = down.id
                    val startPos = down.position
                    var dragging = false
                    var movedBeyondSlop = false
                    var cancelled = false
                    pull = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                        if (change.isConsumed && !dragging) {
                            cancelled = true
                            break
                        }
                        if (change.changedToUpIgnoreConsumed()) {
                            break
                        }
                        val delta = change.positionChange()
                        val totalDx = change.position.x - startPos.x
                        val totalDy = change.position.y - startPos.y
                        if (!movedBeyondSlop && hypot(totalDx.toDouble(), totalDy.toDouble()) > slop) {
                            movedBeyondSlop = true
                            if (abs(totalDy) >= abs(totalDx)) {
                                dragging = true
                            }
                        }
                        if (dragging) {
                            pull = (pull + delta.y).coerceIn(0f, threshold * 2f)
                            change.consume()
                        }
                    }
                    val dismiss = dragging && pull >= threshold
                    pull = 0f
                    when {
                        dismiss -> collapse()
                        !cancelled && !dragging && !movedBeyondSlop && tapEnabled -> tapAction?.invoke()
                    }
                }
            },
        targetState = track,
        contentKey = { it.id },
        transitionSpec = {
            if (reducedMotion) {
                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            } else {
                val enterSpec = tween<Float>(420, easing = MotionSpec.SoftDecelerate)
                val exitSpec = tween<Float>(280, easing = MotionSpec.GentleEase)
                (fadeIn(enterSpec) + scaleIn(enterSpec, initialScale = 0.965f))
                    .togetherWith(fadeOut(exitSpec) + scaleOut(exitSpec, targetScale = 0.985f))
            }
        },
        label = "playerCoverSwap",
    ) { shown ->
        TrackArtwork(
            track = shown,
            modifier = Modifier
                .size(size)
                .graphicsLayer {
                    scaleX = coverScale
                    scaleY = coverScale
                }
                .shadow(
                    elevation = elevation,
                    shape = MaterialTheme.shapes.large,
                    ambientColor = palette.onBackground.copy(alpha = if (palette.isDark) 0.45f else 0.16f),
                    spotColor = palette.onBackground.copy(alpha = if (palette.isDark) 0.50f else 0.18f),
                ),
            onBitmapLoaded = { bmp -> onBitmapLoaded(shown.id, bmp) },
        )
    }
}

@Composable
internal fun ArtworkAuraBackdrop(auraColor: Color, palette: Palette) {
    val topAlpha = if (palette.isDark) 0.24f else 0.15f
    val secondaryAlpha = if (palette.isDark) 0.10f else 0.06f
    Canvas(Modifier.fillMaxSize()) {
        val maxDim = maxOf(size.width, size.height)
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    auraColor.copy(alpha = topAlpha),
                    auraColor.copy(alpha = secondaryAlpha),
                    Color.Transparent,
                ),
                center = Offset(size.width * 0.5f, size.height * 0.24f),
                radius = maxDim * 0.72f,
            ),
        )
    }
}
