package com.qinly.music.playback

import android.content.Context
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import java.io.File

/**
 * 可持久化的下载任务记录实体（不依赖 org.json，纯 Kotlin 序列化以便纯 JVM 单测全覆盖）：
 * 覆盖任务全生命周期、来源/音质/容器元数据、断点续传 ETag 与结构化失败原因。
 */
internal data class DownloadTaskRecord(
    val taskId: String,
    val track: Track,
    val downloadFrom: Track,
    val quality: Quality,
    val phase: Downloader.Phase,
    val progress: Float = 0f,
    val writtenBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val etag: String? = null,
    val targetUri: String? = null,
    val container: AudioContainer? = null,
    val actualBitrateKbps: Int? = null,
    val actualQuality: Quality? = null,
    val retryCount: Int = 0,
    val errorCode: String? = null,
    val partFileName: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val allowCrossFallback: Boolean = true,
    val targetSourceId: String? = null,
) {
    val isActive: Boolean
        get() = phase == Downloader.Phase.Queued ||
            phase == Downloader.Phase.Downloading ||
            phase == Downloader.Phase.Tagging ||
            phase == Downloader.Phase.Importing

    fun toState(): Downloader.State = Downloader.State(
        id = taskId,
        phase = phase,
        progress = progress,
        message = errorCode,
        uri = targetUri,
        actualBitrateKbps = actualBitrateKbps,
        actualQuality = actualQuality,
        container = container,
        retryable = phase == Downloader.Phase.Failed || phase == Downloader.Phase.Paused,
    )
}

/**
 * 下载任务持久化仓库：
 * - 以临时文件 + 原子重命名落盘到 `filesDir/download-tasks.json`，防止写盘中途断电损坏；
 * - 进程重启恢复时，将此前中断的活跃任务转为可一键续传的 Failed(INTERRUPTED) 态，并保留 `.part`/`.etag`；
 * - 严格保持最近最多 120 条记录，超限时优先淘汰最旧已完成条目。
 */
internal object DownloadTaskStore {

    private const val FILE_NAME = "download-tasks.json"
    private const val MAX_RECORDS = 120
    private const val FIELD_SEP = "\u001F"
    private const val RECORD_PREFIX = "QDL1"

    fun storeFile(context: Context): File = File(context.applicationContext.filesDir, FILE_NAME)

    /** 加载并修复重启后的中断任务，同时校验 `.part` 真实字节数。 */
    internal fun load(file: File, downloadDir: File? = null): List<DownloadTaskRecord> {
        if (!file.isFile) return emptyList()
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return emptyList()
        val parsed = decode(raw)
        return parsed.map { rec ->
            val partFile = if (downloadDir != null && !rec.partFileName.isNullOrBlank()) {
                File(downloadDir, rec.partFileName)
            } else null
            if (rec.isActive || rec.phase == Downloader.Phase.Paused) {
                val actualWritten = partFile?.takeIf(File::isFile)?.length() ?: rec.writtenBytes
                val savedEtag = partFile?.let(DownloadTransfer::readSavedEtag) ?: rec.etag
                val restoredProgress = if (rec.totalBytes > 0L && actualWritten > 0L) {
                    (actualWritten.toFloat() / rec.totalBytes.toFloat()).coerceIn(0f, 0.99f)
                } else rec.progress
                if (rec.phase == Downloader.Phase.Paused) {
                    rec.copy(
                        progress = restoredProgress,
                        writtenBytes = actualWritten,
                        etag = savedEtag,
                    )
                } else {
                    rec.copy(
                        phase = Downloader.Phase.Failed,
                        progress = restoredProgress,
                        writtenBytes = actualWritten,
                        etag = savedEtag,
                        errorCode = Downloader.INTERRUPTED,
                    )
                }
            } else {
                rec
            }
        }
    }

    /** 原子落盘任务列表（最多保留 MAX_RECORDS 条，活跃与失败优先保留）。 */
    @Synchronized
    internal fun save(file: File, records: List<DownloadTaskRecord>): Boolean {
        val trimmed = trimRecords(records)
        val encoded = encode(trimmed)
        val temp = File(file.parentFile, file.name + ".tmp")
        return try {
            file.parentFile?.mkdirs()
            temp.writeText(encoded, Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
                temp.delete()
            }
            true
        } catch (_: Exception) {
            temp.delete()
            false
        }
    }

    /** 返回当前所有未完成任务正在占用的 `.part` 文件名集合，防止 24h 清理误删可续传断点。 */
    internal fun protectedPartNames(records: List<DownloadTaskRecord>): Set<String> =
        records.filter { it.phase != Downloader.Phase.Done }
            .mapNotNull { it.partFileName?.takeIf(String::isNotBlank) }
            .toSet()

    /** 裁剪历史记录：全部未完成活跃任务永不截断，剩余配额优先保留暂停与最新失败任务，再保留最新已完成记录。 */
    internal fun trimRecords(records: List<DownloadTaskRecord>): List<DownloadTaskRecord> {
        if (records.size <= MAX_RECORDS) return records
        val active = records.filter { it.isActive }.sortedByDescending { it.updatedAtMs }
        val remainAfterActive = (MAX_RECORDS - active.size).coerceAtLeast(0)
        val paused = records.filter { it.phase == Downloader.Phase.Paused }
            .sortedByDescending { it.updatedAtMs }
            .take(remainAfterActive)
        val remainAfterPaused = (remainAfterActive - paused.size).coerceAtLeast(0)
        val failed = records.filter { it.phase == Downloader.Phase.Failed }
            .sortedByDescending { it.updatedAtMs }
            .take(remainAfterPaused)
        val remainAfterFailed = (remainAfterPaused - failed.size).coerceAtLeast(0)
        val done = records.filter { it.phase == Downloader.Phase.Done }
            .sortedByDescending { it.updatedAtMs }
            .take(remainAfterFailed)
        return active + paused + failed + done
    }

    // ---------- 轻量纯 Kotlin 编解码（不依赖 org.json，纯 JVM 零桩依赖） ----------

    internal fun encode(records: List<DownloadTaskRecord>): String = buildString {
        appendLine(RECORD_PREFIX)
        for (r in records) {
            val cols = listOf(
                esc(r.taskId),
                encodeTrack(r.track),
                encodeTrack(r.downloadFrom),
                r.quality.name,
                r.phase.name,
                r.progress.toString(),
                r.writtenBytes.toString(),
                r.totalBytes.toString(),
                esc(r.etag.orEmpty()),
                esc(r.targetUri.orEmpty()),
                r.container?.name.orEmpty(),
                r.actualBitrateKbps?.toString().orEmpty(),
                r.actualQuality?.name.orEmpty(),
                r.retryCount.toString(),
                esc(r.errorCode.orEmpty()),
                esc(r.partFileName.orEmpty()),
                r.updatedAtMs.toString(),
                r.allowCrossFallback.toString(),
                esc(r.targetSourceId.orEmpty()),
            )
            appendLine(cols.joinToString("\t"))
        }
    }

    internal fun decode(raw: String): List<DownloadTaskRecord> {
        val lines = raw.lineSequence().filter { it.isNotEmpty() }.toList()
        if (lines.isEmpty() || lines.first() != RECORD_PREFIX) return emptyList()
        val out = mutableListOf<DownloadTaskRecord>()
        for (line in lines.drop(1)) {
            val c = line.split('\t')
            if (c.size < 17) continue
            val taskId = unesc(c[0]).takeIf(String::isNotBlank) ?: continue
            val track = decodeTrack(c[1]) ?: continue
            val downloadFrom = decodeTrack(c[2]) ?: track
            val quality = Quality.entries.firstOrNull { it.name == c[3] } ?: Downloader.DEFAULT_QUALITY
            val phase = Downloader.Phase.entries.firstOrNull { it.name == c[4] } ?: continue
            val progress = c[5].toFloatOrNull()?.coerceIn(0f, 1f) ?: 0f
            val writtenBytes = c[6].toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val totalBytes = c[7].toLongOrNull() ?: -1L
            val etag = unesc(c[8]).takeIf(String::isNotBlank)
            val targetUri = unesc(c[9]).takeIf(String::isNotBlank)
            val container = AudioContainer.entries.firstOrNull { it.name == c[10] }
            val actualBitrateKbps = c[11].toIntOrNull()?.takeIf { it > 0 }
            val actualQuality = Quality.entries.firstOrNull { it.name == c[12] }
            val retryCount = c[13].toIntOrNull()?.coerceAtLeast(0) ?: 0
            val errorCode = unesc(c[14]).takeIf(String::isNotBlank)
            val partFileName = unesc(c[15]).takeIf(String::isNotBlank)
            val updatedAtMs = c[16].toLongOrNull() ?: 0L
            val allowCrossFallback = c.getOrNull(17)?.toBooleanStrictOrNull() ?: true
            val targetSourceId = c.getOrNull(18)?.let(::unesc)?.takeIf(String::isNotBlank)
            out += DownloadTaskRecord(
                taskId = taskId,
                track = track,
                downloadFrom = downloadFrom,
                quality = quality,
                phase = phase,
                progress = progress,
                writtenBytes = writtenBytes,
                totalBytes = totalBytes,
                etag = etag,
                targetUri = targetUri,
                container = container,
                actualBitrateKbps = actualBitrateKbps,
                actualQuality = actualQuality,
                retryCount = retryCount,
                errorCode = errorCode,
                partFileName = partFileName,
                updatedAtMs = updatedAtMs,
                allowCrossFallback = allowCrossFallback,
                targetSourceId = targetSourceId,
            )
        }
        return out
    }

    private fun encodeTrack(t: Track): String = listOf(
        esc(t.id),
        esc(t.uri.orEmpty()),
        esc(t.title),
        esc(t.artist),
        esc(t.album),
        esc(t.duration),
        t.durationMs.toString(),
        t.dateAdded.toString(),
        t.source.name,
        esc(t.artworkUrl.orEmpty()),
        t.downloadable.toString(),
        esc(t.isrc.orEmpty()),
    ).joinToString(FIELD_SEP)

    private fun decodeTrack(raw: String): Track? {
        val f = raw.split(FIELD_SEP)
        if (f.size < 12) return null
        val id = unesc(f[0]).takeIf(String::isNotBlank) ?: return null
        val source = TrackSource.entries.firstOrNull { it.name == f[8] } ?: TrackSource.forId(id)
        return Track(
            id = id,
            uri = unesc(f[1]).takeIf(String::isNotBlank),
            title = unesc(f[2]),
            artist = unesc(f[3]),
            album = unesc(f[4]),
            duration = unesc(f[5]),
            durationMs = f[6].toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
            dateAdded = f[7].toLongOrNull() ?: 0L,
            source = source,
            artworkUrl = unesc(f[9]).takeIf(String::isNotBlank),
            downloadable = f[10].toBooleanStrictOrNull() ?: (source != TrackSource.Local),
            isrc = unesc(f[11]).takeIf(String::isNotBlank),
        )
    }

    private fun esc(s: String): String = s
        .replace("\\", "\\\\")
        .replace("\t", "\\t")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
        .replace(FIELD_SEP, "\\u")

    private fun unesc(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> sb.append('\\')
                    't' -> sb.append('\t')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    'u' -> sb.append(FIELD_SEP)
                    else -> sb.append(s[i + 1])
                }
                i += 2
            } else {
                sb.append(ch)
                i += 1
            }
        }
        return sb.toString()
    }
}
