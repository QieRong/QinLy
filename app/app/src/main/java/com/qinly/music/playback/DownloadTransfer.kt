package com.qinly.music.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLConnection

internal enum class TransferFailure {
    None,
    OfflinePaused,
    WifiRequired,
    HttpError,
    Timeout,
    Network,
    TooLarge,
    InvalidRedirect,
    LengthMismatch,
    EmptyResponse,
}

internal object DownloadTransfer {
    // 只有强 ETag 能证明新签名直链指向的是同一份音频文件。
    private val contentRange = Regex("""bytes (\d+)-(\d+)/(\d+)""")
    internal const val DEFAULT_MAX_FILE_BYTES = 200L * 1024L * 1024L // 单文件硬上限 200 MiB（兼容高码率无损 FLAC）
    internal const val DEFAULT_MAX_DURATION_MS = 10L * 60L * 1000L // 单任务总时限 10 分钟，防慢流永挂
    internal const val MAX_REDIRECT_HOPS = 5
    private val defaultOpenConnection: (URL) -> URLConnection = { it.openConnection() }

    private data class Partial(val etag: String, val size: Long)

    internal data class TransferResult(
        val ok: Boolean,
        val contentLength: Long = -1L,
        val writtenBytes: Long = 0L,
        val resumed: Boolean = false,
        val failure: TransferFailure = if (ok) TransferFailure.None else TransferFailure.Network,
        val httpStatus: Int? = null,
        val etag: String? = null,
    )

    fun discard(part: File) {
        part.delete()
        metadata(part).delete()
    }

    internal fun readSavedEtag(part: File): String? {
        val file = metadata(part)
        if (!file.isFile) return null
        return runCatching { file.readLines().firstOrNull()?.takeIf { it.startsWith('"') && it.endsWith('"') } }.getOrNull()
    }

    suspend fun fetch(
        url: String,
        part: File,
        userAgent: String,
        networkAllowed: () -> Boolean,
        onProgress: (Float) -> Unit,
        allowResume: Boolean = true,
        open: (URL) -> URLConnection = defaultOpenConnection,
    ): Boolean = fetchResult(
        url = url,
        part = part,
        userAgent = userAgent,
        networkAllowed = networkAllowed,
        onProgress = onProgress,
        allowResume = allowResume,
        open = open,
    ).ok

    /**
     * 执行文件传输并强化边界校验：
     * - 逐跳校验重定向（最多 5 跳、校验 scheme/端口/防私网注入，兼容自定义连接工厂测试）；
     * - 流式每块计数并强制执行单文件上限（未知 Content-Length 同样限额）与总时限；
     * - 落盘关闭后核对磁盘文件长度与服务端声明 Content-Length / Content-Range 总长一致。
     */
    suspend fun fetchResult(
        url: String,
        part: File,
        userAgent: String = QinlyHttp.DEFAULT_USER_AGENT,
        networkAllowed: () -> Boolean = { true },
        offlineAllowed: () -> Boolean = { true },
        onProgress: (Float) -> Unit = {},
        allowResume: Boolean = true,
        open: (URL) -> URLConnection = defaultOpenConnection,
        maxBytes: Long = DEFAULT_MAX_FILE_BYTES,
        maxDurationMs: Long = DEFAULT_MAX_DURATION_MS,
        maxRedirects: Int = MAX_REDIRECT_HOPS,
        // 生产路径无论是否传入自定义连接工厂（如 Wi-Fi 绑定），默认均强制拦截私网及环回地址与建连前 DNS 解析私网 IP。
        allowPrivateHosts: Boolean = false,
        dnsResolver: (String) -> Array<InetAddress> = InetAddress::getAllByName,
        clockMs: () -> Long = System::currentTimeMillis,
        onConnectionOpened: ((HttpURLConnection?) -> Unit)? = null,
    ): TransferResult {
        val coroutine = currentCoroutineContext()
        val startMs = clockMs()
        val existing = part.length()
        val partial = if (allowResume) readPartial(part, existing) else null
        if (!offlineAllowed()) {
            return TransferResult(
                ok = false, writtenBytes = existing, failure = TransferFailure.OfflinePaused, etag = partial?.etag,
            )
        }
        if (!networkAllowed()) {
            return TransferResult(
                ok = false, writtenBytes = existing, failure = TransferFailure.WifiRequired, etag = partial?.etag,
            )
        }

        var currentUrl = url
        var request: HttpURLConnection? = null
        var status = -1
        for (hop in 0..maxRedirects) {
            coroutine.ensureActive()
            if (clockMs() - startMs > maxDurationMs) {
                return TransferResult(ok = false, failure = TransferFailure.Timeout, writtenBytes = part.length())
            }
            val urlError = QinlyHttp.validateUrl(
                currentUrl,
                allowHttp = true,
                allowPrivateHosts = allowPrivateHosts,
            )
            if (urlError != null) {
                return TransferResult(ok = false, failure = TransferFailure.InvalidRedirect, writtenBytes = part.length())
            }
            if (!offlineAllowed()) {
                return TransferResult(
                    ok = false, writtenBytes = part.length(), failure = TransferFailure.OfflinePaused, etag = partial?.etag,
                )
            }
            if (!networkAllowed()) {
                return TransferResult(
                    ok = false, writtenBytes = part.length(), failure = TransferFailure.WifiRequired, etag = partial?.etag,
                )
            }
            val parsed = URL(currentUrl)
            val dnsErr = QinlyHttp.resolveAndValidateHost(
                host = parsed.host,
                allowPrivateHosts = allowPrivateHosts,
                dnsResolver = dnsResolver,
            )
            if (dnsErr != null) {
                val failure = if (dnsErr == HttpErrorKind.Network) TransferFailure.Network else TransferFailure.InvalidRedirect
                return TransferResult(ok = false, failure = failure, writtenBytes = part.length())
            }
            val conn = try {
                (open(parsed) as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 15_000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", userAgent)
                    setRequestProperty("Accept-Encoding", "identity")
                    OpenCatalogRegistry.streamHeadersFor(currentUrl).forEach { (name, value) ->
                        setRequestProperty(name, value)
                    }
                    if (partial != null) {
                        setRequestProperty("Range", "bytes=$existing-")
                        setRequestProperty("If-Range", partial.etag)
                    }
                }
            } catch (_: IOException) {
                return TransferResult(ok = false, failure = TransferFailure.Network, writtenBytes = part.length())
            }
            onConnectionOpened?.invoke(conn)
            // 若取消发生在建连/注册窗口内，必须在进入阻塞 responseCode 前立即释放连接并退出。
            try {
                coroutine.ensureActive()
            } catch (e: CancellationException) {
                onConnectionOpened?.invoke(null)
                conn.disconnect()
                throw e
            }
            val code = try {
                conn.responseCode
            } catch (_: SocketTimeoutException) {
                onConnectionOpened?.invoke(null)
                conn.disconnect()
                coroutine.ensureActive()
                return TransferResult(ok = false, failure = TransferFailure.Timeout, writtenBytes = part.length())
            } catch (_: IOException) {
                onConnectionOpened?.invoke(null)
                conn.disconnect()
                coroutine.ensureActive()
                return TransferResult(ok = false, failure = TransferFailure.Network, writtenBytes = part.length())
            }
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")?.trim().orEmpty()
                onConnectionOpened?.invoke(null)
                conn.disconnect()
                if (location.isEmpty() || hop >= maxRedirects) {
                    return TransferResult(
                        ok = false,
                        failure = TransferFailure.InvalidRedirect,
                        httpStatus = code,
                        writtenBytes = part.length(),
                    )
                }
                currentUrl = try {
                    URL(parsed, location).toExternalForm()
                } catch (_: Exception) {
                    return TransferResult(
                        ok = false,
                        failure = TransferFailure.InvalidRedirect,
                        httpStatus = code,
                        writtenBytes = part.length(),
                    )
                }
                continue
            }
            request = conn
            status = code
            break
        }
        val conn = request ?: return TransferResult(ok = false, failure = TransferFailure.InvalidRedirect)

        var total = -1L
        var append = false
        var savedEtag: String? = partial?.etag
        try {
            if (!offlineAllowed()) {
                return TransferResult(
                    ok = false, writtenBytes = part.length(), failure = TransferFailure.OfflinePaused, etag = savedEtag,
                )
            }
            if (!networkAllowed()) {
                return TransferResult(
                    ok = false, writtenBytes = part.length(), failure = TransferFailure.WifiRequired, etag = savedEtag,
                )
            }
            if (!conn.contentEncoding.isNullOrEmpty() &&
                !conn.contentEncoding.equals("identity", ignoreCase = true)
            ) return TransferResult(ok = false, failure = TransferFailure.Network, httpStatus = status)

            val etag = conn.getHeaderField("ETag")?.trim()?.takeIf { it.startsWith('"') && it.endsWith('"') }
            if (etag != null) savedEtag = etag
            val contentRangeHeader = conn.getHeaderField("Content-Range")?.trim().orEmpty()
            if (status == 416 && partial != null && existing == partial.size &&
                etag == partial.etag && contentRangeHeader == "bytes */${partial.size}"
            ) {
                val actualLength = part.length()
                if (actualLength == partial.size && actualLength <= maxBytes) {
                    return TransferResult(
                        ok = true,
                        contentLength = partial.size,
                        writtenBytes = actualLength,
                        resumed = true,
                        failure = TransferFailure.None,
                        httpStatus = status,
                        etag = partial.etag,
                    )
                }
            }
            val range = contentRange.matchEntire(contentRangeHeader)
                ?.groupValues?.drop(1)?.map { it.toLongOrNull() }
            val start = range?.get(0)
            val end = range?.get(1)
            val size = range?.get(2)
            val responseLength = conn.contentLengthLong
            val rangeChunkLength = if (start != null && end != null && end >= start) end - start + 1 else -1L
            // 206 续传必须同时匹配强 ETag、续传起点、总长，且响应 Content-Length 不得与 Content-Range 片段长度冲突。
            append = status == HttpURLConnection.HTTP_PARTIAL && partial != null &&
                etag == partial.etag && start == existing && size == partial.size &&
                end != null && end in existing until partial.size &&
                (responseLength < 0L || responseLength == rangeChunkLength)
            if ((status == 416 || status == HttpURLConnection.HTTP_PARTIAL && !append) && partial != null) {
                onConnectionOpened?.invoke(null)
                conn.disconnect()
                return fetchResult(
                    url = currentUrl,
                    part = part,
                    userAgent = userAgent,
                    networkAllowed = networkAllowed,
                    offlineAllowed = offlineAllowed,
                    onProgress = onProgress,
                    allowResume = false,
                    open = open,
                    maxBytes = maxBytes,
                    maxDurationMs = maxDurationMs,
                    allowPrivateHosts = allowPrivateHosts,
                    dnsResolver = dnsResolver,
                    clockMs = clockMs,
                    onConnectionOpened = onConnectionOpened,
                )
            }
            if (status != HttpURLConnection.HTTP_OK && !append) {
                return TransferResult(
                    ok = false,
                    failure = TransferFailure.HttpError,
                    httpStatus = status,
                    writtenBytes = part.length(),
                )
            }

            total = if (append) partial!!.size else responseLength
            val expectedEnd = if (append) end!! + 1 else total
            if (total == 0L) {
                return TransferResult(ok = false, contentLength = 0L, failure = TransferFailure.EmptyResponse, httpStatus = status)
            }
            if (total > maxBytes) {
                return TransferResult(ok = false, contentLength = total, failure = TransferFailure.TooLarge, httpStatus = status)
            }
            coroutine.ensureActive()
            if (!offlineAllowed()) {
                return TransferResult(
                    ok = false, contentLength = total, writtenBytes = part.length(),
                    failure = TransferFailure.OfflinePaused, httpStatus = status, etag = savedEtag,
                )
            }
            if (!networkAllowed()) {
                return TransferResult(
                    ok = false, contentLength = total, writtenBytes = part.length(),
                    failure = TransferFailure.WifiRequired, httpStatus = status, etag = savedEtag,
                )
            }
            if (!append) {
                discard(part)
                if (etag != null && total > 0) metadata(part).writeText("$etag\n$total")
            }
            var received = if (append) existing else 0L
            var lastUpdate = 0L
            var earlyFailure: TransferResult? = null
            var discardOnFailure = false
            conn.inputStream.use { input ->
                FileOutputStream(part, append).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        coroutine.ensureActive()
                        if (clockMs() - startMs > maxDurationMs) {
                            output.flush()
                            earlyFailure = TransferResult(
                                ok = false,
                                contentLength = total,
                                writtenBytes = received,
                                resumed = append,
                                failure = TransferFailure.Timeout,
                                httpStatus = status,
                                etag = savedEtag,
                            )
                            break
                        }
                        val count = input.read(buffer)
                        // 读阻塞返回后、写入 .part 前即时校验协程与离线/仅 Wi-Fi 策略，绝不再落盘新字节且保留已写分片。
                        coroutine.ensureActive()
                        if (!offlineAllowed()) {
                            output.flush()
                            earlyFailure = TransferResult(
                                ok = false,
                                contentLength = total,
                                writtenBytes = received,
                                resumed = append,
                                failure = TransferFailure.OfflinePaused,
                                httpStatus = status,
                                etag = savedEtag,
                            )
                            break
                        }
                        if (!networkAllowed()) {
                            output.flush()
                            earlyFailure = TransferResult(
                                ok = false,
                                contentLength = total,
                                writtenBytes = received,
                                resumed = append,
                                failure = TransferFailure.WifiRequired,
                                httpStatus = status,
                                etag = savedEtag,
                            )
                            break
                        }
                        if (count < 0) break
                        if (received + count > maxBytes) {
                            output.flush()
                            discardOnFailure = true
                            earlyFailure = TransferResult(
                                ok = false,
                                contentLength = total,
                                writtenBytes = received,
                                resumed = append,
                                failure = TransferFailure.TooLarge,
                                httpStatus = status,
                            )
                            break
                        }
                        if (expectedEnd > 0 && received + count > expectedEnd) {
                            throw IOException("Response exceeded its declared byte range")
                        }
                        val now = System.nanoTime()
                        if (now - lastUpdate >= 200_000_000L) {
                            if (!networkAllowed()) {
                                output.flush()
                                earlyFailure = TransferResult(
                                    ok = false,
                                    contentLength = total,
                                    writtenBytes = received,
                                    resumed = append,
                                    failure = TransferFailure.WifiRequired,
                                    httpStatus = status,
                                    etag = savedEtag,
                                )
                                break
                            }
                            if (total > 0) onProgress((received.toFloat() / total).coerceIn(0f, 1f))
                            lastUpdate = now
                        }
                        coroutine.ensureActive()
                        output.write(buffer, 0, count)
                        received += count
                    }
                    output.flush()
                }
            }
            if (earlyFailure != null) {
                if (discardOnFailure) discard(part)
                return earlyFailure!!
            }
            coroutine.ensureActive()
            // 落盘流关闭后核对磁盘文件真实长度，防止截断流或落盘异常被误判为成功。
            val actualLength = part.length()
            val ok = when {
                total > 0L -> received == total && actualLength == total
                total < 0L -> received > 0L && actualLength == received
                else -> false
            }
            return TransferResult(
                ok = ok,
                contentLength = total,
                writtenBytes = actualLength,
                resumed = append,
                failure = if (ok) TransferFailure.None else TransferFailure.LengthMismatch,
                httpStatus = status,
                etag = savedEtag,
            )
        } catch (_: SocketTimeoutException) {
            coroutine.ensureActive()
            return TransferResult(
                ok = false,
                contentLength = total,
                writtenBytes = part.length(),
                resumed = append,
                failure = TransferFailure.Timeout,
                httpStatus = status,
                etag = savedEtag,
            )
        } catch (_: IOException) {
            coroutine.ensureActive()
            val failure = when {
                !offlineAllowed() -> TransferFailure.OfflinePaused
                !networkAllowed() -> TransferFailure.WifiRequired
                else -> TransferFailure.Network
            }
            return TransferResult(
                ok = false,
                contentLength = total,
                writtenBytes = part.length(),
                resumed = append,
                failure = failure,
                httpStatus = status,
                etag = savedEtag,
            )
        } finally {
            onConnectionOpened?.invoke(null)
            conn.disconnect()
        }
    }

    private fun metadata(part: File) = File(part.path + ".etag")

    private fun readPartial(part: File, length: Long): Partial? {
        if (length <= 0L) return null
        val file = metadata(part)
        if (!file.isFile) return null
        val lines = runCatching { file.readLines() }.getOrNull() ?: return null
        val tag = lines.firstOrNull()?.trim() ?: return null
        // 严格只接受带双引号的强 ETag（拒绝弱 ETag W/"..." 或空引号），无可靠依据绝不拼接旧分片。
        if (tag.length < 3 || !tag.startsWith('"') || !tag.endsWith('"')) return null
        val size = lines.getOrNull(1)?.trim()?.toLongOrNull()?.takeIf { it > 0L } ?: return null
        return Partial(tag, size).takeIf { length <= size }
    }
}
