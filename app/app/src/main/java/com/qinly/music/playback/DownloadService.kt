package com.qinly.music.playback

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 独立下载前台保活服务（foregroundServiceType = dataSync）：
 * - 作为通知 ID 17 的唯一写入者；凡经 `startForegroundService` 启动一律先提交合规前台通知再判空；
 * - 按 `startId` 隔离旧观察者回调，避免瞬时失败或旧任务完成误停新入队任务；
 * - Android 15+ `dataSync` 配额超时或升前台失败时，立即中止活跃传输并保留可靠断点分片、清理通知并快速退场。
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val coordinator = DownloadServiceCoordinator()
    private var observer: Job? = null
    private var observerStartId: Int = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 先在主线程同步生成升前台计划并立即提交 dataSync 通知，防止空快照或瞬时失败触发系统超时崩溃。
        val plan = coordinator.onStartCommand(startId, DownloadServiceCoordinator.summarize(Downloader.states.value))
        if (!promoteForeground(plan.notification)) {
            val stopId = coordinator.onPromotionFailed(startId)
            cancelObserver()
            Downloader.onForegroundServiceUnavailable()
            DownloadProgress.cancelNotification(this)
            val stopped = stopSelfResult(stopId)
            coordinator.onStopResult(stopId, stopped)
            return START_NOT_STICKY
        }
        when (plan) {
            is DownloadServiceCoordinator.StartPlan.PromoteAndObserve -> {
                if (coordinator.onPromotionSucceeded(plan.startId, shouldObserve = true)) {
                    observeDownloads(plan.startId)
                }
            }
            is DownloadServiceCoordinator.StartPlan.PromoteThenStop -> {
                coordinator.onPromotionSucceeded(plan.startId, shouldObserve = false)
                stopForegroundAndSelf(plan.startId)
            }
            is DownloadServiceCoordinator.StartPlan.PromoteThenAbortTimeout -> {
                coordinator.onPromotionSucceeded(plan.startId, shouldObserve = false)
                Downloader.onForegroundServiceTimeout()
                stopForegroundAndSelf(plan.startId)
            }
        }
        return START_NOT_STICKY
    }

    private fun observeDownloads(observedStartId: Int) {
        // 每个新 startId 取消旧观察者并固化启动代次，确保旧快照绝不会误停新入队任务。
        if (observer?.isActive == true && observerStartId == observedStartId) return
        cancelObserver()
        observerStartId = observedStartId
        observer = scope.launch {
            Downloader.states
                .map(DownloadServiceCoordinator::summarize)
                .distinctUntilChanged()
                .collect { snapshot ->
                    when (val action = coordinator.onActiveSnapshot(observedStartId, snapshot)) {
                        DownloadServiceCoordinator.ObserveAction.Ignore -> Unit
                        is DownloadServiceCoordinator.ObserveAction.Update -> {
                            // 服务已成功升前台后仅用 NotificationManager.notify 刷新进度，避免后台反复 startForeground 触发系统限制。
                            DownloadProgress.updateActiveNotification(this@DownloadService, action.count, action.percent)
                        }
                        is DownloadServiceCoordinator.ObserveAction.Stop -> {
                            stopForegroundAndSelf(action.startId)
                        }
                    }
                }
        }
    }

    private fun cancelObserver() {
        observer?.cancel()
        observer = null
        observerStartId = 0
    }

    private fun promoteForeground(spec: DownloadServiceCoordinator.NotificationSpec): Boolean {
        return try {
            val notification = when (spec) {
                DownloadServiceCoordinator.NotificationSpec.IdleCleanup ->
                    DownloadProgress.buildIdleCleanupNotification(this)
                is DownloadServiceCoordinator.NotificationSpec.Active ->
                    DownloadProgress.buildNotification(this, spec.count, spec.percent)
            }
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(this, DownloadProgress.NOTIFICATION_ID, notification, serviceType)
            true
        } catch (e: Exception) {
            Log.w(TAG, "startForeground failed: ${e.javaClass.simpleName}: ${e.message}")
            false
        }
    }

    private fun stopForegroundAndSelf(targetStartId: Int) {
        cancelObserver()
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        DownloadProgress.cancelNotification(this)
        val stopped = stopSelfResult(targetStartId)
        coordinator.onStopResult(targetStartId, stopped)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15/16 dataSync 前台服务达到系统时长配额时立即中止传输、保留断点并快速退场，绝不阻塞主线程。
        Log.w(TAG, "dataSync foreground timeout reached, aborting active transfers and stopping cleanly")
        when (val action = coordinator.onTimeout(startId)) {
            DownloadServiceCoordinator.TimeoutAction.Ignore -> Unit
            is DownloadServiceCoordinator.TimeoutAction.AbortAndStop -> {
                Downloader.onForegroundServiceTimeout()
                stopForegroundAndSelf(action.startId)
            }
        }
    }

    override fun onDestroy() {
        cancelObserver()
        scope.cancel()
        DownloadProgress.cancelNotification(this)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "DownloadService"
        const val EXTRA_OPEN_DOWNLOADS = "com.qinly.music.extra.OPEN_DOWNLOADS"

        fun ensureStarted(context: Context): Boolean {
            val app = context.applicationContext
            val intent = Intent(app, DownloadService::class.java)
            return try {
                ContextCompat.startForegroundService(app, intent)
                true
            } catch (e: Exception) {
                Log.w(TAG, "ensureStarted rejected: ${e.javaClass.simpleName}: ${e.message}")
                false
            }
        }
    }
}
