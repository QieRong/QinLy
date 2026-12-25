package com.qinly.music.data

import android.content.Context
import android.net.Uri
import com.qinly.music.playback.LyricScrollPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONException
import org.json.JSONObject

internal data class SongEdit(
    val title: String,
    val artist: String,
    val album: String,
    val lyrics: String?,
    val artworkUri: String?,
    val lyricOffsetMs: Long = 0L,
) {
    fun applyTo(track: Track) = track.copy(title = title, artist = artist, album = album)
}

internal data class StoredSongEdit(
    val key: String,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val lyrics: String? = null,
    val artworkUri: String? = null,
    val lyricOffsetMs: Long = 0L,
    val originalFingerprint: TrackFingerprint? = null,
)

internal object SongEdits {
    private const val PREF_KEY_LYRICS_FOLDER = "lyrics_folder"
    private val changes = MutableStateFlow(0)
    val revision = changes.asStateFlow()

    fun keyFor(track: Track): String = track.uri ?: track.id

    fun get(context: Context, track: Track): SongEdit? {
        val data = read(context, keyFor(track)) ?: return null
        return SongEdit(
            title = data.optString("title").takeIf { !data.isNull("title") && it.isNotEmpty() } ?: track.title,
            artist = data.optString("artist").takeIf { !data.isNull("artist") } ?: track.artist,
            album = data.optString("album").takeIf { !data.isNull("album") } ?: track.album,
            lyrics = data.optString("lyrics").takeUnless { data.isNull("lyrics") || it.isBlank() },
            artworkUri = data.optString("artwork").takeUnless { data.isNull("artwork") || it.isBlank() },
            lyricOffsetMs = LyricScrollPolicy.clampOffset(data.optLong("lyric_offset_ms", 0L)),
        )
    }

    fun save(context: Context, track: Track, edit: SongEdit) {
        val existing = read(context, keyFor(track))
        val existingOffset = existing?.optLong("lyric_offset_ms", 0L) ?: 0L
        val effectiveOffset = LyricScrollPolicy.clampOffset(
            if (edit.lyricOffsetMs != 0L) edit.lyricOffsetMs else existingOffset,
        )
        val data = JSONObject()
            .put("title", edit.title)
            .put("artist", edit.artist)
            .put("album", edit.album)
            .put("artwork", edit.artworkUri)
        if (edit.lyrics.isNullOrBlank()) data.remove("lyrics") else data.put("lyrics", edit.lyrics)
        if (effectiveOffset != 0L) data.put("lyric_offset_ms", effectiveOffset)
        preserveOriginalFingerprint(data, existing, track)
        write(context, keyFor(track), data)
    }

    fun saveLyrics(context: Context, track: Track, lyrics: String) {
        val existing = read(context, keyFor(track))
        val data = existing ?: JSONObject()
        preserveOriginalFingerprint(data, existing, track)
        write(context, keyFor(track), data.put("lyrics", lyrics))
    }

    fun getLyricOffsetMs(context: Context, track: Track): Long {
        val data = read(context, keyFor(track)) ?: return 0L
        return LyricScrollPolicy.clampOffset(data.optLong("lyric_offset_ms", 0L))
    }

    fun setLyricOffsetMs(context: Context, track: Track, offsetMs: Long) {
        val clamped = LyricScrollPolicy.clampOffset(offsetMs)
        val key = keyFor(track)
        val existing = read(context, key)
        val data = existing ?: JSONObject()
        if (clamped == 0L) {
            data.remove("lyric_offset_ms")
            if (hasNoEditableFields(data)) {
                preferences(context).edit().remove(key).apply()
                changes.value++
                return
            }
        } else {
            data.put("lyric_offset_ms", clamped)
            preserveOriginalFingerprint(data, existing, track)
        }
        write(context, key, data)
    }

    fun exportAll(context: Context): List<StoredSongEdit> {
        val all = preferences(context).all
        return buildList {
            for ((key, value) in all) {
                if (key == PREF_KEY_LYRICS_FOLDER) continue
                val raw = value as? String ?: continue
                val json = try { JSONObject(raw) } catch (_: JSONException) { continue }
                val entry = StoredSongEdit(
                    key = key,
                    title = json.optString("title").takeUnless { json.isNull("title") || it.isBlank() },
                    artist = json.optString("artist").takeUnless { json.isNull("artist") || it.isBlank() },
                    album = json.optString("album").takeUnless { json.isNull("album") || it.isBlank() },
                    lyrics = json.optString("lyrics").takeUnless { json.isNull("lyrics") || it.isBlank() },
                    artworkUri = json.optString("artwork").takeUnless { json.isNull("artwork") || it.isBlank() },
                    lyricOffsetMs = LyricScrollPolicy.clampOffset(json.optLong("lyric_offset_ms", 0L)),
                    originalFingerprint = readFingerprint(json.optJSONObject("orig_fp")),
                )
                if (entry.title != null || entry.artist != null || entry.album != null ||
                    entry.lyrics != null || entry.artworkUri != null || entry.lyricOffsetMs != 0L
                ) {
                    add(entry)
                }
            }
        }
    }

    /** 统计本机编辑/手工歌词条数与非零歌词偏移条数，用于备份页概览。 */
    fun counts(context: Context): Pair<Int, Int> {
        val items = exportAll(context)
        val editOrLyrics = items.count { it.title != null || it.artist != null || it.album != null || it.lyrics != null }
        val offsets = items.count { it.lyricOffsetMs != 0L }
        return editOrLyrics to offsets
    }

    fun restoreAll(context: Context, entries: List<StoredSongEdit>, overwrite: Boolean) {
        val prefs = preferences(context)
        val editor = prefs.edit()
        if (overwrite) {
            for (key in prefs.all.keys) {
                if (key != PREF_KEY_LYRICS_FOLDER) editor.remove(key)
            }
        }
        for (entry in entries) {
            val base = if (!overwrite) read(context, entry.key) ?: JSONObject() else JSONObject()
            entry.title?.let { if (overwrite || base.isNull("title")) base.put("title", it) }
            entry.artist?.let { if (overwrite || base.isNull("artist")) base.put("artist", it) }
            entry.album?.let { if (overwrite || base.isNull("album")) base.put("album", it) }
            entry.lyrics?.let { if (overwrite || base.isNull("lyrics")) base.put("lyrics", it) }
            entry.artworkUri?.let { if (overwrite || base.isNull("artwork")) base.put("artwork", it) }
            val clamped = LyricScrollPolicy.clampOffset(entry.lyricOffsetMs)
            if (clamped != 0L && (overwrite || base.optLong("lyric_offset_ms", 0L) == 0L)) {
                base.put("lyric_offset_ms", clamped)
            }
            entry.originalFingerprint?.let { fp ->
                if (overwrite || base.optJSONObject("orig_fp") == null) {
                    base.put("orig_fp", encodeFingerprint(fp))
                }
            }
            if (base.length() > 0) editor.putString(entry.key, base.toString())
        }
        check(editor.commit()) { "Song edits restore failed" }
        changes.value++
    }

    private fun read(context: Context, key: String): JSONObject? {
        val stored = preferences(context).getString(key, null) ?: return null
        return try {
            JSONObject(stored)
        } catch (_: JSONException) {
            null
        }
    }

    private fun write(context: Context, key: String, data: JSONObject) {
        preferences(context).edit().putString(key, data.toString()).apply()
        changes.value++
    }

    fun notifyLyricsChanged() { changes.value++ }

    fun lyricsFolder(context: Context): Uri? = preferences(context).getString(PREF_KEY_LYRICS_FOLDER, null)?.let(Uri::parse)

    fun selectLyricsFolder(context: Context, uri: Uri) {
        preferences(context).edit().putString(PREF_KEY_LYRICS_FOLDER, uri.toString()).apply()
        changes.value++
    }

    private fun preserveOriginalFingerprint(target: JSONObject, existing: JSONObject?, track: Track) {
        val prev = existing?.optJSONObject("orig_fp")
        if (prev != null) {
            target.put("orig_fp", prev)
            return
        }
        // 仅在首次保存本地曲目编辑时采集原始曲库元数据，绝不拿修改后的显示名覆盖原名。
        if (track.source != TrackSource.Local || track.title.isBlank()) return
        target.put(
            "orig_fp",
            encodeFingerprint(
                TrackFingerprint(
                    originalId = track.id,
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    durationMs = track.durationMs,
                ),
            ),
        )
    }

    private fun hasNoEditableFields(data: JSONObject): Boolean =
        data.optString("title").isBlank() &&
            data.optString("artist").isBlank() &&
            data.optString("album").isBlank() &&
            data.optString("lyrics").isBlank() &&
            data.optString("artwork").isBlank() &&
            data.optLong("lyric_offset_ms", 0L) == 0L

    private fun encodeFingerprint(fp: TrackFingerprint): JSONObject = JSONObject()
        .put("originalId", fp.originalId)
        .put("title", fp.title)
        .put("artist", fp.artist)
        .put("album", fp.album)
        .put("durationMs", fp.durationMs)

    private fun readFingerprint(obj: JSONObject?): TrackFingerprint? {
        if (obj == null) return null
        val origId = obj.optString("originalId").trim().takeIf(String::isNotBlank) ?: return null
        val title = obj.optString("title").trim().takeIf(String::isNotBlank) ?: return null
        return TrackFingerprint(
            originalId = origId,
            title = title,
            artist = obj.optString("artist").orEmpty(),
            album = obj.optString("album").orEmpty(),
            durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
        )
    }

    private fun preferences(context: Context) = context.getSharedPreferences("song_edits", Context.MODE_PRIVATE)
}
