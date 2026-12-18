package com.qinly.music.playback

import com.qinly.music.data.MusicSourceSelection
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID

/**
 * 原生多平台音乐目录适配器（参考 music-lib 的公开接口字段独立用 Kotlin 实现）：
 * - QQ 音乐（tx）：zzc 签名搜索 + 官方排行榜；配合洛雪 JS 解锁完整播/下；
 * - 酷狗音乐（kg）：公开搜索 + 免费曲目直链 + 官方排行榜；配合洛雪 JS 解锁完整播/下；
 * - 咪咕音乐（mg）：公开搜索；配合洛雪 JS 解锁完整播/下；
 * - 5sing（5sing）：公开搜索 + 原生 sq/hq/lq 免费直链播放与下载。
 */
internal object NativeCatalogs {
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    private const val LIMIT = 25
    private val htmlTag = Regex("<[^>]*>")
    private val qqMask = intArrayOf(89, 39, 179, 150, 218, 82, 58, 252, 177, 52, 186, 123, 120, 64, 242, 133, 143, 161, 121, 179)

    /** 计算 QQ musics.fcg 的 zzc 请求签名（纯 JVM 可测）。 */
    internal fun qqSign(bodyBytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(bodyBytes)
        val hex = digest.joinToString("") { "%02x".format(it) }
        val p1 = intArrayOf(23, 14, 6, 36, 16, 7, 19).joinToString("") { hex[it].toString() }
        val p2 = intArrayOf(16, 1, 32, 12, 19, 27, 8, 5).joinToString("") { hex[it].toString() }
        val xored = ByteArray(20) { i -> (digest[i].toInt() xor qqMask[i]).toByte() }
        val b64 = base64NoPad(xored)
            .replace("+", "").replace("/", "").lowercase()
        return "zzc$p1$b64$p2"
    }

    /** 兼容 minSdk 24 且无 Android Stub 依赖的纯 Kotlin Base64（无填充）。 */
    private fun base64NoPad(bytes: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val sb = StringBuilder((bytes.size * 4 + 2) / 3)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val has1 = i + 1 < bytes.size
            val has2 = i + 2 < bytes.size
            val b1 = if (has1) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (has2) bytes[i + 2].toInt() and 0xFF else 0
            sb.append(alphabet[b0 ushr 2])
            sb.append(alphabet[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            if (has1) sb.append(alphabet[((b1 and 0x0F) shl 2) or (b2 ushr 6)])
            if (has2) sb.append(alphabet[b2 and 0x3F])
            i += 3
        }
        return sb.toString()
    }

    // ---------- QQ 音乐 (tx) ----------

    suspend fun searchQQ(query: String, page: Int, downloadable: Boolean): MusicSearchPage? = withContext(Dispatchers.IO) {
        if (page !in 0..50 || query.isBlank()) return@withContext null
        val searchId = UUID.randomUUID().toString().replace("-", "").uppercase() +
            (System.currentTimeMillis() % 100_000).toString().padStart(5, '0')
        val payload = JSONObject()
            .put("comm", JSONObject().put("ct", "19").put("cv", "1859").put("uin", "0"))
            .put("req_1", JSONObject()
                .put("module", "music.search.SearchCgiService")
                .put("method", "DoSearchForQQMusicDesktop")
                .put("param", JSONObject()
                    .put("grp", 1)
                    .put("num_per_page", LIMIT)
                    .put("page_num", page + 1)
                    .put("query", query.trim())
                    .put("remoteplace", "txt.newclient.top")
                    .put("searchid", searchId)
                    .put("search_type", 0)))
        val raw = payload.toString().toByteArray(Charsets.UTF_8)
        val body = postJson("https://u.y.qq.com/cgi-bin/musics.fcg?sign=${qqSign(raw)}", raw, "https://y.qq.com/")
            ?: return@withContext null
        parseQQSearch(body, page, downloadable)
    }

    internal fun parseQQSearch(body: String, page: Int, downloadable: Boolean): MusicSearchPage? {
        val root = try { JSONObject(body) } catch (_: JSONException) { return null }
        val list = root.optJSONObject("req_1")?.optJSONObject("data")
            ?.optJSONObject("body")?.optJSONObject("song")?.optJSONArray("list") ?: return null
        val out = mutableListOf<Track>()
        for (i in 0 until minOf(list.length(), LIMIT)) {
            val row = list.optJSONObject(i) ?: continue
            val mid = row.optString("mid").trim().takeIf { it.isNotEmpty() } ?: continue
            val title = row.optString("name").ifBlank { row.optString("title") }.trim().takeIf { it.isNotEmpty() } ?: continue
            val singers = row.optJSONArray("singer")
            val artist = (0 until minOf(singers?.length() ?: 0, 12)).mapNotNull {
                singers?.optJSONObject(it)?.optString("name")?.trim()?.takeIf(String::isNotEmpty)
            }.joinToString(" / ")
            val albumObj = row.optJSONObject("album")
            val albumName = albumObj?.optString("name").orEmpty().trim()
            val albumMid = albumObj?.optString("mid").orEmpty().trim()
            val sec = row.optLong("interval").coerceIn(0L, 86_400L)
            val cover = if (albumMid.isNotEmpty()) "https://y.gtimg.cn/music/photo_new/T002R300x300M000$albumMid.jpg" else null
            val tid = MusicSourceSelection.QQ.trackId(mid) ?: continue
            out.add(Track(
                id = tid, title = title, artist = artist, album = albumName,
                duration = KuwoSource.formatDuration(sec), durationMs = sec * 1000L,
                source = TrackSource.Imported, artworkUrl = cover, downloadable = downloadable,
            ))
        }
        return MusicSearchPage(out, if (list.length() >= LIMIT) page + 1 else null)
    }

    suspend fun qqCharts(): List<MusicCollection>? = withContext(Dispatchers.IO) {
        val payload = """{"comm":{"cv":4747474,"ct":24,"format":"json","inCharset":"utf-8","outCharset":"utf-8","notice":0,"platform":"yqq.json","needNewCode":1,"uin":"0"},"topList":{"module":"musicToplist.ToplistInfoServer","method":"GetAll","param":{}}}"""
        val url = "https://u.y.qq.com/cgi-bin/musicu.fcg?format=json&data=${URLEncoder.encode(payload, "UTF-8")}"
        val body = getWithReferer(url, "https://y.qq.com/") ?: return@withContext null
        val root = try { JSONObject(body) } catch (_: JSONException) { return@withContext null }
        val groups = root.optJSONObject("topList")?.optJSONObject("data")?.optJSONArray("group") ?: return@withContext null
        val out = mutableListOf<MusicCollection>()
        for (g in 0 until groups.length()) {
            val tops = groups.optJSONObject(g)?.optJSONArray("toplist") ?: continue
            for (i in 0 until tops.length()) {
                val item = tops.optJSONObject(i) ?: continue
                if (item.optInt("recType") == 10010) continue
                val id = item.optInt("topId").takeIf { it > 0 }?.toString() ?: continue
                val name = item.optString("title").trim().takeIf { it.isNotEmpty() } ?: continue
                val cover = item.optString("frontPicUrl").ifBlank { item.optString("headPicUrl") }
                    .replaceFirst("http://", "https://").takeIf { it.startsWith("https://") }
                out.add(MusicCollection(
                    id = id, title = CollectionTitleSanitizer.sanitize(name, isChart = true),
                    cover = cover, chart = true,
                    date = item.optString("updateTime").take(10), platform = "tx",
                ))
                if (out.size >= 16) return@withContext out
            }
        }
        out.takeIf { it.isNotEmpty() }
    }

    suspend fun qqChartTracks(topId: String, downloadable: Boolean): MusicSearchPage? = withContext(Dispatchers.IO) {
        val url = "https://c.y.qq.com/v8/fcg-bin/fcg_v8_toplist_cp.fcg?tpl=3&page=detail&topid=$topId&type=top&song_begin=0&song_num=50&format=json"
        val body = getWithReferer(url, "https://y.qq.com/") ?: return@withContext null
        val root = try { JSONObject(body) } catch (_: JSONException) { return@withContext null }
        val list = root.optJSONArray("songlist") ?: return@withContext null
        val out = mutableListOf<Track>()
        for (i in 0 until list.length()) {
            val data = list.optJSONObject(i)?.optJSONObject("data") ?: continue
            val mid = data.optString("songmid").trim().takeIf { it.isNotEmpty() } ?: continue
            val title = data.optString("songname").trim().takeIf { it.isNotEmpty() } ?: continue
            val singers = data.optJSONArray("singer")
            val artist = (0 until minOf(singers?.length() ?: 0, 12)).mapNotNull {
                singers?.optJSONObject(it)?.optString("name")?.trim()?.takeIf(String::isNotEmpty)
            }.joinToString(" / ")
            val albumMid = data.optString("albummid").trim()
            val sec = data.optLong("interval").coerceIn(0L, 86_400L)
            val cover = if (albumMid.isNotEmpty()) "https://y.gtimg.cn/music/photo_new/T002R300x300M000$albumMid.jpg" else null
            val tid = MusicSourceSelection.QQ.trackId(mid) ?: continue
            out.add(Track(
                id = tid, title = title, artist = artist, album = data.optString("albumname").trim(),
                duration = KuwoSource.formatDuration(sec), durationMs = sec * 1000L,
                source = TrackSource.Imported, artworkUrl = cover, downloadable = downloadable,
            ))
        }
        MusicSearchPage(out.distinctBy { it.id }, null)
    }

    suspend fun qqPlaylistGroups(): List<CollectionGroup>? = withContext(Dispatchers.IO) {
        val url = "https://c.y.qq.com/splcloud/fcgi-bin/fcg_get_diss_tag_conf.fcg?format=json&inCharset=utf8&outCharset=utf-8"
        val body = getWithReferer(url, "https://y.qq.com/") ?: return@withContext null
        val root = try { JSONObject(body) } catch (_: JSONException) { return@withContext null }
        val cats = root.optJSONObject("data")?.optJSONArray("categories") ?: return@withContext null
        val out = mutableListOf<CollectionGroup>()
        for (i in 0 until cats.length()) {
            val g = cats.optJSONObject(i) ?: continue
            val gName = cleanHtml(g.optString("categoryGroupName"))
            val items = g.optJSONArray("items") ?: continue
            val tags = mutableListOf<CollectionTag>()
            for (j in 0 until items.length()) {
                val t = items.optJSONObject(j) ?: continue
                val id = t.optInt("categoryId", -1).takeIf { it > 0 && it != 10000000 }?.toString() ?: continue
                val name = cleanHtml(t.optString("categoryName")).takeIf { it.isNotEmpty() } ?: continue
                tags += CollectionTag(id, name)
            }
            if (gName.isNotEmpty() && tags.isNotEmpty()) out += CollectionGroup(gName, tags.take(24))
        }
        out.takeIf { it.isNotEmpty() }
    }

    suspend fun qqPlaylists(tagId: String?): List<MusicCollection>? = withContext(Dispatchers.IO) {
        val catId = tagId?.takeIf { it.all(Char::isDigit) } ?: "10000000"
        val url = "https://c.y.qq.com/splcloud/fcgi-bin/fcg_get_diss_by_tag.fcg?picmid=1&rnd=0.5&g_tk=5381&loginUin=0&hostUin=0&format=json&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0&categoryId=$catId&sortId=5&sin=0&ein=17"
        val body = getWithReferer(url, "https://y.qq.com/") ?: return@withContext null
        val root = try { JSONObject(body) } catch (_: JSONException) { return@withContext null }
        val list = root.optJSONObject("data")?.optJSONArray("list") ?: return@withContext null
        val out = mutableListOf<MusicCollection>()
        for (i in 0 until minOf(list.length(), 18)) {
            val row = list.optJSONObject(i) ?: continue
            val id = row.optString("dissid").trim().takeIf { it.isNotEmpty() } ?: continue
            val name = cleanHtml(row.optString("dissname")).takeIf { it.isNotEmpty() } ?: continue
            val cover = row.optString("imgurl").replaceFirst("http://", "https://").takeIf { it.startsWith("https://") }
            out += MusicCollection(
                id = id, title = CollectionTitleSanitizer.sanitize(name, isChart = false),
                cover = cover, chart = false, platform = "tx",
            )
        }
        out.takeIf { it.isNotEmpty() }
    }

    suspend fun qqPlaylistTracks(dissId: String, downloadable: Boolean): MusicSearchPage? = withContext(Dispatchers.IO) {
        val tidNum = dissId.toLongOrNull() ?: return@withContext null
        val payload = JSONObject()
            .put("comm", JSONObject().put("ct", 24).put("cv", 0).put("format", "json").put("uin", 0))
            .put("req_1", JSONObject()
                .put("module", "music.srfDissInfo.aiDissInfo")
                .put("method", "uniform_get_Dissinfo")
                .put("param", JSONObject()
                    .put("disstid", tidNum).put("userinfo", 1).put("tag", 1)
                    .put("is_pc", 1).put("guid", "10000").put("song_begin", 0).put("song_num", 60)))
            .toString().toByteArray(Charsets.UTF_8)
        val body = postJson("https://u.y.qq.com/cgi-bin/musicu.fcg", payload, "https://y.qq.com/") ?: return@withContext null
        val root = try { JSONObject(body) } catch (_: JSONException) { return@withContext null }
        val list = root.optJSONObject("req_1")?.optJSONObject("data")?.optJSONArray("songlist") ?: return@withContext null
        val out = mutableListOf<Track>()
        for (i in 0 until list.length()) {
            val row = list.optJSONObject(i) ?: continue
            val mid = row.optString("mid").trim().takeIf { it.isNotEmpty() } ?: continue
            val title = row.optString("name").ifBlank { row.optString("title") }.trim().takeIf { it.isNotEmpty() } ?: continue
            val singers = row.optJSONArray("singer")
            val artist = (0 until minOf(singers?.length() ?: 0, 12)).mapNotNull {
                singers?.optJSONObject(it)?.optString("name")?.trim()?.takeIf(String::isNotEmpty)
            }.joinToString(" / ")
            val albumObj = row.optJSONObject("album")
            val albumMid = albumObj?.optString("mid").orEmpty().trim()
            val sec = row.optLong("interval").coerceIn(0L, 86_400L)
            val cover = if (albumMid.isNotEmpty()) "https://y.gtimg.cn/music/photo_new/T002R300x300M000$albumMid.jpg" else null
            val tid = MusicSourceSelection.QQ.trackId(mid) ?: continue
            out += Track(
                id = tid, title = title, artist = artist, album = albumObj?.optString("name").orEmpty().trim(),
                duration = KuwoSource.formatDuration(sec), durationMs = sec * 1000L,
                source = TrackSource.Imported, artworkUrl = cover, downloadable = downloadable,
            )
        }
        MusicSearchPage(out.distinctBy { it.id }, null)
    }

    // ---------- 酷狗音乐 (kg) ----------

    suspend fun searchKugou(
        query: String,
        page: Int,
        downloadable: Boolean,
        prioritizeFree: Boolean = true,
    ): MusicSearchPage? = withContext(Dispatchers.IO) {
        if (page !in 0..50 || query.isBlank()) return@withContext null
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val url = "http://songsearch.kugou.com/song_search_v2?keyword=$q&platform=WebFilter&format=json&page=${page + 1}&pagesize=$LIMIT&userid=-1&filter=2&iscorrection=1&privilege_filter=0"
        val body = getWithReferer(url, "https://www.kugou.com/") ?: return@withContext null
        parseKugouSearch(body, page, downloadable, prioritizeFree)
    }

    internal fun parseKugouSearch(
        body: String,
        page: Int,
        downloadable: Boolean,
        prioritizeFree: Boolean = true,
    ): MusicSearchPage? {
        val root = try { JSONObject(body) } catch (_: JSONException) { return null }
        val list = root.optJSONObject("data")?.optJSONArray("lists") ?: return null
        val freeTracks = mutableListOf<Track>()
        val paidTracks = mutableListOf<Track>()
        for (i in 0 until minOf(list.length(), LIMIT)) {
            val row = list.optJSONObject(i) ?: continue
            val hash = row.optString("FileHash").ifBlank { row.optString("HQFileHash") }
                .ifBlank { row.optString("SQFileHash") }.trim().takeIf { it.isNotEmpty() } ?: continue
            val title = cleanHtml(row.optString("SongName")).takeIf { it.isNotEmpty() } ?: continue
            val artist = cleanHtml(row.optString("SingerName"))
            val album = cleanHtml(row.optString("AlbumName"))
            val sec = row.optLong("Duration").coerceIn(0L, 86_400L)
            val img = row.optString("Image").replace("{size}", "240").replaceFirst("http://", "https://")
                .takeIf { it.startsWith("https://") }
            val tid = MusicSourceSelection.KUGOU.trackId(hash) ?: continue
            val track = Track(
                id = tid, title = title, artist = artist, album = album,
                duration = KuwoSource.formatDuration(sec), durationMs = sec * 1000L,
                source = TrackSource.Imported, artworkUrl = img, downloadable = downloadable,
            )
            val isFree = row.optInt("Privilege", 0) == 0 && row.optInt("PayType", 0) == 0
            if (prioritizeFree && !isFree) paidTracks.add(track) else freeTracks.add(track)
        }
        val merged = (freeTracks + paidTracks).distinctBy { it.id }
        return MusicSearchPage(merged, if (list.length() >= LIMIT) page + 1 else null)
    }

    /** 提取酷狗免费直链：主 url 为空时自动读取 backup_url 备用直链数组。 */
    internal fun extractKugouPlayUrl(body: String): String? {
        val root = try { JSONObject(body) } catch (_: JSONException) { return null }
        val primary = root.optString("url").trim()
            .takeIf { it.startsWith("http://") || it.startsWith("https://") }
        if (primary != null) return primary
        val backups = root.optJSONArray("backup_url") ?: return null
        for (i in 0 until backups.length()) {
            val candidate = backups.optString(i).trim()
            if (candidate.startsWith("http://") || candidate.startsWith("https://")) return candidate
        }
        return null
    }

    suspend fun kugouFreePlayUrl(hash: String): String? = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(hash, "UTF-8")
        for (scheme in listOf("https", "http")) {
            val url = "$scheme://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash=$encoded"
            val body = getWithReferer(url, "$scheme://m.kugou.com") ?: continue
            extractKugouPlayUrl(body)?.let { return@withContext it }
        }
        null
    }

    /**
     * 同源免费版替代：酷狗榜单/搜索主条目为 VIP（Privilege=10）时，
     * 在站内按免费优先检索同曲完整免费版（排除短试听及版本冲突），最多试前 3 个高分候选。
     */
    suspend fun findKugouFreeAlternativeUrl(track: Track, excludeHash: String): String? = withContext(Dispatchers.IO) {
        val query = listOf(track.title, track.artist).filter(String::isNotBlank).joinToString(" ").trim()
        if (query.isEmpty()) return@withContext null
        val page = searchKugou(query, page = 0, downloadable = true, prioritizeFree = true) ?: return@withContext null
        val candidates = OnlineMusicSources.rankSameTrackCandidates(
            target = track,
            candidates = page.tracks.filter { cand ->
                val h = MusicSourceSelection.KUGOU.remoteTrackId(cand.id)
                h != null && !h.equals(excludeHash, ignoreCase = true) &&
                    (cand.durationMs <= 0L || cand.durationMs >= 60_000L)
            },
            maxDurationDiffMs = 25_000L,
            requireExactTitleWhenRelaxed = true,
        )
        for (alt in candidates.take(3)) {
            val h = MusicSourceSelection.KUGOU.remoteTrackId(alt.id) ?: continue
            kugouFreePlayUrl(h)?.let { return@withContext it }
        }
        null
    }

    suspend fun kugouCharts(): List<MusicCollection>? = withContext(Dispatchers.IO) {
        val url = "http://mobilecdn.kugou.com/api/v3/rank/list?version=9108&plat=0&showtype=2&parentid=0&apiver=2&area_code=1&withsong=0&page=1&pagesize=20"
        val body = getWithReferer(url, "http://m.kugou.com") ?: return@withContext null
        val root = try { JSONObject(body) } catch (_: JSONException) { return@withContext null }
        val info = root.optJSONObject("data")?.optJSONArray("info") ?: return@withContext null
        val out = mutableListOf<MusicCollection>()
        for (i in 0 until minOf(info.length(), 16)) {
            val item = info.optJSONObject(i) ?: continue
            val id = item.optInt("rankid").takeIf { it > 0 }?.toString() ?: continue
            val name = item.optString("rankname").trim().takeIf { it.isNotEmpty() } ?: continue
            val cover = item.optString("imgurl").ifBlank { item.optString("img_9") }
                .replace("{size}", "400").replaceFirst("http://", "https://")
                .takeIf { it.startsWith("https://") }
            out.add(MusicCollection(
                id = id, title = CollectionTitleSanitizer.sanitize(name, isChart = true),
                cover = cover, chart = true,
                date = item.optString("rank_id_publish_date").take(10), platform = "kg",
            ))
        }
        out.takeIf { it.isNotEmpty() }
    }

    suspend fun kugouChartTracks(rankId: String, page: Int, downloadable: Boolean = true): MusicSearchPage? = withContext(Dispatchers.IO) {
        val url = "http://mobilecdn.kugou.com/api/v3/rank/song?version=9108&rankid=$rankId&page=${page + 1}&pagesize=50&plat=0"
        val body = getWithReferer(url, "http://m.kugou.com") ?: return@withContext null
        parseKugouSongList(body, page, downloadable)
    }

    suspend fun kugouPlaylistGroups(): List<CollectionGroup>? = withContext(Dispatchers.IO) {
        val recBody = getWithReferer("http://mobilecdnbj.kugou.com/api/v3/tag/recommend?showtype=3&apiver=2&plat=0", "http://m.kugou.com")
        val hotTags = recBody?.let { raw ->
            try {
                val arr = JSONObject(raw).optJSONObject("data")?.optJSONArray("info")
                (0 until (arr?.length() ?: 0)).mapNotNull { i ->
                    val item = arr?.optJSONObject(i) ?: return@mapNotNull null
                    val id = item.optInt("id").takeIf { it > 0 }?.toString() ?: return@mapNotNull null
                    val name = item.optString("name").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    CollectionTag(id, name)
                }
            } catch (_: JSONException) { emptyList() }
        }.orEmpty()
        val listBody = getWithReferer("http://mobilecdnbj.kugou.com/api/v3/tag/list?pid=0&apiver=2&plat=0", "http://m.kugou.com")
        val catTags = listBody?.let { raw ->
            try {
                val arr = JSONObject(raw).optJSONObject("data")?.optJSONArray("info")
                (0 until (arr?.length() ?: 0)).mapNotNull { i ->
                    val item = arr?.optJSONObject(i) ?: return@mapNotNull null
                    val id = item.optInt("id").takeIf { it > 0 }?.toString() ?: return@mapNotNull null
                    val name = item.optString("name").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    CollectionTag(id, name)
                }
            } catch (_: JSONException) { emptyList() }
        }.orEmpty()
        val groups = mutableListOf<CollectionGroup>()
        if (hotTags.isNotEmpty()) groups += CollectionGroup("精选", hotTags)
        if (catTags.isNotEmpty()) groups += CollectionGroup("分类", catTags)
        groups.takeIf { it.isNotEmpty() }
    }

    suspend fun kugouPlaylists(tagId: String?): List<MusicCollection>? = withContext(Dispatchers.IO) {
        val cid = tagId?.takeIf { it.all(Char::isDigit) } ?: "0"
        val url = "http://mobilecdnbj.kugou.com/api/v3/category/special?plat=0&sort=5&categoryid=$cid&page=1&pagesize=18&ugc=1"
        val body = getWithReferer(url, "http://m.kugou.com") ?: return@withContext null
        val root = try { JSONObject(body) } catch (_: JSONException) { return@withContext null }
        val info = root.optJSONObject("data")?.optJSONArray("info") ?: return@withContext null
        val out = mutableListOf<MusicCollection>()
        for (i in 0 until minOf(info.length(), 18)) {
            val item = info.optJSONObject(i) ?: continue
            val id = item.optInt("specialid").takeIf { it > 0 }?.toString() ?: continue
            val name = cleanHtml(item.optString("specialname")).takeIf { it.isNotEmpty() } ?: continue
            val cover = item.optString("imgurl").replace("{size}", "400")
                .replaceFirst("http://", "https://").takeIf { it.startsWith("https://") }
            out += MusicCollection(
                id = id, title = CollectionTitleSanitizer.sanitize(name, isChart = false),
                cover = cover, chart = false,
                date = item.optString("publishtime").take(10), platform = "kg",
            )
        }
        out.takeIf { it.isNotEmpty() }
    }

    suspend fun kugouPlaylistTracks(specialId: String, page: Int, downloadable: Boolean = true): MusicSearchPage? = withContext(Dispatchers.IO) {
        val url = "http://mobilecdnbj.kugou.com/api/v3/special/song?version=9108&specialid=$specialId&page=${page + 1}&pagesize=50&plat=0"
        val body = getWithReferer(url, "http://m.kugou.com") ?: return@withContext null
        parseKugouSongList(body, page, downloadable)
    }

    private fun parseKugouSongList(body: String, page: Int, downloadable: Boolean): MusicSearchPage? {
        val root = try { JSONObject(body) } catch (_: JSONException) { return null }
        val info = root.optJSONObject("data")?.optJSONArray("info") ?: return null
        val out = mutableListOf<Track>()
        for (i in 0 until info.length()) {
            val row = info.optJSONObject(i) ?: continue
            val hash = row.optString("hash").trim().takeIf { it.isNotEmpty() } ?: continue
            val fn = row.optString("filename").trim()
            val parts = fn.split(" - ", limit = 2)
            val artist = if (parts.size == 2) parts[0].trim() else ""
            val title = (if (parts.size == 2) parts[1].trim() else fn).takeIf { it.isNotEmpty() } ?: continue
            val sec = row.optLong("duration").coerceIn(0L, 86_400L)
            val tid = MusicSourceSelection.KUGOU.trackId(hash) ?: continue
            out.add(Track(
                id = tid, title = title, artist = artist, album = row.optString("remark").trim(),
                duration = KuwoSource.formatDuration(sec), durationMs = sec * 1000L,
                source = TrackSource.Imported, downloadable = downloadable,
            ))
        }
        return MusicSearchPage(out.distinctBy { it.id }, if (info.length() >= 50) page + 1 else null)
    }

    // ---------- 咪咕音乐 (mg) ----------

    suspend fun searchMigu(query: String, page: Int, downloadable: Boolean): MusicSearchPage? = withContext(Dispatchers.IO) {
        if (page !in 0..50 || query.isBlank()) return@withContext null
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val sw = URLEncoder.encode("""{"song":1,"album":0,"singer":0,"tagSong":0,"mvSong":0,"songlist":0,"bestShow":1}""", "UTF-8")
        val url = "http://pd.musicapp.migu.cn/MIGUM2.0/v1.0/content/search_all.do?ua=Android_migu&version=5.0.1&text=$q&pageNo=${page + 1}&pageSize=$LIMIT&searchSwitch=$sw"
        val body = getWithReferer(url, "https://music.migu.cn/") ?: return@withContext null
        val root = try { JSONObject(body) } catch (_: JSONException) { return@withContext null }
        val rows = root.optJSONObject("songResultData")?.optJSONArray("result") ?: return@withContext null
        val out = mutableListOf<Track>()
        for (i in 0 until minOf(rows.length(), LIMIT)) {
            val row = rows.optJSONObject(i) ?: continue
            val cid = row.optString("copyrightId").trim().takeIf { it.isNotEmpty() } ?: continue
            val title = row.optString("name").trim().takeIf { it.isNotEmpty() } ?: continue
            val singers = row.optJSONArray("singers")
            val artist = (0 until minOf(singers?.length() ?: 0, 10)).mapNotNull {
                singers?.optJSONObject(it)?.optString("name")?.trim()?.takeIf(String::isNotEmpty)
            }.joinToString(" / ")
            val album = row.optJSONArray("albums")?.optJSONObject(0)?.optString("name").orEmpty().trim()
            val cover = row.optJSONArray("imgItems")?.optJSONObject(0)?.optString("img")
                ?.replaceFirst("http://", "https://")?.takeIf { it.startsWith("https://") }
            val sec = parseDurationSeconds(row.opt("duration"))
                ?: parseDurationSeconds(row.opt("songDuration"))
                ?: parseDurationSeconds(row.opt("length"))
                ?: parseDurationSeconds(row.opt("timeLength"))
                ?: 0L
            val tid = MusicSourceSelection.MIGU.trackId(cid) ?: continue
            out.add(Track(
                id = tid, title = title, artist = artist, album = album,
                duration = if (sec > 0L) KuwoSource.formatDuration(sec) else "--:--",
                durationMs = sec * 1000L,
                source = TrackSource.Imported, artworkUrl = cover, downloadable = downloadable,
            ))
        }
        MusicSearchPage(out.distinctBy { it.id }, if (rows.length() >= LIMIT) page + 1 else null)
    }

    // ---------- 5sing (原生免登录可播可下) ----------

    suspend fun searchFiveSing(query: String, page: Int): MusicSearchPage? = withContext(Dispatchers.IO) {
        if (page !in 0..50 || query.isBlank()) return@withContext null
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val url = "http://search.5sing.kugou.com/home/json?keyword=$q&sort=1&page=${page + 1}&filter=0&type=0"
        val body = getWithReferer(url, "http://5sing.kugou.com/") ?: return@withContext null
        parseFiveSingSearch(body, page)
    }

    internal fun parseFiveSingSearch(body: String, page: Int): MusicSearchPage? {
        val root = try { JSONObject(body) } catch (_: JSONException) { return null }
        val rows = root.optJSONArray("list") ?: return null
        val out = mutableListOf<Track>()
        for (i in 0 until minOf(rows.length(), LIMIT)) {
            val row = rows.optJSONObject(i) ?: continue
            val sid = row.optLong("songId").takeIf { it > 0 }?.toString() ?: continue
            val stype = row.optString("typeEname").trim().ifEmpty { "yc" }
            val title = cleanHtml(row.optString("songName")).takeIf { it.isNotEmpty() } ?: continue
            val artist = cleanHtml(row.optString("singer"))
            val size = row.optLong("songSize", 0L)
            val estSec = if (size > 0) ((size * 8) / 192_000L).coerceIn(1L, 3600L) else 0L
            val tid = MusicSourceSelection.FIVESING.trackId("$sid|$stype") ?: continue
            out.add(Track(
                id = tid, title = title, artist = artist, album = "",
                duration = KuwoSource.formatDuration(estSec), durationMs = estSec * 1000L,
                source = TrackSource.Imported, downloadable = true,
            ))
        }
        return MusicSearchPage(out.distinctBy { it.id }, if (rows.length() >= 10) page + 1 else null)
    }

    suspend fun fiveSingAudioUrl(remoteId: String, quality: Quality): String? = withContext(Dispatchers.IO) {
        val parts = remoteId.split("|")
        val songId = parts.getOrNull(0)?.takeIf { it.all(Char::isDigit) } ?: return@withContext null
        val songType = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: "yc"
        val url = "http://mobileapi.5sing.kugou.com/song/getSongUrl?songid=$songId&songtype=$songType"
        val body = getWithReferer(url, "http://5sing.kugou.com/") ?: return@withContext null
        val root = try { JSONObject(body) } catch (_: JSONException) { return@withContext null }
        if (root.optInt("code") != 1000) return@withContext null
        val data = root.optJSONObject("data") ?: return@withContext null
        val order = when (quality) {
            Quality.LOSSLESS -> listOf("squrl", "squrl_backup", "hqurl", "hqurl_backup", "lqurl", "lqurl_backup")
            Quality.HIGH -> listOf("hqurl", "hqurl_backup", "lqurl", "lqurl_backup", "squrl")
            else -> listOf("lqurl", "lqurl_backup", "hqurl", "hqurl_backup")
        }
        order.firstNotNullOfOrNull { key ->
            data.optString(key).trim().takeIf { it.startsWith("http://") || it.startsWith("https://") }
        }
    }

    // ---------- 工具 ----------

    internal fun cleanHtml(raw: String): String =
        KuwoSource.decode(raw.replace(htmlTag, "")).trim()

    /** 兼容秒数、毫秒数与 mm:ss / hh:mm:ss 字符串格式的时长解析。 */
    internal fun parseDurationSeconds(raw: Any?): Long? {
        if (raw == null || raw == JSONObject.NULL) return null
        if (raw is Number) {
            val v = raw.toLong()
            return when {
                v <= 0L -> null
                v > 86_400L -> (v / 1000L).coerceIn(1L, 86_400L)
                else -> v
            }
        }
        val text = raw.toString().trim()
        if (text.isEmpty()) return null
        text.toLongOrNull()?.let { num ->
            return when {
                num <= 0L -> null
                num > 86_400L -> (num / 1000L).coerceIn(1L, 86_400L)
                else -> num
            }
        }
        val parts = text.split(':').mapNotNull { it.trim().toLongOrNull() }
        return when (parts.size) {
            2 -> (parts[0] * 60L + parts[1]).takeIf { it in 1L..86_400L }
            3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]).takeIf { it in 1L..86_400L }
            else -> null
        }
    }

    private fun getWithReferer(url: String, referer: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Referer", referer)
            }
            if (conn.responseCode !in 200..299) return null
            readUtf8Limited(conn)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun postJson(url: String, body: ByteArray, referer: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 8000
                doOutput = true
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Referer", referer)
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json, text/plain, */*")
            }
            conn.outputStream.use { it.write(body) }
            if (conn.responseCode !in 200..299) return null
            readUtf8Limited(conn)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun readUtf8Limited(conn: HttpURLConnection): String? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        conn.inputStream.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (out.size() + n > 1024 * 1024) return null
                out.write(buf, 0, n)
            }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }
}
