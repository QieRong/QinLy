package com.qinly.music.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.qinly.music.MainActivity
import com.qinly.music.R
import com.qinly.music.data.AppPrefs
import com.qinly.music.i18n.AppLanguage
import com.qinly.music.qinlyContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private lateinit var session: MediaSession
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile private var lyricTickerOverlay: String? = null
    private val metadataListeners = mutableSetOf<Player.Listener>()
    private var lyricsTracker: BackgroundLyricsTracker? = null
    private var listeningTracker: ListeningSessionTracker? = null
    private val listeningEvents = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) listeningTracker?.finishPass()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) listeningTracker?.finishPass()
        }
    }
    private val favoriteCommands = Mutex()
    private val languageListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "lang") session.setCustomLayout(buildCustomButtons())
    }

    override fun onCreate() {
        super.onCreate()
        // 先初始化播放器与 MediaSession，再恢复上次队列，确保首帧元数据完整送达系统会话。
        val player = PlaybackController.init(this)
        val sessionPlayer = object : ForwardingPlayer(player) {
            override fun addListener(listener: Player.Listener) {
                super.addListener(listener)
                metadataListeners.add(listener)
            }

            override fun removeListener(listener: Player.Listener) {
                super.removeListener(listener)
                metadataListeners.remove(listener)
            }

            override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT)
                .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .remove(Player.COMMAND_SET_REPEAT_MODE)
                .remove(Player.COMMAND_SET_SHUFFLE_MODE)
                .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                .build()

            override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)
            override fun seekToNext() = PlaybackController.next()
            override fun seekToNextMediaItem() = PlaybackController.next()
            override fun seekToPrevious() = PlaybackController.previous()
            override fun seekToPreviousMediaItem() = PlaybackController.previous()
            override fun seekTo(positionMs: Long) = PlaybackController.seekTo(positionMs)
            override fun play() = PlaybackController.resume()
            override fun pause() = PlaybackController.pause()

            /**
             * 可选锁屏 / 灵动岛（原子岛/超级岛）/ 蓝牙 AVRCP 单行歌词叠加：
             * 同时写入 subtitle 与 artist，兼顾各厂商实时活动与车机读取字段，
             * 暂停或关闭开关后立即复原原始艺人信息，0 断流且不重刷高清封面。
             */
            override fun getMediaMetadata(): MediaMetadata {
                val base = super.getMediaMetadata()
                val line = lyricTickerOverlay ?: return base
                return base.buildUpon()
                    .setSubtitle(line)
                    .setArtist(line)
                    .build()
            }
        }
        val activity = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, sessionPlayer)
            .setSessionActivity(activity)
            .setBitmapLoader(CacheBitmapLoader(SessionBitmapLoader(this)))
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                ): MediaSession.ConnectionResult {
                    val base = super.onConnect(session, controller)
                    val sessionCommands = base.availableSessionCommands.buildUpon()
                        .add(CMD_TOGGLE_FAVORITE)
                        .add(CMD_CYCLE_MODE)
                        .build()
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(sessionCommands)
                        .setAvailablePlayerCommands(base.availablePlayerCommands)
                        .setCustomLayout(buildCustomButtons())
                        .build()
                }

                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle,
                ): ListenableFuture<SessionResult> {
                    when (customCommand.customAction) {
                        ACTION_TOGGLE_FAVORITE -> {
                            val track = PlaybackController.state.value.current
                                ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_INVALID_STATE))
                            val result = SettableFuture.create<SessionResult>()
                            // 快速点击系统收藏时串行读取最新状态，写入完成后才回报结果，始终绑定点击时的曲目。
                            serviceScope.launch {
                                val saved = favoriteCommands.withLock {
                                    val ctx = this@PlaybackService
                                    AppPrefs.setFavorite(ctx, track, !AppPrefs.isFavorite(ctx, track.id))
                                }
                                result.set(SessionResult(if (saved) SessionResult.RESULT_SUCCESS else SessionError.ERROR_IO))
                            }.invokeOnCompletion { error ->
                                if (error != null) result.cancel(false)
                            }
                            return result
                        }
                        ACTION_CYCLE_MODE -> {
                            PlaybackController.cycleMode()
                        }
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            })
            .build()

        // 只在按钮的可用性、收藏态、模式或语言改变时同步，播放进度无需重新提交系统布局。
        AppPrefs.unifiedPrefs(this).registerOnSharedPreferenceChangeListener(languageListener)
        serviceScope.launch {
            combine(
                PlaybackController.state.map { it.current?.id to it.mode }.distinctUntilChanged(),
                AppPrefs.favoritesFlow(this@PlaybackService),
            ) { (id, mode), favs ->
                Triple(id != null, id in favs, mode)
            }.distinctUntilChanged().collect {
                session.setCustomLayout(buildCustomButtons())
            }
        }

        // 启动独立后台歌词追踪器、本机听歌统计追踪器与桌面单行歌词悬浮窗，确保退至桌面/锁屏仍持续实时更新。
        val tracker = BackgroundLyricsTracker(this, serviceScope).also {
            lyricsTracker = it
            it.start()
        }
        listeningTracker = qinlyContainer().listeningSessionTracker.also {
            it.start(serviceScope, PlaybackController.state, PlaybackController.position)
        }
        session.player.addListener(listeningEvents)
        DesktopLyricsOverlay.attach(this)

        serviceScope.launch {
            tracker.currentOriginalLine.collect { line ->
                PlaybackController.updateSystemLyric(line)
            }
        }

        serviceScope.launch {
            combine(
                AppPrefs.desktopLyricsFlow(this@PlaybackService),
                PlaybackController.state.map { it.isPlaying }.distinctUntilChanged(),
                tracker.currentOriginalLine,
            ) { enabled, playing, line ->
                Triple(enabled, playing, line.takeIf { enabled && playing })
            }.distinctUntilChanged().collect { (enabled, playing, line) ->
                DesktopLyricsOverlay.updateState(enabled, playing, line)
            }
        }

        serviceScope.launch {
            AppPrefs.desktopLyricColorFlow(this@PlaybackService).collect { color ->
                DesktopLyricsOverlay.updateColor(color)
            }
        }

        // 按独立开关分别决定是否向系统媒体卡片与蓝牙 AVRCP 推送单行歌词。
        serviceScope.launch {
            combine(
                AppPrefs.lockScreenLyricsFlow(this@PlaybackService),
                AppPrefs.bluetoothLyricsFlow(this@PlaybackService),
                AudioRouteMonitor.route,
                PlaybackController.systemLyricLine,
            ) { lockOn, btOn, route, line ->
                BackgroundLyricsTracker.resolveSystemMetadataLyric(
                    lockScreenEnabled = lockOn,
                    bluetoothEnabled = btOn,
                    isBluetoothRoute = route.type == AudioOutputType.Bluetooth,
                    lyricLine = line,
                )
            }.collect { nextLine ->
                if (lyricTickerOverlay != nextLine) {
                    lyricTickerOverlay = nextLine
                    val updated = sessionPlayer.mediaMetadata
                    metadataListeners.toList().forEach { it.onMediaMetadataChanged(updated) }
                }
            }
        }

        PlaybackController.restoreIfNeeded()
    }

    private fun buildCustomButtons(): List<CommandButton> {
        val s = AppLanguage.stringsFor(AppPrefs.lang(this))
        val state = PlaybackController.state.value
        val currentId = state.current?.id
        val isFav = currentId != null && AppPrefs.isFavorite(this, currentId)
        val favoriteButton = CommandButton.Builder()
            .setSessionCommand(CMD_TOGGLE_FAVORITE)
            .setIconResId(if (isFav) R.drawable.ic_media_heart_filled else R.drawable.ic_media_heart)
            .setDisplayName(if (isFav) s.unfavorite else s.favorite)
            .setEnabled(currentId != null)
            .build()
        val (modeIcon, modeLabel) = when (state.mode) {
            PlayMode.Sequential -> R.drawable.ic_media_repeat to s.sequential
            PlayMode.RepeatOne -> R.drawable.ic_media_repeat_1 to s.repeatOne
            PlayMode.Shuffle -> R.drawable.ic_media_shuffle to s.shuffle
        }
        val modeButton = CommandButton.Builder()
            .setSessionCommand(CMD_CYCLE_MODE)
            .setIconResId(modeIcon)
            .setDisplayName(modeLabel)
            .setEnabled(true)
            .build()
        return listOf(favoriteButton, modeButton)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        PlaybackController.persist()
        if (!session.player.playWhenReady) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (AppPrefs.lang(this) == "system") session.setCustomLayout(buildCustomButtons())
        DesktopLyricsOverlay.onConfigurationChanged()
    }

    override fun onDestroy() {
        AppPrefs.unifiedPrefs(this).unregisterOnSharedPreferenceChangeListener(languageListener)
        lyricsTracker?.stop()
        lyricsTracker = null
        session.player.removeListener(listeningEvents)
        listeningTracker?.stopAndFlush()
        listeningTracker = null
        DesktopLyricsOverlay.detach()
        serviceScope.cancel()
        PlaybackController.persist()
        session.release()
        PlaybackController.release()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_TOGGLE_FAVORITE = "com.qinly.music.action.TOGGLE_FAVORITE"
        private const val ACTION_CYCLE_MODE = "com.qinly.music.action.CYCLE_MODE"
        private val CMD_TOGGLE_FAVORITE = SessionCommand(ACTION_TOGGLE_FAVORITE, Bundle.EMPTY)
        private val CMD_CYCLE_MODE = SessionCommand(ACTION_CYCLE_MODE, Bundle.EMPTY)
    }
}

/** 命中内存封面缓存时直接返回已完成 Future，走 Media3 同步快路径避免先推 art:null 空帧。 */
@OptIn(UnstableApi::class)
private class SessionBitmapLoader(context: Context) : BitmapLoader {
    private val fallback = DataSourceBitmapLoader(context)

    override fun supportsMimeType(mimeType: String): Boolean = fallback.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
        peekDecodedArtwork(data)?.let(Futures::immediateFuture) ?: fallback.decodeBitmap(data)

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = fallback.loadBitmap(uri)
}
