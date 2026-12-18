package com.qinly.music.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 大曲库扫描防抖单飞调度器（无 Android 依赖，纯 JVM 单测覆盖）：
 * - 首次扫描（immediate = true）0ms 立即执行，保障首屏零延迟；
 * - 后续连续事件（ContentObserver / 批量下载 / 切页）按 debounceMs（默认 500ms）合并为一次；
 * - 单飞互斥护栏：上一次扫描未结束时收到新请求，置 pending 标记等待当前扫描结束再补跑最后一次，绝不并发重扫。
 */
internal class CatalogScanDebouncer(
    private val scope: CoroutineScope,
    private val debounceMs: Long = 500L,
    private val action: suspend () -> Unit,
) {
    private val stateLock = Any()
    private val runMutex = Mutex()
    private var debounceJob: Job? = null
    private var running = false
    private var pendingAfterRun = false

    fun request(immediate: Boolean = false) {
        synchronized(stateLock) {
            if (running) {
                pendingAfterRun = true
                return
            }
            if (immediate) {
                debounceJob?.cancel()
                debounceJob = null
                launchSingleFlightLocked()
            } else {
                debounceJob?.cancel()
                debounceJob = scope.launch {
                    delay(debounceMs)
                    synchronized(stateLock) {
                        debounceJob = null
                        if (running) {
                            pendingAfterRun = true
                        } else {
                            launchSingleFlightLocked()
                        }
                    }
                }
            }
        }
    }

    fun cancel() {
        synchronized(stateLock) {
            debounceJob?.cancel()
            debounceJob = null
            pendingAfterRun = false
        }
    }

    private fun launchSingleFlightLocked() {
        running = true
        scope.launch {
            runMutex.withLock {
                try {
                    while (true) {
                        action()
                        val runAgain = synchronized(stateLock) {
                            if (pendingAfterRun) {
                                pendingAfterRun = false
                                true
                            } else {
                                running = false
                                false
                            }
                        }
                        if (!runAgain) break
                    }
                } finally {
                    // 即使单次扫描抛异常或协程被取消也释放 running，避免后续刷新卡死
                    synchronized(stateLock) {
                        running = false
                        pendingAfterRun = false
                    }
                }
            }
        }
    }
}
