package com.qinly.music.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qinly.music.data.AppPrefs
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.localManage
import com.qinly.music.playback.LinkedFolderScanner
import com.qinly.music.ui.HintTone
import com.qinly.music.ui.Hints
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette

/**
 * 方案 3B：关联外部音乐文件夹管理弹层（只关联不复制文件）：
 * - 清晰提示 Android 11+ 系统限制（不可直接选存储根目录或 Download 根目录，请选子目录）；
 * - 展示已关联文件夹列表、持久权限有效状态与一键取消关联；
 * - 添加/移除后由 AppPrefs.linkedFoldersFlow 自动联动 LocalAudioCatalog 立即重扫。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LinkedFoldersSheet(
    palette: Palette,
    onDismiss: () -> Unit,
) {
    val metrics = rememberWindowMetrics()
    if (metrics.useCenteredSheetDialog) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier
                        .widthIn(max = 480.dp)
                        .fillMaxWidth(0.92f)
                        .heightIn(max = (maxHeight * 0.90f).coerceAtMost(620.dp)),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    contentColor = palette.onBackground,
                ) {
                    LinkedFoldersBody(palette = palette, onDismiss = onDismiss, isBottomSheet = false)
                }
            }
        }
    } else {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            contentColor = palette.onBackground,
        ) {
            LinkedFoldersBody(palette = palette, onDismiss = onDismiss, isBottomSheet = true)
        }
    }
}

@Composable
private fun LinkedFoldersBody(
    palette: Palette,
    onDismiss: () -> Unit,
    isBottomSheet: Boolean,
) {
    val s = LocalStrings.current
    val lm = s.localManage
    val context = LocalContext.current
    val linkedUris by remember(context) { AppPrefs.linkedFoldersFlow(context) }.collectAsState()
    val folders = remember(linkedUris) { LinkedFolderScanner.inspectFolders(context) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (LinkedFolderScanner.linkFolder(context, uri)) {
            Hints.show(lm.folderLinkedToast)
        } else {
            Hints.show(lm.folderLinkFailedToast, tone = HintTone.Error)
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .then(if (isBottomSheet) Modifier.navigationBarsPadding() else Modifier)
            .padding(bottom = 20.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = if (isBottomSheet) 0.dp else 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = lm.linkedFoldersTitle,
                modifier = Modifier.weight(1f).semantics { heading() },
                style = AppTypography.titleLarge,
                color = palette.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconAction(Lucide.X, palette, s.close, onClick = onDismiss)
        }

        Text(
            text = lm.linkedFoldersSubtitle,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            style = AppTypography.bodySmall,
            color = palette.onBackgroundMuted,
        )

        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, palette.divider),
        ) {
            Text(
                text = lm.linkedFoldersLimitHint,
                modifier = Modifier.padding(12.dp),
                style = AppTypography.bodySmall,
                color = palette.onBackgroundMuted,
            )
        }

        Spacer(Modifier.height(4.dp))
        Hairline(palette)

        if (folders.isEmpty()) {
            Text(
                text = lm.linkedFoldersEmpty,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp),
                style = AppTypography.bodyMedium,
                color = palette.onBackgroundMuted,
            )
        } else {
            folders.forEach { folder ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LineIcon(
                        Lucide.ListMusic,
                        palette,
                        Modifier.size(20.dp),
                        tint = if (folder.readable) palette.accent else palette.onBackgroundMuted,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = folder.displayName,
                            style = AppTypography.bodyLarge,
                            color = palette.onBackground,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!folder.readable) {
                            Text(
                                text = lm.folderPermissionLost,
                                style = AppTypography.bodySmall,
                                color = palette.accent,
                            )
                        }
                    }
                    IconAction(
                        icon = Lucide.Trash2,
                        palette = palette,
                        contentDescription = "${lm.removeLinkedFolder} · ${folder.displayName}",
                        tint = palette.onBackgroundMuted,
                        onClick = {
                            LinkedFolderScanner.unlinkFolder(context, folder.treeUri)
                            Hints.show(lm.folderRemovedToast)
                        },
                    )
                }
                Hairline(palette)
            }
        }

        Spacer(Modifier.height(14.dp))
        Button(
            onClick = {
                try {
                    picker.launch(null)
                } catch (_: android.content.ActivityNotFoundException) {
                    Hints.show(lm.folderLinkFailedToast, tone = HintTone.Error)
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .heightIn(min = 48.dp),
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.accent,
                contentColor = palette.onAccent,
            ),
        ) {
            Icon(Lucide.ListPlus, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(lm.addLinkedFolder, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
