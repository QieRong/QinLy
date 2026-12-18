package com.qinly.music.playback

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class LyricSplitTest {
    private fun line(ms: Long, text: String, reading: String? = null) = LyricLine(ms, listOf(text), reading)

    private val normalize by lazy {
        LyricDisplay.readNormalizer { File("src/main/assets/opencc", it).inputStream() }
    }

    @Test
    fun repeatedCompoundsMatchAcrossScriptsWithoutFillingAnUnmatchedEnglishEnding() {
        // 复现无声调音译 6+3、4+4 分句与缺少英文尾词的候选。正文和时间仅作合成测试。
        fun phrases(offset: Long) = listOf(
            line(offset, "猫在天上画画"), line(offset + 1_200, "画天海"),
            line(offset + 2_900, "天海天海"), line(offset + 4_000, "海天海天"),
            line(offset + 5_200, "天上海底 wow"),
        )
        val base = phrases(1_000) + phrases(21_000)
        val sources = listOf(1_300L, 21_400L).flatMap { time ->
            listOf(
                line(time, "貓在天上畫畫，畫天海", "maau zoi tin soeng waa waa waa tin hoi"),
                line(time + 2_900, "天海天海海天海天", "tin hoi tin hoi hoi tin hoi tin"),
                line(time + 5_200, "天上海底", "tin soeng hoi dai"),
            )
        }
        val merged = Lyrics.mergeAuxFrom(base, sources, normalize)
        val expected = listOf("maau zoi tin soeng waa waa", "waa tin hoi", "tin hoi tin hoi", "hoi tin hoi tin", null)
        assertEquals(expected + expected, merged.map { it.romaji })
        assertEquals(base, merged.map { it.copy(romaji = null) })
    }

    @Test
    fun oneKanaLineProtectsTheEntireJapaneseOriginalInEitherVersion() {
        val base = listOf(line(1_000, "夢"), line(2_000, "空"), line(3_000, "海"))
        val source = listOf(line(1_000, "梦", "yume"), line(2_000, "空", "sora"), line(3_000, "海", "umi"))
        val kana = line(4_000, "かな")
        assertEquals("yume", Lyrics.mergeAuxFrom(base, source, normalize).first().romaji)
        for ((original, other) in listOf(base + kana to source, base to source + kana)) {
            val actual = Lyrics.mergeAuxFrom(original, other, normalize)
            assertEquals(listOf(null, "sora", "umi"), actual.take(3).map { it.romaji })
            assertEquals(original, actual.map { it.copy(romaji = null) })
        }
    }

    @Test
    fun threeShortPhrasesEndInOneEnglishWord() {
        // 按反馈里的三行构造时间轴及候选，保留每一行的原始时间。
        val base = listOf(line(1_200, "不要让我"), line(2_810, "一败涂地"), line(4_500, "输得更多 wow"))
        val source = line(1_820, "不要让我，一败涂地，输得更多 WOW", "bat jiu joeng ngo jat baai tou dei syu dak gang do wow")
        val expected = listOf(
            base[0].copy(romaji = "bat jiu joeng ngo"),
            base[1].copy(romaji = "jat baai tou dei"),
            base[2].copy(romaji = "syu dak gang do wow"),
        )
        assertEquals(expected, Lyrics.mergeAuxFrom(base, listOf(source)))
    }

    @Test
    fun validateEveryEnglishWordBeforeAssigningAnyPart() {
        val base = listOf(line(1_000, "天 Hey"), line(2_000, "海 wow"))
        val source = line(1_100, "天 hey 海 WOW", "tin1 HEY hoi2 wow")
        assertEquals(listOf("tin1 HEY", "hoi2 wow"), Lyrics.mergeAuxFrom(base, listOf(source)).map { it.romaji })
        for (wrong in listOf("tin1 hey hoi2", "tin1 hey hoi2 wo w", "tin1 hey hoi2 no", "tin1 wow hoi2 hey")) {
            assertEquals(wrong, base, Lyrics.mergeAuxFrom(base, listOf(source.copy(romaji = wrong))))
        }
    }

    @Test
    fun wordBoundariesMustAlsoMatchTheCandidateText() {
        val base = listOf(line(1_000, "天"), line(2_000, "海 go on"))
        val source = line(1_100, "天海 goon", "tin1 hoi2 go on")
        assertEquals(base, Lyrics.mergeAuxFrom(base, listOf(source)))
    }

    @Test
    fun splitPreservesExistingFieldsAndNeverCopiesWholeTranslationOntoOnePart() {
        val base = listOf(
            LyricLine(1_000, listOf("天", "Sky"), romaji = "manual"),
            line(2_000, "地").copy(translation = "Earth"),
            line(3_000, "海"),
        )
        val source = line(1_000, "天地海", "tin1 dei6 hoi2").copy(translation = "整句的翻译")
        val expected = listOf(base[0], base[1].copy(romaji = "dei6"), base[2].copy(romaji = "hoi2"))
        assertEquals(expected, Lyrics.mergeAuxFrom(base, listOf(source)))
    }

    @Test
    fun closerRepeatedSpanReservesItsOwnReading() {
        val base = listOf(line(1_000, "天"), line(1_500, "地"), line(2_000, "天"), line(2_500, "地"))
        val source = line(2_000, "天地", "tin1 dei6")
        assertEquals(listOf(null, null, "tin1", "dei6"), Lyrics.mergeAuxFrom(base, listOf(source)).map { it.romaji })
        assertEquals(base, Lyrics.mergeAuxFrom(base, listOf(source.copy(timeMs = 1_500))))
        val both = listOf(line(1_020, "天地", "tin dei"), source)
        assertEquals(listOf("tin", "dei", "tin1", "dei6"), Lyrics.mergeAuxFrom(base, both).map { it.romaji })
    }

    @Test
    fun fullLineAndSplitCompeteForTheSameSourceByTime() {
        val base = listOf(line(1_000, "天"), line(1_500, "地"), line(2_000, "天地"))
        val source = line(1_000, "天地", "tin1 dei6")
        assertEquals(listOf("tin1", "dei6", null), Lyrics.mergeAuxFrom(base, listOf(source)).map { it.romaji })
        assertEquals(base, Lyrics.mergeAuxFrom(base, listOf(source.copy(timeMs = 1_500))))
        val full = Lyrics.mergeAuxFrom(base, listOf(source.copy(timeMs = 2_000)))
        assertEquals(listOf(null, null, "tin1 dei6"), full.map { it.romaji })
    }

    @Test
    fun twoCandidateTimestampsMustHaveOneNearestWinner() {
        val base = listOf(line(1_000, "天"), line(2_000, "地"))
        val early = line(970, "天地", "tin dei")
        val late = line(1_030, "天地", "tin1 dei6")
        assertEquals(base, Lyrics.mergeAuxFrom(base, listOf(early, late)))
        assertEquals(base, Lyrics.mergeAuxFrom(base, listOf(early, late.copy(timeMs = 970))))
        val nearest = Lyrics.mergeAuxFrom(base, listOf(early, late.copy(timeMs = 1_020)))
        assertEquals(listOf("tin1", "dei6"), nearest.map { it.romaji })
    }

    @Test
    fun competingSplitsCannotClaimTheSameLineOrPrefix() {
        val base = listOf(line(1_000, "天"), line(2_000, "地"), line(3_000, "海"))
        val first = line(1_000, "天地", "tin1 dei6")
        assertEquals(base, Lyrics.mergeAuxFrom(base, listOf(first, line(2_000, "地海", "dei6 hoi2"))))
        assertEquals(base, Lyrics.mergeAuxFrom(base, listOf(first, line(1_060, "天地海", "tin1 dei6 hoi2"))))
    }

    @Test
    fun splitMustNotCrossTheNextMatchedLineOrOverlapItsText() {
        val base = listOf(line(1_000, "天"), line(2_000, "地"), line(3_000, "海"))
        val exact = line(3_000, "海", "hoi2")
        val expected = listOf(base[0], base[1], exact)
        assertEquals(expected, Lyrics.mergeAuxFrom(base, listOf(exact, line(3_010, "天地", "tin1 dei6"))))
        assertEquals(expected, Lyrics.mergeAuxFrom(base, listOf(line(1_000, "天地海", "tin1 dei6 hoi2"), exact)))
    }

    @Test
    fun disjointCompoundsCannotCrossAnEntireVerse() {
        val base = "天地山海風雨日月".mapIndexed { i, word -> line(1_000L + 300L * i, word.toString()) }
        val reversed = listOf(
            line(1_000, "風雨", "fung jyu"), line(1_500, "日月", "jat jyut"),
            line(2_000, "天地", "tin dei"), line(2_500, "山海", "saan hoi"),
        )
        assertEquals(base, Lyrics.mergeAuxFrom(base, reversed))
    }

    @Test
    fun rejectDistantMismatchedAndNonSyllabicPhrases() {
        val base = listOf(line(1_000, "天"), line(2_000, "地"))
        val source = line(1_000, "天地", "tin1 dei6")
        assertEquals(base, Lyrics.mergeAuxFrom(base, listOf(source.copy(timeMs = 5_001))))
        val far = listOf(base[0], base[1].copy(timeMs = 9_001))
        assertEquals(far, Lyrics.mergeAuxFrom(far, listOf(source)))
        assertEquals(base, Lyrics.mergeAuxFrom(base, listOf(line(1_000, "天海", "tin1 hoi2"))))
        assertEquals(base, Lyrics.mergeAuxFrom(base, listOf(source.copy(romaji = "tin1 ?"))))
        assertEquals(base, Lyrics.mergeAuxFrom(base, listOf(source, line(3_000, "かな", "ka na"))))
    }
}
