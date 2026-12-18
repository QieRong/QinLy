package com.qinly.music.playback

import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URI

internal data class MusicCollection(
    val id: String,
    val title: String,
    val cover: String?,
    val chart: Boolean,
    val date: String = "",
    val platform: String = "kw",
)

internal data class CollectionTag(val id: String, val name: String)
internal data class CollectionGroup(val name: String, val tags: List<CollectionTag>)

/** 公开目录只提供曲目身份，播放时仍由原会话向音源 A 请求地址。 */
internal object KuwoCollections {
    private const val BASE = "https://wapi.kuwo.cn/api/pc/"
    private const val LIST = BASE + "classify/playlist/"
    private const val PAGE = 100
    private val numericId = Regex("[1-9][0-9]{0,17}")
    private val date = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

    private suspend fun <T> fetch(url: String, parse: (JSONObject) -> T?): T? = withContext(Dispatchers.IO) {
        val body = KuwoSource.request(url, followRedirects = false) ?: return@withContext null
        ensureActive()
        try {
            parse(JSONObject(body))
        } catch (_: JSONException) {
            null
        }
    }

    suspend fun charts() = fetch(BASE + "bang/list", ::readCharts)
    suspend fun groups() = fetch(LIST + "getTagList", ::readGroups)

    suspend fun playlists(tag: String?): List<MusicCollection>? {
        val path = when {
            tag == null -> "getRcmPlayList?order=hot"
            numericId.matches(tag) -> "getTagPlayList?id=$tag&order=hot"
            else -> return null
        }
        return fetch(LIST + path + "&pn=1&rn=18", ::readPlaylists)
    }

    suspend fun tracks(item: MusicCollection, page: Int): MusicSearchPage? {
        if (!numericId.matches(item.id) || page !in 0..999) return null
        val path = if (item.chart) {
            "https://kbangserver.kuwo.cn/ksong.s?from=pc&fmt=json&type=bang&data=content&id=" + item.id
        } else {
            "https://nplserver.kuwo.cn/pl.svc?op=getlistinfo&encode=utf8&keyset=pl2012&identity=kuwo" +
                "&pcmp4=1&vipver=1&newver=1&pid=" + item.id
        }
        return fetch("$path&pn=$page&rn=$PAGE") { readTracks(it, item, page) }
    }

    private fun JSONArray.rows(limit: Int) =
        (0 until minOf(length(), limit)).asSequence().mapNotNull { optJSONObject(it) }

    private fun JSONObject.text(key: String): String? =
        if (isNull(key)) null else KuwoSource.decode(optString(key).take(300)).takeIf { it.isNotBlank() }

    private fun JSONObject.id(key: String) = text(key)?.takeIf(numericId::matches)

    internal fun cover(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val value = raw.replaceFirst("http://", "https://")
        val uri = try { URI(value) } catch (_: java.net.URISyntaxException) { return null }
        return value.takeIf {
            uri.scheme == "https" && uri.host?.endsWith(".kuwo.cn", true) == true &&
                uri.rawUserInfo == null && uri.port in listOf(-1, 443)
        }
    }

    internal fun readCharts(root: JSONObject): List<MusicCollection>? =
        root.optJSONArray("child")?.optJSONObject(0)?.optJSONArray("child")?.rows(12)?.mapNotNull {
            MusicCollection(
                it.id("sourceid") ?: return@mapNotNull null,
                CollectionTitleSanitizer.sanitize(it.text("name") ?: return@mapNotNull null, isChart = true),
                cover(it.text("pic2")) ?: cover(it.text("pic")), true,
                it.text("pubTime")?.takeIf(date::matches).orEmpty(),
            )
        }?.distinctBy { it.id }?.toList()?.takeIf { it.isNotEmpty() }

    internal fun readGroups(root: JSONObject): List<CollectionGroup>? =
        root.optJSONArray("data")?.rows(16)?.mapNotNull { group ->
            val title = group.text("name") ?: return@mapNotNull null
            val tags = group.optJSONArray("data")?.rows(50)?.mapNotNull tag@{ t ->
                if (t.optString("digest") != "10000") return@tag null
                CollectionTag(t.id("id") ?: return@tag null, t.text("name") ?: return@tag null)
            }?.distinctBy { it.id }?.toList().orEmpty()
            if (tags.isEmpty()) null else CollectionGroup(title, tags)
        }?.toList()?.takeIf { it.isNotEmpty() }

    internal fun readPlaylists(root: JSONObject): List<MusicCollection>? =
        root.optJSONObject("data")?.optJSONArray("data")?.rows(18)?.mapNotNull {
            MusicCollection(
                it.id("id") ?: return@mapNotNull null,
                CollectionTitleSanitizer.sanitize(it.text("name") ?: return@mapNotNull null, isChart = false),
                cover(it.text("img")), false,
            )
        }?.distinctBy { it.id }?.toList()?.takeIf { it.isNotEmpty() }

    internal fun readTracks(root: JSONObject, item: MusicCollection, page: Int): MusicSearchPage? {
        if (!item.chart && (root.optString("result") != "ok" || root.id("id") != item.id ||
                !root.optBoolean("ispub") || root.optInt("pn", -1) != page)) return null
        val rows = root.optJSONArray("musiclist") ?: return null
        val total = root.optInt(if (item.chart) "num" else "total", -1)
        if (rows.length() == 0 && total > page * PAGE) return null
        val tracks = rows.rows(PAGE).mapNotNull { t ->
            val rid = t.id("id") ?: return@mapNotNull null
            if (t.optString("online") == "0" ||
                t.optJSONObject("payInfo")?.optInt("cannotOnlinePlay") == 1) return@mapNotNull null
            val seconds = (t.optInt("song_duration").takeIf { it > 0 } ?: t.optInt("duration"))
                .takeIf { it in 1..86400 } ?: 0
            Track(
                id = "kuwo:$rid", title = t.text("name") ?: return@mapNotNull null,
                artist = t.text("artist").orEmpty(), album = t.text("album").orEmpty(),
                duration = KuwoSource.formatDuration(seconds.toLong()), durationMs = seconds * 1000L,
                source = TrackSource.Kuwo, artworkUrl = cover(t.text("albumpic")),
                downloadable = false,
            )
        }.distinctBy { it.id }.toList()
        val more = rows.length() >= PAGE && (total < 0 || total > (page + 1) * PAGE)
        return MusicSearchPage(tracks, if (more) page + 1 else null)
    }
}
