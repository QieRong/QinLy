package com.qinly.music.playback

import android.content.Context
import android.net.Uri
import com.qinly.music.data.MusicSourceConfig
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * 公开版占位适配器：不内置商业平台抓包接口，仅保留纯工具方法、安全图片拉取及可注入测试入口。
 */
object KuwoSource {
    private const val CACHE_DIR = "source-url-cache"
    private const val MAX_ARTWORK_BYTES = 4 * 1024 * 1024

    internal data class RawSearchPage(val hits: List<SearchHit>, val hasMore: Boolean)

    internal suspend fun search(
        query: String,
        page: Int = 0,
        fetchPage: suspend (String, Int) -> RawSearchPage? = { _, _ -> null },
    ): MusicSearchPage? = coroutineScope {
        val q = query.trim()
        if (q.isEmpty()) return@coroutineScope MusicSearchPage(emptyList(), null)
        val first = fetchPage(q, page) ?: return@coroutineScope null
        val prefetched = if (page == 0 && first.hasMore) fetchPage(q, 1) else null
        var hits = first.hits + prefetched?.hits.orEmpty()
        if (page == 0 && !SearchRanking.hasStrongMultiTokenMatch(hits, q)) {
            val recallQueries = SearchRanking.buildRecallQueries(q)
            if (recallQueries.isNotEmpty()) {
                val extraHits = recallQueries.mapIndexed { idx, recallQuery ->
                    async {
                        val extra = fetchPage(recallQuery, 0)?.hits.orEmpty()
                        if (idx == 0) extra else extra.filter { SearchRanking.matchesAllQueryTokens(it.track, q) }
                    }
                }.flatMap { it.await() }
                if (extraHits.isNotEmpty()) hits = hits + extraHits
            }
        }
        val unique = SearchRanking.rank(hits, q)
        val next = when {
            !first.hasMore -> null
            prefetched == null -> page + 1
            !prefetched.hasMore -> null
            else -> 2
        }
        MusicSearchPage(unique, next)
    }

    suspend fun playUrl(
        context: Context,
        track: Track,
        refresh: Boolean = false,
        quality: Quality = Quality.HIGH,
    ): String? = null

    suspend fun downloadUrl(
        context: Context,
        track: Track,
        quality: Quality = Quality.HIGH,
    ): String? = null

    internal fun isPlaceholderAudioUrl(url: String): Boolean {
        val path = runCatching { URI(url).rawPath }.getOrNull() ?: return false
        return path.split('/').any { it.equals("nf", ignoreCase = true) }
    }

    internal fun bitrateParam(quality: Quality): String = when (quality) {
        Quality.HIGH, Quality.LOSSLESS -> "320kmp3"
        Quality.LOW, Quality.NORMAL -> "128kmp3"
    }

    internal fun resolveDownloadUrl(
        rid: String,
        quality: Quality = Quality.HIGH,
        fetch: (br: String) -> String?,
    ): String? {
        val primaryBr = bitrateParam(quality)
        val candidates = if (primaryBr == "320kmp3") listOf("320kmp3", "128kmp3") else listOf(primaryBr)
        for (br in candidates) {
            val url = fetch(br)?.let { parseConvertUrl3(it, rid) } ?: continue
            if (isPlaceholderAudioUrl(url)) continue
            return url
        }
        return null
    }

    internal fun matchesResponseId(expected: String, actual: String?): Boolean =
        actual == null || actual.trim().removePrefix("MUSIC_") == expected.removePrefix("MUSIC_")

    internal fun parseConvertUrl3(body: String, expected: String): String? {
        return try {
            val json = JSONObject(body)
            val respRid = if (json.isNull("rid")) null else json.optString("rid")
            if (!matchesResponseId(expected, respRid)) return null
            if (json.optInt("code", -1) != 200) null
            else json.optString("url").takeIf { it.startsWith("http") }
        } catch (_: JSONException) {
            null
        } catch (_: RuntimeException) {
            val rid = Regex(""""rid"\s*:\s*"?([^",}\s]+)""").find(body)?.groupValues?.get(1)
                ?.takeUnless { it.equals("null", ignoreCase = true) }
            if (!matchesResponseId(expected, rid)) return null
            val code = Regex(""""code"\s*:\s*(-?\d+)""").find(body)?.groupValues?.get(1)?.toIntOrNull()
            if (code != 200) return null
            Regex(""""url"\s*:\s*"(https?:\\?/\\?/[^"]+)"""").find(body)
                ?.groupValues?.get(1)
                ?.replace("\\/", "/")
                ?.takeIf { it.startsWith("http") }
        }
    }

    internal fun decode(raw: String): String {
        var s = raw
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
        s = Regex("""\\+u([0-9a-fA-F]{4})""").replace(s) { m ->
            m.groupValues[1].toInt(16).toChar().toString()
        }
        return s.trim()
    }

    internal fun formatDuration(seconds: Long): String {
        if (seconds <= 0) return "--:--"
        return "%d:%02d".format(seconds / 60, seconds % 60)
    }

    private fun httpsArtworkUrl(value: String): String? {
        val uri = Uri.parse(if (value.startsWith("//")) "https:$value" else value)
        val host = uri.host?.lowercase() ?: return null
        if (host.isBlank()) return null
        if (uri.scheme != "http" && uri.scheme != "https") return null
        return uri.buildUpon().scheme("https").build().toString()
    }

    internal data class Artwork(val bytes: ByteArray, val mimeType: String)

    internal fun fetchArtwork(track: Track): Artwork? {
        val value = track.artworkUrl ?: return null
        val url = if (track.source == TrackSource.Imported) MusicSourceConfig.httpsUri(value)?.toURL()
        else httpsArtworkUrl(value)?.let(::URL)
        return fetchArtwork(url ?: return null)
    }

    internal fun fetchArtwork(url: URL): Artwork? {
        if (QinlyHttp.validateAndResolveUrl(url.toExternalForm(), allowHttp = false, allowPrivateHosts = false) != null) {
            return null
        }
        var connection: HttpURLConnection? = null
        return try {
            val request = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 4000
                readTimeout = 5000
                instanceFollowRedirects = false
                setRequestProperty("Accept", "image/*")
            }
            connection = request
            if (request.responseCode !in 200..299 || request.contentLengthLong > MAX_ARTWORK_BYTES) return null
            val mime = request.contentType?.substringBefore(';')?.trim() ?: return null
            if (!mime.startsWith("image/", ignoreCase = true)) return null
            request.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > MAX_ARTWORK_BYTES) return null
                    output.write(buffer, 0, count)
                }
                Artwork(output.toByteArray(), mime)
            }
        } catch (_: IOException) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    internal fun clearUrlCache(context: Context) {
        runCatching {
            File(context.cacheDir, CACHE_DIR).listFiles()?.forEach { it.delete() }
        }
    }

    internal fun request(url: String, followRedirects: Boolean = true): String? = null
}
