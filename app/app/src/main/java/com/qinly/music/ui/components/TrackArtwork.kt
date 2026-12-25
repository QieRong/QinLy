package com.qinly.music.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.qinly.music.data.SongEdits
import com.qinly.music.data.Track
import com.qinly.music.playback.evictArtwork
import com.qinly.music.playback.loadTrackArtwork
import com.qinly.music.playback.matchingAlbumUris
import com.qinly.music.playback.peekCachedTrackArtwork
import com.qinly.music.ui.LocalAudioCatalog
import com.qinly.music.ui.theme.MotionSpec
import com.qinly.music.ui.theme.rememberReducedMotion

private val artworkRevision = mutableIntStateOf(0)

internal fun refreshArtwork() { artworkRevision.intValue++ }

internal suspend fun invalidateArtwork(context: Context, track: Track, overrideUri: String? = null) {
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { evictArtwork(context, track, overrideUri) }
    artworkRevision.intValue++
}

@Composable
internal fun TrackArtwork(
    track: Track,
    modifier: Modifier = Modifier,
    size: Int? = null,
    preview: Uri? = null,
    onBitmapLoaded: ((Bitmap?) -> Unit)? = null,
) {
    val context = LocalContext.current
    val reducedMotion = rememberReducedMotion()
    // 通过 rememberUpdatedState 读取最新曲库，避免把几百首列表塞进每行 remember 键引发 O(N) 比较。
    val latestLocalTracks by androidx.compose.runtime.rememberUpdatedState(LocalAudioCatalog.current.tracks.orEmpty())
    val revision by SongEdits.revision.collectAsState()
    val edit = remember(track.uri, track.id, revision) { SongEdits.get(context, track) }
    val override = preview?.toString() ?: edit?.artworkUri
    val pixels = if (size != null && size <= 64) 192 else 1024
    val artworkTick by artworkRevision
    val display = remember(track, edit) { edit?.applyTo(track) ?: track }
    // 命中内存缓存时首帧同步出图，避免切歌或滑动复现先闪占位渐变块。
    val initialCached = remember(track.id, track.uri, override, track.artworkUrl, display.title, display.artist, display.album, pixels, artworkTick) {
        peekCachedTrackArtwork(context, track, override, pixels)
    }
    val artwork = remember(track.id, track.uri, override, track.artworkUrl, display.title, display.artist, display.album, pixels, artworkTick) {
        mutableStateOf(initialCached)
    }
    LaunchedEffect(artwork) {
        if (initialCached != null) {
            onBitmapLoaded?.invoke(initialCached)
            return@LaunchedEffect
        }
        val loaded = loadTrackArtwork(context, track, override, pixels) { matchingAlbumUris(display, latestLocalTracks) }
        artwork.value = loaded
        onBitmapLoaded?.invoke(loaded)
    }
    val shape = if (size == null) MaterialTheme.shapes.large else MaterialTheme.shapes.small
    val bitmap = artwork.value
    val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }
    val instant = reducedMotion || initialCached != null
    val animatedAlpha by animateFloatAsState(
        targetValue = if (bitmap != null) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (instant) 0 else 220,
            easing = MotionSpec.SoftDecelerate,
        ),
        label = "artworkRevealAlpha",
    )
    val imageAlpha = if (instant && bitmap != null) 1f else animatedAlpha
    Box(modifier.then(if (size == null) Modifier else Modifier.size(size.dp)).clip(shape)) {
        CoverBlock(brushOf(track.id), modifier = Modifier.matchParentSize())
        if (imageBitmap != null) {
            // 列表缩略图用 Low 过滤更省 GPU，播放页大图保持 Medium 过滤细腻边缘。
            Image(
                imageBitmap,
                null,
                Modifier.matchParentSize().graphicsLayer { alpha = imageAlpha },
                contentScale = ContentScale.Crop,
                filterQuality = if (pixels <= 256) FilterQuality.Low else FilterQuality.Medium,
            )
        }
    }
}
