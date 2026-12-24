package com.qinly.music.ui.screens

import com.qinly.music.playback.DownloadTaskRecord
import com.qinly.music.playback.Downloader
import com.qinly.music.ui.components.DeleteFinishReason
import com.qinly.music.ui.components.LocalDeleteOutcome

/** 只保存重建删除弹窗和核对系统授权结果所需的字段。 */
internal data class PendingDownloadDelete(
    val taskId: String,
    val title: String,
    val targetUri: String?,
    val canDeleteFile: Boolean,
)

internal enum class DownloadDeleteHint {
    RecordRemoved,
    RecordNotRemoved,
    RecordAndFileDeleted,
    LocalFileDeletedOnly,
    FileDeleteCancelledKept,
    CompletedCleared,
    NoCompletedToClear,
    None,
}

internal data class FileDeletePostAction(
    val shouldCleanupRecordAndLibrary: Boolean,
    val hint: DownloadDeleteHint,
)

/** 删除请求互斥，提示和清理动作由实际结果决定。 */
internal object DownloadDeleteFlow {
    fun toPending(record: DownloadTaskRecord): PendingDownloadDelete = PendingDownloadDelete(
        taskId = record.taskId,
        title = record.track.title,
        targetUri = record.targetUri,
        canDeleteFile = record.phase == Downloader.Phase.Done && !record.targetUri.isNullOrBlank(),
    )

    fun savePending(target: PendingDownloadDelete?): List<String> {
        if (target == null) return emptyList()
        return listOf(
            target.taskId,
            target.title,
            target.targetUri.orEmpty(),
            if (target.canDeleteFile) "1" else "0",
        )
    }

    fun restorePending(saved: List<String>): PendingDownloadDelete? {
        if (saved.size < 4 || saved[0].isBlank()) return null
        return PendingDownloadDelete(
            taskId = saved[0],
            title = saved[1],
            targetUri = saved[2].ifBlank { null },
            canDeleteFile = saved[3] == "1",
        )
    }

    fun canStartNewDelete(
        confirmRemoveTarget: PendingDownloadDelete?,
        pendingFileDelete: PendingDownloadDelete?,
        confirmClearDone: Boolean,
    ): Boolean = confirmRemoveTarget == null && pendingFileDelete == null && !confirmClearDone

    fun resolveRecordOnlyHint(removed: Boolean): DownloadDeleteHint =
        if (removed) DownloadDeleteHint.RecordRemoved else DownloadDeleteHint.RecordNotRemoved

    fun resolveClearDoneHint(cleared: Boolean): DownloadDeleteHint =
        if (cleared) DownloadDeleteHint.CompletedCleared else DownloadDeleteHint.NoCompletedToClear

    fun resolveFileDeletePostAction(
        outcome: LocalDeleteOutcome,
        removeRecord: () -> Boolean,
    ): FileDeletePostAction {
        if (outcome.deletedUris.isNotEmpty()) {
            val recordRemoved = removeRecord()
            return FileDeletePostAction(
                shouldCleanupRecordAndLibrary = true,
                hint = if (recordRemoved) {
                    DownloadDeleteHint.RecordAndFileDeleted
                } else {
                    DownloadDeleteHint.LocalFileDeletedOnly
                },
            )
        }
        val hint = when (outcome.reason) {
            DeleteFinishReason.Cancelled -> DownloadDeleteHint.FileDeleteCancelledKept
            DeleteFinishReason.Failed,
            DeleteFinishReason.Partial,
            DeleteFinishReason.Completed -> DownloadDeleteHint.None
        }
        return FileDeletePostAction(shouldCleanupRecordAndLibrary = false, hint = hint)
    }
}
