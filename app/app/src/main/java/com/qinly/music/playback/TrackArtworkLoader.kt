package com.qinly.music.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.net.Uri
import android.util.LruCache
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.SongEdits
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest

internal val coverStartColor = 0xFF9FB0BC.toInt()
internal val coverEndColor = 0xFF4E5D68.toInt()

internal data class SessionArtwork(val bitmap: Bitmap, val bytes: ByteArray)

private data class ArtworkResult(val bitmap: Bitmap?)
// 列表缩略图（<=256px）与播放页高清图分池缓存，防止播放页几张 1024px 大图把列表几百首缩略图挤出内存导致滑动闪烁掉帧。
private val thumbCacheBytes = (Runtime.getRuntime().maxMemory() / 16L).toInt().coerceIn(16 * 1024 * 1024, 32 * 1024 * 1024)
private val thumbnailArtworkCache = object : LruCache<String, ArtworkResult>(thumbCacheBytes) {
    override fun sizeOf(key: String, value: ArtworkResult) = value.bitmap?.allocationByteCount ?: 1024
}
private val fullArtworkCache = object : LruCache<String, ArtworkResult>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ArtworkResult) = value.bitmap?.allocationByteCount ?: 1024
}
private fun cacheFor(pixels: Int) = if (pixels <= 256) thumbnailArtworkCache else fullArtworkCache
private val sessionLock = Any()
private val sessionArtworkByTrack = object : LruCache<String, SessionArtwork>(6) {}
private val sessionArtworkByBytes = object : LruCache<String, SessionArtwork>(6) {}

internal fun evictArtwork(context: Context, track: Track, overrideUri: String? = null) {
    val display = SongEdits.get(context, track)?.applyTo(track) ?: track
    OnlineArtwork.forget(context, track)
    if (display != track) OnlineArtwork.forget(context, display)
    listOf(thumbnailArtworkCache, fullArtworkCache).forEach { pool ->
        val keys = pool.snapshot().keys.filter { key ->
            (track.uri != null && key.contains(track.uri)) ||
                (track.artworkUrl != null && key.contains(track.artworkUrl)) ||
                (overrideUri != null && key.contains(overrideUri)) ||
                key.startsWith("online:${track.id}:")
        }
        keys.forEach(pool::remove)
    }
    synchronized(sessionLock) {
        sessionArtworkByTrack.snapshot().keys
            .filter { it.startsWith("${track.id}|") }
            .forEach(sessionArtworkByTrack::remove)
    }
}

private fun sessionTrackKey(track: Track, overrideUri: String?): String =
    "${track.id}|${overrideUri.orEmpty()}|${track.uri.orEmpty()}|${track.artworkUrl.orEmpty()}"

private fun bytesFingerprint(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    val hex = buildString(32) {
        for (i in 0 until 16) append("%02x".format(digest[i]))
    }
    return "${bytes.size}:$hex"
}

private fun rememberSessionArtwork(trackKey: String?, artwork: SessionArtwork): SessionArtwork {
    val fp = bytesFingerprint(artwork.bytes)
    synchronized(sessionLock) {
        if (trackKey != null) sessionArtworkByTrack.put(trackKey, artwork)
        sessionArtworkByBytes.put(fp, artwork)
    }
    return artwork
}

private val artworkSlots = Semaphore(4)
private val remoteArtworkSlots = Semaphore(3)

/** 仅离线模式下只允许命中内存缓存，未命中绝不发起网络封面请求。 */
internal fun shouldFetchRemoteArtwork(cachedHit: Boolean, offlineOnly: Boolean): Boolean =
    !cachedHit && !offlineOnly

/** 歌单封面沿用曲目缓存和并发限制，支持各原生平台 HTTPS 封面，失败时不按歌名跨源补图。 */
internal suspend fun loadRemoteArtwork(
    url: String,
    pixels: Int,
    context: Context? = null,
): Bitmap? = withContext(Dispatchers.IO) {
    val safeUrl = com.qinly.music.data.MusicSourceConfig.httpsUri(url)?.toASCIIString() ?: return@withContext null
    remoteArtworkSlots.withPermit {
        val pool = cacheFor(pixels)
        val key = "network:$safeUrl:$pixels"
        val cached = pool.get(key)?.bitmap
        if (cached != null) return@withPermit cached
        val offline = context?.let(AppPrefs::offlineOnly) == true
        if (!shouldFetchRemoteArtwork(cachedHit = false, offlineOnly = offline)) return@withPermit null
        KuwoSource.fetchArtwork(java.net.URL(safeUrl))
            ?.let { decodeArtwork(it.bytes, pixels) }
            ?.also { pool.put(key, ArtworkResult(it)) }
    }
}

/** 主线程 O(1) 同步内存快查：切歌命中缓存时首帧直出封面，消除占位底块闪屏。 */
internal fun peekCachedTrackArtwork(
    context: Context,
    track: Track,
    override: String?,
    pixels: Int,
): Bitmap? {
    val pool = cacheFor(pixels)
    override?.let { pool.get("true:$it:$pixels")?.bitmap }?.let { return it }
    track.uri?.let { pool.get("false:$it:$pixels")?.bitmap }?.let { return it }
    track.artworkUrl?.let { pool.get("network:$it:$pixels")?.bitmap }?.let { return it }
    val display = SongEdits.get(context, track)?.applyTo(track) ?: track
    return pool.get("online:${track.id}:${display.title}:${display.artist}:$pixels")?.bitmap
}

internal suspend fun loadTrackArtwork(
    context: Context,
    track: Track,
    override: String?,
    pixels: Int,
    albumUris: suspend () -> List<String>,
): Bitmap? = withContext(Dispatchers.IO) {
    val pool = cacheFor(pixels)
    val own = artworkSlots.withPermit {
        override?.let { cachedLocalArtwork(context, it, true, pixels) }
            ?: track.uri?.let { cachedLocalArtwork(context, it, false, pixels) }
    }
    own ?: track.artworkUrl?.let { url ->
        remoteArtworkSlots.withPermit {
            val key = "network:$url:$pixels"
            val cached = pool.get(key)?.bitmap
            if (cached != null) return@withPermit cached
            if (!shouldFetchRemoteArtwork(cachedHit = false, offlineOnly = AppPrefs.offlineOnly(context))) {
                return@withPermit null
            }
            KuwoSource.fetchArtwork(track)
                ?.let { decodeArtwork(it.bytes, pixels) }
                ?.also { pool.put(key, ArtworkResult(it)) }
        }
    } ?: artworkSlots.withPermit {
        albumUris().firstNotNullOfOrNull { cachedLocalArtwork(context, it, false, pixels) }
    } ?: run {
        // 本地无自选/内嵌/同专辑图时，自动走网易云/酷狗/iTunes 联网补图并持久化磁盘缓存。
        val display = SongEdits.get(context, track)?.applyTo(track) ?: track
        val onlineKey = "online:${track.id}:${display.title}:${display.artist}:$pixels"
        pool.get(onlineKey)?.bitmap ?: OnlineArtwork.fetchOrLoad(context, display)
            ?.let { decodeArtwork(it, pixels) }
            ?.also { pool.put(onlineKey, ArtworkResult(it)) }
    }
}

private val placeholderArtwork by lazy {
    val size = 256
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val paint = Paint().apply {
        shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), coverStartColor, coverEndColor, Shader.TileMode.CLAMP)
    }
    Canvas(bitmap).drawPaint(paint)
    rememberSessionArtwork(null, SessionArtwork(bitmap, bitmap.jpegBytes()))
}

private fun Bitmap.jpegBytes(): ByteArray = ByteArrayOutputStream().use { out ->
    compress(Bitmap.CompressFormat.JPEG, 86, out)
    out.toByteArray()
}

/** 主线程 O(1) 同步命中会话封面：命中时 MediaItem 首帧即带封面，避免 art:null 抢跑。 */
internal fun peekSessionArtwork(context: Context, track: Track): SessionArtwork? {
    val override = SongEdits.get(context, track)?.artworkUri
    val key = sessionTrackKey(track, override)
    return synchronized(sessionLock) { sessionArtworkByTrack.get(key) }
}

/** 供自定义 BitmapLoader 同步解码快路径调用，避免 Media3 后台线程二次解码导致先发空图。 */
internal fun peekDecodedArtwork(bytes: ByteArray): Bitmap? {
    val fp = bytesFingerprint(bytes)
    val entry = synchronized(sessionLock) { sessionArtworkByBytes.get(fp) } ?: return null
    return entry.bitmap.takeIf { entry.bytes.contentEquals(bytes) }
}

/** Media3 将同一张缩略图交给锁屏、媒体通知和使用它们的系统组件。 */
internal suspend fun loadSessionArtwork(context: Context, track: Track): SessionArtwork = withContext(Dispatchers.IO) {
    val override = SongEdits.get(context, track)?.artworkUri
    val key = sessionTrackKey(track, override)
    synchronized(sessionLock) { sessionArtworkByTrack.get(key) }?.let { return@withContext it }
    val bitmap = loadTrackArtwork(context, track, override, 512) {
        if (track.source == TrackSource.Imported || track.artist.metadataKey() == null) emptyList()
        else try {
            matchingAlbumUris(track, LocalLibrary.scan(context, artist = track.artist))
        } catch (_: SecurityException) {
            emptyList()
        }
    } ?: return@withContext rememberSessionArtwork(key, placeholderArtwork)
    val edge = minOf(512, bitmap.width, bitmap.height)
    val square = ThumbnailUtils.extractThumbnail(bitmap, edge, edge)
    rememberSessionArtwork(key, SessionArtwork(square, square.jpegBytes()))
}

internal fun matchingAlbumUris(track: Track, library: List<Track>): List<String> {
    if (track.source == TrackSource.Imported) return emptyList()
    val artist = track.artist.metadataKey() ?: return emptyList()
    val libraryArtist = library.filter { it.id != track.id && it.artist.metadataKey().equals(artist, ignoreCase = true) }
    val album = track.album.metadataKey() ?: if (track.uri == null) {
        libraryArtist.asSequence()
            .filter { it.title.trim().equals(track.title.trim(), ignoreCase = true) }
            .mapNotNull { it.album.metadataKey()?.lowercase() }
            .distinct().toList().singleOrNull() ?: return emptyList()
    } else return emptyList()
    return libraryArtist.asSequence()
        .filter { it.album.metadataKey().equals(album, ignoreCase = true) }
        .sortedByDescending { it.title.trim().equals(track.title.trim(), ignoreCase = true) }
        .mapNotNull { it.uri }
        .toList()
}

private fun String.metadataKey(): String? {
    val clean = trim()
    val lower = clean.lowercase()
    return clean.takeUnless {
        it.isEmpty() || lower == "未知专辑" || lower == "未知艺人" ||
            lower == "<unknown>" || lower == "unknown" ||
            lower == "unknown album" || lower == "unknown artist"
    }
}

private fun cachedLocalArtwork(context: Context, source: String, imageFile: Boolean, pixels: Int): Bitmap? {
    val pool = cacheFor(pixels)
    val key = "$imageFile:$source:$pixels"
    val cached = pool.get(key)
    if (cached != null) return cached.bitmap
    return readArtwork(context, Uri.parse(source), imageFile, pixels).also {
        pool.put(key, ArtworkResult(it))
    }
}

private fun readArtwork(context: Context, uri: Uri, imageFile: Boolean, pixels: Int): Bitmap? {
    return try {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (imageFile) {
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            scaleArtwork(options, pixels)
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        } else {
            val retriever = MediaMetadataRetriever()
            val bytes = try {
                retriever.setDataSource(context, uri)
                retriever.embeddedPicture
            } finally {
                retriever.release()
            } ?: return null
            decodeArtwork(bytes, pixels)
        }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }
}

private fun decodeArtwork(bytes: ByteArray, pixels: Int): Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    scaleArtwork(options, pixels)
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

private fun scaleArtwork(options: BitmapFactory.Options, pixels: Int) {
    val longest = maxOf(options.outWidth, options.outHeight)
    var sample = 1
    while (longest / sample > pixels * 2) sample *= 2
    options.inSampleSize = sample
    options.inJustDecodeBounds = false
}
