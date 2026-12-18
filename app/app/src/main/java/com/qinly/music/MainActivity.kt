package com.qinly.music

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.SongEdits
import com.qinly.music.data.Track
import com.qinly.music.i18n.AppLanguage
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.downloadCenter
import com.qinly.music.i18n.sourceManage
import com.qinly.music.playback.AudioOutputType
import com.qinly.music.playback.AudioRouteEvent
import com.qinly.music.playback.AudioRouteMonitor
import com.qinly.music.playback.DesktopLyricsOverlay
import com.qinly.music.playback.DownloadService
import com.qinly.music.playback.Downloader
import com.qinly.music.playback.PlayMode
import com.qinly.music.playback.PlaybackController
import com.qinly.music.playback.PlaybackService
import com.qinly.music.ui.FavoriteFeedback
import com.qinly.music.ui.HintAction
import com.qinly.music.ui.HintTone
import com.qinly.music.ui.Hints
import com.qinly.music.ui.LocalAudioCatalog
import com.qinly.music.ui.components.LaunchSplashOverlay
import com.qinly.music.ui.rememberAudioCatalog
import com.qinly.music.ui.screens.SearchSession
import com.qinly.music.ui.screens.USER_AGREEMENT_ACCEPTED_VERSION
import com.qinly.music.ui.screens.USER_AGREEMENT_VERSION
import com.qinly.music.ui.screens.UserAgreementDialog
import com.qinly.music.ui.theme.DarkPalette
import com.qinly.music.ui.theme.LightPalette
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.QinlyTheme
import com.qinly.music.ui.theme.ThemeMode
import com.qinly.music.ui.theme.rememberAnimatedPalette
import androidx.compose.runtime.rememberCoroutineScope
import com.qinly.music.i18n.ExtraStrings
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val mediaControllerBinding = lazy {
        MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java)))
            .buildAsync()
    }
    private val mediaController by mediaControllerBinding
    private var openDownloadsSignal by mutableStateOf(0)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(DownloadService.EXTRA_OPEN_DOWNLOADS, false)) {
            intent.removeExtra(DownloadService.EXTRA_OPEN_DOWNLOADS)
            openDownloadsSignal += 1
        }
    }

    override fun onStop() {
        if (mediaControllerBinding.isInitialized()) PlaybackController.persist()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.getBooleanExtra(DownloadService.EXTRA_OPEN_DOWNLOADS, false) == true) {
            intent.removeExtra(DownloadService.EXTRA_OPEN_DOWNLOADS)
            openDownloadsSignal += 1
        }
        Downloader.cleanupStalePartsAsync(applicationContext)
        com.qinly.music.playback.MatchCache.migrateLegacyAsync(applicationContext)
        val prefs = AppPrefs.unifiedPrefs(this)
        val initialAgreementAccepted =
            prefs.getInt(USER_AGREEMENT_ACCEPTED_VERSION, 0) == USER_AGREEMENT_VERSION
        if (initialAgreementAccepted) mediaController
        val mode = ThemeMode.read(prefs)
        val systemDark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        val dark = mode.isDark(systemDark)
        val palette = paletteFor(dark)
        window.setBackgroundDrawable(ColorDrawable(palette.background.toArgb()))
        val barStyle = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        // Android 10–16 全屏沉浸：去除手势导航栏默认半透明对比遮罩，并穿透横屏挖孔安全区。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && Build.VERSION.SDK_INT < 35) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        applyPreferredHighRefreshRate()
        val updateSystemBars: (Boolean) -> Unit = { isDark ->
            window.setBackgroundDrawable(ColorDrawable(paletteFor(isDark).background.toArgb()))
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !isDark
                isAppearanceLightNavigationBars = !isDark
            }
        }
        setContent {
            var accepted by remember { mutableStateOf(initialAgreementAccepted) }
            if (accepted) {
                QinlyApp(updateSystemBars, openDownloadsSignal)
            } else {
                val gatePalette = paletteFor(mode.isDark(isSystemInDarkTheme()))
                val lang = prefs.getString("lang", "zh") ?: "zh"
                SideEffect { updateSystemBars(gatePalette.isDark) }
                CompositionLocalProvider(LocalStrings provides AppLanguage.stringsFor(lang)) {
                    ThemedViewport(gatePalette) {
                        UserAgreementDialog(gatePalette, lang, onDismiss = { finish() }, onConfirm = {
                            val saved = withContext(Dispatchers.IO) {
                                prefs.edit().putInt(USER_AGREEMENT_ACCEPTED_VERSION, USER_AGREEMENT_VERSION).commit()
                            }
                            if (saved) {
                                mediaController
                                accepted = true
                            }
                            saved
                        })
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        if (mediaControllerBinding.isInitialized()) MediaController.releaseFuture(mediaController)
        super.onDestroy()
    }

    /**
     * 声明同分辨率最高刷新率模式（如 120Hz），避免国产 ROM 将第三方播放器默认降频到 60Hz；
     * 配合进度流解耦后静止无全屏重绘，仍由系统 LTPO 自动降频省电。
     */
    @Suppress("DEPRECATION")
    private fun applyPreferredHighRefreshRate() {
        runCatching {
            val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else windowManager.defaultDisplay
            val currentMode = activeDisplay?.mode ?: return
            val bestMode = activeDisplay.supportedModes
                .filter { it.physicalWidth == currentMode.physicalWidth && it.physicalHeight == currentMode.physicalHeight }
                .maxByOrNull { it.refreshRate }
                ?: return
            if (bestMode.refreshRate <= 60.5f) return
            window.attributes = window.attributes.apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    preferredDisplayModeId = bestMode.modeId
                } else {
                    preferredRefreshRate = bestMode.refreshRate
                }
            }
        }
    }
}

private fun paletteFor(dark: Boolean) = if (dark) DarkPalette else LightPalette

@Composable
fun QinlyApp(onSystemBarsTheme: (Boolean) -> Unit, openDownloadsSignal: Int = 0) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val prefs = remember(context) { AppPrefs.unifiedPrefs(context) }
    var lang by remember { mutableStateOf(prefs.getString("lang", "zh") ?: "zh") }
    var themeMode by remember { mutableStateOf(ThemeMode.read(prefs)) }
    val systemDark = isSystemInDarkTheme()
    val dark = themeMode.isDark(systemDark)
    // 返回栈：底栏（本地/搜索/我的）是同级，切换时清栈；详情、播放、设置是 push
    val backStack = rememberSaveable(saver = routeStackSaver) { mutableStateListOf<Route>(Route.Local) }
    val route = backStack.last()
    val rootRoute = backStack.first()
    var navMotion by remember { mutableStateOf(NavMotion.Tab) }
    fun navigate(target: Route) {
        // 连点当前底栏时保留本页实例、滚动和选择。
        if (backStack.last() == target) return
        when (target) {
            Route.Local, Route.Search, Route.Library -> {
                navMotion = NavMotion.Tab
                backStack.clear()
            }
            else -> navMotion = NavMotion.Push
        }
        backStack.add(target)
    }
    LaunchedEffect(openDownloadsSignal) {
        if (openDownloadsSignal > 0) navigate(Route.Downloads)
    }
    val settingsScroll = rememberScrollState()
    val favorites by remember(context) { AppPrefs.favoritesFlow(context) }.collectAsState()

    val langState = rememberUpdatedState(lang)
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        if (!com.qinly.music.playback.LocalTagWriter.recoverPending(context)) {
            Hints.show(ExtraStrings.forContext(context).tagsRecoveryPending, tone = HintTone.Error)
        }
    }
    LaunchedEffect(Unit) {
        AudioRouteMonitor.events.collect { event ->
            val s = AppLanguage.stringsFor(langState.value)
            if (event is AudioRouteEvent.ExternalDisconnected) {
                val deviceLabel = event.route.deviceName ?: when (event.route.type) {
                    AudioOutputType.Bluetooth -> s.outputBluetooth
                    AudioOutputType.WiredHeadset -> s.outputWiredHeadset
                    AudioOutputType.UsbAudio -> s.outputUsbAudio
                    AudioOutputType.Speaker -> s.outputSpeaker
                }
                Hints.show(s.outputDisconnectedPaused(deviceLabel))
            }
        }
    }
    fun withTrackTitle(label: String, track: Track): String {
        val title = SongEdits.get(context, track)?.title ?: track.title
        return if (title.isBlank()) label else "$label · $title"
    }
    LaunchedEffect(Unit) {
        Downloader.events.collect { event ->
            val s = AppLanguage.stringsFor(langState.value)
            when (event) {
                is Downloader.Event.Done -> Hints.show(
                    message = withTrackTitle(s.downloadDone, event.track),
                    actions = listOf(HintAction(s.viewLocal) { navigate(Route.Local) }),
                )
                is Downloader.Event.Failed -> Hints.show(
                    message = withTrackTitle(s.downloadCenter.errorLabel(event.message), event.track),
                    tone = HintTone.Error,
                    actions = listOf(
                        HintAction(s.retry) {
                            SearchSession.DownloadRequest(
                                listOf(event.track), event.downloadFrom, event.quality, retry = true,
                            ).enqueue(context) { navigate(Route.Downloads) }
                        },
                    ),
                )
            }
        }
    }
    val pendingFavorites = remember { mutableSetOf<String>() }
    fun changeFavorite(track: Track, next: Boolean) {
        // 快速连点同一首仅接收一次。撤销恢复明确的旧状态，不能反转后来的操作。
        if (!pendingFavorites.add(track.id)) return
        scope.launch {
            try {
                val saved = AppPrefs.setFavorite(context, track, next)
                val s = AppLanguage.stringsFor(langState.value)
                // 提示胶囊的 liveRegion 统一播报结果，避免 TalkBack 重复朗读。
                if (!saved) {
                    Hints.show(withTrackTitle(s.favoriteFailed, track), tone = HintTone.Error,
                        actions = listOf(HintAction(s.retry) { changeFavorite(track, next) }))
                    return@launch
                }
                val message = if (next) s.favoriteAddedTo(s.favorites) else s.favoriteRemoved
                Hints.show(withTrackTitle(message, track), actions = listOf(
                    HintAction(s.undo) { changeFavorite(track, !next) },
                    HintAction(s.viewFavorites) {
                        if (backStack.lastOrNull() == Route.Player && backStack.size > 1) {
                            backStack.removeAt(backStack.lastIndex)
                        }
                        navigate(Route.Favorites)
                    },
                ))
            } finally {
                pendingFavorites.remove(track.id)
            }
        }
    }
    fun toggleFavorite(track: Track) {
        if (FavoriteFeedback.allow(track.id)) changeFavorite(track, !AppPrefs.isFavorite(context, track.id))
    }
    val playback by PlaybackController.state.collectAsStateWithLifecycle()
    val requestPlaybackNotifications = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {}
    LaunchedEffect(playback.isPlaying) {
        // Android 13+ 缺少通知权限会导致媒体通知、锁屏卡片与厂商灵动岛/原子岛全部隐身；仅在首次播放时申请一次。
        if (playback.isPlaying && Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !prefs.getBoolean("asked_playback_notifications", false)
        ) {
            prefs.edit().putBoolean("asked_playback_notifications", true).apply()
            requestPlaybackNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    LaunchedEffect(playback.current?.id, playback.error) {
        if (playback.error != null && backStack.last() != Route.Player) {
            val s = AppLanguage.stringsFor(langState.value)
            val isNoPlayUrl = playback.error == "NO_PLAY_URL"
            if (isNoPlayUrl) {
                Hints.show(
                    s.sourceManage.needResolverHint,
                    tone = HintTone.Error,
                    actions = listOf(HintAction(s.sourceManage.openSourceManager) { navigate(Route.MusicSources) }),
                )
            } else {
                Hints.show(
                    s.playbackFailed,
                    tone = HintTone.Error,
                    actions = listOf(HintAction(s.retry) { PlaybackController.resume() }),
                )
            }
        }
    }

    // 与页面在同一次主题提交中更新系统栏，不等待滚动、播放进度或分组动画。
    DisposableEffect(dark) {
        onSystemBarsTheme(dark)
        onDispose { }
    }
    DisposableEffect(lifecycle) {
        var counted = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        if (counted) DesktopLyricsOverlay.onActivityStarted()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (!counted) {
                    counted = true
                    DesktopLyricsOverlay.onActivityStarted()
                }
                Lifecycle.Event.ON_RESUME -> DesktopLyricsOverlay.refreshPermissionState(context)
                Lifecycle.Event.ON_STOP -> if (counted) {
                    counted = false
                    DesktopLyricsOverlay.onActivityStopped()
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (counted) DesktopLyricsOverlay.onActivityStopped()
        }
    }
    fun back() {
        if (backStack.size > 1) {
            navMotion = NavMotion.Pop
            backStack.removeAt(backStack.lastIndex)
        }
    }
    BackHandler(enabled = backStack.size > 1, onBack = ::back)

    val palette = rememberAnimatedPalette(paletteFor(dark))
    val resolvedStrings = AppLanguage.stringsFor(lang)
    // 冷启动仅播一次品牌声波揭幕动画，横竖屏旋转/切主题/切语言绝不重复触发。
    var splashDone by rememberSaveable { mutableStateOf(false) }
    CompositionLocalProvider(
        LocalStrings provides resolvedStrings,
        LocalAudioCatalog provides rememberAudioCatalog(),
    ) {
        ThemedViewport(palette) {
            AppShell(
                underPlayer = backStack.lastOrNull { it != Route.Player } ?: rootRoute,
                palette = palette,
                route = route,
                rootRoute = rootRoute,
                lang = lang,
                onNavigate = ::navigate,
                onSelectLang = { code ->
                    lang = code
                    prefs.edit().putString("lang", code).apply()
                },
                themeMode = themeMode,
                playback = playback,
                onPlay = { track, queue -> PlaybackController.play(track, queue) },
                onShuffle = { queue ->
                    if (queue.isNotEmpty()) {
                        PlaybackController.playShuffled(queue)
                        Hints.show("${resolvedStrings.shuffle} · ${resolvedStrings.songCount(queue.size)}")
                    }
                },
                onTogglePlay = { PlaybackController.toggle() },
                onCycleMode = {
                    val mode = PlaybackController.cycleMode()
                    val strings = AppLanguage.stringsFor(lang)
                    val label = when (mode) {
                        PlayMode.Sequential -> strings.sequential
                        PlayMode.RepeatOne -> strings.repeatOne
                        PlayMode.Shuffle -> strings.shuffle
                    }
                    Hints.show(label)
                },
                onPlayLyric = PlaybackController::playFrom,
                onNext = { PlaybackController.next() },
                onPrevious = { PlaybackController.previous() },
                onSeek = { ms -> PlaybackController.seekTo(ms) },
                onSelectTrack = { id -> PlaybackController.playAt(id) },
                onSetSpeed = { value ->
                    val previous = PlaybackController.state.value.speed
                    PlaybackController.setSpeed(value)
                    if (previous != value && PlaybackController.state.value.speed == value) {
                        Hints.show("${resolvedStrings.playbackSpeed} · ${value}x")
                    }
                },
                onMoveInQueue = PlaybackController::move,
                onRemoveFromQueue = { id ->
                    PlaybackController.removeById(id)?.let { undo ->
                        Hints.show(ExtraStrings.forContext(context).removedFromQueue,
                            actions = listOf(HintAction(resolvedStrings.undo, undo)))
                    }
                },
                favorites = favorites,
                onToggleFavorite = ::toggleFavorite,
                navMotion = navMotion,
                onBack = ::back,
                onSelectTheme = { target ->
                    // 快速重选只提交最后选中的模式，页面和系统栏都从同一个 dark 取值。
                    if (target != themeMode) {
                        themeMode = target
                        ThemeMode.save(prefs, target)
                    }
                },
                settingsScroll = settingsScroll,
            )
            if (!splashDone) {
                LaunchSplashOverlay(palette = palette, onFinished = { splashDone = true })
            }
        }
    }
}

/**
 * 全屏底色容器：不直接裁切系统栏，让底色、导航栏与播放页氛围光晕真正穿透状态栏、手势区与横屏挖孔，
 * 各交互区按 WindowInsets 精确避让。
 */
@Composable
private fun ThemedViewport(palette: Palette, content: @Composable () -> Unit) {
    QinlyTheme(palette) {
        Box(Modifier.fillMaxSize().background(palette.background)) {
            content()
        }
    }
}
