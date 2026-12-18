package com.qinly.music.playback

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.media3.extractor.metadata.id3.BinaryFrame
import com.qinly.music.data.Track
import com.qinly.music.data.SongEdits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.security.MessageDigest

data class LyricLine(
    val timeMs: Long,
    val texts: List<String>,
    val romaji: String? = null,
    val translation: String? = null,
) {
    val text: String get() = texts.joinToString("\n")
    val primaryText: String get() = texts.firstOrNull().orEmpty()
    /** 返回有效译文：优先独立 translation 轨，兼容本地/内嵌双行双语 LRC（texts[1..]）。 */
    val effectiveTranslation: String?
        get() = translation?.takeIf(String::isNotBlank)
            ?: texts.drop(1).joinToString("\n").takeIf(String::isNotBlank)
}

enum class LyricOrigin {
    Unknown,
    ManualEdit,
    LocalFile,
    EmbeddedTag,
    OnlineMatch,
    SavedMatch,
}

data class TrackLyrics(
    val timed: List<LyricLine>,
    val plain: List<String> = emptyList(),
    val origin: LyricOrigin = LyricOrigin.Unknown,
    val versionNote: String? = null,
)

object Lyrics {
    private const val MAX_FILE_BYTES = 512 * 1024
    private const val MARKER_ROMAJI = "[x-qinly-romaji]"
    private const val MARKER_TRANSLATION = "[x-qinly-translation]"
    private val timestamp = Regex("\\[(\\d{1,4}):([0-5]?\\d)(?:[.:](\\d{1,3}))?]")
    private val offsetTag = Regex("\\[offset:([+-]?\\d+)]", RegexOption.IGNORE_CASE)

    suspend fun loadFile(context: Context, track: Track): List<LyricLine> = withContext(Dispatchers.IO) {
        try {
            val imported = lyricsFile(context, track)
            if (imported.isFile) return@withContext fromEmbedded(imported.readText()).timed
            val uri = track.uri?.let(Uri::parse) ?: return@withContext emptyList()
            // MediaStore 音频权限不授予普通文档权限。同名文件可读时直接载入，否则用系统选取器。
            val path = context.contentResolver.query(uri, arrayOf("_data"), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
            val audio = path?.let(::File)
            val version = LyricVersion(track.title, track.artist, track.album, audio?.nameWithoutExtension)
            val sidecar = audio?.let { File(it.parentFile, "${it.nameWithoutExtension}.lrc") }
            if (sidecar?.canRead() == true) {
                val matched = sidecar.inputStream().use { fromAutomatic(decode(readBounded(it)), version)?.timed }.orEmpty()
                if (matched.isNotEmpty()) return@withContext matched
            }
            val folder = SongEdits.lyricsFolder(context) ?: return@withContext emptyList()
            val file = findInFolder(context, folder, track, audio?.nameWithoutExtension)
                ?: return@withContext emptyList()
            context.contentResolver.openInputStream(file)?.use { fromAutomatic(decode(readBounded(it)), version)?.timed }.orEmpty()
        } catch (_: IOException) {
            emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    private fun findInFolder(context: Context, folder: Uri, track: Track, basename: String?): Uri? {
        val parent = DocumentsContract.getTreeDocumentId(folder)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, parent)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val candidates = listOfNotNull(basename, "${track.artist} - ${track.title}", "${track.title} - ${track.artist}")
        val matches = context.contentResolver.query(children, columns, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val name = cursor.getString(1) ?: continue
                    if (!name.endsWith(".lrc", ignoreCase = true)) continue
                    val rank = candidates.indexOfFirst { name.dropLast(4).equals(it, ignoreCase = true) }
                    if (rank >= 0) add(rank to cursor.getString(0))
                }
            }
        }.orEmpty()
        val bestRank = matches.minOfOrNull { it.first } ?: return null
        return matches.filter { it.first == bestRank }.singleOrNull()?.second?.let {
            DocumentsContract.buildDocumentUriUsingTree(folder, it)
        }
    }

    suspend fun readDocument(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openInputStream(uri)?.use { decode(readBounded(it)) }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    suspend fun import(context: Context, track: Track, uri: Uri): List<LyricLine> = withContext(Dispatchers.IO) {
        val text = readDocument(context, uri) ?: return@withContext emptyList()
        val lines = fromEmbedded(text).timed
        if (lines.isNotEmpty()) {
            try {
                lyricsFile(context, track).writeText(text)
            } catch (_: IOException) {
                return@withContext emptyList()
            }
        }
        lines
    }

    /** 将原文、罗马音、中文译文编码为内部三轨文本；若无辅助轨则返回纯净原 LRC。 */
    internal fun encodeTracks(primary: String, romaji: String = "", translation: String = ""): String {
        if (romaji.isBlank() && translation.isBlank()) return primary
        return buildString {
            append(primary.trimEnd())
            if (romaji.isNotBlank()) {
                append('\n').append(MARKER_ROMAJI).append('\n').append(romaji.trimEnd())
            }
            if (translation.isNotBlank()) {
                append('\n').append(MARKER_TRANSLATION).append('\n').append(translation.trimEnd())
            }
        }
    }

    /** 两个分轨独立挂接，不移动原文时间轴。 */
    internal fun attachAuxTracks(
        base: List<LyricLine>,
        romajiLrc: String?,
        translatedLrc: String?,
    ): List<LyricLine> {
        if (base.isEmpty()) return base
        fun read(raw: String?) = raw?.takeIf(String::isNotBlank)?.let(::parseLrc).orEmpty()
        return LyricAlignment.attach(base, read(romajiLrc), read(translatedLrc))
    }

    internal fun hasRomaji(lines: List<LyricLine>): Boolean = lines.any { !it.romaji.isNullOrBlank() }

    internal fun hasTranslation(lines: List<LyricLine>): Boolean = lines.any { it.effectiveTranslation != null }

    internal fun mergeAuxFrom(
        base: List<LyricLine>,
        auxSource: List<LyricLine>,
        normalize: (String) -> String = { it },
    ): List<LyricLine> = LyricAlignment.enrich(base, auxSource, normalize)

    fun fromEmbedded(text: String): TrackLyrics {
        if (text.contains(MARKER_ROMAJI) || text.contains(MARKER_TRANSLATION)) {
            val primary = StringBuilder()
            val romaji = StringBuilder()
            val translation = StringBuilder()
            var target = primary
            text.lineSequence().forEach { raw ->
                when (raw.trim()) {
                    MARKER_ROMAJI -> target = romaji
                    MARKER_TRANSLATION -> target = translation
                    else -> target.appendLine(raw)
                }
            }
            val base = parseLrc(primary.toString())
            if (base.isNotEmpty()) {
                return TrackLyrics(attachAuxTracks(base, romaji.toString(), translation.toString()))
            }
        }
        val timed = parseLrc(text)
        return if (timed.isNotEmpty()) TrackLyrics(timed) else {
            TrackLyrics(emptyList(), text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList())
        }
    }

    internal fun fromAutomatic(text: String, version: LyricVersion): TrackLyrics? {
        val lyrics = fromEmbedded(text)
        val firstLines = lyrics.timed.firstOrNull()?.texts ?: lyrics.plain.take(1)
        return lyrics.takeUnless { version.hasLyricsConflict(text, firstLines) }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal fun fromId3(frame: BinaryFrame): String? {
        if ((frame.id != "USLT" && frame.id != "ULT") || frame.data.size < 5) return null
        val bytes = frame.data
        val encoding = bytes[0].toInt()
        val unit = if (encoding == 1 || encoding == 2) 2 else 1
        val charset = when (encoding) {
            0 -> Charsets.ISO_8859_1
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> return null
        }
        val end = (4..bytes.size - unit step unit).firstOrNull {
            bytes[it] == 0.toByte() && (unit == 1 || bytes[it + 1] == 0.toByte())
        } ?: return null
        return String(bytes, end + unit, bytes.size - end - unit, charset).trim('\u0000', '\uFEFF')
            .takeIf(String::isNotBlank)
    }

    internal fun parseLrc(text: String): List<LyricLine> {
        val offset = offsetTag.find(text)?.groupValues?.get(1)?.toLongOrNull()?.coerceIn(-3_600_000, 3_600_000) ?: 0L
        val lines = sortedMapOf<Long, LinkedHashSet<String>>()
        for (raw in text.lineSequence()) {
            val line = raw.trim().removePrefix("\uFEFF")
            val stamps = timestamp.findAll(line).toList()
            if (stamps.isEmpty()) continue
            // [t1][t2]同一句是复唱；[t1]甲[t2]乙可能来自丢失换行的文件。
            val pending = mutableListOf<Long>()
            for ((i, stamp) in stamps.withIndex()) {
                val (_, minutes, seconds, fraction) = stamp.groupValues
                val time = minutes.toLong() * 60_000 + seconds.toLong() * 1000 + fraction.padEnd(3, '0').toLong()
                pending.add((time - offset).coerceAtLeast(0))
                val end = stamps.getOrNull(i + 1)?.range?.first ?: line.length
                val lyric = line.substring(stamp.range.last + 1, end).trim()
                if (lyric.isEmpty()) continue
                for (t in pending) lines.getOrPut(t) { linkedSetOf() }.add(lyric)
                pending.clear()
            }
        }
        return lines.map { (time, texts) -> LyricLine(time, texts.toList()) }
    }

    /** 将带时间轴（含双语）的歌词序列化为标准 LRC，统一用 Locale.ROOT 且每一译文行都附带时间戳。 */
    internal fun formatTimedLrc(lines: List<LyricLine>): String = lines.joinToString("\n") { line ->
        val m = line.timeMs / 60_000
        val s = (line.timeMs % 60_000) / 1000
        val ms = line.timeMs % 1000
        val stamp = if (ms % 10 == 0L) "[%02d:%02d.%02d]".format(java.util.Locale.ROOT, m, s, ms / 10)
            else "[%02d:%02d.%03d]".format(java.util.Locale.ROOT, m, s, ms)
        val out = buildList {
            addAll(line.texts)
            line.translation?.takeIf { it.isNotBlank() && it !in line.texts }?.let(::add)
        }
        out.joinToString("\n") { stamp + it }
    }

    /** 当前位置对应的行号；第一句前返回 -1。 */
    fun indexAt(lines: List<LyricLine>, positionMs: Long): Int =
        lines.indices.binarySearchLast { lines[it].timeMs <= positionMs }

    private fun IntRange.binarySearchLast(predicate: (Int) -> Boolean): Int {
        var low = first
        var high = last
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (predicate(mid)) low = mid + 1 else high = mid - 1
        }
        return high
    }

    private fun lyricsFile(context: Context, track: Track): File {
        val identity = track.uri ?: track.id
        val name = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(context.filesDir, "lyrics-$name.lrc")
    }

    private fun readBounded(input: java.io.InputStream): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return output.toByteArray()
            if (output.size() + count > MAX_FILE_BYTES) throw IOException("Lyrics file too large")
            output.write(buffer, 0, count)
        }
    }

    private fun decode(bytes: ByteArray): String {
        if (bytes.size >= 2 && (bytes[0].toInt() and 255) in 254..255 && (bytes[1].toInt() and 255) in 254..255) {
            return bytes.toString(Charsets.UTF_16)
        }
        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            bytes.toString(charset("GB18030"))
        }
    }
}
