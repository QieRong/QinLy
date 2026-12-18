package com.qinly.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 验证桌面歌词的核心纯逻辑：
 * 1. 跨机型颜色预设与微透深炭胶囊底色/描边双模式解析；
 * 2. 前置摄像头（DisplayCutout）正下方锚点与左右 44dp 安全边距计算；
 * 3. 超大系统字体下的字号钳位，避免遮挡顶栏；
 * 4. 六维显隐状态机（开关/权限/播放态/锁屏/全屏歌词页/空歌词）；
 * 5. 粤语/外文三轨与双行歌词中严格仅抽取原文单行。
 */
class DesktopLyricsLayoutTest {
    @Test fun foregroundNeverAddsTopWindowEvenOnRapidAppSwitches() {
        repeat(10) { step ->
            val foreground = step % 2 == 0
            assertEquals(!foreground, DesktopLyricsOverlay.shouldShowDesktopLyrics(
                enabled = true, hasPermission = true, isPlaying = true, isKeyguardLocked = false,
                suppressedInFullLyrics = false, lyricLine = "正在播放", inApp = foreground,
            ))
        }
    }

    @Test fun defaultInkUsesPurpleOutlineWithoutPillAcrossThemes() {
        val light = DesktopLyricsOverlay.resolveInk(inApp = false, dark = false)
        val dark = DesktopLyricsOverlay.resolveInk(inApp = false, dark = true)
        assertEquals(light, dark)
        assertTrue(light.outlined)
        assertEquals(DesktopLyricColor.Purple.textArgb, light.text)
        assertEquals(DesktopLyricColor.Purple.strokeArgb, light.edge)
    }

    @Test fun colorPresetsSwitchCleanlyWithOutline() {
        for (preset in DesktopLyricColor.entries) {
            assertEquals(preset, DesktopLyricColor.fromId(preset.id))
            val ink = DesktopLyricsOverlay.resolveInk(inApp = false, dark = true, color = preset)
            assertTrue(ink.outlined)
            assertEquals(preset.textArgb, ink.text)
            assertEquals(preset.strokeArgb, ink.edge)
        }
        assertEquals(DesktopLyricColor.Purple, DesktopLyricColor.fromId("unknown"))
        assertEquals(DesktopLyricColor.Purple, DesktopLyricColor.fromId(null))
    }

    @Test
    fun anchorYFollowsDeeperOfCutoutAndStatusBarPlusGap() {
        // 小米 14 典型参数：1200px 宽，density=3.0，挖孔底 122px > 状态栏 114px
        val spec = DesktopLyricsOverlay.computeOverlayLayout(
            screenWidthPx = 1200,
            cutoutBottomPx = 122,
            statusBarTopPx = 114,
            density = 3.0f,
            fontScale = 1.0f,
        )
        assertEquals(128, spec.anchorY) // 122 + round(2 * 3.0)
        assertEquals(1200 - 44 * 3 * 2, spec.widthPx) // 936px，左右各留 44dp 避开顶栏边缘按钮
        assertEquals(12.5f, spec.textSizeDp, 0.01f)

        // 无挖孔旧机型：回落状态栏高度 + 2dp
        val noCutout = DesktopLyricsOverlay.computeOverlayLayout(
            screenWidthPx = 1080,
            cutoutBottomPx = 0,
            statusBarTopPx = 84,
            density = 3.0f,
            fontScale = 1.0f,
        )
        assertEquals(90, noCutout.anchorY)
    }

    @Test
    fun textSizeClampsUnderExtremeSystemFontScale() {
        val hugeFont = DesktopLyricsOverlay.computeOverlayLayout(
            screenWidthPx = 1200,
            cutoutBottomPx = 120,
            statusBarTopPx = 114,
            density = 3.0f,
            fontScale = 2.0f,
        )
        assertEquals(14.5f, hugeFont.textSizeDp, 0.01f)

        val tinyFont = DesktopLyricsOverlay.computeOverlayLayout(
            screenWidthPx = 1200,
            cutoutBottomPx = 120,
            statusBarTopPx = 114,
            density = 3.0f,
            fontScale = 0.7f,
        )
        assertEquals(11.5f, tinyFont.textSizeDp, 0.01f)
    }

    @Test
    fun visibilityStateMachineRequiresAllSixConditions() {
        assertTrue(
            DesktopLyricsOverlay.shouldShowDesktopLyrics(
                enabled = true,
                hasPermission = true,
                isPlaying = true,
                isKeyguardLocked = false,
                suppressedInFullLyrics = false,
                lyricLine = "自信可改变未来",
            ),
        )
        // 暂停立刻隐藏
        assertFalse(
            DesktopLyricsOverlay.shouldShowDesktopLyrics(
                enabled = true,
                hasPermission = true,
                isPlaying = false,
                isKeyguardLocked = false,
                suppressedInFullLyrics = false,
                lyricLine = "自信可改变未来",
            ),
        )
        // 锁屏立刻隐藏（走原生媒体卡片通道）
        assertFalse(
            DesktopLyricsOverlay.shouldShowDesktopLyrics(
                enabled = true,
                hasPermission = true,
                isPlaying = true,
                isKeyguardLocked = true,
                suppressedInFullLyrics = false,
                lyricLine = "自信可改变未来",
            ),
        )
        // 全屏歌词页打开时自动隐藏
        assertFalse(
            DesktopLyricsOverlay.shouldShowDesktopLyrics(
                enabled = true,
                hasPermission = true,
                isPlaying = true,
                isKeyguardLocked = false,
                suppressedInFullLyrics = true,
                lyricLine = "自信可改变未来",
            ),
        )
        // 无悬浮窗权限、关闭开关或无歌词时均隐藏
        assertFalse(
            DesktopLyricsOverlay.shouldShowDesktopLyrics(
                enabled = true,
                hasPermission = false,
                isPlaying = true,
                isKeyguardLocked = false,
                suppressedInFullLyrics = false,
                lyricLine = "自信可改变未来",
            ),
        )
        assertFalse(
            DesktopLyricsOverlay.shouldShowDesktopLyrics(
                enabled = false,
                hasPermission = true,
                isPlaying = true,
                isKeyguardLocked = false,
                suppressedInFullLyrics = false,
                lyricLine = "自信可改变未来",
            ),
        )
        assertFalse(
            DesktopLyricsOverlay.shouldShowDesktopLyrics(
                enabled = true,
                hasPermission = true,
                isPlaying = true,
                isKeyguardLocked = false,
                suppressedInFullLyrics = false,
                lyricLine = "   ",
            ),
        )
    }

    @Test
    fun backgroundTrackerExtractsOriginalLineOnlyWithoutRomajiOrTranslation() {
        val lines = listOf(
            LyricLine(
                timeMs = 10_000L,
                texts = listOf("誰帯我遠飛 找夢鄉", "中文译文不应出现"),
                romaji = "sui dai o yvn fei zao mong hoeng",
                translation = "谁带我远飞找梦乡",
            ),
            LyricLine(
                timeMs = 20_000L,
                texts = listOf("彼女は旅に出る"),
                romaji = "kanojo wa tabi ni deru",
                translation = "她踏上了旅程",
            ),
        )
        assertNull(BackgroundLyricsTracker.extractOriginalLyricLine(lines, 5_000L))
        assertEquals("誰帯我遠飛 找夢鄉", BackgroundLyricsTracker.extractOriginalLyricLine(lines, 12_000L))
        assertEquals("彼女は旅に出る", BackgroundLyricsTracker.extractOriginalLyricLine(lines, 21_500L))
    }

    @Test
    fun lockScreenAndBluetoothLyricsEmitIndependently() {
        val line = "自信可改变未来"
        // 双关不推送
        assertNull(BackgroundLyricsTracker.resolveSystemMetadataLyric(false, false, isBluetoothRoute = true, line))
        // 仅开锁屏歌词：无论是否连蓝牙都推送
        assertEquals(line, BackgroundLyricsTracker.resolveSystemMetadataLyric(true, false, isBluetoothRoute = false, line))
        assertEquals(line, BackgroundLyricsTracker.resolveSystemMetadataLyric(true, false, isBluetoothRoute = true, line))
        // 仅开车载与蓝牙歌词：非蓝牙外放时不推送，连接蓝牙外设后推送
        assertNull(BackgroundLyricsTracker.resolveSystemMetadataLyric(false, true, isBluetoothRoute = false, line))
        assertEquals(line, BackgroundLyricsTracker.resolveSystemMetadataLyric(false, true, isBluetoothRoute = true, line))
    }
}
