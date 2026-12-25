package com.qinly.music.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.Track
import com.qinly.music.playback.CatalogScanDebouncer
import com.qinly.music.playback.Downloader
import com.qinly.music.playback.LocalLibrary
import com.qinly.music.playback.PlaybackController

internal data class AudioCatalog(
    val canRead: Boolean = false,
    val tracks: List<Track>? = null,
    val scanning: Boolean = false,
    val refresh: () -> Unit = {},
    val refreshOnTabActive: () -> Unit = {},
    val rescanStorage: () -> Unit = {},
    val removeUris: (Set<String>) -> Unit = {},
)

internal val LocalAudioCatalog = compositionLocalOf { AudioCatalog() }

@Composable
internal fun rememberAudioCatalog(): AudioCatalog {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var canRead by remember(context) { mutableStateOf(context.canReadAudio()) }
    var tracks by remember(context) { mutableStateOf<List<Track>?>(null) }
    var scanning by remember(context) { mutableStateOf(false) }
    var lastScanCompletedAt by remember(context) { mutableLongStateOf(0L) }
    val minDurationSec by remember(context) { AppPrefs.minLocalDurationSecFlow(context) }.collectAsState()
    val linkedFolders by remember(context) { AppPrefs.linkedFoldersFlow(context) }.collectAsState()

    val debouncer = remember(context, scope) {
        CatalogScanDebouncer(scope = scope, debounceMs = 500L) {
            scanning = true
            try {
                val hasPerm = context.canReadAudio()
                canRead = hasPerm
                tracks = if (hasPerm) {
                    LocalLibrary.scan(context)
                } else if (AppPrefs.linkedFolders(context).isNotEmpty()) {
                    LocalLibrary.scanLinkedOnly(context)
                } else {
                    null
                }
                tracks?.let(PlaybackController::syncLocalMetadata)
                lastScanCompletedAt = SystemClock.elapsedRealtime()
            } catch (_: SecurityException) {
                canRead = false
                tracks = if (AppPrefs.linkedFolders(context).isNotEmpty()) {
                    runCatching { LocalLibrary.scanLinkedOnly(context) }.getOrNull()
                } else null
            } finally {
                scanning = false
            }
        }
    }

    DisposableEffect(debouncer) {
        onDispose { debouncer.cancel() }
    }

    // 首次进入 0ms 立即扫描，确保首屏无延迟。
    LaunchedEffect(context) {
        debouncer.request(immediate = true)
    }

    // 修改最短时长过滤或关联文件夹列表后立刻重扫对齐。
    LaunchedEffect(minDurationSec, linkedFolders) {
        if (lastScanCompletedAt > 0L) {
            debouncer.request(immediate = true)
        }
    }

    val refresh: () -> Unit = remember(debouncer) {
        { debouncer.request(immediate = true) }
    }
    val refreshOnTabActive: () -> Unit = remember(debouncer) {
        {
            // 切回本地页距上次扫描超过 1.5 秒即后台静默重扫，保持滚动位置不闪屏。
            val now = SystemClock.elapsedRealtime()
            if (now - lastScanCompletedAt >= 1_500L) {
                debouncer.request(immediate = false)
            }
        }
    }
    val rescanStorage: () -> Unit = remember(context, debouncer) {
        {
            LocalLibrary.triggerPublicMediaScan(context) {
                debouncer.request(immediate = true)
            }
            debouncer.request(immediate = true)
        }
    }
    val removeUris: (Set<String>) -> Unit = remember {
        { deleted ->
            if (deleted.isNotEmpty()) {
                tracks = tracks?.filterNot { it.uri in deleted }
            }
        }
    }

    DisposableEffect(lifecycle, debouncer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) debouncer.request(immediate = false)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    if (canRead) {
        DisposableEffect(context, debouncer) {
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    debouncer.request(immediate = false)
                }
            }
            val resolver = context.contentResolver
            resolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Android 10+ 同步监听 VOLUME_EXTERNAL_PRIMARY，避免写入通知漏触发。
                runCatching {
                    resolver.registerContentObserver(
                        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                        true,
                        observer,
                    )
                }
            }
            onDispose { resolver.unregisterContentObserver(observer) }
        }
    }

    LaunchedEffect(context, debouncer) {
        Downloader.events.collect { event ->
            if (event is Downloader.Event.Done && context.canReadAudio()) {
                // 先内存增量秒显新下载曲目，再经 500ms 防抖单飞与 MediaStore 完整对齐。
                val inserted = event.importedTrack
                if (inserted != null) {
                    tracks = LocalLibrary.mergeTrack(tracks.orEmpty(), inserted)
                }
                debouncer.request(immediate = false)
            }
        }
    }

    return AudioCatalog(
        canRead = canRead,
        tracks = tracks,
        scanning = scanning,
        refresh = refresh,
        refreshOnTabActive = refreshOnTabActive,
        rescanStorage = rescanStorage,
        removeUris = removeUris,
    )
}

private fun Context.canReadAudio(): Boolean {
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE
    return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
}
