package com.qinly.music.playback

import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.abs

/**
 * 多轨歌词匹配选择器与扩展占位。
 * 公开版本仅启用开放社区歌词服务 LRCLIB，不内置商业平台抓包接口。
 */
internal object OnlineLyricsProviders {

    internal data class MultiTrackLrc(
        val primary: String,
        val romaji: String = "",
        val translated: String = "",
    )

    internal fun artistsMatch(wanted: Set<String>, credited: Set<String>): Boolean {
        fun key(name: String) = name.replace("\\'", "'").replace("'", "")
        val names = wanted.map(::key).filter(String::isNotBlank)
        return credited.any { key(it) in names }
    }

    /** 先核对录音。已有原文时，调用方按正文对齐后真正能补上的缺行打分。 */
    internal class AutoSelection(
        private val title: String,
        artist: String,
        private val seconds: Int,
        private val version: LyricVersion,
        private val score: ((TrackLyrics) -> Int)?,
    ) {
        private val wanted = OnlineArtwork.artistSet(artist)
        private val seen = mutableSetOf<String>()
        private var bestScore = if (score == null) -1 else 0
        var best: Pair<MultiTrackLrc, TrackLyrics>? = null
            private set
        val full: Boolean get() = seen.size >= 4

        fun matches(name: String, singer: String, durationMs: Long, album: String = ""): Boolean =
            durationMs > 0 && abs(durationMs - seconds * 1000L) <= 4_000L &&
                OnlineArtwork.titlesMatch(title, name) &&
                !version.hasTitleConflict(name) && !version.hasTitleConflict(album) &&
                (artistsMatch(wanted, OnlineArtwork.artistSet(singer)) || (wanted.isEmpty() && score != null))

        suspend fun consider(id: String, download: suspend () -> MultiTrackLrc?) {
            currentCoroutineContext().ensureActive()
            if (full || !seen.add(id)) return
            val raw = download() ?: return
            currentCoroutineContext().ensureActive()
            val primary = Lyrics.fromAutomatic(raw.primary, version)?.timed ?: return
            if (primary.isEmpty()) return
            val parsed = TrackLyrics(Lyrics.attachAuxTracks(primary, raw.romaji, raw.translated))
            val value = score?.invoke(parsed) ?: (parsed.timed.count { !it.romaji.isNullOrBlank() } +
                parsed.timed.count { it.effectiveTranslation != null })
            if (value > bestScore) {
                bestScore = value
                best = raw to parsed
            }
        }
    }

    suspend fun kugouAutoMatch(
        title: String,
        searchTitle: String,
        artist: String,
        seconds: Int,
        version: LyricVersion,
        score: ((TrackLyrics) -> Int)? = null,
        request: suspend (Uri, Int) -> OnlineLyrics.Response?,
    ): Pair<String, TrackLyrics>? = null

    suspend fun neteaseAutoMatch(
        title: String,
        searchTitle: String,
        artist: String,
        seconds: Int,
        version: LyricVersion,
        score: ((TrackLyrics) -> Int)? = null,
        request: suspend (Uri, Int) -> OnlineLyrics.Response?,
    ): Pair<MultiTrackLrc, TrackLyrics>? = null

    suspend fun neteaseSearch(
        title: String,
        artist: String,
        version: LyricVersion,
        request: suspend (Uri, Int) -> OnlineLyrics.Response?,
    ): List<OnlineLyrics.Candidate> = emptyList()

    suspend fun kugouSearch(
        title: String,
        artist: String,
        durationMs: Long,
        version: LyricVersion,
        request: suspend (Uri, Int) -> OnlineLyrics.Response?,
    ): List<OnlineLyrics.Candidate> = emptyList()

    internal fun previewOf(parsed: TrackLyrics): String =
        (if (parsed.timed.isNotEmpty()) parsed.timed.take(4).map(LyricLine::text) else parsed.plain.take(4))
            .joinToString("\n")
}
