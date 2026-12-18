package com.qinly.music.ui.components

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.playback.LinkedFolderScanner
import com.qinly.music.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 混合删除顺序协调器（纯 Kotlin，供单测验证）：
 * 必须先完成需系统授权的 MediaStore 项，全部成功后再执行不可逆的 SAF 删除；
 * 若系统授权取消或媒体项删除失败，绝不触碰 SAF 原文件，并如实上报真实已删除集合。
 */
internal object MixedDeleteCoordinator {
    data class Outcome(
        val deleted: Set<String>,
        val complete: Boolean,
        val cancelled: Boolean = false,
    )

    suspend fun execute(
        mediaUris: List<String>,
        safUris: List<String>,
        deleteMediaBatch: suspend (List<String>) -> Outcome,
        deleteSafBatch: suspend (List<String>) -> Set<String>,
    ): Outcome {
        val total = mediaUris.size + safUris.size
        if (mediaUris.isEmpty()) {
            val safDeleted = if (safUris.isEmpty()) emptySet() else deleteSafBatch(safUris)
            return Outcome(deleted = safDeleted, complete = safDeleted.size == safUris.size)
        }
        val mediaOutcome = deleteMediaBatch(mediaUris)
        if (mediaOutcome.cancelled || !mediaOutcome.complete) {
            return Outcome(
                deleted = mediaOutcome.deleted,
                complete = false,
                cancelled = mediaOutcome.cancelled,
            )
        }
        val safDeleted = if (safUris.isEmpty()) emptySet() else deleteSafBatch(safUris)
        val merged = mediaOutcome.deleted + safDeleted
        return Outcome(deleted = merged, complete = merged.size >= total)
    }
}

/**
 * 本地文件删除确认弹窗：
 * - MediaStore 曲目走 Android 11+ MediaStore.createDeleteRequest 原生确认；
 * - SAF 关联文件夹曲目走 DocumentsContract.deleteDocument 安全删除，严禁传入 createDeleteRequest 导致崩溃；
 * - 多选同时包含两类 URI 时，先完成 MediaStore 系统授权并确认成功，再删 SAF 原文件，取消授权绝不造成部分丢失。
 */
@Composable
internal fun LocalDeleteDialog(
    uris: List<String>,
    label: String,
    palette: Palette,
    onFinish: (Set<String>) -> Unit,
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var submitted by rememberSaveable { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    val safUris = uris.filter(LinkedFolderScanner::isSafTrackUri)
    val mediaUris = uris.filterNot(LinkedFolderScanner::isSafTrackUri)
    var remaining by rememberSaveable(stateSaver = StringListSaver) { mutableStateOf(mediaUris.toList()) }
    var removed by rememberSaveable(stateSaver = StringListSaver) { mutableStateOf(emptyList()) }

    fun finish() {
        onFinish(removed.toSet())
    }

    suspend fun deleteSafUris(): Set<String> = withContext(Dispatchers.IO) {
        buildSet {
            for (raw in safUris) {
                val ok = try {
                    DocumentsContract.deleteDocument(resolver, Uri.parse(raw))
                } catch (_: SecurityException) {
                    false
                } catch (_: IllegalArgumentException) {
                    false
                } catch (_: UnsupportedOperationException) {
                    false
                }
                if (ok) add(raw)
            }
        }
    }

    suspend fun finishSafAfterMedia() {
        val deletedSaf = if (safUris.isNotEmpty()) deleteSafUris() else emptySet()
        if (deletedSaf.isNotEmpty()) removed = (removed + deletedSaf).distinct()
        if (removed.size < uris.size) failed = true else finish()
    }

    suspend fun deleteMediaFile(uri: String): Boolean = withContext(Dispatchers.IO) {
        resolver.delete(Uri.parse(uri), null, null) > 0
    }

    suspend fun deleteRemaining(): IntentSenderRequest? {
        while (remaining.isNotEmpty()) {
            val first = remaining.first()
            try {
                if (deleteMediaFile(first)) removed = (removed + first).distinct()
            } catch (error: SecurityException) {
                if (Build.VERSION.SDK_INT == 29 && error is RecoverableSecurityException) {
                    return IntentSenderRequest.Builder(error.userAction.actionIntent.intentSender).build()
                }
                failed = true
                return null
            } catch (_: IllegalArgumentException) {
                failed = true
                return null
            }
            remaining = remaining.drop(1)
        }
        // 仅当全部 MediaStore 项成功删除后，才执行不可逆 SAF 删除。
        if (removed.size < mediaUris.size) {
            failed = true
        } else {
            finishSafAfterMedia()
        }
        return null
    }

    // 保存本次提交的 URI，重复点击和系统返回都不会改到别的曲目。
    var confirmationResult by rememberSaveable { mutableStateOf<Int?>(null) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        confirmationResult = result.resultCode
    }
    androidx.compose.runtime.LaunchedEffect(confirmationResult) {
        val result = confirmationResult ?: return@LaunchedEffect
        if (result != Activity.RESULT_OK) {
            finish()
        } else if (Build.VERSION.SDK_INT >= 30) {
            removed = (removed + mediaUris).distinct()
            finishSafAfterMedia()
        } else {
            deleteRemaining()?.let {
                confirmationResult = null
                request.launch(it)
            }
        }
    }
    val writePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scope.launch { deleteRemaining() } else finish()
    }

    if (!submitted || failed) {
        AlertDialog(
            onDismissRequest = { finish() },
            title = { Text(if (failed) s.deleteFailed else s.deleteFiles(uris.size)) },
            text = if (failed) null else ({
                Text(listOf(label, s.deleteFileMessage).filter { it.isNotBlank() }.joinToString("\n\n"))
            }),
            containerColor = palette.background,
            titleContentColor = palette.onBackground,
            textContentColor = palette.onBackground,
            confirmButton = {
                TextButton(onClick = {
                    if (failed) {
                        finish()
                    } else if (!submitted) {
                        submitted = true
                        scope.launch {
                            if (mediaUris.isEmpty()) {
                                finishSafAfterMedia()
                                return@launch
                            }
                            if (Build.VERSION.SDK_INT >= 30) {
                                try {
                                    val pending = MediaStore.createDeleteRequest(resolver, mediaUris.map(Uri::parse))
                                    request.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                                } catch (_: SecurityException) {
                                    failed = true
                                } catch (_: IllegalArgumentException) {
                                    failed = true
                                }
                            } else if (Build.VERSION.SDK_INT <= 28 &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                                PackageManager.PERMISSION_GRANTED
                            ) {
                                writePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            } else {
                                deleteRemaining()?.let(request::launch)
                            }
                        }
                    }
                }) { Text(if (failed) s.close else s.deleteFiles(uris.size), color = palette.accent) }
            },
            dismissButton = {
                if (!failed) TextButton(onClick = { finish() }) { Text(s.cancel, color = palette.onBackground) }
            },
        )
    }
}
