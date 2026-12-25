package com.qinly.music.playback

import android.content.Context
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
import java.net.HttpURLConnection
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 单曲与批量下载引擎：
 * 取直链 → 空间预检 → 边界安全续传 → MediaExtractor 多容器校验 →
 * 按真实容器写元数据/封面/歌词（MP3 走 ID3v2.3，FLAC 走 Vorbis Comment + Picture）→ MediaStore 入库；
 * 任务状态通过 DownloadTaskStore 原子落盘，活跃期间由 DownloadService 前台保活。
 */
object Downloader {

    private const val TAG = "Downloader"
    internal const val STALE_PART_MAX_AGE_MS = 24L * 60 * 60 * 1000L
    private const val DOWNLOAD_USER_AGENT = QinlyHttp.DEFAULT_USER_AGENT

    enum class Phase { Queued, Downloading, Paused, Tagging, Importing, Done, Failed }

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

    internal fun actualQualityFromBitrate(bitrateBps: Int?): Quality? =
        DownloadServiceCoordinator.actualQualityFromBitrate(bitrateBps)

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

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 32)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Semaphore(2)
    // 统一在 registry.jobs 锁内管理文件占位、取消标记、连接句柄与退场期挂起重试，避免并发读写同一 .part。
    private val registry = DownloadActiveRegistry<Pair<Context, PendingRequest>>()
    private val jobs get() = registry.jobs
    private val lastRequests = mutableMapOf<String, PendingRequest>()
    private val taskMap = linkedMapOf<String, DownloadTaskRecord>()
    private val startupInitialized = AtomicBoolean(false)
    @Volatile private var storeFileRef: File? = null
    @Volatile private var cacheDirRef: File? = null
    // 批量入队高频变更合并落盘：主线程只发快照不持锁写磁盘，后台单协程串行保证落盘原子性。
    private val persistQueue = Channel<Pair<File, List<DownloadTaskRecord>>>(Channel.CONFLATED)
    private val persistWorkerStarted = AtomicBoolean(false)
    private val offlineWatcherStarted = AtomicBoolean(false)

    private fun ensureOfflinePolicyWatcher(app: Context) {
        if (!offlineWatcherStarted.compareAndSet(false, true)) return
        scope.launch {
            AppPrefs.offlineOnlyFlow(app).collect { offline ->
                // 切离线瞬间主动中断全部在途下载连接并保留有效 .part 分片，绝不继续写盘。
                if (offline) pauseActiveForPolicy(OFFLINE_PAUSED)
            }
        }
    }

    /** 应用启动初始化：先恢复落盘下载记录，再清理不受未完成任务保护的 24 小时以上残留 .part。 */
    fun cleanupStalePartsAsync(context: Context) {
        if (!startupInitialized.compareAndSet(false, true)) return
        val app = context.applicationContext
        val cacheDir = app.cacheDir
        val file = DownloadTaskStore.storeFile(app)
        storeFileRef = file
        cacheDirRef = cacheDir
        ensureOfflinePolicyWatcher(app)
        scope.launch {
            val downloadDir = File(cacheDir, "download")
            val restored = DownloadTaskStore.load(file, downloadDir)
            if (restored.isNotEmpty()) {
                synchronized(jobs) {
                    restored.forEach { rec ->
                        if (rec.taskId !in taskMap) {
                            taskMap[rec.taskId] = rec
                            if (rec.phase == Phase.Failed || rec.phase == Phase.Paused) {
                                lastRequests[rec.taskId] = rec.retryRequest()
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
    ): Int = DownloadServiceCoordinator.cleanupStaleParts(cacheDir, nowMs, maxAgeMs, protectedPartNames)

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
    ): Boolean {
        var startedNow = false
        val app = context.applicationContext
        ensureOfflinePolicyWatcher(app)
        val selSnapshot = MusicSourcePrefs.observe(app).value
        val accepted = synchronized(jobs) {
            val canProceed = canEnqueueAuthorizedDownload(
                track = track,
                downloadFrom = downloadFrom,
                sources = selSnapshot,
                allowCrossFallback = allowCrossFallback,
                targetSourceId = targetSourceId,
            )
            if (!canProceed) return@synchronized false
            val pendingReq = PendingRequest(track, downloadFrom, quality, allowCrossFallback, targetSourceId)
            if (registry.isOccupied(track.id)) {
                // 若旧任务正因服务超时/升前台失败退场，登记挂起重试待其关闭 .part 后自动接续，绝不在主线程 join。
                return@synchronized registry.scheduleDeferredRetryIfStopping(track.id, app to pendingReq)
            }
            if (storeFileRef == null) storeFileRef = DownloadTaskStore.storeFile(app)
            if (cacheDirRef == null) cacheDirRef = app.cacheDir
            lastRequests[track.id] = pendingReq
            val part = downloadPart(app, track, downloadFrom, quality, targetSourceId)
            val prevRetries = taskMap[track.id]?.retryCount ?: 0
            val nextRecord = DownloadTaskRecord(
                taskId = track.id, track = track, downloadFrom = downloadFrom, quality = quality,
                phase = Phase.Queued, progress = 0f,
                writtenBytes = part.takeIf(File::isFile)?.length() ?: 0L,
                etag = DownloadTransfer.readSavedEtag(part),
                retryCount = if (taskMap[track.id]?.phase == Phase.Failed) prevRetries + 1 else prevRetries,
                partFileName = part.name, updatedAtMs = System.currentTimeMillis(),
                allowCrossFallback = allowCrossFallback, targetSourceId = targetSourceId,
            )
            taskMap[track.id] = nextRecord
            _states.update { (it - track.id) + (track.id to nextRecord.toState()) }
            publishTasksLocked(persist = true)

            val job = scope.launch(start = CoroutineStart.LAZY) {
                runDownload(app, track, downloadFrom, part, quality, allowCrossFallback, targetSourceId)
            }
            registry.registerJob(track.id, job)
            job.invokeOnCompletion { cause ->
                val deferred = synchronized(jobs) {
                    val res = registry.onJobFinished(track.id, job, cause is CancellationException)
                    if (!res.isCurrentJob) return@synchronized null
                    if (res.discardPart) {
                        DownloadTransfer.discard(part)
                        _states.update { it - track.id }
                        taskMap.remove(track.id)
                        publishTasksLocked(persist = true)
                    } else if (res.policyPaused || res.serviceStopped) {
                        // 旧协程已彻底关闭 .part 句柄，按最终落盘长度刷新断点快照且绝不删分片。
                        val downloadDir = cacheDirRef?.let { File(it, "download") }
                        taskMap[track.id]?.let { existing ->
                            val refreshed = if (res.policyPaused) {
                                DownloadServiceCoordinator.toPausedRecord(
                                    existing, downloadDir, existing.errorCode ?: USER_PAUSED,
                                )
                            } else {
                                DownloadServiceCoordinator.toInterruptedRecord(
                                    existing, downloadDir, existing.errorCode ?: INTERRUPTED,
                                )
                            }
                            taskMap[track.id] = refreshed
                            _states.update { map ->
                                val st = map[track.id] ?: refreshed.toState()
                                map + (track.id to st.copy(phase = refreshed.phase, progress = refreshed.progress, retryable = true))
                            }
                            publishTasksLocked(persist = true)
                        }
                    }
                    val curPhase = stateOf(track.id)?.phase
                    if (curPhase != Phase.Failed && curPhase != Phase.Paused) lastRequests.remove(track.id)
                    res.deferredRetry
                }
                if (deferred != null) {
                    val (retryCtx, req) = deferred
                    scope.launch {
                        enqueue(retryCtx, req.track, req.downloadFrom, req.quality, req.allowCrossFallback, req.targetSourceId)
                    }
                }
            }
            job.start()
            startedNow = true
            true
        }
        if (startedNow) {
            val app = context.applicationContext
            // 仅本次真正新启任务时在锁外拉起前台服务；若被系统拒绝，立即中止并保留分片与失败反馈。
            if (!DownloadProgress.show(app)) {
                onForegroundServiceUnavailable()
            }
        }
        return accepted
    }

    fun pause(id: String, reasonCode: String = USER_PAUSED): Boolean {
        val downloadDir = cacheDirRef?.let { File(it, "download") }
        val pair: Pair<Job, HttpURLConnection?> = synchronized(jobs) {
            val phase = _states.value[id]?.phase
            if (phase != Phase.Queued && phase != Phase.Downloading) return false
            val paused = registry.markPolicyPause(id) ?: return false
            val existing = taskMap[id]
            val updated = existing?.let { DownloadServiceCoordinator.toPausedRecord(it, downloadDir, reasonCode) }
            val progress = updated?.progress ?: _states.value[id]?.progress ?: 0f
            val req = lastRequests[id] ?: existing?.retryRequest()
            if (req != null) lastRequests[id] = req
            _states.update { map ->
                val st = map[id] ?: State(id, Phase.Paused)
                map + (id to st.copy(phase = Phase.Paused, progress = progress, message = reasonCode, retryable = true))
            }
            if (updated != null) {
                taskMap[id] = updated
                publishTasksLocked(persist = true)
            }
            paused
        }
        pair.first.cancel()
        pair.second?.let { conn ->
            scope.launch(Dispatchers.IO) { runCatching { conn.disconnect() } }
        }
        return true
    }

    /** 离线或仅 Wi-Fi 策略生效时主动中断全部在途下载，转入可续传 Paused 态并保留有效分片，不弹失败报错。 */
    internal fun pauseActiveForPolicy(reasonCode: String = OFFLINE_PAUSED): Int {
        val ids = synchronized(jobs) {
            jobs.entries.filter { (id, job) ->
                DownloadServiceCoordinator.shouldInterruptOnServiceStop(_states.value[id]?.phase, job.isActive)
            }.map { it.key }
        }
        return ids.count { pause(it, reasonCode) }
    }

    fun resume(context: Context, trackId: String): Boolean = retry(context, trackId)

    fun resumeAllPaused(context: Context): Int {
        val ids = synchronized(jobs) {
            taskMap.values.filter { it.phase == Phase.Paused }.map { it.taskId }
        }
        return ids.count { resume(context, it) }
    }

    fun cancel(id: String): Boolean {
        val pair: Pair<Job, HttpURLConnection?> = synchronized(jobs) {
            val phase = _states.value[id]?.phase
            if (phase != Phase.Queued && phase != Phase.Downloading) return false
            // 取消与进入写标签阶段共用同一把锁，连点只受理第一次，并标记仅用户取消才丢弃分片。
            registry.markUserCancel(id) ?: return false
        }
        pair.first.cancel()
        pair.second?.let { conn ->
            scope.launch(Dispatchers.IO) { runCatching { conn.disconnect() } }
        }
        return true
    }

    /** Android 15+ dataSync 前台配额超时：迅速中止在途传输并保留可靠分片与任务记录供后续续传。 */
    internal fun onForegroundServiceTimeout(): Int = interruptActiveForServiceStop(INTERRUPTED)

    /** 系统拒绝启动或提升下载前台服务：立即终止本次活跃下载流程并发出可重试反馈，不遗留后台任务。 */
    internal fun onForegroundServiceUnavailable(): Int = interruptActiveForServiceStop(INTERRUPTED)

    internal fun interruptActiveForServiceStop(errorCode: String = INTERRUPTED): Int {
        val failedEvents = mutableListOf<Event.Failed>()
        val toDisconnect = mutableListOf<HttpURLConnection>()
        val jobsToCancel = mutableListOf<Job>()
        val downloadDir = cacheDirRef?.let { File(it, "download") }
        val interrupted = synchronized(jobs) {
            val targetIds = jobs.entries.filter { (id, job) ->
                DownloadServiceCoordinator.shouldInterruptOnServiceStop(_states.value[id]?.phase, job.isActive)
            }.map { it.key }
            for (id in targetIds) {
                val stopped = registry.markServiceStop(id) ?: continue
                val existing = taskMap[id]
                val updated = existing?.let { DownloadServiceCoordinator.toInterruptedRecord(it, downloadDir, errorCode) }
                val progress = updated?.progress ?: _states.value[id]?.progress ?: 0f
                val req = lastRequests[id] ?: existing?.retryRequest()
                if (req != null) lastRequests[id] = req
                _states.update { map ->
                    val st = map[id] ?: State(id, Phase.Failed)
                    map + (id to st.copy(phase = Phase.Failed, progress = progress, message = errorCode, retryable = true))
                }
                if (updated != null) taskMap[id] = updated
                if (req != null) failedEvents += Event.Failed(req.track, errorCode, req.downloadFrom, req.quality)
                // 保留 jobs[id] 占位至旧协程真正结束，同时先标服务停止阻断旧 owner 写进度再取消与断开连接。
                jobsToCancel += stopped.first
                stopped.second?.let { toDisconnect += it }
            }
            if (jobsToCancel.isNotEmpty()) publishTasksLocked(persist = true)
            jobsToCancel.size
        }
        jobsToCancel.forEach { it.cancel() }
        if (toDisconnect.isNotEmpty()) {
            scope.launch(Dispatchers.IO) {
                toDisconnect.forEach { conn -> runCatching { conn.disconnect() } }
            }
        }
        failedEvents.forEach { _events.tryEmit(it) }
        return interrupted
    }

    /** 批量取消所有尚在排队或传输中的下载任务，返回实际取消数量。 */
    fun cancelAllActive(): Int {
        val ids = synchronized(jobs) {
            _states.value.filterValues { it.phase == Phase.Queued || it.phase == Phase.Downloading }.keys.toList()
        }
        return ids.count { cancel(it) }
    }

    fun retry(context: Context, trackId: String): Boolean {
        val req = synchronized(jobs) {
            lastRequests[trackId] ?: taskMap[trackId]?.retryRequest()
        } ?: return false
        return enqueue(context, req.track, req.downloadFrom, req.quality, req.allowCrossFallback, req.targetSourceId)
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
        trackId in lastRequests || taskMap[trackId]?.phase == Phase.Failed || taskMap[trackId]?.phase == Phase.Paused
    }

    fun clearFinished() = synchronized(jobs) {
        _states.update { map ->
            map.filter { (id, st) ->
                id in jobs || (st.phase != Phase.Done && st.phase != Phase.Failed)
            }
        }
        taskMap.entries.removeAll { (id, rec) -> id !in jobs && (rec.phase == Phase.Done || rec.phase == Phase.Failed) }
        val keepKeys = jobs.keys + taskMap.filterValues { it.phase == Phase.Paused }.keys
        lastRequests.keys.retainAll(keepKeys)
        publishTasksLocked(persist = true)
        Unit
    }

    fun clearDone(context: Context): Boolean = synchronized(jobs) {
        if (storeFileRef == null) storeFileRef = DownloadTaskStore.storeFile(context)
        val doneIds = taskMap.values.filter { it.phase == Phase.Done }.mapTo(hashSetOf()) { it.taskId }
        if (doneIds.isEmpty()) return@synchronized false
        doneIds.forEach { taskMap.remove(it) }
        _states.update { it - doneIds }
        publishTasksLocked(persist = true)
        true
    }

    private fun downloadPart(context: Context, track: Track, downloadFrom: Track, quality: Quality = DEFAULT_QUALITY, targetSourceId: String? = null): File =
        downloadPartFile(context, track, downloadFrom, quality, targetSourceId)

    private fun canUseNetwork(context: Context): Boolean = canUseDownloadNetwork(context)
    private fun hasEnoughDiskSpace(dir: File, expectedBytes: Long = -1L): Boolean = hasEnoughDownloadDiskSpace(dir, expectedBytes)
    suspend fun availableDownloads(context: Context, tracks: List<Track>): Set<String> = withContext(Dispatchers.IO) {
        val savedIds = AppPrefs.downloaded(context)
        tracks.filter { it.id in savedIds && DownloadMediaImporter.hasDownload(context, it) }.mapTo(mutableSetOf()) { it.id }
    }
    suspend fun resolveLocalPlayableUri(context: Context, track: Track): String? = DownloadMediaImporter.resolveLocalPlayableUri(context, track)
    internal fun canWriteDownloads(context: Context): Boolean = hasDownloadWritePermission(context)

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
        val owner = coroutine[Job]
        val prepared = File(part.path + ".tagged")
        var currentConn: HttpURLConnection? = null
        try {
            if (track.id in AppPrefs.downloaded(context) && DownloadMediaImporter.hasDownload(context, track)) {
                synchronized(jobs) {
                    coroutine.ensureActive()
                    if (isCurrentJobLocked(track.id, owner)) {
                        markDoneLocked(track.id, AppPrefs.downloadedUri(context, track.id), null, null, null)
                    }
                }
                return@withPermit
            }
            coroutine.ensureActive()
            if (!canWriteDownloads(context)) {
                fail(track, WRITE_REQUIRED, downloadFrom, quality, owner = owner)
                return@withPermit
            }
            if (!hasEnoughDiskSpace(File(context.cacheDir, "download"))) {
                fail(track, DISK_FULL, downloadFrom, quality, owner = owner)
                return@withPermit
            }
            if (!set(track.id, Phase.Downloading, 0f, persist = true, owner = owner)) return@withPermit
            if (isDownloadOfflineBlocked(context)) {
                markPaused(track, OFFLINE_PAUSED, downloadFrom, quality, allowCrossFallback, targetSourceId, owner)
                return@withPermit
            }
            if (!isDownloadWifiAllowed(context)) {
                markPaused(track, WIFI_REQUIRED, downloadFrom, quality, allowCrossFallback, targetSourceId, owner)
                return@withPermit
            }
            val effectiveFrom = resolveEffectiveDownloadFrom(context, track, downloadFrom, targetSourceId)
            if (targetSourceId != null && effectiveFrom == null) {
                fail(track, SOURCE_UNAVAILABLE, downloadFrom, quality, allowCrossFallback, targetSourceId, owner)
                return@withPermit
            }
            val allowCross = allowCrossFallback && targetSourceId == null
            val url = effectiveFrom?.let {
                OnlineMusicSources.downloadUrl(context, it, quality, allowCrossFallback = allowCross)
            }
            if (url == null) {
                val noAuth = !canEnqueueAuthorizedDownload(
                    track, downloadFrom, MusicSourcePrefs.observe(context).value, allowCrossFallback, targetSourceId,
                )
                fail(
                    track, if (noAuth) SOURCE_UNAVAILABLE else LINK_UNAVAILABLE,
                    effectiveFrom ?: downloadFrom, quality, allowCrossFallback, targetSourceId, owner,
                )
                return@withPermit
            }
            part.parentFile?.mkdirs()
            logInfo("download start track=${track.id} from=${effectiveFrom.id} requested=$quality part=${part.name}")
            val trackConnection: (HttpURLConnection?) -> Unit = { conn ->
                // 检查任务有效性、移除旧连接与登记新连接在同一锁内原子完成；失权时立即断连并取消自身防漏进 responseCode。
                val orphan = synchronized(jobs) {
                    val prev = currentConn
                    currentConn = conn
                    registry.updateConnection(track.id, owner, prev, conn)
                }
                if (orphan != null) {
                    runCatching { orphan.disconnect() }
                    owner?.cancel()
                }
            }
            val transfer = fetchDownloadWithSingleRefresh(
                context = context,
                initialUrl = url,
                effectiveFrom = effectiveFrom,
                part = part,
                quality = quality,
                allowCross = allowCross,
                userAgent = DOWNLOAD_USER_AGENT,
                onProgress = { progress ->
                    coroutine.ensureActive()
                    set(track.id, Phase.Downloading, progress, persist = false, owner = owner)
                },
                onConnectionOpened = trackConnection,
            )
            val lengthMismatch = transfer.contentLength > 0L && part.length() != transfer.contentLength
            if (!transfer.ok || lengthMismatch) {
                coroutine.ensureActive()
                updateRecordBytes(track.id, transfer.writtenBytes, transfer.contentLength, transfer.etag, owner)
                val offlineOk = !isDownloadOfflineBlocked(context)
                val wifiOk = isDownloadWifiAllowed(context)
                val errCode = DownloadServiceCoordinator.mapTransferError(transfer, lengthMismatch, wifiOk, offlineOk)
                if (errCode == OFFLINE_PAUSED || errCode == WIFI_REQUIRED) {
                    markPaused(track, errCode, effectiveFrom ?: downloadFrom, quality, allowCrossFallback, targetSourceId, owner)
                } else {
                    fail(track, errCode, effectiveFrom ?: downloadFrom, quality, allowCrossFallback, targetSourceId, owner)
                }
                return@withPermit
            }
            updateRecordBytes(track.id, transfer.writtenBytes, transfer.contentLength, transfer.etag, owner)

            synchronized(jobs) {
                coroutine.ensureActive()
                if (!isCurrentJobLocked(track.id, owner)) return@withPermit
                set(track.id, Phase.Tagging, 1f, persist = true, owner = owner)
            }
            val verified = AudioContainerProbe.verify(part, track.durationMs)
            if (verified == null) {
                DownloadTransfer.discard(part)
                fail(track, INVALID_AUDIO, effectiveFrom ?: downloadFrom, quality, owner = owner)
                return@withPermit
            }
            if (!hasEnoughDiskSpace(File(context.cacheDir, "download"), part.length())) {
                fail(track, DISK_FULL, effectiveFrom ?: downloadFrom, quality, owner = owner)
                return@withPermit
            }
            val container = verified.container
            val durationMs = verified.durationMs
            val actualBitrateBps = verified.bitrateBps
            val actualBitrateKbps = actualBitrateBps?.let { (it + 500) / 1000 }
            val actualQuality = AudioContainerProbe.resolveActualQuality(container, actualBitrateBps)
            val album = track.album.ifBlank { "未知专辑" }
            val sourceFile: File = prepareTaggedAudioFile(context, part, prepared, track, album, durationMs, container)

            if (!set(track.id, Phase.Importing, 1f, persist = false, owner = owner)) return@withPermit
            val imported = DownloadMediaImporter.importToMediaStore(context, sourceFile, track, album, durationMs, container)
            if (imported == null) {
                fail(track, IMPORT_FAILED, effectiveFrom ?: downloadFrom, quality, owner = owner)
                return@withPermit
            }
            val (uri, localTrack) = imported
            LocalLibrary.recordInserted(localTrack)
            AppPrefs.markDownloaded(context, track.id, uri.toString())
            DownloadTransfer.discard(part)
            val committed = synchronized(jobs) {
                if (!isCurrentJobLocked(track.id, owner)) return@synchronized false
                lastRequests.remove(track.id)
                markDoneLocked(track.id, uri.toString(), container, actualBitrateKbps, actualQuality)
                true
            }
            if (committed) _events.tryEmit(Event.Done(track, importedTrack = localTrack))
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            fail(track, if (!canWriteDownloads(context)) WRITE_REQUIRED else IMPORT_FAILED, downloadFrom, quality, owner = owner)
        } catch (e: IOException) {
            when (e.message) {
                OFFLINE_PAUSED -> markPaused(track, OFFLINE_PAUSED, downloadFrom, quality, allowCrossFallback, targetSourceId, owner)
                WIFI_REQUIRED -> markPaused(track, WIFI_REQUIRED, downloadFrom, quality, allowCrossFallback, targetSourceId, owner)
                else -> fail(track, NETWORK_FAILED, downloadFrom, quality, owner = owner)
            }
        } catch (_: Exception) {
            fail(track, NETWORK_FAILED, downloadFrom, quality, owner = owner)
        } finally {
            currentConn?.let { conn -> synchronized(jobs) { registry.removeConnection(track.id, conn) } }
            prepared.delete()
        }
    }

    internal fun mapTransferError(transfer: DownloadTransfer.TransferResult, lengthMismatch: Boolean, networkAllowed: Boolean): String =
        DownloadServiceCoordinator.mapTransferError(transfer, lengthMismatch, networkAllowed)

    internal suspend fun resolveDownloadUrl(
        track: Track, quality: Quality = DEFAULT_QUALITY, kuwoPrimary: suspend () -> String? = { null }, provider: MusicLinkProvider = YinyueSource,
    ): String? = OnlineMusicSources.resolveDownloadUrl(track, quality, kuwoPrimary = kuwoPrimary, fallback = provider)

    internal suspend fun inspectFile(context: Context, track: Track, quality: Quality = DEFAULT_QUALITY): FileDetails? =
        inspectRemoteDownloadFile(context, track, quality, DOWNLOAD_USER_AGENT)

    private fun logInfo(msg: String) { runCatching { Log.i(TAG, msg) }.onFailure { System.err.println("$TAG: $msg") } }
    internal fun fileName(track: Track, container: AudioContainer = AudioContainer.MP3): String = taggedFileName(track, container)
    private fun isCurrentJobLocked(id: String, owner: Job?): Boolean = registry.canOwnerMutate(id, owner)

    private fun set(id: String, phase: Phase, progress: Float, persist: Boolean, owner: Job? = null): Boolean = synchronized(jobs) {
        // 超时中止或重试替换后，旧任务的晚到进度不得覆写新任务或已终态的失败记录。
        if (!isCurrentJobLocked(id, owner)) return@synchronized false
        _states.update { map ->
            val st = map[id] ?: State(id, phase, progress)
            map + (id to st.copy(phase = phase, progress = progress, message = null, retryable = false))
        }
        taskMap[id]?.let { rec ->
            taskMap[id] = rec.copy(phase = phase, progress = progress, errorCode = null, updatedAtMs = System.currentTimeMillis())
            publishTasksLocked(persist = persist)
        }
        true
    }

    private fun updateRecordBytes(id: String, written: Long, total: Long, etag: String?, owner: Job? = null) {
        synchronized(jobs) {
            if (!isCurrentJobLocked(id, owner)) return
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
        id: String, uri: String?, container: AudioContainer?, actualBitrateKbps: Int?, actualQuality: Quality?,
    ) {
        val nextState = State(id, Phase.Done, 1f, uri = uri, actualBitrateKbps = actualBitrateKbps, actualQuality = actualQuality, container = container)
        _states.update { it + (id to nextState) }
        taskMap[id]?.let { rec ->
            taskMap[id] = rec.copy(
                phase = Phase.Done, progress = 1f, targetUri = uri ?: rec.targetUri,
                container = container ?: rec.container, actualBitrateKbps = actualBitrateKbps ?: rec.actualBitrateKbps,
                actualQuality = actualQuality ?: rec.actualQuality, errorCode = null, partFileName = null,
                updatedAtMs = System.currentTimeMillis(),
            )
            publishTasksLocked(persist = true)
        }
    }

    private fun markPaused(
        track: Track,
        reasonCode: String,
        downloadFrom: Track,
        quality: Quality,
        allowCrossFallback: Boolean,
        targetSourceId: String?,
        owner: Job?,
    ) {
        val downloadDir = cacheDirRef?.let { File(it, "download") }
        synchronized(jobs) {
            if (!isCurrentJobLocked(track.id, owner) || jobs[track.id]?.isCancelled == true) return
            val existing = taskMap[track.id]
            val request = retryAfterFailure(
                lastRequests[track.id], existing, PendingRequest(track, downloadFrom, quality, allowCrossFallback, targetSourceId),
            )
            lastRequests[track.id] = request
            val updated = existing?.let { DownloadServiceCoordinator.toPausedRecord(it, downloadDir, reasonCode) }
                ?: DownloadTaskRecord(
                    taskId = track.id, track = track, downloadFrom = downloadFrom, quality = quality,
                    phase = Phase.Paused, errorCode = reasonCode,
                    allowCrossFallback = request.allowCrossFallback, targetSourceId = request.targetSourceId,
                )
            _states.update { map ->
                val st = map[track.id] ?: State(track.id, Phase.Paused)
                map + (track.id to st.copy(phase = Phase.Paused, progress = updated.progress, message = reasonCode, retryable = true))
            }
            taskMap[track.id] = updated
            publishTasksLocked(persist = true)
        }
    }

    internal fun fail(
        track: Track,
        message: String,
        downloadFrom: Track = track,
        quality: Quality = DEFAULT_QUALITY,
        allowCrossFallback: Boolean = false,
        targetSourceId: String? = null,
        owner: Job? = null,
    ) {
        val committed = synchronized(jobs) {
            if (!isCurrentJobLocked(track.id, owner) || jobs[track.id]?.isCancelled == true) return@synchronized false
            val existing = taskMap[track.id]
            val request = retryAfterFailure(
                lastRequests[track.id], existing, PendingRequest(track, downloadFrom, quality, allowCrossFallback, targetSourceId),
            )
            lastRequests[track.id] = request
            _states.update { map ->
                val st = map[track.id] ?: State(track.id, Phase.Failed)
                map + (track.id to st.copy(phase = Phase.Failed, message = message, retryable = true))
            }
            taskMap[track.id] = (existing ?: DownloadTaskRecord(
                taskId = track.id, track = track, downloadFrom = downloadFrom, quality = quality,
                phase = Phase.Failed, allowCrossFallback = request.allowCrossFallback, targetSourceId = request.targetSourceId,
            )).copy(
                phase = Phase.Failed, errorCode = message,
                allowCrossFallback = request.allowCrossFallback, targetSourceId = request.targetSourceId,
                updatedAtMs = System.currentTimeMillis(),
            )
            publishTasksLocked(persist = true)
            true
        }
        if (committed) _events.tryEmit(Event.Failed(track, message, downloadFrom, quality))
    }

    private fun publishTasksLocked(persist: Boolean) {
        val ordered = taskMap.values.sortedWith(
            compareBy<DownloadTaskRecord>(
                { when { it.isActive -> 0; it.phase == Phase.Paused -> 1; it.phase == Phase.Failed -> 2; else -> 3 } },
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
    const val OFFLINE_PAUSED = "OFFLINE_PAUSED"
    const val USER_PAUSED = "USER_PAUSED"
    const val SOURCE_UNAVAILABLE = "SOURCE_UNAVAILABLE"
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
