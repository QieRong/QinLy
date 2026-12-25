package com.qinly.music.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.URLConnection
import java.net.UnknownHostException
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

    /** 判断主机名或 IP 字面量是否指向本机、链路本地或 RFC1918 私网地址（纯字面量，不触发网络 DNS）。 */
    internal fun isPrivateOrLoopbackHost(rawHost: String): Boolean {
        val cleaned = rawHost.trim().lowercase(Locale.ROOT).removePrefix("[").removeSuffix("]")
        val host = cleaned.substringBefore('%')
        if (host.isEmpty()) return true
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return true
        if (host.contains(':')) {
            return isPrivateOrLoopbackIpv6Literal(host)
        }
        val parts = host.split('.')
        if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
            return isPrivateIpv4(parts[0].toInt(), parts[1].toInt())
        }
        return false
    }

    private fun isPrivateIpv4(a: Int, b: Int): Boolean = when {
        a == 0 || a == 10 || a == 127 -> true
        a == 169 && b == 254 -> true
        a == 172 && b in 16..31 -> true
        a == 192 && b == 168 -> true
        a == 100 && b in 64..127 -> true
        a in 224..255 -> true
        else -> false
    }

    private fun isPrivateOrLoopbackIpv6Literal(host: String): Boolean {
        if (host == "::1" || host == "0:0:0:0:0:0:0:1" || host == "::" || host == "0:0:0:0:0:0:0:0") return true
        val firstHextet = host.substringBefore(':').toIntOrNull(16)
        if (firstHextet != null) {
            if ((firstHextet and 0xFE00) == 0xFC00) return true // fc00::/7 ULA
            if ((firstHextet and 0xFFC0) == 0xFE80) return true // fe80::/10 link-local
            if ((firstHextet and 0xFF00) == 0xFF00) return true // ff00::/8 multicast
        }
        // 处理 IPv4-mapped IPv6（::ffff:127.0.0.1 / 0:0:0:0:0:ffff:10.0.0.1 / ::ffff:7f00:1 等）
        val mappedPrefix = when {
            host.startsWith("::ffff:") -> host.removePrefix("::ffff:")
            host.startsWith("0:0:0:0:0:ffff:") -> host.removePrefix("0:0:0:0:0:ffff:")
            else -> null
        }
        if (mappedPrefix != null) {
            if (mappedPrefix.contains('.')) {
                val parts = mappedPrefix.split('.')
                if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
                    return isPrivateIpv4(parts[0].toInt(), parts[1].toInt())
                }
            } else {
                val hexParts = mappedPrefix.split(':')
                if (hexParts.size == 2) {
                    val hi = hexParts[0].toIntOrNull(16)
                    val lo = hexParts[1].toIntOrNull(16)
                    if (hi != null && lo != null && hi in 0..0xFFFF && lo in 0..0xFFFF) {
                        val a = (hi ushr 8) and 0xFF
                        val b = hi and 0xFF
                        return isPrivateIpv4(a, b)
                    }
                }
            }
            return true
        }
        return false
    }

    /** 校验已解析的 InetAddress 是否指向环回、私网、链路本地、CGNAT 或 IPv4-mapped 私网地址。 */
    internal fun isPrivateOrLoopbackAddress(address: InetAddress): Boolean {
        if (address.isLoopbackAddress ||
            address.isAnyLocalAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return true
        }
        val bytes = address.address
        if (address is Inet4Address && bytes.size == 4) {
            return isPrivateIpv4(bytes[0].toInt() and 0xFF, bytes[1].toInt() and 0xFF)
        }
        if (address is Inet6Address && bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if ((b0 and 0xFE) == 0xFC) return true // fc00::/7
            if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true // fe80::/10
            var isV4Mapped = true
            for (i in 0 until 10) {
                if (bytes[i].toInt() != 0) {
                    isV4Mapped = false
                    break
                }
            }
            if (isV4Mapped && (bytes[10].toInt() and 0xFF) == 0xFF && (bytes[11].toInt() and 0xFF) == 0xFF) {
                return isPrivateIpv4(bytes[12].toInt() and 0xFF, bytes[13].toInt() and 0xFF)
            }
        }
        return false
    }

    /**
     * IO 建连前 DNS 解析 IP 校验：拦截解析指向 127.0.0.1 / 10.x / 192.168.x / fc00::/7 等私网地址；
     * 解析与实际建连可能分离，仍存在 DNS 重绑定余留风险。支持注入 [dnsResolver] 便于离线纯 JVM 单测。
     */
    internal fun resolveAndValidateHost(
        host: String,
        allowPrivateHosts: Boolean = false,
        dnsResolver: (String) -> Array<InetAddress> = InetAddress::getAllByName,
    ): HttpErrorKind? {
        if (com.qinly.music.data.AppPrefs.networkDisabled) return HttpErrorKind.Network
        if (allowPrivateHosts) return null
        val cleaned = host.trim().lowercase(Locale.ROOT).removePrefix("[").removeSuffix("]")
        if (cleaned.isEmpty()) return HttpErrorKind.RedirectBlocked
        if (isPrivateOrLoopbackHost(cleaned)) return HttpErrorKind.PrivateHostBlocked
        val resolved = try {
            dnsResolver(cleaned)
        } catch (_: UnknownHostException) {
            return HttpErrorKind.Network
        } catch (_: SecurityException) {
            return HttpErrorKind.PrivateHostBlocked
        } catch (_: IllegalArgumentException) {
            return HttpErrorKind.RedirectBlocked
        }
        if (com.qinly.music.data.AppPrefs.networkDisabled || resolved.isEmpty()) return HttpErrorKind.Network
        if (resolved.any(::isPrivateOrLoopbackAddress)) return HttpErrorKind.PrivateHostBlocked
        return null
    }

    /** 组合校验单跳 URL 字面量与 IO 建连前 DNS 解析 IP（供非 QinlyHttp 轻量网络路径复用）。 */
    internal fun validateAndResolveUrl(
        rawUrl: String,
        allowHttp: Boolean = true,
        allowPrivateHosts: Boolean = false,
        dnsResolver: (String) -> Array<InetAddress> = InetAddress::getAllByName,
    ): HttpErrorKind? {
        val literalErr = validateUrl(rawUrl, allowHttp = allowHttp, allowPrivateHosts = allowPrivateHosts)
        if (literalErr != null) return literalErr
        val host = runCatching { URI(rawUrl.trim()).host.orEmpty() }.getOrDefault("")
        return resolveAndValidateHost(host, allowPrivateHosts = allowPrivateHosts, dnsResolver = dnsResolver)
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

    /** 已在 IO 线程的同步目录请求复用桥的纯 HTTP 传输，不创建脚本环境。 */
    internal fun requestTextBlocking(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Int = 8_000,
        followRedirects: Boolean = true,
        body: ByteArray? = null,
        maxBytes: Int = 1024 * 1024,
        open: (URL) -> URLConnection = URL::openConnection,
        dnsResolver: (String) -> Array<InetAddress> = InetAddress::getAllByName,
    ): String? {
        val result = LxHttpBridge.executeStructured(
            LxHttpRequest(
                url, method = if (body == null) "GET" else "POST",
                timeoutMs = timeoutMs, headers = headers, bodyBytes = body,
                followMax = if (followRedirects) MAX_REDIRECT_HOPS else 0,
            ),
            open = open, dnsResolver = dnsResolver, maxBytes = maxBytes,
        )
        return result.raw.takeIf { result.error == null && result.statusCode in 200..299 }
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
        dnsResolver: (String) -> Array<InetAddress> = InetAddress::getAllByName,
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
            dnsResolver = dnsResolver,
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
        dnsResolver: (String) -> Array<InetAddress> = InetAddress::getAllByName,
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
                dnsResolver = dnsResolver,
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
        dnsResolver: (String) -> Array<InetAddress>,
    ): HttpOutcome<ByteArray> {
        var currentUrl = initialUrl
        for (hop in 0..MAX_REDIRECT_HOPS) {
            coroutineContext.ensureActive()
            val err = validateUrl(currentUrl, allowHttp = allowHttp, allowPrivateHosts = allowPrivateHosts)
            if (err != null) {
                return HttpOutcome.Failure(err, elapsedMs = System.currentTimeMillis() - startMs)
            }
            val parsedUrl = URL(currentUrl)
            val dnsErr = resolveAndValidateHost(
                host = parsedUrl.host,
                allowPrivateHosts = allowPrivateHosts,
                dnsResolver = dnsResolver,
            )
            if (dnsErr != null) {
                return HttpOutcome.Failure(dnsErr, elapsedMs = System.currentTimeMillis() - startMs)
            }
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
