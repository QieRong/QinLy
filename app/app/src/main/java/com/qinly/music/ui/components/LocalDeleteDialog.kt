package com.qinly.music.ui.components

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.ActivityNotFoundException
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.playback.LinkedFolderScanner
import com.qinly.music.ui.theme.Palette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** 本地删除流程结束原因，用于区分完成、部分成功、系统拒权/取消与异常失败，防止调用方误删记录或误报。 */
internal enum class DeleteFinishReason {
    Completed,
    Partial,
    Cancelled,
    Failed,
}

internal data class LocalDeleteOutcome(
    val deletedUris: Set<String>,
    val reason: DeleteFinishReason,
)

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

    /** 判断异常是否属于可预期的本地文件删除失败（含 SAF FileNotFoundException），协程取消绝不吞掉。 */
    fun isExpectedDeleteFailure(error: Throwable): Boolean = when (error) {
        is CancellationException -> false
        is IOException,
        is SecurityException,
        is IllegalArgumentException,
        is IllegalStateException,
        is UnsupportedOperationException -> true
        else -> false
    }

    /** 汇总本次删除结束原因：仅按真实已删集合与失败/取消标记归因，杜绝取消或失败被当成成功。 */
    fun resolveFinishOutcome(
        requestedCount: Int,
        deletedUris: Set<String>,
        cancelled: Boolean,
        failed: Boolean,
    ): LocalDeleteOutcome {
        if (requestedCount <= 0) {
            return LocalDeleteOutcome(deletedUris = emptySet(), reason = DeleteFinishReason.Failed)
        }
        val reason = when {
            deletedUris.size >= requestedCount && !failed -> DeleteFinishReason.Completed
            deletedUris.isNotEmpty() -> DeleteFinishReason.Partial
            cancelled && !failed -> DeleteFinishReason.Cancelled
            else -> DeleteFinishReason.Failed
        }
        return LocalDeleteOutcome(deletedUris = deletedUris, reason = reason)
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
    skipConfirm: Boolean = false,
    onOutcome: ((LocalDeleteOutcome) -> Unit)? = null,
    onFinish: (Set<String>) -> Unit,
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var submitted by rememberSaveable { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    var finished by rememberSaveable { mutableStateOf(false) }
    val safUris = remember(uris) { uris.filter(LinkedFolderScanner::isSafTrackUri) }
    val mediaUris = remember(uris) { uris.filterNot(LinkedFolderScanner::isSafTrackUri) }
    var remaining by rememberSaveable(stateSaver = StringListSaver) { mutableStateOf(mediaUris.toList()) }
    var removed by rememberSaveable(stateSaver = StringListSaver) { mutableStateOf(emptyList()) }

    // 快速连点、关闭弹窗或配置变更重建后，同一删除会话仅允许回调一次结束结果。
    fun finish(cancelled: Boolean = false) {
        if (finished) return
        finished = true
        val deletedSet = removed.toSet()
        val outcome = MixedDeleteCoordinator.resolveFinishOutcome(
            requestedCount = uris.size,
            deletedUris = deletedSet,
            cancelled = cancelled,
            failed = failed,
        )
        onOutcome?.invoke(outcome)
        onFinish(deletedSet)
    }

    suspend fun deleteSafUris(): Set<String> = withContext(Dispatchers.IO) {
        buildSet {
            for (raw in safUris) {
                val ok = try {
                    DocumentsContract.deleteDocument(resolver, Uri.parse(raw))
                } catch (error: Throwable) {
                    if (MixedDeleteCoordinator.isExpectedDeleteFailure(error)) false else throw error
                }
                if (ok) add(raw)
            }
        }
    }

    suspend fun finishSafAfterMedia() {
        val deletedSaf = if (safUris.isNotEmpty()) deleteSafUris() else emptySet()
        if (deletedSaf.isNotEmpty()) removed = (removed + deletedSaf).distinct()
        if (removed.size < uris.size) failed = true else finish(cancelled = false)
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
            } catch (error: Throwable) {
                if (MixedDeleteCoordinator.isExpectedDeleteFailure(error)) {
                    failed = true
                    return null
                }
                throw error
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

    // 保存系统授权与权限回调结果，旋转重建后可继续消费且消费即清零，避免重复删除。
    var confirmationResult by rememberSaveable { mutableStateOf<Int?>(null) }
    var permissionResult by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        confirmationResult = result.resultCode
    }
    fun launchIntentSender(intentSenderRequest: IntentSenderRequest) {
        try {
            request.launch(intentSenderRequest)
        } catch (_: ActivityNotFoundException) {
            failed = true
        } catch (_: IntentSender.SendIntentException) {
            failed = true
        } catch (error: Throwable) {
            if (MixedDeleteCoordinator.isExpectedDeleteFailure(error)) failed = true else throw error
        }
    }
    androidx.compose.runtime.LaunchedEffect(confirmationResult) {
        val result = confirmationResult ?: return@LaunchedEffect
        if (finished) return@LaunchedEffect
        if (result != Activity.RESULT_OK) {
            finish(cancelled = true)
        } else if (Build.VERSION.SDK_INT >= 30) {
            removed = (removed + mediaUris).distinct()
            finishSafAfterMedia()
        } else {
            deleteRemaining()?.let(::launchIntentSender)
        }
        // 等挂起的删除完成后再清除键，避免重组取消当前 LaunchedEffect。
        confirmationResult = null
    }
    val writePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionResult = granted
    }
    androidx.compose.runtime.LaunchedEffect(permissionResult) {
        val granted = permissionResult ?: return@LaunchedEffect
        if (finished) return@LaunchedEffect
        if (granted) {
            deleteRemaining()?.let(::launchIntentSender)
        } else {
            finish(cancelled = true)
        }
        permissionResult = null
    }

    fun startDelete() {
        if (submitted || finished) return
        submitted = true
        scope.launch {
            if (uris.isEmpty()) {
                failed = true
                return@launch
            }
            if (mediaUris.isEmpty()) {
                finishSafAfterMedia()
                return@launch
            }
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    val pending = MediaStore.createDeleteRequest(resolver, mediaUris.map(Uri::parse))
                    launchIntentSender(IntentSenderRequest.Builder(pending.intentSender).build())
                } catch (error: Throwable) {
                    if (MixedDeleteCoordinator.isExpectedDeleteFailure(error)) failed = true else throw error
                }
            } else if (Build.VERSION.SDK_INT <= 28 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                try {
                    writePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } catch (_: ActivityNotFoundException) {
                    failed = true
                } catch (error: Throwable) {
                    if (MixedDeleteCoordinator.isExpectedDeleteFailure(error)) failed = true else throw error
                }
            } else {
                deleteRemaining()?.let(::launchIntentSender)
            }
        }
    }

    // 调用方已在业务弹窗完成二次确认时直接发起系统授权，旋转重建因 submitted=true 不会重复拉起。
    androidx.compose.runtime.LaunchedEffect(skipConfirm) {
        if (skipConfirm && !submitted && !finished) startDelete()
    }

    if (!finished && ((!submitted && !skipConfirm) || failed)) {
        AlertDialog(
            onDismissRequest = { finish(cancelled = !failed) },
            title = { Text(if (failed) s.deleteFailed else s.deleteFiles(uris.size)) },
            text = if (failed) null else ({
                Text(listOf(label, s.deleteFileMessage).filter { it.isNotBlank() }.joinToString("\n\n"))
            }),
            containerColor = palette.background,
            titleContentColor = palette.onBackground,
            textContentColor = palette.onBackground,
            confirmButton = {
                TextButton(
                    onClick = { if (failed) finish(cancelled = false) else startDelete() },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(if (failed) s.close else s.deleteFiles(uris.size), color = palette.accent) }
            },
            dismissButton = {
                if (!failed) {
                    TextButton(
                        onClick = { finish(cancelled = true) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(s.cancel, color = palette.onBackground) }
                }
            },
        )
    }
}
