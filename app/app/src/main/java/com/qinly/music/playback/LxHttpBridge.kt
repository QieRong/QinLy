package com.qinly.music.playback

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLConnection
import java.net.URLEncoder
import java.util.Locale

/** 洛雪 JS HTTP 桥接的结构化请求配置（纯 Kotlin，便于离线 JVM 单测覆盖重定向与私网拦截）。 */
internal data class LxHttpRequest(
    val url: String,
    val method: String = "GET",
    val timeoutMs: Int = 8_000,
    val followMax: Int = QinlyHttp.MAX_REDIRECT_HOPS,
    val headers: Map<String, String> = emptyMap(),
    val bodyBytes: ByteArray? = null,
)

/** 洛雪 JS HTTP 桥接的结构化响应（纯 Kotlin）。 */
internal data class LxHttpResponse(
    val statusCode: Int = 0,
    val statusMessage: String = "",
    val headers: Map<String, String> = emptyMap(),
    val raw: String = "",
    val error: String? = null,
)

/**
 * 洛雪自定义源安全 HTTP 桥接层（从 `LxJsEngine.kt` 拆出）：
 * - 强制关闭自动重定向，改由手写逐跳循环控制，严格兼容洛雪 `follow_max = 0 / false` 原样返回 3xx（含 Location）；
 * - 每跳建连前执行字面量 + DNS 解析 IP 私网/环回拦截以降低 SSRF 风险（解析与实际建连可能分离，仍存在 DNS 重绑定余留风险）；
 * - 301/302/303 按规范降为 GET 并清空 body 与 `Content-Type`，307/308 保留原方法与请求体；
 * - 跨主机重定向自动剥离 `Authorization`/`Cookie`/`Proxy-Authorization`，切跳即刻释放上一跳连接并更新活跃句柄。
 */
internal object LxHttpBridge {
    private const val MAX_HTTP_BYTES = 2 * 1024 * 1024
    private const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    /** 执行结构化 HTTP 请求（纯 Kotlin，可注入连接工厂与 DNS 解析器，零 `org.json` 依赖）。 */
    internal fun executeStructured(
        request: LxHttpRequest,
        isAlive: () -> Boolean = { true },
        onActiveConnection: (HttpURLConnection?) -> Unit = {},
        allowPrivateHosts: Boolean = false,
        open: (URL) -> URLConnection = URL::openConnection,
        dnsResolver: (String) -> Array<InetAddress> = InetAddress::getAllByName,
        maxBytes: Int = MAX_HTTP_BYTES,
    ): LxHttpResponse {
        val maxHops = request.followMax.coerceIn(0, QinlyHttp.MAX_REDIRECT_HOPS)
        var currentUrl = request.url.trim()
        var currentMethod = request.method.uppercase(Locale.ROOT).ifBlank { "GET" }
        var currentBody = request.bodyBytes
        val baseHeaders = linkedMapOf<String, String>()
        request.headers.forEach { (rawK, rawV) ->
            val k = sanitizeHeaderName(rawK)
            val v = sanitizeHeaderValue(rawV)
            if (k.isNotEmpty() && v.isNotEmpty()) baseHeaders[k] = v
        }
        var currentHeaders: Map<String, String> = baseHeaders
        val initialHost = runCatching { URL(currentUrl).host }.getOrDefault("")
        var activeConn: HttpURLConnection? = null

        try {
            for (hop in 0..maxHops) {
                if (!isAlive()) return LxHttpResponse(error = "released")
                val urlErr = QinlyHttp.validateUrl(
                    rawUrl = currentUrl,
                    allowHttp = true,
                    allowPrivateHosts = allowPrivateHosts,
                )
                if (urlErr != null) {
                    return LxHttpResponse(error = mapUrlError(urlErr))
                }
                val parsedUrl = URL(currentUrl)
                val dnsErr = QinlyHttp.resolveAndValidateHost(
                    host = parsedUrl.host,
                    allowPrivateHosts = allowPrivateHosts,
                    dnsResolver = dnsResolver,
                )
                if (dnsErr != null) {
                    return LxHttpResponse(error = mapUrlError(dnsErr))
                }
                val hopHeaders = QinlyHttp.headersForHop(initialHost, parsedUrl.host, currentHeaders)
                val connection = (open(parsedUrl) as HttpURLConnection).apply {
                    requestMethod = currentMethod
                    connectTimeout = request.timeoutMs.coerceIn(1_000, 15_000)
                    readTimeout = request.timeoutMs.coerceIn(1_000, 15_000)
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", DEFAULT_UA)
                    hopHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                activeConn = connection
                onActiveConnection(connection)
                if (!isAlive()) return LxHttpResponse(error = "released")

                val payload = currentBody
                if (payload != null && currentMethod in listOf("POST", "PUT", "PATCH")) {
                    connection.doOutput = true
                    connection.outputStream.use { it.write(payload) }
                }

                val code = connection.responseCode
                val respHeaders = linkedMapOf<String, String>()
                connection.headerFields?.forEach { (k, v) ->
                    if (!k.isNullOrBlank() && !v.isNullOrEmpty()) {
                        respHeaders[k.lowercase(Locale.ROOT)] = v.joinToString(", ")
                    }
                }
                val location = connection.getHeaderField("Location")?.trim().orEmpty()
                if (code in 300..399 && maxHops > 0 && location.isNotEmpty()) {
                    if (hop >= maxHops) {
                        return LxHttpResponse(error = "Too many redirects")
                    }
                    val nextUrl = try {
                        URL(parsedUrl, location).toExternalForm()
                    } catch (_: Exception) {
                        return LxHttpResponse(error = "Invalid redirect URL")
                    }
                    currentHeaders = hopHeaders
                    connection.disconnect()
                    activeConn = null
                    onActiveConnection(null)
                    if (!isAlive()) return LxHttpResponse(error = "released")
                    // 按 RFC 9110：301/302/303 将非 GET/HEAD 方法降为 GET 并清空请求体及 Content-Type；307/308 保留。
                    if (code in setOf(301, 302, 303) && currentMethod !in setOf("GET", "HEAD")) {
                        currentMethod = "GET"
                        currentBody = null
                        currentHeaders = currentHeaders.filterKeys { !it.equals("content-type", ignoreCase = true) }
                    }
                    currentUrl = nextUrl
                    continue
                }

                val stream = if (code in 200..399) connection.inputStream else (connection.errorStream ?: connection.inputStream)
                val bodyBytes = if (currentMethod == "HEAD" || stream == null) {
                    ByteArray(0)
                } else {
                    stream.use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            if (out.size() + n > maxBytes) return LxHttpResponse(error = "Response too large")
                            out.write(buf, 0, n)
                        }
                        out.toByteArray()
                    }
                }
                return LxHttpResponse(
                    statusCode = code,
                    statusMessage = connection.responseMessage.orEmpty(),
                    headers = respHeaders,
                    raw = String(bodyBytes, Charsets.UTF_8),
                )
            }
            return LxHttpResponse(error = "Too many redirects")
        } catch (e: Exception) {
            return LxHttpResponse(error = e.message ?: e.javaClass.simpleName)
        } finally {
            activeConn?.disconnect()
            onActiveConnection(null)
        }
    }

    /** WebView JS 桥接调用入口：解析 options JSON 并将结果序列化返回。 */
    internal fun executeHttpJson(
        page: LxPage,
        reqId: String,
        rawUrl: String,
        optionsJson: String,
        isCurrent: (LxPage) -> Boolean,
    ): String {
        val opts = runCatching { JSONObject(optionsJson) }.getOrDefault(JSONObject())
        val method = opts.optString("method", "GET").uppercase(Locale.ROOT).ifBlank { "GET" }
        val timeout = opts.optInt("timeout", 8_000).coerceIn(1_000, 15_000)
        val followMax = when (val fm = opts.opt("follow_max")) {
            is Boolean -> if (fm) QinlyHttp.MAX_REDIRECT_HOPS else 0
            is Number -> fm.toInt().coerceIn(0, QinlyHttp.MAX_REDIRECT_HOPS)
            else -> QinlyHttp.MAX_REDIRECT_HOPS
        }
        val headers = linkedMapOf<String, String>()
        opts.optJSONObject("headers")?.let { hdr ->
            val keys = hdr.keys()
            while (keys.hasNext()) {
                val rawKey = keys.next()
                val k = sanitizeHeaderName(rawKey)
                val v = sanitizeHeaderValue(hdr.optString(rawKey))
                if (k.isNotEmpty() && v.isNotEmpty()) headers[k] = v
            }
        }
        val hasContentType = headers.keys.any { it.equals("content-type", ignoreCase = true) }
        val payloadBytes: ByteArray? = when {
            !opts.isNull("body") -> {
                val b = opts.opt("body")
                val text = if (b is JSONObject || b is JSONArray) {
                    if (!hasContentType) headers["Content-Type"] = "application/json; charset=utf-8"
                    b.toString()
                } else {
                    b?.toString().orEmpty()
                }
                text.toByteArray(Charsets.UTF_8)
            }
            opts.optJSONObject("form") != null -> {
                val f = opts.optJSONObject("form")!!
                if (!hasContentType) headers["Content-Type"] = "application/x-www-form-urlencoded"
                val pairs = mutableListOf<String>()
                val keys = f.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    pairs.add("${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(f.optString(k), "UTF-8")}")
                }
                pairs.joinToString("&").toByteArray(Charsets.UTF_8)
            }
            else -> null
        }

        val response = executeStructured(
            request = LxHttpRequest(
                url = rawUrl,
                method = method,
                timeoutMs = timeout,
                followMax = followMax,
                headers = headers,
                bodyBytes = payloadBytes,
            ),
            isAlive = { isCurrent(page) },
            onActiveConnection = { conn ->
                if (conn != null) page.activeHttp[reqId] = conn
                else page.activeHttp.remove(reqId)
            },
        )
        val result = JSONObject()
        if (response.error != null) {
            result.put("error", response.error)
        } else {
            val respHeaders = JSONObject()
            response.headers.forEach { (k, v) -> respHeaders.put(k, v) }
            result.put("statusCode", response.statusCode)
            result.put("statusMessage", response.statusMessage)
            result.put("headers", respHeaders)
            result.put("raw", response.raw)
        }
        return result.toString()
    }

    /** 过滤第三方脚本请求头中的非 ASCII / 控制字符，避免 Android HttpURLConnection 抛非法 Header 异常。 */
    internal fun sanitizeHeaderName(raw: String): String = buildString(raw.length) {
        for (ch in raw.trim()) {
            if (ch.code in 0x21..0x7E && ch != ':') append(ch)
        }
    }

    internal fun sanitizeHeaderValue(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            if (ch == '\t' || ch.code in 0x20..0x7E) append(ch)
        }
    }.trim()

    private fun mapUrlError(kind: HttpErrorKind): String = when (kind) {
        HttpErrorKind.PrivateHostBlocked -> "Blocked private host"
        HttpErrorKind.RedirectBlocked -> "Unsupported or blocked URL"
        HttpErrorKind.Network -> "Host lookup failed"
        else -> kind.name
    }
}
