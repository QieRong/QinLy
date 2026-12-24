package com.qinly.music.playback

import com.qinly.music.data.Track
import java.text.Normalizer
import kotlin.math.log10

internal data class SearchHit(
    val track: Track, val plays: Long = 0, val relevance: Int = 0, val original: Boolean? = null,
)

internal object SearchRanking {
    private val variantGroups = listOf(
        // 覆盖独立词 dj 以及括号内连写 (DJCandy 版) / DJxxx版，同时用前瞻/后顾避免误伤 Adjacent/Budget。
        Regex("""(?i)(?<![a-z])(?:dj(?![a-z])|dj[a-z0-9\u4e00-\u9fa5]{1,16}(?=\s*版)|remix|bootleg|edit|mix|mash[ -]?(?:up|boot))(?![a-z])|[(（【\[]\s*(?i)dj|混音|串烧"""),
        Regex("""(?i)(?<![a-z])live(?![a-z])|现场|演唱会"""),
        Regex("""(?i)(?<![a-z])cover(?![a-z])|翻唱|翻自|女声|男声|童声"""),
        Regex("""(?i)(?<![a-z])(?:instrumental|karaoke|ktv)(?![a-z])|翻奏|伴奏|纯音乐|钢琴"""),
        Regex("""(?i)\d+(?:\.\d+)?\s*[x×]|倍速|慢放|加速"""),
        Regex("""铃声|片段|抖音|助眠|冥想|氛围"""),
        Regex("""重录|重生版"""),
    )
    private val nonMusicNoise = Regex(
        """搬运|卡祖笛|口琴|唢呐|二胡|古筝|笛子|演奏曲|原声大碟|说书|评书|有声书?|相声|小品|播客|背景音|红白机|(?i)fc\s*游戏|游戏机"""
    )
    private val coverCredit = Regex("""(?i)(?:cover\s*[:：]|翻自\s*[:：]?|翻奏\s*[:：])\s*([^()（）\[\]【】]+)""")
    private val suffix = Regex("""\s*[（(\[【][^）)\]】]*[）)\]】]\s*$""")
    private val artistSeparator = Regex("""[&＆、,，/／;；]|\s+(?i:feat\.?|ft\.?)\s+""")
    private val tokenSeparator = Regex("""[\s\-—–_·•,，、/／|]+""")
    private val latinPrefix = Regex("""^[a-zA-Z.\s]+(?=\p{IsHan})""")
    private val audioSeries = Regex("助眠|减压俱乐部")

    fun append(existing: List<Track>, incoming: List<Track>): List<Track> {
        val ids = existing.mapTo(hashSetOf(), Track::id)
        val recordings = existing.mapNotNullTo(hashSetOf(), ::recording)
        return existing + incoming.filter { track ->
            ids.add(track.id) && (recording(track)?.let(recordings::add) ?: true)
        }
    }

    private data class Recording(
        val title: String,
        val artist: String,
        val durationMs: Long,
        val version: String,
    )

    private fun recording(track: Track): Recording? {
        if (track.durationMs <= 0 || track.artist.isBlank()) return null
        // Live/remix labels in the album can distinguish two otherwise identical rows.
        val edition = key(track.album).takeIf { variantGroups.any { it.containsMatchIn(track.album) } }.orEmpty()
        return Recording(key(track.title), key(track.artist), track.durationMs, edition)
    }

    internal fun splitTokens(query: String): List<String> =
        query.trim()
            .split(tokenSeparator)
            .map(::key)
            .filter(String::isNotEmpty)
            .distinct()

    /** 为多词查询生成最多 2 条补召回词（倒序词优先），用于主召回被高频噪音词淹没时兜底捞回原唱。 */
    internal fun buildRecallQueries(query: String): List<String> {
        val rawParts = query.trim().split(tokenSeparator).map(String::trim).filter(String::isNotEmpty)
        if (rawParts.size < 2) return emptyList()
        val reversed = rawParts.asReversed().joinToString(" ")
        val out = mutableListOf<String>()
        if (reversed != query.trim()) out += reversed
        if (rawParts.size == 2) {
            val last = rawParts.last()
            if (last.length >= 2 && last !in out) out += last
        }
        return out.take(2)
    }

    /** 判断候选集中是否已出现足够多的多词双命中曲目，避免无需补召回时发多余请求。 */
    internal fun hasStrongMultiTokenMatch(hits: List<SearchHit>, query: String, minCount: Int = 3): Boolean {
        val tokens = splitTokens(query)
        if (tokens.size < 2) return true
        val matched = hits.count { hit ->
            val artists = artistKeys(hit.track.artist)
            val title = key(hit.track.title)
            val base = key(baseTitle(hit.track.title))
            isCrossFieldMatch(tokens, artists, title, base) || tokens.all { title.contains(it) || base.contains(it) }
        }
        return matched >= minCount
    }

    /** 判断某条候选是否至少覆盖了给定多词查询的全部 token（用于过滤单 token 宽召回结果）。 */
    internal fun matchesAllQueryTokens(track: Track, query: String): Boolean {
        val tokens = splitTokens(query)
        if (tokens.isEmpty()) return true
        val artists = artistKeys(track.artist)
        val title = key(track.title)
        val base = key(baseTitle(track.title))
        val album = key(track.album)
        return tokens.all { token ->
            title.contains(token) || base.contains(token) || album.contains(token) || matchesArtist(token, artists)
        }
    }

    fun rank(hits: List<SearchHit>, query: String): List<Track> {
        val queryKey = key(query)
        if (queryKey.isEmpty()) return append(emptyList(), hits.map(SearchHit::track))
        val wanted = variantGroups.indices.filter { variantGroups[it].containsMatchIn(query) }
        val wantsNoise = nonMusicNoise.containsMatchIn(query)
        val wantsLongAudio = 0 in wanted || 5 in wanted
        val coreRaw = wanted.fold(query) { text, index -> variantGroups[index].replace(text, " ") }
        val coreQuery = key(coreRaw).ifEmpty { queryKey }
        val tokens = splitTokens(coreRaw).ifEmpty { splitTokens(query) }

        val credits = hits.asSequence()
            .filter { key(baseTitle(it.track.title)) == queryKey }
            .mapNotNull { coverCredit.find(it.track.title)?.groupValues?.get(1)?.let(::key) }
            .filter { it.length >= 2 }
            .groupingBy { it }.eachCount()
        val inferredCredit = credits.maxByOrNull { it.value }?.key
            ?.takeIf { best -> credits.values.count { it == credits.getValue(best) } == 1 }

        val scored = hits.map { hit ->
            val track = hit.track
            val artists = artistKeys(track.artist)
            val title = key(track.title)
            val base = key(baseTitle(track.title))
            val album = key(track.album)
            val artistMatch = queryKey in artists
            val combinedMatch = artists.any { artist ->
                artist.length >= 2 && (queryKey == artist + title || queryKey == title + artist ||
                    (base.isNotEmpty() && (queryKey == artist + base || queryKey == base + artist)))
            }
            val crossFieldMatch = tokens.size >= 2 && isCrossFieldMatch(tokens, artists, title, base)
            val allTokensInTitle = tokens.size >= 2 && tokens.all { title.contains(it) || base.contains(it) }
            val missingAnyToken = tokens.size >= 2 && tokens.any { token ->
                !title.contains(token) && !base.contains(token) && !album.contains(token) && !matchesArtist(token, artists)
            }
            val titleStartsWithQueryToken = crossFieldMatch && tokens.any { token ->
                !matchesArtist(token, artists) && (base.startsWith(token) || title.startsWith(token))
            }

            val version = variantGroups.indices.filter {
                variantGroups[it].containsMatchIn(track.title) || variantGroups[it].containsMatchIn(track.album)
            }
            val isNoise = !wantsNoise && (
                nonMusicNoise.containsMatchIn(track.title) ||
                    nonMusicNoise.containsMatchIn(track.artist) ||
                    nonMusicNoise.containsMatchIn(track.album)
                )

            val originalWeight = if (wanted.isEmpty() && (combinedMatch || crossFieldMatch || artistMatch || base == coreQuery)) {
                when (hit.original) {
                    true -> 65
                    false -> -25
                    null -> 0
                }
            } else 0

            val matchScore = when {
                combinedMatch -> 160
                crossFieldMatch -> 130 + if (titleStartsWithQueryToken) 15 else 0
                artistMatch -> if (artistSeparator.containsMatchIn(track.artist)) 110 else 122
                title == queryKey -> 32
                base == coreQuery -> 27
                allTokensInTitle -> 40
                title.contains(coreQuery) -> 16
                else -> 0
            } + if (missingAnyToken) -55 else 0

            val versionScore = when {
                wanted.isNotEmpty() && version.any(wanted::contains) -> 45
                version.isNotEmpty() || audioSeries.containsMatchIn(track.artist) -> -36
                else -> 0
            } + if (isNoise) -48 else 0

            val durationScore = when {
                track.durationMs in 1L until 60_000L -> if (artistMatch || combinedMatch || crossFieldMatch) -32 else -65
                track.durationMs in 60_000L until 90_000L -> -22
                track.durationMs in 90_000L..420_000L -> 12
                !wantsLongAudio && track.durationMs > 1_200_000L -> -80
                !wantsLongAudio && track.durationMs > 600_000L -> -45
                else -> 0
            }

            val score = matchScore + versionScore + durationScore +
                (if (inferredCredit in artists && base == queryKey) 74 else 0) +
                (if (track.album.isNotBlank() && album == title) 4 else 0) +
                (if (hit.plays > 0) (log10(hit.plays.toDouble()) * 4).toInt().coerceAtMost(24) else 0) +
                hit.relevance.coerceIn(0, 100) / 20 + originalWeight
            track to score
        }
        return append(emptyList(), scored.sortedByDescending { it.second }.map { it.first })
    }

    private fun isCrossFieldMatch(tokens: List<String>, artists: Set<String>, title: String, base: String): Boolean {
        if (tokens.size < 2 || artists.isEmpty()) return false
        val artistTokens = tokens.filter { matchesArtist(it, artists) }
        if (artistTokens.isEmpty()) return false
        val remaining = tokens.filterNot { it in artistTokens }
        if (remaining.isEmpty()) return false
        return remaining.all { token -> title.contains(token) || base.contains(token) }
    }

    private fun matchesArtist(token: String, artists: Set<String>): Boolean =
        token in artists || (token.length >= 2 && artists.any { artist ->
            artist.contains(token) || (artist.length >= 2 && token.contains(artist))
        })

    private fun baseTitle(title: String): String = title.replace(suffix, "")

    private fun artistKeys(artist: String): Set<String> =
        artist.split(artistSeparator).flatMap { listOf(key(it), key(it.replace(latinPrefix, ""))) }
            .filter(String::isNotEmpty).toSet()

    private fun key(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .filter(Char::isLetterOrDigit).lowercase()
}
