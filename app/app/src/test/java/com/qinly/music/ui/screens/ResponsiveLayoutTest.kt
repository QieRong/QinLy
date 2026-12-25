package com.qinly.music.ui.screens

import com.qinly.music.i18n.AppLanguage
import com.qinly.music.i18n.listeningStats
import com.qinly.music.ui.components.VersionHistoryData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResponsiveLayoutTest {

    @Test fun themeSegmentsStayHorizontalWhenFitsAndStackOnlyWhenOverflowing() {
        val checkPx = 54
        val gapPx = 12
        val minTouchPx = 144
        val regularPadPx = 48
        val compactPadPx = 12
        val safetyPx = 2
        val texts = listOf(168, 84, 84) // 如「跟随系统 / 浅色 / 深色」

        // 充裕宽度：常规内边距横排，且三项总宽 + 间距恰好等于可用宽度
        val roomy = computeSegmentedLayout(texts, 900, checkPx, gapPx, minTouchPx, regularPadPx, compactPadPx, safetyPx)
        assertFalse(roomy.stacked)
        assertFalse(roomy.compact)
        assertEquals(900 - gapPx * 2, roomy.itemWidthsPx.sum())
        roomy.itemWidthsPx.forEachIndexed { idx, w ->
            assertTrue(w >= maxOf(minTouchPx, texts[idx] + safetyPx + checkPx + regularPadPx))
        }

        // 常规内边距恰好超 1px 时降级紧凑内边距横排，不提前竖排
        val regularNeeded = texts.sumOf { maxOf(minTouchPx, it + safetyPx + checkPx + regularPadPx) } + gapPx * 2
        val compactFit = computeSegmentedLayout(texts, regularNeeded - 1, checkPx, gapPx, minTouchPx, regularPadPx, compactPadPx, safetyPx)
        assertFalse(compactFit.stacked)
        assertTrue(compactFit.compact)
        assertEquals(regularNeeded - 1 - gapPx * 2, compactFit.itemWidthsPx.sum())

        // 紧凑内边距恰好装下临界点：保持横排
        val compactNeeded = texts.sumOf { maxOf(minTouchPx, it + safetyPx + checkPx + compactPadPx) } + gapPx * 2
        val edgeFit = computeSegmentedLayout(texts, compactNeeded, checkPx, gapPx, minTouchPx, regularPadPx, compactPadPx, safetyPx)
        assertFalse(edgeFit.stacked)
        assertTrue(edgeFit.compact)
        assertEquals(compactNeeded - gapPx * 2, edgeFit.itemWidthsPx.sum())

        // 比紧凑临界少 1px：整组切竖排
        val overflow = computeSegmentedLayout(texts, compactNeeded - 1, checkPx, gapPx, minTouchPx, regularPadPx, compactPadPx, safetyPx)
        assertTrue(overflow.stacked)
        assertTrue(overflow.itemWidthsPx.isEmpty())
    }

    @Test fun agreementButtonsRespectExactBoundaryAcrossLanguages() {
        val pad = 84 // 28dp @ 3x
        val gap = 30 // 10dp @ 3x
        val minBtn = 192 // 64dp @ 3x
        val left = 270
        val right = 240
        val exactThreshold = maxOf(minBtn, left + pad) + maxOf(minBtn, right + pad) + gap

        val fits = computeAgreementButtonsLayout(left, right, exactThreshold, pad, gap, minBtn)
        assertFalse(fits.stacked)
        assertEquals(left + pad, fits.leftMinPx)
        assertEquals(right + pad, fits.rightMinPx)

        val tight = computeAgreementButtonsLayout(left, right, exactThreshold - 1, pad, gap, minBtn)
        assertTrue(tight.stacked)
    }

    @Test fun matrixSimulationAcrossSixLocalesWidthsAndFontScalesNeverOverflows() {
        val density = 3f
        fun dp(v: Int) = (v * density).toInt()
        fun approxTextPx(text: String, fontScale: Float): Int {
            var base = 0
            for (ch in text) base += if (ch.code > 0x7F) 15 else 9
            return (base * fontScale * density).toInt()
        }

        val screenWidthsDp = listOf(320, 360, 390, 412, 480, 600, 800, 1024)
        val fontScales = listOf(1.0f, 1.15f, 1.3f, 1.5f, 2.0f)
        val langs = AppLanguage.entries.filterNot { it == AppLanguage.System }

        for (lang in langs) {
            val s = AppLanguage.stringsFor(lang.code)
            val themeLabels = listOf(s.systemTheme, s.lightTheme, s.darkTheme)
            for (widthDp in screenWidthsDp) {
                for (scale in fontScales) {
                    // 1. 主题三选项（扣除页面卡片与容器水平留白 72dp）
                    val segMaxPx = dp((widthDp - 72).coerceAtLeast(160))
                    val textPxs = themeLabels.map { approxTextPx(it, scale) }
                    val seg = computeSegmentedLayout(
                        textWidthsPx = textPxs,
                        maxWidthPx = segMaxPx,
                        checkPx = dp(18),
                        gapPx = dp(4),
                        minTouchPx = dp(48),
                        regularPaddingPx = dp(16),
                        compactPaddingPx = dp(4),
                    )
                    if (!seg.stacked) {
                        val pad = if (seg.compact) dp(4) else dp(16)
                        assertEquals(segMaxPx - dp(4) * 2, seg.itemWidthsPx.sum())
                        seg.itemWidthsPx.forEachIndexed { idx, w ->
                            assertTrue(w >= dp(48))
                            assertTrue(w >= textPxs[idx] + 2 + dp(18) + pad)
                        }
                    }

                    // 2. 协议双按钮（对话框限宽 520dp，扣除安全边距与内边距）
                    val dialogInnerDp = minOf(widthDp - 24, 520) - 32
                    val agreeMaxPx = dp(dialogInnerDp.coerceAtLeast(160))
                    val leftPx = approxTextPx(s.agreementDecline, scale)
                    val rightPx = approxTextPx(s.agreementContinue, scale)
                    val btn = computeAgreementButtonsLayout(
                        leftTextPx = leftPx,
                        rightTextPx = rightPx,
                        maxWidthPx = agreeMaxPx,
                        horizontalPaddingPx = dp(28),
                        gapPx = dp(10),
                        minButtonPx = dp(64),
                    )
                    if (!btn.stacked) {
                        assertTrue(btn.leftMinPx + btn.rightMinPx + dp(10) <= agreeMaxPx)
                        assertTrue(btn.leftMinPx >= leftPx + dp(28))
                        assertTrue(btn.rightMinPx >= rightPx + dp(28))
                    }

                    // 3. 听歌回顾三区间分段器（本月 / 近 90 天 / 累计）
                    val ls = s.listeningStats
                    val rangePxs = listOf(ls.rangeMonth, ls.range90Days, ls.rangeAll).map { approxTextPx(it, scale) }
                    val rangeSeg = computeSegmentedLayout(
                        textWidthsPx = rangePxs,
                        maxWidthPx = dp((widthDp - 40).coerceAtLeast(160)),
                        checkPx = dp(20),
                        gapPx = dp(4),
                        minTouchPx = dp(48),
                        regularPaddingPx = dp(16),
                        compactPaddingPx = dp(6),
                    )
                    if (!rangeSeg.stacked) {
                        val pad = if (rangeSeg.compact) dp(6) else dp(16)
                        rangeSeg.itemWidthsPx.forEachIndexed { idx, w ->
                            assertTrue(w >= dp(48))
                            assertTrue(w >= rangePxs[idx] + 2 + dp(20) + pad)
                        }
                    }

                    // 4. 新建歌单弹窗双按钮（取消 / 创建）
                    val nameDialogInnerDp = minOf(widthDp - 32, 420) - 40
                    val nameBtn = computeAgreementButtonsLayout(
                        leftTextPx = approxTextPx(s.cancel, scale),
                        rightTextPx = approxTextPx(s.createPlaylist, scale),
                        maxWidthPx = dp(nameDialogInnerDp.coerceAtLeast(140)),
                        horizontalPaddingPx = dp(24),
                        gapPx = dp(10),
                        minButtonPx = dp(64),
                    )
                    if (!nameBtn.stacked) {
                        assertTrue(nameBtn.leftMinPx + nameBtn.rightMinPx + dp(10) <= dp(nameDialogInnerDp.coerceAtLeast(140)))
                    }
                }
            }
        }
    }

    @Test fun versionHistoryAndStringsKeepSixLocalesWithoutCommercialPlatformNames() {
        val forbidden = listOf("网易", "酷狗", "酷我", "QQ音乐", "咪咕", "NetEase", "Kugou", "Kuwo", "Migu")
        for (lang in AppLanguage.entries.filterNot { it == AppLanguage.System }) {
            val s = AppLanguage.stringsFor(lang.code)
            assertTrue(s.systemTheme.isNotBlank() && s.lightTheme.isNotBlank() && s.darkTheme.isNotBlank())
            assertTrue(s.agreementDecline.isNotBlank() && s.agreementContinue.isNotBlank())
            val notes = VersionHistoryData.notesFor(lang.code)
            assertEquals("v0.7.0.3", notes.first().version)
            assertTrue(notes.any { it.version == "v0.7.0.1" })
            assertTrue(notes.any { it.version == "v0.6.1.0" })
            assertTrue(notes.any { it.version == "v0.6.0.0" })
            assertTrue(notes.all { Regex("""^v\d+\.\d+\.\d+\.\d+$""").matches(it.version) })
            assertTrue(notes.first().highlights.size >= 2)
            for (note in notes) {
                for (line in note.highlights) {
                    for (word in forbidden) {
                        assertFalse("Found forbidden '$word' in ${lang.code}/${note.version}: $line", line.contains(word, ignoreCase = true))
                    }
                }
            }
        }
    }
}
