package com.qinly.music.playback

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.qinly.music.data.AppPrefs
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/** 只替换 Media3 的 HTTP 分支，content/file 等本地 URI 仍由 DefaultDataSource 处理。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun playbackMediaFactory(context: Context) = DefaultMediaSourceFactory(
    DefaultDataSource.Factory(context, DataSource.Factory { PlaybackHttpDataSource() }),
)

internal fun openPlaybackStream(
    url: String,
    position: Long,
    length: Long,
    headers: Map<String, String>,
    allowed: () -> Boolean = { !AppPrefs.networkDisabled },
    resolve: (String) -> Array<InetAddress> = InetAddress::getAllByName,
    open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
): HttpURLConnection {
    var current = url
    var requestHeaders = headers
    for (hop in 0..QinlyHttp.MAX_REDIRECT_HOPS) {
        if (!allowed() || QinlyHttp.validateAndResolveUrl(current, dnsResolver = resolve) != null || !allowed()) {
            throw IOException("Playback request blocked")
        }
        val parsed = URL(current)
        val connection = open(parsed)
        var handedOff = false
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            requestHeaders.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            OpenCatalogRegistry.streamHeadersFor(current).forEach { (name, value) ->
                if (requestHeaders.keys.none { it.equals(name, ignoreCase = true) }) connection.setRequestProperty(name, value)
            }
            MusicFreeJsEngine.headersForMediaUrl(current).forEach { (name, value) ->
                if (requestHeaders.keys.none { it.equals(name, ignoreCase = true) }) connection.setRequestProperty(name, value)
            }
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (position != 0L || length >= 0) {
                val end = if (length >= 0) (position + length - 1).toString() else ""
                connection.setRequestProperty("Range", "bytes=$position-$end")
            }
            val code = connection.responseCode
            if (code !in listOf(300, 301, 302, 303, 307, 308)) {
                handedOff = true
                return connection
            }
            val location = connection.getHeaderField("Location")?.takeIf { it.isNotBlank() }
                ?: throw IOException("Missing redirect location")
            val next = URL(parsed, location)
            if (next.protocol != parsed.protocol) throw IOException("Cross-protocol redirect")
            requestHeaders = QinlyHttp.headersForHop(parsed.host, next.host, requestHeaders)
            current = next.toExternalForm()
        } finally {
            if (!handedOff) connection.disconnect()
        }
    }
    throw IOException("Too many playback redirects")
}

/** 服务端忽略 Range 时只跳过请求前缀，避免拖动后错误地从头解码。 */
internal fun skipPlaybackPrefix(input: InputStream, offset: Long) {
    val buffer = ByteArray(8192)
    var remaining = offset
    while (remaining > 0) {
        if (Thread.currentThread().isInterrupted || AppPrefs.networkDisabled) throw InterruptedIOException()
        val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
        if (count <= 0) throw EOFException()
        remaining -= count
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private class PlaybackHttpDataSource : BaseDataSource(true) {
    private var connection: HttpURLConnection? = null
    private var input: InputStream? = null
    private var remaining = C.LENGTH_UNSET.toLong()
    private var started = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        if (dataSpec.httpMethod != DataSpec.HTTP_METHOD_GET) throw IOException("Unsupported stream method")
        val conn = openPlaybackStream(
            dataSpec.uri.toString(), dataSpec.position, dataSpec.length, dataSpec.httpRequestHeaders,
        )
        connection = conn
        try {
            val code = conn.responseCode
            val atEnd = code == 416 && conn.getHeaderField("Content-Range")
                ?.substringAfter("*/", "")?.toLongOrNull() == dataSpec.position
            if (code !in 200..299 && !atEnd) {
                throw HttpDataSource.InvalidResponseCodeException(
                    code, conn.responseMessage, null, responseHeaders, dataSpec, byteArrayOf(),
                )
            }
            val skip = if (code == 200) dataSpec.position else 0L
            remaining = when {
                atEnd -> 0L
                dataSpec.length >= 0 -> dataSpec.length
                conn.contentLengthLong >= 0 -> (conn.contentLengthLong - skip).coerceAtLeast(0)
                else -> C.LENGTH_UNSET.toLong()
            }
            if (!atEnd) {
                val stream = conn.inputStream
                input = stream
                if (skip > 0L) skipPlaybackPrefix(stream, skip)
            }
            started = true
            transferStarted(dataSpec)
            return remaining
        } finally {
            if (!started) close()
        }
    }

    override fun getUri(): Uri? = connection?.url?.toExternalForm()?.toUri()

    override fun getResponseHeaders(): Map<String, List<String>> =
        connection?.headerFields?.filterKeys { it != null }.orEmpty()

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        if (AppPrefs.networkDisabled) throw IOException("Offline")
        val size = if (remaining < 0) length else minOf(remaining, length.toLong()).toInt()
        val count = checkNotNull(input).read(buffer, offset, size)
        if (count < 0) {
            if (remaining > 0L) throw EOFException()
            return C.RESULT_END_OF_INPUT
        }
        if (remaining > 0L) remaining -= count
        bytesTransferred(count)
        return count
    }

    override fun close() {
        try {
            input?.close()
        } finally {
            input = null
            connection?.disconnect()
            connection = null
            if (started) {
                started = false
                transferEnded()
            }
        }
    }
}
