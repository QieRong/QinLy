package com.qinly.music.playback

import com.qinly.music.data.Track
import java.util.Locale
import kotlin.math.abs

/**
 * 搜索结果与本地曲库的严格匹配器。
 *
 * 必须同时满足：歌名规范化一致 + 艺人规范化一致 + 时长偏差在 3 秒以内，
 * 避免把搜索返回的不同版本（如翻唱、Live 或剪辑短版）误判为本地已有原版。
 */
internal object LocalTrackMatcher {

    internal const val MAX_DURATION_DIFF_MS = 3_000L

    private val whitespace = Regex("""\s+""")
    private val artistSplit = Regex("""\s*(?:[/,&、+]|feat\.?|ft\.?)\s*""", RegexOption.IGNORE_CASE)

    internal fun isSameDuration(aMs: Long, bMs: Long): Boolean =
        aMs > 0L && bMs > 0L && abs(aMs - bMs) <= MAX_DURATION_DIFF_MS

    internal fun normalizeText(raw: String): String = raw
        .trim()
        .replace('（', '(')
        .replace('）', ')')
        .replace('’', '\'')
        .replace('‘', '\'')
        .replace('“', '"')
        .replace('”', '"')
        .replace(whitespace, " ")
        .lowercase(Locale.ROOT)

    private fun artistTokens(raw: String): Set<String> = normalizeText(raw)
        .split(artistSplit)
        .map(String::trim)
        .filter(String::isNotEmpty)
        .toSet()

    internal fun isSameRecording(online: Track, local: Track): Boolean {
        if (!isSameDuration(online.durationMs, local.durationMs)) return false
        val onlineTitle = normalizeText(online.title)
        val localTitle = normalizeText(local.title)
        if (onlineTitle.isEmpty() || onlineTitle != localTitle) return false
        val onlineArtist = normalizeText(online.artist)
        val localArtist = normalizeText(local.artist)
        if (onlineArtist.isEmpty() || localArtist.isEmpty()) return false
        if (onlineArtist == localArtist) return true
        val onlineTokens = artistTokens(online.artist)
        val localTokens = artistTokens(local.artist)
        return onlineTokens.isNotEmpty() && onlineTokens == localTokens
    }

    /** 曲库变更时在后台创建一次。输入新词和翻页都复用同一份索引。 */
    class Index(localTracks: List<Track>) {
        private val byTitle = localTracks.groupBy { normalizeText(it.title) }

        fun matchOnlineIds(onlineTracks: List<Track>): Set<String> = buildSet {
            if (byTitle.isEmpty()) return@buildSet
            for (online in onlineTracks) {
                if (online.durationMs <= 0L) continue
                val candidates = byTitle[normalizeText(online.title)] ?: continue
                if (candidates.any { isSameRecording(online, it) }) add(online.id)
            }
        }
    }

    fun matchOnlineIds(onlineTracks: List<Track>, localTracks: List<Track>): Set<String> =
        Index(localTracks).matchOnlineIds(onlineTracks)
}
