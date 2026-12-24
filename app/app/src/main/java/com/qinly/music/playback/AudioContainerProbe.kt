package com.qinly.music.playback

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.MpegAudioUtil
import java.io.File
import java.util.Locale

/** 下载链路真实支持的音频容器类型，按 MediaExtractor / 字节魔数识别后决定扩展名、MIME 与标签写入策略。 */
enum class AudioContainer(
    val extension: String,
    val mimeType: String,
    val label: String,
    val lossless: Boolean,
) {
    MP3(".mp3", "audio/mpeg", "MP3", false),
    FLAC(".flac", "audio/flac", "FLAC", true),
    M4A(".m4a", "audio/mp4", "M4A", false),
    OGG(".ogg", "audio/ogg", "OGG", false);

    companion object {
        fun fromMime(mime: String?): AudioContainer? {
            val m = mime?.trim()?.lowercase(Locale.ROOT) ?: return null
            return when {
                m == MimeTypes.AUDIO_MPEG || m == "audio/mp3" -> MP3
                m == MimeTypes.AUDIO_FLAC || m == "audio/x-flac" -> FLAC
                m == MimeTypes.AUDIO_AAC || m == "audio/mp4" || m == "audio/m4a" || m == "audio/x-m4a" || m == MimeTypes.AUDIO_ALAC -> M4A
                m == MimeTypes.AUDIO_VORBIS || m == MimeTypes.AUDIO_OPUS || m == "audio/ogg" || m == "application/ogg" -> OGG
                else -> null
            }
        }
    }
}

internal data class VerifiedAudio(
    val container: AudioContainer,
    val durationMs: Long,
    val bitrateBps: Int?,
    val sampleRateHz: Int?,
    val bitsPerSample: Int?,
)

/**
 * 真实多容器音频探测器（零第三方依赖）：
 * - 优先通过字节头魔数识别（快速拦截 HTML/JSON 错误页，纯 JVM 可测）；
 * - 落盘后通过系统 MediaExtractor 校验真实音轨、首帧样本、容器 MIME 与时长；
 * - 严禁将有损 MP3 冒充无损，仅当容器为 FLAC 等真实无损格式时标为 Quality.LOSSLESS。
 */
internal object AudioContainerProbe {

    private const val HIGH_BITRATE_THRESHOLD_BPS = 256_000
    private const val STANDARD_BITRATE_THRESHOLD_BPS = 96_000

    /** 纯字节头魔数识别（纯 JVM 可测）：识别 MP3 / FLAC / M4A / OGG，拦截 HTML/XML/JSON 假音频。 */
    internal fun detectContainerByMagic(prefix: ByteArray, size: Int): AudioContainer? {
        if (size < 4) return null
        // 拦截明显文本/网页响应（如 403/反爬 HTML 页或错误 JSON）
        if (looksLikeTextPayload(prefix, size)) return null
        // FLAC: "fLaC"
        if (prefix[0] == 0x66.toByte() && prefix[1] == 0x4C.toByte() &&
            prefix[2] == 0x61.toByte() && prefix[3] == 0x43.toByte()
        ) return AudioContainer.FLAC
        // OGG: "OggS"
        if (prefix[0] == 0x4F.toByte() && prefix[1] == 0x67.toByte() &&
            prefix[2] == 0x67.toByte() && prefix[3] == 0x53.toByte()
        ) return AudioContainer.OGG
        // MP4 / M4A: bytes 4..7 == "ftyp"
        if (size >= 12 &&
            prefix[4] == 0x66.toByte() && prefix[5] == 0x74.toByte() &&
            prefix[6] == 0x79.toByte() && prefix[7] == 0x70.toByte()
        ) return AudioContainer.M4A
        // ID3 标签开头：跳过 ID3v2 校验是否为 MP3（部分异常 FLAC 可能带 ID3 头）
        if (size >= 10 && prefix[0] == 0x49.toByte() && prefix[1] == 0x44.toByte() && prefix[2] == 0x33.toByte()) {
            val flags = prefix[5].toInt() and 0xFF
            val footer = if (flags and 0x10 != 0) 10 else 0
            val tagSize = ((prefix[6].toInt() and 0x7F) shl 21) or
                ((prefix[7].toInt() and 0x7F) shl 14) or
                ((prefix[8].toInt() and 0x7F) shl 7) or
                (prefix[9].toInt() and 0x7F)
            val bodyPos = 10 + tagSize + footer
            if (bodyPos + 4 <= size &&
                prefix[bodyPos] == 0x66.toByte() && prefix[bodyPos + 1] == 0x4C.toByte() &&
                prefix[bodyPos + 2] == 0x61.toByte() && prefix[bodyPos + 3] == 0x43.toByte()
            ) return AudioContainer.FLAC
            return AudioContainer.MP3
        }
        // 裸 MPEG 帧同步头：0xFF 0xE0..0xFF，且非 ADTS 以外有效层
        val b0 = prefix[0].toInt() and 0xFF
        val b1 = prefix[1].toInt() and 0xFF
        if (b0 == 0xFF && (b1 and 0xE0) == 0xE0 && (b1 and 0x06) != 0) {
            return AudioContainer.MP3
        }
        return null
    }

    internal fun looksLikeTextPayload(prefix: ByteArray, size: Int): Boolean {
        var i = 0
        // 跳过 UTF-8 BOM 与前导空白
        if (size >= 3 && prefix[0] == 0xEF.toByte() && prefix[1] == 0xBB.toByte() && prefix[2] == 0xBF.toByte()) i = 3
        while (i < size && (prefix[i] == 0x20.toByte() || prefix[i] == 0x09.toByte() ||
                prefix[i] == 0x0A.toByte() || prefix[i] == 0x0D.toByte())
        ) i++
        if (i >= size) return true
        val first = prefix[i].toInt() and 0xFF
        if (first == '<'.code || first == '{'.code || first == '['.code) {
            val head = String(prefix, i, minOf(size - i, 64), Charsets.UTF_8).lowercase(Locale.ROOT)
            if (head.startsWith("<!doctype") || head.startsWith("<html") || head.startsWith("<?xml") ||
                head.startsWith("{") || head.startsWith("[")
            ) return true
        }
        return false
    }

    /** 根据真实容器与实测码率映射音质档位（绝不将有损 MP3 误标为无损）。 */
    internal fun resolveActualQuality(container: AudioContainer?, bitrateBps: Int?): Quality? {
        if (container?.lossless == true) return Quality.LOSSLESS
        if (bitrateBps == null || bitrateBps <= 0) return null
        return when {
            bitrateBps >= HIGH_BITRATE_THRESHOLD_BPS -> Quality.HIGH
            bitrateBps >= STANDARD_BITRATE_THRESHOLD_BPS -> Quality.NORMAL
            else -> Quality.LOW
        }
    }

    /** 远端流前缀快速探测（供下载确认弹窗提前显示真实容器格式、码率与大小）。 */
    @androidx.annotation.OptIn(UnstableApi::class)
    internal fun probePrefix(prefix: ByteArray, prefixSize: Int, sizeBytes: Long?): Downloader.FileDetails? {
        val container = detectContainerByMagic(prefix, prefixSize) ?: return null
        if (container == AudioContainer.MP3) {
            val bitrate = parseMp3BitrateBps(prefix, prefixSize)
            return Downloader.FileDetails(
                bitrateBps = bitrate,
                sizeBytes = sizeBytes,
                container = AudioContainer.MP3,
                actualQuality = resolveActualQuality(AudioContainer.MP3, bitrate),
            )
        }
        if (container == AudioContainer.FLAC) {
            val flacBitrate = parseFlacApproxBitrateBps(prefix, prefixSize, sizeBytes)
            return Downloader.FileDetails(
                bitrateBps = flacBitrate,
                sizeBytes = sizeBytes,
                container = AudioContainer.FLAC,
                actualQuality = Quality.LOSSLESS,
            )
        }
        return Downloader.FileDetails(
            bitrateBps = null,
            sizeBytes = sizeBytes,
            container = container,
            actualQuality = null,
        )
    }

    /** 读取 FLAC STREAMINFO 块估算平均码率（纯 JVM 可测）。 */
    internal fun parseFlacApproxBitrateBps(prefix: ByteArray, size: Int, totalFileBytes: Long?): Int? {
        if (size < 42 || totalFileBytes == null || totalFileBytes <= 0L) return null
        if (prefix[0] != 0x66.toByte() || prefix[1] != 0x4C.toByte() ||
            prefix[2] != 0x61.toByte() || prefix[3] != 0x43.toByte()
        ) return null
        val blockType = prefix[4].toInt() and 0x7F
        if (blockType != 0) return null
        // STREAMINFO 偏移从 8 开始：sampleRate(20b) | channels(3b) | bps(5b) | totalSamples(36b)
        val b10 = prefix[18].toLong() and 0xFF
        val b11 = prefix[19].toLong() and 0xFF
        val b12 = prefix[20].toLong() and 0xFF
        val b13 = prefix[21].toLong() and 0xFF
        val b14 = prefix[22].toLong() and 0xFF
        val b15 = prefix[23].toLong() and 0xFF
        val b16 = prefix[24].toLong() and 0xFF
        val b17 = prefix[25].toLong() and 0xFF
        val sampleRate = ((b10 shl 12) or (b11 shl 4) or (b12 ushr 4)).toInt()
        val totalSamples = ((b13 and 0x0FL) shl 32) or (b14 shl 24) or (b15 shl 16) or (b16 shl 8) or b17
        if (sampleRate <= 0 || totalSamples <= 0L) return null
        val durationSec = totalSamples.toDouble() / sampleRate.toDouble()
        if (durationSec <= 0.5) return null
        return ((totalFileBytes * 8.0) / durationSec).toInt().takeIf { it > 0 }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    internal fun parseMp3BitrateBps(prefix: ByteArray, prefixSize: Int): Int? {
        if (prefixSize < 10) return null
        val bytes = ParsableByteArray(prefix, prefixSize)
        val hasId3 = bytes.readUnsignedInt24() == 0x494433
        bytes.setPosition(0)
        if (hasId3) {
            bytes.skipBytes(5)
            val footerBytes = if (bytes.readUnsignedByte() and 0x10 != 0) 10 else 0
            val tagBytes = bytes.readSynchSafeInt() + footerBytes
            if (tagBytes > bytes.bytesLeft()) return null
            bytes.skipBytes(tagBytes)
        }
        val firstFrame = bytes.getPosition()
        val header = MpegAudioUtil.Header()
        if (bytes.bytesLeft() < 4 || !header.setForHeaderData(bytes.readInt()) ||
            header.mimeType != MimeTypes.AUDIO_MPEG
        ) return null
        val nextFrame = firstFrame + header.frameSize
        if (nextFrame + 4 > prefixSize) return null
        val sideInfoBytes = when {
            header.version == 3 && header.channels == 2 -> 32
            header.version != 3 && header.channels == 1 -> 9
            else -> 17
        }
        val markerPosition = firstFrame + 4 + sideInfoBytes
        bytes.setPosition(markerPosition)
        val constantBitrate = markerPosition + 4 <= nextFrame && bytes.readInt() == 0x496e666f
        bytes.setPosition(nextFrame)
        val audio = MpegAudioUtil.Header()
        if (!audio.setForHeaderData(bytes.readInt()) || audio.mimeType != MimeTypes.AUDIO_MPEG ||
            audio.version != header.version || audio.sampleRate != header.sampleRate
        ) return null
        return audio.bitrate.takeIf { constantBitrate } ?: header.bitrate.takeIf { it > 0 }
    }

    /** 使用系统 MediaExtractor 核验落盘文件是否为有效音频（MP3/FLAC/M4A/OGG），返回真实容器与时长。 */
    fun verify(file: File, expectedMs: Long = 0L, requireMp3Only: Boolean = false): VerifiedAudio? {
        if (!file.isFile || file.length() < 64L) return null
        val head = ByteArray(minOf(file.length(), 4096L).toInt())
        val headRead = runCatching { file.inputStream().use { it.read(head) } }.getOrDefault(0)
        val magicContainer = if (headRead > 0) detectContainerByMagic(head, headRead) else null
        if (headRead > 0 && looksLikeTextPayload(head, headRead)) return null

        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            var matchedIndex = -1
            var matchedContainer: AudioContainer? = null
            var matchedFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("audio/")) continue
                val container = AudioContainer.fromMime(mime) ?: magicContainer ?: continue
                if (requireMp3Only && container != AudioContainer.MP3) continue
                matchedIndex = i
                matchedContainer = container
                matchedFormat = fmt
                break
            }
            if (matchedIndex < 0 || matchedContainer == null || matchedFormat == null) return null
            extractor.selectTrack(matchedIndex)
            if (extractor.sampleTrackIndex != matchedIndex || extractor.sampleTime < 0L) return null

            val durationMs = if (matchedFormat.containsKey(MediaFormat.KEY_DURATION)) {
                matchedFormat.getLong(MediaFormat.KEY_DURATION) / 1000L
            } else 0L
            val measuredMs = durationMs.takeIf { it > 0L } ?: readDurationFromRetriever(file) ?: return null
            if (!Mp3Validation.acceptsDuration(expectedMs, measuredMs)) return null

            val sampleRate = if (matchedFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                matchedFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).takeIf { it > 0 }
            } else null
            val bitrateBps = readBitrateBps(file, matchedContainer, matchedFormat, measuredMs)
            // 低码率只触发交叉核验，不能单独否决正常短曲。缺少预期时长时比较两个独立读数。
            if (expectedMs <= 0L && durationMs > 0L && isLowAverageBitrate(file.length(), measuredMs)) {
                val other = readDurationFromRetriever(file)
                if (other != null && other > 0L && !LocalTrackMatcher.isSameDuration(measuredMs, other)) return null
            }
            VerifiedAudio(
                container = matchedContainer,
                durationMs = measuredMs,
                bitrateBps = bitrateBps,
                sampleRateHz = sampleRate,
                bitsPerSample = null,
            )
        } catch (_: Exception) {
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun readDurationFromRetriever(file: File): Long? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    internal fun isLowAverageBitrate(bytes: Long, durationMs: Long): Boolean =
        bytes > 0 && durationMs > 0 && bytes.toDouble() * 8_000 / durationMs < 48_000

    private fun readBitrateBps(
        file: File,
        container: AudioContainer,
        format: MediaFormat,
        durationMs: Long,
    ): Int? {
        if (format.containsKey(MediaFormat.KEY_BIT_RATE)) {
            format.getInteger(MediaFormat.KEY_BIT_RATE).takeIf { it > 0 }?.let { return it }
        }
        val retriever = MediaMetadataRetriever()
        val fromRetriever = try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull()?.takeIf { it > 0 }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
        if (fromRetriever != null) return fromRetriever
        if (container == AudioContainer.FLAC && durationMs > 500L && file.length() > 0L) {
            return ((file.length() * 8_000L) / durationMs).toInt().takeIf { it > 0 }
        }
        return null
    }
}
