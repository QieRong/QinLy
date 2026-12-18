package com.qinly.music.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.LxSourceEntry
import com.qinly.music.data.MusicSourcePrefs
import com.qinly.music.data.MusicSourceSelection
import com.qinly.music.data.PresetResolver
import com.qinly.music.data.visibleResolvers
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.catalogSourceLabel
import com.qinly.music.i18n.resolverError
import com.qinly.music.i18n.resolverName
import com.qinly.music.i18n.wbUi
import com.qinly.music.ui.HintTone
import com.qinly.music.ui.Hints
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion
import kotlinx.coroutines.launch

@Composable
internal fun resolverToggle(): (LxSourceEntry, Boolean) -> Unit {
    val context = LocalContext.current
    val s = LocalStrings.current
    val scope = rememberCoroutineScope()
    return { entry, on ->
        val preset = PresetResolver.find(entry.id)
        when {
            MusicSourcePrefs.observe(context).value.loadingResolverId != null -> Unit
            !on -> MusicSourcePrefs.setActiveLxSource(context, null)
            AppPrefs.offlineOnly(context) -> Hints.show(s.wbUi.offlineModeBlocked)
            preset == null -> MusicSourcePrefs.setActiveLxSource(context, entry.id)
            else -> scope.launch {
                val result = MusicSourcePrefs.preparePreset(context, preset, activate = true)
                s.resolverError(result)?.let { Hints.show(it, tone = HintTone.Error) }
            }
        }
    }
}

/**
 * 搜索页顶部多源切换胶囊栏：
 * - 默认内置通道严格使用匿名代号（音源 A～D），用户新导入音源直接按源自身名称展示，与音源管理页保持同步；
 * - 选中态通过强调色底 + 1.5dp 描边 + 对勾图标三重标识，并自动平滑滚入可视区；
 * - 快速切换只查询最终选中的通道，批量下载期间禁用切源。
 */
@Composable
internal fun SearchSourceTabs(
    sources: MusicSourceSelection,
    palette: Palette,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    val s = LocalStrings.current
    val list = sources.activeSearchSources
    val resolvers = sources.visibleResolvers
    val toggle = resolverToggle()
    val selected = list.indexOfFirst { it.id == sources.selected?.id }.coerceAtLeast(0)
    val listState = rememberLazyListState()
    val reducedMotion = rememberReducedMotion()

    LaunchedEffect(selected, list.size) {
        if (selected in list.indices) {
            if (reducedMotion) listState.scrollToItem(selected)
            else listState.animateScrollToItem(selected)
        }
    }

    Column(Modifier.fillMaxWidth()) {
        if (resolvers.isNotEmpty()) {
            val resolverState = rememberLazyListState()
            val active = resolvers.indexOfFirst { it.id == sources.activeLxSourceId }
            LaunchedEffect(active, resolvers.size) {
                if (active >= 0) {
                    if (reducedMotion) resolverState.scrollToItem(active) else resolverState.animateScrollToItem(active)
                }
            }
            LazyRow(
                state = resolverState,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp).selectableGroup(),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(resolvers, key = { _, entry -> entry.id }) { index, entry ->
                    val busy = entry.id == sources.loadingResolverId
                    SourceChannelPill(
                        label = s.resolverName(entry) + if (busy) "…" else "",
                        selected = index == active,
                        enabled = enabled && sources.loadingResolverId == null,
                        palette = palette,
                        reducedMotion = reducedMotion,
                        onClick = { toggle(entry, index != active) },
                    )
                }
            }
        }
        if (list.isNotEmpty()) {
            LazyRow(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(list, key = { _, src -> src.id }) { index, source ->
                    val isSelected = index == selected
                    SourceChannelPill(
                        label = s.catalogSourceLabel(source),
                        selected = isSelected,
                        enabled = enabled,
                        palette = palette,
                        reducedMotion = reducedMotion,
                        onClick = { if (!isSelected) onSelect(source.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SourceChannelPill(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    palette: Palette,
    reducedMotion: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.95f else 1f,
        animationSpec = tween(if (reducedMotion) 0 else 120),
        label = "sourcePillScale",
    )
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .selectable(
                selected = selected,
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = if (selected) palette.accent.copy(alpha = 0.16f) else palette.surface,
            border = BorderStroke(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) palette.accent else palette.divider,
            ),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selected) {
                    Icon(
                        imageVector = Lucide.Check,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = label,
                    modifier = Modifier.widthIn(max = 180.dp),
                    style = AppTypography.bodyMedium,
                    color = when {
                        !enabled -> palette.onBackgroundMuted.copy(alpha = 0.5f)
                        selected -> palette.accent
                        else -> palette.onBackgroundMuted
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
