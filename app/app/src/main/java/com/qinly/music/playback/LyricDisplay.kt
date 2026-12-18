package com.qinly.music.playback

import android.content.Context
import com.qinly.music.data.AppPrefs
import com.qinly.music.i18n.AppLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream

internal object LyricDisplay {
    private val kanaOrHangul = Regex("""[\p{IsHiragana}\p{IsKatakana}\p{IsHangul}]""")
    private var cachedNormalizer: ((String) -> String)? = null

    fun hasJapaneseOrKoreanOriginal(lines: List<LyricLine>): Boolean =
        lines.any { it.primaryText.contains(kanaOrHangul) }

    /** 对齐仅转换比对键，与显示语言无关，不写回用户原文。 */
    suspend fun matchNormalizer(context: Context): (String) -> String = withContext(Dispatchers.IO) {
        synchronized(this@LyricDisplay) {
            cachedNormalizer ?: readNormalizer { context.assets.open("opencc/$it") }
                .also { cachedNormalizer = it }
        }
    }

    suspend fun simplified(context: Context, lyrics: TrackLyrics): TrackLyrics = withContext(Dispatchers.Default) {
        if (!AppLanguage.preferSimplifiedLyrics(AppPrefs.lang(context))) return@withContext lyrics
        val normalize = matchNormalizer(context)
        val protectOriginal = hasJapaneseOrKoreanOriginal(lyrics.timed)
        val timed = lyrics.timed.map { line ->
            line.copy(
                texts = line.texts.mapIndexed { index, text ->
                    if (protectOriginal && index == 0) text else normalize(text)
                },
                translation = line.translation?.let(normalize),
            )
        }
        val plain = if (lyrics.plain.any { it.contains(kanaOrHangul) }) lyrics.plain
            else lyrics.plain.map(normalize)
        lyrics.copy(timed = timed, plain = plain)
    }

    internal fun readNormalizer(open: (String) -> InputStream): (String) -> String {
        val words = buildMap {
            for (file in listOf("TSCharacters.txt", "TSPhrases.txt")) {
                open(file).bufferedReader().useLines { lines ->
                    for (line in lines) {
                        if (line.isBlank() || line.startsWith('#')) continue
                        val entry = line.split('\t', limit = 2)
                        put(entry[0], entry[1].substringBefore(' '))
                    }
                }
            }
        }
        val maxLength = words.keys.maxOf(String::length)
        return { text -> convert(text, words, maxLength) }
    }

    private fun convert(text: String, words: Map<String, String>, maxLength: Int): String {
        if (text.contains(kanaOrHangul)) return text
        return buildString(text.length) {
            var start = 0
            while (start < text.length) {
                var end = minOf(start + maxLength, text.length)
                var replacement: String? = null
                while (end > start) {
                    replacement = words[text.substring(start, end)]
                    if (replacement != null) break
                    end--
                }
                if (replacement != null) {
                    append(replacement)
                    start = end
                } else {
                    append(text[start++])
                }
            }
        }
    }
}
