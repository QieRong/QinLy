package com.qinly.music.playback

import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlin.math.abs

internal fun rankRecordingCandidates(
    target: Track,
    candidates: List<Track>,
    maxDurationDiffMs: Long = 5_000L,
    requireExactTitleWhenRelaxed: Boolean = false,
): List<Track> {
    val normTitle = normalizeMatchKey(target.title)
    if (normTitle.isEmpty()) return emptyList()
    val targetArtists = splitArtists(target.artist)
    val targetVersion = LyricVersion(target.title, target.artist, target.album)
    val scored = mutableListOf<Pair<Track, Int>>()
    for (cand in candidates) {
        if (!cand.downloadable && cand.source == TrackSource.Local) continue
        val candTitle = normalizeMatchKey(cand.title)
        val titleExact = candTitle == normTitle
        val titleContains = !titleExact && (candTitle.contains(normTitle) || normTitle.contains(candTitle))
        if (!titleExact && !titleContains) continue
        if (targetVersion.hasTitleConflict(cand.title)) continue
        val diffMs = if (target.durationMs > 0L && cand.durationMs > 0L) abs(target.durationMs - cand.durationMs) else 0L
        if (target.durationMs > 0L && cand.durationMs > 0L && diffMs > maxDurationDiffMs) continue
        if (requireExactTitleWhenRelaxed && diffMs > 5_000L && !titleExact) continue
        val candArtists = splitArtists(cand.artist)
        val artistOverlap = targetArtists.isEmpty() || candArtists.isEmpty() ||
            targetArtists.any { ta -> candArtists.any { ca -> ca == ta || ca.contains(ta) || ta.contains(ca) } }
        if (!artistOverlap) continue
        var score = if (titleExact) 100 else 60
        if (targetArtists.isNotEmpty() && candArtists.isNotEmpty() &&
            targetArtists.any { it in candArtists }
        ) score += 35
        if (target.durationMs > 0L && cand.durationMs > 0L) {
            score += when {
                diffMs <= 1500L -> 25
                diffMs <= 3000L -> 15
                diffMs <= 5000L -> 5
                else -> -10
            }
        }
        scored += cand to score
    }
    return scored.sortedByDescending { it.second }.map { it.first }
}

private fun normalizeMatchKey(raw: String): String =
    raw.lowercase().replace(Regex("""[\s\-_()（）\[\]【】·.,，。'"!?！？/]+"""), "")

private fun splitArtists(raw: String): Set<String> =
    raw.split('/', '&', '、', ',', '，', ';')
        .map { normalizeMatchKey(it) }
        .filter { it.isNotEmpty() }
        .toSet()
