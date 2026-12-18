package com.qinly.music.playback

import com.qinly.music.data.MusicSourceConfig
import com.qinly.music.data.MusicSourceSelection
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.net.URLEncoder

/** 音源 B 公开目录：免登录免费完整曲目支持直接播放与 320k/128k 下载；激活洛雪 JS 时放开全曲目。 */
internal object NetEaseCatalog {
    val source = MusicSourceSelection.NET_EASE
    private const val LIMIT = 30
    private val numeric = Regex("[1-9][0-9]{0,17}")

    private suspend fun request(path: String): JSONObject? {
        val outcome = QinlyHttp.getText(
            url = source.origin + path,
            headers = mapOf(
                "Referer" to "https://music.163.com/",
                "Origin" to "https://music.163.com",
                "Cookie" to "os=pc",
                "Accept" to "application/json, text/plain, */*",
            ),
            connectTimeoutMs = 8_000,
            readTimeoutMs = 8_000,
            maxBytes = 1024 * 1024,
            followRedirects = false,
            allowHttp = false,
            allowPrivateHosts = false,
            retryOnce = true,
            breaker = null,
        )
        val body = (outcome as? HttpOutcome.Ok)?.value ?: return null
        return try { JSONObject(body) } catch (_: JSONException) { null }
    }

    suspend fun search(query: String, page: Int, unlockedByLx: Boolean = false): MusicSearchPage? =
        withContext(Dispatchers.IO) {
            if (page !in 0..999 || query.isBlank()) return@withContext null
            val q = URLEncoder.encode(query.trim(), "UTF-8")
            val path = source.searchPath + "?s=$q&type=1&limit=$LIMIT&offset=" + page * LIMIT
            val root = request(path) ?: return@withContext null
            if (root.optInt("code") != 200) return@withContext null
            val result = root.optJSONObject("result") ?: return@withContext null
            val total = result.optInt("songCount", -1)
            if (total == 0) return@withContext MusicSearchPage(emptyList(), null)
            val rows = result.optJSONArray("songs") ?: return@withContext null
            val songs = linkedMapOf<String, Track>()
            for (i in 0 until minOf(rows.length(), LIMIT)) {
                val row = rows.optJSONObject(i) ?: continue
                val id = row.optString("id").takeIf(numeric::matches) ?: continue
                val title = row.optString("name").trim().takeIf { it.isNotBlank() } ?: continue
                val artists = row.optJSONArray("artists")
                val artist = (0 until minOf(artists?.length() ?: 0, 20)).mapNotNull {
                    artists?.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank)
                }.joinToString(" / ")
                val duration = row.optLong("duration").coerceIn(0L, 86_400_000L)
                val albumObj = row.optJSONObject("album")
                val pic = albumObj?.optString("picUrl")?.replaceFirst("http://", "https://")
                    ?.takeIf { it.startsWith("https://") }
                songs[id] = Track(
                    id = source.trackId(id) ?: continue, title = title, artist = artist,
                    album = albumObj?.optString("name").orEmpty(),
                    duration = KuwoSource.formatDuration(duration / 1000), durationMs = duration,
                    source = TrackSource.Imported, artworkUrl = pic, downloadable = true,
                )
            }
            val next = if (rows.length() >= LIMIT && (total < 0 || (page + 1) * LIMIT < total)) page + 1 else null
            if (songs.isEmpty()) return@withContext if (rows.length() == 0) MusicSearchPage(emptyList(), null) else null
            if (unlockedByLx) return@withContext MusicSearchPage(songs.values.toList(), next)
            // 自带模式仅保留免登录可取完整直链的曲目，播和下全部放开。
            ensureActive()
            val playable = links(songs.keys, level = "standard") ?: return@withContext null
            MusicSearchPage(songs.filterKeys { it in playable }.values.toList(), next)
        }

    suspend fun charts(): List<MusicCollection>? = withContext(Dispatchers.IO) {
        val root = request("/api/toplist") ?: return@withContext null
        if (root.optInt("code") != 200) return@withContext null
        val list = root.optJSONArray("list") ?: return@withContext null
        val out = mutableListOf<MusicCollection>()
        for (i in 0 until minOf(list.length(), 18)) {
            val row = list.optJSONObject(i) ?: continue
            val id = row.optLong("id").takeIf { it > 0 }?.toString() ?: continue
            val name = row.optString("name").trim().takeIf { it.isNotEmpty() } ?: continue
            val cover = row.optString("coverImgUrl").replaceFirst("http://", "https://")
                .takeIf { it.startsWith("https://") }
            out.add(MusicCollection(
                id = id, title = CollectionTitleSanitizer.sanitize(name, isChart = true), cover = cover, chart = true,
                date = row.optString("updateFrequency").take(16), platform = "wy",
            ))
        }
        out.takeIf { it.isNotEmpty() }
    }

    suspend fun playlistGroups(): List<CollectionGroup>? = withContext(Dispatchers.IO) {
        val root = request("/api/playlist/catalogue") ?: return@withContext null
        if (root.optInt("code") != 200) return@withContext null
        val cats = root.optJSONObject("categories") ?: return@withContext null
        val subs = root.optJSONArray("sub") ?: return@withContext null
        val grouped = linkedMapOf<String, MutableList<CollectionTag>>()
        val keys = cats.keys()
        val orderedKeys = mutableListOf<String>()
        while (keys.hasNext()) orderedKeys += keys.next()
        orderedKeys.sortedBy { it.toIntOrNull() ?: 99 }.forEach { k ->
            val groupName = cats.optString(k).trim()
            if (groupName.isNotEmpty()) grouped[k] = mutableListOf()
        }
        for (i in 0 until subs.length()) {
            val sub = subs.optJSONObject(i) ?: continue
            val catKey = sub.optInt("category", -1).toString()
            val name = sub.optString("name").trim().takeIf { it.isNotEmpty() } ?: continue
            grouped[catKey]?.add(CollectionTag(id = name, name = name))
        }
        grouped.entries.mapNotNull { (k, tags) ->
            val title = cats.optString(k).trim()
            if (title.isEmpty() || tags.isEmpty()) null else CollectionGroup(title, tags.take(24))
        }.takeIf { it.isNotEmpty() }
    }

    suspend fun playlists(tag: String?): List<MusicCollection>? = withContext(Dispatchers.IO) {
        val cat = URLEncoder.encode(tag?.takeIf { it.isNotBlank() } ?: "全部", "UTF-8")
        val root = request("/api/playlist/list?cat=$cat&order=hot&offset=0&limit=18") ?: return@withContext null
        if (root.optInt("code") != 200) return@withContext null
        val list = root.optJSONArray("playlists") ?: return@withContext null
        val out = mutableListOf<MusicCollection>()
        for (i in 0 until minOf(list.length(), 18)) {
            val row = list.optJSONObject(i) ?: continue
            val id = row.optLong("id").takeIf { it > 0 }?.toString() ?: continue
            val name = row.optString("name").trim().takeIf { it.isNotEmpty() } ?: continue
            val cover = row.optString("coverImgUrl").replaceFirst("http://", "https://")
                .takeIf { it.startsWith("https://") }
            out.add(MusicCollection(
                id = id, title = CollectionTitleSanitizer.sanitize(name, isChart = false),
                cover = cover, chart = false, platform = "wy",
            ))
        }
        out.takeIf { it.isNotEmpty() }
    }

    suspend fun chartTracks(playlistId: String): MusicSearchPage? = withContext(Dispatchers.IO) {
        if (!numeric.matches(playlistId)) return@withContext null
        val root = request("/api/v6/playlist/detail?id=$playlistId&n=100") ?: return@withContext null
        if (root.optInt("code") != 200) return@withContext null
        val tracks = root.optJSONObject("playlist")?.optJSONArray("tracks") ?: return@withContext null
        val out = mutableListOf<Track>()
        for (i in 0 until minOf(tracks.length(), 100)) {
            val row = tracks.optJSONObject(i) ?: continue
            val id = row.optLong("id").takeIf { it > 0 }?.toString() ?: continue
            val title = row.optString("name").trim().takeIf { it.isNotEmpty() } ?: continue
            val ar = row.optJSONArray("ar")
            val artist = (0 until minOf(ar?.length() ?: 0, 12)).mapNotNull {
                ar?.optJSONObject(it)?.optString("name")?.trim()?.takeIf(String::isNotEmpty)
            }.joinToString(" / ")
            val al = row.optJSONObject("al")
            val dur = row.optLong("dt").coerceIn(0L, 86_400_000L)
            val pic = al?.optString("picUrl")?.replaceFirst("http://", "https://")
                ?.takeIf { it.startsWith("https://") }
            val tid = source.trackId(id) ?: continue
            out.add(Track(
                id = tid, title = title, artist = artist, album = al?.optString("name").orEmpty(),
                duration = KuwoSource.formatDuration(dur / 1000), durationMs = dur,
                source = TrackSource.Imported, artworkUrl = pic, downloadable = true,
            ))
        }
        MusicSearchPage(out.distinctBy { it.id }, null)
    }

    /** 支持 320k（exhigh）与 128k（standard）按需取链并自动回落，播/下共用。 */
    suspend fun playUrl(id: String, quality: Quality = Quality.HIGH): String? = withContext(Dispatchers.IO) {
        if (!numeric.matches(id)) return@withContext null
        val levels = when (quality) {
            Quality.HIGH, Quality.LOSSLESS -> listOf("exhigh", "standard")
            else -> listOf("standard")
        }
        for (level in levels) {
            val url = links(setOf(id), level)?.get(id)
            if (url != null) return@withContext url
        }
        null
    }

    /**
     * 同源免费版替代：当榜单/歌单中的曲目 ID 属于 VIP 无法免登取链时，
     * 通过已内置免费直链校验的站内搜索查找同歌名+歌手的完整免费版（排除 30s 试听与 Live/DJ/翻唱冲突）。
     */
    suspend fun findFreeAlternativeUrl(
        track: Track,
        excludeId: String,
        quality: Quality = Quality.HIGH,
    ): String? = withContext(Dispatchers.IO) {
        val query = listOf(track.title, track.artist).filter(String::isNotBlank).joinToString(" ").trim()
        if (query.isEmpty()) return@withContext null
        val page = search(query, page = 0, unlockedByLx = false) ?: return@withContext null
        val candidates = OnlineMusicSources.rankSameTrackCandidates(
            target = track,
            candidates = page.tracks.filter { cand ->
                val cid = source.remoteTrackId(cand.id)
                cid != null && cid != excludeId && (cand.durationMs <= 0L || cand.durationMs >= 60_000L)
            },
            maxDurationDiffMs = 25_000L,
            requireExactTitleWhenRelaxed = true,
        )
        for (alt in candidates.take(3)) {
            val cid = source.remoteTrackId(alt.id) ?: continue
            playUrl(cid, quality)?.let { return@withContext it }
        }
        null
    }

    private suspend fun links(ids: Set<String>, level: String): Map<String, String>? {
        val encoded = URLEncoder.encode(ids.joinToString(",", "[", "]"), "UTF-8")
        val root = request(source.playPath + "?ids=$encoded&level=$level&encodeType=mp3") ?: return null
        if (root.optInt("code") != 200) return null
        val rows = root.optJSONArray("data") ?: return null
        val urls = mutableMapOf<String, String>()
        for (i in 0 until minOf(rows.length(), LIMIT)) {
            val row = rows.optJSONObject(i) ?: continue
            val id = row.optString("id")
            if (id !in ids || row.optInt("code") != 200 || !row.isNull("freeTrialInfo")) continue
            audioUrl(row.optString("url"))?.let { urls[id] = it }
        }
        return urls
    }

    internal fun audioUrl(value: String): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        val normalized = trimmed.replaceFirst("http://", "https://")
        val uri = MusicSourceConfig.httpsUri(normalized) ?: return null
        val host = uri.host.lowercase()
        if (uri.port !in listOf(-1, 443) || uri.rawPath.isNullOrBlank()) return null
        return if (host.endsWith(".music.126.net") || host.endsWith(".music.163.com")) normalized else null
    }
}
