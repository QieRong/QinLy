package com.qinly.music.playback

import com.qinly.music.data.MusicSourceConfig
import com.qinly.music.data.MusicSourcePrefs
import com.qinly.music.data.MusicSourceSelection
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import kotlin.io.path.createTempDirectory

/**
 * D1 回归测试：下载离线暂停与强 ETag 续传、统一下载验权与修订缓存、连接检测/搜索解析一致性、v1 配置与 HTTPS 重定向。
 * 纯 JVM 直连真实生产函数，零 Android JSON 桩依赖。
 */
class DownloadReliabilityAndAuthTest {

    private val publicDns: (String) -> Array<InetAddress> = {
        arrayOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
    }

    private class FakeHttpConnection(
        url: URL,
        private val status: Int,
        private val headers: Map<String, String> = emptyMap(),
        private val body: ByteArray = ByteArray(0),
        private val declaredContentLength: Long = body.size.toLong(),
        private val stream: InputStream? = null,
    ) : HttpURLConnection(url) {
        val sentHeaders = linkedMapOf<String, String>()
        var disconnected = false

        override fun setRequestProperty(key: String?, value: String?) {
            if (key != null && value != null) sentHeaders[key] = value
        }
        override fun connect() = Unit
        override fun disconnect() { disconnected = true }
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = status
        override fun getContentLengthLong(): Long = declaredContentLength
        override fun getContentEncoding(): String? = header("Content-Encoding")
        override fun getHeaderField(name: String?): String? = name?.let(::header)
        override fun getInputStream(): InputStream = stream ?: ByteArrayInputStream(body)
        private fun header(name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }

    private fun chunkedStream(bytes: ByteArray, chunkSize: Int, onRead: (Int) -> Unit = {}): InputStream {
        var offset = 0
        var reads = 0
        return object : InputStream() {
            override fun read(): Int = if (offset >= bytes.size) -1 else bytes[offset++].toInt() and 0xFF
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                reads += 1
                onRead(reads)
                if (offset >= bytes.size) return -1
                val count = minOf(len, chunkSize, bytes.size - offset)
                System.arraycopy(bytes, offset, b, off, count)
                offset += count
                return count
            }
        }
    }

    // ---------- A. 96 KiB 慢流离线暂停、206 强 ETag 续传与持久化 ----------

    @Test
    fun slowStreamPausesAt32KiBWhenOfflineThenResumesFrom32KiBWith206StrongEtag() = runBlocking {
        val dir = createTempDirectory("qinly-d1-offline-resume").toFile()
        try {
            val payload = ByteArray(96 * 1024) { ((it * 37 + 11) and 0xFF).toByte() }
            val part = File(dir, "slow-stream.part")
            val etag = "\"strong-96k\""
            var offlineAllowed = true
            // 前 4 次读取已写入 32 KiB；第 5 次读返回前切离线，写盘前检查必须拦下后续字节。
            val pauseConn = FakeHttpConnection(
                url = URL("https://cdn.example.invalid/audio/slow.mp3"), status = HttpURLConnection.HTTP_OK,
                headers = mapOf("ETag" to etag, "Content-Length" to payload.size.toString()),
                declaredContentLength = payload.size.toLong(),
                stream = chunkedStream(payload, chunkSize = 8 * 1024) { if (it == 5) offlineAllowed = false },
            )
            val paused = DownloadTransfer.fetchResult(
                url = "https://cdn.example.invalid/audio/slow.mp3", part = part, userAgent = "QinlyTest/1.0",
                offlineAllowed = { offlineAllowed }, dnsResolver = publicDns, open = { pauseConn },
            )
            assertEquals(TransferFailure.OfflinePaused, paused.failure)
            assertFalse(paused.ok)
            assertEquals(32 * 1024L, paused.writtenBytes)
            assertEquals(96 * 1024L, paused.contentLength)
            assertEquals("磁盘 .part 必须精确停在 32768 B 且不再增长", 32 * 1024L, part.length())
            assertTrue("离线暂停必须保留 .etag", File(part.path + ".etag").isFile)
            assertEquals(etag, DownloadTransfer.readSavedEtag(part))
            assertArrayEquals(payload.copyOfRange(0, 32 * 1024), part.readBytes())
            assertTrue(pauseConn.disconnected)

            offlineAllowed = true
            val remainder = payload.copyOfRange(32 * 1024, payload.size)
            var resumeConn: FakeHttpConnection? = null
            val resumed = DownloadTransfer.fetchResult(
                url = "https://cdn.example.invalid/audio/slow.mp3", part = part, userAgent = "QinlyTest/1.0",
                offlineAllowed = { offlineAllowed }, dnsResolver = publicDns,
                open = { url ->
                    FakeHttpConnection(
                        url = url, status = HttpURLConnection.HTTP_PARTIAL,
                        headers = mapOf("ETag" to etag, "Content-Range" to "bytes ${32 * 1024}-${payload.size - 1}/${payload.size}"),
                        declaredContentLength = remainder.size.toLong(), stream = chunkedStream(remainder, chunkSize = 16 * 1024),
                    ).also { resumeConn = it }
                },
            )
            assertTrue(resumed.ok)
            assertTrue(resumed.resumed)
            assertEquals(TransferFailure.None, resumed.failure)
            assertEquals(96 * 1024L, resumed.contentLength)
            assertEquals(96 * 1024L, resumed.writtenBytes)
            assertEquals("bytes=${32 * 1024}-", resumeConn?.sentHeaders?.get("Range"))
            assertEquals(etag, resumeConn?.sentHeaders?.get("If-Range"))
            assertEquals(96 * 1024L, part.length())
            assertArrayEquals(payload, part.readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun changedServerEtagOrWeakDiskEtagNeverAppendsOldPartialAndOverwritesWithFullDownload() = runBlocking {
        val dir = createTempDirectory("qinly-d1-etag-mismatch").toFile()
        try {
            val total = 96 * 1024
            val oldPartial = ByteArray(32 * 1024) { 0x11 }
            val freshPayload = ByteArray(total) { ((it * 53 + 19) and 0xFF).toByte() }

            // 服务端 ETag 变化：206 的 ETag 与磁盘记录不一致，绝不拼接，回退全量重下并覆盖。
            val part1 = File(dir, "changed-etag.part").apply { writeBytes(oldPartial) }
            File(part1.path + ".etag").writeText("\"etag-old\"\n$total")
            val attempts = mutableListOf<FakeHttpConnection>()
            val changed = DownloadTransfer.fetchResult(
                url = "https://cdn.example.invalid/audio/changed.mp3", part = part1, userAgent = "QinlyTest/1.0", dnsResolver = publicDns,
                open = { url ->
                    val first = attempts.isEmpty()
                    FakeHttpConnection(
                        url = url, status = if (first) HttpURLConnection.HTTP_PARTIAL else HttpURLConnection.HTTP_OK,
                        headers = if (first) {
                            mapOf("ETag" to "\"etag-new\"", "Content-Range" to "bytes ${oldPartial.size}-${total - 1}/$total")
                        } else {
                            mapOf("ETag" to "\"etag-new\"", "Content-Length" to total.toString())
                        },
                        body = if (first) ByteArray(1024) { 0x22 } else freshPayload,
                        declaredContentLength = if (first) 1024L else total.toLong(),
                    ).also { attempts += it }
                },
            )
            assertEquals(2, attempts.size)
            assertEquals("bytes=${oldPartial.size}-", attempts[0].sentHeaders["Range"])
            assertTrue(attempts[0].disconnected)
            assertFalse("全量重下不得再带 Range", attempts[1].sentHeaders.containsKey("Range"))
            assertFalse(attempts[1].sentHeaders.containsKey("If-Range"))
            assertTrue(changed.ok)
            assertFalse(changed.resumed)
            assertEquals(total.toLong(), part1.length())
            assertArrayEquals(freshPayload, part1.readBytes())
            assertEquals("\"etag-new\"", DownloadTransfer.readSavedEtag(part1))

            // 磁盘弱 ETag（W/"weak"）不可作为续传依据，不得发送 Range 拼接旧分片。
            val part2 = File(dir, "weak-etag.part").apply { writeBytes(oldPartial) }
            File(part2.path + ".etag").writeText("W/\"weak\"\n$total")
            var weakConn: FakeHttpConnection? = null
            val weak = DownloadTransfer.fetchResult(
                url = "https://cdn.example.invalid/audio/weak.mp3", part = part2, userAgent = "QinlyTest/1.0", dnsResolver = publicDns,
                open = { url ->
                    FakeHttpConnection(
                        url = url, status = HttpURLConnection.HTTP_OK,
                        headers = mapOf("ETag" to "\"etag-strong\"", "Content-Length" to total.toString()),
                        body = freshPayload, declaredContentLength = total.toLong(),
                    ).also { weakConn = it }
                },
            )
            assertFalse("弱 ETag 不得触发续传 Range 请求", weakConn?.sentHeaders?.containsKey("Range") ?: true)
            assertFalse(weakConn?.sentHeaders?.containsKey("If-Range") ?: true)
            assertTrue(weak.ok)
            assertFalse(weak.resumed)
            assertEquals(total.toLong(), part2.length())
            assertArrayEquals(freshPayload, part2.readBytes())
            assertEquals("\"etag-strong\"", DownloadTransfer.readSavedEtag(part2))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun pausedTaskSurvivesStoreRestartTrimAndSummaryWhileRegistryKeepsPartUntilFinish() {
        val dir = createTempDirectory("qinly-d1-paused-store").toFile()
        try {
            val storeFile = File(dir, "download-tasks.json")
            val dlDir = File(dir, "download").apply { mkdirs() }
            val part = File(dlDir, "custom-1.part").apply { writeBytes(ByteArray(32_768) { (it % 251).toByte() }) }
            val etag = "\"strong-96k\""
            File(part.path + ".etag").writeText("$etag\n98304")
            val track = Track(
                id = "source:custom:song-1", title = "慢流测试", artist = "歌手", album = "专辑",
                duration = "3:12", durationMs = 192_000L, source = TrackSource.Imported, downloadable = true,
            )
            val record = DownloadTaskRecord(
                taskId = track.id, track = track, downloadFrom = track, quality = Quality.HIGH,
                phase = Downloader.Phase.Paused, progress = 0.05f, writtenBytes = 1234L, totalBytes = 98_304L,
                etag = "\"stale\"", errorCode = Downloader.OFFLINE_PAUSED, partFileName = part.name, updatedAtMs = 500L,
            )
            assertTrue(DownloadTaskStore.save(storeFile, listOf(record)))
            val loaded = DownloadTaskStore.load(storeFile, dlDir).single()
            assertEquals(Downloader.Phase.Paused, loaded.phase)
            assertEquals(Downloader.OFFLINE_PAUSED, loaded.errorCode)
            assertEquals(32_768L, loaded.writtenBytes)
            assertEquals(etag, loaded.etag)
            assertEquals(32_768f / 98_304f, loaded.progress, 0.0001f)
            assertFalse(loaded.isActive)
            assertEquals(Downloader.Phase.Paused, loaded.toState().phase)
            assertTrue(loaded.toState().retryable)
            assertEquals(Downloader.OFFLINE_PAUSED, loaded.toState().message)
            assertTrue(part.name in DownloadTaskStore.protectedPartNames(listOf(loaded)))

            fun rec(id: String, phase: Downloader.Phase, ts: Long): DownloadTaskRecord {
                val t = Track(id, "Song $id", "Artist", "Album", "3:00", source = TrackSource.Imported)
                return DownloadTaskRecord(id, t, t, Quality.HIGH, phase, updatedAtMs = ts)
            }
            val pausedList = (1..25).map { rec("paused-$it", Downloader.Phase.Paused, it.toLong()) }
            val doneList = (1..110).map { rec("done-$it", Downloader.Phase.Done, 10_000L + it) }
            val trimmed = DownloadTaskStore.trimRecords(pausedList + doneList)
            assertEquals(120, trimmed.size)
            assertEquals("超 120 条裁剪时不得丢弃 Paused", 25, trimmed.count { it.phase == Downloader.Phase.Paused })
            assertTrue("最旧的 Paused 也必须保留", trimmed.any { it.taskId == "paused-1" })
            assertEquals(95, trimmed.count { it.phase == Downloader.Phase.Done })
            assertTrue(trimmed.none { it.taskId == "done-1" })

            val summary = DownloadServiceCoordinator.summarize(
                mapOf(
                    "paused" to Downloader.State("paused", Downloader.Phase.Paused, 0.5f, message = Downloader.OFFLINE_PAUSED),
                    "done" to Downloader.State("done", Downloader.Phase.Done, 1f), "failed" to Downloader.State("failed", Downloader.Phase.Failed, 0.5f),
                    "downloading" to Downloader.State("downloading", Downloader.Phase.Downloading, 0.4f), "queued" to Downloader.State("queued", Downloader.Phase.Queued, 0.2f),
                ),
            )
            assertEquals(DownloadServiceCoordinator.Snapshot(activeCount = 2, percent = 30), summary)
            assertEquals(
                DownloadServiceCoordinator.Snapshot(0, 0),
                DownloadServiceCoordinator.summarize(mapOf("paused" to Downloader.State("paused", Downloader.Phase.Paused, 0.6f))),
            )

            val registry = DownloadActiveRegistry<String>()
            val job = Job()
            registry.registerJob("track-pause", job)
            val conn = FakeHttpConnection(URL("https://cdn.example.invalid/audio/pause.mp3"), HttpURLConnection.HTTP_OK)
            assertNull(registry.updateConnection("track-pause", job, null, conn))
            val policyPaused = registry.markPolicyPause("track-pause")
            assertNotNull(policyPaused)
            assertSame(job, policyPaused!!.first)
            assertSame(conn, policyPaused.second)
            assertTrue("政策暂停期间必须保留 .part 占位", registry.isOccupied("track-pause"))
            assertTrue(registry.isServiceStopping("track-pause"))
            assertFalse(registry.canOwnerMutate("track-pause", job))
            assertNull("政策暂停不得被误记为用户取消", registry.markUserCancel("track-pause"))
            job.cancel()
            val completion = registry.onJobFinished("track-pause", job, cancelled = true)
            assertTrue(completion.isCurrentJob)
            assertFalse("政策暂停完成后退场绝不能丢弃分片", completion.discardPart)
            assertTrue(completion.policyPaused)
            assertFalse(completion.serviceStopped)
            assertNull(completion.deferredRetry)
            assertFalse(registry.isOccupied("track-pause"))
            assertTrue(part.exists() && part.length() == 32_768L)
            assertFalse(
                DownloadServiceCoordinator.shouldDiscardPartOnCancellation(
                    isCurrentJob = true, userCancelled = true, policyPaused = true,
                ),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---------- B. 评审 22/25/27 统一验权与修订绑定缓存 ----------

    @Test
    fun restrictedTrackNeverCallsPrimaryResolverAndOnlyCrossFallsBackWhenAnotherSourceMatches() = runBlocking {
        val originCfg = MusicSourceConfig("source_v1", "Source V1", "https://origin.example.invalid", "/search", "/play", "/download", null)
        val altCfg = MusicSourceConfig("alt_v1", "Alt V1", "https://alt.example.invalid", "/search", "/play", "/download", null)
        val isrc = "CNA112345678"
        val restricted = Track(
            originCfg.trackId("song-1")!!, "晴天", "周杰伦", "叶惠美", "4:29",
            durationMs = 269_000L, source = TrackSource.Imported, downloadable = false, isrc = isrc)
        var primaryCalls = 0
        var crossCalls = 0
        var crossOriginId: String? = null
        val primary: suspend () -> String? = { primaryCalls += 1; "https://cdn.example.invalid/forbidden-primary.mp3" }
        val crossUrl = "https://cdn.example.invalid/cross.mp3"

        val noFallback = OnlineMusicSources.resolveAuthorizedDownloadUrl(
            MusicSourceSelection(configs = listOf(originCfg)), restricted, allowCrossFallback = false,
            cache = DownloadLinkCache(), primaryResolver = primary, crossFallbackResolver = { crossCalls += 1; crossUrl },
        )
        assertNull(noFallback)
        assertEquals("受限原源请求数必须恒为 0", 0, primaryCalls)
        assertEquals(0, crossCalls)

        val noOtherSource = OnlineMusicSources.resolveAuthorizedDownloadUrl(
            MusicSourceSelection(configs = listOf(originCfg)), restricted, allowCrossFallback = true,
            cache = DownloadLinkCache(), primaryResolver = primary, crossFallbackResolver = { crossCalls += 1; crossUrl },
        )
        assertNull(noOtherSource)
        assertEquals(0, primaryCalls)
        assertEquals(0, crossCalls)

        val selection = MusicSourceSelection(configs = listOf(originCfg, altCfg))
        val candidate = Track(
            altCfg.trackId("cand-1")!!, "晴天", "周杰伦", "叶惠美", "4:29",
            durationMs = 269_500L, source = TrackSource.Imported, downloadable = true, isrc = isrc)
        val fallbackUrl = "https://cdn.example.invalid/alt/matched.mp3"
        val cross = OnlineMusicSources.resolveAuthorizedDownloadUrl(
            sources = selection, track = restricted, allowCrossFallback = true, cache = DownloadLinkCache(),
            primaryResolver = primary,
            crossFallbackResolver = { originId ->
                crossCalls += 1
                crossOriginId = originId
                if (canDownloadMatchedCandidate(restricted, candidate, altCfg, selection)) fallbackUrl else null
            },
        )
        assertEquals(fallbackUrl, cross)
        assertEquals(0, primaryCalls)
        assertEquals(1, crossCalls)
        assertEquals(originCfg.id, crossOriginId)
        assertFalse("严禁把受限曲目改写为可下载", restricted.downloadable)

        var rejectedCross = 0
        val rejected = OnlineMusicSources.resolveAuthorizedDownloadUrl(
            sources = selection, track = restricted, allowCrossFallback = true, cache = DownloadLinkCache(),
            primaryResolver = primary,
            crossFallbackResolver = {
                rejectedCross += 1
                if (canDownloadMatchedCandidate(restricted, candidate.copy(downloadable = false), altCfg, selection)) {
                    fallbackUrl
                } else {
                    null
                }
            },
        )
        assertNull(rejected)
        assertEquals(0, primaryCalls)
        assertEquals(1, rejectedCross)
        assertFalse(restricted.downloadable)
    }

    @Test
    fun downloadLinkCacheHitInvalidationAndRevisionBindingRejectStaleAsyncWrites() {
        val cache = DownloadLinkCache(maxEntries = 8, ttlMs = 1_000L)
        fun key(trackId: String, revision: Long = cache.currentRevision()) = DownloadLinkCache.Key(
            sourceId = "source_v1", trackId = trackId, quality = Quality.HIGH,
            revision = revision, lxId = "", lxUpdatedAt = 0L, allowCrossFallback = false,
        )
        val keyA = key("track-a")
        val urlA = "https://cdn.example.invalid/a.mp3"
        assertTrue(cache.put(keyA, urlA, nowMs = 100L))
        assertEquals(urlA, cache.get(keyA, nowMs = 500L))
        assertEquals(1, cache.size())
        assertNull("TTL 到期必须即时失效", cache.get(keyA, nowMs = 1_100L))
        assertTrue(cache.put(keyA, urlA, nowMs = 200L))

        val oldRevision = cache.currentRevision()
        val staleCaptureKey = key("track-a", revision = oldRevision)
        val bumped = cache.bumpRevision()
        assertTrue(bumped > oldRevision)
        assertNull(cache.get(staleCaptureKey, nowMs = 300L))
        assertFalse("旧 revision 晚到 put 必须返回 false", cache.put(staleCaptureKey, "https://cdn.example.invalid/stale.mp3", nowMs = 300L))
        assertEquals(0, cache.size())

        val capturedRevision = cache.currentRevision()
        val lateKey = key("track-late", revision = capturedRevision)
        cache.bumpRevision()
        assertFalse(cache.put(lateKey, "https://cdn.example.invalid/late.mp3", nowMs = 400L))
        assertNull(cache.get(lateKey, nowMs = 400L))
        assertNull(cache.get(lateKey.copy(revision = cache.currentRevision()), nowMs = 400L))
        assertEquals("旧异步请求绝不回填", 0, cache.size())

        val freshKey = key("track-fresh")
        assertTrue(cache.put(freshKey, "https://cdn.example.invalid/fresh.mp3", nowMs = 500L))
        assertEquals("https://cdn.example.invalid/fresh.mp3", cache.get(freshKey, nowMs = 600L))

        val revBeforeInvalidate = cache.currentRevision()
        cache.invalidateTrack("track-fresh")
        assertTrue(cache.currentRevision() > revBeforeInvalidate)
        assertNull(cache.get(freshKey, nowMs = 700L))
        assertFalse(cache.put(freshKey, "https://cdn.example.invalid/fresh-old.mp3", nowMs = 700L))
        assertEquals(0, cache.size())

        val keyB = key("track-b")
        assertTrue(cache.put(keyB, "https://cdn.example.invalid/b.mp3", nowMs = 800L))
        assertEquals(1, cache.size())
        val revBeforeClear = cache.currentRevision()
        cache.clear()
        assertTrue(cache.currentRevision() > revBeforeClear)
        assertEquals(0, cache.size())
        assertNull(cache.get(keyB, nowMs = 900L))
        assertFalse(cache.put(keyB, "https://cdn.example.invalid/b.mp3", nowMs = 900L))
        assertFalse(cache.put(key("track-blank"), "   ", nowMs = 900L))
    }

    @Test
    fun authorizationHelpersBlockDisabledNoDownloadPathAndDifferentSongCandidates() {
        val cfgA = MusicSourceConfig("src_a", "Source A", "https://a.example.invalid", "/search", "/play", "/download", null)
        val cfgB = MusicSourceConfig("src_b", "Source B", "https://b.example.invalid", "/search", "/play", "/download", null)
        val cfgNoDl = MusicSourceConfig("src_nodl", "No Download", "https://nodl.example.invalid", "/search", "/play", null, null)
        val enabled = MusicSourceSelection(configs = listOf(cfgA, cfgB, cfgNoDl))
        val isrc = "CNA112345678"
        val trackA = Track(
            cfgA.trackId("1")!!, "晴天", "周杰伦", "叶惠美", "4:29",
            durationMs = 269_000L, source = TrackSource.Imported, downloadable = true, isrc = isrc)
        val trackNoDl = Track(
            cfgNoDl.trackId("1")!!, "晴天", "周杰伦", "叶惠美", "4:29",
            durationMs = 269_000L, source = TrackSource.Imported, downloadable = true, isrc = isrc)

        assertTrue(canAttemptPrimaryDownload(trackA, cfgA, enabled))
        assertFalse(canSourceDownload(enabled, cfgNoDl))
        assertFalse("无 downloadPath 必须拦截", canAttemptPrimaryDownload(trackNoDl, cfgNoDl, enabled))
        assertFalse(canEnqueueAuthorizedDownload(trackNoDl, trackNoDl, enabled, allowCrossFallback = false, targetSourceId = null))
        assertFalse(canEnqueueAuthorizedDownload(trackNoDl, trackNoDl, enabled, allowCrossFallback = false, targetSourceId = cfgNoDl.id))

        val removedSource = MusicSourceSelection(configs = listOf(cfgB, cfgNoDl))
        assertFalse("已删除音源必须拦截", canEnqueueAuthorizedDownload(trackA, trackA, removedSource, false, null))
        assertFalse(canEnqueueAuthorizedDownload(trackA, trackA, removedSource, false, targetSourceId = cfgA.id))

        val disabledSource = enabled.copy(disabledUnlockedBuiltins = setOf(cfgA.id))
        assertFalse("停用音源必须拦截", canAttemptPrimaryDownload(trackA, cfgA, disabledSource))
        assertFalse(canEnqueueAuthorizedDownload(trackA, trackA, disabledSource, false, null))
        assertFalse(canEnqueueAuthorizedDownload(trackA, trackA, disabledSource, false, targetSourceId = cfgA.id))

        val candidateSame = Track(
            cfgB.trackId("9")!!, "晴天", "周杰伦", "叶惠美", "4:29",
            durationMs = 269_400L, source = TrackSource.Imported, downloadable = true, isrc = isrc)
        val candidateDifferent = Track(
            cfgB.trackId("10")!!, "七里香", "周杰伦", "七里香", "4:59",
            durationMs = 299_000L, source = TrackSource.Imported, downloadable = true, isrc = "CNB987654321")
        assertTrue(canDownloadMatchedCandidate(trackA, candidateSame, cfgB, enabled))
        assertTrue(canEnqueueAuthorizedDownload(trackA, candidateSame, enabled, allowCrossFallback = false, targetSourceId = null))
        assertFalse("候选自身不可下载必须拦截", canDownloadMatchedCandidate(trackA, candidateSame.copy(downloadable = false), cfgB, enabled))
        assertFalse("候选源无 downloadPath 必须拦截", canDownloadMatchedCandidate(trackA, candidateSame, cfgNoDl, enabled))
        assertFalse("异曲候选必须拦截", canDownloadMatchedCandidate(trackA, candidateDifferent, cfgB, enabled))
        assertFalse(canEnqueueAuthorizedDownload(trackA, candidateDifferent, enabled, allowCrossFallback = false, targetSourceId = null))
        assertFalse(canEnqueueAuthorizedDownload(trackA, candidateDifferent, enabled, allowCrossFallback = false, targetSourceId = cfgB.id))
        assertTrue(trackA.downloadable)
    }

    // ---------- C. 评审 17 连接检测与搜索解析一致性 ----------

    @Test
    fun connectionEvaluationAndPageParserAgreeAcrossFiveResponseShapes() {
        val source = MusicSourceConfig("src_c", "Source C", "https://search.example.invalid", "/v1/search", "/v1/play", "/v1/download", "/v1/recording")
        data class Case(val label: String, val rawJson: String, val pageExists: Boolean, val trackCount: Int, val nextPage: Int?)
        val cases = listOf(
            Case("正常分页", """{"items":[{"id":"1","title":"晴天","artist":"周杰伦","durationMs":269000,"downloadable":true},{"id":"2","title":"七里香","artist":"周杰伦","durationMs":299000}],"nextPage":1}""", true, 2, 1),
            Case(label = "合法空列表", rawJson = """{"items":[]}""", pageExists = true, trackCount = 0, nextPage = null),
            Case(label = "缺 items 数组", rawJson = """{"nextPage":1,"data":[]}""", pageExists = false, trackCount = 0, nextPage = null),
            Case("非空全部无效条目", """{"items":[{"id":"","title":"空 ID"},{"title":"缺 ID"},{"id":"3"}]}""", false, 0, null),
            Case("部分有效部分无效", """{"items":[{"id":"v1","title":"有效一","artist":"A","durationMs":180000},{"id":"","title":"无效"},{"id":"v2","title":"有效二"}]}""", true, 2, null),
        )
        for (case in cases) {
            val page = ImportedMusicSource.parsePageRaw(source, "晴天", 0, case.rawJson)
            val result = ImportedMusicSource.evaluateConnectionResponse(source, case.rawJson, elapsedMs = 15L, statusCode = 200)
            assertEquals(case.label, case.pageExists, page != null)
            assertEquals(case.label, case.trackCount, page?.tracks?.size ?: 0)
            assertEquals(case.label, case.nextPage, page?.nextPage)
            assertEquals(case.label, case.pageExists, result.ok)
            assertTrue(case.label, result.reachable)
            assertEquals(case.label, case.pageExists, result.searchable)
            assertEquals(case.label, case.trackCount, result.parsedTrackCount)
            assertFalse(case.label, result.playbackVerified)
            assertEquals(case.label, 15L, result.elapsedMs)
            assertEquals(case.label, 200, result.statusCode)
            if (case.pageExists) assertNull(case.label, result.errorKind)
            else assertEquals(case.label, HttpErrorKind.ParseError, result.errorKind)
        }
    }

    @Test
    fun openCatalogParsersTreatLegalEmptyAsNonNullAndAllInvalidNonEmptyAsNull() {
        val emptyG = OpenCatalogParsers.parseOpenGSearch("""{"data":[]}""", "piano", 0, 20)
        assertNotNull("合法空 G 列表不是解析失败", emptyG)
        assertTrue(emptyG!!.tracks.isEmpty())
        assertNull(emptyG.nextPage)

        val emptyH = OpenCatalogParsers.parseOpenHSearch("[]", "breeze", 0, 20)
        assertNotNull("合法空 H 列表不是解析失败", emptyH)
        assertTrue(emptyH!!.tracks.isEmpty())
        assertNull(emptyH.nextPage)

        val invalidG = OpenCatalogParsers.parseOpenGSearch(
            """{"data":[{"id":"bad id","title":"非法 ID"},{"id":"ok1","title":"不可流式","is_streamable":false},{"id":"ok2","title":"   "},{"id":"../bad","title":"非法路径"}]}""",
            "piano", 0, 20,
        )
        assertNull("非空但全部无效的 G 结果必须为 null", invalidG)
        assertNull(OpenCatalogParsers.parseOpenGSearch("""{"items":[]}""", "piano", 0, 20))

        val invalidH = OpenCatalogParsers.parseOpenHSearch(
            """[{"upload_id":"u1","upload_name":"无文件","files":[]},{"upload_id":"u2","upload_name":"非 HTTPS","files":[{"download_url":"http://ccmixter.org/a.mp3"}]},{"upload_id":"bad id","upload_name":"非法 ID","files":[{"download_url":"https://ccmixter.org/a.mp3"}]},{"upload_id":"u3","upload_name":"   ","files":[{"download_url":"https://ccmixter.org/a.mp3"}]}]""",
            "breeze", 0, 20,
        )
        assertNull("非空但全部无效的 H 结果必须为 null", invalidH)
        assertNull(OpenCatalogParsers.parseOpenHSearch("{}", "breeze", 0, 20))
    }

    // ---------- D. 评审 08 & 5 份配置样本 ----------

    @Test
    fun musicSourceConfigParseAcceptsFiveSamplesAndRejectsInvalidVersionIdAndDotPaths() {
        val templateJson = """{"version":1,"id":"my-catalog","name":"示例曲库服务","baseUrl":"https://music.example.com","searchPath":"/v1/search","playPath":"/v1/play","downloadPath":"/v1/download","recordingPath":"/v1/recording"}"""
        val parsed = MusicSourceConfig.parse(templateJson)
        assertNotNull("原模板必须通过", parsed)
        assertEquals(
            MusicSourceConfig("my-catalog", "示例曲库服务", "https://music.example.com", "/v1/search", "/v1/play", "/v1/download", "/v1/recording", null),
            parsed,
        )

        val missingName = MusicSourceConfig.parse(
            sourceJson(idJson = "\"no-name\"", nameJson = null, downloadPathJson = null, recordingPathJson = null))
        assertNotNull("缺 name 样本通过", missingName)
        assertEquals("缺失 name 折为空串", "", missingName!!.name)
        assertNull(missingName.downloadPath)
        assertNull(missingName.recordingPath)

        val emptyName = MusicSourceConfig.parse(sourceJson(idJson = "\"empty-name\"", nameJson = "\"\""))
        assertNotNull("空 name 样本通过", emptyName)
        assertEquals("", emptyName!!.name)
        val blankName = MusicSourceConfig.parse(sourceJson(idJson = "\"blank-name\"", nameJson = "\"   \""))
        assertNotNull("空白 name 样本通过", blankName)
        assertEquals("空白 name 裁剪为空串", "", blankName!!.name)

        val extra = MusicSourceConfig.parse(sourceJson(idJson = "\"extra-ok\"", nameJson = "\"未知字段\"", extra = "\"unknownExtra\":{\"nested\":[1,2,3]},\"futureFlag\":true"))
        assertNotNull("未知 extra 字段静默忽略且通过", extra)
        assertEquals("extra-ok", extra!!.id)
        assertEquals("未知字段", extra.name)
        assertEquals("/v1/search", extra.searchPath)

        val externalSourceUrl = MusicSourceConfig.parse(sourceJson(idJson = "\"ext-meta\"", sourceUrlJson = "\"https://attacker.example.invalid/source.json\""))
        assertNotNull("外部 JSON 带 sourceUrl 可解析但不得采信", externalSourceUrl)
        assertNull("外部配置 sourceUrl 必须忽略", externalSourceUrl!!.sourceUrl)
        val externalHttpSourceUrl = MusicSourceConfig.parse(sourceJson(idJson = "\"ext-http\"", sourceUrlJson = "\"http://attacker.example.invalid/source.json\""))
        assertNotNull(externalHttpSourceUrl)
        assertNull(externalHttpSourceUrl!!.sourceUrl)

        val localSourceUrl = MusicSourceConfig.parse(
            sourceJson(idJson = "\"local-meta\"", sourceUrlJson = "\"https://music.example.com/source.json\""), allowLocalMetadata = true)
        assertNotNull(localSourceUrl)
        assertEquals("https://music.example.com/source.json", localSourceUrl!!.sourceUrl)
        val localInvalidUrl = MusicSourceConfig.parse(
            sourceJson(idJson = "\"local-bad\"", sourceUrlJson = "\"javascript:alert(1)\""), allowLocalMetadata = true)
        assertNotNull(localInvalidUrl)
        assertNull(localInvalidUrl!!.sourceUrl)

        assertNull("version 字符串 \"1\" 必须拒绝", MusicSourceConfig.parse(sourceJson(versionJson = "\"1\"")))
        assertNull("id=null 必须拒绝", MusicSourceConfig.parse(sourceJson(idJson = "null")))
        assertNull("缺 id 必须拒绝", MusicSourceConfig.parse(sourceJson(idJson = null)))

        val badPaths = listOf("a.b", "/a/./b", "/a/../b", "/.", "/..", "//a", "/a//b")
        for (badPath in badPaths) {
            val quoted = "\"$badPath\""
            assertNull("searchPath=$badPath 必须拒绝", MusicSourceConfig.parse(sourceJson(searchPathJson = quoted)))
            assertNull("playPath=$badPath 必须拒绝", MusicSourceConfig.parse(sourceJson(playPathJson = quoted)))
            assertNull("downloadPath=$badPath 必须拒绝", MusicSourceConfig.parse(sourceJson(downloadPathJson = quoted)))
            assertNull("recordingPath=$badPath 必须拒绝", MusicSourceConfig.parse(sourceJson(recordingPathJson = quoted)))
        }
    }

    @Test
    fun fetchRemoteBytesWithRedirectsRequireHttpsRejectsHttpDowngradeAndTooManyHops() {
        val openedPlain = mutableListOf<String>()
        val plain = MusicSourcePrefs.fetchRemoteBytesWithRedirects(
            initialUrl = "http://remote.example.invalid/source.json", limit = 32 * 1024, requireHttps = true,
            open = { url ->
                openedPlain += url.toExternalForm()
                FakeHttpConnection(url, HttpURLConnection.HTTP_OK, body = "{}".toByteArray())
            },
            dnsResolver = publicDns,
        )
        assertNull("requireHttps=true 时 http:// 首次链接必须被拒", plain)
        assertTrue("首次链接被拒前不得建立连接", openedPlain.isEmpty())

        val openedDowngrade = mutableListOf<String>()
        val downgrade = MusicSourcePrefs.fetchRemoteBytesWithRedirects(
            initialUrl = "https://remote.example.invalid/start.json", limit = 32 * 1024, requireHttps = true,
            open = { url ->
                openedDowngrade += url.toExternalForm()
                if (openedDowngrade.size == 1) {
                    FakeHttpConnection(url, 302, headers = mapOf("Location" to "http://remote.example.invalid/plain.json"))
                } else {
                    FakeHttpConnection(url, HttpURLConnection.HTTP_OK, body = "should-not-open".toByteArray())
                }
            },
            dnsResolver = publicDns,
        )
        assertNull("https→http 降级重定向必须被拒", downgrade)
        assertEquals(listOf("https://remote.example.invalid/start.json"), openedDowngrade)

        var redirectOpens = 0
        val tooMany = MusicSourcePrefs.fetchRemoteBytesWithRedirects(
            initialUrl = "https://remote.example.invalid/hop0.json", limit = 32 * 1024, requireHttps = true,
            open = { url ->
                redirectOpens += 1
                FakeHttpConnection(url, 302, headers = mapOf("Location" to "/hop$redirectOpens.json"))
            },
            dnsResolver = publicDns,
        )
        assertNull("超过 5 跳重定向必须被拒", tooMany)
        assertEquals("最多处理 5 次跳转，第 6 次 3xx 即终止", 6, redirectOpens)

        val openedSuccess = mutableListOf<String>()
        val payload = """{"version":1,"id":"redirect-ok"}""".toByteArray()
        val success = MusicSourcePrefs.fetchRemoteBytesWithRedirects(
            initialUrl = "https://remote.example.invalid/first.json", limit = 32 * 1024, requireHttps = true,
            open = { url ->
                openedSuccess += url.toExternalForm()
                if (openedSuccess.size == 1) {
                    FakeHttpConnection(url, 302, headers = mapOf("Location" to "https://remote.example.invalid/final.json"))
                } else {
                    FakeHttpConnection(url, HttpURLConnection.HTTP_OK, body = payload)
                }
            },
            dnsResolver = publicDns,
        )
        assertNotNull("正常 https 重定向应成功", success)
        assertArrayEquals(payload, success!!.bytes)
        assertEquals("https://remote.example.invalid/final.json", success.finalUrl)
        assertFalse(success.usedHttpOrDowngrade)
        assertEquals(
            listOf("https://remote.example.invalid/first.json", "https://remote.example.invalid/final.json"),
            openedSuccess,
        )
    }

    private fun sourceJson(
        versionJson: String = "1",
        idJson: String? = "\"my-catalog\"",
        nameJson: String? = "\"示例曲库服务\"",
        baseUrlJson: String = "\"https://music.example.com\"",
        searchPathJson: String = "\"/v1/search\"",
        playPathJson: String = "\"/v1/play\"",
        downloadPathJson: String? = "\"/v1/download\"",
        recordingPathJson: String? = "\"/v1/recording\"",
        sourceUrlJson: String? = null,
        extra: String = "",
    ): String = buildString {
        append("{")
        append("\"version\":$versionJson,")
        if (idJson != null) append("\"id\":$idJson,")
        if (nameJson != null) append("\"name\":$nameJson,")
        append("\"baseUrl\":$baseUrlJson,")
        append("\"searchPath\":$searchPathJson,")
        append("\"playPath\":$playPathJson")
        if (downloadPathJson != null) append(",\"downloadPath\":$downloadPathJson")
        if (recordingPathJson != null) append(",\"recordingPath\":$recordingPathJson")
        if (sourceUrlJson != null) append(",\"sourceUrl\":$sourceUrlJson")
        if (extra.isNotEmpty()) append(",$extra")
        append("}")
    }
}
