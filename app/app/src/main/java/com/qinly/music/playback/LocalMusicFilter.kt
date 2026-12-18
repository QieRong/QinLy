package com.qinly.music.playback

import com.qinly.music.data.Track
import java.util.Locale
import kotlin.math.abs

/**
 * 本地音乐准确判定与跨源去重纯逻辑（纯 JVM 单测覆盖）：
 * 取代死卡 MediaStore `IS_MUSIC != 0` 的做法，确保青律自下载及第三方下载的歌曲全能刷出，
 * 同时稳定过滤小米通话录音、微信语音、系统铃声/通知音与短视频/游戏碎片音效。
 */
internal object LocalMusicFilter {
    const val DEFAULT_MIN_DURATION_SEC = 30
    const val MIN_FILE_SIZE_BYTES = 64L * 1024L
    const val UNKNOWN_DURATION_MIN_SIZE_BYTES = 512L * 1024L

    private val voiceOnlyExtensions = setOf(
        "amr", "awb", "3gp", "3gpp", "slk", "silk", "aud", "spx", "mid", "midi", "qcp", "ota",
    )

    internal val musicExtensions = setOf(
        "mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "ape", "alac", "wma", "wv", "dsf", "dff", "aiff", "aif", "m4b",
    )

    private val blockedSegments = setOf(
        "ringtones",
        "notifications",
        "alarms",
        "sound_recorder",
        "soundrecorder",
        "recordings",
        "callrecord",
        "callrecords",
        "callrecordings",
        "voice_recorder",
        "voicerecorder",
        "voice2",
        "ptt",
        "whatsapp voice notes",
        "whatsapp audio",
    )

    internal data class AudioCandidate(
        val displayName: String,
        val mimeType: String,
        val path: String,
        val sizeBytes: Long,
        val durationMs: Long,
        val isMusic: Boolean = false,
        val isRingtone: Boolean = false,
        val isNotification: Boolean = false,
        val isAlarm: Boolean = false,
        val isRecording: Boolean = false,
        val fromLinkedFolder: Boolean = false,
    )

    /** 判断某条音频记录是否符合「音乐」标准。 */
    fun isMusic(candidate: AudioCandidate, minDurationSec: Int = DEFAULT_MIN_DURATION_SEC): Boolean {
        if (candidate.sizeBytes <= 0L) return false
        val ext = extensionOf(candidate.displayName).ifEmpty { extensionOf(candidate.path) }
        val mime = candidate.mimeType.lowercase(Locale.ROOT).trim()

        // 拦截纯通话语音与 MIDI
        if (ext in voiceOnlyExtensions) return false
        if (mime.startsWith("audio/amr") || mime.startsWith("audio/3gpp") || mime == "audio/midi" || mime == "audio/x-midi") {
            return false
        }

        val validAudioFormat = ext in musicExtensions ||
            (mime.startsWith("audio/") && !mime.contains("amr") && !mime.contains("3gpp")) ||
            mime == "application/ogg"
        if (!validAudioFormat) return false

        val normalizedPath = candidate.path.replace('\\', '/').lowercase(Locale.ROOT)
        // 第 1 层绝对白名单：青律自有下载目录 Music/Qinly/ 直接放行
        if (isQinlyDownloadPath(normalizedPath)) return true

        // 用户手动关联的文件夹：豁免系统目录黑名单，仍应用语音格式拦截与可选最短时长过滤
        if (!candidate.fromLinkedFolder) {
            if (isBlockedNoisePath(normalizedPath)) return false
            if (candidate.isRecording) return false
            if ((candidate.isAlarm || candidate.isNotification) && !candidate.isMusic) return false
            if (candidate.isRingtone && !candidate.isMusic && candidate.durationMs in 1L..59_999L) return false
        }

        if (candidate.sizeBytes < MIN_FILE_SIZE_BYTES) return false

        val thresholdMs = minDurationSec.coerceAtLeast(0) * 1000L
        if (thresholdMs <= 0L) return true
        if (candidate.durationMs >= thresholdMs) return true
        // 刚入库尚未算出时长（duration == 0）但文件足够大且为合法音乐扩展名时放行，避免新下载曲目短暂隐身
        return candidate.durationMs <= 0L && candidate.sizeBytes >= UNKNOWN_DURATION_MIN_SIZE_BYTES && ext in musicExtensions
    }

    internal fun isQinlyDownloadPath(normalizedLowerPath: String): Boolean =
        normalizedLowerPath.contains("music/qinly/") || normalizedLowerPath.endsWith("music/qinly")

    internal fun isBlockedNoisePath(normalizedLowerPath: String): Boolean {
        if (normalizedLowerPath.contains("android/data/") || normalizedLowerPath.contains("android/obb/")) {
            return true
        }
        if (normalizedLowerPath.contains("miui/sound_recorder")) return true
        val segments = normalizedLowerPath.split('/').filter { it.isNotBlank() }
        // 最后一段可能是文件名，只检查目录段，避免误杀歌名恰好含 "alarms" 等词的歌曲
        val dirSegments = if (normalizedLowerPath.endsWith("/")) segments else segments.dropLast(1)
        return dirSegments.any { it in blockedSegments }
    }

    internal fun extensionOf(nameOrPath: String): String {
        val base = nameOrPath.substringAfterLast('/').substringAfterLast('\\')
        val dot = base.lastIndexOf('.')
        if (dot <= 0 || dot == base.lastIndex) return ""
        return base.substring(dot + 1).lowercase(Locale.ROOT)
    }

    /**
     * 合并 MediaStore 与 SAF 关联文件夹曲目并精准去重：
     * 优先保留 MediaStore 原生条目；SAF 条目仅补入 MediaStore 未索引到的歌曲，杜绝列表重复两首。
     */
    fun deduplicateWithLinked(mediaStoreTracks: List<Track>, linkedTracks: List<Track>): List<Track> {
        if (linkedTracks.isEmpty()) return mediaStoreTracks
        if (mediaStoreTracks.isEmpty()) return linkedTracks
        val existingUris = mediaStoreTracks.mapNotNullTo(hashSetOf()) { it.uri }
        val existingIds = mediaStoreTracks.mapTo(hashSetOf()) { it.id }
        val byNormTitle = mediaStoreTracks.groupBy { normKey(it.title) }

        val extras = linkedTracks.filter { cand ->
            if (cand.id in existingIds) return@filter false
            if (cand.uri != null && cand.uri in existingUris) return@filter false
            val normTitle = normKey(cand.title)
            val peers = byNormTitle[normTitle].orEmpty()
            val duplicate = peers.any { existing ->
                val sameArtist = normKey(existing.artist) == normKey(cand.artist) ||
                    existing.artist == "未知艺人" || cand.artist == "未知艺人"
                val sameDur = existing.durationMs <= 0L || cand.durationMs <= 0L ||
                    abs(existing.durationMs - cand.durationMs) <= 2_500L
                sameArtist && sameDur
            }
            !duplicate
        }
        return if (extras.isEmpty()) mediaStoreTracks else mediaStoreTracks + extras
    }

    private fun normKey(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace(Regex("""[\s\-_()（）\[\]【】·.,，。]+"""), "")
}
