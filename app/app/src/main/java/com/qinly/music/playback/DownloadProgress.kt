package com.qinly.music.playback

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.qinly.music.MainActivity
import com.qinly.music.R
import com.qinly.music.i18n.ExtraStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal object DownloadProgress {
    private const val CHANNEL = "track_downloads"
    internal const val NOTIFICATION_ID = 17
    private var observer: Job? = null
    private var channelTitle: String? = null

    fun ensureChannel(context: Context): String {
        val manager = context.getSystemService(NotificationManager::class.java)
        val title = ExtraStrings.forContext(context).downloads
        if (Build.VERSION.SDK_INT >= 26 && channelTitle != title) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW))
            channelTitle = title
        }
        return title
    }

    /** 构建下载聚合进度通知：点击直达下载管理页，未知总长时显示不确定进度条。 */
    fun buildNotification(context: Context, count: Int, percentage: Int): Notification {
        val strings = ExtraStrings.forContext(context)
        val title = ensureChannel(context)
        val openDownloads = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(DownloadService.EXTRA_OPEN_DOWNLOADS, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_download_notification)
            .setContentTitle(title)
            .setContentText(strings.activeDownloads(count))
            .setContentIntent(openDownloads)
            .setProgress(100, percentage.coerceIn(0, 99), percentage <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    /** 兼容降级路径：若系统禁止前台服务拉起，仍保持轻量通知更新；前台服务正常时由服务托管通知。 */
    fun show(context: Context, scope: CoroutineScope, states: StateFlow<Map<String, Downloader.State>>) {
        DownloadService.ensureStarted(context)
        if (observer?.isActive == true) return
        observer = scope.launch {
            val manager = context.getSystemService(NotificationManager::class.java)
            states.map { downloads ->
                val active = downloads.values.filter { it.phase != Downloader.Phase.Done && it.phase != Downloader.Phase.Failed }
                val percentage = if (active.isEmpty()) 0 else (active.map { it.progress }.average() * 100).toInt()
                active.size to percentage.coerceIn(0, 99)
            }.distinctUntilChanged().collect { (count, percentage) ->
                try {
                    if (count == 0) manager.cancel(NOTIFICATION_ID)
                    else publishFallback(context, manager, count, percentage)
                } catch (_: SecurityException) {
                    channelTitle = null
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun publishFallback(context: Context, manager: NotificationManager, count: Int, percentage: Int) {
        if (!manager.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        manager.notify(NOTIFICATION_ID, buildNotification(context, count, percentage))
    }
}
