package com.qinly.music.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class MiniSubtitleTest {
    @Test fun onlyActiveDesktopLyricsReplaceTheArtist() {
        assertEquals("当前句", miniSubtitle("歌手", true, true, " 当前句 "))
        for (enabled in listOf(true, false)) for (playing in listOf(true, false)) {
            if (!enabled || !playing) assertEquals("歌手", miniSubtitle("歌手", enabled, playing, "当前句"))
        }
    }

    @Test fun emptyPausedAndSwitchingStatesImmediatelyRestoreTheMetadata() {
        for (line in listOf(null, "", "  ")) {
            assertEquals("歌手 · 专辑", miniSubtitle("歌手 · 专辑", true, true, line))
        }
        repeat(10) {
            assertEquals("歌手", miniSubtitle("歌手", true, false, "前一首"))
            assertEquals("新句 $it", miniSubtitle("歌手", true, true, "新句 $it"))
        }
    }
}
