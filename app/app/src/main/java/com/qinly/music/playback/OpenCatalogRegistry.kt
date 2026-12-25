package com.qinly.music.playback

import com.qinly.music.data.MusicSourceConfig
import com.qinly.music.data.OpenCatalogCatalog
import java.net.URI
import java.net.URLEncoder

/**
 * 公开开放扩展源（音源 G / 音源 H）无状态调度与请求头提供器：
 * 全链路经由 QinlyHttp 发起 HTTPS 请求，严守离线拦截与私网校验，且绝不泄露真实平台名/域名。
 */
internal object OpenCatalogRegistry {
    private const val PAGE_SIZE = 20
    private const val MAX_RESPONSE_BYTES = 1024 * 1024
    private const val APP_NAME = "Qinly"

    fun supportedQualities(sourceId: String): List<Quality> = when (sourceId) {
        OpenCatalogCatalog.OPEN_G.id -> listOf(Quality.NORMAL, Quality.HIGH)
        OpenCatalogCatalog.OPEN_H.id -> listOf(Quality.NORMAL, Quality.HIGH, Quality.LOSSLESS)
        else -> listOf(Quality.NORMAL)
    }

    /** 仅对确需站点来源校验的公开直链补充必要 Referer，跨域跳转由 QinlyHttp.headersForHop 隔离。 */
    fun streamHeadersFor(url: String): Map<String, String> {
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull().orEmpty()
        return if (host == "ccmixter.org" || host.endsWith(".ccmixter.org")) {
            mapOf("Referer" to "https://ccmixter.org/")
        } else {
            emptyMap()
        }
    }

    suspend fun search(source: MusicSourceConfig, query: String, page: Int): MusicSearchPage? {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || page < 0) return null
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val offset = page * PAGE_SIZE
        return when (source.id) {
            OpenCatalogCatalog.OPEN_G.id -> {
                val url = "${source.origin}${source.searchPath}?query=$encoded&limit=$PAGE_SIZE&offset=$offset&app_name=$APP_NAME"
                val outcome = fetchJson(url, readTimeoutMs = 12_000)
                if (outcome !is HttpOutcome.Ok) return null
                OpenCatalogParsers.parseOpenGSearch(outcome.value, trimmed, page, PAGE_SIZE, source)
            }
            OpenCatalogCatalog.OPEN_H.id -> {
                val url = "${source.origin}${source.searchPath}?f=json&search=$encoded&limit=$PAGE_SIZE&offset=$offset"
                val outcome = fetchJson(url, readTimeoutMs = 18_000)
                if (outcome !is HttpOutcome.Ok) return null
                OpenCatalogParsers.parseOpenHSearch(outcome.value, trimmed, page, PAGE_SIZE, source)
            }
            else -> null
        }
    }

    suspend fun resolveAudioUrl(source: MusicSourceConfig, remoteId: String, quality: Quality): String? {
        return when (source.id) {
            OpenCatalogCatalog.OPEN_G.id -> OpenCatalogParsers.buildOpenGStreamUrl(remoteId, source)
            OpenCatalogCatalog.OPEN_H.id -> {
                val encoded = URLEncoder.encode(remoteId.trim(), "UTF-8")
                if (encoded.isEmpty()) return null
                val url = "${source.origin}${source.playPath}?f=json&ids=$encoded"
                val outcome = fetchJson(url, readTimeoutMs = 18_000)
                if (outcome !is HttpOutcome.Ok) return null
                OpenCatalogParsers.resolveOpenHStreamFromJson(outcome.value, quality)
            }
            else -> null
        }
    }

    suspend fun testConnection(source: MusicSourceConfig): ConnectionTestResult {
        val url = when (source.id) {
            OpenCatalogCatalog.OPEN_G.id -> "${source.origin}${source.searchPath}?query=piano&limit=1&app_name=$APP_NAME"
            OpenCatalogCatalog.OPEN_H.id -> "${source.origin}${source.searchPath}?f=json&search=piano&limit=1"
            else -> return ConnectionTestResult(ok = false, elapsedMs = 0L, errorKind = HttpErrorKind.ParseError)
        }
        val outcome = QinlyHttp.getText(
            url = url,
            headers = mapOf("Accept" to "application/json"),
            connectTimeoutMs = 10_000,
            readTimeoutMs = if (source.id == OpenCatalogCatalog.OPEN_H.id) 18_000 else 12_000,
            maxBytes = MAX_RESPONSE_BYTES,
            followRedirects = true,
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
            )
            is HttpOutcome.Ok -> {
                val page = when (source.id) {
                    OpenCatalogCatalog.OPEN_G.id ->
                        OpenCatalogParsers.parseOpenGSearch(outcome.value, "piano", 0, 1, source)
                    OpenCatalogCatalog.OPEN_H.id ->
                        OpenCatalogParsers.parseOpenHSearch(outcome.value, "piano", 0, 1, source)
                    else -> null
                }
                val valid = page != null
                ConnectionTestResult(
                    ok = valid,
                    elapsedMs = outcome.elapsedMs,
                    statusCode = outcome.statusCode,
                    errorKind = if (valid) null else HttpErrorKind.ParseError,
                    reachable = outcome.statusCode in 200..299,
                    searchable = valid,
                    parsedTrackCount = page?.tracks?.size ?: 0,
                    playbackVerified = false,
                )
            }
        }
    }

    private suspend fun fetchJson(url: String, readTimeoutMs: Int): HttpOutcome<String> = QinlyHttp.getText(
        url = url,
        headers = mapOf("Accept" to "application/json"),
        connectTimeoutMs = 10_000,
        readTimeoutMs = readTimeoutMs,
        maxBytes = MAX_RESPONSE_BYTES,
        followRedirects = true,
        allowHttp = false,
        allowPrivateHosts = false,
        retryOnce = true,
        breaker = QinlyHttp.sourceBreaker,
    )
}
