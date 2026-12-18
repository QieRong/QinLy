package com.qinly.music.playback

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.StatFs
import android.util.Log
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.MusicSourcePrefs
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 单曲与批量下载引擎：
 * 取直链 → 空间预检 → 边界安全续传 → MediaExtractor 多容器校验 →
 * 按真实容器写元数据/封面/歌词（MP3 走 ID3v2.3，FLAC 走 Vorbis Comment + Picture）→ MediaStore 入库；
 * 任务状态通过 DownloadTaskStore 原子落盘，活跃期间由 DownloadService 前台保活。
 */
object Downloader {

    private const val TAG = "Downloader"
    private const val MIN_REQUIRED_FREE_BYTES = 24L * 1024L * 1024L
    internal const val STALE_PART_MAX_AGE_MS = 24L * 60 * 60 * 1000L
    private const val HIGH_BITRATE_THRESHOLD_BPS = 256_000
    private const val LOSSLESS_BITRATE_THRESHOLD_BPS = 500_000
    private const val STANDARD_BITRATE_THRESHOLD_BPS = 96_000
    private const val DOWNLOAD_USER_AGENT = QinlyHttp.DEFAULT_USER_AGENT

    enum class Phase { Queued, Downloading, Tagging, Importing, Done, Failed }

    data class State(
        val id: String,
        val phase: Phase,
        val progress: Float = 0f,
        val message: String? = null,
        val uri: String? = null,
        val actualBitrateKbps: Int? = null,
        val actualQuality: Quality? = null,
        val retryable: Boolean = false,
        internal val container: AudioContainer? = null,
    )

    internal data class FileDetails(
        val bitrateBps: Int?,
        val sizeBytes: Long?,
        val actualQuality: Quality? = actualQualityFromBitrate(bitrateBps),
        val container: AudioContainer? = null,
    )

    internal fun actualQualityFromBitrate(bitrateBps: Int?): Quality? {
        if (bitrateBps == null || bitrateBps <= 0) return null
        return when {
            bitrateBps >= LOSSLESS_BITRATE_THRESHOLD_BPS -> Quality.LOSSLESS
            bitrateBps >= HIGH_BITRATE_THRESHOLD_BPS -> Quality.HIGH
            bitrateBps >= STANDARD_BITRATE_THRESHOLD_BPS -> Quality.NORMAL
            else -> Quality.LOW
        }
    }

    private val _states = MutableStateFlow<Map<String, State>>(emptyMap())
    val states: StateFlow<Map<String, State>> = _states.asStateFlow()

    private val _tasks = MutableStateFlow<List<DownloadTaskRecord>>(emptyList())
    internal val tasks: StateFlow<List<DownloadTaskRecord>> = _tasks.asStateFlow()

    sealed interface Event {
        data class Done(val track: Track, val importedTrack: Track? = null) : Event
        data class Failed(
            val track: Track,
            val message: String,
            val downloadFrom: Track = track,
            val quality: Quality = DEFAULT_QUALITY,
        ) : Event
    }

    private data class PendingRequest(
        val track: Track,
        val downloadFrom: Track,
        val quality: Quality,
        val allowCrossFallback: Boolean = false,
        val targetSourceId: String? = null,
    )

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 32)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Semaphore(2)
    private val jobs = mutableMapOf<String, Job>()
    private val lastRequests = mutableMapOf<String, PendingRequest>()
    private val taskMap = linkedMapOf<String, DownloadTaskRecord>()
    private val startupInitialized = AtomicBoolean(false)
    @Volatile private var storeFileRef: File? = null
    // 批量入队高频变更合并落盘：主线程只发快照不持锁写磁盘，后台单协程串行保证落盘原子性。
    private val persistQueue = Channel<Pair<File, List<DownloadTaskRecord>>>(Channel.CONFLATED)
    private val persistWorkerStarted = AtomicBoolean(false)

    /** 应用启动初始化：先恢复落盘下载记录，再清理不受未完成任务保护的 24 小时以上残留 .part。 */
    fun cleanupStalePartsAsync(context: Context) {
        if (!startupInitialized.compareAndSet(false, true)) return
        val app = context.applicationContext
        val cacheDir = app.cacheDir
        val file = DownloadTaskStore.storeFile(app)
        storeFileRef = file
        scope.launch {
            val downloadDir = File(cacheDir, "download")
            val restored = DownloadTaskStore.load(file, downloadDir)
            if (restored.isNotEmpty()) {
                synchronized(jobs) {
                    restored.forEach { rec ->
                        if (rec.taskId !in taskMap) {
                            taskMap[rec.taskId] = rec
                            if (rec.phase == Phase.Failed) {
                                lastRequests[rec.taskId] = PendingRequest(
                                    rec.track, rec.downloadFrom, rec.quality,
                                    allowCrossFallback = rec.allowCrossFallback,
                                    targetSourceId = rec.targetSourceId,
                                )
                            }
                            if (rec.taskId !in _states.value) {
                                _states.update { it + (rec.taskId to rec.toState()) }
                            }
                        }
                    }
                    publishTasksLocked(persist = true)
                }
            }
            val protectedParts = synchronized(jobs) { DownloadTaskStore.protectedPartNames(taskMap.values.toList()) }
            val removed = cleanupStaleParts(cacheDir, protectedPartNames = protectedParts)
            if (removed > 0) logInfo("startup cleaned $removed stale .part cache files")
        }
    }

    /** 清理下载缓存目录中超过 maxAgeMs 且不受未完成持久任务保护的残留 .part 及伴随临时文件。 */
    internal fun cleanupStaleParts(
        cacheDir: File,
        nowMs: Long = System.currentTimeMillis(),
        maxAgeMs: Long = STALE_PART_MAX_AGE_MS,
        protectedPartNames: Set<String> = emptySet(),
    ): Int {
        val dir = File(cacheDir, "download")
        if (!dir.isDirectory) return 0
        val files = dir.listFiles() ?: return 0
        var removed = 0
        for (file in files) {
            if (!file.isFile) continue
            val name = file.name
            val basePartName = when {
                name.endsWith(".part.tagged") -> name.removeSuffix(".tagged")
                name.endsWith(".part.etag") -> name.removeSuffix(".etag")
                name.endsWith(".part") -> name
                else -> continue
            }
            if (basePartName in protectedPartNames) continue
            val ageMs = nowMs - file.lastModified()
            if (ageMs < maxAgeMs) continue
            if (name.endsWith(".part")) {
                DownloadTransfer.discard(file)
                if (!file.exists()) removed += 1
            } else if (file.exists() && file.delete()) {
                removed += 1
            }
        }
        return removed
    }

    val downloaded: Set<String> get() = _states.value.filterValues { it.phase == Phase.Done }.keys

    fun stateOf(id: String): State? = _states.value[id]

    internal val DEFAULT_QUALITY: Quality = Quality.HIGH

    /**
     * 入队下载（单曲 / 批量共用）：
     * - 连点同一首先原子占位，传输中只会入队一次；
     * - 批量模式支持自动跨已启用音源补源（allowCrossFallback = true）或统一匹配指定音源（targetSourceId）。
     */
    fun enqueue(
        context: Context,
        track: Track,
        downloadFrom: Track = track,
        quality: Quality = DEFAULT_QUALITY,
        allowCrossFallback: Boolean = false,
        targetSourceId: String? = null,
    ): Boolean = synchronized(jobs) {
        if (track.source == TrackSource.Local) return@synchronized false
        val crossValid = downloadFrom.id == track.id ||
            OnlineMusicSources.sameRecording(track, downloadFrom) ||
            OnlineMusicSources.pickBestSameTrack(track, listOf(downloadFrom)) != null
        val canProceed = (downloadFrom.downloadable && crossValid) || allowCrossFallback || targetSourceId != null
        if (!canProceed) return@synchronized false
        if (track.id in jobs) return@synchronized false
        val app = context.applicationContext
        if (storeFileRef == null) storeFileRef = DownloadTaskStore.storeFile(app)
        lastRequests[track.id] = PendingRequest(track, downloadFrom, quality, allowCrossFallback, targetSourceId)
        val part = downloadPart(app, track, downloadFrom, quality, targetSourceId)
        val prevRetries = taskMap[track.id]?.retryCount ?: 0
        val nextRecord = DownloadTaskRecord(
            taskId = track.id,
            track = track,
            downloadFrom = downloadFrom,
            quality = quality,
            phase = Phase.Queued,
            progress = 0f,
            writtenBytes = part.takeIf(File::isFile)?.length() ?: 0L,
            etag = DownloadTransfer.readSavedEtag(part),
            retryCount = if (taskMap[track.id]?.phase == Phase.Failed) prevRetries + 1 else prevRetries,
            partFileName = part.name,
            updatedAtMs = System.currentTimeMillis(),
            allowCrossFallback = allowCrossFallback,
            targetSourceId = targetSourceId,
        )
        taskMap[track.id] = nextRecord
        _states.update { (it - track.id) + (track.id to nextRecord.toState()) }
        publishTasksLocked(persist = true)

        val job = scope.launch(start = CoroutineStart.LAZY) {
            runDownload(app, track, downloadFrom, part, quality, allowCrossFallback, targetSourceId)
        }
        jobs[track.id] = job
        job.invokeOnCompletion { cause ->
            synchronized(jobs) {
                if (cause is CancellationException) {
                    DownloadTransfer.discard(part)
                    _states.update { it - track.id }
                    taskMap.remove(track.id)
                    publishTasksLocked(persist = true)
                }
                if (stateOf(track.id)?.phase != Phase.Failed) lastRequests.remove(track.id)
                jobs.remove(track.id)
            }
        }
        DownloadProgress.show(app, scope, states)
        job.start()
    }

    fun cancel(id: String): Boolean = synchronized(jobs) {
        val job = jobs[id] ?: return@synchronized false
        val phase = _states.value[id]?.phase
        if (!job.isActive || (phase != Phase.Queued && phase != Phase.Downloading)) return@synchronized false
        // 取消与进入写标签阶段共用同一把锁，连点只受理第一次。
        job.cancel()
        true
    }

    /** 批量取消所有尚在排队或传输中的下载任务，返回实际取消数量。 */
    fun cancelAllActive(): Int {
        val ids = synchronized(jobs) {
            _states.value.filterValues { it.phase == Phase.Queued || it.phase == Phase.Downloading }.keys.toList()
        }
        return ids.count { cancel(it) }
    }

    fun retry(context: Context, trackId: String): Boolean = synchronized(jobs) {
        val req = lastRequests[trackId] ?: taskMap[trackId]?.let {
            PendingRequest(
                it.track, it.downloadFrom, it.quality,
                allowCrossFallback = it.allowCrossFallback,
                targetSourceId = it.targetSourceId,
            )
        } ?: return@synchronized false
        enqueue(context, req.track, req.downloadFrom, req.quality, req.allowCrossFallback, req.targetSourceId)
    }

    fun retryAllFailed(context: Context): Int {
        val ids = synchronized(jobs) {
            taskMap.values.filter { it.phase == Phase.Failed }.map { it.taskId }
        }
        return ids.count { retry(context, it) }
    }

    fun removeRecord(context: Context, trackId: String): Boolean = synchronized(jobs) {
        if (trackId in jobs) return@synchronized false
        val removed = taskMap.remove(trackId) ?: return@synchronized false
        if (removed.phase != Phase.Done && !removed.partFileName.isNullOrBlank()) {
            val part = File(File(context.applicationContext.cacheDir, "download"), removed.partFileName)
            DownloadTransfer.discard(part)
        }
        lastRequests.remove(trackId)
        _states.update { it - trackId }
        if (storeFileRef == null) storeFileRef = DownloadTaskStore.storeFile(context)
        publishTasksLocked(persist = true)
        true
    }

    internal fun hasRetryRequest(trackId: String): Boolean = synchronized(jobs) {
        trackId in lastRequests || taskMap[trackId]?.phase == Phase.Failed
    }

    fun clearFinished() = synchronized(jobs) {
        _states.update { map ->
            map.filterValues { it.phase != Phase.Done && it.phase != Phase.Failed }
        }
        taskMap.entries.removeAll { (_, rec) -> rec.phase == Phase.Done || rec.phase == Phase.Failed }
        lastRequests.keys.retainAll(jobs.keys)
        publishTasksLocked(persist = true)
        Unit
    }

    fun clearDone(context: Context) = synchronized(jobs) {
        if (storeFileRef == null) storeFileRef = DownloadTaskStore.storeFile(context)
        val doneIds = taskMap.values.filter { it.phase == Phase.Done }.mapTo(hashSetOf()) { it.taskId }
        if (doneIds.isEmpty()) return@synchronized
        doneIds.forEach { taskMap.remove(it) }
        _states.update { it - doneIds }
        publishTasksLocked(persist = true)
    }

    private fun downloadPart(
        context: Context,
        track: Track,
        downloadFrom: Track,
        quality: Quality = DEFAULT_QUALITY,
        targetSourceId: String? = null,
    ): File {
        val baseKey = if (track.source == TrackSource.Kuwo && track.id == downloadFrom.id && targetSourceId == null) {
            track.id.replace(':', '-')
        } else {
            val raw = "${track.id}\n${downloadFrom.id}\n${targetSourceId.orEmpty()}"
            MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
        }
        val key = if (quality == DEFAULT_QUALITY) baseKey else "$baseKey-${quality.name.lowercase(Locale.ROOT)}"
        return File(File(context.cacheDir, "download"), "$key.part")
    }

    private fun wifiNetwork(context: Context): Network? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val network = connectivity.activeNetwork ?: return null
        return network.takeIf {
            connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }

    private fun canUseNetwork(context: Context): Boolean =
        !AppPrefs.wifiDownloadsOnly(context) || wifiNetwork(context) != null

    private fun openTransfer(context: Context, url: URL) =
        if (!AppPrefs.wifiDownloadsOnly(context)) url.openConnection()
        else (wifiNetwork(context) ?: throw IOException(WIFI_REQUIRED)).openConnection(url)

    private fun hasEnoughDiskSpace(dir: File, expectedBytes: Long = -1L): Boolean {
        return try {
            dir.mkdirs()
            val stat = StatFs(dir.absolutePath)
            val needed = if (expectedBytes > 0L) maxOf(expectedBytes * 3L, MIN_REQUIRED_FREE_BYTES) else MIN_REQUIRED_FREE_BYTES
            stat.availableBytes >= needed
        } catch (_: Exception) {
            true
        }
    }

    suspend fun availableDownloads(context: Context, tracks: List<Track>): Set<String> =
        withContext(Dispatchers.IO) {
            val savedIds = AppPrefs.downloaded(context)
            tracks.filter { it.id in savedIds && DownloadMediaImporter.hasDownload(context, it) }
                .mapTo(mutableSetOf()) { it.id }
        }

    /** 查找在线曲目在本机已下载或本地曲库中的有效 URI，供播放器零流量秒播。 */
    suspend fun resolveLocalPlayableUri(context: Context, track: Track): String? =
        DownloadMediaImporter.resolveLocalPlayableUri(context, track)

    internal fun canWriteDownloads(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private suspend fun runDownload(
        context: Context,
        track: Track,
        downloadFrom: Track,
        part: File,
        quality: Quality,
        allowCrossFallback: Boolean,
        targetSourceId: String?,
    ) = gate.withPermit {
        val coroutine = currentCoroutineContext()
        val prepared = File(part.path + ".tagged")
        try {
            if (track.id in AppPrefs.downloaded(context) && DownloadMediaImporter.hasDownload(context, track)) {
                synchronized(jobs) {
                    coroutine.ensureActive()
                    markDoneLocked(track.id, AppPrefs.downloadedUri(context, track.id), null, null, null)
                }
                return@withPermit
            }
            coroutine.ensureActive()
            if (!canWriteDownloads(context)) {
                fail(track, WRITE_REQUIRED, downloadFrom, quality)
                return@withPermit
            }
            if (!hasEnoughDiskSpace(File(context.cacheDir, "download"))) {
                fail(track, DISK_FULL, downloadFrom, quality)
                return@withPermit
            }
            set(track.id, Phase.Downloading, 0f, persist = true)
            if (AppPrefs.offlineOnly(context)) {
                fail(track, NETWORK_FAILED, downloadFrom, quality, allowCrossFallback, targetSourceId)
                return@withPermit
            }
            if (!canUseNetwork(context)) {
                fail(track, WIFI_REQUIRED, downloadFrom, quality, allowCrossFallback, targetSourceId)
                return@withPermit
            }
            // 若批量指定了统一音源，在后台信号量内按同录音校验匹配目标音源曲目。
            val effectiveFrom = if (targetSourceId != null) {
                val sel = MusicSourcePrefs.observe(context).value
                val targetCfg = sel.activeSearchSources.firstOrNull { it.id == targetSourceId }
                val originCfg = OnlineMusicSources.sourceOfTrack(sel, downloadFrom)
                when {
                    targetCfg == null -> downloadFrom
                    originCfg?.id == targetCfg.id -> downloadFrom
                    else -> OnlineMusicSources.findSameTrackInSource(targetCfg, track, sel.activeLxSource)
                }
            } else {
                downloadFrom
            }
            val allowCross = allowCrossFallback && targetSourceId == null
            var url = if (effectiveFrom != null) {
                OnlineMusicSources.downloadUrl(
                    context = context,
                    track = effectiveFrom,
                    quality = quality,
                    allowCrossFallback = allowCross,
                )
            } else {
                null
            }
            if (url == null) {
                fail(track, LINK_UNAVAILABLE, effectiveFrom ?: downloadFrom, quality, allowCrossFallback, targetSourceId)
                return@withPermit
            }
            part.parentFile?.mkdirs()
            logInfo("download start track=${track.id} from=${effectiveFrom?.id} requested=$quality part=${part.name}")
            var transfer = DownloadTransfer.fetchResult(
                url = url,
                part = part,
                userAgent = DOWNLOAD_USER_AGENT,
                networkAllowed = { canUseNetwork(context) },
                onProgress = { progress ->
                    coroutine.ensureActive()
                    set(track.id, Phase.Downloading, progress, persist = false)
                },
                open = { openTransfer(context, it) },
            )
            // 若复用的短时缓存直链恰好过期（403/404/410），失效缓存后即时重取一次再试。
            if (!transfer.ok && transfer.httpStatus in setOf(403, 404, 410) && effectiveFrom != null) {
                OnlineMusicSources.invalidateDownloadUrl(effectiveFrom.id)
                val refreshed = OnlineMusicSources.downloadUrl(
                    context = context,
                    track = effectiveFrom,
                    quality = quality,
                    allowCrossFallback = allowCross,
                    bypassCache = true,
                )
                if (!refreshed.isNullOrBlank() && refreshed != url) {
                    url = refreshed
                    transfer = DownloadTransfer.fetchResult(
                        url = url,
                        part = part,
                        userAgent = DOWNLOAD_USER_AGENT,
                        networkAllowed = { canUseNetwork(context) },
                        onProgress = { progress ->
                            coroutine.ensureActive()
                            set(track.id, Phase.Downloading, progress, persist = false)
                        },
                        open = { openTransfer(context, it) },
                    )
                }
            }
            val lengthMismatch = transfer.contentLength > 0L && part.length() != transfer.contentLength
            if (!transfer.ok || lengthMismatch) {
                coroutine.ensureActive()
                updateRecordBytes(track.id, transfer.writtenBytes, transfer.contentLength, transfer.etag)
                val errCode = mapTransferError(transfer, lengthMismatch, canUseNetwork(context))
                fail(track, errCode, effectiveFrom ?: downloadFrom, quality, allowCrossFallback, targetSourceId)
                return@withPermit
            }
            updateRecordBytes(track.id, transfer.writtenBytes, transfer.contentLength, transfer.etag)

            synchronized(jobs) {
                coroutine.ensureActive()
                set(track.id, Phase.Tagging, 1f, persist = true)
            }
            val verified = AudioContainerProbe.verify(part, track.durationMs)
            if (verified == null) {
                DownloadTransfer.discard(part)
                fail(track, INVALID_AUDIO, effectiveFrom ?: downloadFrom, quality)
                return@withPermit
            }
            if (!hasEnoughDiskSpace(File(context.cacheDir, "download"), part.length())) {
                fail(track, DISK_FULL, effectiveFrom ?: downloadFrom, quality)
                return@withPermit
            }
            val container = verified.container
            val durationMs = verified.durationMs
            val actualBitrateBps = verified.bitrateBps
            val actualBitrateKbps = actualBitrateBps?.let { (it + 500) / 1000 }
            val actualQuality = AudioContainerProbe.resolveActualQuality(container, actualBitrateBps)
            val album = track.album.ifBlank { "未知专辑" }
            val sourceFile: File = if (container == AudioContainer.MP3 || container == AudioContainer.FLAC) {
                part.copyTo(prepared, overwrite = true)
                val lyric = lyricsText(context, track.copy(durationMs = durationMs))
                val artwork = KuwoSource.fetchArtwork(track)
                val cover = artwork?.bytes
                val coverMime = artwork?.mimeType ?: "image/jpeg"
                val tagged = when (container) {
                    AudioContainer.MP3 -> Id3Writer.write(prepared, track.title, track.artist, album, lyric, cover, coverMime)
                    AudioContainer.FLAC -> FlacTagWriter.write(prepared, track.title, track.artist, album, lyric, cover, coverMime)
                    else -> false
                }
                if (tagged && AudioContainerProbe.verify(prepared, durationMs) != null) prepared else part
            } else {
                part
            }

            set(track.id, Phase.Importing, 1f, persist = false)
            val imported = DownloadMediaImporter.importToMediaStore(context, sourceFile, track, album, durationMs, container)
            if (imported == null) {
                fail(track, IMPORT_FAILED, effectiveFrom ?: downloadFrom, quality)
                return@withPermit
            }
            val (uri, localTrack) = imported
            LocalLibrary.recordInserted(localTrack)
            AppPrefs.markDownloaded(context, track.id, uri.toString())
            DownloadTransfer.discard(part)
            synchronized(jobs) {
                lastRequests.remove(track.id)
                markDoneLocked(track.id, uri.toString(), container, actualBitrateKbps, actualQuality)
            }
            _events.tryEmit(Event.Done(track, importedTrack = localTrack))
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            fail(track, if (!canWriteDownloads(context)) WRITE_REQUIRED else IMPORT_FAILED, downloadFrom, quality)
        } catch (e: IOException) {
            fail(track, if (e.message == WIFI_REQUIRED) WIFI_REQUIRED else NETWORK_FAILED, downloadFrom, quality)
        } catch (_: Exception) {
            fail(track, NETWORK_FAILED, downloadFrom, quality)
        } finally {
            prepared.delete()
        }
    }

    internal fun mapTransferError(
        transfer: DownloadTransfer.TransferResult,
        lengthMismatch: Boolean,
        networkAllowed: Boolean,
    ): String = when {
        !networkAllowed || transfer.failure == TransferFailure.WifiRequired -> WIFI_REQUIRED
        transfer.failure == TransferFailure.TooLarge -> FILE_TOO_LARGE
        transfer.failure == TransferFailure.Timeout -> DOWNLOAD_TIMEOUT
        transfer.failure == TransferFailure.InvalidRedirect -> REDIRECT_BLOCKED
        transfer.failure == TransferFailure.HttpError && transfer.httpStatus != null -> "$HTTP_ERROR_PREFIX${transfer.httpStatus}"
        lengthMismatch || transfer.failure == TransferFailure.LengthMismatch -> LENGTH_MISMATCH
        else -> NETWORK_FAILED
    }

    internal suspend fun resolveDownloadUrl(
        track: Track,
        quality: Quality = DEFAULT_QUALITY,
        kuwoPrimary: suspend () -> String? = { null },
        provider: MusicLinkProvider = YinyueSource,
    ): String? = OnlineMusicSources.resolveDownloadUrl(
        track = track,
        quality = quality,
        kuwoPrimary = kuwoPrimary,
        fallback = provider,
    )

    internal suspend fun inspectFile(
        context: Context,
        track: Track,
        quality: Quality = DEFAULT_QUALITY,
    ): FileDetails? = withContext(Dispatchers.IO) {
        if (!canUseNetwork(context)) return@withContext null
        val candidates = if (track.source == TrackSource.Kuwo && (quality == Quality.HIGH || quality == Quality.LOSSLESS)) {
            listOf(quality, Quality.NORMAL)
        } else {
            listOf(quality)
        }
        var lastUrl: String? = null
        for (candidate in candidates) {
            val url = OnlineMusicSources.downloadUrl(context, track, candidate) ?: continue
            if (url == lastUrl) continue
            lastUrl = url
            val details = DownloadMediaImporter.probeRemoteFile(url, DOWNLOAD_USER_AGENT) { openTransfer(context, it) }
                ?: continue
            return@withContext details
        }
        null
    }

    private fun logInfo(msg: String) {
        runCatching { Log.i(TAG, msg) }.onFailure { System.err.println("$TAG: $msg") }
    }

    private suspend fun lyricsText(context: Context, track: Track): String? = try {
        val l = OnlineLyrics.match(context, track)
        when {
            l == null -> null
            l.timed.isNotEmpty() -> Lyrics.formatTimedLrc(l.timed)
            l.plain.isNotEmpty() -> l.plain.joinToString("\n")
            else -> null
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    internal fun fileName(track: Track, container: AudioContainer = AudioContainer.MP3): String {
        val base = track.artist.ifBlank { "未知艺人" } + " - " + track.title
        val safe = base.replace(Regex("""[\\/:*?"<>|]"""), "_").trim()
        return (if (safe.length > 100) safe.take(100) else safe) + container.extension
    }

    private fun set(id: String, phase: Phase, progress: Float, persist: Boolean) {
        synchronized(jobs) {
            _states.update { map ->
                val st = map[id] ?: State(id, phase, progress)
                map + (id to st.copy(phase = phase, progress = progress, message = null, retryable = false))
            }
            taskMap[id]?.let { rec ->
                taskMap[id] = rec.copy(phase = phase, progress = progress, errorCode = null, updatedAtMs = System.currentTimeMillis())
                publishTasksLocked(persist = persist)
            }
        }
    }

    private fun updateRecordBytes(id: String, written: Long, total: Long, etag: String?) {
        synchronized(jobs) {
            taskMap[id]?.let { rec ->
                taskMap[id] = rec.copy(
                    writtenBytes = written.coerceAtLeast(0L),
                    totalBytes = if (total > 0L) total else rec.totalBytes,
                    etag = etag ?: rec.etag,
                    updatedAtMs = System.currentTimeMillis(),
                )
                publishTasksLocked(persist = true)
            }
        }
    }

    private fun markDoneLocked(
        id: String,
        uri: String?,
        container: AudioContainer?,
        actualBitrateKbps: Int?,
        actualQuality: Quality?,
    ) {
        val nextState = State(
            id = id,
            phase = Phase.Done,
            progress = 1f,
            uri = uri,
            actualBitrateKbps = actualBitrateKbps,
            actualQuality = actualQuality,
            retryable = false,
            container = container,
        )
        _states.update { it + (id to nextState) }
        taskMap[id]?.let { rec ->
            taskMap[id] = rec.copy(
                phase = Phase.Done,
                progress = 1f,
                targetUri = uri ?: rec.targetUri,
                container = container ?: rec.container,
                actualBitrateKbps = actualBitrateKbps ?: rec.actualBitrateKbps,
                actualQuality = actualQuality ?: rec.actualQuality,
                errorCode = null,
                partFileName = null,
                updatedAtMs = System.currentTimeMillis(),
            )
            publishTasksLocked(persist = true)
        }
    }

    internal fun fail(
        track: Track,
        message: String,
        downloadFrom: Track = track,
        quality: Quality = DEFAULT_QUALITY,
        allowCrossFallback: Boolean = true,
        targetSourceId: String? = null,
    ) {
        synchronized(jobs) {
            if (jobs[track.id]?.isCancelled == true) return
            val existingReq = lastRequests[track.id]
            val keptTarget = targetSourceId ?: existingReq?.targetSourceId
            val keptCross = if (keptTarget != null) false else allowCrossFallback
            lastRequests[track.id] = PendingRequest(track, downloadFrom, quality, keptCross, keptTarget)
            _states.update { map ->
                val st = map[track.id] ?: State(track.id, Phase.Failed)
                map + (track.id to st.copy(phase = Phase.Failed, message = message, retryable = true))
            }
            val existing = taskMap[track.id]
            taskMap[track.id] = (existing ?: DownloadTaskRecord(
                taskId = track.id,
                track = track,
                downloadFrom = downloadFrom,
                quality = quality,
                phase = Phase.Failed,
                allowCrossFallback = keptCross,
                targetSourceId = keptTarget,
            )).copy(
                phase = Phase.Failed,
                errorCode = message,
                allowCrossFallback = keptCross,
                targetSourceId = keptTarget,
                updatedAtMs = System.currentTimeMillis(),
            )
            publishTasksLocked(persist = true)
        }
        _events.tryEmit(Event.Failed(track, message, downloadFrom, quality))
    }

    private fun publishTasksLocked(persist: Boolean) {
        val ordered = taskMap.values.sortedWith(
            compareBy<DownloadTaskRecord>(
                { when { it.isActive -> 0; it.phase == Phase.Failed -> 1; else -> 2 } },
                { -it.updatedAtMs },
            ),
        )
        _tasks.value = ordered
        val file = storeFileRef
        if (persist && file != null) {
            if (persistWorkerStarted.compareAndSet(false, true)) {
                scope.launch(Dispatchers.IO) {
                    for ((target, snapshot) in persistQueue) DownloadTaskStore.save(target, snapshot)
                }
            }
            persistQueue.trySend(file to ordered)
        }
    }

    const val WIFI_REQUIRED = "WIFI_REQUIRED"
    const val LINK_UNAVAILABLE = "LINK_UNAVAILABLE"
    const val INVALID_AUDIO = "INVALID_AUDIO"
    const val WRITE_REQUIRED = "WRITE_REQUIRED"
    const val DISK_FULL = "DISK_FULL"
    const val FILE_TOO_LARGE = "FILE_TOO_LARGE"
    const val DOWNLOAD_TIMEOUT = "DOWNLOAD_TIMEOUT"
    const val REDIRECT_BLOCKED = "REDIRECT_BLOCKED"
    const val LENGTH_MISMATCH = "LENGTH_MISMATCH"
    const val IMPORT_FAILED = "IMPORT_FAILED"
    const val INTERRUPTED = "INTERRUPTED"
    const val NETWORK_FAILED = "NETWORK_FAILED"
    const val HTTP_ERROR_PREFIX = "HTTP_ERROR:"
}
