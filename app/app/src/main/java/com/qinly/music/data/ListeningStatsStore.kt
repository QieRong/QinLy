package com.qinly.music.data

import android.content.Context
import com.qinly.music.playback.LocalTrackMatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** 单次有效听歌记录（实听 ≥ 30s 才会落盘，字段精简便于紧凑备份与零依赖 JSONL 解析）。 */
internal data class ListeningRecord(
    val trackId: String,
    val title: String,
    val artist: String,
    val startedAtMs: Long,
    val listenedMs: Long,
) {
    /** 同一可信曲目（ID + 规范化标题/艺人）与同一开始时间的会话唯一键，避免异曲 ID 碰撞误合并。 */
    fun sessionKey(): String =
        "$trackId|${LocalTrackMatcher.normalizeText(title)}|${LocalTrackMatcher.normalizeText(artist)}|$startedAtMs"

    fun dedupeKey(): String = sessionKey()
}

/**
 * 本机听歌统计追加式 JSONL 存储（`filesDir/listening-stats.jsonl`）。
 *
 * - 纯 Kotlin 编解码（复用 [BackupJson]，零 `org.json` 依赖），100% 离线 JVM 可测；
 * - 损坏行静默跳过；单文件超过 5 MiB 软上限时按时间保留最新记录并原子替换，防长期膨胀；
 * - 非全局可变 `object`，统一由 `AppContainer` 实例化并托管生命周期。
 */
internal class ListeningStatsStore(
    private val file: File,
    private val maxFileBytes: Long = DEFAULT_MAX_FILE_BYTES,
) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, FILE_NAME))

    private val ioLock = Any()
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    @Volatile var generation: Int = 0
        private set

    // 暂停先保存，续播或重启后仍按可信曲目+会话键取最大累计时长；快切与清空串行，过期写入不复活。
    internal fun saveSession(record: ListeningRecord, epoch: Int): Boolean = synchronized(ioLock) {
        if (epoch != generation) return true
        if (!isValidRecord(record)) return false
        val sKey = record.sessionKey()
        return runCatching {
            val records = readAllLocked()
            val index = records.indexOfLast { it.sessionKey() == sKey }
            if (index < 0) return append(record)
            if (records[index].listenedMs >= record.listenedMs) return true
            val updated = records.toMutableList().apply { set(index, record) }
            writeAllAtomicLocked(trimToByteBudget(mergeBySession(updated), maxFileBytes))
            _revision.value += 1
            true
        }.getOrDefault(false)
    }

    fun append(record: ListeningRecord): Boolean {
        if (!isValidRecord(record)) return false
        val line = encodeLine(record) + "\n"
        synchronized(ioLock) {
            return runCatching {
                file.parentFile?.mkdirs()
                val projected = (if (file.isFile) file.length() else 0L) + line.toByteArray(Charsets.UTF_8).size
                if (projected > maxFileBytes) {
                    val existing = readAllLocked()
                    val combined = existing + record
                    val trimmed = trimToByteBudget(combined, (maxFileBytes * 4L) / 5L)
                    writeAllAtomicLocked(trimmed)
                } else {
                    file.appendText(line, Charsets.UTF_8)
                }
                _revision.value += 1
                true
            }.getOrDefault(false)
        }
    }

    fun readAll(): List<ListeningRecord> = synchronized(ioLock) { runCatching { readAllLocked() }.getOrDefault(emptyList()) }

    /** 原子覆盖全部记录（供 SAF 备份恢复与事务回滚使用）。 */
    fun replaceAll(records: List<ListeningRecord>): Boolean {
        val valid = records.filter(::isValidRecord).sortedBy(ListeningRecord::startedAtMs)
        synchronized(ioLock) {
            val ok = runCatching {
                val trimmed = trimToByteBudget(valid, maxFileBytes)
                writeAllAtomicLocked(trimmed)
                true
            }.getOrDefault(false)
            if (ok) _revision.value += 1
            return ok
        }
    }

    /** 合并恢复：统一按可信曲目与会话取最大累计时长，避免同会话旧记录重复计次。 */
    fun mergeAll(incoming: List<ListeningRecord>): Boolean {
        val validIncoming = incoming.filter(::isValidRecord)
        synchronized(ioLock) {
            val existing = readAllLocked()
            val merged = mergeBySession(existing + validIncoming)
            val ok = runCatching {
                writeAllAtomicLocked(trimToByteBudget(merged, maxFileBytes))
                true
            }.getOrDefault(false)
            if (ok) _revision.value += 1
            return ok
        }
    }

    fun clear(): Boolean = synchronized(ioLock) {
        val ok = runCatching {
            if (file.exists()) file.delete() else true
        }.getOrDefault(false)
        if (ok) {
            generation++
            _revision.value += 1
        }
        ok
    }

    // 统计最后提交；备份读取错误不能当成空文件，覆盖前拒绝吞掉期间的并发写入。
    fun snapshot(): List<ListeningRecord> = synchronized(ioLock) { readAllLocked() }

    fun restore(records: List<ListeningRecord>, overwrite: Boolean, expectedRevision: Int): Boolean =
        synchronized(ioLock) {
            if (overwrite && _revision.value != expectedRevision) return false
            if (records.any { !isValidRecord(it) }) return false
            val data = if (overwrite) mergeBySession(records) else mergeBySession(readAllLocked() + records)
            if (data.sumOf { encodeLine(it).toByteArray().size + 1L } > maxFileBytes) return false
            writeAllAtomicLocked(data)
            if (overwrite) generation++
            _revision.value += 1
            true
        }

    private fun readAllLocked(): List<ListeningRecord> {
        if (!file.exists()) return emptyList()
        check(file.isFile)
        val out = ArrayList<ListeningRecord>()
        file.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                val trimmed = line.trim()
                if (trimmed.isNotEmpty()) decodeLine(trimmed)?.let(out::add)
            }
        }
        return out
    }

    private fun writeAllAtomicLocked(records: List<ListeningRecord>) {
        file.parentFile?.mkdirs()
        if (records.isEmpty()) {
            check(!file.exists() || file.delete())
            return
        }
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.bufferedWriter(Charsets.UTF_8).use { writer ->
            for (rec in records) {
                writer.write(encodeLine(rec))
                writer.newLine()
            }
        }
        // tmp 与原文件同目录；原子重命名失败时保留原件，禁止先删再复制。
        if (File.separatorChar == '\\') replaceWindowsTemp(tmp)
        else check(tmp.renameTo(file)) { "Listening history rename failed" }
    }

    // 与 Id3Writer 一致：Windows 的 renameTo 不替换已有文件，Android 7+ 走同目录 rename。
    @android.annotation.SuppressLint("NewApi")
    private fun replaceWindowsTemp(tmp: File) {
        java.nio.file.Files.move(
            tmp.toPath(), file.toPath(),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
        )
    }

    companion object {
        const val FILE_NAME = "listening-stats.jsonl"
        const val MIN_VALID_LISTEN_MS = 30_000L
        const val DEFAULT_MAX_FILE_BYTES = 5L * 1024L * 1024L

        internal fun isValidRecord(record: ListeningRecord): Boolean =
            record.trackId.isNotBlank() &&
                record.title.isNotBlank() &&
                record.startedAtMs > 0L &&
                record.listenedMs >= MIN_VALID_LISTEN_MS

        internal fun encodeLine(record: ListeningRecord): String = BackupJson.stringify(
            linkedMapOf(
                "id" to record.trackId,
                "t" to record.title,
                "a" to record.artist,
                "s" to record.startedAtMs,
                "d" to record.listenedMs,
            ),
            pretty = false,
        )

        internal fun decodeLine(line: String): ListeningRecord? {
            val map = BackupJson.parseObject(line) ?: return null
            val id = (map["id"] as? String)?.trim().orEmpty()
            val title = (map["t"] as? String)?.trim().orEmpty()
            val artist = (map["a"] as? String)?.trim().orEmpty()
            val started = (map["s"] as? Number)?.toLong() ?: return null
            val duration = (map["d"] as? Number)?.toLong() ?: return null
            val rec = ListeningRecord(
                trackId = id,
                title = title,
                artist = artist,
                startedAtMs = started,
                listenedMs = duration,
            )
            return rec.takeIf(::isValidRecord)
        }

        /** 紧凑备份数组格式：`[id, title, artist, startedAtMs, listenedMs]`，大幅压缩备份 JSON 体积。 */
        internal fun encodeCompact(record: ListeningRecord): List<Any> = listOf(
            record.trackId,
            record.title,
            record.artist,
            record.startedAtMs,
            record.listenedMs,
        )

        internal fun decodeCompact(raw: Any?): ListeningRecord? {
            val arr = raw as? List<*> ?: return null
            if (arr.size < 5) return null
            val id = (arr[0] as? String)?.trim().orEmpty()
            val title = (arr[1] as? String)?.trim().orEmpty()
            val artist = (arr[2] as? String)?.trim().orEmpty()
            val started = (arr[3] as? Number)?.toLong() ?: return null
            val duration = (arr[4] as? Number)?.toLong() ?: return null
            return ListeningRecord(id, title, artist, started, duration).takeIf(::isValidRecord)
        }

        /** 统一会话去重：按可信曲目（ID + 规范化标题/艺人）与开始时间合并，仅保留最大累计时长。 */
        internal fun mergeBySession(records: List<ListeningRecord>): List<ListeningRecord> {
            if (records.isEmpty()) return emptyList()
            val bySession = LinkedHashMap<String, ListeningRecord>(records.size)
            for (rec in records) {
                if (!isValidRecord(rec)) continue
                val key = rec.sessionKey()
                val prev = bySession[key]
                if (prev == null || rec.listenedMs > prev.listenedMs) {
                    bySession[key] = rec
                }
            }
            return bySession.values.sortedBy(ListeningRecord::startedAtMs)
        }

        internal fun trimToByteBudget(records: List<ListeningRecord>, budgetBytes: Long): List<ListeningRecord> {
            if (records.isEmpty() || budgetBytes <= 0L) return emptyList()
            val sorted = records.sortedBy(ListeningRecord::startedAtMs)
            val kept = ArrayDeque<ListeningRecord>()
            var totalBytes = 0L
            for (i in sorted.lastIndex downTo 0) {
                val rec = sorted[i]
                val bytes = encodeLine(rec).toByteArray(Charsets.UTF_8).size + 1L
                if (totalBytes + bytes > budgetBytes && kept.isNotEmpty()) break
                kept.addFirst(rec)
                totalBytes += bytes
            }
            return kept.toList()
        }
    }
}
