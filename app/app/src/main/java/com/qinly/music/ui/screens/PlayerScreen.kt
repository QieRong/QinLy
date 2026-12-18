package com.qinly.music.ui.screens

import android.graphics.Bitmap
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.SongEdits
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.wbUi
import com.qinly.music.playback.AudioEffectsEngine
import com.qinly.music.playback.AudioOutputType
import com.qinly.music.playback.AudioRouteMonitor
import com.qinly.music.playback.AudioSpec
import com.qinly.music.playback.DesktopLyricsOverlay
import com.qinly.music.playback.Downloader
import com.qinly.music.playback.LyricDisplay
import com.qinly.music.playback.LyricLine
import com.qinly.music.playback.LyricNeeds
import com.qinly.music.playback.LyricOrigin
import com.qinly.music.playback.LyricScrollPolicy
import com.qinly.music.playback.Lyrics
import com.qinly.music.playback.OnlineLyrics
import com.qinly.music.playback.PlayMode
import com.qinly.music.playback.PlaybackController
import com.qinly.music.playback.ReplayGainResult
import com.qinly.music.playback.SleepTimer
import com.qinly.music.playback.TrackLyrics
import com.qinly.music.i18n.ActionText
import com.qinly.music.ui.HintTone
import com.qinly.music.ui.Hints
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.components.EditSongSheet
import com.qinly.music.ui.components.EqualizerSheet
import com.qinly.music.ui.components.LyricsPane
import com.qinly.music.ui.components.LyricsSearchSheet
import com.qinly.music.ui.components.LyricsWorkbenchSheet
import com.qinly.music.ui.components.PlayerMenuSheet
import com.qinly.music.ui.components.QueueSheet
import com.qinly.music.ui.components.ResizablePlayerPanes
import com.qinly.music.ui.components.TransportBlock
import com.qinly.music.ui.components.invalidateArtwork
import com.qinly.music.ui.components.rememberOwnedTrackIds
import com.qinly.music.ui.theme.ArtworkAura
import com.qinly.music.ui.theme.MotionSpec
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion
import kotlinx.coroutines.launch

/**
 * 全屏播放页。没有底栏，只有下箭头返回。
 * 手机竖屏/横屏下点击「歌名 + 歌手·专辑」信息区或两行歌词预览都可进入全屏歌词页；
 * 平板宽屏下点击左栏标题信息区联动展开/收起右侧完整歌词面板。
 */
@Composable
fun PlayerScreen(
    palette: Palette,
    track: Track?,
    queue: List<Track>,
    currentIndex: Int,
    nextShuffleTitle: String?,
    isPlaying: Boolean,
    positionMs: Long? = null,
    durationMs: Long,
    canSeek: Boolean,
    playbackFailed: Boolean,
    speed: Float,
    mode: PlayMode,
    embeddedLyrics: TrackLyrics?,
    lyricsMetadataReady: Boolean,
    audioSpec: AudioSpec? = null,
    replayGain: ReplayGainResult = ReplayGainResult(),
    isFavorite: Boolean,
    onBack: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onCycleMode: () -> Unit,
    onPlayLyric: (Long) -> Unit,
    onSelectTrack: (String) -> Unit,
    onToggleFavorite: () -> Unit,
    onSetSpeed: (Float) -> Unit,
    onMoveInQueue: (String, Int) -> Boolean,
    onRemoveFromQueue: (String) -> Unit,
    onRequestDownload: (Track) -> Unit = {},
    onCancelDownload: (Track) -> Unit = {},
    onRetryDownload: (Track) -> Unit = {},
) {
    val s = LocalStrings.current
    var showQueue by remember { mutableStateOf(false) }
    val queueListState = rememberLazyListState()
    var showMenu by remember { mutableStateOf(false) }
    var showEqualizer by remember { mutableStateOf(false) }
    val sleepMinutes by SleepTimer.minutes.collectAsState()
    val sleepRemaining by SleepTimer.remainingMs.collectAsState()
    val audioRoute by AudioRouteMonitor.route.collectAsState()
    val eqSettings by AudioEffectsEngine.settings.collectAsState()
    val lyricsVisibility = remember { MutableTransitionState(false) }
    if (track == null) {
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures(onTap = {}) },
            contentAlignment = Alignment.Center,
        ) {
            LaunchedEffect(Unit) {
                showQueue = false
                showMenu = false
                lyricsVisibility.targetState = false
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(s.noCurrentTrack, color = palette.onBackground)
                androidx.compose.material3.TextButton(onClick = onBack) { Text(s.back, color = palette.accent) }
            }
        }
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloads by Downloader.states.collectAsState()
    val ownedIds = rememberOwnedTrackIds(listOf(track), downloads)
    val trackDownloadState = downloads[track.id]
    val trackOwnedLocally = track.source == TrackSource.Local || track.id in ownedIds ||
        trackDownloadState?.phase == Downloader.Phase.Done
    val revision by SongEdits.revision.collectAsState()
    val edit = remember(track, revision) { SongEdits.get(context, track) }
    val display = remember(track, edit) { edit?.applyTo(track) ?: track }
    val subtitle = remember(display.artist, display.album) {
        listOf(display.artist, display.album).filter(String::isNotBlank).joinToString(" · ")
    }
    var editTrack by remember { mutableStateOf<Track?>(null) }
    var showLyricsSearch by remember(track.id) { mutableStateOf(false) }
    var showLyricsWorkbench by remember(track.id) { mutableStateOf(false) }
    val lyricOffsetMs = edit?.lyricOffsetMs ?: 0L
    val wb = s.wbUi
    var wideLyricsExpanded by rememberSaveable(track.id) { mutableStateOf(false) }
    var fileLines by remember(track.id) { mutableStateOf(emptyList<LyricLine>()) }
    var fileChecked by remember(track.id, revision) { mutableStateOf(false) }
    val lyricsDurationMs = if (lyricsMetadataReady) durationMs else 0L
    // 「重新匹配歌曲信息」自增一次：让在线歌词与封面都扔掉缓存重查。
    var rematchTick by remember(track.id) { mutableIntStateOf(0) }
    var consumedRematch by remember(track.id) { mutableIntStateOf(0) }
    var importFailed by remember(track.id) { mutableStateOf(false) }
    LaunchedEffect(track.id, revision) {
        fileLines = Lyrics.loadFile(context, track)
        fileChecked = true
    }
    var pendingLyricsId by rememberSaveable { mutableStateOf<String?>(null) }
    val extra = com.qinly.music.i18n.ExtraStrings.current
    val actions = ActionText.current
    val openOutput: () -> Unit = {
        if (!AudioRouteMonitor.openOutputSwitcher(context)) Hints.show(actions.outputFailed, tone = HintTone.Error)
    }
    val importLyrics = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val requested = pendingLyricsId
        pendingLyricsId = null
        if (uri != null) {
            // 系统文件选择器可能跨过一次切歌或重建，绝不把前一首的歌词写给下一首。
            if (requested != track.id || PlaybackController.state.value.current?.id != requested) {
                Hints.show(extra.wrongTrack)
            } else scope.launch {
                val imported = Lyrics.import(context, track, uri)
                importFailed = imported.isEmpty()
                if (importFailed) Hints.show(s.invalidLyrics, tone = HintTone.Error) else {
                    SongEdits.notifyLyricsChanged()
                    Hints.show(actions.lyricsImported + " · " + track.title)
                }
            }
        }
    }
    val chooseLyrics: () -> Unit = {
        if (pendingLyricsId == null) {
            pendingLyricsId = track.id
            try {
                importLyrics.launch(arrayOf("*/*"))
            } catch (_: android.content.ActivityNotFoundException) {
                pendingLyricsId = null
                importFailed = true
                Hints.show(s.invalidLyrics, tone = HintTone.Error)
            }
        }
    }
    val selectFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                SongEdits.selectLyricsFolder(context, uri)
                importFailed = false
                Hints.show(actions.folderSet)
            } catch (_: SecurityException) {
                Hints.show(actions.folderFailed, tone = HintTone.Error)
            }
        }
    }
    val chooseFolder: () -> Unit = {
        try {
            selectFolder.launch(SongEdits.lyricsFolder(context))
        } catch (_: android.content.ActivityNotFoundException) {
            Hints.show(actions.folderFailed, tone = HintTone.Error)
        }
    }
    val editedLyrics = remember(edit?.lyrics) {
        edit?.lyrics?.takeIf(String::isNotBlank)?.let(Lyrics::fromEmbedded)?.copy(origin = LyricOrigin.ManualEdit)
    }
    val showTranslationPref by remember(context) { AppPrefs.lyricTranslationFlow(context) }.collectAsState()
    val showRomajiPref by remember(context) { AppPrefs.lyricRomajiFlow(context) }.collectAsState()
    val base = remember(editedLyrics, fileLines, embeddedLyrics) {
        editedLyrics ?: when {
            fileLines.isNotEmpty() -> TrackLyrics(fileLines, origin = LyricOrigin.LocalFile)
            !embeddedLyrics?.timed.isNullOrEmpty() -> embeddedLyrics?.copy(origin = LyricOrigin.EmbeddedTag)
            else -> null
        }
    }
    val needs = LyricNeeds(showRomajiPref, showTranslationPref)
    val lookupNeeded = remember(base, needs) { base == null || needs.missing(base.timed) > 0 }
    val reconnect = rememberLyricReconnect(lookupNeeded)
    var resolved by remember(track.id, display, base, lyricsDurationMs, rematchTick) { mutableStateOf<TrackLyrics?>(null) }
    var onlineChecked by remember(track.id, display, base, lyricsDurationMs, rematchTick) { mutableStateOf(false) }
    LaunchedEffect(track.id, display, base, needs, fileChecked, lyricsDurationMs, rematchTick, reconnect) {
        // 快速切歌、换词或关闭分轨会取消旧请求。手动联网只允许本次重查使用。
        val manual = rematchTick != consumedRematch
        consumedRematch = rematchTick
        if (!fileChecked || lyricsDurationMs <= 0 || !lookupNeeded) return@LaunchedEffect
        onlineChecked = false
        OnlineLyrics.match(context, display.copy(durationMs = lyricsDurationMs), manual, base, needs) { result ->
            withContext(Dispatchers.Main.immediate) {
                if (PlaybackController.state.value.current?.id == track.id) resolved = result
            }
        }
        onlineChecked = true
    }
    // 封面 LRU、系统会话缓存与歌词缓存都要清，并给明确反馈。
    val rematch: () -> Unit = {
        val target = display.copy(durationMs = lyricsDurationMs)
        val hasManualLyrics = edit?.lyrics != null
        Hints.show(if (hasManualLyrics) s.rematchManualLyricsKept else s.rematchingInfo)
        scope.launch {
            OnlineLyrics.forget(context, target)
            invalidateArtwork(context, track, edit?.artworkUri)
            rematchTick++
            if (edit?.artworkUri == null && !com.qinly.music.playback.MatchCache.autoArtwork(context)) {
                com.qinly.music.playback.OnlineArtwork.fetchOrLoad(context, target, manual = true)
                com.qinly.music.ui.components.refreshArtwork()
            }
            PlaybackController.refreshMetadata(track.id)
        }
    }
    val originalLyrics = resolved?.takeIf { fileChecked && it.timed.isNotEmpty() }
        ?: base ?: embeddedLyrics ?: resolved
    var simplified by remember(originalLyrics, s) { mutableStateOf<TrackLyrics?>(null) }
    LaunchedEffect(originalLyrics, s) {
        val original = originalLyrics ?: return@LaunchedEffect
        simplified = LyricDisplay.simplified(context, original)
    }
    val lyrics = simplified ?: originalLyrics
    val matchingLyrics = originalLyrics == null && (!fileChecked || lyricsDurationMs > 0 && !onlineChecked)
    val lines = lyrics?.timed.orEmpty()
    val canOpenFullLyrics = lyricsVisibility.isIdle && !lyricsVisibility.targetState
    val openFullLyrics: () -> Unit = {
        // 动画未结束前忽略连点，避免重复触发入场。
        if (lyricsVisibility.isIdle && !lyricsVisibility.targetState) lyricsVisibility.targetState = true
    }

    val reducedMotion = rememberReducedMotion()
    val outputSummary = audioRoute.deviceName ?: when (audioRoute.type) {
        AudioOutputType.Bluetooth -> s.outputBluetooth
        AudioOutputType.WiredHeadset -> s.outputWiredHeadset
        AudioOutputType.UsbAudio -> s.outputUsbAudio
        AudioOutputType.Speaker -> s.outputSpeaker
    }
    val soundSummary = if (eqSettings.enabled) s.eqPresetLabel(eqSettings.preset) else s.off
    // 切歌时保持上一首氛围色直到新封面结算，彻底消除「旧色 → 默认青绿闪一下 → 新色」跳变。
    var resolvedCover by remember { mutableStateOf<Pair<String, Bitmap?>?>(null) }
    var rawAura by remember { mutableStateOf(ArtworkAura.clampForTheme(palette.accent.toArgb(), palette.isDark)) }
    LaunchedEffect(track.id, resolvedCover, palette.isDark, rematchTick, revision) {
        val current = resolvedCover
        rawAura = if (current != null && current.first == track.id) {
            ArtworkAura.extract("${track.id}:$revision:$rematchTick", current.second, palette)
        } else {
            ArtworkAura.clampForTheme(rawAura.toArgb(), palette.isDark)
        }
    }
    val auraColor by animateColorAsState(
        targetValue = rawAura,
        animationSpec = tween(if (reducedMotion) 0 else 620, easing = MotionSpec.GentleEase),
        label = "playerAuraColor",
    )

    Box(Modifier.fillMaxSize().background(palette.background)) {
        // 封面自适应氛围柔光：穿透状态栏、挖孔与手势区铺展，深浅两套均严格钳位防脏灰、不抢正文对比度。
        ArtworkAuraBackdrop(auraColor = auraColor, palette = palette)
        // 背景消费层：只吃落在空白区的点击，不产生看不见的无障碍可点节点。
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures(onTap = {}) }
        )
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val pageWidth = maxWidth
            val pageHeight = maxHeight
            // 通过统一 WindowMetrics 区分平板宽屏、手机横屏（矮宽屏）与手机竖屏。
            val metrics = rememberWindowMetrics(pageWidth, pageHeight)
            val tabletWide = metrics.isTabletPlayer
            val phoneLandscape = !tabletWide && metrics.isPhoneLandscape
            when {
                tabletWide -> {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp),
                    ) {
                        PlayerTopBar(
                            palette = palette,
                            track = track,
                            isFavorite = isFavorite,
                            downloadState = trackDownloadState,
                            ownedLocally = trackOwnedLocally,
                            onBack = onBack,
                            onToggleFavorite = onToggleFavorite,
                            onDownload = { onRequestDownload(track) },
                            onCancelDownload = { onCancelDownload(track) },
                            onRetryDownload = { onRetryDownload(track) },
                            onMore = { showMenu = true },
                        )
                        Spacer(Modifier.height(8.dp))
                        ResizablePlayerPanes(
                            palette = palette,
                            stacked = pageHeight > pageWidth,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            cover = {
                                Column(Modifier.fillMaxSize()) {
                                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                        BreathingPlayerCover(
                                            track = track,
                                            size = minOf(maxWidth, maxHeight, 480.dp),
                                            isPlaying = isPlaying,
                                            palette = palette,
                                            reducedMotion = reducedMotion,
                                            onCollapse = onBack,
                                            onBitmapLoaded = { id, bmp -> if (id == track.id) resolvedCover = id to bmp },
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    TrackTitleLyricsTrigger(
                                        title = display.title,
                                        subtitle = subtitle,
                                        palette = palette,
                                        actionLabel = if (wideLyricsExpanded) s.collapseLyrics else s.lyrics,
                                        enabled = true,
                                        onClick = { wideLyricsExpanded = !wideLyricsExpanded },
                                    )
                                    TransportBlock(
                                        palette, track.id, mode, isPlaying, positionMs, durationMs, canSeek,
                                        playbackFailed, onSeek, onTogglePlay, onNext, onPrevious, onCycleMode,
                                        onOpenQueue = { showQueue = true }, compact = pageHeight < 620.dp || pageHeight > pageWidth,
                                        centerBadge = if (audioSpec?.badgeText() != null || eqSettings.enabled) {
                                            { AudioSpecEqChip(audioSpec, eqSettings.enabled, palette) { showEqualizer = true } }
                                        } else null,
                                        bottomAccessory = if (audioRoute.isExternal) {
                                            { AudioOutputRouteChip(audioRoute, palette) { openOutput() } }
                                        } else null,
                                    )
                                }
                            },
                            lyrics = {
                                key(track.id) {
                                    LyricsPane(
                                        palette = palette,
                                        trackId = track.id,
                                        lines = lines,
                                        plain = lyrics?.plain.orEmpty(),
                                        positionMs = positionMs,
                                        lyricOffsetMs = lyricOffsetMs,
                                        matching = matchingLyrics,
                                        expanded = wideLyricsExpanded,
                                        onExpandedChange = { wideLyricsExpanded = it },
                                        onPlayLine = onPlayLyric,
                                        onImport = chooseLyrics, canSeek = canSeek && durationMs > 0L,
                                        onSelectFolder = { chooseFolder() },
                                        importFailed = importFailed,
                                        onOpenWorkbench = { showLyricsWorkbench = true },
                                    )
                                }
                            },
                        )
                    }
                }
                phoneLandscape -> {
                    // 手机横屏（约 890×400dp）：左满高封面、右信息+歌词入口+紧凑播控，避免 6 层纵堆压扁封面。
                    Row(
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BoxWithConstraints(
                            Modifier.weight(0.95f).fillMaxHeight(),
                            contentAlignment = Alignment.Center,
                        ) {
                            BreathingPlayerCover(
                                track = track,
                                size = minOf(maxWidth, maxHeight),
                                isPlaying = isPlaying,
                                palette = palette,
                                reducedMotion = reducedMotion,
                                onCollapse = onBack,
                                onBitmapLoaded = { id, bmp -> if (id == track.id) resolvedCover = id to bmp },
                            )
                        }
                        Spacer(Modifier.width(20.dp))
                        Column(Modifier.weight(1.15f).fillMaxHeight()) {
                            PlayerTopBar(
                            palette = palette,
                            track = track,
                            isFavorite = isFavorite,
                            downloadState = trackDownloadState,
                            ownedLocally = trackOwnedLocally,
                            onBack = onBack,
                            onToggleFavorite = onToggleFavorite,
                            onDownload = { onRequestDownload(track) },
                            onCancelDownload = { onCancelDownload(track) },
                            onRetryDownload = { onRetryDownload(track) },
                            onMore = { showMenu = true },
                        )
                            Column(
                                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                                verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                            ) {
                                TrackTitleLyricsTrigger(
                                    title = display.title,
                                    subtitle = subtitle,
                                    palette = palette,
                                    actionLabel = s.lyrics,
                                    enabled = canOpenFullLyrics,
                                    onClick = openFullLyrics,
                                ) { ink ->
                                    if (pageHeight >= 350.dp) {
                                        Spacer(Modifier.height(4.dp))
                                        LyricsPreviewBlock(
                                            palette = ink,
                                            trackId = track.id,
                                            lines = lines,
                                            plain = lyrics?.plain,
                                            positionMs = positionMs,
                                            lyricOffsetMs = lyricOffsetMs,
                                            matchingLyrics = matchingLyrics,
                                            maxRows = 1,
                                        )
                                    }
                                }
                            }
                            TransportBlock(
                                palette = palette, trackId = track.id, mode = mode, isPlaying = isPlaying,
                                positionMs = positionMs, durationMs = durationMs, canSeek = canSeek,
                                playbackFailed = playbackFailed, onSeek = onSeek, onTogglePlay = onTogglePlay,
                                onNext = onNext, onPrevious = onPrevious, onCycleMode = onCycleMode,
                                onOpenQueue = { showQueue = true }, compact = true,
                                centerBadge = if (pageHeight >= 350.dp && (audioSpec?.badgeText() != null || eqSettings.enabled)) {
                                    { AudioSpecEqChip(audioSpec, eqSettings.enabled, palette) { showEqualizer = true } }
                                } else null,
                            )
                        }
                    }
                }
                else -> {
                    Column(Modifier.fillMaxSize()) {
                        // 上部随标题/专辑变高时只从封面扣高度，底部播控纵坐标保持固定。
                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .clipToBounds()
                                .padding(horizontal = 24.dp)
                        ) {
                            PlayerTopBar(
                            palette = palette,
                            track = track,
                            isFavorite = isFavorite,
                            downloadState = trackDownloadState,
                            ownedLocally = trackOwnedLocally,
                            onBack = onBack,
                            onToggleFavorite = onToggleFavorite,
                            onDownload = { onRequestDownload(track) },
                            onCancelDownload = { onCancelDownload(track) },
                            onRetryDownload = { onRetryDownload(track) },
                            onMore = { showMenu = true },
                        )
                            Spacer(Modifier.height(12.dp))
                            BoxWithConstraints(
                                Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                BreathingPlayerCover(
                                    track = track,
                                    size = minOf(maxWidth, maxHeight),
                                    isPlaying = isPlaying,
                                    palette = palette,
                                    reducedMotion = reducedMotion,
                                    onCollapse = onBack,
                                    onBitmapLoaded = { id, bmp -> if (id == track.id) resolvedCover = id to bmp },
                                )
                            }
                            Spacer(Modifier.height(20.dp))
                            // 歌名 + 歌手·专辑与两行歌词预览严格左对齐连成整体，点任意位置直达全屏歌词。
                            TrackTitleLyricsTrigger(
                                title = display.title,
                                subtitle = subtitle,
                                palette = palette,
                                actionLabel = s.lyrics,
                                enabled = canOpenFullLyrics,
                                onClick = openFullLyrics,
                            ) { ink ->
                                Spacer(Modifier.height(6.dp))
                                LyricsPreviewBlock(
                                    palette = ink,
                                    trackId = track.id,
                                    lines = lines,
                                    plain = lyrics?.plain,
                                    positionMs = positionMs,
                                    lyricOffsetMs = lyricOffsetMs,
                                    matchingLyrics = matchingLyrics,
                                )
                            }
                        }
                        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                            TransportBlock(
                                palette = palette, trackId = track.id, mode = mode, isPlaying = isPlaying,
                                positionMs = positionMs, durationMs = durationMs, canSeek = canSeek,
                                playbackFailed = playbackFailed, onSeek = onSeek, onTogglePlay = onTogglePlay,
                                onNext = onNext, onPrevious = onPrevious, onCycleMode = onCycleMode,
                                onOpenQueue = { showQueue = true },
                                centerBadge = if (audioSpec?.badgeText() != null || eqSettings.enabled) {
                                    { AudioSpecEqChip(audioSpec, eqSettings.enabled, palette) { showEqualizer = true } }
                                } else null,
                                bottomAccessory = if (audioRoute.isExternal) {
                                    { AudioOutputRouteChip(audioRoute, palette) { openOutput() } }
                                } else null,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showMenu) {
        PlayerMenuSheet(
            palette = palette,
            speed = speed,
            sleepMinutes = sleepMinutes,
            sleepRemainingMs = sleepRemaining,
            onSelectSpeed = { onSetSpeed(it); showMenu = false },
            onSelectSleep = { minutes ->
                if (minutes == 0) SleepTimer.cancel() else SleepTimer.start(minutes)
            },
            soundSummary = soundSummary,
            outputSummary = outputSummary,
            onOpenSoundEffects = { showMenu = false; showEqualizer = true },
            onOpenAudioOutput = { showMenu = false; openOutput() },
            onDownloadTrack = if (track.source != TrackSource.Local && !trackOwnedLocally) ({
                showMenu = false
                onRequestDownload(track)
            }) else null,
            onEditSong = { showMenu = false; editTrack = track },
            onSearchLyrics = { showMenu = false; showLyricsSearch = true },
            onRematch = { showMenu = false; rematch() },
            onChooseLyricsFolder = {
                showMenu = false
                chooseFolder()
            },
            onDismiss = { showMenu = false },
        )
    }

    if (showEqualizer) {
        EqualizerSheet(
            palette = palette,
            replayGain = replayGain,
            onDismiss = { showEqualizer = false },
        )
    }

    if (showLyricsSearch) {
        LyricsSearchSheet(display, palette, appliedLyrics = edit?.lyrics, onUseLyrics = { selectedLyrics ->
            SongEdits.saveLyrics(context, track, selectedLyrics)
            Hints.show(actions.lyricsChosen + " · " + track.title)
            showLyricsSearch = false
        }, onDismiss = { showLyricsSearch = false })
    }

    editTrack?.let { selected ->
        val selectedEdit = remember(selected, revision) { SongEdits.get(context, selected) }
        val existingLyrics = remember(selected, lyrics) {
            if (selected.id != track.id) "" else lyrics?.let { data ->
                if (data.timed.isEmpty()) data.plain.joinToString("\n") else Lyrics.formatTimedLrc(data.timed)
            }.orEmpty()
        }
        EditSongSheet(selected, selectedEdit, existingLyrics, palette, onSave = { changed ->
            val oldArtwork = selectedEdit?.artworkUri
            SongEdits.save(context, selected, changed)
            scope.launch {
                invalidateArtwork(context, selected, oldArtwork ?: changed.artworkUri)
                if (changed.artworkUri != null && changed.artworkUri != oldArtwork) {
                    invalidateArtwork(context, selected, changed.artworkUri)
                }
                PlaybackController.refreshMetadata(selected.id)
            }
            editTrack = null
        }, onDismiss = { editTrack = null })
    }

    val lyricsOpen = lyricsVisibility.targetState
    // 全屏歌词页打开时自动隐藏桌面悬浮词条，关闭或销毁播放页后立即恢复，避免同屏双份歌词且挡歌名。
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lyricsOpen, lifecycle) {
        fun syncVisibility() {
            DesktopLyricsOverlay.setFullLyricsVisible(lyricsOpen && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        }
        val observer = LifecycleEventObserver { _, _ -> syncVisibility() }
        lifecycle.addObserver(observer)
        syncVisibility()
        onDispose {
            lifecycle.removeObserver(observer)
            DesktopLyricsOverlay.setFullLyricsVisible(false)
        }
    }
    AnimatedVisibility(
        visibleState = lyricsVisibility,
        modifier = Modifier.clipToBounds(),
        enter = slideInVertically(tween(300)) { it },
        exit = slideOutVertically(tween(280)) { it },
    ) {
        BackHandler { lyricsVisibility.targetState = false }
        key(track.id) {
            Box(Modifier.fillMaxSize().shadow(if (lyricsVisibility.isIdle) 0.dp else 12.dp, clip = false)) {
                LyricsView(
                    palette = palette,
                    auraColor = auraColor,
                    track = display,
                    lyrics = lyrics,
                    positionMs = positionMs,
                    lyricOffsetMs = lyricOffsetMs,
                    isPlaying = isPlaying,
                    onBack = { lyricsVisibility.targetState = false },
                    onTogglePlay = onTogglePlay,
                    onNext = onNext,
                    onPrevious = onPrevious,
                    onPlayLine = onPlayLyric,
                    onImport = chooseLyrics, canSeek = canSeek && durationMs > 0L,
                    onSelectFolder = { chooseFolder() },
                    importFailed = importFailed,
                    matching = matchingLyrics,
                    onOpenWorkbench = { showLyricsWorkbench = true },
                )
            }
        }
    }
    if (!lyricsOpen && !lyricsVisibility.isIdle) {
        // 快速连点收起中的歌词只关闭这一层，不会穿透到播控或重新打开歌词。
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = {}) })
    }

    if (showLyricsWorkbench) {
        LyricsWorkbenchSheet(
            palette = palette,
            origin = lyrics?.origin ?: LyricOrigin.Unknown,
            hasAnyLyrics = lines.isNotEmpty() || !lyrics?.plain.isNullOrEmpty(),
            hasTimedLyrics = lines.isNotEmpty(),
            hasRomaji = Lyrics.hasRomaji(lines),
            hasTranslation = Lyrics.hasTranslation(lines),
            offsetMs = lyricOffsetMs,
            onStepOffset = { delta ->
                val next = LyricScrollPolicy.stepOffset(lyricOffsetMs, delta)
                SongEdits.setLyricOffsetMs(context, track, next)
                Hints.show(wb.lyricOffsetUpdated(LyricScrollPolicy.formatOffsetSeconds(next)))
            },
            onResetOffset = {
                SongEdits.setLyricOffsetMs(context, track, 0L)
                Hints.show(wb.lyricOffsetUpdated(LyricScrollPolicy.formatOffsetSeconds(0L)))
            },
            onSearchLyrics = { showLyricsSearch = true },
            onImportLyrics = chooseLyrics,
            onRematch = rematch,
            onDismiss = { showLyricsWorkbench = false },
        )
    }

    if (showQueue) {
        QueueSheet(
            palette = palette,
            queue = queue,
            currentIndex = currentIndex,
            isShuffled = mode == PlayMode.Shuffle,
            nextShuffleTitle = nextShuffleTitle,
            listState = queueListState,
            isPlaying = isPlaying,
            // 选歌后不关闭弹层：用户通常要在队列里连挑几首
            onSelect = onSelectTrack,
            onMove = onMoveInQueue,
            onRemove = onRemoveFromQueue,
            onDismiss = { showQueue = false },
        )
    }
}
