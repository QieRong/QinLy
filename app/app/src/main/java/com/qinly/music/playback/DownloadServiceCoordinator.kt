package com.qinly.music.playback

import kotlinx.coroutines.Job
import java.io.File
import java.net.HttpURLConnection

/**
 * 下载前台服务状态协调器（纯 Kotlin，无 Android 依赖，供 [DownloadService] 与纯 JVM 单测共用）。
 *
 * 集中收敛以下并发与系统生命周期边界：
 * 1. 凡已触发 `startForegroundService`，`onStartCommand` 一律先升前台，再按快照决定继续观察或立即收尾；
 * 2. 按最新 `startId` 门控旧观察者回调，避免旧任务清空的晚到回调误停新入队任务；
 * 3. 升前台失败或 Android 15+ `dataSync` 超时时立即阻断观察者、发出中止信号并由服务快速退场。
 */
internal class DownloadServiceCoordinator {

    data class Snapshot(val activeCount: Int, val percent: Int)

    sealed interface NotificationSpec {
        /** 无活跃任务时的瞬时合规通知，绝不展示虚假任务数或假进度。 */
        data object IdleCleanup : NotificationSpec
        data class Active(val count: Int, val percent: Int) : NotificationSpec
    }

    sealed interface StartPlan {
        val startId: Int
        val notification: NotificationSpec

        data class PromoteAndObserve(
            override val startId: Int,
            override val notification: NotificationSpec.Active,
        ) : StartPlan

        data class PromoteThenStop(
            override val startId: Int,
            override val notification: NotificationSpec.IdleCleanup = NotificationSpec.IdleCleanup,
        ) : StartPlan

        data class PromoteThenAbortTimeout(
            override val startId: Int,
            override val notification: NotificationSpec.IdleCleanup = NotificationSpec.IdleCleanup,
        ) : StartPlan
    }

    sealed interface ObserveAction {
        data object Ignore : ObserveAction
        data class Update(val count: Int, val percent: Int) : ObserveAction
        data class Stop(val startId: Int) : ObserveAction
    }

    sealed interface TimeoutAction {
        data object Ignore : TimeoutAction
        data class AbortAndStop(val startId: Int) : TimeoutAction
    }

    var latestStartId: Int = 0
        private set
    var foregroundPromoted: Boolean = false
        private set
    var observing: Boolean = false
        private set
    var timedOut: Boolean = false
        private set

    /** 记录本次 `onStartCommand` 并返回先升前台后的执行计划。并发重入时仅推进更大的 startId。 */
    fun onStartCommand(startId: Int, snapshot: Snapshot): StartPlan {
        if (startId > latestStartId) latestStartId = startId
        val targetId = latestStartId
        if (timedOut) {
            return StartPlan.PromoteThenAbortTimeout(targetId)
        }
        return if (snapshot.activeCount <= 0) {
            StartPlan.PromoteThenStop(targetId)
        } else {
            StartPlan.PromoteAndObserve(
                startId = targetId,
                notification = NotificationSpec.Active(snapshot.activeCount, snapshot.percent.coerceIn(0, 99)),
            )
        }
    }

    /** 确认前台通知已成功提交；仅在继续观察分支允许挂载唯一观察者。 */
    fun onPromotionSucceeded(startId: Int, shouldObserve: Boolean): Boolean {
        if (startId < latestStartId) return false
        foregroundPromoted = true
        if (shouldObserve && !timedOut) {
            observing = true
            return true
        }
        observing = false
        return false
    }

    /** 升前台失败时必须立即停止本次流程并拒绝后续观察者启动。 */
    fun onPromotionFailed(startId: Int): Int {
        foregroundPromoted = false
        observing = false
        return maxOf(startId, latestStartId)
    }

    /** 处理下载状态流变化；旧观察者快照不得在已有更新 startId 时误停新任务。 */
    fun onActiveSnapshot(observedStartId: Int, snapshot: Snapshot): ObserveAction {
        if (!observing || !foregroundPromoted || timedOut) return ObserveAction.Ignore
        if (observedStartId < latestStartId) return ObserveAction.Ignore
        return if (snapshot.activeCount <= 0) {
            observing = false
            ObserveAction.Stop(latestStartId)
        } else {
            ObserveAction.Update(snapshot.activeCount, snapshot.percent.coerceIn(0, 99))
        }
    }

    /** Android 15+ dataSync 超时回调：立即标记阻断新工作并返回停服目标 startId。 */
    fun onTimeout(startId: Int): TimeoutAction {
        if (startId > latestStartId) latestStartId = startId
        val targetId = latestStartId
        if (timedOut && !foregroundPromoted && !observing) return TimeoutAction.Ignore
        timedOut = true
        observing = false
        foregroundPromoted = false
        return TimeoutAction.AbortAndStop(targetId)
    }

    /** 记录 `stopSelfResult(startId)` 结果；仅在服务真正停止后复位状态，防误清已排入的新 startId。 */
    fun onStopResult(startId: Int, stopped: Boolean) {
        if (stopped && startId >= latestStartId) {
            foregroundPromoted = false
            observing = false
            timedOut = false
        }
    }

    companion object {
        private const val HIGH_BITRATE_THRESHOLD_BPS = 256_000
        private const val LOSSLESS_BITRATE_THRESHOLD_BPS = 500_000
        private const val STANDARD_BITRATE_THRESHOLD_BPS = 96_000

        fun actualQualityFromBitrate(bitrateBps: Int?): Quality? {
            if (bitrateBps == null || bitrateBps <= 0) return null
            return when {
                bitrateBps >= LOSSLESS_BITRATE_THRESHOLD_BPS -> Quality.LOSSLESS
                bitrateBps >= HIGH_BITRATE_THRESHOLD_BPS -> Quality.HIGH
                bitrateBps >= STANDARD_BITRATE_THRESHOLD_BPS -> Quality.NORMAL
                else -> Quality.LOW
            }
        }

        /** 仅在用户主动取消且非服务停止/政策暂停、且命中当前任务时丢弃断点分片。 */
        fun shouldDiscardPartOnCancellation(
            isCurrentJob: Boolean,
            userCancelled: Boolean,
            serviceStopped: Boolean = false,
            policyPaused: Boolean = false,
        ): Boolean = isCurrentJob && userCancelled && !serviceStopped && !policyPaused

        /** 校验当前协程是否仍有权写任务进度/终态；取消、服务停止或政策暂停后立即失权，绝不覆写终态。 */
        fun canOwnerMutateTask(
            jobMatches: Boolean,
            jobCancelled: Boolean,
            serviceStopped: Boolean,
            userCancelled: Boolean,
            policyPaused: Boolean = false,
        ): Boolean = jobMatches && !jobCancelled && !serviceStopped && !userCancelled && !policyPaused

        /** 判断任务是否需要按服务停止中断（仅中断尚未进入写标签/入库阶段的排队与传输任务）。 */
        fun shouldInterruptOnServiceStop(phase: Downloader.Phase?, jobActive: Boolean): Boolean =
            jobActive && (phase == Downloader.Phase.Queued || phase == Downloader.Phase.Downloading)

        fun summarize(downloads: Map<String, Downloader.State>): Snapshot {
            val active = downloads.values.filter {
                it.phase != Downloader.Phase.Done &&
                    it.phase != Downloader.Phase.Failed &&
                    it.phase != Downloader.Phase.Paused
            }
            val percent = if (active.isEmpty()) 0 else (active.map { it.progress }.average() * 100).toInt().coerceIn(0, 99)
            return Snapshot(active.size, percent)
        }

        /** 清理不受未完成任务保护的过期 `.part` 及伴随临时文件（从 Downloader 局部提取保持单文件 ≤ 800 行）。 */
        fun cleanupStaleParts(
            cacheDir: File,
            nowMs: Long,
            maxAgeMs: Long,
            protectedPartNames: Set<String>,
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
                if (nowMs - file.lastModified() < maxAgeMs) continue
                if (name.endsWith(".part")) {
                    DownloadTransfer.discard(file)
                    if (!file.exists()) removed += 1
                } else if (file.exists() && file.delete()) {
                    removed += 1
                }
            }
            return removed
        }

        /** 将传输失败映射为既有六语错误码（优先区分离线政策暂停与仅 Wi-Fi 策略暂停）。 */
        fun mapTransferError(
            transfer: DownloadTransfer.TransferResult,
            lengthMismatch: Boolean,
            networkAllowed: Boolean,
            offlineAllowed: Boolean = true,
        ): String = when {
            !offlineAllowed || transfer.failure == TransferFailure.OfflinePaused -> Downloader.OFFLINE_PAUSED
            !networkAllowed || transfer.failure == TransferFailure.WifiRequired -> Downloader.WIFI_REQUIRED
            transfer.failure == TransferFailure.TooLarge -> Downloader.FILE_TOO_LARGE
            transfer.failure == TransferFailure.Timeout -> Downloader.DOWNLOAD_TIMEOUT
            transfer.failure == TransferFailure.InvalidRedirect -> Downloader.REDIRECT_BLOCKED
            transfer.failure == TransferFailure.HttpError && transfer.httpStatus != null ->
                "${Downloader.HTTP_ERROR_PREFIX}${transfer.httpStatus}"
            lengthMismatch || transfer.failure == TransferFailure.LengthMismatch -> Downloader.LENGTH_MISMATCH
            else -> Downloader.NETWORK_FAILED
        }

        /** 政策暂停（离线/仅 Wi-Fi）或手动暂停时，构造保留有效断点分片与进度的 Paused 记录（绝不丢弃 `.part`）。 */
        fun toPausedRecord(
            existing: DownloadTaskRecord,
            downloadDir: File?,
            reasonCode: String,
            nowMs: Long = System.currentTimeMillis(),
        ): DownloadTaskRecord = toInterruptedRecord(existing, downloadDir, reasonCode, nowMs).copy(
            phase = Downloader.Phase.Paused,
            errorCode = reasonCode,
        )

        /** 服务超时或升前台失败中止时，构造保留可靠断点分片与进度的可重试记录（绝不丢弃 `.part`）。 */
        fun toInterruptedRecord(
            existing: DownloadTaskRecord,
            downloadDir: File?,
            errorCode: String,
            nowMs: Long = System.currentTimeMillis(),
        ): DownloadTaskRecord {
            val partFile = if (downloadDir != null && !existing.partFileName.isNullOrBlank()) {
                File(downloadDir, existing.partFileName)
            } else null
            val actualWritten = partFile?.takeIf(File::isFile)?.length() ?: existing.writtenBytes
            val savedEtag = partFile?.let(DownloadTransfer::readSavedEtag) ?: existing.etag
            val progress = if (existing.totalBytes > 0L && actualWritten > 0L) {
                (actualWritten.toFloat() / existing.totalBytes.toFloat()).coerceIn(0f, 0.99f)
            } else existing.progress
            return existing.copy(
                phase = Downloader.Phase.Failed,
                progress = progress,
                writtenBytes = actualWritten,
                etag = savedEtag,
                errorCode = errorCode,
                updatedAtMs = nowMs,
            )
        }
    }
}

/**
 * 下载活跃任务占位与连接注册表（由 [Downloader] 独占持有并在统一锁下维护，可直接纯 JVM 测并发竞争）。
 *
 * 并发不变式：
 * 1. `jobs[id]` 作为该曲目 `.part` 文件排他占位，服务超时/升前台失败时不提前移除，直到旧 `Job` 真正结束才释放；
 * 2. 连接登记与 `canOwnerMutate` 在同一把锁下原子执行，取消发生在建连窗口内时直接返回待断开连接，杜绝泄漏；
 * 3. 旧任务退场期间收到的重试请求暂存于 `deferredRetries`，待旧任务彻底释放文件后再异步接续，绝不在主线程 `join`。
 */
internal class DownloadActiveRegistry<R> {

    data class CompletionResult<R>(
        val isCurrentJob: Boolean,
        val discardPart: Boolean,
        val serviceStopped: Boolean,
        val policyPaused: Boolean,
        val deferredRetry: R?,
    )

    val jobs = mutableMapOf<String, Job>()
    private val userCancelledIds = mutableSetOf<String>()
    private val serviceStoppedIds = mutableSetOf<String>()
    private val policyPausedIds = mutableSetOf<String>()
    private val activeConnections = mutableMapOf<String, HttpURLConnection>()
    private val deferredRetries = mutableMapOf<String, R>()

    fun isOccupied(id: String): Boolean = id in jobs

    fun isServiceStopping(id: String): Boolean = id in jobs && (id in serviceStoppedIds || id in policyPausedIds)

    fun canOwnerMutate(id: String, owner: Job?): Boolean {
        if (owner == null) return true
        return DownloadServiceCoordinator.canOwnerMutateTask(
            jobMatches = jobs[id] === owner,
            jobCancelled = owner.isCancelled,
            serviceStopped = id in serviceStoppedIds,
            userCancelled = id in userCancelledIds,
            policyPaused = id in policyPausedIds,
        )
    }

    fun registerJob(id: String, job: Job) {
        userCancelledIds.remove(id)
        serviceStoppedIds.remove(id)
        policyPausedIds.remove(id)
        deferredRetries.remove(id)
        jobs[id] = job
    }

    /** 仅在旧任务因服务停止退场中挂起一次重试，待 `onJobFinished` 释放 `.part` 占位后立即执行。 */
    fun scheduleDeferredRetryIfStopping(id: String, payload: R): Boolean {
        if (!isServiceStopping(id)) return false
        deferredRetries[id] = payload
        return true
    }

    /** 在同一把锁下校验权限并更新连接；若任务已取消则返回该连接交由锁外立即断开。 */
    fun updateConnection(
        id: String,
        owner: Job?,
        previous: HttpURLConnection?,
        next: HttpURLConnection?,
    ): HttpURLConnection? {
        if (previous != null && activeConnections[id] === previous) {
            activeConnections.remove(id)
        }
        if (next == null) return null
        return if (canOwnerMutate(id, owner)) {
            activeConnections[id] = next
            null
        } else {
            next
        }
    }

    fun removeConnection(id: String, conn: HttpURLConnection) {
        if (activeConnections[id] === conn) activeConnections.remove(id)
    }

    fun markUserCancel(id: String): Pair<Job, HttpURLConnection?>? {
        val job = jobs[id] ?: return null
        if (!job.isActive || id in serviceStoppedIds || id in policyPausedIds) return null
        userCancelledIds.add(id)
        deferredRetries.remove(id)
        return job to activeConnections.remove(id)
    }

    /** 标记服务停止并取出活跃连接，保留 `jobs[id]` 占位直至旧 `Job` 真正结束。 */
    fun markServiceStop(id: String): Pair<Job, HttpURLConnection?>? {
        val job = jobs[id] ?: return null
        if (!job.isActive || id in serviceStoppedIds || id in policyPausedIds) return null
        userCancelledIds.remove(id)
        serviceStoppedIds.add(id)
        return job to activeConnections.remove(id)
    }

    /** 标记政策暂停或用户暂停并取出活跃连接，保留 `jobs[id]` 占位直至旧 `Job` 关闭 `.part` 退出。 */
    fun markPolicyPause(id: String): Pair<Job, HttpURLConnection?>? {
        val job = jobs[id] ?: return null
        if (!job.isActive || id in serviceStoppedIds || id in policyPausedIds) return null
        userCancelledIds.remove(id)
        policyPausedIds.add(id)
        deferredRetries.remove(id)
        return job to activeConnections.remove(id)
    }

    fun onJobFinished(id: String, job: Job, cancelled: Boolean): CompletionResult<R> {
        val isCurrent = jobs[id] === job
        if (!isCurrent) return CompletionResult(false, false, false, false, null)
        val userCancelled = userCancelledIds.remove(id)
        val serviceStopped = serviceStoppedIds.remove(id)
        val policyPaused = policyPausedIds.remove(id)
        activeConnections.remove(id)
        jobs.remove(id)
        val discardPart = cancelled &&
            DownloadServiceCoordinator.shouldDiscardPartOnCancellation(true, userCancelled, serviceStopped, policyPaused)
        val retryPayload = if (!discardPart) deferredRetries.remove(id) else {
            deferredRetries.remove(id)
            null
        }
        return CompletionResult(true, discardPart, serviceStopped, policyPaused, retryPayload)
    }
}
