package com.qinly.music.data

import com.qinly.music.playback.QinlyHttp
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 远程音源配置与脚本的安全逐跳抓取器（从 [MusicSourcePrefs] 拆分，防单文件超过 800 行）。
 *
 * 严格保持：
 * - 逐跳校验 `QinlyHttp.validateAndResolveUrl`（字面量 + DNS 解析私网/环回拦截）；
 * - 最多 5 跳重定向；
 * - 强制字节上限，防大文件 OOM；
 * - 记录是否经过 HTTP 或降级跳转，供 v1 JSON 全链路 HTTPS 校验。
 */
internal object RemoteSourceFetcher {
    private const val MAX_REDIRECTS = 5

    fun fetch(
        initialUrl: String,
        limit: Int,
        requireHttps: Boolean,
        open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
        dnsResolver: (String) -> Array<java.net.InetAddress> = java.net.InetAddress::getAllByName,
    ): MusicSourcePrefs.RemoteFetchOutcome? {
        var currentUrl = MusicFreeStore.encodeRemoteUrl(initialUrl)
        var usedHttp = false
        for (hop in 0..MAX_REDIRECTS) {
            var conn: HttpURLConnection? = null
            try {
                val uri = if (requireHttps) {
                    MusicSourceConfig.httpsUri(currentUrl)
                } else {
                    MusicSourceConfig.httpOrHttpsUri(currentUrl)
                } ?: return null
                if (!uri.scheme.equals("https", ignoreCase = true)) usedHttp = true
                if (QinlyHttp.validateAndResolveUrl(
                        currentUrl,
                        allowHttp = !requireHttps,
                        allowPrivateHosts = false,
                        dnsResolver = dnsResolver,
                    ) != null
                ) {
                    return null
                }
                conn = open(uri.toURL()).apply {
                    connectTimeout = 15_000
                    readTimeout = 20_000
                    instanceFollowRedirects = false
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36",
                    )
                    setRequestProperty("Accept", "*/*")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                    if (loc.isEmpty()) return null
                    currentUrl = MusicFreeStore.encodeRemoteUrl(URL(uri.toURL(), loc).toExternalForm())
                    continue
                }
                if (code !in 200..299) return null
                val bytes = conn.inputStream.use { readBytes(it, limit) } ?: return null
                return MusicSourcePrefs.RemoteFetchOutcome(bytes, uri.toASCIIString(), usedHttp)
            } catch (_: IOException) {
                return null
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }

    fun readBytes(input: InputStream, limit: Int): ByteArray? {
        val bytes = ByteArray(limit + 1)
        var size = 0
        while (size < bytes.size) {
            val count = input.read(bytes, size, bytes.size - size)
            if (count < 0) break
            if (count == 0) return null
            size += count
        }
        return if (size <= limit) bytes.copyOf(size) else null
    }
}
