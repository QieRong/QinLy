package com.qinly.music.playback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/** 使用实际的查询、分轨序列化与解析；只替换网络、缓存存储与时钟。 */
class LyricLookupTest {
    private var now = 1_000L
    private val lookup = LyricLookup { now }
    private var enabled = true
    private var cache: TrackLyrics? = null
    private val writes = mutableListOf<TrackLyrics>()
    private val published = mutableListOf<TrackLyrics>()
    private val translation = LyricNeeds(reading = false, translation = true)
    private val reading = LyricNeeds(reading = true, translation = false)
    private val original = Lyrics.fromEmbedded("[00:01.101]Blue hill\n[00:03.234]Quiet sea")
    private val translated = TrackLyrics(listOf(
        original.timed[0].copy(translation = "蓝山"),
        original.timed[1].copy(translation = "静海"),
    ))
    private val unexpected: LyricSource = { error("不应继续访问歌词源") }

    private fun roundTrip(lyrics: TrackLyrics): TrackLyrics {
        val tracks = lyrics.cacheTracks()
        return Lyrics.fromEmbedded(Lyrics.encodeTracks(tracks.primary, tracks.romaji, tracks.translated))
    }

    private suspend fun resolve(
        vararg sources: LyricSource,
        base: TrackLyrics? = null,
        needs: LyricNeeds = translation,
        key: String = "song",
    ) = lookup.resolve(
        key, base, needs,
        read = { cache },
        save = {
            writes.add(it)
            cache = roundTrip(it)
        },
        enabled = { enabled },
        sources = sources.toList(),
        onAvailable = { published.add(it) },
    )

    @Test
    fun originalOnlyCacheIsPublishedImmediatelyThenEnrichedAndReused() = runBlocking {
        cache = original
        val result = resolve({ score ->
            assertEquals(listOf(original), published)
            assertEquals(2, checkNotNull(score)(translated))
            LyricResponse(translated)
        }, unexpected)
        assertEquals(translated, result)
        assertEquals(listOf(original, translated), published)
        assertEquals(translated, cache)
        assertEquals(translated, resolve(unexpected))
        assertEquals(listOf(translated), writes)
    }

    @Test
    fun sourceWithOnlyOriginalDoesNotHideLaterTranslationOrChangeItsTiming() = runBlocking {
        val offset = TrackLyrics(translated.timed.map { it.copy(timeMs = it.timeMs + 650) })
        val result = resolve(
            { score -> assertNull(score); LyricResponse(original) },
            { score ->
                assertEquals(2, checkNotNull(score)(offset))
                LyricResponse(offset)
            },
            unexpected,
        )
        assertEquals(translated, result)
        assertEquals(listOf(original, translated), published)
        assertEquals(translated, cache)
    }

    @Test
    fun partiallyTranslatedCacheRetainsItsOwnFirstLine() = runBlocking {
        val first = original.timed.first().copy(texts = listOf("Blue hill", "蓝色的小山"))
        cache = TrackLyrics(listOf(first, original.timed.last()))
        val result = resolve({ score ->
            assertEquals(1, checkNotNull(score)(translated))
            LyricResponse(translated)
        })
        assertEquals(TrackLyrics(listOf(first, translated.timed.last())), result)
        assertEquals(result, cache)
    }

    @Test
    fun localTextManualTranslationAndTimestampsNeverEnterTheNetworkCache() = runBlocking {
        val base = TrackLyrics(listOf(
            LyricLine(831, listOf("Blue hill!", "我写的译文")),
            LyricLine(2_504, listOf("Quiet sea.")),
        ))
        val expected = TrackLyrics(listOf(base.timed.first(), base.timed.last().copy(translation = "静海")))
        assertEquals(expected, resolve({ LyricResponse(translated) }, base = base))
        assertEquals(listOf(base, expected), published)
        assertEquals(listOf(translated), writes)
        assertEquals(translated, cache)
        assertEquals(expected, resolve(unexpected, base = base))
    }

    @Test
    fun japaneseReadingAndTranslationFillDifferentGapsAcrossSources() = runBlocking {
        val first = LyricLine(1_012, listOf("青い", "蓝色"))
        val last = LyricLine(1_089, listOf("空"), romaji = "sora")
        val base = TrackLyrics(listOf(first, last))
        val roma = TrackLyrics(listOf(
            first.copy(texts = listOf("青い"), romaji = "a o i"),
            last.copy(romaji = "so ra"),
        ))
        val other = TrackLyrics(listOf(
            roma.timed.first().copy(translation = "蓝"),
            roma.timed.last().copy(translation = "天空"),
        ))
        val result = resolve(
            { score -> assertEquals(1, checkNotNull(score)(roma)); LyricResponse(roma) },
            { score -> assertEquals(1, checkNotNull(score)(other)); LyricResponse(other) },
            unexpected,
            base = base, needs = LyricNeeds(true, true),
        )
        assertEquals(TrackLyrics(listOf(first.copy(romaji = "a o i"), last.copy(translation = "天空"))), result)
        assertEquals(other, cache)
    }

    @Test
    fun cacheRoundTripKeepsMillisecondPrecisionAndIndependentAuxiliaryTracks() {
        val rows = TrackLyrics(listOf(
            LyricLine(1_001, listOf("山", "Mountain"), romaji = "saan1"),
            LyricLine(1_009, listOf("海"), romaji = "hoi2", translation = "Sea"),
            LyricLine(1_013, listOf("天")),
        ))
        val tracks = rows.cacheTracks()
        assertEquals("[00:01.009]Sea", tracks.translated)
        assertEquals("[00:01.001]saan1\n[00:01.009]hoi2", tracks.romaji)
        assertEquals(rows, roundTrip(rows))
    }

    @Test
    fun noAuxiliaryOrDifferentOriginalLeavesLocalLyricsUntouched() = runBlocking {
        val wrong = TrackLyrics(translated.timed.map { it.copy(texts = listOf("Different song")) })
        val result = resolve(
            { LyricResponse(original) },
            { score -> assertEquals(0, checkNotNull(score)(wrong)); LyricResponse(wrong) },
            { LyricResponse(null) },
            base = original,
        )
        assertEquals(original, result)
        assertEquals(listOf(original), published)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun untimedManualTextIsNeverReplacedByAnAutomaticTimeline() = runBlocking {
        val manual = TrackLyrics(emptyList(), listOf("自选歌词，无时间轴"))
        cache = translated
        assertEquals(manual, resolve(unexpected, base = manual))
        assertTrue(writes.isEmpty())
    }

    @Test
    fun disabledNetworkCanOnlyReadTheCache() = runBlocking {
        enabled = false
        assertNull(resolve(unexpected))
        cache = original
        assertEquals(original, resolve(unexpected))
        cache = translated
        assertEquals(translated, resolve(unexpected, base = original))
        assertTrue(writes.isEmpty())
    }

    @Test
    fun disablingNetworkWhileWaitingDiscardsLateResults() = runBlocking {
        cache = original
        val result = resolve({ enabled = false; LyricResponse(translated) }, unexpected)
        assertEquals(original, result)
        assertEquals(listOf(original), published)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun offlineOrTimeoutIsRetriedImmediatelyEvenIfAnotherSourceHasOnlyOriginal() = runBlocking {
        val offline: LyricSource = { LyricResponse(null, completed = false) }
        assertEquals(original, resolve(offline, { LyricResponse(original) }))
        assertEquals(translated, resolve({ LyricResponse(translated) }))
        assertEquals(translated, cache)
    }

    @Test
    fun completedMissIsThrottledUntilExpiryOrExplicitClear() = runBlocking {
        val miss: LyricSource = { LyricResponse(null) }
        cache = original
        assertEquals(original, resolve(miss))
        now += 15 * 60_000L - 1
        assertEquals(original, resolve(unexpected))
        now++
        var retried = false
        assertEquals(original, resolve({ retried = true; LyricResponse(null) }))
        assertTrue(retried)
        assertEquals(original, resolve(unexpected))
        lookup.forget("song") { cache = null }
        assertNull(cache)
        assertEquals(translated, resolve({ LyricResponse(translated) }))
    }

    @Test
    fun clearingDiskCacheCannotHideTheOriginalUntilTheNextExpiry() = runBlocking {
        cache = original
        assertEquals(original, resolve({ LyricResponse(null) }))
        cache = null
        assertEquals(translated, resolve({ LyricResponse(translated) }))
    }

    @Test
    fun aMissForTranslationDoesNotBlockNewlyRequestedReading() = runBlocking {
        val base = Lyrics.fromEmbedded("[00:01.00]空")
        val romanized = TrackLyrics(listOf(base.timed.single().copy(romaji = "sora")))
        assertEquals(base, resolve({ LyricResponse(null) }, base = base))
        assertEquals(romanized, resolve({ LyricResponse(romanized) }, base = base, needs = reading))
    }

    @Test
    fun replacingSelectedLyricsBypassesOldMissAndReplacesIncompatibleNetworkCache() = runBlocking {
        val stale = Lyrics.fromEmbedded("[00:01.00]Another version")
        cache = stale
        assertEquals(stale, resolve({ LyricResponse(null) }, base = stale))
        assertEquals(translated, resolve({ LyricResponse(translated) }, base = original))
        assertEquals(translated, cache)
        enabled = false
        assertEquals(translated, resolve(unexpected, base = original))
    }

    @Test
    fun cancelledSongCannotPublishOrCacheALateNonCancellableResponse() = runBlocking {
        lateinit var pending: Continuation<LyricResponse>
        val old = async(start = CoroutineStart.UNDISPATCHED) {
            resolve({ suspendCoroutine { pending = it } }, unexpected, key = "old")
        }
        old.cancel()
        pending.resume(LyricResponse(translated))
        withTimeout(5_000) { old.join() }
        assertTrue(old.isCancelled)
        assertTrue(published.isEmpty())
        assertTrue(writes.isEmpty())
        assertEquals(original, resolve({ LyricResponse(original) }, key = "new"))
        assertEquals(listOf(original), published)
    }

    @Test
    fun tenSimultaneousLookupsShareOneRequestAndOneWrite() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var requests = 0
        val source: LyricSource = {
            requests++
            gate.await()
            LyricResponse(translated)
        }
        val calls = List(10) { async(start = CoroutineStart.UNDISPATCHED) { resolve(source) } }
        assertEquals(1, requests)
        gate.complete(Unit)
        assertEquals(List(10) { translated }, withTimeout(5_000) { calls.awaitAll() })
        assertEquals(1, requests)
        assertEquals(listOf(translated), writes)
    }
}
