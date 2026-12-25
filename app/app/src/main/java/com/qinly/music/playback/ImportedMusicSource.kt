package com.qinly.music.playback

import com.qinly.music.data.BackupJson
import com.qinly.music.data.MusicSourceConfig
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.data.normalizedIsrc
import java.net.URLEncoder

/**
 * 自定义 v1 JSON 音源客户端（纯 Kotlin JSON 解析，零 org.json 桩依赖，连接检测与真实搜索共用同一解析逻辑）。
 */
internal object ImportedMusicSource {
    private const val PAGE_SIZE = 30
    private const val MAX_RESPONSE_CHARS = 1024 * 1024

    @Volatile var lastFailure: HttpOutcome.Failure? = null
        private set

    suspend fun search(source: MusicSourceConfig, query: String, page: Int): MusicSearchPage? {
        val raw = requestRaw(source.origin + source.searchPath + "?q=${encode(query)}&page=$page&limit=$PAGE_SIZE")
            ?: return null
        return parsePageRaw(source, query, page, raw)
    }

    suspend fun link(source: MusicSourceConfig, path: String, id: String): String? =
        requestRaw(source.origin + path + "?id=${encode(id)}")?.let(::parseLinkRaw)

    suspend fun recording(source: MusicSourceConfig, isrc: String): Track? {
        val path = source.recordingPath ?: return null
        val root = requestRaw(source.origin + path + "?isrc=${encode(isrc)}")?.let(BackupJson::parseObject)
            ?: return null
        @Suppress("UNCHECKED_CAST")
        val row = root["item"] as? Map<String, Any?> ?: return null
        return parseTrackMap(source, row)
    }

    /** 发送一次最小查询验证自定义 v1 音源连通性，严格复用 [parsePageRaw] 确保连接检测与真实搜索判定一致。 */
    suspend fun testConnection(source: MusicSourceConfig): ConnectionTestResult {
        val url = source.origin + source.searchPath + "?q=music&page=0&limit=1"
        val outcome = QinlyHttp.getText(
            url = url,
            headers = mapOf("Accept" to "application/json"),
            connectTimeoutMs = 8_000,
            readTimeoutMs = 8_000,
            maxBytes = MAX_RESPONSE_CHARS,
            followRedirects = false,
            allowHttp = false,
            allowPrivateHosts = false,
            retryOnce = false,
            breaker = null,
        )
        return when (outcome) {
            is HttpOutcome.Failure -> ConnectionTestResult(
                ok = false,
                elapsedMs = outcome.elapsedMs,
                statusCode = outcome.statusCode,
                errorKind = outcome.kind,
                detail = outcome.detail,
                reachable = false,
                searchable = false,
                parsedTrackCount = 0,
                playbackVerified = false,
            )
            is HttpOutcome.Ok -> evaluateConnectionResponse(
                source = source,
                rawJson = outcome.value,
                elapsedMs = outcome.elapsedMs,
                statusCode = outcome.statusCode,
            )
        }
    }

    /** 供纯 JVM 单测直测的连接检测判定（与 [search] 共用 [parsePageRaw]，区分可达、可搜索与已解析，绝不把 200 当作可播）。 */
    internal fun evaluateConnectionResponse(
        source: MusicSourceConfig,
        rawJson: String,
        elapsedMs: Long = 0L,
        statusCode: Int = 200,
    ): ConnectionTestResult {
        val page = parsePageRaw(source, query = "music", page = 0, rawJson = rawJson)
        val ok = page != null
        return ConnectionTestResult(
            ok = ok,
            elapsedMs = elapsedMs,
            statusCode = statusCode,
            errorKind = if (ok) null else HttpErrorKind.ParseError,
            reachable = statusCode in 200..299,
            searchable = ok,
            parsedTrackCount = page?.tracks?.size ?: 0,
            playbackVerified = false,
        )
    }

    internal fun parseLinkRaw(rawJson: String): String? {
        val root = BackupJson.parseObject(rawJson) ?: return null
        val url = (root["url"] as? String)?.trim() ?: return null
        return MusicSourceConfig.httpsUri(url)?.toASCIIString()
    }

    /** 统一搜索分页解析：缺 items 数组或全部条目无效均返回 null；合法空列表与部分有效返回有效页。 */
    internal fun parsePageRaw(
        source: MusicSourceConfig,
        query: String,
        page: Int,
        rawJson: String,
    ): MusicSearchPage? {
        val root = BackupJson.parseObject(rawJson) ?: return null
        val rows = root["items"] as? List<*> ?: return null
        val candidates = rows.take(PAGE_SIZE).mapNotNull { entry ->
            @Suppress("UNCHECKED_CAST")
            val row = entry as? Map<String, Any?> ?: return@mapNotNull null
            val track = parseTrackMap(source, row) ?: return@mapNotNull null
            SearchHit(track, original = row["original"] as? Boolean)
        }
        if (candidates.isEmpty() && rows.isNotEmpty()) return null
        val rawNextPage = (root["nextPage"] as? Number)?.toInt() ?: -1
        val nextPage = rawNextPage.takeIf { it > page && candidates.isNotEmpty() }
        return MusicSearchPage(SearchRanking.rank(candidates, query), nextPage)
    }

    private fun parseTrackMap(source: MusicSourceConfig, row: Map<String, Any?>): Track? {
        val id = (row["id"] as? String)?.let(source::trackId) ?: return null
        val title = (row["title"] as? String)?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val durationMs = (row["durationMs"] as? Number)?.toLong()?.takeIf { it in 1..86_400_000L } ?: 0L
        val seconds = durationMs / 1000
        val duration = if (durationMs <= 0) "--:--" else "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
        val downloadableFlag = (row["downloadable"] as? Boolean) ?: true
        return Track(
            id = id,
            title = title.take(300),
            artist = (row["artist"] as? String).orEmpty().take(300),
            album = (row["album"] as? String).orEmpty().take(300),
            duration = duration,
            durationMs = durationMs,
            source = TrackSource.Imported,
            artworkUrl = (row["artworkUrl"] as? String)?.trim()
                ?.let(MusicSourceConfig::httpsUri)?.toASCIIString(),
            downloadable = source.downloadPath != null && downloadableFlag,
            isrc = (row["isrc"] as? String).orEmpty().normalizedIsrc(),
        )
    }

    private suspend fun requestRaw(url: String): String? {
        val outcome = QinlyHttp.getText(
            url = url,
            headers = mapOf("Accept" to "application/json"),
            connectTimeoutMs = 8_000,
            readTimeoutMs = 8_000,
            maxBytes = MAX_RESPONSE_CHARS,
            followRedirects = false,
            allowHttp = false,
            allowPrivateHosts = false,
            retryOnce = true,
            breaker = QinlyHttp.sourceBreaker,
        )
        return when (outcome) {
            is HttpOutcome.Ok -> {
                lastFailure = null
                if (BackupJson.parseObject(outcome.value) != null) {
                    outcome.value
                } else {
                    lastFailure = HttpOutcome.Failure(HttpErrorKind.ParseError, outcome.statusCode, elapsedMs = outcome.elapsedMs)
                    null
                }
            }
            is HttpOutcome.Failure -> {
                lastFailure = outcome
                null
            }
        }
    }

    private fun encode(text: String) = URLEncoder.encode(text, "UTF-8")
}
