package com.qinly.music.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qinly.music.data.*
import com.qinly.music.i18n.*
import com.qinly.music.ui.HintTone
import com.qinly.music.ui.Hints
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import kotlinx.coroutines.launch

@Composable
internal fun sourceOptionToggle(select: Boolean = false): (SourceOption, Boolean) -> Unit {
    val context = LocalContext.current
    val s = LocalStrings.current
    val scope = rememberCoroutineScope()
    return { option, on ->
        val preset = option.resolver?.let { PresetResolver.find(it.id) }
        val plugin = option.plugin
        val current = MusicSourcePrefs.observe(context).value
        val needsInstall = preset != null && current.lxSources.none { it.id == preset.id }
        val needsPluginInstall = plugin != null && MusicFreeStore.readScript(context, plugin.id) == null
        // 快速连点只受理首个初始化请求，切页后取消，未安装预置源/插件不在离线时拉取，已安装直接切换不重载。
        when {
            current.loadingResolverId != null -> Unit
            on && (needsInstall || needsPluginInstall) && AppPrefs.offlineOnly(context) -> Hints.show(s.wbUi.offlineModeBlocked)
            on && preset != null && needsInstall -> scope.launch {
                val result = MusicSourcePrefs.preparePreset(context, preset, activate = true)
                s.resolverError(result)?.let { Hints.show(it, tone = HintTone.Error) }
            }
            on && plugin != null && needsPluginInstall -> scope.launch {
                val result = MusicFreeSourceOps.prepareAndEnablePlugin(context, plugin, activate = true)
                s.resolverError(result)?.let { Hints.show(it, tone = HintTone.Error) }
            }
            else -> {
                if (!MusicSourcePrefs.changeOption(context, option.key, on, select)) {
                    Hints.show(s.musicSourcesFull, tone = HintTone.Error)
                }
            }
        }
    }
}

internal fun sourceButtonFits(widthPx: Int, searchMinPx: Int, buttonPx: Int, gapPx: Int): Boolean =
    widthPx >= searchMinPx + buttonPx + gapPx + 2

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchWithSource(
    sources: MusicSourceSelection,
    palette: Palette,
    enabled: Boolean,
    onOpen: () -> Unit,
    onManage: () -> Unit,
    field: @Composable (Modifier) -> Unit,
) {
    val s = LocalStrings.current
    // 评审 13 / D2：搜索页只展示已启用且具备搜索能力的曲库源，解析脚本单列于管理页不再顶替搜索目标。
    val options = remember(sources) { sources.searchableSourceOptions }
    val active = options.find { it.key == sources.selectedOptionKey } ?: options.firstOrNull()
    val hasResolverOnly = options.isEmpty() && sources.activeLxSource != null
    val label = active?.let { s.sourceOptionLabel(it) } ?: s.musicSources
    val toggle = sourceOptionToggle(select = true)
    var expanded by rememberSaveable { mutableStateOf(false) }
    val metrics = rememberWindowMetrics()
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val style = AppTypography.bodyMedium
        val textWidth = measurer.measure(label, style, maxLines = 1).size.width
        val target = with(density) { (textWidth.toDp() + 48.dp).coerceIn(72.dp, 148.dp) }
        val inline = with(density) {
            sourceButtonFits(constraints.maxWidth, 192.dp.roundToPx(), target.roundToPx(), 8.dp.roundToPx())
        }
        val button: @Composable () -> Unit = {
            OutlinedButton(
                enabled = enabled && sources.loadingResolverId == null,
                onClick = {
                    onOpen()
                    if (options.isEmpty()) {
                        if (hasResolverOnly) Hints.show(s.sourceManagerExtras.searchableRequiredHint)
                        onManage()
                    } else {
                        expanded = true
                    }
                },
                modifier = Modifier.width(if (inline) target else maxWidth).heightIn(min = 48.dp)
                    .semantics { contentDescription = s.musicSources + " · " + label },
                border = BorderStroke(1.dp, if (enabled) palette.accent else palette.divider),
                contentPadding = PaddingValues(horizontal = 10.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.accent),
            ) {
                Text(label, Modifier.weight(1f, fill = false), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(4.dp))
                Icon(Lucide.ChevronDown, null, Modifier.size(20.dp))
            }
        }
        if (inline) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                field(Modifier.weight(1f))
                button()
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                field(Modifier.fillMaxWidth())
                button()
            }
        }
    }
    if (!expanded || !enabled) return
    val close = { expanded = false }
    val body: @Composable (Boolean) -> Unit = { isBottomSheet ->
        SourcePicker(options, active?.key, palette, isBottomSheet, { close(); onManage() }) { option ->
            close()
            if (option.key != active?.key) toggle(option, true)
        }
    }
    if (metrics.useCenteredSheetDialog) {
        Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding().padding(12.dp), Alignment.Center) {
                Surface(
                    modifier = Modifier.widthIn(max = 480.dp).heightIn(max = (maxHeight * 0.85f).coerceAtMost(560.dp)),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                ) { body(false) }
            }
        }
    } else {
        ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) { body(true) }
    }
}

@Composable
private fun SourcePicker(
    options: List<SourceOption>,
    active: String?,
    palette: Palette,
    isBottomSheet: Boolean,
    onManage: () -> Unit,
    onSelect: (SourceOption) -> Unit,
) {
    val s = LocalStrings.current
    val extra = s.sourceManagerExtras
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = options.filter { s.sourceOptionLabel(it).contains(query.trim(), ignoreCase = true) }
    val state = rememberLazyListState()
    LaunchedEffect(query, active) {
        state.scrollToItem(if (query.isBlank()) filtered.indexOfFirst { it.key == active }.coerceAtLeast(0) else 0)
    }
    Column(
        Modifier.fillMaxWidth()
            .then(if (isBottomSheet) Modifier.imePadding().navigationBarsPadding() else Modifier)
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.musicSources, Modifier.weight(1f), color = palette.onBackground, style = AppTypography.titleMedium)
            IconAction(Lucide.Settings, palette, s.sourceManage.openSourceManager, onClick = onManage)
        }
        if (options.size > 7) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(extra.filterSources, maxLines = 1, color = palette.onBackgroundMuted) },
                leadingIcon = { Icon(Lucide.Search, null, tint = palette.onBackgroundMuted) },
                trailingIcon = { if (query.isNotEmpty()) IconAction(Lucide.X, palette, s.clearSearch, onClick = { query = "" }) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = palette.onBackground,
                    unfocusedTextColor = palette.onBackground,
                    focusedBorderColor = palette.accent,
                    unfocusedBorderColor = palette.divider,
                    cursorColor = palette.accent,
                ),
            )
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).selectableGroup(), state = state) {
            if (filtered.isEmpty()) item {
                Text(extra.noFilteredSources, Modifier.padding(vertical = 20.dp), color = palette.onBackgroundMuted)
            }
            items(filtered, key = { it.key }) { option ->
                val checked = option.key == active
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .selectable(checked, role = Role.RadioButton, onClick = { onSelect(option) })
                    .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(s.sourceOptionLabel(option), Modifier.weight(1f), style = AppTypography.bodyMedium,
                        color = if (checked) palette.accent else palette.onBackground)
                    if (checked) Icon(Lucide.Check, null, tint = palette.accent)
                }
                Hairline(palette)
            }
        }
    }
}
