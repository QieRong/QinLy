package com.qinly.music.playback

import android.app.RecoverableSecurityException
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.system.Os
import androidx.activity.result.IntentSenderRequest
import androidx.media3.common.MimeTypes
import com.qinly.music.data.SongEdit
import com.qinly.music.data.SongEdits
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.playback.TagWriteJournal.Companion.digest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.channels.FileChannel

/** 只处理来自本地媒体库的 MP3。权限请求前不写原文件，恢复与新写入互斥。 */
internal object LocalTagWriter {
    private const val MAX_COVER_EDGE = 1024
    private val mutex = Mutex()

    sealed interface CommitResult {
        data object Success : CommitResult
        data class NeedsPermission(val request: IntentSenderRequest) : CommitResult
        data object Failed : CommitResult
    }

    private fun journal(context: Context) = TagWriteJournal(File(context.noBackupFilesDir, "mp3-write"))

    private fun identity(fd: ParcelFileDescriptor): String =
        Os.fstat(fd.fileDescriptor).let { "${it.st_dev}:${it.st_ino}" }

    /** 在进入编辑页时绑定原件。即使授权期间发生切歌、文件替换或外部改动，也不写到别的内容上。 */
    suspend fun inspect(context: Context, track: Track): TagWriteJournal.Target? = withContext(Dispatchers.IO) {
        val raw = track.uri ?: return@withContext null
        val uri = Uri.parse(raw)
        if (track.source != TrackSource.Local || uri.scheme != "content" || uri.authority != MediaStore.AUTHORITY) {
            return@withContext null
        }
        try {
            val resolver = context.contentResolver
            val name = resolver.query(uri, arrayOf(MediaStore.Audio.Media.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: return@withContext null
            if (!name.endsWith(".mp3", ignoreCase = true)) return@withContext null
            resolver.openFileDescriptor(uri, "r")?.use { descriptor ->
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(descriptor.fileDescriptor)
                    if ((0 until extractor.trackCount).none {
                            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == MimeTypes.AUDIO_MPEG
                        }
                    ) return@withContext null
                } finally {
                    extractor.release()
                }
                val digest = ParcelFileDescriptor.AutoCloseInputStream(
                    ParcelFileDescriptor.dup(descriptor.fileDescriptor),
                ).use { it.channel.digest() }
                TagWriteJournal.Target(raw, name, identity(descriptor), digest)
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun pendingRecovery(context: Context): Result<TagWriteJournal.Entry?> = withContext(Dispatchers.IO) {
        mutex.withLock { runCatching { journal(context).readEntry() } }
    }

    /** 启动时尝试无交互恢复；缺少写权时保留原件，由用户在编辑页重试。 */
    suspend fun recoverPending(context: Context): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                val files = journal(context)
                val entry = files.readEntry()
                if (entry == null) {
                    files.cleanUnused()
                    true
                } else {
                    withTarget(context, entry.target, requestPermission = false) { input, output ->
                        files.recover(entry, input, output)
                    } == CommitResult.Success
                }
            } catch (_: Exception) {
                false
            }
        }
    }

    suspend fun restore(context: Context, entry: TagWriteJournal.Entry): CommitResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            withTarget(context, entry.target) { input, output ->
                journal(context).recover(entry, input, output)
            }
        }
    }

    suspend fun commit(
        context: Context,
        track: Track,
        target: TagWriteJournal.Target,
        edit: SongEdit,
        lyricsEdited: Boolean,
    ): CommitResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val files = journal(context)
            if (files.hasPending || track.uri != target.uri || track.source != TrackSource.Local) {
                return@withLock CommitResult.Failed
            }
            try {
                withTarget(context, target) { input, output ->
                    input.position(0)
                    files.snapshot(target, java.nio.channels.Channels.newInputStream(input))
                    val duration = Mp3Validation.verifiedDurationMs(files.original) ?: return@withTarget false
                    val artwork = edit.artworkUri?.let {
                        decodeAndCompressJpeg(context, Uri.parse(it)) ?: return@withTarget false
                    } ?: cachedCover(context, track, edit.applyTo(track))
                    val preserve = buildSet {
                        if (edit.title == track.title) add("TIT2")
                        if (edit.artist == track.artist) add("TPE1")
                        if (edit.album == track.album) add("TALB")
                        if (!lyricsEdited) add("USLT")
                        if (edit.artworkUri == null) add("APIC")
                    }
                    val lyrics = edit.lyrics?.let { raw ->
                        val parsed = Lyrics.fromEmbedded(raw)
                        if (parsed.timed.isNotEmpty()) Lyrics.formatTimedLrc(parsed.timed) else raw
                    }
                    Id3Writer.writeTo(
                        files.original, files.tagged, edit.title, edit.artist, edit.album,
                        lyrics, artwork, "image/jpeg", preserve,
                    )
                    if (Mp3Validation.verifiedDurationMs(files.tagged, duration) == null) return@withTarget false
                    // 快速操作只允许一个事务。取消可中断准备；开始改原件后直至校验或恢复完成均不挂起。
                    coroutineContext.ensureActive()
                    files.commit(target, input, output)
                }
            } finally {
                files.cleanUnused()
            }
        }
    }

    private fun withTarget(
        context: Context,
        target: TagWriteJournal.Target,
        requestPermission: Boolean = true,
        operation: (FileChannel, FileChannel) -> Boolean,
    ): CommitResult {
        val uri = Uri.parse(target.uri)
        if (uri.scheme != "content" || uri.authority != MediaStore.AUTHORITY) return CommitResult.Failed
        val resolver = context.contentResolver
        return try {
            val descriptor = try {
                resolver.openFileDescriptor(uri, "rw") ?: return CommitResult.Failed
            } catch (denied: SecurityException) {
                if (!requestPermission) return CommitResult.Failed
                val intent = when {
                    Build.VERSION.SDK_INT >= 30 -> MediaStore.createWriteRequest(resolver, listOf(uri)).intentSender
                    Build.VERSION.SDK_INT == 29 && denied is RecoverableSecurityException ->
                        denied.userAction.actionIntent.intentSender
                    else -> return CommitResult.Failed
                }
                return CommitResult.NeedsPermission(IntentSenderRequest.Builder(intent).build())
            }
            descriptor.use { fd ->
                check(identity(fd) == target.identity)
                ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd.fileDescriptor)).use { input ->
                    ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(fd.fileDescriptor)).use { output ->
                        val lock = output.channel.tryLock() ?: return CommitResult.Failed
                        try {
                            if (operation(input.channel, output.channel)) CommitResult.Success else CommitResult.Failed
                        } finally {
                            lock.release()
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            CommitResult.Failed
        }
    }

    private fun cachedCover(context: Context, track: Track, editedTrack: Track): ByteArray? {
        val display = SongEdits.get(context, track)?.applyTo(track) ?: track
        return OnlineArtwork.readCachedBytes(context, editedTrack)
            ?: OnlineArtwork.readCachedBytes(context, display)
            ?: OnlineArtwork.readCachedBytes(context, track)
    }

    private fun decodeAndCompressJpeg(context: Context, uri: Uri): ByteArray? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            val longest = maxOf(opts.outWidth, opts.outHeight)
            if (longest <= 0) return null
            var sample = 1
            while (longest / sample > MAX_COVER_EDGE * 2) sample *= 2
            opts.inSampleSize = sample
            opts.inJustDecodeBounds = false
            val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return null
            try {
                ByteArrayOutputStream().use { out ->
                    check(bmp.compress(Bitmap.CompressFormat.JPEG, 88, out))
                    out.toByteArray()
                }
            } finally {
                bmp.recycle()
            }
        } catch (_: Exception) {
            null
        }
    }
}
