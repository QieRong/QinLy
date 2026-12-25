package com.qinly.music.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.FlagSet
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * 挂接至 MediaSession 的播放器包装层：
 * - 严禁使用 Kotlin `by listener` 代理包装 `Player.Listener`（Kotlin 委托不转发 Java `default` 方法，
 *   会静默丢弃 `onEvents`、`onPlayWhenReadyChanged`、`onIsPlayingChanged`、`onTimelineChanged`）；
 * - 直接复用 Media3 `ForwardingPlayer.addListener/removeListener` 保留全量 30+ 回调透传；
 * - 保留 S3 过渡期 `getPlaybackState()` 有效状态读取与锁屏/灵动岛/蓝牙单行歌词叠加。
 */
@OptIn(UnstableApi::class)
internal class PlaybackSessionPlayer(
    player: Player,
    private val isTransitioningForPlayback: () -> Boolean,
    private val lyricTickerOverlay: () -> String?,
    private val onSeekNext: () -> Unit,
    private val onSeekPrevious: () -> Unit,
    private val onSeekPosition: (Long) -> Unit,
    private val onPlayCommand: () -> Unit,
    private val onPauseCommand: () -> Unit,
    private val canDirectPrepare: () -> Boolean = { true },
    private val onStopCommand: () -> Unit = onPauseCommand,
) : ForwardingPlayer(player) {

    private val wrapped: Player = player
    private val registeredListeners = linkedSetOf<Player.Listener>()

    /**
     * 挂在底层监听链末尾的过渡态纠偏器（绝不代理或拦截任何外部 Listener）：
     * - Media3 `MediaSessionImpl$PlayerListener.onPlaybackStateChanged(int)` 直接把回调形参写入 `PlayerInfo`，
     *   再经主线程 `PlayerInfoChangedHandler` 异步推送给 `MediaNotificationManager`；
     * - 真实切歌/连跳时可能先 `notifyTransitionStateChanged()` 再由底层 `stop()` 触发 `onPlaybackStateChanged(STATE_IDLE)`，
     *   或在旧歌暂停态下 `stop()` 后再设 `playWhenReady = true`；
     * - 本纠偏器在同一主线程帧内立即回补有效态 `STATE_BUFFERING`，使 `PlayerInfo` 落盘与 `getter` 一致且不干扰非过渡态。
     */
    private val transitionStateReconciler = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_IDLE && this@PlaybackSessionPlayer.playbackState != Player.STATE_IDLE) {
                notifyTransitionStateChanged()
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady && wrapped.playbackState == Player.STATE_IDLE &&
                this@PlaybackSessionPlayer.playbackState != Player.STATE_IDLE
            ) {
                notifyTransitionStateChanged()
            }
        }
    }

    override fun addListener(listener: Player.Listener) {
        // 保持与 Media3 ForwardingPlayer 原生转发链完全一致，避免丢失任何 Java default 回调；
        // 始终将轻量纠偏器移至底层监听链末尾，确保在外部监听者收到原始 IDLE 后同帧回补有效态。
        wrapped.removeListener(transitionStateReconciler)
        super.addListener(listener)
        registeredListeners.add(listener)
        wrapped.addListener(transitionStateReconciler)
    }

    override fun removeListener(listener: Player.Listener) {
        super.removeListener(listener)
        registeredListeners.remove(listener)
        if (registeredListeners.isEmpty()) {
            wrapped.removeListener(transitionStateReconciler)
        }
    }

    override fun getAvailableCommands(): Player.Commands = super.getAvailableCommands().buildUpon()
        .add(Player.COMMAND_SEEK_TO_NEXT)
        .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        .add(Player.COMMAND_SEEK_TO_PREVIOUS)
        .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        // 不对外宣传跨项索引跳转，防止外部控制器绕过队列管理器直接切入预载项。
        .remove(Player.COMMAND_SEEK_TO_MEDIA_ITEM)
        .remove(Player.COMMAND_SET_REPEAT_MODE)
        .remove(Player.COMMAND_SET_SHUFFLE_MODE)
        .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
        .build()

    override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)
    override fun seekToNext() = onSeekNext()
    override fun seekToNextMediaItem() = onSeekNext()
    override fun seekToPrevious() = onSeekPrevious()
    override fun seekToPreviousMediaItem() = onSeekPrevious()
    override fun seekTo(positionMs: Long) = onSeekPosition(positionMs)

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        // 仅允许当前播放项内定位，拦截跨项索引跳转以防直接跳入无缝预载项造成状态脱节。
        if (mediaItemIndex != currentMediaItemIndex) return
        val targetMs = if (positionMs == C.TIME_UNSET) 0L else positionMs
        onSeekPosition(targetMs)
    }

    override fun seekToDefaultPosition() = onSeekPosition(0L)

    override fun seekToDefaultPosition(mediaItemIndex: Int) {
        if (mediaItemIndex != currentMediaItemIndex) return
        onSeekPosition(0L)
    }

    override fun seekBack() {
        val step = seekBackIncrement.coerceAtLeast(0L)
        onSeekPosition((currentPosition.coerceAtLeast(0L) - step).coerceAtLeast(0L))
    }

    override fun seekForward() {
        val pos = currentPosition.coerceAtLeast(0L)
        val step = seekForwardIncrement.coerceAtLeast(0L)
        val raw = if (Long.MAX_VALUE - pos < step) Long.MAX_VALUE else pos + step
        val dur = duration
        onSeekPosition(if (dur > 0L && dur != C.TIME_UNSET) minOf(raw, dur) else raw)
    }

    override fun play() = onPlayCommand()
    override fun pause() = onPauseCommand()
    override fun stop() = onStopCommand()
    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (playWhenReady) onPlayCommand() else onPauseCommand()
    }

    override fun prepare() {
        // 通知栏点继续时 Media3 Util.handlePlayButtonAction 会在 play() 前先调 prepare()；
        // 若目标曲目尚待重载/在线解析或处于错位旧时间线，跳过直接 prepare 交给 play() -> resume() 统一加载。
        if (canDirectPrepare()) super.prepare()
    }

    override fun getPlaybackState(): Int = PlaybackFailureSkipPolicy.effectiveSessionPlaybackState(
        rawPlaybackState = super.getPlaybackState(),
        playWhenReady = playWhenReady,
        timelineEmpty = currentTimeline.isEmpty,
        transitioningForPlayback = isTransitioningForPlayback(),
    )

    /**
     * 可选锁屏 / 灵动岛（原子岛/超级岛）/ 蓝牙 AVRCP 单行歌词叠加：
     * 同时写入 subtitle 与 artist，兼顾各厂商实时活动与车机读取字段，
     * 暂停或关闭开关后立即复原原始艺人信息，0 断流且不重刷高清封面。
     */
    override fun getMediaMetadata(): MediaMetadata {
        val base = super.getMediaMetadata()
        val line = lyricTickerOverlay() ?: return base
        return base.buildUpon()
            .setSubtitle(line)
            .setArtist(line)
            .build()
    }

    /** 通知所有已注册会话监听者歌词叠加元数据更新，并同步分发 EVENT_MEDIA_METADATA_CHANGED。 */
    fun notifyMetadataOverlayChanged() {
        val updated = mediaMetadata
        val events = Player.Events(FlagSet.Builder().add(Player.EVENT_MEDIA_METADATA_CHANGED).build())
        registeredListeners.toList().forEach { listener ->
            listener.onMediaMetadataChanged(updated)
            listener.onEvents(this, events)
        }
    }

    /** 坏歌跳过过渡开始或结束时同步有效播放状态，并补发 EVENT_PLAYBACK_STATE_CHANGED 刷新通知与前台态。 */
    fun notifyTransitionStateChanged() {
        val effective = playbackState
        val events = Player.Events(FlagSet.Builder().add(Player.EVENT_PLAYBACK_STATE_CHANGED).build())
        registeredListeners.toList().forEach { listener ->
            listener.onPlaybackStateChanged(effective)
            listener.onEvents(this, events)
        }
    }
}
