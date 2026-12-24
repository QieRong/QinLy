package com.qinly.music.playback

import android.media.AudioDeviceInfo
import android.media.MediaRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 覆盖 T32 音频输出路由优先级判定与微淡入淡出步进曲线。
 */
class AudioRouteAndFadeTest {

    @Test
    fun bluetoothOnlyCountsAsActiveWhenTheLegacyMusicRouteSelectsIt() {
        val connected = listOf(
            AudioRouteMonitor.DeviceSnapshot(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, null),
            AudioRouteMonitor.DeviceSnapshot(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Connected"),
        )
        val local = AudioRouteMonitor.legacyMusicOutputs(connected, MediaRouter.RouteInfo.DEVICE_TYPE_SPEAKER, null)
        assertEquals(AudioOutputType.Speaker, AudioRouteMonitor.pickActiveRoute(local).type)
        val unknown = AudioRouteMonitor.legacyMusicOutputs(connected, null, null)
        assertFalse(AudioRouteMonitor.pickActiveRoute(unknown).isExternal)
        val bluetooth = AudioRouteMonitor.legacyMusicOutputs(connected, MediaRouter.RouteInfo.DEVICE_TYPE_BLUETOOTH, "Active")
        assertEquals(AudioOutputRoute(AudioOutputType.Bluetooth, "Active"), AudioRouteMonitor.pickActiveRoute(bluetooth))
    }

    @Test
    fun pickActiveRoutePrioritizesBluetoothOverUsbWiredAndSpeaker() {
        val speaker = AudioRouteMonitor.DeviceSnapshot(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "Speaker")
        val wired = AudioRouteMonitor.DeviceSnapshot(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, "3.5mm")
        val usb = AudioRouteMonitor.DeviceSnapshot(AudioDeviceInfo.TYPE_USB_HEADSET, "USB-C DAC")
        val bt = AudioRouteMonitor.DeviceSnapshot(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Bluetooth Buds")

        val pickedBt = AudioRouteMonitor.pickActiveRoute(listOf(speaker, wired, usb, bt))
        assertEquals(AudioOutputType.Bluetooth, pickedBt.type)
        assertEquals("Bluetooth Buds", pickedBt.deviceName)
        assertTrue(pickedBt.isExternal)

        val pickedUsb = AudioRouteMonitor.pickActiveRoute(listOf(speaker, wired, usb))
        assertEquals(AudioOutputType.UsbAudio, pickedUsb.type)
        assertEquals("USB-C DAC", pickedUsb.deviceName)

        val pickedWired = AudioRouteMonitor.pickActiveRoute(listOf(speaker, wired))
        assertEquals(AudioOutputType.WiredHeadset, pickedWired.type)

        val pickedSpeaker = AudioRouteMonitor.pickActiveRoute(listOf(speaker))
        assertEquals(AudioOutputType.Speaker, pickedSpeaker.type)
        assertFalse(pickedSpeaker.isExternal)
    }

    @Test
    fun volumeFadeStepsMonotonicallyReachTargetWithinBounds() {
        val fader = VolumeFadeController()
        val fadeIn = fader.computeSteps(0.08f, 1f, VolumeFadeController.MICRO_FADE_IN_STEPS)
        assertEquals(VolumeFadeController.MICRO_FADE_IN_STEPS, fadeIn.size)
        assertEquals(1f, fadeIn.last(), 0.0001f)
        for (i in 1 until fadeIn.size) {
            assertTrue(fadeIn[i] > fadeIn[i - 1])
        }

        val fadeOut = fader.computeSteps(1f, 0f, VolumeFadeController.MICRO_FADE_OUT_STEPS)
        assertEquals(VolumeFadeController.MICRO_FADE_OUT_STEPS, fadeOut.size)
        assertEquals(0f, fadeOut.last(), 0.0001f)
        for (i in 1 until fadeOut.size) {
            assertTrue(fadeOut[i] < fadeOut[i - 1])
        }
    }
}
