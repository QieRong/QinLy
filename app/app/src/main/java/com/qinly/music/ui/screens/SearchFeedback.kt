package com.qinly.music.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qinly.music.i18n.ExtraStrings
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.ui.components.IconAction
import com.qinly.music.ui.components.ScrollableList
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette

@Composable
internal fun RecentSearches(
    history: List<String>,
    palette: Palette,
    discoverPlatform: String?,
    discover: DiscoverSession?,
    foreground: Boolean,
    position: LazyListState,
    modifier: Modifier,
    onScroll: () -> Unit,
    onChoose: (String) -> Unit,
    onClear: () -> Unit,
) {
    if (history.isEmpty() && discover == null) return
    val strings = LocalStrings.current
    val extra = ExtraStrings.current
    var confirming by rememberSaveable { mutableStateOf(false) }
    val list = position
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.collect { if (it) onScroll() }
    }
    val blocks = discover?.let { session ->
        collectionBlocks(discoverPlatform, session, palette, foreground, onScroll)
    }
    ScrollableList(palette, modifier.padding(top = 6.dp), state = list) {
        if (history.isNotEmpty()) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(strings.recent, Modifier.weight(1f), color = palette.onBackground, style = AppTypography.titleMedium)
                    IconAction(Lucide.Trash2, palette, extra.clearSearchHistory, onClick = { confirming = true })
                }
            }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(history, key = { it }) { term ->
                        SuggestionChip(
                            onClick = { onChoose(term) },
                            label = { Text(term, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            }
        }
        blocks?.invoke(this)
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            containerColor = palette.background,
            title = { Text(extra.clearSearchHistory, color = palette.onBackground) },
            text = { Text(extra.clearSearchHistoryMessage, color = palette.onBackground) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onClear()
                }) { Text(extra.clearSearchHistory, color = palette.accent) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(strings.cancel, color = palette.onBackground) }
            },
        )
    }
}

@Composable
internal fun SearchLoading(palette: Palette, modifier: Modifier) {
    val strings = LocalStrings.current
    Column(modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(strings.searching, color = palette.onBackgroundMuted, style = AppTypography.bodySmall)
        repeat(5) { index ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(48.dp).background(palette.divider))
                Column(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth(if (index % 2 == 0) 0.65f else 0.5f).height(14.dp).background(palette.divider))
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth(0.36f).height(10.dp).background(palette.divider))
                }
            }
        }
    }
}
