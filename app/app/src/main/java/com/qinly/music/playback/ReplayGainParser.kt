package com.qinly.music.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.MdtaMetadataEntry
import androidx.media3.extractor.metadata.id3.InternalFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.util.Locale

/**
 * 零依赖多格式 ReplayGain 标签解析器（附内存 LRU 缓存）：
 * 1. 优先从 ExoPlayer 当前音轨的 `Format.metadata` 直接抽取（零额外磁盘 I/O）；
 * 2. 缺失时轻量扫描本地文件头部（及 M4A 尾部 `moov`），支持 ID3v2 `TXXX`、FLAC `VORBIS_COMMENT`、
 *    M4A/MP4 `----` freeform atom 与 Ogg Vorbis/Opus（含 `R128_*`）。
 */
internal object ReplayGainParser {

    private const val MAX_CACHE_SIZE = 256
    private const val MAX_HEADER_SCAN_BYTES = 512 * 1024
    private const val MAX_M4A_TAIL_SCAN_BYTES = 512 * 1024

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, ReplayGainTags>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ReplayGainTags>?): Boolean =
            size > MAX_CACHE_SIZE
    }

    fun peekCached(cacheKey: String): ReplayGainTags? = synchronized(cacheLock) { cache[cacheKey] }

    fun putCached(cacheKey: String, tags: ReplayGainTags) {
        synchronized(cacheLock) {
            val prev = cache[cacheKey]
            cache[cacheKey] = if (prev != null) tags.mergeMissing(prev) else tags
        }
    }

    fun clearCache() {
        synchronized(cacheLock) { cache.clear() }
    }

    /** 从 ExoPlayer 当前选中音频轨的 Format.metadata 抽取 ReplayGain 字段（零 I/O）。 */
    @OptIn(UnstableApi::class)
    @Suppress("DEPRECATION")
    fun extractFromTracks(tracks: Tracks): ReplayGainTags? {
        val pairs = mutableListOf<Pair<String, String>>()
        for (group in tracks.groups) {
            if (!group.isSelected) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSelected(i)) continue
                val metadata = group.getTrackFormat(i).metadata ?: continue
                for (m in 0 until metadata.length()) {
                    when (val entry = metadata.get(m)) {
                        is TextInformationFrame -> {
                            if (entry.id.equals("TXXX", ignoreCase = true)) {
                                val desc = entry.description
                                val value = entry.values.firstOrNull()
                                if (!desc.isNullOrBlank() && !value.isNullOrBlank()) {
                                    pairs += desc to value
                                }
                            }
                        }
                        is VorbisComment -> {
                            if (entry.key.isNotBlank() && entry.value.isNotBlank()) {
                                pairs += entry.key to entry.value
                            }
                        }
                        is androidx.media3.extractor.metadata.flac.VorbisComment -> {
                            if (entry.key.isNotBlank() && entry.value.isNotBlank()) {
                                pairs += entry.key to entry.value
                            }
                        }
                        is InternalFrame -> {
                            if (entry.description.isNotBlank() && entry.text.isNotBlank()) {
                                pairs += entry.description to entry.text
                            }
                        }
                        is MdtaMetadataEntry -> {
                            val text = runCatching {
                                String(entry.value, Charsets.UTF_8).trim('\u0000', ' ')
                            }.getOrNull()
                            if (entry.key.isNotBlank() && !text.isNullOrBlank()) {
                                pairs += entry.key to text
                            }
                        }
                    }
                }
            }
        }
        return buildTags(pairs)
    }

    /** 从本地 URI 轻量读取文件头/尾字节解析 ReplayGain，并写入内存缓存。 */
    fun readFromLocalUri(context: Context, cacheKey: String, uriString: String?): ReplayGainTags? {
        if (uriString.isNullOrBlank()) return null
        peekCached(cacheKey)?.let { cached ->
            if (cached.hasAnyGain) return cached
        }
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "content" && scheme != "file") return null

        val parsed = runCatching {
            val headBytes = readHeadBytes(context, uri)
            val fromHead = headBytes?.let(::parseBytes)
            if (fromHead != null && fromHead.hasAnyGain) {
                fromHead
            } else if (headBytes != null && looksLikeMp4(headBytes)) {
                val tailBytes = readTailBytes(context, uri)
                val fromTail = tailBytes?.let(::parseMp4Atoms)
                if (fromHead != null) fromHead.mergeMissing(fromTail) else fromTail
            } else {
                fromHead
            }
        }.getOrNull()

        if (parsed != null) {
            putCached(cacheKey, parsed)
        } else {
            // 缓存空标签避免同首歌反复扫盘。
            synchronized(cacheLock) {
                if (!cache.containsKey(cacheKey)) cache[cacheKey] = ReplayGainTags()
            }
        }
        return parsed?.takeIf { it.hasAnyGain }
    }

    private fun readHeadBytes(context: Context, uri: Uri): ByteArray? {
        return context.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(MAX_HEADER_SCAN_BYTES)
            var total = 0
            while (total < buf.size) {
                val n = input.read(buf, total, buf.size - total)
                if (n <= 0) break
                total += n
            }
            if (total > 0) buf.copyOf(total) else null
        }
    }

    private fun readTailBytes(context: Context, uri: Uri): ByteArray? {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val path = uri.path ?: return null
            return RandomAccessFile(path, "r").use { raf ->
                val len = raf.length()
                if (len <= MAX_HEADER_SCAN_BYTES) return null
                val toRead = minOf(MAX_M4A_TAIL_SCAN_BYTES.toLong(), len).toInt()
                raf.seek(len - toRead)
                val buf = ByteArray(toRead)
                raf.readFully(buf)
                buf
            }
        }
        return context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
            val len = afd.length
            if (len <= MAX_HEADER_SCAN_BYTES) return null
            val toRead = minOf(MAX_M4A_TAIL_SCAN_BYTES.toLong(), len).toInt()
            afd.createInputStream().use { fis ->
                val skipTarget = len - toRead
                var skipped = 0L
                while (skipped < skipTarget) {
                    val s = fis.skip(skipTarget - skipped)
                    if (s <= 0L) break
                    skipped += s
                }
                val buf = ByteArray(toRead)
                var total = 0
                while (total < toRead) {
                    val n = fis.read(buf, total, toRead - total)
                    if (n <= 0) break
                    total += n
                }
                if (total > 0) buf.copyOf(total) else null
            }
        }
    }

    /** 纯字节流解析入口（纯 JVM 单元测试可直接调用）。 */
    internal fun parseBytes(bytes: ByteArray): ReplayGainTags? {
        if (bytes.size < 12) return null
        // 1. ID3v2 开头（MP3 或带 ID3 头的 FLAC）
        if (bytes[0] == 0x49.toByte() && bytes[1] == 0x44.toByte() && bytes[2] == 0x33.toByte()) {
            val id3Tags = parseId3v2(bytes)
            val id3End = id3TagEndOffset(bytes)
            if (id3End in 10..(bytes.size - 8) && matchesMagic(bytes, id3End, "fLaC")) {
                val flacTags = parseFlacVorbis(bytes, id3End)
                return mergeNonNull(id3Tags, flacTags)
            }
            return id3Tags
        }
        // 2. FLAC
        if (matchesMagic(bytes, 0, "fLaC")) {
            return parseFlacVorbis(bytes, 0)
        }
        // 3. Ogg (Vorbis / Opus)
        if (matchesMagic(bytes, 0, "OggS")) {
            return parseOggComments(bytes)
        }
        // 4. MP4 / M4A
        if (looksLikeMp4(bytes)) {
            return parseMp4Atoms(bytes)
        }
        return null
    }

    private fun looksLikeMp4(bytes: ByteArray): Boolean =
        bytes.size >= 12 && matchesMagic(bytes, 4, "ftyp")

    private fun id3TagEndOffset(bytes: ByteArray): Int {
        if (bytes.size < 10) return -1
        val flags = bytes[5].toInt() and 0xFF
        val footer = if ((flags and 0x10) != 0) 10 else 0
        val size = readSynchsafeInt(bytes, 6)
        return (10L + size.toLong() + footer.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    /** 解析 ID3v2.3 / v2.4 中的全部 `TXXX` 用户自定义文本帧。 */
    internal fun parseId3v2(bytes: ByteArray): ReplayGainTags? {
        if (bytes.size < 10 || !matchesMagic(bytes, 0, "ID3")) return null
        val major = bytes[3].toInt() and 0xFF
        if (major != 3 && major != 4) return null
        val flags = bytes[5].toInt() and 0xFF
        val tagSize = readSynchsafeInt(bytes, 6)
        val end = minOf(bytes.size, 10 + tagSize)
        var pos = 10
        // 跳过可选扩展头
        if ((flags and 0x40) != 0 && pos + 4 <= end) {
            val extSize = if (major == 4) readSynchsafeInt(bytes, pos) else readBigEndianInt(bytes, pos)
            pos += if (major == 4) extSize.coerceAtLeast(6) else (4 + extSize).coerceAtLeast(4)
        }
        val pairs = mutableListOf<Pair<String, String>>()
        while (pos + 10 <= end) {
            if (bytes[pos] == 0.toByte()) break
            val frameId = String(bytes, pos, 4, Charsets.ISO_8859_1)
            val rawFrameSize = if (major == 4) readSynchsafeInt(bytes, pos + 4) else readBigEndianInt(bytes, pos + 4)
            if (rawFrameSize <= 0 || pos + 10 + rawFrameSize > end) break
            if (frameId == "TXXX") {
                decodeId3Txxx(bytes, pos + 10, rawFrameSize)?.let { pairs += it }
            }
            pos += 10 + rawFrameSize
        }
        return buildTags(pairs)
    }

    private fun decodeId3Txxx(bytes: ByteArray, offset: Int, length: Int): Pair<String, String>? {
        if (length < 2) return null
        val encoding = bytes[offset].toInt() and 0xFF
        val contentStart = offset + 1
        val contentEnd = offset + length
        return when (encoding) {
            0, 3 -> {
                val charset = if (encoding == 3) Charsets.UTF_8 else Charsets.ISO_8859_1
                val sep = indexOfZeroByte(bytes, contentStart, contentEnd)
                if (sep < 0) return null
                val desc = String(bytes, contentStart, sep - contentStart, charset).trim('\u0000', ' ')
                val value = String(bytes, sep + 1, contentEnd - sep - 1, charset).trim('\u0000', ' ')
                if (desc.isNotEmpty() && value.isNotEmpty()) desc to value else null
            }
            1, 2 -> {
                val sep = indexOfDoubleZero(bytes, contentStart, contentEnd)
                if (sep < 0) return null
                val charset = if (encoding == 2) Charsets.UTF_16BE else Charsets.UTF_16
                val desc = decodeUtf16(bytes, contentStart, sep - contentStart, charset)
                val value = decodeUtf16(bytes, sep + 2, contentEnd - sep - 2, charset)
                if (desc.isNotEmpty() && value.isNotEmpty()) desc to value else null
            }
            else -> null
        }
    }

    private fun decodeUtf16(bytes: ByteArray, offset: Int, len: Int, defaultCharset: Charset): String {
        if (len <= 0) return ""
        val charset = if (len >= 2 && bytes[offset] == 0xFF.toByte() && bytes[offset + 1] == 0xFE.toByte()) {
            Charsets.UTF_16LE
        } else if (len >= 2 && bytes[offset] == 0xFE.toByte() && bytes[offset + 1] == 0xFF.toByte()) {
            Charsets.UTF_16BE
        } else {
            defaultCharset
        }
        val start = if (len >= 2 && ((bytes[offset] == 0xFF.toByte() && bytes[offset + 1] == 0xFE.toByte()) ||
                (bytes[offset] == 0xFE.toByte() && bytes[offset + 1] == 0xFF.toByte()))
        ) offset + 2 else offset
        val actualLen = (offset + len - start).coerceAtLeast(0)
        return String(bytes, start, actualLen, charset).trim('\u0000', ' ')
    }

    /** 解析 FLAC 元数据块中的 `VORBIS_COMMENT`（block type = 4）。 */
    internal fun parseFlacVorbis(bytes: ByteArray, startOffset: Int = 0): ReplayGainTags? {
        if (startOffset + 8 > bytes.size || !matchesMagic(bytes, startOffset, "fLaC")) return null
        var pos = startOffset + 4
        while (pos + 4 <= bytes.size) {
            val first = bytes[pos].toInt() and 0xFF
            val isLast = (first and 0x80) != 0
            val blockType = first and 0x7F
            val len = ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
                ((bytes[pos + 2].toInt() and 0xFF) shl 8) or
                (bytes[pos + 3].toInt() and 0xFF)
            pos += 4
            if (len < 0 || pos + len > bytes.size) break
            if (blockType == 4) {
                return parseVorbisCommentPayload(bytes, pos, pos + len)
            }
            pos += len
            if (isLast) break
        }
        return null
    }

    /** 解析 Ogg 容器内的 Vorbis 注释头（`\u0003vorbis`）或 Opus 注释头（`OpusTags`）。 */
    internal fun parseOggComments(bytes: ByteArray): ReplayGainTags? {
        val opusMagic = "OpusTags".toByteArray(Charsets.ISO_8859_1)
        val opusIdx = indexOfSequence(bytes, opusMagic)
        if (opusIdx >= 0) {
            return parseVorbisCommentPayload(bytes, opusIdx + opusMagic.size, bytes.size)
        }
        val vorbisMagic = byteArrayOf(0x03, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte())
        val vorbisIdx = indexOfSequence(bytes, vorbisMagic)
        if (vorbisIdx >= 0) {
            return parseVorbisCommentPayload(bytes, vorbisIdx + vorbisMagic.size, bytes.size)
        }
        return null
    }

    private fun parseVorbisCommentPayload(bytes: ByteArray, start: Int, end: Int): ReplayGainTags? {
        var pos = start
        if (pos + 4 > end) return null
        val vendorLen = readLittleEndianInt(bytes, pos)
        pos += 4
        if (vendorLen < 0 || pos + vendorLen + 4 > end) return null
        pos += vendorLen
        val count = readLittleEndianInt(bytes, pos)
        pos += 4
        if (count <= 0 || count > 4096) return null
        val pairs = mutableListOf<Pair<String, String>>()
        for (i in 0 until count) {
            if (pos + 4 > end) break
            val itemLen = readLittleEndianInt(bytes, pos)
            pos += 4
            if (itemLen < 0 || pos + itemLen > end) break
            val entry = String(bytes, pos, itemLen, Charsets.UTF_8)
            pos += itemLen
            val eq = entry.indexOf('=')
            if (eq > 0 && eq < entry.lastIndex) {
                pairs += entry.substring(0, eq).trim() to entry.substring(eq + 1).trim()
            }
        }
        return buildTags(pairs)
    }

    /** 轻量扫描 MP4/M4A 字节窗口内的 iTunes `----` freeform atom（`mean` + `name` + `data`）。 */
    internal fun parseMp4Atoms(bytes: ByteArray): ReplayGainTags? {
        val pairs = mutableListOf<Pair<String, String>>()
        val freeform = "----".toByteArray(Charsets.ISO_8859_1)
        var searchFrom = 4
        while (searchFrom + 16 <= bytes.size) {
            val typeIdx = indexOfSequence(bytes, freeform, searchFrom)
            if (typeIdx < 4) break
            val boxStart = typeIdx - 4
            val boxSize = readBigEndianInt(bytes, boxStart)
            if (boxSize in 24..(bytes.size - boxStart)) {
                parseMp4FreeformBox(bytes, boxStart + 8, boxStart + boxSize)?.let { pairs += it }
                searchFrom = boxStart + boxSize + 4
            } else {
                searchFrom = typeIdx + 4
            }
        }
        return buildTags(pairs)
    }

    private fun parseMp4FreeformBox(bytes: ByteArray, start: Int, end: Int): Pair<String, String>? {
        var pos = start
        var name: String? = null
        var value: String? = null
        while (pos + 8 <= end) {
            val size = readBigEndianInt(bytes, pos)
            if (size < 8 || pos + size > end) break
            val type = String(bytes, pos + 4, 4, Charsets.ISO_8859_1)
            when (type) {
                "name" -> if (size > 12) {
                    name = String(bytes, pos + 12, size - 12, Charsets.UTF_8).trim('\u0000', ' ')
                }
                "data" -> if (size > 16) {
                    value = String(bytes, pos + 16, size - 16, Charsets.UTF_8).trim('\u0000', ' ')
                }
            }
            pos += size
        }
        return if (!name.isNullOrBlank() && !value.isNullOrBlank()) name to value else null
    }

    internal fun buildTags(entries: List<Pair<String, String>>): ReplayGainTags? {
        if (entries.isEmpty()) return null
        var trackGain: Float? = null
        var trackPeak: Float? = null
        var albumGain: Float? = null
        var albumPeak: Float? = null
        var r128Track: Float? = null
        var r128Album: Float? = null

        for ((rawKey, rawValue) in entries) {
            val key = normalizeKey(rawKey)
            when (key) {
                "replaygain_track_gain", "rg_track_gain" ->
                    if (trackGain == null) trackGain = ReplayGainCalculator.parseGainDb(rawValue)
                "replaygain_track_peak", "rg_track_peak" ->
                    if (trackPeak == null) trackPeak = ReplayGainCalculator.parsePeak(rawValue)
                "replaygain_album_gain", "rg_album_gain" ->
                    if (albumGain == null) albumGain = ReplayGainCalculator.parseGainDb(rawValue)
                "replaygain_album_peak", "rg_album_peak" ->
                    if (albumPeak == null) albumPeak = ReplayGainCalculator.parsePeak(rawValue)
                "r128_track_gain" ->
                    if (r128Track == null) r128Track = ReplayGainCalculator.parseR128GainDb(rawValue)
                "r128_album_gain" ->
                    if (r128Album == null) r128Album = ReplayGainCalculator.parseR128GainDb(rawValue)
            }
        }
        val finalTrackGain = trackGain ?: r128Track
        val finalAlbumGain = albumGain ?: r128Album
        val result = ReplayGainTags(
            trackGainDb = finalTrackGain,
            trackPeak = trackPeak,
            albumGainDb = finalAlbumGain,
            albumPeak = albumPeak,
        )
        return result.takeIf { it.hasAnyGain || it.trackPeak != null || it.albumPeak != null }
    }

    private fun normalizeKey(rawKey: String): String {
        val tail = rawKey.substringAfterLast(':').trim()
        return tail.lowercase(Locale.ROOT)
            .replace(' ', '_')
            .replace('-', '_')
    }

    private fun mergeNonNull(first: ReplayGainTags?, second: ReplayGainTags?): ReplayGainTags? = when {
        first != null && second != null -> first.mergeMissing(second)
        first != null -> first
        else -> second
    }

    private fun matchesMagic(bytes: ByteArray, offset: Int, magic: String): Boolean {
        if (offset < 0 || offset + magic.length > bytes.size) return false
        for (i in magic.indices) {
            if ((bytes[offset + i].toInt() and 0xFF) != magic[i].code) return false
        }
        return true
    }

    private fun readSynchsafeInt(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0x7F) shl 21) or
            ((bytes[offset + 1].toInt() and 0x7F) shl 14) or
            ((bytes[offset + 2].toInt() and 0x7F) shl 7) or
            (bytes[offset + 3].toInt() and 0x7F)

    private fun readBigEndianInt(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    private fun readLittleEndianInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun indexOfZeroByte(bytes: ByteArray, start: Int, end: Int): Int {
        for (i in start until end) if (bytes[i] == 0.toByte()) return i
        return -1
    }

    private fun indexOfDoubleZero(bytes: ByteArray, start: Int, end: Int): Int {
        var i = start
        while (i + 1 < end) {
            if (bytes[i] == 0.toByte() && bytes[i + 1] == 0.toByte()) return i
            i += 2
        }
        return -1
    }

    private fun indexOfSequence(haystack: ByteArray, needle: ByteArray, fromIndex: Int = 0): Int {
        if (needle.isEmpty() || fromIndex < 0) return -1
        val limit = haystack.size - needle.size
        var i = fromIndex
        while (i <= limit) {
            var matched = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) {
                    matched = false
                    break
                }
            }
            if (matched) return i
            i++
        }
        return -1
    }
}
