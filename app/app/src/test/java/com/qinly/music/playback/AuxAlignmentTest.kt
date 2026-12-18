package com.qinly.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 全部为自造短句，覆盖分轨解析、跨版本合并与标准 LRC 写回。 */
class AuxAlignmentTest {

    @Test
    fun conflictingJyutpingAtOneTimestampIsNotJoinedOrCarriedToAnotherLine() {
        val encoded = Lyrics.encodeTracks(
            "[00:01.000]天\n[00:02.000]地\n[00:03.000]海",
            "[00:01.000]tin1\n[00:01.000]dei6\n[00:03.000]hoi2",
        )
        val lines = Lyrics.fromEmbedded(encoded).timed
        assertEquals(listOf("天", "地", "海"), lines.map { it.primaryText })
        assertEquals(listOf(null, null, "hoi2"), lines.map { it.romaji })
    }

    @Test
    fun nearbyJapaneseLinesDoNotShareTheFirstRomanizationInTheWindow() {
        val base = Lyrics.parseLrc("[00:10.000]空\n[00:10.100]海")
        val lines = Lyrics.attachAuxTracks(base, "[00:10.030]sora\n[00:10.110]umi", null)
        assertEquals(listOf("sora", "umi"), lines.map { it.romaji })
        assertEquals(listOf(10_000L, 10_100L), lines.map { it.timeMs })
    }

    @Test
    fun multiplePhrasesOnOnePhysicalLineKeepTheirOwnTimestamps() {
        val lines = Lyrics.parseLrc("[00:01.00]tin1[00:02.00]dei6")
        assertEquals(listOf(1_000L, 2_000L), lines.map { it.timeMs })
        assertEquals(listOf("tin1", "dei6"), lines.map { it.primaryText })
    }

    @Test
    fun offsetSourceCannotReuseThePreviousLineForAMissingFinalPhrase() {
        val base = Lyrics.parseLrc("[00:01.000]天\n[00:02.000]地\n[00:03.000]海")
        val online = listOf(
            LyricLine(2_000, listOf("天"), romaji = "tin1"),
            LyricLine(3_000, listOf("地"), romaji = "dei6"),
        )
        val merged = Lyrics.mergeAuxFrom(base, online)
        assertEquals(listOf("tin1", "dei6", null), merged.map { it.romaji })
        assertEquals(base.map { it.timeMs }, merged.map { it.timeMs })
    }

    @Test
    fun exactMatchForNextLineIsReservedBeforeNearbyMatchesInEachTrack() {
        val base = Lyrics.parseLrc("[00:04.000]空\n[00:04.060]海")
        val lines = Lyrics.attachAuxTracks(
            base,
            "[00:04.060]umi",
            "[00:03.990]天空\n[00:04.060]大海",
        )
        assertEquals(listOf(null, "umi"), lines.map { it.romaji })
        assertEquals(listOf("天空", "大海"), lines.map { it.effectiveTranslation })
    }

    @Test
    fun equallyCloseCandidatesAreAmbiguous() {
        val base = Lyrics.parseLrc("[00:01.000]空")
        val lines = Lyrics.attachAuxTracks(base, "[00:00.960]umi\n[00:01.040]sora", null)
        assertNull(lines.single().romaji)
    }

    @Test
    fun oneCandidateEquidistantFromTwoOriginalLinesIsNotAssignedArbitrarily() {
        val base = Lyrics.parseLrc("[00:01.000]空\n[00:01.100]海")
        val lines = Lyrics.attachAuxTracks(base, "[00:01.050]sora", null)
        assertEquals(listOf(null, null), lines.map { it.romaji })
    }

    @Test
    fun nearestUniqueMatchWinsOnlyWithinEightyMilliseconds() {
        val base = Lyrics.parseLrc("[00:01.000]山\n[00:02.000]空\n[00:03.000]海")
        val romanization = "[00:00.930]kawa\n[00:01.010]yama\n[00:02.080]sora\n[00:03.081]umi"
        val lines = Lyrics.attachAuxTracks(base, romanization, null)
        assertEquals(listOf("yama", "sora", null), lines.map { it.romaji })
    }

    @Test
    fun existingRomanizationAndBothTranslationFormatsArePreservedOnEnrichment() {
        val base = listOf(
            LyricLine(1_000, listOf("空"), romaji = "sora", translation = "天空"),
            LyricLine(2_000, listOf("海", "大海")),
            LyricLine(3_000, listOf("山"), romaji = "yama"),
        )
        val online = listOf(
            LyricLine(1_000, listOf("空"), romaji = "so ra", translation = "苍穹"),
            LyricLine(2_000, listOf("海"), romaji = "umi", translation = "海洋"),
            LyricLine(3_000, listOf("山"), romaji = "ya ma", translation = "山峰"),
        )
        val expected = listOf(base[0], base[1].copy(romaji = "umi"), base[2].copy(translation = "山峰"))
        assertEquals(expected, Lyrics.mergeAuxFrom(base, online))
        val attached = Lyrics.attachAuxTracks(
            base,
            "[00:01.00]so ra\n[00:02.00]umi\n[00:03.00]ya ma",
            "[00:01.00]苍穹\n[00:02.00]海洋\n[00:03.00]山峰",
        )
        assertEquals(expected, attached)
    }

    @Test
    fun mismatchedJapaneseTextIsNotAcceptedEvenAtAnExactOrNearbyTime() {
        val base = Lyrics.parseLrc("[00:01.00]空\n[00:02.00]海\n[00:03.00]山\n[00:04.00]川")
        val online = listOf(
            LyricLine(1_000, listOf("空"), romaji = "sora"),
            LyricLine(2_000, listOf("風"), romaji = "kaze", translation = "风"),
            LyricLine(3_120, listOf("雨"), romaji = "ame", translation = "雨水"),
            LyricLine(4_000, listOf("川"), romaji = "kawa"),
        )
        val merged = Lyrics.mergeAuxFrom(base, online)
        assertEquals(listOf("sora", null, null, "kawa"), merged.map { it.romaji })
        assertNull(merged[1].effectiveTranslation)
        assertNull(merged[2].effectiveTranslation)
    }

    @Test
    fun repeatedOriginalCannotStealTheOnlyMatchingAuxiliaryFromTheExactOccurrence() {
        val base = Lyrics.parseLrc("[00:01.00]天\n[00:02.00]天\n[00:03.00]海")
        val online = listOf(
            LyricLine(2_000, listOf("天"), romaji = "tin1"),
            LyricLine(3_000, listOf("海"), romaji = "hoi2"),
        )
        val merged = Lyrics.mergeAuxFrom(base, online)
        assertEquals(listOf(null, "tin1", "hoi2"), merged.map { it.romaji })
    }

    @Test
    fun repeatedTimestampPrefixesAndBilingualRowsRemainValid() {
        val base = Lyrics.parseLrc("[00:01.00][00:02.00]空\n[00:01.00][00:02.00]天空")
        assertEquals(listOf(1_000L, 2_000L), base.map { it.timeMs })
        val lines = Lyrics.attachAuxTracks(base, "[00:01.00][00:02.00]sora\n[00:02.00]sora", null)
        assertEquals(listOf("sora", "sora"), lines.map { it.romaji })
        assertEquals(listOf("空", "空"), lines.map { it.primaryText })
        assertEquals(listOf("天空", "天空"), lines.map { it.effectiveTranslation })
    }

    @Test
    fun standardLrcKeepsDistinctMillisecondTimestampsOnRoundTrip() {
        val original = listOf(
            LyricLine(61_231L, listOf("空", "天空")),
            LyricLine(61_239L, listOf("海", "大海")),
        )
        val lrc = Lyrics.formatTimedLrc(original)
        assertTrue(lrc.contains("[01:01.231]空"))
        assertTrue(lrc.contains("[01:01.239]大海"))
        assertEquals(original, Lyrics.parseLrc(lrc))
    }
}
