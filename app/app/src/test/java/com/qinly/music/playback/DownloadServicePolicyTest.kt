package com.qinly.music.playback

import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory

class DownloadServicePolicyTest {

    @Test
    fun emptyQueueStartStillPromotesIdleCleanupBeforeStoppingWithoutFakeProgress() {
        val coordinator = DownloadServiceCoordinator()
        val plan = coordinator.onStartCommand(startId = 1, snapshot = DownloadServiceCoordinator.Snapshot(0, 0))
        assertTrue(plan is DownloadServiceCoordinator.StartPlan.PromoteThenStop)
        assertEquals(DownloadServiceCoordinator.NotificationSpec.IdleCleanup, plan.notification)
        assertFalse(coordinator.onPromotionSucceeded(startId = 1, shouldObserve = false))
        coordinator.onStopResult(startId = 1, stopped = true)
        assertFalse(coordinator.foregroundPromoted)
        assertFalse(coordinator.observing)
    }

    @Test
    fun wifiOnlyInstantFailureAndNormalCompletionStopCleanlyByStartId() {
        val coordinator = DownloadServiceCoordinator()
        // 仅 Wi-Fi 流量瞬时失败：启动时还在 Queued，观察首帧即变空
        val start1 = coordinator.onStartCommand(startId = 1, snapshot = DownloadServiceCoordinator.Snapshot(1, 0))
        assertTrue(start1 is DownloadServiceCoordinator.StartPlan.PromoteAndObserve)
        assertTrue(coordinator.onPromotionSucceeded(1, shouldObserve = true))
        val stop1 = coordinator.onActiveSnapshot(observedStartId = 1, snapshot = DownloadServiceCoordinator.Snapshot(0, 0))
        assertEquals(DownloadServiceCoordinator.ObserveAction.Stop(1), stop1)
        coordinator.onStopResult(1, stopped = true)

        // 恢复 Wi-Fi 后重新入队并正常完成
        val start2 = coordinator.onStartCommand(startId = 2, snapshot = DownloadServiceCoordinator.Snapshot(2, 15))
        assertEquals(
            DownloadServiceCoordinator.StartPlan.PromoteAndObserve(
                startId = 2,
                notification = DownloadServiceCoordinator.NotificationSpec.Active(2, 15),
            ),
            start2,
        )
        assertTrue(coordinator.onPromotionSucceeded(2, shouldObserve = true))
        assertEquals(
            DownloadServiceCoordinator.ObserveAction.Update(1, 60),
            coordinator.onActiveSnapshot(2, DownloadServiceCoordinator.Snapshot(1, 60)),
        )
        assertEquals(
            DownloadServiceCoordinator.ObserveAction.Stop(2),
            coordinator.onActiveSnapshot(2, DownloadServiceCoordinator.Snapshot(0, 0)),
        )
    }

    @Test
    fun staleObserverSnapshotCannotStopNewerStartIdAndStopSelfFalseKeepsServiceAlive() {
        val coordinator = DownloadServiceCoordinator()
        coordinator.onStartCommand(1, DownloadServiceCoordinator.Snapshot(1, 20))
        assertTrue(coordinator.onPromotionSucceeded(1, shouldObserve = true))

        // 停服窗口内新任务到达（startId=2），同时旧观察者（代次 1）晚到一条空快照
        val plan2 = coordinator.onStartCommand(2, DownloadServiceCoordinator.Snapshot(1, 0))
        assertTrue(plan2 is DownloadServiceCoordinator.StartPlan.PromoteAndObserve)
        assertTrue(coordinator.onPromotionSucceeded(2, shouldObserve = true))
        assertEquals(
            DownloadServiceCoordinator.ObserveAction.Ignore,
            coordinator.onActiveSnapshot(observedStartId = 1, snapshot = DownloadServiceCoordinator.Snapshot(0, 0)),
        )
        assertTrue(coordinator.observing)

        // 若旧 stopSelfResult(1) 返回 false，不得复位新 startId=2 的观察与前台态
        coordinator.onStopResult(startId = 1, stopped = false)
        assertTrue(coordinator.foregroundPromoted)
        assertTrue(coordinator.observing)
        assertEquals(
            DownloadServiceCoordinator.ObserveAction.Update(1, 45),
            coordinator.onActiveSnapshot(observedStartId = 2, snapshot = DownloadServiceCoordinator.Snapshot(1, 45)),
        )
    }

    @Test
    fun promotionFailureBlocksObserverAndStopsCurrentFlow() {
        val coordinator = DownloadServiceCoordinator()
        coordinator.onStartCommand(3, DownloadServiceCoordinator.Snapshot(1, 0))
        val stopId = coordinator.onPromotionFailed(3)
        assertEquals(3, stopId)
        assertFalse(coordinator.foregroundPromoted)
        assertFalse(coordinator.observing)
        assertEquals(
            DownloadServiceCoordinator.ObserveAction.Ignore,
            coordinator.onActiveSnapshot(3, DownloadServiceCoordinator.Snapshot(1, 50)),
        )
    }

    @Test
    fun dataSyncTimeoutStopsImmediatelyRejectsReentryDuringShutdownAndResetsAfterStop() {
        val coordinator = DownloadServiceCoordinator()
        coordinator.onStartCommand(4, DownloadServiceCoordinator.Snapshot(2, 35))
        assertTrue(coordinator.onPromotionSucceeded(4, shouldObserve = true))

        assertEquals(DownloadServiceCoordinator.TimeoutAction.AbortAndStop(4), coordinator.onTimeout(4))
        assertTrue(coordinator.timedOut)
        assertFalse(coordinator.observing)
        // 重复 timeout 回调幂等忽略
        assertEquals(DownloadServiceCoordinator.TimeoutAction.Ignore, coordinator.onTimeout(4))
        // 超时后晚到观察快照不得再触发更新或二次停服
        assertEquals(
            DownloadServiceCoordinator.ObserveAction.Ignore,
            coordinator.onActiveSnapshot(4, DownloadServiceCoordinator.Snapshot(1, 40)),
        )

        // 若停服尚未完成时系统又派发了 startId=5，先合规升前台再立即拒停，避免 ForegroundServiceDidNotStartInTimeException
        val reentry = coordinator.onStartCommand(5, DownloadServiceCoordinator.Snapshot(1, 0))
        assertEquals(DownloadServiceCoordinator.StartPlan.PromoteThenAbortTimeout(5), reentry)

        // stopSelfResult(5) 真正停止服务后复位，允许后续配额恢复时重新启动
        coordinator.onStopResult(5, stopped = true)
        assertFalse(coordinator.timedOut)
        val afterReset = coordinator.onStartCommand(6, DownloadServiceCoordinator.Snapshot(1, 5))
        assertTrue(afterReset is DownloadServiceCoordinator.StartPlan.PromoteAndObserve)
    }

    @Test
    fun serviceStopPreservesValidPartFileAndOnlyUserCancelDiscardsPart() {
        // 仅当前活跃任务且用户主动取消才丢弃分片；服务超时/升前台失败/旧任务绝不误删分片
        assertTrue(DownloadServiceCoordinator.shouldDiscardPartOnCancellation(isCurrentJob = true, userCancelled = true))
        assertFalse(DownloadServiceCoordinator.shouldDiscardPartOnCancellation(isCurrentJob = true, userCancelled = false))
        assertFalse(DownloadServiceCoordinator.shouldDiscardPartOnCancellation(isCurrentJob = false, userCancelled = true))

        // 仅中断 Queued / Downloading，绝不截断 Tagging / Importing 收尾阶段
        assertTrue(DownloadServiceCoordinator.shouldInterruptOnServiceStop(Downloader.Phase.Queued, jobActive = true))
        assertTrue(DownloadServiceCoordinator.shouldInterruptOnServiceStop(Downloader.Phase.Downloading, jobActive = true))
        assertFalse(DownloadServiceCoordinator.shouldInterruptOnServiceStop(Downloader.Phase.Tagging, jobActive = true))
        assertFalse(DownloadServiceCoordinator.shouldInterruptOnServiceStop(Downloader.Phase.Importing, jobActive = true))
        assertFalse(DownloadServiceCoordinator.shouldInterruptOnServiceStop(Downloader.Phase.Downloading, jobActive = false))

        // 验证超时转为可续传 Failed(INTERRUPTED) 时真实保留 .part 与 .etag 且写入精确字节和进度
        val dir = createTempDirectory("qinly-s1-part").toFile()
        try {
            val dlDir = File(dir, "download").apply { mkdirs() }
            val part = File(dlDir, "kuwo-777.part").apply { writeBytes(ByteArray(32_768) { 7 }) }
            val etagFile = File(dlDir, "kuwo-777.part.etag").apply { writeText("\"etag-v1\"\n98304") }
            val track = Track("kuwo:777", "Test", "Singer", "Album", "3:20", durationMs = 200_000L, source = TrackSource.Kuwo)
            val active = DownloadTaskRecord(
                taskId = track.id,
                track = track,
                downloadFrom = track,
                quality = Quality.HIGH,
                phase = Downloader.Phase.Downloading,
                progress = 0.1f,
                writtenBytes = 10_000L,
                totalBytes = 98_304L,
                partFileName = part.name,
                updatedAtMs = 100L,
                allowCrossFallback = false,
                targetSourceId = "builtin:kuwo",
            )
            val interrupted = DownloadServiceCoordinator.toInterruptedRecord(active, dlDir, Downloader.INTERRUPTED, nowMs = 999L)
            assertEquals(Downloader.Phase.Failed, interrupted.phase)
            assertEquals(Downloader.INTERRUPTED, interrupted.errorCode)
            assertEquals(32_768L, interrupted.writtenBytes)
            assertEquals("\"etag-v1\"", interrupted.etag)
            assertEquals(32_768f / 98_304f, interrupted.progress, 0.001f)
            assertEquals("builtin:kuwo", interrupted.targetSourceId)
            assertFalse(interrupted.allowCrossFallback)
            assertTrue(part.exists())
            assertTrue(etagFile.exists())

            val roundTrip = DownloadTaskStore.decode(DownloadTaskStore.encode(listOf(interrupted))).single()
            assertEquals(interrupted.writtenBytes, roundTrip.writtenBytes)
            assertEquals(interrupted.etag, roundTrip.etag)
            assertEquals(Downloader.INTERRUPTED, roundTrip.errorCode)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun summarizeIgnoresDoneAndFailedTasks() {
        val summary = DownloadServiceCoordinator.summarize(
            mapOf(
                "a" to Downloader.State("a", Downloader.Phase.Done, 1f),
                "b" to Downloader.State("b", Downloader.Phase.Failed, 0.5f, message = Downloader.WIFI_REQUIRED),
                "c" to Downloader.State("c", Downloader.Phase.Downloading, 0.4f),
                "d" to Downloader.State("d", Downloader.Phase.Queued, 0f),
            ),
        )
        assertEquals(DownloadServiceCoordinator.Snapshot(activeCount = 2, percent = 20), summary)
    }

    @Test
    fun serviceStopKeepsPartSlotOccupiedUntilOldJobFinishesBlocksMutationAndDefersRetry() {
        val registry = DownloadActiveRegistry<String>()
        val oldJob = Job()
        registry.registerJob("track-1", oldJob)
        assertTrue(registry.isOccupied("track-1"))
        assertTrue(registry.canOwnerMutate("track-1", oldJob))

        val conn = FakeHttpConnection(URL("https://cdn.example.com/a.mp3"))
        assertNull(registry.updateConnection("track-1", oldJob, null, conn))

        // 服务超时/升前台失败中止：保留 jobs 占位直至旧任务真正退出，同时旧 owner 立即失去写状态权限
        val stopped = registry.markServiceStop("track-1")
        assertNotNull(stopped)
        assertSame(oldJob, stopped!!.first)
        assertSame(conn, stopped.second)
        assertTrue("旧协程未退出前必须保留文件占位防并发打开/删除 .part", registry.isOccupied("track-1"))
        assertTrue(registry.isServiceStopping("track-1"))
        assertFalse("服务停止后旧 owner 绝不可再发进度或覆写终态", registry.canOwnerMutate("track-1", oldJob))
        oldJob.cancel()

        // 退场期间并发收到重试：登记挂起而非并发抢占 .part
        assertTrue(registry.scheduleDeferredRetryIfStopping("track-1", "retry-payload"))
        // 取消发生在建连窗口内时，同锁下直接返回孤立连接供断开，绝不泄漏进表
        val lateConn = FakeHttpConnection(URL("https://cdn.example.com/late.mp3"))
        assertSame(lateConn, registry.updateConnection("track-1", oldJob, null, lateConn))

        // 旧协程彻底关闭文件并结束：释放占位、绝不删分片，并取出挂起重试
        val done = registry.onJobFinished("track-1", oldJob, cancelled = true)
        assertTrue(done.isCurrentJob)
        assertFalse("服务超时/升前台失败绝不能误删有效分片", done.discardPart)
        assertTrue(done.serviceStopped)
        assertEquals("retry-payload", done.deferredRetry)
        assertFalse(registry.isOccupied("track-1"))

        // 对照用户主动取消语义：旧 owner 立即失权，退场完成后丢弃分片且不触发挂起重试
        val userJob = Job()
        registry.registerJob("track-2", userJob)
        val userCancel = registry.markUserCancel("track-2")
        assertNotNull(userCancel)
        assertFalse(registry.canOwnerMutate("track-2", userJob))
        assertFalse(registry.scheduleDeferredRetryIfStopping("track-2", "ignored"))
        userJob.cancel()
        val userDone = registry.onJobFinished("track-2", userJob, cancelled = true)
        assertTrue(userDone.isCurrentJob)
        assertTrue(userDone.discardPart)
        assertFalse(userDone.serviceStopped)
        assertNull(userDone.deferredRetry)
        assertFalse(registry.isOccupied("track-2"))
    }

    @Test
    fun transferCancelDuringConnectSkipsResponseCodeReleasesConnectionAndKeepsExistingPart() = runBlocking {
        val dir = createTempDirectory("qinly-transfer-conn-cancel").toFile()
        try {
            val part = File(dir, "song.part").apply { writeBytes(ByteArray(4096) { 3 }) }
            val etagFile = File(dir, "song.part.etag").apply { writeText("\"etag-keep\"\n65536") }
            val connEvents = mutableListOf<HttpURLConnection?>()
            var fakeConn: FakeHttpConnection? = null
            var thrown: Throwable? = null

            val workerJob = launch(Dispatchers.IO) {
                val selfJob = coroutineContext[Job]!!
                try {
                    DownloadTransfer.fetchResult(
                        url = "https://cdn.example.com/song.mp3",
                        part = part,
                        open = { u ->
                            val conn = FakeHttpConnection(u)
                            fakeConn = conn
                            // 模拟建连阶段并发取消，验证进入 responseCode 前即释放连接并退出
                            selfJob.cancel()
                            conn
                        },
                        dnsResolver = { arrayOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))) },
                        onConnectionOpened = { connEvents += it },
                    )
                } catch (t: Throwable) {
                    thrown = t
                    throw t
                }
            }
            workerJob.join()

            val createdConn = fakeConn
            assertNotNull(createdConn)
            assertTrue("建连阶段取消必须抛出 CancellationException", thrown is CancellationException)
            assertEquals("建连前已取消绝不应进入阻塞 responseCode", 0, createdConn!!.responseCodeCalls.get())
            assertTrue("取消必须立即断开连接", createdConn.disconnectCalls.get() >= 1)
            assertEquals(2, connEvents.size)
            assertSame(createdConn, connEvents[0])
            assertNull(connEvents[1])
            assertTrue("已有有效分片绝不能被误删", part.exists() && part.length() == 4096L)
            assertTrue(etagFile.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun transferCancelAfterBlockingReadBeforeWriteStopsAppendingAndPreservesFlushedBytes() = runBlocking {
        val dir = createTempDirectory("qinly-transfer-read-cancel").toFile()
        try {
            val part = File(dir, "stream.part")
            val firstChunkWritten = CompletableDeferred<Unit>()
            val allowSecondReadReturn = CompletableDeferred<Unit>()
            val secondReadEntered = CompletableDeferred<Unit>()
            val chunkSize = 16 * 1024
            var reads = 0
            val stream = object : InputStream() {
                override fun read(): Int = -1
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    reads += 1
                    return when (reads) {
                        1 -> {
                            val n = minOf(len, chunkSize)
                            for (i in 0 until n) b[off + i] = 0x5A
                            n
                        }
                        2 -> {
                            firstChunkWritten.complete(Unit)
                            secondReadEntered.complete(Unit)
                            runBlocking { allowSecondReadReturn.await() }
                            val n = minOf(len, chunkSize)
                            for (i in 0 until n) b[off + i] = 0x7B
                            n
                        }
                        else -> -1
                    }
                }
            }
            val fakeConn = FakeHttpConnection(
                url = URL("https://cdn.example.com/stream.mp3"),
                status = 200,
                headers = mapOf("ETag" to "\"strong-99\"", "Content-Length" to (chunkSize * 2).toString()),
                body = stream,
            )
            var thrown: Throwable? = null
            val workerJob = launch(Dispatchers.IO) {
                try {
                    DownloadTransfer.fetchResult(
                        url = "https://cdn.example.com/stream.mp3",
                        part = part,
                        open = { fakeConn },
                        dnsResolver = { arrayOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))) },
                    )
                } catch (t: Throwable) {
                    thrown = t
                    throw t
                }
            }
            firstChunkWritten.await()
            secondReadEntered.await()
            // 在第 2 次 read() 阻塞期间取消，再让 read() 返回数据：写入前 ensureActive 必须拦下第 2 块
            workerJob.cancel()
            allowSecondReadReturn.complete(Unit)
            workerJob.join()

            assertTrue(thrown is CancellationException)
            assertEquals("取消后第 2 块字节不得写入 .part", chunkSize.toLong(), part.length())
            assertEquals("\"strong-99\"", DownloadTransfer.readSavedEtag(part))
            assertTrue(fakeConn.disconnectCalls.get() >= 1)
        } finally {
            dir.deleteRecursively()
        }
    }

    private class FakeHttpConnection(
        url: URL,
        private val status: Int = 200,
        private val headers: Map<String, String> = emptyMap(),
        private val body: InputStream? = null,
    ) : HttpURLConnection(url) {
        val responseCodeCalls = AtomicInteger(0)
        val disconnectCalls = AtomicInteger(0)

        override fun connect() = Unit
        override fun disconnect() {
            disconnectCalls.incrementAndGet()
        }
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int {
            responseCodeCalls.incrementAndGet()
            return status
        }
        override fun getHeaderField(name: String?): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
        override fun getContentLengthLong(): Long =
            getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
        override fun getInputStream(): InputStream = body ?: error("No body")
    }
}
