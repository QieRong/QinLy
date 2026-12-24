package com.qinly.music.playback

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import kotlinx.coroutines.withTimeoutOrNull
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.Track
import com.qinly.music.i18n.AppLanguage
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 全球多语种联网歌词匹配（开放社区 LRCLIB 全球库）。
 * 按语种与界面语言路由最优顺序，任一源超时、429 限流或异常时无缝回退至下一源。
 */
internal object OnlineLyrics {
    internal const val MAX_RECORD_CHARS = 512 * 1024
    internal const val MAX_SEARCH_CHARS = 2 * 1024 * 1024
    private val lookups = LyricLookup { SystemClock.elapsedRealtime() }
    private val requests = Mutex()
    /** 按域名隔离 429 冷却时间，避免单个歌词源限流连坐其他源。 */
    private val retryAfterByHost = ConcurrentHashMap<String, Long>()

    data class Candidate(
        val id: Long,
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long?,
        val timed: Boolean,
        val versionConflict: Boolean,
        val lyrics: String,
        val preview: String,
        val source: String = "LRCLIB",
    ) {
        val key: String get() = "$source:$id"
    }

    sealed interface SearchResult {
        data class Found(val candidates: List<Candidate>) : SearchResult
        data object Failed : SearchResult
        data object RateLimited : SearchResult
    }

    internal data class Response(val status: Int, val body: String = "")

    /** 手动搜索：聚合三源候选，按曲目语种决定优先顺序，单源失败不阻断其余源返回。 */
    suspend fun search(context: Context, track: Track, title: String, artist: String): SearchResult =
        withContext(Dispatchers.IO) {
            if (AppPrefs.offlineOnly(context)) return@withContext SearchResult.Failed
            val version = LyricVersion(track.title, track.artist, track.album)
            val cleanTitle = OnlineArtwork.stripNonVariantBrackets(title).ifEmpty { title }
            val script = OnlineArtwork.detectScript(title, artist, track.album)
            val zhUi = AppLanguage.isChinese(AppPrefs.lang(context))
            requests.withLock {
                var anySuccess = false
                var anyRateLimited = false
                val all = mutableListOf<Candidate>()

                suspend fun runLrclib() {
                    val uri = Uri.parse("https://lrclib.net/api/search").buildUpon()
                        .appendQueryParameter("track_name", cleanTitle)
                        .apply { if (artist.isNotEmpty()) appendQueryParameter("artist_name", artist) }
                        .build()
                    val response = runCatching { request(context, uri, MAX_SEARCH_CHARS, 3_500, 4_500) }.getOrNull()
                    when (response?.status) {
                        200 -> {
                            anySuccess = true
                            val records = runCatching { JSONArray(response.body) }.getOrNull() ?: return
                            for (index in 0 until records.length()) {
                                currentCoroutineContext().ensureActive()
                                records.optJSONObject(index)?.let { candidate(it, version) }?.let(all::add)
                            }
                        }
                        404 -> anySuccess = true
                        429 -> anyRateLimited = true
                    }
                }

                suspend fun runNetease() {
                    val found = OnlineLyricsProviders.neteaseSearch(cleanTitle, artist, version) { u, m ->
                        request(context, u, m)
                    }
                    if (found.isNotEmpty()) {
                        anySuccess = true
                        all += found
                    }
                }

                suspend fun runKugou() {
                    val found = OnlineLyricsProviders.kugouSearch(cleanTitle, artist, track.durationMs, version) { u, m ->
                        request(context, u, m)
                    }
                    if (found.isNotEmpty()) {
                        anySuccess = true
                        all += found
                    }
                }

                when {
                    script == OnlineArtwork.TrackScript.Chinese -> {
                        runNetease(); runKugou(); runLrclib()
                    }
                    script == OnlineArtwork.TrackScript.Japanese || script == OnlineArtwork.TrackScript.Korean || zhUi -> {
                        runNetease(); runLrclib(); runKugou()
                    }
                    else -> {
                        runLrclib(); runNetease(); runKugou()
                    }
                }

                val deduped = all.distinctBy(Candidate::key)
                when {
                    deduped.isNotEmpty() || anySuccess -> SearchResult.Found(deduped)
                    anyRateLimited -> SearchResult.RateLimited
                    else -> SearchResult.Failed
                }
            }
        }

    private data class Query(
        val title: String,
        val searchTitle: String,
        val artist: String,
        val album: String,
        val seconds: Int,
    )

    private fun query(track: Track): Query? {
        val seconds = (track.durationMs / 1000.0).roundToInt()
        if ((track.source == TrackSource.Local && track.uri == null) || seconds !in 1..3600) {
            return null
        }
        val parsed = OnlineArtwork.parseQuery(track.title, track.artist, track.album) ?: return null
        return Query(parsed.title, parsed.searchTitle, parsed.artist, parsed.album, seconds)
    }

    private fun recordUri(title: String, artist: String, album: String, seconds: Int): Uri =
        Uri.parse("https://lrclib.net/api/get").buildUpon()
            .appendQueryParameter("track_name", title)
            .appendQueryParameter("artist_name", artist)
            .appendQueryParameter("duration", seconds.toString())
            .apply { if (album.isNotEmpty()) appendQueryParameter("album_name", album) }
            .build()

    private fun keyOf(uri: Uri): String =
        MessageDigest.getInstance("SHA-256").digest(uri.toString().toByteArray())
            .joinToString("") { "%02x".format(Locale.ROOT, it) }

    suspend fun forget(context: Context, track: Track) = withContext(Dispatchers.IO) {
        val q = query(track) ?: return@withContext
        val key = keyOf(recordUri(q.title, q.artist, q.album, q.seconds))
        lookups.forget(key) {
            MatchCache.matchedLyricFile(context.filesDir, key).delete()
            File(context.cacheDir, "lrclib-$key.json").delete()
        }
    }

    suspend fun match(
        context: Context,
        track: Track,
        manual: Boolean = false,
        base: TrackLyrics? = null,
        needs: LyricNeeds = LyricNeeds(false, false),
        onAvailable: suspend (TrackLyrics) -> Unit = {},
    ): TrackLyrics? = withContext(Dispatchers.IO) {
        val q = query(track) ?: return@withContext base
        val key = keyOf(recordUri(q.title, q.artist, q.album, q.seconds))
        // 已匹配歌词保存在永久目录 filesDir/matched-meta/lyrics/，读取时自动无损迁移旧 cacheDir 记录。
        val cache = MatchCache.resolveMatchedLyricFile(context.filesDir, context.cacheDir, key)
        val version = LyricVersion(q.title, q.artist, q.album)
        val names = OnlineArtwork.artistSet(q.artist)
        val normalize = LyricDisplay.matchNormalizer(context)
        fun enabled() = !AppPrefs.offlineOnly(context) && (manual || MatchCache.autoLyrics(context))

        fun source(
            block: suspend (LyricScore?, suspend (Uri, Int) -> Response?) -> TrackLyrics?,
        ): LyricSource = { score ->
            // 每个来源共享时限，候选多时不将读超时逐次叠加；网络错误不妨碍其余来源。
            val deadline = SystemClock.elapsedRealtime() + 8_000L
            var completed = true
            suspend fun fetch(uri: Uri, limit: Int): Response? {
                currentCoroutineContext().ensureActive()
                val left = deadline - SystemClock.elapsedRealtime()
                val response = if (enabled() && left > 0) withTimeoutOrNull(left) {
                    request(context, uri, limit, 3_500, 4_500)
                } else null
                currentCoroutineContext().ensureActive()
                if (response?.status != 200 && response?.status != 404) completed = false
                return response
            }
            try {
                val result = block(score, ::fetch)?.copy(origin = LyricOrigin.OnlineMatch)
                LyricResponse(result, completed)
            } catch (_: org.json.JSONException) {
                LyricResponse(null, false)
            } catch (_: IOException) {
                LyricResponse(null, false)
            }
        }

        val netease = source { score, fetch ->
            OnlineLyricsProviders.neteaseAutoMatch(q.title, q.searchTitle, q.artist, q.seconds, version, score, fetch)?.second
        }
        val kugou = source { score, fetch ->
            OnlineLyricsProviders.kugouAutoMatch(q.title, q.searchTitle, q.artist, q.seconds, version, score, fetch)?.second
        }
        val lrclib = source { score, fetch -> lrclib(q, names, version, score, fetch) }
        val script = OnlineArtwork.detectScript(q.title, q.artist, q.album)
        val chain = when {
            script == OnlineArtwork.TrackScript.Chinese -> listOf(netease, kugou, lrclib)
            script == OnlineArtwork.TrackScript.Japanese || script == OnlineArtwork.TrackScript.Korean ||
                AppLanguage.isChinese(AppPrefs.lang(context)) -> listOf(netease, lrclib, kugou)
            else -> listOf(lrclib, netease, kugou)
        }
        lookups.resolve(
            key, base, needs,
            read = {
                if (cache.isFile) try {
                    decode(JSONObject(cache.readText()), q.title, names, q.seconds, version)
                        ?.copy(origin = LyricOrigin.SavedMatch)
                } catch (_: IOException) { null } catch (_: org.json.JSONException) { null }
                else null
            },
            save = { saveMatch(cache, q, it) },
            enabled = ::enabled, sources = chain, normalize = normalize, onAvailable = onAvailable,
        )
    }

    private suspend fun lrclib(
        q: Query, names: Set<String>, version: LyricVersion, score: LyricScore?,
        fetch: suspend (Uri, Int) -> Response?,
    ): TrackLyrics? {
        // 已有正文时直接对比搜索候选，避免 get 的单条原文遮住双语结果。
        if (score == null && names.isNotEmpty()) {
            val uri = recordUri(q.searchTitle, q.artist, q.album, q.seconds)
            val response = fetch(uri, MAX_RECORD_CHARS)
            if (response?.status == 200) {
                decode(JSONObject(response.body), q.title, names, q.seconds, version)?.let { return it }
            }
        }
        val uri = Uri.parse("https://lrclib.net/api/search").buildUpon()
            .appendQueryParameter("track_name", q.searchTitle)
            .apply { if (q.artist.isNotEmpty()) appendQueryParameter("artist_name", q.artist) }
            .build()
        val response = fetch(uri, MAX_SEARCH_CHARS)
        if (response?.status != 200) return null
        val records = JSONArray(response.body)
        val matches = (0 until records.length()).mapNotNull { index ->
            currentCoroutineContext().ensureActive()
            val record = records.optJSONObject(index) ?: return@mapNotNull null
            decode(record, q.title, names, q.seconds, version)?.let { record to it }
        }
        val sameAlbum = matches.filter {
            q.album.isNotEmpty() && OnlineArtwork.foldForMatch(it.first.text("albumName")) == OnlineArtwork.foldForMatch(q.album)
        }
        val eligible = if (score == null || names.isEmpty()) sameAlbum.ifEmpty { matches } else matches
        if (names.isEmpty() && (eligible.map { OnlineArtwork.artistSet(it.first.text("artistName")) }
                .distinct().singleOrNull()?.isNotEmpty() != true || eligible.map { it.second }.distinct().size != 1)) return null
        return eligible.mapNotNull { (_, lyrics) ->
            val points = score?.invoke(lyrics) ?: if (lyrics.timed.isNotEmpty()) 2 else 1
            if (points > 0) points to lyrics else null
        }.maxByOrNull { it.first }?.second
    }

    private suspend fun request(
        context: Context,
        uri: Uri,
        maxChars: Int,
        connectTimeoutMs: Int = 4_500,
        readTimeoutMs: Int = 6_000,
    ): Response? {
        currentCoroutineContext().ensureActive()
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        if (System.currentTimeMillis() < (retryAfterByHost[host] ?: 0L)) return Response(429)
        if (AppPrefs.offlineOnly(context) || QinlyHttp.validateAndResolveUrl(uri.toString(), allowHttp = false) != null) return null
        currentCoroutineContext().ensureActive()
        val connection = URL(uri.toString()).openConnection() as HttpURLConnection
        return kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
            // 连接和读取都是阻塞调用。切歌后在 IO 线程断开，不让主线程等待旧请求。
            continuation.invokeOnCancellation {
                Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext, Runnable { connection.disconnect() })
            }
            continuation.resumeWith(runCatching {
                readResponse(context, connection, host, maxChars, connectTimeoutMs, readTimeoutMs) {
                    if (!continuation.isActive) throw kotlinx.coroutines.CancellationException()
                }
            })
        }
    }

    private fun readResponse(
        context: Context, connection: HttpURLConnection, host: String, maxChars: Int,
        connectTimeoutMs: Int, readTimeoutMs: Int, checkActive: () -> Unit,
    ): Response? {
        try {
            checkActive()
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", context.packageName + "/0.1 (Qinly)")
            connection.setRequestProperty("Accept", "application/json")
            val status = connection.responseCode
            if (status == 429) {
                val waitSeconds = connection.getHeaderField("Retry-After")?.toLongOrNull() ?: 60
                retryAfterByHost[host] = System.currentTimeMillis() + waitSeconds.coerceIn(1, 86_400) * 1000
            }
            if (status != 200) return Response(status)
            val body = connection.inputStream.bufferedReader().use { reader ->
                val text = StringBuilder()
                val buffer = CharArray(8192)
                while (true) {
                    checkActive()
                    val count = reader.read(buffer)
                    if (count < 0) break
                    if (text.length + count > maxChars) return null
                    text.append(buffer, 0, count)
                }
                text.toString()
            }
            return Response(status, body)
        } catch (_: IOException) {
            return null
        } finally {
            connection.disconnect()
        }
    }

    private fun candidate(record: JSONObject, version: LyricVersion): Candidate? {
        val synced = record.text("syncedLyrics")
        val plain = record.text("plainLyrics")
        val text = synced.ifEmpty { plain }
        if (text.isEmpty() || record.optBoolean("instrumental")) return null
        val parsed = Lyrics.fromEmbedded(text)
        val preview = OnlineLyricsProviders.previewOf(parsed)
        if (preview.isEmpty()) return null
        val title = record.text("trackName").ifEmpty { record.text("name") }
        val artist = record.text("artistName")
        val album = record.text("albumName")
        val duration = record.optDouble("duration", -1.0).takeIf { it > 0 }?.times(1000)?.toLong()
        val firstLines = parsed.timed.firstOrNull()?.texts ?: parsed.plain.take(1)
        val conflict = version.hasTitleConflict(title) || version.hasTitleConflict(album) ||
            version.hasLyricsConflict(text, firstLines)
        return Candidate(
            id = record.optLong("id"),
            title = title,
            artist = artist,
            album = album,
            durationMs = duration,
            timed = parsed.timed.isNotEmpty(),
            versionConflict = conflict,
            lyrics = text,
            preview = preview,
            source = "LRCLIB",
        )
    }

    private fun JSONObject.text(name: String): String =
        if (isNull(name)) "" else optString(name).trim()

    private fun saveMatch(file: File, q: Query, lyrics: TrackLyrics) {
        val tracks = lyrics.cacheTracks()
        val record = JSONObject()
            .put("trackName", q.title).put("artistName", q.artist).put("albumName", q.album)
            .put("duration", q.seconds.toDouble())
            .put("syncedLyrics", tracks.primary)
            .apply {
                if (tracks.romaji.isNotBlank()) put("romajiLyrics", tracks.romaji)
                if (tracks.translated.isNotBlank()) put("translatedLyrics", tracks.translated)
                if (lyrics.plain.isNotEmpty()) put("plainLyrics", lyrics.plain.joinToString("\n"))
            }
        val atomic = android.util.AtomicFile(file)
        try {
            val stream = atomic.startWrite()
            try {
                stream.write(record.toString().toByteArray())
                atomic.finishWrite(stream)
            } catch (e: IOException) {
                atomic.failWrite(stream)
                throw e
            }
        } catch (_: IOException) {
            android.util.Log.w("OnlineLyrics", "Cannot cache lyrics")
        }
    }

    /** 将原文 LRC 与译文按时间戳合并，只挂接匹配到的译文行，避免串行。 */
    internal fun mergeTranslatedLrc(primaryLrc: String, translatedLrc: String): String {
        if (translatedLrc.isBlank()) return primaryLrc
        val base = Lyrics.parseLrc(primaryLrc)
        val merged = Lyrics.attachAuxTracks(base, null, translatedLrc)
        return if (base == merged) primaryLrc else Lyrics.formatTimedLrc(merged)
    }

    private fun decode(record: JSONObject, title: String, names: Set<String>, seconds: Int, version: LyricVersion): TrackLyrics? {
        val credited = OnlineArtwork.artistSet(record.text("artistName"))
        if (record.optBoolean("instrumental") ||
            !OnlineArtwork.titlesMatch(title, record.text("trackName")) ||
            (names.isNotEmpty() && !OnlineLyricsProviders.artistsMatch(names, credited)) ||
            abs(record.optDouble("duration") - seconds) !in 0.0..4.0
        ) return null
        if (version.hasTitleConflict(record.text("trackName")) || version.hasTitleConflict(record.text("name")) ||
            version.hasTitleConflict(record.text("albumName"))) {
            return null
        }
        val synced = record.optString("syncedLyrics").takeUnless { record.isNull("syncedLyrics") }.orEmpty()
        val timed = Lyrics.fromAutomatic(synced, version) ?: return null
        if (timed.timed.isNotEmpty()) {
            val romaji = record.text("romajiLyrics")
            val translated = record.text("translatedLyrics")
            return if (romaji.isNotEmpty() || translated.isNotEmpty()) {
                TrackLyrics(Lyrics.attachAuxTracks(timed.timed, romaji, translated))
            } else {
                timed
            }
        }
        val plain = record.optString("plainLyrics").takeUnless { record.isNull("plainLyrics") }.orEmpty()
        return plain.takeIf(String::isNotBlank)?.let { Lyrics.fromAutomatic(it, version) }
    }
}
