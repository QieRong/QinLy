package com.qinly.music.playback

import java.io.File

/**
 * 可再生临时缓存 LRU 软上限淘汰纯逻辑（无 Android 依赖，纯 JVM 单测全覆盖）。
 * 只处理明确白名单内的可再生临时缓存文件，绝不触碰已匹配歌词/封面与音频原件。
 */
internal object TempCacheEvictor {
    const val DEFAULT_LIMIT_MB = 100
    val LIMIT_OPTIONS_MB = listOf(50, 100, 200, 500)
    const val TARGET_RATIO = 0.85

    data class Entry(
        val path: String,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
    )

    fun limitBytesFromMb(limitMb: Int): Long =
        limitMb.coerceIn(LIMIT_OPTIONS_MB.first(), LIMIT_OPTIONS_MB.last()).toLong() * 1024L * 1024L

    /**
     * 若当前总占用超出软上限 limitBytes，则按 lastModifiedMs 升序（最久未访问优先）
     * 返回应删除的条目列表，使剩余占用降至 limitBytes * targetRatio 以下。
     */
    fun selectForEviction(
        entries: List<Entry>,
        limitBytes: Long,
        targetRatio: Double = TARGET_RATIO,
    ): List<Entry> {
        if (limitBytes <= 0L || entries.isEmpty()) return emptyList()
        var total = entries.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        if (total <= limitBytes) return emptyList()
        val targetBytes = (limitBytes * targetRatio.coerceIn(0.1, 1.0)).toLong()
        val ordered = entries.sortedWith(compareBy<Entry> { it.lastModifiedMs }.thenBy { it.path })
        val evicted = mutableListOf<Entry>()
        for (entry in ordered) {
            if (total <= targetBytes) break
            evicted += entry
            total -= entry.sizeBytes.coerceAtLeast(0L)
        }
        return evicted
    }

    /** 对真实文件列表执行 LRU 裁剪，返回释放的字节数。 */
    fun evictFiles(files: List<File>, limitBytes: Long): Long {
        if (files.isEmpty()) return 0L
        val byPath = linkedMapOf<String, File>()
        val entries = files.mapNotNull { file ->
            if (!file.isFile) return@mapNotNull null
            val key = runCatching { file.canonicalPath }.getOrNull() ?: return@mapNotNull null
            byPath[key] = file
            Entry(key, file.length().coerceAtLeast(0L), file.lastModified())
        }
        val toDelete = selectForEviction(entries, limitBytes)
        var freed = 0L
        for (entry in toDelete) {
            val file = byPath[entry.path] ?: continue
            val len = file.length().coerceAtLeast(0L)
            if (file.delete() || !file.exists()) {
                freed += len
            }
        }
        return freed
    }
}
