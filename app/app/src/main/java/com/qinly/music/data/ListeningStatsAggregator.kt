package com.qinly.music.data

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

internal enum class ListeningRange {
    Month,
    Last90Days,
    AllTime,
}

internal data class TrackListenStat(
    val trackId: String,
    val title: String,
    val artist: String,
    val playCount: Int,
    val totalMs: Long,
)

internal data class ArtistListenStat(
    val artist: String,
    val playCount: Int,
    val totalMs: Long,
    val trackCount: Int,
)

internal data class ListeningSummary(
    val totalPlays: Int = 0,
    val totalDurationMs: Long = 0L,
    val uniqueTracks: Int = 0,
    val uniqueArtists: Int = 0,
    val topTracks: List<TrackListenStat> = emptyList(),
    val topArtists: List<ArtistListenStat> = emptyList(),
    val hourBuckets: List<Int> = List(24) { 0 },
    val peakHour: Int? = null,
) {
    val isEmpty: Boolean get() = totalPlays == 0
    val totalMinutes: Long get() = (totalDurationMs + 30_000L) / 60_000L
}

/**
 * 纯 Kotlin 本机听歌统计聚合器（兼容 minSdk 24，零 `java.time` 与 `org.json` 依赖）。
 * 支持按「本月 / 近 90 天 / 累计 / 指定年份」统计播放次数、总时长、Top 曲目、Top 歌手与 24 小时活跃分布。
 */
internal object ListeningStatsAggregator {
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val MAX_TOP_TRACKS = 10
    private const val MAX_TOP_ARTISTS = 8

    fun aggregate(
        records: List<ListeningRecord>,
        range: ListeningRange,
        nowMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): ListeningSummary {
        val startBoundMs = when (range) {
            ListeningRange.Month -> startOfCurrentMonthMs(nowMs, timeZone)
            ListeningRange.Last90Days -> (nowMs - 90L * DAY_MS).coerceAtLeast(0L)
            ListeningRange.AllTime -> Long.MIN_VALUE
        }
        val filtered = records.filter { rec ->
            ListeningStatsStore.isValidRecord(rec) &&
                rec.startedAtMs >= startBoundMs &&
                rec.startedAtMs <= nowMs + DAY_MS
        }
        return summarize(filtered, timeZone)
    }

    /** 按自然年聚合（供年度回顾与单测使用）。 */
    fun aggregateYear(
        records: List<ListeningRecord>,
        year: Int,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): ListeningSummary {
        val cal = Calendar.getInstance(timeZone, Locale.ROOT)
        cal.set(year, Calendar.JANUARY, 1, 0, 0, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val startMs = cal.timeInMillis
        cal.set(year + 1, Calendar.JANUARY, 1, 0, 0, 0)
        val endMs = cal.timeInMillis
        val filtered = records.filter { rec ->
            ListeningStatsStore.isValidRecord(rec) &&
                rec.startedAtMs >= startMs &&
                rec.startedAtMs < endMs
        }
        return summarize(filtered, timeZone)
    }

    internal fun startOfCurrentMonthMs(nowMs: Long, timeZone: TimeZone): Long {
        val cal = Calendar.getInstance(timeZone, Locale.ROOT)
        cal.timeInMillis = nowMs
        cal.set(Calendar.DAY_OF_MONTH, 1)
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun summarize(
        records: List<ListeningRecord>,
        timeZone: TimeZone,
    ): ListeningSummary {
        if (records.isEmpty()) return ListeningSummary()
        var totalDuration = 0L
        val trackGroups = linkedMapOf<String, MutableList<ListeningRecord>>()
        val artistGroups = linkedMapOf<String, MutableList<ListeningRecord>>()
        val hours = IntArray(24)
        val cal = Calendar.getInstance(timeZone, Locale.ROOT)

        for (rec in records) {
            totalDuration += rec.listenedMs
            trackGroups.getOrPut(rec.trackId) { mutableListOf() }.add(rec)
            val artistKey = rec.artist.trim().ifBlank { "" }
            if (artistKey.isNotEmpty()) {
                artistGroups.getOrPut(artistKey.lowercase(Locale.ROOT)) { mutableListOf() }.add(rec)
            }
            cal.timeInMillis = rec.startedAtMs
            val hour = cal.get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)
            hours[hour]++
        }

        val topTracks = trackGroups.map { (id, list) ->
            val latest = list.maxBy { it.startedAtMs }
            TrackListenStat(
                trackId = id,
                title = latest.title,
                artist = latest.artist,
                playCount = list.size,
                totalMs = list.sumOf(ListeningRecord::listenedMs),
            )
        }.sortedWith(
            compareByDescending<TrackListenStat> { it.playCount }
                .thenByDescending { it.totalMs }
                .thenBy { it.title },
        ).take(MAX_TOP_TRACKS)

        val topArtists = artistGroups.values.map { list ->
            val displayArtist = list.maxBy { it.startedAtMs }.artist.trim()
            ArtistListenStat(
                artist = displayArtist,
                playCount = list.size,
                totalMs = list.sumOf(ListeningRecord::listenedMs),
                trackCount = list.mapTo(hashSetOf()) { it.trackId }.size,
            )
        }.sortedWith(
            compareByDescending<ArtistListenStat> { it.playCount }
                .thenByDescending { it.totalMs }
                .thenBy { it.artist },
        ).take(MAX_TOP_ARTISTS)

        var peakHour: Int? = null
        var peakCount = 0
        for (h in 0 until 24) {
            if (hours[h] > peakCount) {
                peakCount = hours[h]
                peakHour = h
            }
        }

        return ListeningSummary(
            totalPlays = records.size,
            totalDurationMs = totalDuration,
            uniqueTracks = trackGroups.size,
            uniqueArtists = artistGroups.size,
            topTracks = topTracks,
            topArtists = topArtists,
            hourBuckets = hours.toList(),
            peakHour = peakHour,
        )
    }
}
