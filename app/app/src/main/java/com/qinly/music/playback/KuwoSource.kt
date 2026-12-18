package com.qinly.music.playback

import android.content.Context
import android.net.Uri
import android.util.Log
import com.qinly.music.data.MusicSourceConfig
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.data.normalizedIsrc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import kotlin.math.roundToLong

/**
 * 酷我公开接口，只做「搜索 → 取播放地址」两件事。
 *
 * 为什么不用 OkHttp/Retrofit：一共两个请求，HttpURLConnection 就够，包体一点不涨。
 * 为什么走公开检索与取链接口：避免依赖车载加密私有参数，链路更简单透明。
 *
 * 接口返回单引号对象。按 abslist 中的完整记录读取，避免相邻曲目串字段。
 * 解析失败交给上层显示失败态，不把异常抛给界面。
 */
object KuwoSource {

    private const val TAG = "KuwoSource"
    private const val SEARCH = "search.kuwo.cn/r.s"
    private const val ANTI = "antiserver.kuwo.cn/anti.s"

    private const val UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Mobile Safari/537.36"

    private const val CACHE_DIR = "kuwo-url"
    private const val CACHE_TTL_MS = 15 * 60 * 1000L
    private const val MAX_ARTWORK_BYTES = 4 * 1024 * 1024
    private val albumPath = Regex("""\d+/(?:[A-Za-z0-9_-]+/)+[A-Za-z0-9_-]+\.(?:jpg|jpeg|png|webp)""")
    internal data class RawSearchPage(val hits: List<SearchHit>, val hasMore: Boolean)

    /**
     * 搜索。null 表示请求本身失败（断网、被拦、超时），空列表表示确实没结果——
     * 这两种在界面上是不同的话术，不能都返回空列表。
     */
    internal suspend fun search(
        query: String,
        page: Int = 0,
        fetchPage: suspend (String, Int) -> RawSearchPage? = ::requestSearch,
    ): MusicSearchPage? = coroutineScope {
        val q = query.trim()
        if (q.isEmpty()) return@coroutineScope MusicSearchPage(emptyList(), null)
        val first = fetchPage(q, page) ?: return@coroutineScope null
        // 少于一页也可能缺失原唱；仅按 hasMore 决定是否预取，不阻断多词补查。
        val prefetched = if (page == 0 && first.hasMore) fetchPage(q, 1) else null
        var hits = first.hits + prefetched?.hits.orEmpty()
        // 多词复合查询（如「任天堂 邓紫棋」）首屏强命中不足时，按倒序/歌手词补召回并严格按全词过滤，防止游戏/说书噪音占屏。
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

    private suspend fun requestSearch(query: String, page: Int): RawSearchPage? =
        withContext(Dispatchers.IO) {
            val pageSize = 30
            val body = get("$SEARCH?all=${enc(query)}&ft=music&itemset=web_2013&client=kt&pn=$page&rn=$pageSize&rformat=json&encoding=utf8")
                ?: return@withContext null
            parseSearch(body, page, pageSize)
        }

    /**
     * 过期直链重取时绕过缓存。
     * 按期望档位优先取可用最高音质（HIGH/LOSSLESS 优先 320k → 128k → convert_url），
     * 若当前榜单/曲目 rid 返回 /nf/ 占位提示音，自动在同源站内搜索完整同曲替代 rid，避免整首无法播放。
     */
    suspend fun playUrl(
        context: Context,
        track: Track,
        refresh: Boolean = false,
        quality: Quality = Quality.HIGH,
    ): String? = withContext(Dispatchers.IO) {
        val rid = track.id.removePrefix("kuwo:").takeIf { it.isNotEmpty() } ?: return@withContext null
        val cacheKey = "${rid}_${quality.name.lowercase()}"
        if (refresh) {
            cacheFile(context, cacheKey).delete()
            cacheFile(context, rid).delete()
        } else {
            cachedUrl(context, cacheKey)?.let { cached ->
                if (!isPlaceholderAudioUrl(cached)) return@withContext cached
                cacheFile(context, cacheKey).delete()
            }
        }
        val candidate = fetchDirectPlayUrl(rid, quality)
            ?: findAlternativePlayUrl(track, rid, quality)
        if (candidate == null) {
            logInfo("playUrl rid=$rid quality=$quality unavailable or placeholder")
            return@withContext null
        }
        ensureActive()
        saveCache(context, cacheKey, candidate)
        candidate
    }

    private fun fetchDirectPlayUrl(rid: String, quality: Quality): String? {
        return if (quality == Quality.HIGH || quality == Quality.LOSSLESS) {
            resolveDownloadUrl(rid, quality) { br ->
                get("$ANTI?type=convert_url3&rid=MUSIC_$rid&br=$br&format=mp3&response=url")
            } ?: get("$ANTI?type=convert_url&rid=MUSIC_$rid&format=mp3&response=url")
                ?.trim()
                ?.takeIf { it.startsWith("http") && !isPlaceholderAudioUrl(it) }
        } else {
            get("$ANTI?type=convert_url&rid=MUSIC_$rid&format=mp3&response=url")
                ?.trim()
                ?.takeIf { it.startsWith("http") && !isPlaceholderAudioUrl(it) }
                ?: resolveDownloadUrl(rid, Quality.NORMAL) { br ->
                    get("$ANTI?type=convert_url3&rid=MUSIC_$rid&br=$br&format=mp3&response=url")
                }
        }
    }

    /**
     * 同源同曲可用 RID 替代：
     * 榜单中部分 VIP RID 会返回 /nf/ 占位音频，但站内同歌名+歌手常存在可直连完整版。
     * 严格排除 30s 短试听（< 60s）及 Live/DJ/伴奏/翻唱冲突版本，最多试前 3 个高分候选。
     */
    private suspend fun findAlternativePlayUrl(track: Track, originalRid: String, quality: Quality): String? {
        val query = listOf(track.title, track.artist).filter(String::isNotBlank).joinToString(" ").trim()
        if (query.isEmpty()) return null
        val page = requestSearch(query, 0) ?: return null
        val candidates = OnlineMusicSources.rankSameTrackCandidates(
            target = track,
            candidates = page.hits.map { it.track }.filter { cand ->
                val altRid = cand.id.removePrefix("kuwo:")
                altRid.isNotEmpty() && altRid != originalRid && (cand.durationMs <= 0L || cand.durationMs >= 60_000L)
            },
            maxDurationDiffMs = 25_000L,
            requireExactTitleWhenRelaxed = true,
        )
        for (alt in candidates.take(3)) {
            val altRid = alt.id.removePrefix("kuwo:")
            val url = fetchDirectPlayUrl(altRid, quality)
            if (url != null) {
                logInfo("playUrl rid=$originalRid resolved via same-source alt rid=$altRid")
                return url
            }
        }
        return null
    }

    /**
     * 识别酷我服务端无此音质/无版权时返回的占位提示音直链（如 `/<hash>/<ts>/nf/resource/.../588957081.mp3`）。
     * 仅按路径段精确匹配 `nf`，避免误杀正常路径（如 `/ny/resource/...`）或签名串。
     */
    internal fun isPlaceholderAudioUrl(url: String): Boolean {
        val path = runCatching { URI(url).rawPath }.getOrNull() ?: return false
        return path.split('/').any { it.equals("nf", ignoreCase = true) }
    }

    /** 档位映射到酷我 convert_url3 的 br 参数：HIGH/LOSSLESS 请求 320kmp3，其余请求 128kmp3。 */
    internal fun bitrateParam(quality: Quality): String = when (quality) {
        Quality.HIGH, Quality.LOSSLESS -> "320kmp3"
        Quality.LOW, Quality.NORMAL -> "128kmp3"
    }

    /**
     * 下载直链。
     *
     * 用 convert_url3（返回 JSON），与 playUrl 的 convert_url 分离。
     * Quality.HIGH/LOSSLESS 优先请求 320kmp3，拿不到时自动回落 128kmp3；
     * 服务端是否真正下发 320k 会在 Downloader 侧按实际 MP3 帧头/文件码率二次校验。
     */
    suspend fun downloadUrl(
        context: Context,
        track: Track,
        quality: Quality = Quality.HIGH,
    ): String? = withContext(Dispatchers.IO) {
        val rid = track.id.removePrefix("kuwo:").takeIf { it.isNotEmpty() } ?: return@withContext null
        fetchDirectPlayUrl(rid, quality) ?: findAlternativePlayUrl(track, rid, quality)
    }

    internal fun resolveDownloadUrl(
        rid: String,
        quality: Quality = Quality.HIGH,
        fetch: (br: String) -> String?,
    ): String? {
        val primaryBr = bitrateParam(quality)
        val candidates = if (primaryBr == "320kmp3") listOf("320kmp3", "128kmp3") else listOf(primaryBr)
        for ((index, br) in candidates.withIndex()) {
            val url = fetch(br)?.let(::parseConvertUrl3) ?: continue
            // 酷我 convert_url3 在缺失 320k 档时仍返回 code=200，但指向 /nf/ 占位提示音，必须拒绝并触发降档回落。
            if (isPlaceholderAudioUrl(url)) {
                logInfo("downloadUrl rid=$rid requested=$quality br=$br rejected placeholder url")
                continue
            }
            if (index > 0) {
                logInfo("downloadUrl rid=$rid requested=$quality ($primaryBr unavailable) -> fallback=$br")
            }
            return url
        }
        return null
    }

    internal fun parseConvertUrl3(body: String): String? {
        return try {
            val json = JSONObject(body)
            if (json.optInt("code", -1) != 200) null
            else json.optString("url").takeIf { it.startsWith("http") }
        } catch (_: JSONException) {
            null
        } catch (_: RuntimeException) {
            // 本地 JVM 单测使用 android.jar stub 时 JSONObject 会抛 Stub!，回落轻量字段提取。
            val code = Regex(""""code"\s*:\s*(-?\d+)""").find(body)?.groupValues?.get(1)?.toIntOrNull()
            if (code != 200) return null
            Regex(""""url"\s*:\s*"(https?:\\?/\\?/[^"]+)"""").find(body)
                ?.groupValues?.get(1)
                ?.replace("\\/", "/")
                ?.takeIf { it.startsWith("http") }
        }
    }

    private fun logInfo(msg: String) {
        runCatching { Log.i(TAG, msg) }.onFailure { System.err.println("$TAG: $msg") }
    }

    // ---------- 解析 ----------

    private fun parseSearch(body: String, page: Int, pageSize: Int): RawSearchPage? {
        val root = try {
            JSONObject(body)
        } catch (_: JSONException) {
            return null
        }
        val rows = root.optJSONArray("abslist")
            ?: return if (!root.has("abslist") && root.optInt("TOTAL", -1) == 0)
                RawSearchPage(emptyList(), false) else null
        val seen = HashSet<String>()
        val out = ArrayList<SearchHit>()
        for (index in 0 until minOf(rows.length(), pageSize)) {
            val record = rows.optJSONObject(index) ?: continue
            val key = record.optString("MUSICRID")
            val rid = key.removePrefix("MUSIC_")
            if (key == rid || rid.isEmpty() || !rid.all { it in '0'..'9' }) continue
            val name = field(record, "NAME") ?: continue
            val id = "kuwo:$rid"
            if (!seen.add(id)) continue
            val durationMs = field(record, "DURATION")?.toDoubleOrNull()
                ?.takeIf { it in 0.0..86_400.0 }?.let { (it * 1000).roundToLong() } ?: 0L
            out.add(
                SearchHit(
                    track = Track(
                        id = id,
                        title = name,
                        artist = field(record, "ARTIST") ?: "",
                        album = field(record, "ALBUM") ?: "",
                        duration = formatDuration(durationMs / 1000),
                        durationMs = durationMs,
                        source = TrackSource.Kuwo,
                        artworkUrl = field(record, "web_albumpic_short")?.let(::albumArtworkUrl)
                            ?: field(record, "PICPATH")?.let(::httpsArtworkUrl),
                        isrc = field(record, "ISRC")?.normalizedIsrc(),
                    ),
                    plays = record.optLong("PLAYCNT", 0),
                    relevance = record.optInt("SCORE100", 0),
                )
            )
        }
        if (out.isEmpty() && rows.length() != 0) return null
        val total = root.optLong("TOTAL", -1L)
        if (page == 0 && total > 0 && rows.length() == 0) return null
        val hasMore = rows.length() >= pageSize && (total < 0 || (page + 1L) * pageSize < total)
        return RawSearchPage(out, hasMore)
    }

    private fun field(record: JSONObject, key: String): String? {
        if (record.isNull(key)) return null
        return decode(record.optString(key)).takeIf { it.isNotEmpty() }
    }

    private fun albumArtworkUrl(path: String): String? {
        if (!albumPath.matches(path)) return null
        return "https://img1.kuwo.cn/star/albumcover/500/${path.substringAfter('/')}"
    }

    /**
     * 接口里的艺人/歌名会带 HTML 实体和 \u0026 这类转义（例如「周杰伦\u0026五月天」），
     * 不解码就会在界面上看到一排反斜杠和 u0026。
     */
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
        // 导入音源给的发行封面可能来自任意图片 CDN（如 imge.kugou.com）。
        // 这里只做协议与主机校验，图片类型和体积在 fetchArtwork 里另有限制。
        return uri.buildUpon().scheme("https").build().toString()
    }

    internal data class Artwork(val bytes: ByteArray, val mimeType: String)

    /** 调用方在 IO 线程运行。搜索封面与下载标签读取同一份图源。 */
    internal fun fetchArtwork(track: Track): Artwork? {
        val value = track.artworkUrl ?: return null
        val url = if (track.source == TrackSource.Imported) MusicSourceConfig.httpsUri(value)?.toURL()
            else httpsArtworkUrl(value)?.let(::URL)
        return fetchArtwork(url ?: return null)
    }

    internal fun fetchArtwork(url: URL): Artwork? {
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

    // ---------- 直链缓存 ----------

    private fun cacheFile(context: Context, rid: String) =
        File(File(context.cacheDir, CACHE_DIR).apply { mkdirs() }, rid)

    private fun cachedUrl(context: Context, rid: String): String? {
        val f = cacheFile(context, rid)
        if (!f.isFile) return null
        return try {
            val lines = f.readLines()
            val savedAt = lines.getOrNull(0)?.toLongOrNull() ?: return null
            if (System.currentTimeMillis() - savedAt > CACHE_TTL_MS) return null
            lines.getOrNull(1)?.takeIf { it.startsWith("http") }
        } catch (_: Exception) {
            null
        }
    }

    private fun saveCache(context: Context, rid: String, url: String) {
        try {
            cacheFile(context, rid).writeText("${System.currentTimeMillis()}\n$url")
        } catch (_: Exception) {
            // 缓存写不进去不影响播放
        }
    }

    // ---------- HTTP ----------

    /** 先 https，失败再回落 http；明文由 network_security_config 只放行这三个域名。 */
    private fun get(pathAndQuery: String): String? {
        for (scheme in listOf("https", "http")) {
            request("$scheme://$pathAndQuery")?.let { return it }
        }
        return null
    }

    internal fun request(url: String, followRedirects: Boolean = true): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                instanceFollowRedirects = followRedirects
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9")
            }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(4096)
                val body = StringBuilder()
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    if (body.length + count > 1024 * 1024) return null
                    body.append(buffer, 0, count)
                }
                body.toString()
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
