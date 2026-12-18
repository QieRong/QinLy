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
 * - 仅在存在活跃下载任务时拉起前台保活并展示聚合进度通知（点击直达下载管理页）；
 * - 不复用媒体播放前台服务；所有下载结束或取消后立即停止自身释放系统配额；
 * - Android 14+/16 遇到后台拉起或配额受限时安全降级，绝不引发崩溃。
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val snapshot = activeSummary(Downloader.states.value)
        if (snapshot.first <= 0) {
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }
        promoteForeground(snapshot.first, snapshot.second)
        observeDownloads()
        return START_NOT_STICKY
    }

    private fun observeDownloads() {
        if (observer?.isActive == true) return
        observer = scope.launch {
            Downloader.states
                .map(::activeSummary)
                .distinctUntilChanged()
                .collect { (count, percent) ->
                    if (count <= 0) {
                        stopForegroundAndSelf()
                    } else {
                        promoteForeground(count, percent)
                    }
                }
        }
    }

    private fun promoteForeground(count: Int, percent: Int) {
        try {
            val notification = DownloadProgress.buildNotification(this, count, percent)
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(this, DownloadProgress.NOTIFICATION_ID, notification, serviceType)
        } catch (e: Exception) {
            Log.w(TAG, "startForeground fallback: ${e.javaClass.simpleName}: ${e.message}")
            stopSelf()
        }
    }

    private fun stopForegroundAndSelf() {
        observer?.cancel()
        observer = null
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15/16 dataSync 前台服务达到系统时长配额时安全退出前台，任务进度已落盘可随时续传。
        Log.w(TAG, "dataSync foreground timeout reached, stopping cleanly")
        stopForegroundAndSelf()
    }

    override fun onDestroy() {
        observer?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "DownloadService"
        const val EXTRA_OPEN_DOWNLOADS = "com.qinly.music.extra.OPEN_DOWNLOADS"

        private fun activeSummary(downloads: Map<String, Downloader.State>): Pair<Int, Int> {
            val active = downloads.values.filter {
                it.phase != Downloader.Phase.Done && it.phase != Downloader.Phase.Failed
            }
            val percent = if (active.isEmpty()) 0 else (active.map { it.progress }.average() * 100).toInt().coerceIn(0, 99)
            return active.size to percent
        }

        fun ensureStarted(context: Context) {
            val app = context.applicationContext
            val intent = Intent(app, DownloadService::class.java)
            runCatching { ContextCompat.startForegroundService(app, intent) }.onFailure { e ->
                Log.w(TAG, "ensureStarted skipped: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }
}
