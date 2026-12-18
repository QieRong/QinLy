package com.qinly.music.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.URLConnection
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext
import kotlin.random.Random

/** 结构化网络错误分类：供界面与诊断明确区分 HTTP 状态、超时、无网络、重定向拒绝与体积越界。 */
internal enum class HttpErrorKind {
    HttpError,
    Timeout,
    Network,
    RedirectBlocked,
    PrivateHostBlocked,
    TooLarge,
    ParseError,
    CircuitOpen,
    Cancelled,
}

internal sealed interface HttpOutcome<out T> {
    data class Ok<T>(
        val value: T,
        val statusCode: Int,
        val elapsedMs: Long,
        val finalUrl: String,
    ) : HttpOutcome<T>

    data class Failure(
        val kind: HttpErrorKind,
        val statusCode: Int? = null,
        val detail: String? = null,
        val elapsedMs: Long = 0L,
    ) : HttpOutcome<Nothing>
}

/** 按来源域名隔离的轻量熔断器：连续失败达阈值后冷却，到期自动放行一次试探，主动取消不计故障。 */
internal class HostCircuitBreaker(
    private val failureThreshold: Int = 3,
    private val cooldownMs: Long = 60_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class Entry(
        var consecutiveFailures: Int = 0,
        var openedUntilMs: Long = 0L,
    )

    private val entries = ConcurrentHashMap<String, Entry>()

    fun allow(host: String): Boolean {
        val key = host.lowercase(Locale.ROOT)
        val entry = entries[key] ?: return true
        return synchronized(entry) {
            entry.openedUntilMs == 0L || clock() >= entry.openedUntilMs
        }
    }

    fun recordSuccess(host: String) {
        val key = host.lowercase(Locale.ROOT)
        val entry = entries[key] ?: return
        synchronized(entry) {
            entry.consecutiveFailures = 0
            entry.openedUntilMs = 0L
        }
    }

    fun recordFailure(host: String) {
        val key = host.lowercase(Locale.ROOT)
        val entry = entries.computeIfAbsent(key) { Entry() }
        synchronized(entry) {
            entry.consecutiveFailures += 1
            if (entry.consecutiveFailures >= failureThreshold) {
                entry.openedUntilMs = clock() + cooldownMs
            }
        }
    }

    fun reset(host: String? = null) {
        if (host == null) entries.clear()
        else entries.remove(host.lowercase(Locale.ROOT))
    }
}

/**
 * 零依赖轻量 HTTP 客户端策略层（基于 HttpURLConnection）：
 * - 统一超时、UA、流式响应上限、逐跳安全重定向与单次带抖动重试；
 * - 跨主机重定向自动剥离认证/Cookie 头，并支持默认拦截私网与环回地址（测试环境可显式放行）。
 */
internal object QinlyHttp {
    const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    const val DEFAULT_MAX_BYTES = 1024 * 1024
    const val MAX_REDIRECT_HOPS = 5

    val sourceBreaker = HostCircuitBreaker()

    private val sensitiveHeaders = setOf("authorization", "cookie", "proxy-authorization")

    /** 校验单跳 URL 安全性：合法 scheme、非空主机、无 userinfo、合法端口，可选拦截私网/环回目标。 */
    internal fun validateUrl(
        rawUrl: String,
        allowHttp: Boolean = true,
        allowPrivateHosts: Boolean = false,
    ): HttpErrorKind? {
        val uri = try {
            URI(rawUrl.trim())
        } catch (_: Exception) {
            return HttpErrorKind.RedirectBlocked
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return HttpErrorKind.RedirectBlocked
        val schemeOk = scheme == "https" || (allowHttp && scheme == "http")
        if (!schemeOk) return HttpErrorKind.RedirectBlocked
        val host = uri.host?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (host.isEmpty()) return HttpErrorKind.RedirectBlocked
        if (uri.rawUserInfo != null) return HttpErrorKind.RedirectBlocked
        if (uri.port != -1 && uri.port !in 1..65535) return HttpErrorKind.RedirectBlocked
        if (!allowPrivateHosts && isPrivateOrLoopbackHost(host)) {
            return HttpErrorKind.PrivateHostBlocked
        }
        return null
    }

    /** 判断主机名或 IP 字面量是否指向本机、链路本地或 RFC1918 私网地址。 */
    internal fun isPrivateOrLoopbackHost(rawHost: String): Boolean {
        val host = rawHost.trim().lowercase(Locale.ROOT).removePrefix("[").removeSuffix("]")
        if (host.isEmpty()) return true
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return true
        if (host == "::1" || host == "0:0:0:0:0:0:0:1" || host == "::") return true
        if (host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd")) return true
        val parts = host.split('.')
        if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
            val a = parts[0].toInt()
            val b = parts[1].toInt()
            return when {
                a == 0 || a == 10 || a == 127 -> true
                a == 169 && b == 254 -> true
                a == 172 && b in 16..31 -> true
                a == 192 && b == 168 -> true
                a == 100 && b in 64..127 -> true
                else -> false
            }
        }
        return false
    }

    /** 根据当前主机与跳转目标主机，计算跨主机重定向后应保留的请求头（剥离敏感凭据）。 */
    internal fun headersForHop(
        initialHost: String,
        targetHost: String,
        headers: Map<String, String>,
    ): Map<String, String> {
        if (initialHost.equals(targetHost, ignoreCase = true)) return headers
        return headers.filterKeys { it.lowercase(Locale.ROOT) !in sensitiveHeaders }
    }

    suspend fun getText(
        url: String,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = 8_000,
        readTimeoutMs: Int = 10_000,
        maxBytes: Int = DEFAULT_MAX_BYTES,
        followRedirects: Boolean = true,
        allowHttp: Boolean = true,
        allowPrivateHosts: Boolean = false,
        retryOnce: Boolean = true,
        breaker: HostCircuitBreaker? = null,
        open: (URL) -> URLConnection = URL::openConnection,
    ): HttpOutcome<String> {
        val bytesOutcome = getBytes(
            url = url,
            headers = headers,
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs,
            maxBytes = maxBytes,
            followRedirects = followRedirects,
            allowHttp = allowHttp,
            allowPrivateHosts = allowPrivateHosts,
            retryOnce = retryOnce,
            breaker = breaker,
            open = open,
        )
        return when (bytesOutcome) {
            is HttpOutcome.Ok -> HttpOutcome.Ok(
                value = String(bytesOutcome.value, Charsets.UTF_8),
                statusCode = bytesOutcome.statusCode,
                elapsedMs = bytesOutcome.elapsedMs,
                finalUrl = bytesOutcome.finalUrl,
            )
            is HttpOutcome.Failure -> bytesOutcome
        }
    }

    suspend fun getBytes(
        url: String,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = 8_000,
        readTimeoutMs: Int = 10_000,
        maxBytes: Int = DEFAULT_MAX_BYTES,
        followRedirects: Boolean = true,
        allowHttp: Boolean = true,
        allowPrivateHosts: Boolean = false,
        retryOnce: Boolean = true,
        breaker: HostCircuitBreaker? = null,
        open: (URL) -> URLConnection = URL::openConnection,
    ): HttpOutcome<ByteArray> = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val initialErr = validateUrl(url, allowHttp = allowHttp, allowPrivateHosts = allowPrivateHosts)
        if (initialErr != null) {
            return@withContext HttpOutcome.Failure(initialErr, detail = "Invalid target URL")
        }
        val initialHost = runCatching { URI(url).host.orEmpty() }.getOrDefault("")
        if (breaker != null && initialHost.isNotEmpty() && !breaker.allow(initialHost)) {
            return@withContext HttpOutcome.Failure(HttpErrorKind.CircuitOpen, detail = "Host cooling down")
        }
        val attempts = if (retryOnce) 2 else 1
        var lastFailure: HttpOutcome.Failure? = null
        for (attempt in 0 until attempts) {
            coroutineContext.ensureActive()
            val result = executeOnce(
                initialUrl = url,
                initialHost = initialHost,
                headers = headers,
                connectTimeoutMs = connectTimeoutMs,
                readTimeoutMs = readTimeoutMs,
                maxBytes = maxBytes,
                followRedirects = followRedirects,
                allowHttp = allowHttp,
                allowPrivateHosts = allowPrivateHosts,
                startMs = startMs,
                open = open,
            )
            when (result) {
                is HttpOutcome.Ok -> {
                    if (breaker != null && initialHost.isNotEmpty()) breaker.recordSuccess(initialHost)
                    return@withContext result
                }
                is HttpOutcome.Failure -> {
                    lastFailure = result
                    val retryable = result.kind == HttpErrorKind.Timeout ||
                        result.kind == HttpErrorKind.Network ||
                        (result.kind == HttpErrorKind.HttpError && (result.statusCode ?: 0) >= 500)
                    if (attempt + 1 < attempts && retryable) {
                        delay(180L + Random.nextLong(0L, 140L))
                        continue
                    }
                    if (breaker != null && initialHost.isNotEmpty() && result.kind != HttpErrorKind.Cancelled) {
                        breaker.recordFailure(initialHost)
                    }
                    return@withContext result
                }
            }
        }
        lastFailure ?: HttpOutcome.Failure(HttpErrorKind.Network)
    }

    private suspend fun executeOnce(
        initialUrl: String,
        initialHost: String,
        headers: Map<String, String>,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        maxBytes: Int,
        followRedirects: Boolean,
        allowHttp: Boolean,
        allowPrivateHosts: Boolean,
        startMs: Long,
        open: (URL) -> URLConnection,
    ): HttpOutcome<ByteArray> {
        var currentUrl = initialUrl
        for (hop in 0..MAX_REDIRECT_HOPS) {
            coroutineContext.ensureActive()
            val err = validateUrl(currentUrl, allowHttp = allowHttp, allowPrivateHosts = allowPrivateHosts)
            if (err != null) {
                return HttpOutcome.Failure(err, elapsedMs = System.currentTimeMillis() - startMs)
            }
            val parsedUrl = URL(currentUrl)
            val hopHeaders = headersForHop(initialHost, parsedUrl.host, headers)
            var conn: HttpURLConnection? = null
            try {
                conn = (open(parsedUrl) as HttpURLConnection).apply {
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", DEFAULT_USER_AGENT)
                    hopHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    if (!followRedirects || hop >= MAX_REDIRECT_HOPS) {
                        return HttpOutcome.Failure(
                            HttpErrorKind.RedirectBlocked,
                            statusCode = code,
                            elapsedMs = System.currentTimeMillis() - startMs,
                        )
                    }
                    val location = conn.getHeaderField("Location")?.trim().orEmpty()
                    if (location.isEmpty()) {
                        return HttpOutcome.Failure(
                            HttpErrorKind.RedirectBlocked,
                            statusCode = code,
                            elapsedMs = System.currentTimeMillis() - startMs,
                        )
                    }
                    currentUrl = URL(parsedUrl, location).toExternalForm()
                    continue
                }
                if (code !in 200..299) {
                    return HttpOutcome.Failure(
                        HttpErrorKind.HttpError,
                        statusCode = code,
                        elapsedMs = System.currentTimeMillis() - startMs,
                    )
                }
                val declared = conn.contentLengthLong
                if (declared > maxBytes.toLong()) {
                    return HttpOutcome.Failure(
                        HttpErrorKind.TooLarge,
                        statusCode = code,
                        elapsedMs = System.currentTimeMillis() - startMs,
                    )
                }
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                conn.inputStream.use { input ->
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buf)
                        if (read < 0) break
                        if (out.size() + read > maxBytes) {
                            return HttpOutcome.Failure(
                                HttpErrorKind.TooLarge,
                                statusCode = code,
                                elapsedMs = System.currentTimeMillis() - startMs,
                            )
                        }
                        out.write(buf, 0, read)
                    }
                }
                return HttpOutcome.Ok(
                    value = out.toByteArray(),
                    statusCode = code,
                    elapsedMs = System.currentTimeMillis() - startMs,
                    finalUrl = currentUrl,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: SocketTimeoutException) {
                return HttpOutcome.Failure(
                    HttpErrorKind.Timeout,
                    detail = e.message,
                    elapsedMs = System.currentTimeMillis() - startMs,
                )
            } catch (e: IOException) {
                return HttpOutcome.Failure(
                    HttpErrorKind.Network,
                    detail = e.message,
                    elapsedMs = System.currentTimeMillis() - startMs,
                )
            } finally {
                conn?.disconnect()
            }
        }
        return HttpOutcome.Failure(HttpErrorKind.RedirectBlocked, elapsedMs = System.currentTimeMillis() - startMs)
    }
}
