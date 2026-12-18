package com.qinly.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qinly.music.i18n.AppLanguage
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette

/**
 * 收纳式自适应语言选择器。
 *
 * - 手机竖屏：底部贴合圆角弹层，拇指单手易达；
 * - 手机横屏与平板（竖/横）：居中限高圆角对话框（最大宽 420dp，带细滚动条），
 *   彻底避免横屏矮视口下选项被裁切。
 * 每项均保留原语名称（如 日本語 / 한국어），防止误切外语后找不到母语。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LanguagePickerDialog(
    palette: Palette,
    currentCode: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val metrics = rememberWindowMetrics()
    val useCenteredDialog = metrics.useCenteredSheetDialog
    val selected = AppLanguage.fromCode(currentCode)
    if (useCenteredDialog) {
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
                        .widthIn(max = 420.dp)
                        .fillMaxWidth(0.92f)
                        .heightIn(max = (maxHeight * 0.88f).coerceAtMost(520.dp)),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    LanguageListContent(
                        palette = palette,
                        selected = selected,
                        onSelect = onSelect,
                        onDismiss = onDismiss,
                        showClose = true,
                    )
                }
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = {
                Box(
                    Modifier
                        .padding(top = 10.dp, bottom = 4.dp)
                        .size(width = 36.dp, height = 4.dp)
                        .background(palette.divider, RoundedCornerShape(2.dp)),
                )
            },
        ) {
            LanguageListContent(
                palette = palette,
                selected = selected,
                onSelect = onSelect,
                onDismiss = onDismiss,
                showClose = false,
                modifier = Modifier.navigationBarsPadding().padding(bottom = 12.dp),
            )
        }
    }
}

@Composable
private fun LanguageListContent(
    palette: Palette,
    selected: AppLanguage,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    showClose: Boolean,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    val scroll = rememberScrollState()
    val resolvedSystem = AppLanguage.fromLocale(java.util.Locale.getDefault())
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = if (showClose) 12.dp else 6.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = s.language,
                modifier = Modifier.weight(1f).semantics { heading() },
                style = AppTypography.titleLarge,
                color = palette.onBackground,
            )
            if (showClose) {
                IconAction(Lucide.X, palette, s.close, onClick = onDismiss)
            }
        }
        Hairline(palette)
        Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(scroll)
                    .selectableGroup()
                    .padding(vertical = 4.dp),
            ) {
                AppLanguage.selectableEntries.forEachIndexed { index, item ->
                    val isSelected = item == selected
                    val title = if (item == AppLanguage.System) s.systemLanguage else item.nativeLabel
                    val subtitle = if (item == AppLanguage.System) resolvedSystem.nativeLabel else null
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                // 连点直接幂等覆写目标语言并关闭弹层。
                                onClick = {
                                    onSelect(item.code)
                                    onDismiss()
                                },
                            )
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = AppTypography.bodyLarge,
                                color = if (isSelected) palette.accent else palette.onBackground,
                            )
                            if (subtitle != null) {
                                Text(
                                    text = subtitle,
                                    style = AppTypography.bodySmall,
                                    color = palette.onBackgroundMuted,
                                )
                            }
                        }
                        if (isSelected) {
                            LineIcon(Lucide.Check, palette, tint = palette.accent)
                        } else {
                            Spacer(Modifier.size(24.dp))
                        }
                    }
                    if (index < AppLanguage.selectableEntries.lastIndex) {
                        Hairline(palette, Modifier.padding(horizontal = 20.dp))
                    }
                }
            }
            ThinScrollbar(
                scrollState = scroll,
                palette = palette,
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 2.dp),
            )
        }
    }
}
