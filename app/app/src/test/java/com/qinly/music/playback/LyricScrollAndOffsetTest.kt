package com.qinly.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricScrollAndOffsetTest {

    @Test
    fun recenterPolicyAlwaysIncrementsTickOnTimeoutAndTap() {
        assertEquals(1_200L, LyricScrollPolicy.RECENTER_DELAY_MS)
        var state = LyricRecenterState()
        assertFalse(state.browsing)
        assertEquals(0, state.recenterTick)

        // 用户拖动进入浏览态
        state = state.onUserScrollStart()
        assertTrue(state.browsing)
        assertEquals(0, state.recenterTick)

        // 松手停稳 1.2s 到期：退出浏览态且递增 tick，即使暂停态行号未变也必触发平滑回正
        state = state.onIdleRecenterTimeout()
        assertFalse(state.browsing)
        assertEquals(1, state.recenterTick)

        // 再次拖动后点击某句歌词：立即退出浏览态并递增 tick
        state = state.onUserScrollStart().onTapLine()
        assertFalse(state.browsing)
        assertEquals(2, state.recenterTick)

        // 顶栏定位按钮主动回跟同样递增 tick
        state = state.onUserScrollStart().onManualRecenter()
        assertFalse(state.browsing)
        assertEquals(3, state.recenterTick)
    }

    @Test
    fun offsetStepClampingAndSeekInversionAreConsistent() {
        // 正偏移：歌词提前 1.5s 显示；播放到 10.0s 时应高亮 11.5s 的句子
        val offset = LyricScrollPolicy.stepOffset(0L, 1_500L)
        assertEquals(1_500L, offset)
        assertEquals("+1.5s", LyricScrollPolicy.formatOffsetSeconds(offset))
        assertEquals(11_500L, LyricScrollPolicy.effectivePositionMs(10_000L, offset))
        // 点击 11.5s 的句子应精准跳播到真实音频 10.0s
        assertEquals(10_000L, LyricScrollPolicy.seekTargetForLine(11_500L, offset))

        // 负偏移：歌词延后 1.0s 显示；点击 0.5s 句子反算不越界，安全夹紧到 0ms
        val neg = LyricScrollPolicy.stepOffset(0L, -1_000L)
        assertEquals("-1.0s", LyricScrollPolicy.formatOffsetSeconds(neg))
        assertEquals(9_000L, LyricScrollPolicy.effectivePositionMs(10_000L, neg))
        assertEquals(1_500L, LyricScrollPolicy.seekTargetForLine(500L, neg))
        assertEquals(0L, LyricScrollPolicy.effectivePositionMs(200L, neg))

        // 极端偏移夹紧在 [-30s, +30s]
        assertEquals(30_000L, LyricScrollPolicy.stepOffset(29_800L, 500L))
        assertEquals(-30_000L, LyricScrollPolicy.stepOffset(-29_800L, -500L))
        assertEquals("0.0s", LyricScrollPolicy.formatOffsetSeconds(0L))
    }
}
