package com.qinly.music.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.FlagSet
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/** 最小非空时间线：Timeline.isEmpty() 仅依赖 getWindowCount()。 */
@OptIn(UnstableApi::class)
private object NonEmptyTimeline : Timeline() {
    override fun getWindowCount(): Int = 1
    override fun getWindow(windowIndex: Int, window: Timeline.Window, defaultPositionProjectionUs: Long): Timeline.Window = window
    override fun getPeriodCount(): Int = 1
    override fun getPeriod(periodIndex: Int, period: Timeline.Period, setIds: Boolean): Timeline.Period = period
    override fun getIndexOfPeriod(uid: Any): Int = if (uid == "fake-uid") 0 else C.INDEX_UNSET
    override fun getUidOfPeriod(periodIndex: Int): Any = "fake-uid"
}

@OptIn(UnstableApi::class)
private fun eventsOf(vararg flags: Int): Player.Events {
    val builder = FlagSet.Builder()
    flags.forEach { builder.add(it) }
    return Player.Events(builder.build())
}

private fun defaultReturn(type: Class<*>): Any? = when (type) {
    java.lang.Boolean.TYPE -> false
    java.lang.Integer.TYPE -> 0
    java.lang.Long.TYPE -> 0L
    java.lang.Float.TYPE -> 0f
    java.lang.Double.TYPE -> 0.0
    java.lang.Short.TYPE -> 0.toShort()
    java.lang.Byte.TYPE -> 0.toByte()
    java.lang.Character.TYPE -> '\u0000'
    java.lang.Void.TYPE -> null
    else -> null
}

/** 基于 java.lang.reflect.Proxy 的底层假 Player，按需向已注册监听者派发事件。 */
@OptIn(UnstableApi::class)
private class FakeUnderlyingPlayer {
    var playbackState: Int = Player.STATE_IDLE
    var playWhenReady: Boolean = false
    var timeline: Timeline = Timeline.EMPTY
    var mediaMetadata: MediaMetadata = MediaMetadata.EMPTY
    var commands: Player.Commands = Player.Commands.EMPTY
    var currentMediaItemIndex: Int = 0
    var currentPosition: Long = 0L
    var duration: Long = C.TIME_UNSET
    var seekBackIncrement: Long = 0L
    var seekForwardIncrement: Long = 0L
    val registeredListeners = ArrayList<Player.Listener>()
    val removedListeners = ArrayList<Player.Listener>()
    val calledMethods = ArrayList<String>()

    val proxy: Player = Proxy.newProxyInstance(
        Player::class.java.classLoader,
        arrayOf(Player::class.java),
        object : InvocationHandler {
            override fun invoke(proxyObj: Any?, method: Method, args: Array<out Any?>?): Any? {
                calledMethods += method.name
                return when (method.name) {
                    "addListener" -> {
                        registeredListeners += args!![0] as Player.Listener
                        null
                    }
                    "removeListener" -> {
                        val listener = args!![0] as Player.Listener
                        val index = registeredListeners.indexOfFirst { it === listener }
                        if (index >= 0) registeredListeners.removeAt(index)
                        removedListeners += listener
                        null
                    }
                    "getPlaybackState" -> playbackState
                    "getPlayWhenReady" -> playWhenReady
                    "getCurrentTimeline" -> timeline
                    "getMediaMetadata" -> mediaMetadata
                    "getAvailableCommands" -> commands
                    "getCurrentMediaItemIndex" -> currentMediaItemIndex
                    "getCurrentPosition" -> currentPosition
                    "getDuration" -> duration
                    "getSeekBackIncrement" -> seekBackIncrement
                    "getSeekForwardIncrement" -> seekForwardIncrement
                    "getIsPlaying" -> playbackState == Player.STATE_READY && playWhenReady
                    "toString" -> "FakeUnderlyingPlayer"
                    "hashCode" -> System.identityHashCode(proxyObj)
                    "equals" -> proxyObj === args?.getOrNull(0)
                    else -> defaultReturn(method.returnType)
                }
            }
        },
    ) as Player

    fun emitEvents(events: Player.Events) = registeredListeners.toList().forEach { it.onEvents(proxy, events) }
    fun emitPlayWhenReady(playWhenReady: Boolean, reason: Int) =
        registeredListeners.toList().forEach { it.onPlayWhenReadyChanged(playWhenReady, reason) }
    fun emitIsPlaying(isPlaying: Boolean) = registeredListeners.toList().forEach { it.onIsPlayingChanged(isPlaying) }
    fun emitPlaybackState(state: Int) = registeredListeners.toList().forEach { it.onPlaybackStateChanged(state) }
    fun emitTimeline(timeline: Timeline, reason: Int) =
        registeredListeners.toList().forEach { it.onTimelineChanged(timeline, reason) }
    fun emitMetadata(metadata: MediaMetadata) =
        registeredListeners.toList().forEach { it.onMediaMetadataChanged(metadata) }
}

private class RecordingListener : Player.Listener {
    val events = ArrayList<Pair<Player, Player.Events>>()
    val playWhenReadyChanges = ArrayList<Pair<Boolean, Int>>()
    val isPlayingChanges = ArrayList<Boolean>()
    val playbackStates = ArrayList<Int>()
    val timelineChanges = ArrayList<Pair<Timeline, Int>>()
    val metadataChanges = ArrayList<MediaMetadata>()

    override fun onEvents(player: Player, events: Player.Events) { this.events += player to events }
    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        playWhenReadyChanges += playWhenReady to reason
    }
    override fun onIsPlayingChanged(isPlaying: Boolean) { isPlayingChanges += isPlaying }
    override fun onPlaybackStateChanged(playbackState: Int) { playbackStates += playbackState }
    override fun onTimelineChanged(timeline: Timeline, reason: Int) { timelineChanges += timeline to reason }
    override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) { metadataChanges += mediaMetadata }
}

private class TestBed {
    val underlying = FakeUnderlyingPlayer()
    var transitioning = false
    var lyricOverlay: String? = null
    var seekNextCalls = 0
    var seekPreviousCalls = 0
    var playCalls = 0
    var pauseCalls = 0
    var stopCalls = 0
    var canDirectPrepare = true
    val seekPositions = ArrayList<Long>()

    val player = PlaybackSessionPlayer(
        player = underlying.proxy,
        isTransitioningForPlayback = { transitioning },
        lyricTickerOverlay = { lyricOverlay },
        onSeekNext = { seekNextCalls++ },
        onSeekPrevious = { seekPreviousCalls++ },
        onSeekPosition = { seekPositions += it },
        onPlayCommand = { playCalls++ },
        onPauseCommand = { pauseCalls++ },
        canDirectPrepare = { this.canDirectPrepare },
        onStopCommand = { stopCalls++ },
    )
}

/**
 * 模拟系统/Media3 依据最近一次 PlayerInfo 外推的会话时钟：只在收到 onEvents 时读取会话。
 * 播放态（STATE_READY 且 playWhenReady=true）按墙钟推进，暂停态严格冻结在最后采样位置。
 */
private class ExtrapolatedSessionClock : Player.Listener {
    var samples = 0
    var sampledState: Int = Player.STATE_IDLE
    var sampledPlayWhenReady = false
    var sampledPositionMs = 0L
    var sampledAtMs = 0L
    var nowMs = 0L

    override fun onEvents(player: Player, events: Player.Events) {
        samples++
        sampledState = player.playbackState
        sampledPlayWhenReady = player.playWhenReady
        sampledPositionMs = player.currentPosition
        sampledAtMs = nowMs
    }

    fun seedBaseline(state: Int, playWhenReady: Boolean, positionMs: Long, atMs: Long) {
        sampledState = state
        sampledPlayWhenReady = playWhenReady
        sampledPositionMs = positionMs
        sampledAtMs = atMs
    }

    fun positionAt(timeMs: Long): Long =
        if (sampledState == Player.STATE_READY && sampledPlayWhenReady) {
            sampledPositionMs + (timeMs - sampledAtMs)
        } else {
            sampledPositionMs
        }
}

@OptIn(UnstableApi::class)
class PlaybackSessionPlayerTest {

    @Test
    fun listenerReceivesAllUnderlyingEventsAsSessionPlayerAndStopsAfterRemove() {
        val bed = TestBed()
        val listener = RecordingListener()
        bed.player.addListener(listener)
        // 底层：1 个 ForwardingListener + 末尾 1 个轻量过渡态纠偏器
        assertEquals(2, bed.underlying.registeredListeners.size)

        val events = eventsOf(
            Player.EVENT_TIMELINE_CHANGED,
            Player.EVENT_PLAY_WHEN_READY_CHANGED,
            Player.EVENT_IS_PLAYING_CHANGED,
            Player.EVENT_PLAYBACK_STATE_CHANGED,
        )
        bed.underlying.emitEvents(events)
        val (source, received) = listener.events.single()
        assertSame(bed.player, source)
        assertTrue(source is PlaybackSessionPlayer)
        assertEquals(events, received)
        assertTrue(received.contains(Player.EVENT_PLAYBACK_STATE_CHANGED))
        assertFalse(received.contains(Player.EVENT_MEDIA_METADATA_CHANGED))

        bed.underlying.emitPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        bed.underlying.emitPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
        assertEquals(
            listOf(
                true to Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST,
                false to Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS,
            ),
            listener.playWhenReadyChanges,
        )

        bed.underlying.emitIsPlaying(true)
        bed.underlying.emitIsPlaying(false)
        assertEquals(listOf(true, false), listener.isPlayingChanges)

        bed.underlying.emitPlaybackState(Player.STATE_BUFFERING)
        bed.underlying.emitPlaybackState(Player.STATE_READY)
        assertEquals(listOf(Player.STATE_BUFFERING, Player.STATE_READY), listener.playbackStates)

        bed.underlying.emitTimeline(NonEmptyTimeline, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
        assertEquals(
            listOf(NonEmptyTimeline to Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE),
            listener.timelineChanges,
        )

        val metadata = MediaMetadata.Builder().setTitle("晴天").setArtist("周杰伦").build()
        bed.underlying.emitMetadata(metadata)
        assertEquals(listOf(metadata), listener.metadataChanges)

        // removeListener 后底层监听链（含纠偏器）清空，底层事件与主动通知都不再送达
        bed.player.removeListener(listener)
        assertTrue(bed.underlying.registeredListeners.isEmpty())
        val before = listenerSnapshot(listener)
        bed.underlying.emitEvents(events)
        bed.underlying.emitPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
        bed.underlying.emitIsPlaying(true)
        bed.underlying.emitPlaybackState(Player.STATE_ENDED)
        bed.underlying.emitTimeline(Timeline.EMPTY, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
        bed.underlying.emitMetadata(MediaMetadata.EMPTY)
        bed.player.notifyTransitionStateChanged()
        bed.player.notifyMetadataOverlayChanged()
        assertEquals(before, listenerSnapshot(listener))
    }

    @Test
    fun legacyKotlinByDelegationDropsJavaDefaultCallbacks() {
        val target = RecordingListener()
        val states = ArrayList<Int>()
        val legacyProxy = object : Player.Listener by target {
            override fun onPlaybackStateChanged(playbackState: Int) {
                states += playbackState
            }
        }
        val source = FakeUnderlyingPlayer().proxy
        val events = eventsOf(Player.EVENT_PLAY_WHEN_READY_CHANGED)
        legacyProxy.onEvents(source, events)
        legacyProxy.onPlayWhenReadyChanged(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        legacyProxy.onIsPlayingChanged(true)
        legacyProxy.onPlaybackStateChanged(Player.STATE_READY)

        // Kotlin by 委托不转发 Java default 方法：未显式覆盖的回调全部被静默丢弃
        assertTrue(target.events.isEmpty())
        assertTrue(target.playWhenReadyChanges.isEmpty())
        assertTrue(target.isPlayingChanges.isEmpty())
        assertTrue(target.playbackStates.isEmpty())
        assertEquals(listOf(Player.STATE_READY), states)
    }

    @Test
    fun s3TransitionMappingNotificationAndPauseRecoveryNeverFakePlayback() {
        val bed = TestBed()
        bed.underlying.timeline = NonEmptyTimeline
        bed.underlying.playWhenReady = true
        bed.underlying.playbackState = Player.STATE_IDLE
        bed.transitioning = true
        assertEquals(Player.STATE_BUFFERING, bed.player.playbackState)

        val listener = RecordingListener()
        bed.player.addListener(listener)
        bed.player.notifyTransitionStateChanged()
        assertEquals(listOf(Player.STATE_BUFFERING), listener.playbackStates)
        val (source, flags) = listener.events.single()
        assertSame(bed.player, source)
        assertTrue(flags.contains(Player.EVENT_PLAYBACK_STATE_CHANGED))
        assertFalse(flags.contains(Player.EVENT_MEDIA_METADATA_CHANGED))
        assertTrue(listener.isPlayingChanges.isEmpty())

        // 过渡结束：恢复底层真实 IDLE
        bed.transitioning = false
        assertEquals(Player.STATE_IDLE, bed.player.playbackState)
        listener.playbackStates.clear()
        listener.events.clear()
        bed.player.notifyTransitionStateChanged()
        assertEquals(listOf(Player.STATE_IDLE), listener.playbackStates)
        assertSame(bed.player, listener.events.single().first)
        assertTrue(listener.events.single().second.contains(Player.EVENT_PLAYBACK_STATE_CHANGED))

        // 暂停（playWhenReady=false）：即使仍在过渡也不伪报 BUFFERING；真实 READY 原样保留
        bed.transitioning = true
        bed.underlying.playWhenReady = false
        assertEquals(Player.STATE_IDLE, bed.player.playbackState)
        bed.underlying.playbackState = Player.STATE_READY
        assertEquals(Player.STATE_READY, bed.player.playbackState)

        // 空时间线：不把 IDLE 映射成 BUFFERING，真实 READY 保持不变
        bed.underlying.playbackState = Player.STATE_IDLE
        bed.underlying.playWhenReady = true
        bed.underlying.timeline = Timeline.EMPTY
        assertEquals(Player.STATE_IDLE, bed.player.playbackState)
        bed.underlying.playbackState = Player.STATE_READY
        assertEquals(Player.STATE_READY, bed.player.playbackState)

        // 非 IDLE 底层真实状态始终原样透出；通知也报告真实状态且不触发伪 isPlaying
        bed.underlying.timeline = NonEmptyTimeline
        bed.underlying.playWhenReady = false
        bed.underlying.playbackState = Player.STATE_READY
        assertEquals(Player.STATE_READY, bed.player.playbackState)
        listener.playbackStates.clear()
        bed.player.notifyTransitionStateChanged()
        assertEquals(listOf(Player.STATE_READY), listener.playbackStates)
        bed.underlying.playbackState = Player.STATE_ENDED
        assertEquals(Player.STATE_ENDED, bed.player.playbackState)
        bed.underlying.playbackState = Player.STATE_IDLE
        listener.playbackStates.clear()
        bed.player.notifyTransitionStateChanged()
        assertEquals(listOf(Player.STATE_IDLE), listener.playbackStates)
        assertTrue(listener.isPlayingChanges.isEmpty())
    }

    @Test
    fun lyricTickerOverlayAppliesAndRestoresMetadataWithNotification() {
        val bed = TestBed()
        val base = MediaMetadata.Builder().setTitle("晴天").setArtist("周杰伦").setSubtitle("叶惠美").build()
        bed.underlying.mediaMetadata = base

        bed.lyricOverlay = null
        assertSame(base, bed.player.mediaMetadata)

        bed.lyricOverlay = "故事的小黄花"
        val overlaid = bed.player.mediaMetadata
        assertEquals("晴天", overlaid.title?.toString())
        assertEquals("故事的小黄花", overlaid.artist?.toString())
        assertEquals("故事的小黄花", overlaid.subtitle?.toString())

        val listener = RecordingListener()
        bed.player.addListener(listener)
        bed.player.notifyMetadataOverlayChanged()
        val changed = listener.metadataChanges.single()
        assertEquals("故事的小黄花", changed.artist?.toString())
        assertEquals("故事的小黄花", changed.subtitle?.toString())
        val (source, flags) = listener.events.single()
        assertSame(bed.player, source)
        assertTrue(flags.contains(Player.EVENT_MEDIA_METADATA_CHANGED))
        assertFalse(flags.contains(Player.EVENT_PLAYBACK_STATE_CHANGED))

        // 清空叠加后复原底层原始 artist/subtitle，并再次通知原值
        bed.lyricOverlay = null
        assertSame(base, bed.player.mediaMetadata)
        listener.metadataChanges.clear()
        listener.events.clear()
        bed.player.notifyMetadataOverlayChanged()
        assertEquals(base, listener.metadataChanges.single())
        assertSame(bed.player, listener.events.single().first)
        assertTrue(listener.events.single().second.contains(Player.EVENT_MEDIA_METADATA_CHANGED))
    }

    @Test
    fun commandsForwardToCallbacksAndFilterQueueModeCommands() {
        val bed = TestBed()
        bed.underlying.commands = Player.Commands.Builder()
            .addAll(
                Player.COMMAND_PLAY_PAUSE,
                Player.COMMAND_SET_REPEAT_MODE,
                Player.COMMAND_SET_SHUFFLE_MODE,
                Player.COMMAND_CHANGE_MEDIA_ITEMS,
            )
            .build()
        val commands = bed.player.availableCommands
        for (command in listOf(
            Player.COMMAND_PLAY_PAUSE,
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        )) {
            assertTrue("应保留命令 $command", commands.contains(command))
            assertTrue("isCommandAvailable 应放行 $command", bed.player.isCommandAvailable(command))
        }
        for (command in listOf(
            Player.COMMAND_SET_REPEAT_MODE,
            Player.COMMAND_SET_SHUFFLE_MODE,
            Player.COMMAND_CHANGE_MEDIA_ITEMS,
        )) {
            assertFalse("应移除命令 $command", commands.contains(command))
            assertFalse("isCommandAvailable 应拒绝 $command", bed.player.isCommandAvailable(command))
        }

        bed.player.seekToNext()
        bed.player.seekToNextMediaItem()
        bed.player.seekToPrevious()
        bed.player.seekToPreviousMediaItem()
        bed.player.seekTo(123_456L)
        bed.player.play()
        bed.player.pause()
        assertEquals(2, bed.seekNextCalls)
        assertEquals(2, bed.seekPreviousCalls)
        assertEquals(listOf(123_456L), bed.seekPositions)
        assertEquals(1, bed.playCalls)
        assertEquals(1, bed.pauseCalls)
        val forwarded = listOf(
            "seekToNext", "seekToNextMediaItem", "seekToPrevious", "seekToPreviousMediaItem",
            "seekTo", "play", "pause",
        )
        assertTrue(bed.underlying.calledMethods.none { it in forwarded })
    }

    @Test
    fun transitionReconcilerReannouncesEffectiveStateOnStaleIdleAndRecovers() {
        val bed = TestBed()
        bed.underlying.timeline = NonEmptyTimeline
        bed.underlying.playWhenReady = true
        bed.underlying.playbackState = Player.STATE_READY
        // 模拟 Media3 MediaSessionImpl$PlayerListener：缓存回调形参推送给 PlayerInfo
        var cachedState = bed.player.playbackState
        var cachedPlayWhenReady = bed.player.playWhenReady
        val observed = ArrayList<Pair<Int, Int>>()
        bed.player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) { cachedState = playbackState }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                cachedPlayWhenReady = playWhenReady
            }
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) {
                    observed += cachedState to player.playbackState
                }
            }
        })

        // 过渡中先通知 BUFFERING，随后底层 stop() 发来原始 IDLE，纠偏器同帧回补 BUFFERING
        bed.transitioning = true
        bed.player.notifyTransitionStateChanged()
        bed.underlying.playbackState = Player.STATE_IDLE
        bed.underlying.emitPlaybackState(Player.STATE_IDLE)
        bed.underlying.emitEvents(eventsOf(Player.EVENT_PLAYBACK_STATE_CHANGED))
        assertEquals(Player.STATE_BUFFERING, bed.player.playbackState)
        assertEquals(Player.STATE_BUFFERING, cachedState)
        assertTrue(observed.isNotEmpty())
        assertTrue(observed.all { (cached, getter) -> cached == getter })
        assertEquals(Player.STATE_BUFFERING to Player.STATE_BUFFERING, observed.last())

        // 暂停退出过渡：落回真实 IDLE，不伪报前台
        bed.transitioning = false
        bed.underlying.playWhenReady = false
        bed.underlying.emitPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        bed.player.notifyTransitionStateChanged()
        bed.underlying.emitPlaybackState(Player.STATE_IDLE)
        assertEquals(Player.STATE_IDLE, bed.player.playbackState)
        assertEquals(Player.STATE_IDLE, cachedState)
        assertFalse(cachedPlayWhenReady)

        // 旧歌暂停态点播新歌：底层仍 IDLE 时置 playWhenReady=true 也同步推进为 BUFFERING
        bed.transitioning = true
        bed.underlying.playWhenReady = true
        bed.underlying.emitPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        assertEquals(Player.STATE_BUFFERING, bed.player.playbackState)
        assertEquals(Player.STATE_BUFFERING, cachedState)
    }

    @Test
    fun setPlayWhenReadyPrepareAndStopRouteToControllerCallbacks() {
        val bed = TestBed()
        bed.player.setPlayWhenReady(true)
        bed.player.setPlayWhenReady(false)
        assertEquals(1, bed.playCalls)
        assertEquals(1, bed.pauseCalls)
        assertEquals(0, bed.stopCalls)
        assertFalse(bed.underlying.playWhenReady)
        assertFalse("setPlayWhenReady" in bed.underlying.calledMethods)

        bed.canDirectPrepare = false
        bed.player.prepare()
        assertFalse("prepare" in bed.underlying.calledMethods)
        bed.canDirectPrepare = true
        bed.player.prepare()
        assertEquals(1, bed.underlying.calledMethods.count { it == "prepare" })

        bed.player.stop()
        assertEquals(1, bed.stopCalls)
        assertEquals(1, bed.pauseCalls)
        assertFalse("stop" in bed.underlying.calledMethods)

        // 未显式注入 onStopCommand 时默认回落到暂停回调，避免底层的 stop 绕过控制器。
        var fallbackPauses = 0
        val fallbackStop = PlaybackSessionPlayer(
            player = FakeUnderlyingPlayer().proxy,
            isTransitioningForPlayback = { false },
            lyricTickerOverlay = { null },
            onSeekNext = {},
            onSeekPrevious = {},
            onSeekPosition = {},
            onPlayCommand = {},
            onPauseCommand = { fallbackPauses++ },
        )
        fallbackStop.stop()
        assertEquals(1, fallbackPauses)
    }

    @Test
    fun indexedSeekAllowsCurrentItemAndBlocksPreloadedOrOtherIndexes() {
        val bed = TestBed()
        bed.underlying.currentMediaItemIndex = 1
        bed.player.seekTo(1, 45_000L)
        bed.player.seekTo(1, C.TIME_UNSET)
        bed.player.seekTo(2, 90_000L)
        bed.player.seekTo(0, 1_000L)
        bed.player.seekToDefaultPosition(1)
        bed.player.seekToDefaultPosition(2)
        bed.player.seekToDefaultPosition(0)
        assertEquals(listOf(45_000L, 0L, 0L), bed.seekPositions)
        assertTrue(bed.underlying.calledMethods.none { it == "seekTo" || it == "seekToDefaultPosition" })
    }

    @Test
    fun defaultPositionAndSeekBackForwardClampWithoutBypassingCallbacks() {
        val bed = TestBed()
        bed.player.seekToDefaultPosition()
        bed.underlying.currentPosition = 12_000L
        bed.underlying.seekBackIncrement = 5_000L
        bed.player.seekBack()
        bed.underlying.currentPosition = 3_000L
        bed.player.seekBack()
        bed.underlying.currentPosition = -500L
        bed.player.seekBack()
        bed.underlying.currentPosition = 8_000L
        bed.underlying.seekBackIncrement = -1_000L
        bed.player.seekBack()

        bed.underlying.duration = 60_000L
        bed.underlying.seekForwardIncrement = 15_000L
        bed.underlying.currentPosition = 10_000L
        bed.player.seekForward()
        bed.underlying.currentPosition = 55_000L
        bed.player.seekForward()
        bed.underlying.duration = C.TIME_UNSET
        bed.underlying.currentPosition = 20_000L
        bed.underlying.seekForwardIncrement = 7_000L
        bed.player.seekForward()
        bed.underlying.duration = 0L
        bed.player.seekForward()
        bed.underlying.currentPosition = Long.MAX_VALUE
        bed.underlying.seekForwardIncrement = 1_000L
        bed.player.seekForward()
        bed.underlying.duration = 60_000L
        bed.underlying.currentPosition = 20_000L
        bed.underlying.seekForwardIncrement = -5_000L
        bed.player.seekForward()

        assertEquals(
            listOf(0L, 7_000L, 0L, 0L, 8_000L, 25_000L, 60_000L, 27_000L, 27_000L, Long.MAX_VALUE, 20_000L),
            bed.seekPositions,
        )
        assertTrue(bed.underlying.calledMethods.none { it in setOf("seekToDefaultPosition", "seekBack", "seekForward") })
    }

    @Test
    fun systemExtrapolatedClockFreezesOnPauseAndResumesWhileLegacyProxyDrifts() {
        val base = 152_346L
        val bed = TestBed()
        bed.underlying.timeline = NonEmptyTimeline
        bed.underlying.playbackState = Player.STATE_READY
        bed.underlying.currentPosition = base

        val systemClock = ExtrapolatedSessionClock()
        bed.player.addListener(systemClock)
        val legacyClock = ExtrapolatedSessionClock()
        legacyClock.seedBaseline(Player.STATE_READY, true, base, 0L)
        val legacyProxy = object : Player.Listener by legacyClock {
            override fun onPlaybackStateChanged(playbackState: Int) {
                legacyClock.onPlaybackStateChanged(playbackState)
            }
        }
        bed.underlying.proxy.addListener(legacyProxy)

        // 播放：仅 playWhenReady=true，STATE_READY 不变；单独回调不读取会话，收到 onEvents 才采样。
        bed.underlying.playWhenReady = true
        bed.underlying.emitPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        bed.underlying.emitIsPlaying(true)
        assertEquals(0, systemClock.samples)
        assertEquals(0L, systemClock.positionAt(8_000L))
        bed.underlying.emitEvents(
            eventsOf(Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED),
        )
        assertEquals(1, systemClock.samples)
        assertEquals(Player.STATE_READY, systemClock.sampledState)
        assertTrue(systemClock.sampledPlayWhenReady)
        assertEquals(base, systemClock.sampledPositionMs)
        assertEquals(base + 8_000L, systemClock.positionAt(8_000L))

        // 暂停：playbackState 仍为 STATE_READY，仅 playWhenReady=false。
        bed.underlying.playWhenReady = false
        bed.underlying.emitPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        bed.underlying.emitIsPlaying(false)
        assertEquals(1, systemClock.samples)
        assertEquals(base + 8_000L, systemClock.positionAt(8_000L))
        bed.underlying.emitEvents(
            eventsOf(Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED),
        )
        assertEquals(2, systemClock.samples)
        assertEquals(Player.STATE_READY, systemClock.sampledState)
        assertFalse(systemClock.sampledPlayWhenReady)
        assertEquals(Player.STATE_READY, bed.player.playbackState)
        assertEquals(base, systemClock.positionAt(8_000L))
        assertEquals(base, systemClock.positionAt(30_000L))

        // 对照旧 Kotlin by 代理：onEvents 被吞，会话仍停在旧 PLAYING/speed=1 快照并持续外推。
        assertEquals(0, legacyClock.samples)
        assertEquals(base + 8_000L, legacyClock.positionAt(8_000L))
        assertEquals(base + 30_000L, legacyClock.positionAt(30_000L))

        // 恢复播放：从冻结基准 152346ms 起继续外推。
        systemClock.nowMs = 30_000L
        bed.underlying.playWhenReady = true
        bed.underlying.emitPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        bed.underlying.emitIsPlaying(true)
        assertEquals(base, systemClock.positionAt(60_000L))
        bed.underlying.emitEvents(
            eventsOf(Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED),
        )
        assertEquals(3, systemClock.samples)
        assertEquals(Player.STATE_READY, systemClock.sampledState)
        assertTrue(systemClock.sampledPlayWhenReady)
        assertEquals(base + 8_000L, systemClock.positionAt(38_000L))
        assertEquals(base + 30_000L, systemClock.positionAt(60_000L))
        assertEquals(0, legacyClock.samples)
    }
}

private fun listenerSnapshot(listener: RecordingListener): List<Int> = listOf(
    listener.events.size,
    listener.playWhenReadyChanges.size,
    listener.isPlayingChanges.size,
    listener.playbackStates.size,
    listener.timelineChanges.size,
    listener.metadataChanges.size,
)
