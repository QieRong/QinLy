package com.qinly.music.playback

import android.content.Context
import com.qinly.music.data.AppPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 缓存与已匹配歌曲元数据分层管理器：
 * 1. 永久目录 `filesDir/matched-meta/{lyrics,artwork}`：存放已匹配的歌词与专辑封面，
 *    常规清理缓存、LRU 淘汰与系统清缓存均 **100% 跳过**，确保匹配好的歌曲信息绝不丢失；
 * 2. 可再生临时缓存（`cacheDir/kuwo-url`、`cacheDir/temp-artwork`、`cacheDir/http-temp` 等）：
 *    支持按软上限（默认 100 MiB）自动 LRU 淘汰与用户手动清理；
 * 3. 绝不触碰 `cacheDir/download` 断点续传文件、手工歌词 `filesDir/lyrics-*.lrc`、标签日志与本地音频原件。
 */
internal object MatchCache {
    private const val ART = "auto_match_artwork"
    private const val LYRICS = "auto_match_lyrics"
    private const val MATCHED_ROOT = "matched-meta"
    private const val MATCHED_LYRICS_DIR = "lyrics"
    private const val MATCHED_ARTWORK_DIR = "artwork"
    private const val LEGACY_ARTWORK_DIR = "artwork-cache"
    private val TEMP_SUBDIRS = listOf("kuwo-url", "temp-artwork", "http-temp", "remote-artwork")

    private val coverName = Regex("[0-9a-f]{64}\\.jpg")
    private val lyricName = Regex("lrclib-[0-9a-f]{64}\\.json")
    private val tempName = Regex(".*\\.tmp")

    private val migrationStarted = AtomicBoolean(false)
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    internal data class MatchedMetaStats(
        val lyricsCount: Int = 0,
        val artworkCount: Int = 0,
        val totalBytes: Long = 0L,
    )

    fun autoArtwork(context: Context): Boolean = AppPrefs.prefs(context).getBoolean(ART, true)
    fun autoLyrics(context: Context): Boolean = AppPrefs.prefs(context).getBoolean(LYRICS, true)
    fun setArtwork(context: Context, enabled: Boolean) =
        AppPrefs.prefs(context).edit().putBoolean(ART, enabled).apply()
    fun setLyrics(context: Context, enabled: Boolean) =
        AppPrefs.prefs(context).edit().putBoolean(LYRICS, enabled).apply()

    fun matchedLyricsDir(filesDir: File): File =
        File(File(filesDir, MATCHED_ROOT), MATCHED_LYRICS_DIR)

    fun matchedArtworkDir(filesDir: File): File =
        File(File(filesDir, MATCHED_ROOT), MATCHED_ARTWORK_DIR)

    fun matchedLyricFile(filesDir: File, key: String): File {
        val dir = matchedLyricsDir(filesDir).apply { mkdirs() }
        return File(dir, "lrclib-$key.json")
    }

    fun matchedArtworkFile(filesDir: File, key: String): File {
        val dir = matchedArtworkDir(filesDir).apply { mkdirs() }
        return File(dir, "$key.jpg")
    }

    /** 优先查永久目录；若旧 cacheDir 中存在已匹配歌词则原子迁移到永久目录并返回。 */
    fun resolveMatchedLyricFile(filesDir: File, cacheDir: File, key: String): File {
        val permanent = matchedLyricFile(filesDir, key)
        if (permanent.isFile && permanent.length() > 0L) return permanent
        val legacy = File(cacheDir, "lrclib-$key.json")
        if (legacy.isFile && legacy.length() > 0L) {
            movePreservingData(legacy, permanent)
        }
        return permanent
    }

    /** 优先查永久目录；若旧 cacheDir/artwork-cache 存在已匹配封面则原子迁移到永久目录并返回。 */
    fun resolveMatchedArtworkFile(filesDir: File, cacheDir: File, key: String): File {
        val permanent = matchedArtworkFile(filesDir, key)
        if (permanent.isFile && permanent.length() > 128L) return permanent
        val legacy = File(File(cacheDir, LEGACY_ARTWORK_DIR), "$key.jpg")
        if (legacy.isFile && legacy.length() > 128L) {
            movePreservingData(legacy, permanent)
        }
        return permanent
    }

    /** 启动异步执行一次无损迁移，将老版本遗留在 cacheDir 的已匹配歌词和封面搬入永久目录。 */
    fun migrateLegacyAsync(context: Context) {
        if (!migrationStarted.compareAndSet(false, true)) return
        val app = context.applicationContext
        bgScope.launch {
            runCatching { migrateLegacyMatchedMeta(app.filesDir, app.cacheDir) }
            runCatching { trimTempCache(app.cacheDir, AppPrefs.tempCacheLimitMb(app)) }
        }
    }

    /** 同步无损迁移逻辑（纯 JVM 可测）：把旧 cacheDir 中的已匹配歌词/封面全部迁入 filesDir/matched-meta/。 */
    internal fun migrateLegacyMatchedMeta(filesDir: File, cacheDir: File): Int {
        var migrated = 0
        if (cacheDir.isDirectory) {
            cacheDir.listFiles()?.forEach { file ->
                if (file.isFile && lyricName.matches(file.name)) {
                    val dest = File(matchedLyricsDir(filesDir).apply { mkdirs() }, file.name)
                    if (movePreservingData(file, dest)) migrated++
                }
            }
            val legacyArtDir = File(cacheDir, LEGACY_ARTWORK_DIR)
            if (legacyArtDir.isDirectory) {
                legacyArtDir.listFiles()?.forEach { file ->
                    if (file.isFile && coverName.matches(file.name)) {
                        val dest = File(matchedArtworkDir(filesDir).apply { mkdirs() }, file.name)
                        if (movePreservingData(file, dest)) migrated++
                    }
                }
            }
        }
        return migrated
    }

    private fun movePreservingData(source: File, dest: File): Boolean {
        if (!source.isFile) return false
        dest.parentFile?.mkdirs()
        if (dest.isFile && dest.length() > 0L) {
            runCatching { source.delete() }
            return false
        }
        if (source.renameTo(dest)) return true
        return try {
            val tmp = File(dest.parentFile, "${dest.name}.migrating")
            source.copyTo(tmp, overwrite = true)
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            source.delete()
            true
        } catch (_: IOException) {
            false
        }
    }

    /** 统计永久保存的已匹配歌词与封面（只读展示，不参与清理）。 */
    internal fun matchedStats(filesDir: File, cacheDir: File): MatchedMetaStats {
        migrateLegacyMatchedMeta(filesDir, cacheDir)
        val lyricsFiles = matchedLyricsDir(filesDir).takeIf(File::isDirectory)
            ?.listFiles()?.filter { it.isFile && lyricName.matches(it.name) }.orEmpty()
        val artworkFiles = matchedArtworkDir(filesDir).takeIf(File::isDirectory)
            ?.listFiles()?.filter { it.isFile && coverName.matches(it.name) }.orEmpty()
        val totalBytes = lyricsFiles.sumOf { it.length() } + artworkFiles.sumOf { it.length() }
        return MatchedMetaStats(
            lyricsCount = lyricsFiles.size,
            artworkCount = artworkFiles.size,
            totalBytes = totalBytes,
        )
    }

    suspend fun matchedStats(context: Context): MatchedMetaStats = withContext(Dispatchers.IO) {
        try {
            matchedStats(context.filesDir, context.cacheDir)
        } catch (_: Exception) {
            MatchedMetaStats()
        }
    }

    /** 收集真正可再生的临时缓存条目（严禁触碰 matched-meta、download 断点、手工歌词与音频原件）。 */
    internal fun tempEntries(cacheRoot: File): List<File> {
        val base = cacheRoot.canonicalFile
        if (!base.isDirectory) return emptyList()
        val result = mutableListOf<File>()
        fun collect(dir: File, filter: (File) -> Boolean) {
            if (!dir.exists() || !dir.isDirectory) return
            val canonicalDir = runCatching { dir.canonicalFile }.getOrNull() ?: return
            if (canonicalDir != dir) return
            val listing = dir.listFiles() ?: return
            for (item in listing) {
                if (!item.isFile) continue
                val canonicalItem = runCatching { item.canonicalFile }.getOrNull() ?: continue
                if (canonicalItem == item && filter(item)) result += item
            }
        }
        // 只收白名单临时子目录与遗留 .tmp 碎片；绝不遍历 download/（断点受保护）与 matched-meta/。
        for (sub in TEMP_SUBDIRS) {
            collect(File(base, sub)) { true }
        }
        collect(File(base, LEGACY_ARTWORK_DIR)) { tempName.matches(it.name) }
        collect(base) { tempName.matches(it.name) }
        return result
    }

    /** 兼容保留：仅返回可清理临时缓存条目。 */
    internal fun entries(root: File): List<File> = tempEntries(root)

    /** 仅清理临时缓存；永久目录 matched-meta 与下载断点均 100% 跳过。 */
    internal fun clearTempCache(cacheRoot: File): Boolean {
        var complete = true
        tempEntries(cacheRoot).forEach { file ->
            if (file.canonicalFile != file || (!file.delete() && file.exists())) complete = false
        }
        return complete
    }

    /** 兼容保留：清理临时缓存。 */
    internal fun clear(root: File): Boolean = clearTempCache(root)

    /** 按用户配置的软上限执行临时缓存 LRU 淘汰（超限时裁至 85%）。 */
    internal fun trimTempCache(cacheRoot: File, limitMb: Int = TempCacheEvictor.DEFAULT_LIMIT_MB): Long {
        val limitBytes = TempCacheEvictor.limitBytesFromMb(limitMb)
        return TempCacheEvictor.evictFiles(tempEntries(cacheRoot), limitBytes)
    }

    fun trimTempCacheAsync(context: Context) {
        val app = context.applicationContext
        bgScope.launch {
            runCatching { trimTempCache(app.cacheDir, AppPrefs.tempCacheLimitMb(app)) }
        }
    }

    suspend fun size(context: Context): Long? = withContext(Dispatchers.IO) {
        try {
            tempEntries(context.cacheDir).sumOf { it.length() }
        } catch (_: IOException) { null } catch (_: SecurityException) { null }
    }

    suspend fun clear(context: Context): Boolean = withContext(Dispatchers.IO) {
        try {
            clearTempCache(context.cacheDir)
        } catch (_: IOException) { false } catch (_: SecurityException) { false }
    }
}
