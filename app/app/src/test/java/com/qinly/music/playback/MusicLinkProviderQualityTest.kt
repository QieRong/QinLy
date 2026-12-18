package com.qinly.music.playback

import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.ui.components.isQualityFallbackTo128k
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 验证 MusicLinkProvider / OnlineMusicSources / Downloader 的 Quality 四档透传与异常兜底。
 * 复用工程既有 JUnit 4 + kotlinx.coroutines.runBlocking，不引入新测试框架。
 */
class MusicLinkProviderQualityTest {

    /** 记录每次 playUrl / downloadUrl 调用参数的测试桩。 */
    private class RecordingProvider(
        private val urlBuilder: (String, Quality) -> String? = { id, q -> "https://cdn.example/$id/${q.name.lowercase()}" },
    ) : MusicLinkProvider {
        val playCalls = mutableListOf<Pair<String, Quality>>()
        val downloadCalls = mutableListOf<Pair<String, Quality>>()

        override suspend fun playUrl(id: String, quality: Quality): String? {
            playCalls += id to quality
            return urlBuilder(id, quality)
        }

        override suspend fun downloadUrl(id: String, quality: Quality): String? {
            downloadCalls += id to quality
            return super.downloadUrl(id, quality)
        }
    }

    private fun kuwoTrack(id: String = "kuwo:123456", downloadable: Boolean = true) = Track(
        id = id,
        title = "晴天",
        artist = "周杰伦",
        album = "叶惠美",
        duration = "4:29",
        durationMs = 269_000L,
        source = TrackSource.Kuwo,
        downloadable = downloadable,
    )

    @Test
    fun qualityLow_passesLowToProvider() = runBlocking {
        val provider = RecordingProvider()
        val url = Downloader.resolveDownloadUrl(
            track = kuwoTrack("kuwo:1001"),
            quality = Quality.LOW,
            kuwoPrimary = { null },
            provider = provider,
        )
        assertEquals("https://cdn.example/kuwo:1001/low", url)
        assertEquals(listOf("kuwo:1001" to Quality.LOW), provider.downloadCalls)
        assertEquals(listOf("kuwo:1001" to Quality.LOW), provider.playCalls)
        assertEquals("&br=128", YinyueSource.suffix(Quality.LOW))
    }

    @Test
    fun qualityNormal_passesNormalToProvider() = runBlocking {
        val provider = RecordingProvider()
        val url = Downloader.resolveDownloadUrl(
            track = kuwoTrack("kuwo:1002"),
            quality = Quality.NORMAL,
            kuwoPrimary = { null },
            provider = provider,
        )
        assertEquals("https://cdn.example/kuwo:1002/normal", url)
        assertEquals(listOf("kuwo:1002" to Quality.NORMAL), provider.downloadCalls)
        assertEquals(listOf("kuwo:1002" to Quality.NORMAL), provider.playCalls)
        assertEquals("", YinyueSource.suffix(Quality.NORMAL))
    }

    @Test
    fun qualityHigh_passesHighToProvider() = runBlocking {
        val provider = RecordingProvider()
        val url = Downloader.resolveDownloadUrl(
            track = kuwoTrack("kuwo:1003"),
            quality = Quality.HIGH,
            kuwoPrimary = { null },
            provider = provider,
        )
        assertEquals("https://cdn.example/kuwo:1003/high", url)
        assertEquals(listOf("kuwo:1003" to Quality.HIGH), provider.downloadCalls)
        assertEquals(listOf("kuwo:1003" to Quality.HIGH), provider.playCalls)
        assertEquals("&br=320", YinyueSource.suffix(Quality.HIGH))
    }

    @Test
    fun qualityLossless_passesLosslessToProvider() = runBlocking {
        val provider = RecordingProvider()
        val url = Downloader.resolveDownloadUrl(
            track = kuwoTrack("kuwo:1004"),
            quality = Quality.LOSSLESS,
            kuwoPrimary = { null },
            provider = provider,
        )
        assertEquals("https://cdn.example/kuwo:1004/lossless", url)
        assertEquals(listOf("kuwo:1004" to Quality.LOSSLESS), provider.downloadCalls)
        assertEquals(listOf("kuwo:1004" to Quality.LOSSLESS), provider.playCalls)
        assertEquals("&br=320&flac=1", YinyueSource.suffix(Quality.LOSSLESS))
    }

    @Test
    fun defaultQualityMatchesPreChangeHighForDownloadAndNormalForPlay() = runBlocking {
        val downloadProvider = RecordingProvider()
        val downloadUrl = Downloader.resolveDownloadUrl(
            track = kuwoTrack("kuwo:2001"),
            kuwoPrimary = { null },
            provider = downloadProvider,
        )
        assertEquals("https://cdn.example/kuwo:2001/high", downloadUrl)
        assertEquals(Quality.HIGH, Downloader.DEFAULT_QUALITY)
        assertEquals(listOf("kuwo:2001" to Quality.HIGH), downloadProvider.downloadCalls)

        val playProvider = RecordingProvider()
        val playUrl = OnlineMusicSources.resolvePlayUrl(
            track = kuwoTrack("kuwo:2002"),
            kuwoPrimary = { null },
            fallback = playProvider,
        )
        assertEquals("https://cdn.example/kuwo:2002/normal", playUrl)
        assertEquals(listOf("kuwo:2002" to Quality.NORMAL), playProvider.playCalls)
    }

    @Test
    fun providerExceptionIsSwallowedAndReturnsNull() = runBlocking {
        val brokenProvider = object : MusicLinkProvider {
            override suspend fun playUrl(id: String, quality: Quality): String? {
                throw IllegalStateException("模拟中转异常")
            }
        }
        val result = Downloader.resolveDownloadUrl(
            track = kuwoTrack("kuwo:3001"),
            quality = Quality.HIGH,
            kuwoPrimary = { null },
            provider = brokenProvider,
        )
        assertNull(result)
    }

    @Test
    fun primarySuccessOrNonDownloadableSkipsFallbackProvider() = runBlocking {
        val provider = RecordingProvider()
        val primaryUrl = Downloader.resolveDownloadUrl(
            track = kuwoTrack("kuwo:4001"),
            quality = Quality.LOSSLESS,
            kuwoPrimary = { "https://kuwo.example/direct.mp3" },
            provider = provider,
        )
        assertEquals("https://kuwo.example/direct.mp3", primaryUrl)
        assertTrue(provider.downloadCalls.isEmpty())

        val blockedUrl = Downloader.resolveDownloadUrl(
            track = kuwoTrack("kuwo:4002", downloadable = false),
            quality = Quality.HIGH,
            kuwoPrimary = { null },
            provider = provider,
        )
        assertNull(blockedUrl)
        assertTrue(provider.downloadCalls.isEmpty())
    }

    @Test
    fun kuwoDownload_mapsHighTo320kAndFallsBackTo128kWhen320kUnavailable() {
        assertEquals("320kmp3", KuwoSource.bitrateParam(Quality.HIGH))
        assertEquals("320kmp3", KuwoSource.bitrateParam(Quality.LOSSLESS))
        assertEquals("128kmp3", KuwoSource.bitrateParam(Quality.NORMAL))
        assertEquals("128kmp3", KuwoSource.bitrateParam(Quality.LOW))

        val requested = mutableListOf<String>()
        val fallbackUrl = KuwoSource.resolveDownloadUrl("474678847", Quality.HIGH) { br ->
            requested += br
            if (br == "320kmp3") """{"code":404,"msg":"unavailable"}"""
            else """{"code":200,"url":"https://kw.example/128k.mp3"}"""
        }
        assertEquals(listOf("320kmp3", "128kmp3"), requested)
        assertEquals("https://kw.example/128k.mp3", fallbackUrl)

        val direct320 = KuwoSource.resolveDownloadUrl("474678847", Quality.HIGH) { br ->
            if (br == "320kmp3") """{"code":200,"url":"https://kw.example/320k.mp3"}""" else null
        }
        assertEquals("https://kw.example/320k.mp3", direct320)

        assertEquals(Quality.LOSSLESS, Downloader.actualQualityFromBitrate(900_000))
        assertEquals(Quality.HIGH, Downloader.actualQualityFromBitrate(320_000))
        assertEquals(Quality.NORMAL, Downloader.actualQualityFromBitrate(128_000))
        assertEquals(Quality.LOW, Downloader.actualQualityFromBitrate(64_000))
        assertNull(Downloader.actualQualityFromBitrate(null))
    }

    @Test
    fun qualityFallbackLabelOnlyTriggersWhenHighDegradesBelowHigh() {
        val standard128 = Downloader.FileDetails(bitrateBps = 128_000, sizeBytes = 3_000_000L)
        val high320 = Downloader.FileDetails(bitrateBps = 320_000, sizeBytes = 7_500_000L)
        val unknown = Downloader.FileDetails(bitrateBps = null, sizeBytes = 3_000_000L)

        assertTrue(isQualityFallbackTo128k(Quality.HIGH, standard128))
        assertFalse(isQualityFallbackTo128k(Quality.HIGH, high320))
        assertFalse(isQualityFallbackTo128k(Quality.HIGH, unknown))
        assertFalse(isQualityFallbackTo128k(Quality.HIGH, null))
        assertFalse(isQualityFallbackTo128k(Quality.NORMAL, standard128))
    }
}
