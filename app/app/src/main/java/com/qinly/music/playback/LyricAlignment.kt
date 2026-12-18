package com.qinly.music.playback

/** 同一分轨只用一次，时间有歧义时保留空缺。输入均按原文时间升序排列。 */
internal object LyricAlignment {
    private val punctuation = Regex("""[\s\p{P}\p{S}]""")
    private val han = Regex("""\p{IsHan}""")
    private val unit = Regex("""\p{IsHan}|[a-z]+|[^\s\p{Z}\p{P}]""")
    private val syllable = Regex("[a-zA-Z]+[1-9]?")
    private val space = Regex("""\s+""")

    private fun <T : Any> nearest(rows: List<T>, time: Long, tolerance: Long, stamp: (T) -> Long): T? {
        val result = rows.binarySearchBy(time, selector = stamp)
        fun unique(index: Int): T? {
            val row = rows[index]
            val at = stamp(row)
            if (rows.getOrNull(index - 1)?.let(stamp) == at || rows.getOrNull(index + 1)?.let(stamp) == at) return null
            return row
        }
        if (result >= 0) return unique(result)
        val index = -result - 1
        val left = rows.getOrNull(index - 1)
        val right = rows.getOrNull(index)
        val before = left?.let { time - stamp(it) } ?: Long.MAX_VALUE
        val after = right?.let { stamp(it) - time } ?: Long.MAX_VALUE
        return when {
            before == after || minOf(before, after) > tolerance -> null
            before < after -> unique(index - 1)
            else -> unique(index)
        }
    }

    private fun partner(
        line: LyricLine, originals: List<LyricLine>, candidates: List<LyricLine>, tolerance: Long,
    ): LyricLine? {
        val target = nearest(candidates, line.timeMs, tolerance, LyricLine::timeMs) ?: return null
        return target.takeIf { nearest(originals, it.timeMs, tolerance, LyricLine::timeMs) === line }
    }

    private fun LyricLine.complete(reading: String?, translated: String?): LyricLine {
        val roman = romaji?.takeIf(String::isNotBlank)
            ?: reading?.takeIf { it.isNotBlank() && it != primaryText }
        val extra = if (effectiveTranslation != null) translation
            else translated?.takeIf { it.isNotBlank() && it != primaryText }
        return if (roman == romaji && extra == translation) this else copy(romaji = roman, translation = extra)
    }

    fun attach(
        base: List<LyricLine>, readings: List<LyricLine>, translations: List<LyricLine>,
    ): List<LyricLine> {
        if (readings.isEmpty() && translations.isEmpty()) return base
        fun value(line: LyricLine, track: List<LyricLine>): String? =
            // 同刻完全相同的行已去重，多个不同片段不能擅自拼成一个音译。
            partner(line, base, track, 80L)?.texts?.singleOrNull()?.trim()
        return base.map { line -> line.complete(value(line, readings), value(line, translations)) }
    }

    private data class Phrase(val range: IntRange, val timeMs: Long)
    private data class Split(val range: IntRange, val timeMs: Long, val readings: List<String>)

    /** 一个来源只能在整句和分句、各次复唱中命中一处。原文有日文/韩文时，整首保留原字形。 */
    fun enrich(
        base: List<LyricLine>, other: List<LyricLine>, normalize: (String) -> String,
    ): List<LyricLine> {
        if (base.isEmpty() || other.isEmpty() ||
            (!Lyrics.hasRomaji(other) && !Lyrics.hasTranslation(other))) return base
        val protectOriginal = LyricDisplay.hasJapaneseOrKoreanOriginal(base) ||
            LyricDisplay.hasJapaneseOrKoreanOriginal(other)
        fun text(line: LyricLine) = OnlineArtwork.normalize(
            if (protectOriginal) line.primaryText else normalize(line.primaryText)
        )
        fun key(text: String) = OnlineArtwork.foldForMatch(text).replace(punctuation, "")
        val texts = base.map(::text)
        val keys = texts.map(::key)
        val candidates = other.groupBy { key(text(it)) }
        val phrases = mutableMapOf<String, MutableList<Phrase>>()
        val canSplit = !protectOriginal && Lyrics.hasRomaji(other) && keys.any(han::containsMatchIn)
        for (start in base.indices) {
            var combined = ""
            for (end in start..minOf(base.lastIndex, start + if (canSplit) 3 else 0)) {
                if (keys[end].isEmpty() || base[end].timeMs - base[start].timeMs > 8_000) break
                combined += keys[end]
                if (combined !in candidates || (end > start && !han.containsMatchIn(combined))) continue
                phrases.getOrPut(combined) { mutableListOf() }.add(Phrase(start..end, base[start].timeMs))
            }
        }
        val matches = arrayOfNulls<LyricLine>(base.size)
        val splits = mutableListOf<Split>()
        for ((key, group) in phrases) {
            val sources = candidates.getValue(key)
            for (phrase in group) {
                val hit = nearest(sources, phrase.timeMs, 4_000L, LyricLine::timeMs) ?: continue
                if (nearest(group, hit.timeMs, 4_000L, Phrase::timeMs) !== phrase) continue
                val range = phrase.range
                if (range.first == range.last) {
                    matches[range.first] = hit
                } else {
                    val parts = splitReadings(range.map { texts[it] }, text(hit), hit.romaji) ?: continue
                    splits.add(Split(range, hit.timeMs, parts))
                }
            }
        }
        resolveConflicts(matches, splits)
        // 统计正文覆盖率而非新增音译数，已有双语歌词只缺一句时也允许补齐。
        if (matches.count { it != null } * 10 < minOf(base.size, other.size) * 3) return base
        return base.mapIndexed { i, line ->
            val candidate = matches[i] ?: return@mapIndexed line
            line.complete(candidate.romaji, candidate.effectiveTranslation)
        }
    }

    /** 一字一音，英文逐词核对，保留音源大小写和声调。整句译文没有分界，不拆译文。 */
    private fun splitReadings(rows: List<String>, source: String, reading: String?): List<String>? {
        val tokens = reading?.trim()?.split(space) ?: return null
        fun units(text: String) = unit.findAll(text).map { it.value }.toList()
        val parts = rows.map(::units)
        val expected = parts.flatten()
        if (tokens.size != expected.size || expected != units(source)) return null
        for ((i, word) in expected.withIndex()) {
            if (han.matches(word)) {
                if (!syllable.matches(tokens[i])) return null
            } else if (word.first() !in 'a'..'z' || !word.equals(tokens[i], ignoreCase = true)) return null
        }
        var offset = 0
        return parts.map { part ->
            val start = offset
            offset += part.size
            tokens.subList(start, offset).joinToString(" ")
        }
    }

    /** 检查整个时间序列，不能只看相邻两句，交叉可能跨越多个分句。 */
    private class TimeBounds(size: Int, timeAt: (Int) -> Long?) {
        private val previous = LongArray(size)
        private val next = LongArray(size)

        init {
            var latest = Long.MIN_VALUE
            var earliest = Long.MAX_VALUE
            for (i in 0 until size) {
                previous[i] = latest
                latest = maxOf(latest, timeAt(i) ?: Long.MIN_VALUE)
                val j = size - 1 - i
                next[j] = earliest
                earliest = minOf(earliest, timeAt(j) ?: Long.MAX_VALUE)
            }
        }

        fun allows(time: Long, start: Int, end: Int = start) = time > previous[start] && time < next[end]
    }

    /** 整句优先。两个合句争同一行时都不拆，跨越已匹配时间的合句也不使用。 */
    private fun resolveConflicts(matches: Array<LyricLine?>, splits: List<Split>) {
        val wholeOrder = TimeBounds(matches.size) { matches[it]?.timeMs }
        val claims = IntArray(matches.size)
        val eligible = splits.filter { split ->
            split.range.none { matches[it] != null } &&
                wholeOrder.allows(split.timeMs, split.range.first, split.range.last)
        }
        for (split in eligible) for (i in split.range) claims[i]++
        for (i in matches.indices) {
            val time = matches[i]?.timeMs ?: continue
            if (!wholeOrder.allows(time, i)) matches[i] = null
        }
        val unique = eligible.filter { split -> split.range.all { claims[it] == 1 } }.sortedBy { it.range.first }
        val splitOrder = TimeBounds(unique.size) { unique[it].timeMs }
        for ((index, split) in unique.withIndex()) {
            if (!splitOrder.allows(split.timeMs, index)) continue
            for ((part, i) in split.range.withIndex()) {
                matches[i] = LyricLine(split.timeMs, emptyList(), romaji = split.readings[part])
            }
        }
    }
}
