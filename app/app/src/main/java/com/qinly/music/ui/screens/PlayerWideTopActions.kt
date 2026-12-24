package com.qinly.music.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.wbUi
import com.qinly.music.playback.LyricScrollPolicy
import com.qinly.music.ui.components.Hairline
import com.qinly.music.ui.components.IconAction
import com.qinly.music.ui.components.LineIcon
import com.qinly.music.ui.components.QinlyDropdownMenu
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.Palette

/**
 * 平板宽屏播放页顶栏单排「歌词选项」收纳菜单（从 `PlayerScreen.kt` 拆出）：
 * 将原歌词画布顶行的音译、译文、歌词工作台与搜词/导词统一收入顶栏单颗按钮，释放右侧歌词画布纵深。
 */
@Composable
internal fun PlayerWideLyricsMenuAction(
    palette: Palette,
    hasRomaji: Boolean,
    hasTranslation: Boolean,
    showRomaji: Boolean,
    showTranslation: Boolean,
    lyricOffsetMs: Long,
    onToggleRomaji: (Boolean) -> Unit,
    onToggleTranslation: (Boolean) -> Unit,
    onOpenWorkbench: () -> Unit,
    onSearchLyrics: () -> Unit,
    onImportLyrics: () -> Unit,
) {
    val s = LocalStrings.current
    val wb = s.wbUi
    var expanded by remember { mutableStateOf(false) }
    val activeTint = if (lyricOffsetMs != 0L) palette.accent else palette.onBackgroundMuted

    Box {
        IconAction(
            icon = Lucide.SlidersHorizontal,
            palette = palette,
            contentDescription = wb.lyricWorkbenchTitle,
            tint = activeTint,
            onClick = { expanded = true },
        )
        QinlyDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            palette = palette,
        ) {
            if (hasRomaji) {
                DropdownMenuItem(
                    text = { Text(s.toggleRomaji, color = palette.onBackground) },
                    leadingIcon = { LineIcon(Lucide.Type, palette, Modifier.size(18.dp), tint = if (showRomaji) palette.accent else palette.onBackgroundMuted) },
                    trailingIcon = if (showRomaji) ({
                        LineIcon(Lucide.Check, palette, Modifier.size(18.dp), tint = palette.accent)
                    }) else null,
                    onClick = {
                        expanded = false
                        onToggleRomaji(!showRomaji)
                    },
                )
            }
            if (hasTranslation) {
                DropdownMenuItem(
                    text = { Text(s.toggleTranslation, color = palette.onBackground) },
                    leadingIcon = { LineIcon(Lucide.Languages, palette, Modifier.size(18.dp), tint = if (showTranslation) palette.accent else palette.onBackgroundMuted) },
                    trailingIcon = if (showTranslation) ({
                        LineIcon(Lucide.Check, palette, Modifier.size(18.dp), tint = palette.accent)
                    }) else null,
                    onClick = {
                        expanded = false
                        onToggleTranslation(!showTranslation)
                    },
                )
            }
            if (hasRomaji || hasTranslation) {
                Hairline(palette)
            }
            DropdownMenuItem(
                text = {
                    val label = if (lyricOffsetMs != 0L) {
                        "${wb.lyricWorkbenchTitle} (${LyricScrollPolicy.formatOffsetSeconds(lyricOffsetMs)})"
                    } else wb.lyricWorkbenchTitle
                    Text(label, color = palette.onBackground)
                },
                leadingIcon = { LineIcon(Lucide.SlidersHorizontal, palette, Modifier.size(18.dp), tint = activeTint) },
                onClick = {
                    expanded = false
                    onOpenWorkbench()
                },
            )
            DropdownMenuItem(
                text = { Text(s.searchLyrics, color = palette.onBackground) },
                leadingIcon = { LineIcon(Lucide.Search, palette, Modifier.size(18.dp), tint = palette.onBackgroundMuted) },
                onClick = {
                    expanded = false
                    onSearchLyrics()
                },
            )
            DropdownMenuItem(
                text = { Text(s.importLyrics, color = palette.onBackground) },
                leadingIcon = { LineIcon(Lucide.ListPlus, palette, Modifier.size(18.dp), tint = palette.onBackgroundMuted) },
                onClick = {
                    expanded = false
                    onImportLyrics()
                },
            )
        }
    }
}
