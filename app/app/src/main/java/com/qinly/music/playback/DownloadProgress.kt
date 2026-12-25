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

/**
 * 下载进度通知构造与清理工具。
 * 通知 ID 17 统一由 [DownloadService] 作为唯一写入者管理，杜绝多观察者并发双写或残留。
 */
internal object DownloadProgress {
    private const val CHANNEL = "track_downloads"
    internal const val NOTIFICATION_ID = 17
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

    private fun openDownloadsPendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        NOTIFICATION_ID,
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(DownloadService.EXTRA_OPEN_DOWNLOADS, true),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** 构建下载聚合进度通知：点击直达下载管理页，未知总长时显示不确定进度条。 */
    fun buildNotification(context: Context, count: Int, percentage: Int): Notification {
        val strings = ExtraStrings.forContext(context)
        val title = ensureChannel(context)
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_download_notification)
            .setContentTitle(title)
            .setContentText(strings.activeDownloads(count))
            .setContentIntent(openDownloadsPendingIntent(context))
            .setProgress(100, percentage.coerceIn(0, 99), percentage <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    /** 空队列或瞬时结束时的合规启动占位通知：满足系统前台契约，不展示虚假任务数与进度条。 */
    fun buildIdleCleanupNotification(context: Context): Notification {
        val title = ensureChannel(context)
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_download_notification)
            .setContentTitle(title)
            .setContentIntent(openDownloadsPendingIntent(context))
            .setProgress(0, 0, false)
            .setOngoing(false)
            .setOnlyAlertOnce(true)
            .build()
    }

    /** 已升前台后仅刷新活跃下载进度通知（通知 ID 17 唯一写入者为 DownloadService）。 */
    @SuppressLint("MissingPermission")
    fun updateActiveNotification(context: Context, count: Int, percentage: Int) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        runCatching {
            manager.notify(NOTIFICATION_ID, buildNotification(context, count, percentage))
        }
    }

    /** 清理通知 ID 17，防止异常退场或瞬间失败后残留空通知。 */
    fun cancelNotification(context: Context) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        }
    }

    /** 统一由 DownloadService 托管通知 17，不再并行拉起第二个通知观察者。 */
    fun show(context: Context): Boolean {
        val started = DownloadService.ensureStarted(context)
        if (!started) {
            cancelNotification(context)
        }
        return started
    }
}
