package com.qinly.music.data

/** 曲目来源。本地曲库来自 MediaStore；在线曲目播放时才解析直链，uri 保持 null。 */
enum class TrackSource {
    Local, Kuwo, Imported;

    companion object {
        fun forId(id: String): TrackSource = when {
            id.startsWith("kuwo:") -> Kuwo
            id.startsWith("source:") -> Imported
            else -> Local
        }
    }
}

data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    /** 显示用时长，如 04:17 */
    val duration: String,
    /** 本地音频的 content:// URI；在线曲目与假数据为 null */
    val uri: String? = null,
    val durationMs: Long = 0L,
    val dateAdded: Long = 0L,
    /** 新增字段给默认值，旧队列与收藏恢复时不会缺项 */
    val source: TrackSource = TrackSource.Local,
    val artworkUrl: String? = null,
    val downloadable: Boolean = source != TrackSource.Local,
    val isrc: String? = null,
)

private val isrcPattern = Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")

internal fun String.normalizedIsrc(): String? = trim().replace("-", "").uppercase().takeIf(isrcPattern::matches)
