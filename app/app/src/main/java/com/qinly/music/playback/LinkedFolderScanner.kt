package com.qinly.music.playback

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * 方案 3B：SAF 关联外部音乐文件夹扫描器（只关联不复制原文件，零额外存储占用）。
 *
 * 工程防翻车措施：
 * 1. 直接使用 DocumentsContract 投影查询而非慢速 DocumentFile 递归；
 * 2. 以 `(documentUri, size, lastModified)` 本地缓存元数据，二次刷新 0 次 MediaMetadataRetriever IPC；
 * 3. `MediaMetadataRetriever` 严守 `try/finally { release() }` 兼容 minSdk=24，全异常兜底不崩；
 * 4. 每次扫描前核对 `persistedUriPermissions`，权限失效自动隔离提示而非崩溃；
 * 5. 生成稳定确定性 ID `saf:<sha256前16位>`，支持收藏、歌单、断点、ReplayGain 与歌词偏移；
 * 6. 递归深度限 6 层 + documentId 环路保护 + 单次上限 5000 首。
 */
internal object LinkedFolderScanner {
    private const val CACHE_FILE_NAME = "linked-folder-meta.tsv"
    private const val CACHE_HEADER = "QLF1"
    private const val MAX_DEPTH = 6
    private const val MAX_TRACKS = 5_000
    private val cacheLock = Any()

    internal data class FolderInfo(
        val treeUri: String,
        val displayName: String,
        val readable: Boolean,
        val trackCount: Int = 0,
    )

    internal data class CachedMeta(
        val uri: String,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
    )

    /** 识别来自 SAF 文档树的曲目 URI，供删除弹窗安全分流，严禁传给 MediaStore.createDeleteRequest。 */
    fun isSafTrackUri(uri: String?): Boolean {
        if (uri.isNullOrBlank()) return false
        val parsed = runCatching { Uri.parse(uri) }.getOrNull() ?: return false
        return parsed.scheme == "content" && parsed.authority != MediaStore.AUTHORITY
    }

    /** 稳定确定性 ID（纯 JVM 可测），保证同一文件跨重启、歌单与收藏不断链。 */
    internal fun stableTrackId(documentUri: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(documentUri.toByteArray(Charsets.UTF_8))
        val hex = digest.take(8).joinToString("") { "%02x".format(Locale.ROOT, it) }
        return "saf:$hex"
    }

    /** 将 treeUri 解码为人类可读路径，如 `Download / 网易云音乐`。 */
    internal fun folderDisplayName(treeUriString: String): String {
        val decoded = runCatching { Uri.decode(treeUriString) }.getOrDefault(treeUriString)
        val afterTree = decoded.substringAfter("/tree/", decoded)
        val rawPath = afterTree.substringAfter(':', afterTree).trim('/')
        return if (rawPath.isEmpty()) afterTree.ifBlank { treeUriString } else rawPath.replace("/", " / ")
    }

    /** 无内嵌音频标签时，从文件名优雅解析「歌手 - 歌名」或纯歌名（纯 JVM 可测）。 */
    internal fun extractFromDisplayName(displayName: String): Pair<String, String> {
        val base = displayName.substringBeforeLast('.').trim().ifBlank { displayName.trim() }
        val spaced = base.indexOf(" - ")
        if (spaced > 0 && spaced < base.length - 3) {
            val artist = base.substring(0, spaced).trim()
            val title = base.substring(spaced + 3).trim()
            if (artist.isNotEmpty() && title.isNotEmpty()) return title to artist
        }
        return base.ifBlank { "未知曲目" } to "未知艺人"
    }

    /** 持久化授予 SAF 文件夹读取权限（优先连带申请写权限供删除，被拒则优雅降级仅读权限）。 */
    fun linkFolder(context: Context, treeUri: Uri): Boolean {
        val resolver = context.contentResolver
        val granted = try {
            resolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            true
        } catch (_: SecurityException) {
            try {
                resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                true
            } catch (_: SecurityException) {
                false
            }
        }
        if (!granted) return false
        AppPrefs.addLinkedFolder(context, treeUri.toString())
        return true
    }

    /** 取消关联文件夹并主动释放系统持久化权限，回收 512 条配额。 */
    fun unlinkFolder(context: Context, treeUriString: String) {
        AppPrefs.removeLinkedFolder(context, treeUriString)
        runCatching {
            val uri = Uri.parse(treeUriString)
            context.contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }.onFailure {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(treeUriString),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }
    }

    /** 列出已关联文件夹状态（含是否仍具系统持久读权限）。 */
    fun inspectFolders(context: Context): List<FolderInfo> {
        val persisted = runCatching {
            context.contentResolver.persistedUriPermissions
                .filter { it.isReadPermission }
                .mapTo(hashSetOf()) { it.uri.toString() }
        }.getOrDefault(emptySet())
        return AppPrefs.linkedFolders(context).map { raw ->
            FolderInfo(
                treeUri = raw,
                displayName = folderDisplayName(raw),
                readable = raw in persisted,
            )
        }
    }

    /** 扫描所有仍具读权限的已关联文件夹，命中增量元数据缓存零 IPC 瞬出。 */
    suspend fun scanAll(context: Context, minDurationSec: Int): List<Track> = withContext(Dispatchers.IO) {
        val saved = AppPrefs.linkedFolders(context)
        if (saved.isEmpty()) return@withContext emptyList()
        val persisted = runCatching {
            context.contentResolver.persistedUriPermissions
                .filter { it.isReadPermission }
                .mapTo(hashSetOf()) { it.uri.toString() }
        }.getOrDefault(emptySet())
        val activeTrees = saved.filter { it in persisted }
        if (activeTrees.isEmpty()) return@withContext emptyList()

        val cacheFile = File(context.applicationContext.filesDir, CACHE_FILE_NAME)
        val cache = loadCache(cacheFile).toMutableMap()
        val liveUris = hashSetOf<String>()
        val results = mutableListOf<Track>()
        var cacheDirty = false

        for (treeRaw in activeTrees) {
            val treeUri = runCatching { Uri.parse(treeRaw) }.getOrNull() ?: continue
            val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: continue
            val visited = hashSetOf<String>()
            val folderLabel = folderDisplayName(treeRaw)
            walkTree(
                context = context,
                treeUri = treeUri,
                parentDocId = rootDocId,
                relPath = folderLabel,
                depth = 0,
                visited = visited,
                minDurationSec = minDurationSec,
                cache = cache,
                liveUris = liveUris,
                out = results,
                onCacheUpdated = { cacheDirty = true },
            )
            if (results.size >= MAX_TRACKS) break
        }

        // 清理已移除或已删文件的陈旧缓存项
        if (cache.keys.retainAll(liveUris)) cacheDirty = true
        if (cacheDirty) saveCache(cacheFile, cache.values.toList())
        results
    }

    private fun walkTree(
        context: Context,
        treeUri: Uri,
        parentDocId: String,
        relPath: String,
        depth: Int,
        visited: MutableSet<String>,
        minDurationSec: Int,
        cache: MutableMap<String, CachedMeta>,
        liveUris: MutableSet<String>,
        out: MutableList<Track>,
        onCacheUpdated: () -> Unit,
    ) {
        if (depth > MAX_DEPTH || out.size >= MAX_TRACKS || !visited.add(parentDocId)) return
        val childrenUri = runCatching {
            DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        }.getOrNull() ?: return
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val resolver = context.contentResolver
        val subDirs = mutableListOf<Pair<String, String>>()
        try {
            resolver.query(childrenUri, projection, null, null, null)?.use { c ->
                val idCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modCol = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                if (idCol < 0 || nameCol < 0) return@use
                while (c.moveToNext() && out.size < MAX_TRACKS) {
                    val docId = c.getString(idCol) ?: continue
                    val name = c.getString(nameCol)?.takeIf(String::isNotBlank) ?: continue
                    val mime = if (mimeCol >= 0) c.getString(mimeCol).orEmpty() else ""
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (!name.startsWith(".")) subDirs += docId to "$relPath/$name"
                        continue
                    }
                    val size = if (sizeCol >= 0 && !c.isNull(sizeCol)) c.getLong(sizeCol) else 0L
                    val lastMod = if (modCol >= 0 && !c.isNull(modCol)) c.getLong(modCol) else 0L
                    // 预检文件扩展名和体积，跳过图片/文档/视频，绝不对非音频文件启动 MediaMetadataRetriever
                    val preCandidate = LocalMusicFilter.AudioCandidate(
                        displayName = name,
                        mimeType = mime,
                        path = "$relPath/$name",
                        sizeBytes = size,
                        durationMs = Long.MAX_VALUE,
                        fromLinkedFolder = true,
                    )
                    if (!LocalMusicFilter.isMusic(preCandidate, minDurationSec = 0)) continue

                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    val docUriStr = docUri.toString()
                    liveUris += docUriStr

                    val cached = cache[docUriStr]
                    val meta = if (cached != null && cached.sizeBytes == size && cached.lastModifiedMs == lastMod) {
                        cached
                    } else {
                        extractAudioMeta(context, docUri, docUriStr, name, size, lastMod).also {
                            cache[docUriStr] = it
                            onCacheUpdated()
                        }
                    }

                    val finalCandidate = LocalMusicFilter.AudioCandidate(
                        displayName = name,
                        mimeType = mime,
                        path = "$relPath/$name",
                        sizeBytes = size,
                        durationMs = meta.durationMs,
                        fromLinkedFolder = true,
                    )
                    if (!LocalMusicFilter.isMusic(finalCandidate, minDurationSec = minDurationSec)) continue

                    out += Track(
                        id = stableTrackId(docUriStr),
                        title = meta.title,
                        artist = meta.artist,
                        album = meta.album,
                        duration = LocalLibrary.formatDuration(meta.durationMs),
                        uri = docUriStr,
                        durationMs = meta.durationMs,
                        dateAdded = (lastMod / 1000L).coerceAtLeast(0L),
                        source = TrackSource.Local,
                    )
                }
            }
        } catch (_: SecurityException) {
            return
        } catch (_: Exception) {
            return
        }
        for ((subId, subPath) in subDirs) {
            walkTree(
                context, treeUri, subId, subPath, depth + 1, visited,
                minDurationSec, cache, liveUris, out, onCacheUpdated,
            )
        }
    }

    private fun extractAudioMeta(
        context: Context,
        docUri: Uri,
        docUriStr: String,
        displayName: String,
        size: Long,
        lastMod: Long,
    ): CachedMeta {
        val (fallbackTitle, fallbackArtist) = extractFromDisplayName(displayName)
        var title = fallbackTitle
        var artist = fallbackArtist
        var album = "未知专辑"
        var durationMs = 0L
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, docUri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.trim()?.takeIf(String::isNotBlank)?.let { title = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.trim()?.takeIf { it.isNotBlank() && it != "<unknown>" }?.let { artist = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                ?.trim()?.takeIf { it.isNotBlank() && it != "<unknown>" }?.let { album = it }
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        } catch (_: Throwable) {
            // 部分损坏或不规范音频文件抛出 RuntimeException，回落文件名解析绝不崩溃。
        } finally {
            runCatching { retriever.release() }
        }
        return CachedMeta(docUriStr, size, lastMod, title, artist, album, durationMs)
    }

    internal fun encodeCache(items: List<CachedMeta>): String = buildString {
        appendLine(CACHE_HEADER)
        for (m in items) {
            appendLine(
                listOf(
                    esc(m.uri), m.sizeBytes.toString(), m.lastModifiedMs.toString(),
                    esc(m.title), esc(m.artist), esc(m.album), m.durationMs.toString(),
                ).joinToString("\t"),
            )
        }
    }

    internal fun decodeCache(raw: String): Map<String, CachedMeta> {
        val lines = raw.lineSequence().filter { it.isNotEmpty() }.toList()
        if (lines.isEmpty() || lines.first() != CACHE_HEADER) return emptyMap()
        val out = linkedMapOf<String, CachedMeta>()
        for (line in lines.drop(1)) {
            val c = line.split('\t')
            if (c.size < 7) continue
            val uri = unesc(c[0]).takeIf(String::isNotBlank) ?: continue
            out[uri] = CachedMeta(
                uri = uri,
                sizeBytes = c[1].toLongOrNull() ?: 0L,
                lastModifiedMs = c[2].toLongOrNull() ?: 0L,
                title = unesc(c[3]).ifBlank { "未知曲目" },
                artist = unesc(c[4]).ifBlank { "未知艺人" },
                album = unesc(c[5]).ifBlank { "未知专辑" },
                durationMs = c[6].toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
            )
        }
        return out
    }

    private fun loadCache(file: File): Map<String, CachedMeta> = synchronized(cacheLock) {
        if (!file.isFile) return@synchronized emptyMap()
        runCatching { decodeCache(file.readText(Charsets.UTF_8)) }.getOrDefault(emptyMap())
    }

    private fun saveCache(file: File, items: List<CachedMeta>) = synchronized(cacheLock) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        runCatching {
            file.parentFile?.mkdirs()
            tmp.writeText(encodeCache(items), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }.onFailure { tmp.delete() }
    }

    private fun esc(s: String): String =
        s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

    private fun unesc(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> sb.append('\\')
                    't' -> sb.append('\t')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    else -> sb.append(s[i + 1])
                }
                i += 2
            } else {
                sb.append(s[i])
                i++
            }
        }
        return sb.toString()
    }
}
