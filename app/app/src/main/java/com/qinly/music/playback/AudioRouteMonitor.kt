package com.qinly.music.playback

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRouter
import android.media.MediaRouter2
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** 当前音频输出路由分类。 */
enum class AudioOutputType { Speaker, Bluetooth, WiredHeadset, UsbAudio }

/** 当前活跃音频输出设备快照。 */
data class AudioOutputRoute(
    val type: AudioOutputType = AudioOutputType.Speaker,
    val deviceName: String? = null,
) {
    val isExternal: Boolean get() = type != AudioOutputType.Speaker
}

/** 音频输出路由事件：用于外设断开导致暂停时给出克制轻提示。 */
sealed interface AudioRouteEvent {
    data class ExternalDisconnected(val route: AudioOutputRoute) : AudioRouteEvent
}

/**
 * 音频输出路由实时监控器：
 * 通过 AudioManager + AudioDeviceCallback（API 23+）零危险权限感知蓝牙/有线/USB/扬声器切换，
 * 并提供一键唤起系统音频输出切换面板的降级链路。
 */
internal object AudioRouteMonitor {

    internal data class DeviceSnapshot(val typeCode: Int, val productName: String?)

    private val _route = MutableStateFlow(AudioOutputRoute())
    val route: StateFlow<AudioOutputRoute> = _route.asStateFlow()

    private val _events = MutableSharedFlow<AudioRouteEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<AudioRouteEvent> = _events.asSharedFlow()

    private var audioManager: AudioManager? = null
    private var callback: AudioDeviceCallback? = null
    private var router: MediaRouter? = null
    private var routeCallback: MediaRouter.SimpleCallback? = null
    private var lastExternal: AudioOutputRoute? = null
    private var lastExternalLostAt = 0L
    private val musicAttributes by lazy {
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    }

    fun start(context: Context) {
        if (callback != null) {
            refresh()
            return
        }
        val manager = context.applicationContext.getSystemService(AudioManager::class.java) ?: return
        audioManager = manager
        router = context.applicationContext.getSystemService(MediaRouter::class.java)
        val routeListener = object : MediaRouter.SimpleCallback() {
            override fun onRouteSelected(router: MediaRouter, type: Int, info: MediaRouter.RouteInfo) = refresh()
            override fun onRouteChanged(router: MediaRouter, info: MediaRouter.RouteInfo) = refresh()
        }
        router?.addCallback(MediaRouter.ROUTE_TYPE_LIVE_AUDIO, routeListener, 0)
        routeCallback = routeListener
        refresh()
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                refresh()
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                refresh()
            }
        }
        callback = cb
        manager.registerAudioDeviceCallback(cb, Handler(Looper.getMainLooper()))
    }

    fun stop() {
        val manager = audioManager
        val cb = callback
        if (manager != null && cb != null) {
            runCatching { manager.unregisterAudioDeviceCallback(cb) }
        }
        callback = null
        audioManager = null
        routeCallback?.let { router?.removeCallback(it) }
        routeCallback = null
        router = null
        lastExternal = null
        _route.value = AudioOutputRoute()
    }

    fun refresh() {
        val manager = audioManager ?: return
        val previous = _route.value
        val next = pickActiveRoute(snapshotOutputs(manager))
        if (previous.isExternal && previous != next) {
            lastExternal = previous
            lastExternalLostAt = SystemClock.elapsedRealtime()
        }
        _route.value = next
    }

    /** 系统切换与移除回调可能先后互换。只在 Media3 确认已因外设断开暂停时提示。 */
    fun onNoisyPause() {
        refresh()
        val previous = lastExternal?.takeIf { SystemClock.elapsedRealtime() - lastExternalLostAt < 1500L }
            ?: _route.value.takeIf { it.isExternal }
            ?: return
        lastExternal = null
        _events.tryEmit(AudioRouteEvent.ExternalDisconnected(previous))
    }

    /**
     * 一键唤起系统音频输出切换面板：
     * 优先系统 Media Output 面板 → 回落 Android 10+ 音量面板 → 回落系统音量 UI，确保全机型不崩。
     */
    fun openOutputSwitcher(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 34) {
            val opened = runCatching { MediaRouter2.getInstance(context).showSystemOutputSwitcher() }
                .getOrDefault(false)
            if (opened) return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val panel = Intent(Settings.Panel.ACTION_VOLUME).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(panel); true }.getOrDefault(false)) {
                return true
            }
        }
        val manager = context.getSystemService(AudioManager::class.java) ?: return false
        return runCatching {
            manager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
        }.isSuccess
    }

    private fun snapshotOutputs(manager: AudioManager): List<DeviceSnapshot> {
        fun snapshot(info: AudioDeviceInfo) = DeviceSnapshot(
            info.type, info.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() },
        )
        if (Build.VERSION.SDK_INT >= 33) {
            val active = runCatching { manager.getAudioDevicesForAttributes(musicAttributes).map(::snapshot) }
                .getOrNull()
            if (!active.isNullOrEmpty()) return active
        }
        // 旧平台上已连接不代表正在播放。蓝牙要由选中的媒体路由确认，非蓝牙只推断 USB/有线。
        val selected = router?.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO)
        val connected = runCatching {
            manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map(::snapshot)
        }.getOrDefault(emptyList())
        return legacyMusicOutputs(connected, selected?.deviceType, selected?.name?.toString())
    }

    internal fun legacyMusicOutputs(
        connected: List<DeviceSnapshot>,
        selectedType: Int?,
        selectedName: String?,
    ): List<DeviceSnapshot> {
        if (selectedType == MediaRouter.RouteInfo.DEVICE_TYPE_BLUETOOTH) {
            return listOf(DeviceSnapshot(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, selectedName))
        }
        return connected.filter { classifyDeviceType(it.typeCode) != AudioOutputType.Bluetooth }
    }

    /** 同一音乐流确实路由到多台设备时，按外设优先展示。 */
    internal fun pickActiveRoute(devices: List<DeviceSnapshot>): AudioOutputRoute {
        val ranked = devices.mapNotNull { snap ->
            val type = classifyDeviceType(snap.typeCode) ?: return@mapNotNull null
            type to snap.productName
        }
        val bluetooth = ranked.firstOrNull { it.first == AudioOutputType.Bluetooth }
        if (bluetooth != null) return AudioOutputRoute(AudioOutputType.Bluetooth, bluetooth.second)
        val usb = ranked.firstOrNull { it.first == AudioOutputType.UsbAudio }
        if (usb != null) return AudioOutputRoute(AudioOutputType.UsbAudio, usb.second)
        val wired = ranked.firstOrNull { it.first == AudioOutputType.WiredHeadset }
        if (wired != null) return AudioOutputRoute(AudioOutputType.WiredHeadset, wired.second)
        return AudioOutputRoute(AudioOutputType.Speaker, null)
    }

    internal fun classifyDeviceType(typeCode: Int): AudioOutputType? = when (typeCode) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        26, // TYPE_BLE_HEADSET (API 31+)
        27, // TYPE_BLE_SPEAKER (API 31+)
        30, // TYPE_BLE_BROADCAST (API 33+)
        -> AudioOutputType.Bluetooth

        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        -> AudioOutputType.UsbAudio

        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_AUX_LINE,
        -> AudioOutputType.WiredHeadset

        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
        -> AudioOutputType.Speaker

        else -> null
    }
}
