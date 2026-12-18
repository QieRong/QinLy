package com.qinly.music.playback

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 睡眠定时器。
 *
 * 跟着**播放会话**走，不跟曲目走——切歌不重置，这是用户明确要的行为。
 * 到点不是硬暂停：先由 [PlaybackController.fadeOutAndPause] 把音量压下去再停。
 * 定时器只在当前服务会话内有效，进程被杀后不恢复。
 */
object SleepTimer {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var deadlineMs: Long? = null
    internal val isDue: Boolean
        get() = deadlineMs?.let { SystemClock.elapsedRealtime() >= it } == true

    private val _minutes = MutableStateFlow(0)
    private val _remainingMs = MutableStateFlow(0L)

    /** 当前选中的档位（分钟）；0 表示关闭。菜单靠它显示勾。 */
    val minutes: StateFlow<Int> = _minutes.asStateFlow()

    /** 剩余毫秒，菜单里按秒刷新。 */
    val remainingMs: StateFlow<Long> = _remainingMs.asStateFlow()

    fun start(minutes: Int) {
        if (minutes <= 0) {
            cancel()
            return
        }
        // 快速重设只保留最后一轮。用单调时钟复核截止点，避免后台回调延迟逐秒累积。
        job?.cancel()
        _minutes.value = minutes
        _remainingMs.value = minutes * 60_000L
        val deadline = SystemClock.elapsedRealtime() + _remainingMs.value
        deadlineMs = deadline
        job = scope.launch {
            while (_remainingMs.value > 0) {
                delay(minOf(1000L, _remainingMs.value))
                _remainingMs.value = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            }
            PlaybackController.onSleepTimerDue()
            PlaybackController.fadeOutAndPause()
            deadlineMs = null
            _minutes.value = 0
            _remainingMs.value = 0
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        deadlineMs = null
        _minutes.value = 0
        _remainingMs.value = 0
        PlaybackController.onSleepTimerChanged()
    }

    /** 12:34 / 1:02:03。 */
    fun formatRemaining(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}
