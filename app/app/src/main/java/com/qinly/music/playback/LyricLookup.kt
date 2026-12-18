package com.qinly.music.playback

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 显示开关控制补查。已有内容始终保留，包括同一时间戳内的第二行译文。 */
internal data class LyricNeeds(val reading: Boolean, val translation: Boolean) {
    fun missing(lines: List<LyricLine>): Int = lines.sumOf { line ->
        val needsReading = reading && line.romaji.isNullOrBlank() &&
            line.primaryText.any { it.isLetter() && it.code > 0x024F }
        val needsTranslation = translation && line.effectiveTranslation == null && line.primaryText.any(Char::isLetter)
        (if (needsReading) 1 else 0) + (if (needsTranslation) 1 else 0)
    }
}

/** 一个来源可以返回部分结果。连接失败、限流、超时不能当作已查明无词。 */
internal data class LyricResponse(val lyrics: TrackLyrics?, val completed: Boolean = true)
internal typealias LyricScore = (TrackLyrics) -> Int
internal typealias LyricSource = suspend (LyricScore?) -> LyricResponse

/** 仍用原有三轨缓存键，独立保存音译和译文，避免二次读取时再次合行。 */
internal fun TrackLyrics.cacheTracks(): OnlineLyricsProviders.MultiTrackLrc {
    fun track(value: (LyricLine) -> String?) = Lyrics.formatTimedLrc(timed.mapNotNull { line ->
        value(line)?.takeIf(String::isNotBlank)?.let { LyricLine(line.timeMs, listOf(it)) }
    })
    return OnlineLyricsProviders.MultiTrackLrc(
        Lyrics.formatTimedLrc(timed.map { it.copy(translation = null) }),
        track { it.romaji }, track { it.translation },
    )
}

internal class LyricLookup(private val clock: () -> Long) {
    private val locks = Array(32) { Mutex() }
    private data class Attempt(val needs: LyricNeeds, val baseHash: Int, val cacheHash: Int, val until: Long)
    private val attempts = object : LinkedHashMap<String, Attempt>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Attempt>) = size > 128
    }

    private fun lock(key: String) = locks[key.hashCode() and (locks.size - 1)]

    suspend fun forget(key: String, clear: () -> Unit) = lock(key).withLock {
        synchronized(attempts) { attempts.remove(key) }
        clear()
    }

    suspend fun resolve(
        key: String,
        base: TrackLyrics?,
        needs: LyricNeeds,
        read: () -> TrackLyrics?,
        save: (TrackLyrics) -> Unit,
        enabled: () -> Boolean,
        sources: List<LyricSource>,
        normalize: (String) -> String = { it },
        onAvailable: suspend (TrackLyrics) -> Unit = {},
    ): TrackLyrics? = lock(key).withLock {
        // 快速切歌取消排队请求；同曲的前后台请求进锁后重读缓存，互不覆盖手动内容。
        currentCoroutineContext().ensureActive()
        fun combine(original: TrackLyrics?, other: TrackLyrics?): TrackLyrics? {
            if (other == null) return original
            if (original == null || original.timed.isEmpty() && other.timed.isNotEmpty()) return other
            val lines = Lyrics.mergeAuxFrom(original.timed, other.timed, normalize)
            return if (lines == original.timed) original else original.copy(timed = lines)
        }
        if (base != null && base.timed.isEmpty()) return@withLock base
        var online = read()
        var shown = combine(base, online)
        suspend fun publish() {
            currentCoroutineContext().ensureActive()
            shown?.let { onAvailable(it) }
        }
        publish()
        val previous = synchronized(attempts) { attempts[key] }
        val baseHash = base.hashCode()
        if (!enabled() || (previous != null && previous.needs == needs &&
                previous.baseHash == baseHash && previous.cacheHash == online.hashCode() &&
                previous.until > clock())) return@withLock shown

        var completed = true
        for (source in sources) {
            currentCoroutineContext().ensureActive()
            val original = shown?.takeIf { it.timed.isNotEmpty() }
            val missing = original?.let { needs.missing(it.timed) }
            if (missing == 0 || !enabled()) return@withLock shown
            val score: LyricScore? = if (original == null) null else { candidate ->
                checkNotNull(missing) - needs.missing(checkNotNull(combine(original, candidate)).timed)
            }
            val result = source(score)
            currentCoroutineContext().ensureActive()
            if (!enabled()) return@withLock shown
            completed = completed && result.completed
            val hit = result.lyrics ?: continue
            val next = combine(shown, hit)
            if (next == shown) continue
            shown = next
            // 单独维护网络原文，用户手写的原文、时间轴和辅助行只参与显示。
            val cached = if (base == null) next else {
                val merged = combine(online, hit)
                // 旧缓存与本地正文不一致时，仅保留可重放本次补全的网络版本。
                if (combine(base, merged) == next) merged else hit
            }
            if (cached != null && online != cached) {
                currentCoroutineContext().ensureActive()
                save(cached)
                online = cached
            }
            publish()
        }
        val remaining = shown?.timed.orEmpty()
        if (completed && (remaining.isEmpty() || needs.missing(remaining) > 0)) {
            synchronized(attempts) { attempts[key] = Attempt(needs, baseHash, online.hashCode(), clock() + 15 * 60_000L) }
        }
        shown
    }
}
