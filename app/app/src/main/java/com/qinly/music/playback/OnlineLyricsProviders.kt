package com.qinly.music.playback

import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.abs

/**
 * 网易云（含 tlyric 双语译文）与酷狗（优先 FileHash 精准搜词）公开歌词源实现。
 * 全部走 HTTPS，兼容全球多语种（变音符折叠 + 剥离非版本括号译名），单源失败不阻断回退。
 */
internal object OnlineLyricsProviders {

    internal data class MultiTrackLrc(
        val primary: String,
        val romaji: String = "",
        val translated: String = "",
    )

    // 酷狗部分歌手名会多转义一次撇号。只接受完整艺人名重合，不能用姓氏或子串认定同一人。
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
            // 快速切歌时让取消直接向上传播，重复 ID 不再下载，每源最多取四份歌词。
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
    ): Pair<String, TrackLyrics>? {
        val selection = AutoSelection(title, artist, seconds, version, score)
        suspend fun searchLyrics(uri: Uri) {
            val candidates = requestJson(uri, OnlineLyrics.MAX_SEARCH_CHARS, request)
                ?.optJSONArray("candidates") ?: return
            for (i in 0 until candidates.length()) {
                if (selection.full) break
                val c = candidates.optJSONObject(i) ?: continue
                val id = c.optString("id")
                val key = c.optString("accesskey")
                if (id.isBlank() || key.isBlank()) continue
                if (!selection.matches(c.optString("song"), c.optString("singer"), c.optLong("duration"))) continue
                selection.consider(id) {
                    downloadKugouLrc(id, key, request)?.let { MultiTrackLrc(it) }
                }
            }
        }

        // 优先经 songsearch 拿 FileHash 再查歌词，命中率远高于纯 keyword 搜索。
        val keyword = Uri.encode(if (artist.isEmpty()) searchTitle else "$searchTitle $artist")
        val songUri = Uri.parse(
            "https://songsearch.kugou.com/song_search_v2?keyword=$keyword&page=1&pagesize=5&platform=WebFilter",
        )
        val lists = requestJson(songUri, OnlineLyrics.MAX_SEARCH_CHARS, request)
            ?.optJSONObject("data")?.optJSONArray("lists")
        val hashes = mutableSetOf<String>()
        if (lists != null) {
            for (i in 0 until lists.length()) {
                if (selection.full || hashes.size >= 2) break
                currentCoroutineContext().ensureActive()
                val item = lists.optJSONObject(i) ?: continue
                val song = item.optString("SongName").trim()
                val singer = item.optString("SingerName").trim()
                val hash = item.optString("FileHash").trim()
                val duration = item.optInt("Duration") * 1000L
                if (!selection.matches(song, singer, duration, item.optString("AlbumName"))) continue
                if (hash.isEmpty() || !hashes.add(hash)) continue
                searchLyrics(Uri.parse(
                    "https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&hash=$hash&duration=$duration",
                ))
            }
        }
        if (!selection.full && selection.best == null) {
            val fallbackKw = Uri.encode(if (artist.isEmpty()) searchTitle else "$searchTitle - $artist")
            searchLyrics(Uri.parse(
                "https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=$fallbackKw&duration=${seconds * 1000}",
            ))
        }
        return selection.best?.let { (raw, parsed) -> raw.primary to parsed }
    }

    suspend fun neteaseAutoMatch(
        title: String,
        searchTitle: String,
        artist: String,
        seconds: Int,
        version: LyricVersion,
        score: ((TrackLyrics) -> Int)? = null,
        request: suspend (Uri, Int) -> OnlineLyrics.Response?,
    ): Pair<MultiTrackLrc, TrackLyrics>? {
        val keyword = Uri.encode(if (artist.isEmpty()) searchTitle else "$searchTitle $artist")
        val searchUri = Uri.parse("https://music.163.com/api/search/get?s=$keyword&type=1&limit=6")
        val songs = requestJson(searchUri, OnlineLyrics.MAX_SEARCH_CHARS, request)
            ?.optJSONObject("result")?.optJSONArray("songs") ?: return null
        val selection = AutoSelection(title, artist, seconds, version, score)
        for (index in 0 until songs.length()) {
            if (selection.full) break
            currentCoroutineContext().ensureActive()
            val song = songs.optJSONObject(index) ?: continue
            val name = song.optString("name").trim()
            val id = song.optLong("id", 0L)
            if (name.isEmpty() || id <= 0L) continue
            val singers = song.optJSONArray("artists")
            val artistJoined = (0 until (singers?.length() ?: 0)).mapNotNull {
                singers?.optJSONObject(it)?.optString("name")?.trim()?.takeIf(String::isNotEmpty)
            }.joinToString(" / ")
            val album = song.optJSONObject("album")?.optString("name").orEmpty()
            if (!selection.matches(name, artistJoined, song.optLong("duration"), album)) continue
            selection.consider(id.toString()) { downloadNeteaseLrc(id, request) }
        }
        return selection.best
    }

    /** 手动搜索：聚合网易云最多 4 条带词候选（自动合并 tlyric 译文）。 */
    suspend fun neteaseSearch(
        title: String,
        artist: String,
        version: LyricVersion,
        request: suspend (Uri, Int) -> OnlineLyrics.Response?,
    ): List<OnlineLyrics.Candidate> {
        val cleanTitle = OnlineArtwork.stripNonVariantBrackets(title).ifEmpty { title }
        val keyword = Uri.encode(if (artist.isEmpty()) cleanTitle else "$cleanTitle $artist")
        val searchUri = Uri.parse("https://music.163.com/api/search/get?s=$keyword&type=1&limit=6")
        val songs = requestJson(searchUri, OnlineLyrics.MAX_SEARCH_CHARS, request)
            ?.optJSONObject("result")?.optJSONArray("songs") ?: return emptyList()
        val out = mutableListOf<OnlineLyrics.Candidate>()
        for (index in 0 until minOf(songs.length(), 4)) {
            currentCoroutineContext().ensureActive()
            val song = songs.optJSONObject(index) ?: continue
            val id = song.optLong("id", 0L)
            val name = song.optString("name").trim()
            if (id <= 0L || name.isEmpty()) continue
            val tracks = downloadNeteaseLrc(id, request) ?: continue
            val encoded = Lyrics.encodeTracks(tracks.primary, tracks.romaji, tracks.translated)
            val parsed = Lyrics.fromEmbedded(encoded)
            val preview = previewOf(parsed)
            if (preview.isEmpty()) continue
            val singers = song.optJSONArray("artists")
            val artistText = (0 until (singers?.length() ?: 0))
                .mapNotNull { singers?.optJSONObject(it)?.optString("name")?.trim()?.takeIf(String::isNotEmpty) }
                .joinToString(" / ")
            val album = song.optJSONObject("album")?.optString("name").orEmpty()
            val durationMs = song.optLong("duration", 0L).takeIf { it > 0L }
            val firstLines = parsed.timed.firstOrNull()?.texts ?: parsed.plain.take(1)
            val conflict = version.hasTitleConflict(name) || version.hasTitleConflict(album) ||
                version.hasLyricsConflict(tracks.primary, firstLines)
            out += OnlineLyrics.Candidate(
                id = id,
                title = name,
                artist = artistText,
                album = album,
                durationMs = durationMs,
                timed = parsed.timed.isNotEmpty(),
                versionConflict = conflict,
                lyrics = encoded,
                preview = preview,
                source = "NetEase",
            )
        }
        return out
    }

    /** 手动搜索：聚合酷狗最多 4 条带词候选（优先走 songsearch 拿 FileHash 提升命中率）。 */
    suspend fun kugouSearch(
        title: String,
        artist: String,
        durationMs: Long,
        version: LyricVersion,
        request: suspend (Uri, Int) -> OnlineLyrics.Response?,
    ): List<OnlineLyrics.Candidate> {
        val cleanTitle = OnlineArtwork.stripNonVariantBrackets(title).ifEmpty { title }
        val keyword = Uri.encode(if (artist.isEmpty()) cleanTitle else "$cleanTitle $artist")
        val songUri = Uri.parse(
            "https://songsearch.kugou.com/song_search_v2?keyword=$keyword&page=1&pagesize=4&platform=WebFilter",
        )
        val out = mutableListOf<OnlineLyrics.Candidate>()
        val lists = requestJson(songUri, OnlineLyrics.MAX_SEARCH_CHARS, request)
            ?.optJSONObject("data")?.optJSONArray("lists")
        if (lists != null) {
            for (index in 0 until minOf(lists.length(), 4)) {
                currentCoroutineContext().ensureActive()
                val item = lists.optJSONObject(index) ?: continue
                val song = item.optString("SongName").trim()
                val singer = item.optString("SingerName").trim()
                val album = item.optString("AlbumName").trim()
                val hash = item.optString("FileHash").trim()
                val dur = item.optLong("Duration", 0L).takeIf { it > 0L }?.times(1000L)
                if (song.isEmpty() || hash.isEmpty()) continue
                val lrcSearch = requestJson(
                    Uri.parse("https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&hash=$hash&duration=${dur ?: durationMs}"),
                    OnlineLyrics.MAX_SEARCH_CHARS, request,
                ) ?: continue
                val cand0 = lrcSearch.optJSONArray("candidates")?.optJSONObject(0)
                val id = cand0?.optString("id").orEmpty()
                val key = cand0?.optString("accesskey").orEmpty()
                if (id.isEmpty() || key.isEmpty()) continue
                val lrc = downloadKugouLrc(id, key, request) ?: continue
                val parsed = Lyrics.fromEmbedded(lrc)
                val preview = previewOf(parsed)
                if (preview.isEmpty()) continue
                val firstLines = parsed.timed.firstOrNull()?.texts ?: parsed.plain.take(1)
                val conflict = version.hasTitleConflict(song) || version.hasLyricsConflict(lrc, firstLines)
                out += OnlineLyrics.Candidate(
                    id = id.toLongOrNull() ?: (index.toLong() + 1L),
                    title = song,
                    artist = singer,
                    album = album,
                    durationMs = dur,
                    timed = parsed.timed.isNotEmpty(),
                    versionConflict = conflict,
                    lyrics = lrc,
                    preview = preview,
                    source = "Kugou",
                )
            }
        }
        return out
    }

    private suspend fun requestJson(
        uri: Uri,
        maxChars: Int,
        request: suspend (Uri, Int) -> OnlineLyrics.Response?,
    ): JSONObject? {
        currentCoroutineContext().ensureActive()
        val response = request(uri, maxChars) ?: return null
        if (response.status != 200) return null
        return try {
            JSONObject(response.body)
        } catch (_: JSONException) {
            null
        }
    }

    private suspend fun downloadNeteaseLrc(
        id: Long,
        request: suspend (Uri, Int) -> OnlineLyrics.Response?,
    ): MultiTrackLrc? {
        // 带 os=pc&lv=-1&kv=-1&tv=-1&rv=-1 一次取回原文、简体中文译文与日语/外语罗马音三轨。
        val lyricUri = Uri.parse("https://music.163.com/api/song/lyric?os=pc&id=$id&lv=-1&kv=-1&tv=-1&rv=-1")
        val bodyJson = requestJson(lyricUri, OnlineLyrics.MAX_RECORD_CHARS, request) ?: return null
        val lrc = bodyJson.optJSONObject("lrc")?.optString("lyric").orEmpty()
        if (lrc.isEmpty()) return null
        val tlyric = bodyJson.optJSONObject("tlyric")?.optString("lyric").orEmpty()
        val romalrc = bodyJson.optJSONObject("romalrc")?.optString("lyric").orEmpty()
        return MultiTrackLrc(primary = lrc, romaji = romalrc, translated = tlyric)
    }

    private suspend fun downloadKugouLrc(
        id: String,
        accesskey: String,
        request: suspend (Uri, Int) -> OnlineLyrics.Response?,
    ): String? {
        val downloadUri = Uri.parse(
            "https://lyrics.kugou.com/download?ver=1&client=pc&id=$id&accesskey=$accesskey&fmt=lrc&charset=utf8",
        )
        val encoded = requestJson(downloadUri, OnlineLyrics.MAX_RECORD_CHARS, request)
            ?.optString("content").orEmpty()
        if (encoded.isEmpty()) return null
        return runCatching { String(Base64.decode(encoded, Base64.NO_WRAP)) }.getOrNull()
    }

    internal fun previewOf(parsed: TrackLyrics): String =
        (if (parsed.timed.isNotEmpty()) parsed.timed.take(4).map(LyricLine::text) else parsed.plain.take(4))
            .joinToString("\n")
}
