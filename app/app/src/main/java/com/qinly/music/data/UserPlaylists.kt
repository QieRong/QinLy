package com.qinly.music.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID

internal data class UserPlaylist(val id: String, val title: String, val tracks: List<Track>) {
    fun containsTrack(trackId: String): Boolean = tracks.any { it.id == trackId }

    fun adding(track: Track): UserPlaylist? =
        if (containsTrack(track.id)) null else copy(tracks = tracks + track)

    fun removing(trackId: String): UserPlaylist? {
        val remaining = tracks.filterNot { it.id == trackId }
        return if (remaining.size == tracks.size) null else copy(tracks = remaining)
    }
}

internal enum class PlaylistResult { Saved, AlreadyAdded, Failed }

internal object UserPlaylists {
    private const val KEY = "user_playlists"
    const val MAX_TITLE_LENGTH = 60
    private val lists = MutableStateFlow<List<UserPlaylist>>(emptyList())
    private val writes = Mutex()
    private var loaded = false

    @Synchronized
    fun observe(context: Context): StateFlow<List<UserPlaylist>> {
        if (!loaded) {
            lists.value = read(context)
            loaded = true
        }
        return lists.asStateFlow()
    }

    fun validTitle(title: String, existing: List<UserPlaylist>): Boolean =
        title.isNotBlank() && title.length <= MAX_TITLE_LENGTH &&
            existing.none { it.title.equals(title.trim(), ignoreCase = true) }

    suspend fun create(context: Context, title: String, track: Track? = null) = update(context) { current ->
        if (!validTitle(title, current)) return@update PlaylistResult.Failed
        val playlist = UserPlaylist(UUID.randomUUID().toString(), title.trim(), listOfNotNull(track))
        write(context, current + playlist)
    }

    /** 将在线歌单或榜单整批保存为本地歌单；若重名则自动追加序号避免覆盖或失败。 */
    suspend fun saveCollection(context: Context, rawTitle: String, tracks: List<Track>): Pair<PlaylistResult, String?> =
        withContext(Dispatchers.IO) {
            writes.withLock {
                try {
                    val current = observe(context).value
                    val base = rawTitle.trim().take(MAX_TITLE_LENGTH).ifBlank { return@withLock PlaylistResult.Failed to null }
                    val unique = resolveUniqueTitle(base, current)
                    val deduped = tracks.distinctBy(Track::id)
                    val playlist = UserPlaylist(UUID.randomUUID().toString(), unique, deduped)
                    val res = write(context, current + playlist)
                    res to playlist.id.takeIf { res == PlaylistResult.Saved }
                } catch (_: JSONException) {
                    PlaylistResult.Failed to null
                } catch (_: SecurityException) {
                    PlaylistResult.Failed to null
                }
            }
        }

    private fun resolveUniqueTitle(base: String, existing: List<UserPlaylist>): String {
        if (existing.none { it.title.equals(base, ignoreCase = true) }) return base
        for (i in 2..99) {
            val suffix = " ($i)"
            val candidate = base.take((MAX_TITLE_LENGTH - suffix.length).coerceAtLeast(1)) + suffix
            if (existing.none { it.title.equals(candidate, ignoreCase = true) }) return candidate
        }
        return base.take(MAX_TITLE_LENGTH - 5) + " (${System.currentTimeMillis() % 1000})"
    }

    suspend fun add(context: Context, id: String, track: Track) = update(context) { current ->
        val playlist = current.firstOrNull { it.id == id } ?: return@update PlaylistResult.Failed
        val changed = playlist.adding(track) ?: return@update PlaylistResult.AlreadyAdded
        write(context, current.map { if (it.id == id) changed else it })
    }

    suspend fun remove(context: Context, id: String, trackId: String) = update(context) { current ->
        val changed = current.firstOrNull { it.id == id }?.removing(trackId) ?: return@update PlaylistResult.Failed
        write(context, current.map { if (it.id == id) changed else it })
    }

    suspend fun delete(context: Context, id: String) = update(context) { current ->
        val remaining = current.filterNot { it.id == id }
        if (remaining.size == current.size) PlaylistResult.Failed else write(context, remaining)
    }

    /** 供备份恢复使用：支持覆盖替换或按同名合并去重，原子 commit 并刷新观察流。 */
    suspend fun restoreAll(context: Context, incoming: List<UserPlaylist>, overwrite: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            writes.withLock {
                try {
                    val current = observe(context).value
                    val merged = mergePlaylists(current, incoming, overwrite)
                    write(context, merged) == PlaylistResult.Saved
                } catch (_: JSONException) {
                    false
                } catch (_: SecurityException) {
                    false
                }
            }
        }

    internal fun mergePlaylists(
        current: List<UserPlaylist>,
        incoming: List<UserPlaylist>,
        overwrite: Boolean,
    ): List<UserPlaylist> {
        if (overwrite) return incoming.map { it.copy(tracks = it.tracks.distinctBy(Track::id)) }
        val result = current.toMutableList()
        for (inc in incoming) {
            val cleanTitle = inc.title.trim().take(MAX_TITLE_LENGTH)
            if (cleanTitle.isEmpty()) continue
            val existingIdx = result.indexOfFirst { it.title.equals(cleanTitle, ignoreCase = true) }
            if (existingIdx >= 0) {
                val base = result[existingIdx]
                val seen = base.tracks.mapTo(hashSetOf(), Track::id)
                val extra = inc.tracks.filter { seen.add(it.id) }
                result[existingIdx] = base.copy(tracks = base.tracks + extra)
            } else {
                val uniqueId = if (result.any { it.id == inc.id } || inc.id.isBlank()) UUID.randomUUID().toString() else inc.id
                result += UserPlaylist(uniqueId, cleanTitle, inc.tracks.distinctBy(Track::id))
            }
        }
        return result
    }

    // 快速操作串行取最新快照再校验，提交成功才发布新状态，避免并发覆盖和误报。
    private suspend fun update(context: Context, edit: (List<UserPlaylist>) -> PlaylistResult): PlaylistResult =
        withContext(Dispatchers.IO) {
            writes.withLock {
                try {
                    edit(observe(context).value)
                } catch (_: JSONException) {
                    PlaylistResult.Failed
                } catch (_: SecurityException) {
                    PlaylistResult.Failed
                }
            }
        }

    private fun read(context: Context): List<UserPlaylist> {
        val value = AppPrefs.prefs(context).getString(KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(value)
            (0 until array.length()).mapNotNull { index ->
                val entry = array.optJSONObject(index) ?: return@mapNotNull null
                val id = entry.optString("id")
                val title = entry.optString("title")
                if (id.isBlank() || title.isBlank()) return@mapNotNull null
                UserPlaylist(id, title, AppPrefs.decodeTracks(entry.optString("tracks")))
            }
        } catch (_: JSONException) {
            emptyList()
        }
    }

    private fun write(context: Context, value: List<UserPlaylist>): PlaylistResult {
        val array = JSONArray()
        value.forEach { playlist ->
            array.put(JSONObject().put("id", playlist.id).put("title", playlist.title)
                .put("tracks", AppPrefs.encodeTracks(playlist.tracks)))
        }
        if (!AppPrefs.prefs(context).edit().putString(KEY, array.toString()).commit()) return PlaylistResult.Failed
        lists.value = value
        return PlaylistResult.Saved
    }
}
