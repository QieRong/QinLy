package com.qinly.music.ui

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager

/**
 * 收藏与交互播报的两个横切关注点：节流与无障碍播报。
 *
 * 节流策略：同一首歌 350ms 内只接受一次点击，后续点击直接丢弃，避免连点造成状态来回闪烁。
 */
object FavoriteFeedback {

    private const val THROTTLE_MS = 350L

    private val lastTap = HashMap<String, Long>()

    fun allow(id: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        val last = lastTap[id] ?: 0L
        if (now - last < THROTTLE_MS) return false
        lastTap[id] = now
        return true
    }

    /** 无障碍播报。TalkBack 未开启时直接跳过，避免无谓的跨进程调用。 */
    @Suppress("DEPRECATION")
    fun announce(context: Context, message: String) {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return
        if (!am.isEnabled) return
        val event = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            AccessibilityEvent(AccessibilityEvent.TYPE_ANNOUNCEMENT)
        } else {
            AccessibilityEvent.obtain(AccessibilityEvent.TYPE_ANNOUNCEMENT)
        }.apply {
            packageName = context.packageName
            className = "android.widget.TextView"
            text.add(message)
        }
        am.sendAccessibilityEvent(event)
    }
}
