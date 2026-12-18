package com.qinly.music.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette

data class TrackMenuAction(
    val icon: ImageVector,
    val label: String,
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val onClick: () -> Unit,
)

@Composable
fun TrackActionsMenu(
    title: String,
    palette: Palette,
    isCurrent: Boolean,
    isFavorite: Boolean,
    onPlayNext: () -> Unit,
    onToggleFavorite: () -> Unit,
    extra: TrackMenuAction,
    onAddToPlaylist: (() -> Unit)? = null,
    onOpen: () -> Unit = {},
) {
    val s = LocalStrings.current
    var expanded by remember(title) { mutableStateOf(false) }
    Box(Modifier.size(48.dp)) {
        IconAction(
            Lucide.Ellipsis, palette, "${s.more} $title",
            onClick = {
                if (!expanded) {
                    expanded = true
                    onOpen()
                }
            },
        )
        QinlyDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            palette = palette,
            modifier = Modifier.widthIn(min = 216.dp, max = 280.dp),
        ) {
            Text(
                text = title,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).semantics { heading() },
                style = AppTypography.titleMedium,
                color = palette.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val actions = listOfNotNull(
                TrackMenuAction(Lucide.ListStart, s.playNextAction, enabled = !isCurrent, onClick = onPlayNext),
                TrackMenuAction(
                    if (isFavorite) Lucide.HeartFilled else Lucide.Heart,
                    if (isFavorite) s.unfavorite else s.favorite,
                    selected = isFavorite,
                    onClick = onToggleFavorite,
                ),
                onAddToPlaylist?.let { TrackMenuAction(Lucide.ListPlus, s.addToPlaylist, onClick = it) },
                extra,
            )
            actions.forEach { action ->
                if (action === extra) Hairline(palette, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                // 下载进度只更新文案，操作类型变化则取消原按压，避免松手时执行新动作。
                key(action.icon, action.enabled) {
                    val ink = if (action.enabled) palette.onBackground else palette.onBackgroundMuted
                    DropdownMenuItem(
                        modifier = Modifier.heightIn(min = 48.dp).semantics {
                            if (action.selected) selected = true
                        },
                        enabled = action.enabled,
                        leadingIcon = {
                            LineIcon(action.icon, palette, tint = if (action.selected) palette.accent else ink)
                        },
                        text = {
                            Text(
                                text = action.label,
                                modifier = Modifier.padding(vertical = 8.dp),
                                style = AppTypography.bodyLarge,
                                color = ink,
                            )
                        },
                        onClick = {
                            // 快速连点只提交一次；系统返回或点菜单外仅关闭，不触发曲目操作。
                            if (!expanded || !action.enabled) return@DropdownMenuItem
                            expanded = false
                            action.onClick()
                        },
                    )
                }
            }
        }
    }
}
