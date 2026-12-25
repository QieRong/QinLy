package com.qinly.music.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.MusicFreeSourceOps
import com.qinly.music.data.MusicFreeStore
import com.qinly.music.data.MusicSourcePrefs
import com.qinly.music.data.PresetResolver
import com.qinly.music.data.ResolverResult
import com.qinly.music.data.MAX_ENABLED_SOURCES
import com.qinly.music.data.SourceOption
import com.qinly.music.data.allSourceOptions
import com.qinly.music.data.enabledSourceCount
import com.qinly.music.data.isMusicFreePlugin
import com.qinly.music.data.isOpenExtension
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.downloadCenter
import com.qinly.music.i18n.resolverError
import com.qinly.music.i18n.resolverName
import com.qinly.music.i18n.resolvers
import com.qinly.music.i18n.sourceManage
import com.qinly.music.i18n.sourceManagerExtras
import com.qinly.music.i18n.sourceOptionLabel
import com.qinly.music.i18n.wbUi
import com.qinly.music.playback.HttpErrorKind
import com.qinly.music.playback.ImportedMusicSource
import com.qinly.music.playback.OnlineMusicSources
import com.qinly.music.playback.OpenCatalogRegistry
import com.qinly.music.ui.HintTone
import com.qinly.music.ui.Hints
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.components.Hairline
import com.qinly.music.ui.components.IconAction
import com.qinly.music.ui.components.QinlyDropdownMenu
import com.qinly.music.ui.components.ScrollableList
import com.qinly.music.ui.components.sourceOptionToggle
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion
import kotlinx.coroutines.launch

@Composable
internal fun MusicSourcesScreen(palette: Palette, onBack: () -> Unit) {
    val s = LocalStrings.current
    val sm = s.sourceManage
    val dc = s.downloadCenter
    val ex = s.sourceManagerExtras
    val context = LocalContext.current
    val metrics = rememberWindowMetrics()
    val fontScale = LocalDensity.current.fontScale
    val sources by remember(context) { MusicSourcePrefs.observe(context) }.collectAsState()
    val legacyQuotaNotice by MusicSourcePrefs.legacyQuotaNotice.collectAsState()
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotion()
    val toggle = sourceOptionToggle()

    var importing by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var testingKey by remember { mutableStateOf<String?>(null) }
    var detailOptionKey by rememberSaveable { mutableStateOf<String?>(null) }
    var removingOptionKey by rememberSaveable { mutableStateOf<String?>(null) }
    var importMenuOpen by remember { mutableStateOf(false) }
    var linkDialogOpen by rememberSaveable { mutableStateOf(false) }
    var link by rememberSaveable { mutableStateOf("") }
    var filterOpen by rememberSaveable { mutableStateOf(false) }
    var filterQuery by rememberSaveable { mutableStateOf("") }
    var filterMode by rememberSaveable { mutableStateOf(SourceFilterMode.All) }

    val allOptions = sources.allSourceOptions
    val showFilterButton = allOptions.size > SOURCE_FILTER_SHOW_THRESHOLD || filterOpen || filterQuery.isNotEmpty()
    val displayedOptions = remember(allOptions, filterQuery, filterMode, s) {
        filterSourceOptions(allOptions, filterQuery, filterMode) { s.sourceOptionLabel(it) }
    }
    val primaryOptions = remember(displayedOptions) {
        displayedOptions.filterNot { it.config?.isOpenExtension == true || it.plugin != null }
    }
    val openOptions = remember(displayedOptions) {
        displayedOptions.filter { it.config?.isOpenExtension == true }
    }
    val pluginOptions = remember(displayedOptions) {
        displayedOptions.filter { it.plugin != null }
    }
    val enabledCount = remember(sources) { sources.enabledSourceCount }
    val available = !importing && !refreshing && testingKey == null && sources.loadingResolverId == null
    val compactHeight = metrics.isPhoneLandscape

    LaunchedEffect(allOptions, detailOptionKey, removingOptionKey) {
        if (allOptions.size <= SOURCE_FILTER_SHOW_THRESHOLD && filterQuery.isEmpty()) {
            filterOpen = false
        }
        if (detailOptionKey != null && allOptions.none { it.key == detailOptionKey }) {
            detailOptionKey = null
        }
        if (removingOptionKey != null && allOptions.none { it.key == removingOptionKey }) {
            removingOptionKey = null
        }
    }

    BackHandler(enabled = filterOpen) {
        filterQuery = ""
        filterOpen = false
    }

    fun showImportToast(result: MusicSourcePrefs.ImportResult) {
        val (text, isError) = when (result) {
            is MusicSourcePrefs.ImportResult.LxImported -> buildString {
                append(if (result.updated) sm.lxUpdatedOk else sm.lxImportedOk)
                append(" · ")
                append(s.resolverName(result.entry))
                formatSourceVersion(result.entry.version)?.let { append(" ($it)") }
                if (!result.initialized) append(" · " + sm.lxOfflineInit)
            } to false
            is MusicSourcePrefs.ImportResult.CollectionImported ->
                ex.collectionImported(result.summary.imported, result.summary.updated, result.summary.skippedDuplicate) to false
            is MusicSourcePrefs.ImportResult.Script -> s.lxInspected to false
            MusicSourcePrefs.ImportResult.Imported -> s.sourceImported to false
            MusicSourcePrefs.ImportResult.Updated -> s.sourceUpdated to false
            MusicSourcePrefs.ImportResult.Invalid -> s.invalidMusicSource to true
            MusicSourcePrefs.ImportResult.InvalidLink -> s.invalidMusicSourceLink to true
            MusicSourcePrefs.ImportResult.LinkUnavailable -> s.musicSourceLinkUnavailable to true
            MusicSourcePrefs.ImportResult.Conflict -> s.musicSourceConflict to true
            MusicSourcePrefs.ImportResult.Full -> s.musicSourcesFull to true
        }
        Hints.show(text, tone = if (isError) HintTone.Error else HintTone.Info)
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            importing = false
        } else {
            Hints.show(s.importingMusicSource)
            scope.launch {
                try {
                    val result = MusicSourcePrefs.importFile(context, uri)
                    showImportToast(result)
                } finally {
                    importing = false
                }
            }
        }
    }

    val spinTransition = rememberInfiniteTransition(label = "refreshSourcesSpin")
    val spinAngle by spinTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "refreshSourcesAngle",
    )

    fun runConnectionTest(option: SourceOption) {
        // 并发或离线时直接拦截，快速连点只执行一次测试并确保在 finally 释放忙态。
        if (!available) return
        if (AppPrefs.offlineOnly(context)) {
            Hints.show(s.wbUi.offlineModeBlocked)
            return
        }
        val label = s.sourceOptionLabel(option)
        val resolver = option.resolver
        val plugin = option.plugin
        val config = option.config
        when {
            plugin != null -> {
                testingKey = option.key
                Hints.show("${dc.testingConnection} · $label")
                scope.launch {
                    try {
                        if (MusicFreeStore.readScript(context, plugin.id) == null) {
                            val prep = MusicFreeSourceOps.prepareAndEnablePlugin(context, plugin, activate = false)
                            if (prep != ResolverResult.Ready) {
                                s.resolverError(prep)?.let { Hints.show(it, tone = HintTone.Error) }
                                return@launch
                            }
                        }
                        val res = OnlineMusicSources.testMusicFreePlugin(context, plugin)
                        val msg = if (res.ok) dc.testSearchSuccess(res.parsedTrackCount, res.elapsedMs)
                        else dc.testFailed(res.errorKind?.name ?: "Schema")
                        Hints.show("$label · $msg", tone = if (res.ok) HintTone.Info else HintTone.Error)
                    } finally {
                        testingKey = null
                    }
                }
            }
            resolver != null -> {
                testingKey = option.key
                Hints.show("${dc.testingConnection} · $label")
                scope.launch {
                    try {
                        val preset = PresetResolver.find(resolver.id)
                        if (preset != null) {
                            val result = MusicSourcePrefs.preparePreset(context, preset, activate = false)
                            if (result != ResolverResult.Ready) {
                                s.resolverError(result)?.let { Hints.show(it, tone = HintTone.Error) }
                                return@launch
                            }
                        }
                        val ready = MusicSourcePrefs.observe(context).value.lxSources.firstOrNull { it.id == resolver.id }
                            ?: return@launch
                        val res = OnlineMusicSources.testLxSource(context, ready)
                        val msg = if (res.totalChannels > 0) {
                            dc.testLxResult(res.workingChannels.size, res.totalChannels, res.elapsedMs)
                        } else s.resolvers.invalid
                        Hints.show("$label · $msg", tone = if (res.ok) HintTone.Info else HintTone.Error)
                    } finally {
                        testingKey = null
                    }
                }
            }
            config != null && !config.isBuiltin -> {
                testingKey = option.key
                Hints.show("${dc.testingConnection} · $label")
                scope.launch {
                    try {
                        val res = if (config.isOpenExtension) {
                            OpenCatalogRegistry.testConnection(config)
                        } else {
                            ImportedMusicSource.testConnection(config)
                        }
                        val msg = if (res.ok) {
                            if (res.searchable) dc.testSearchSuccess(res.parsedTrackCount, res.elapsedMs)
                            else dc.testSuccess(res.elapsedMs)
                        } else {
                            // 解析失败（即使 HTTP 200）优先展示 Schema 校验失败，不再被 HTTP 200 遮盖。
                            val reason = when {
                                res.errorKind == HttpErrorKind.ParseError -> "Schema"
                                res.errorKind == HttpErrorKind.Timeout -> "Timeout"
                                res.statusCode != null -> "HTTP ${res.statusCode}"
                                else -> res.errorKind?.name ?: "Network"
                            }
                            dc.testFailed(reason)
                        }
                        Hints.show("$label · $msg", tone = if (res.ok) HintTone.Info else HintTone.Error)
                    } finally {
                        testingKey = null
                    }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val maxContentWidth = if (maxWidth >= 600.dp && !compactHeight) 680.dp else maxWidth
        val titleStyle = when {
            fontScale > 1.3f || compactHeight -> AppTypography.titleMedium
            maxWidth < 380.dp || fontScale > 1.15f -> AppTypography.displaySmall
            else -> AppTypography.displayMedium
        }

        ScrollableList(palette) {
        item(key = "header") {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Row(
                    modifier = Modifier
                        .widthIn(max = maxContentWidth)
                        .fillMaxWidth()
                        .padding(
                            start = 4.dp,
                            end = 8.dp,
                            top = if (compactHeight) 2.dp else 4.dp,
                            bottom = if (compactHeight) 4.dp else 8.dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconAction(Lucide.ChevronLeft, palette, s.back, onClick = onBack)
                    Text(
                        text = s.musicSources,
                        modifier = Modifier.weight(1f),
                        style = titleStyle,
                        color = palette.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (showFilterButton) {
                        IconAction(
                            icon = Lucide.Search,
                            palette = palette,
                            contentDescription = if (filterOpen) "${s.close} · ${ex.filterSources}" else ex.filterSources,
                            tint = if (filterOpen || filterQuery.isNotEmpty()) palette.accent else null,
                            modifier = Modifier.semantics { this.selected = filterOpen },
                            onClick = {
                                if (filterOpen) {
                                    filterQuery = ""
                                    filterOpen = false
                                } else {
                                    filterOpen = true
                                }
                            },
                        )
                    }
                    // 一键更新音源：刷新中禁重入，旋转图标提供即时反馈并尊重减少动画。
                    IconButton(
                        onClick = {
                            if (!available) return@IconButton
                            if (AppPrefs.offlineOnly(context)) {
                                Hints.show(s.wbUi.offlineModeBlocked)
                            } else {
                                refreshing = true
                                scope.launch {
                                    try {
                                        val res = MusicSourcePrefs.refreshRemoteSources(context)
                                        if (res.total == 0) {
                                            Hints.show(sm.noRefreshableSources)
                                        } else {
                                            Hints.show(
                                                sm.refreshSummary(res.updated, res.failed),
                                                tone = if (res.failed > 0 && res.updated == 0) HintTone.Error else HintTone.Info,
                                            )
                                        }
                                    } finally {
                                        refreshing = false
                                    }
                                }
                            }
                        },
                        enabled = available,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Lucide.RotateCw,
                            contentDescription = sm.refreshSources,
                            tint = when {
                                refreshing -> palette.accent
                                available -> palette.onBackground
                                else -> palette.onBackgroundMuted
                            },
                            modifier = Modifier
                                .size(22.dp)
                                .graphicsLayer {
                                    rotationZ = if (refreshing && !reducedMotion) spinAngle else 0f
                                },
                        )
                    }
                    Box {
                        TextButton(
                            onClick = { importMenuOpen = true },
                            enabled = available,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                text = s.importMusicSource,
                                color = if (available) palette.accent else palette.onBackgroundMuted,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        QinlyDropdownMenu(
                            expanded = importMenuOpen,
                            onDismissRequest = { importMenuOpen = false },
                            palette = palette,
                            modifier = Modifier.widthIn(min = 196.dp),
                        ) {
                            DropdownMenuItem(
                                modifier = Modifier.heightIn(min = 48.dp),
                                text = { Text(s.importMusicSourceLink, color = palette.onBackground) },
                                onClick = {
                                    importMenuOpen = false
                                    linkDialogOpen = true
                                },
                            )
                            DropdownMenuItem(
                                modifier = Modifier.heightIn(min = 48.dp),
                                text = { Text(s.importMusicSourceFile, color = palette.onBackground) },
                                onClick = {
                                    importMenuOpen = false
                                    // 占用期间禁用导入，快速连点只打开一次文件选择器。
                                    if (available) {
                                        importing = true
                                        importer.launch(arrayOf("*/*"))
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        item(key = "quota_filter_bar") {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                SourceQuotaAndFilterBar(
                    enabledCount = enabledCount,
                    maxEnabled = MAX_ENABLED_SOURCES,
                    filterMode = filterMode,
                    palette = palette,
                    onFilterChange = { filterMode = it },
                    modifier = Modifier.widthIn(max = maxContentWidth),
                )
            }
        }

        legacyQuotaNotice?.let { notice ->
            item(key = "legacy_quota_notice") {
                Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                    SourceEmptyCard(
                        title = ex.legacyQuotaAdjusted(notice.disabledExcessKeys.size),
                        hint = null,
                        actionLabel = s.close,
                        palette = palette,
                        onAction = { MusicSourcePrefs.dismissLegacyQuotaNotice() },
                        modifier = Modifier.widthIn(max = maxContentWidth),
                    )
                }
            }
        }

        if (filterOpen) {
            item(key = "filter_bar") {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    SourceFilterBar(
                        query = filterQuery,
                        palette = palette,
                        onQueryChange = { filterQuery = it },
                        onClear = { filterQuery = "" },
                        modifier = Modifier.widthIn(max = maxContentWidth),
                    )
                }
            }
        }

        if (displayedOptions.isNotEmpty()) {
            if (primaryOptions.isNotEmpty()) {
                item(key = "unified_sources_card") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        SourceGroupCard(
                            palette = palette,
                            modifier = Modifier.widthIn(max = maxContentWidth),
                        ) {
                            primaryOptions.forEachIndexed { idx, option ->
                                key(option.key) {
                                    val label = s.sourceOptionLabel(option)
                                    val isLoading = option.resolver?.id?.let { it == sources.loadingResolverId } == true
                                    val isTesting = testingKey == option.key
                                    SourceOptionRow(
                                        optionKey = option.key,
                                        label = label,
                                        enabled = option.enabled,
                                        loading = isLoading,
                                        testing = isTesting,
                                        actionsAvailable = available,
                                        canTest = canTestSourceOption(option),
                                        hasDetails = hasSourceDetails(option),
                                        compactHeight = compactHeight,
                                        palette = palette,
                                        onToggle = { on -> toggle(option, on) },
                                        onTest = { runConnectionTest(option) },
                                        onDetails = { detailOptionKey = option.key },
                                        onRemove = { removingOptionKey = option.key },
                                    )
                                    if (idx < primaryOptions.lastIndex) {
                                        Hairline(palette, Modifier.padding(horizontal = 16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (openOptions.isNotEmpty()) {
                item(key = "open_extensions_heading") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            text = ex.openExtensionsHeading,
                            style = AppTypography.bodySmall,
                            color = palette.onBackgroundMuted,
                            modifier = Modifier
                                .widthIn(max = maxContentWidth)
                                .fillMaxWidth()
                                .padding(
                                    start = 24.dp,
                                    end = 24.dp,
                                    top = if (primaryOptions.isNotEmpty()) (if (compactHeight) 14.dp else 20.dp) else 4.dp,
                                    bottom = 8.dp,
                                ),
                        )
                    }
                }
                item(key = "open_extensions_card") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        SourceGroupCard(
                            palette = palette,
                            modifier = Modifier.widthIn(max = maxContentWidth),
                        ) {
                            openOptions.forEachIndexed { idx, option ->
                                key(option.key) {
                                    val label = s.sourceOptionLabel(option)
                                    val isTesting = testingKey == option.key
                                    SourceOptionRow(
                                        optionKey = option.key,
                                        label = label,
                                        enabled = option.enabled,
                                        loading = false,
                                        testing = isTesting,
                                        actionsAvailable = available,
                                        canTest = canTestSourceOption(option),
                                        hasDetails = hasSourceDetails(option),
                                        compactHeight = compactHeight,
                                        palette = palette,
                                        onToggle = { on -> toggle(option, on) },
                                        onTest = { runConnectionTest(option) },
                                        onDetails = { detailOptionKey = option.key },
                                        onRemove = { removingOptionKey = option.key },
                                    )
                                    if (idx < openOptions.lastIndex) {
                                        Hairline(palette, Modifier.padding(horizontal = 16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (pluginOptions.isNotEmpty()) {
                item(key = "plugin_extensions_heading") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            text = ex.pluginExtensionsHeading,
                            style = AppTypography.bodySmall,
                            color = palette.onBackgroundMuted,
                            modifier = Modifier
                                .widthIn(max = maxContentWidth)
                                .fillMaxWidth()
                                .padding(
                                    start = 24.dp,
                                    end = 24.dp,
                                    top = if (primaryOptions.isNotEmpty() || openOptions.isNotEmpty()) {
                                        if (compactHeight) 14.dp else 20.dp
                                    } else 4.dp,
                                    bottom = 8.dp,
                                ),
                        )
                    }
                }
                item(key = "plugin_extensions_card") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        SourceGroupCard(
                            palette = palette,
                            modifier = Modifier.widthIn(max = maxContentWidth),
                        ) {
                            pluginOptions.forEachIndexed { idx, option ->
                                key(option.key) {
                                    SourceOptionRow(
                                        optionKey = option.key,
                                        label = s.sourceOptionLabel(option),
                                        enabled = option.enabled,
                                        loading = sources.loadingResolverId == option.key,
                                        testing = testingKey == option.key,
                                        actionsAvailable = available,
                                        canTest = canTestSourceOption(option),
                                        hasDetails = hasSourceDetails(option),
                                        compactHeight = compactHeight,
                                        palette = palette,
                                        onToggle = { on -> toggle(option, on) },
                                        onTest = { runConnectionTest(option) },
                                        onDetails = { detailOptionKey = option.key },
                                        onRemove = { removingOptionKey = option.key },
                                    )
                                    if (idx < pluginOptions.lastIndex) {
                                        Hairline(palette, Modifier.padding(horizontal = 16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else if (filterQuery.isNotBlank() || filterMode != SourceFilterMode.All) {
            item(key = "filter_empty") {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    SourceEmptyCard(
                        title = ex.noFilteredSources,
                        hint = null,
                        actionLabel = s.clearSearch,
                        palette = palette,
                        onAction = {
                            filterQuery = ""
                            filterMode = SourceFilterMode.All
                        },
                        modifier = Modifier.widthIn(max = maxContentWidth),
                    )
                }
            }
        } else {
            item(key = "sources_empty") {
                val canRestore = sources.deletedBuiltins.isNotEmpty()
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    SourceEmptyCard(
                        title = ex.emptySourcesTitle,
                        hint = ex.emptySourcesHint,
                        actionLabel = if (canRestore) sm.restoreBuiltins else s.importMusicSource,
                        palette = palette,
                        onAction = {
                            if (canRestore) {
                                MusicSourcePrefs.restoreBuiltins(context)
                                Hints.show(sm.builtinsRestored)
                            } else {
                                importMenuOpen = true
                            }
                        },
                        modifier = Modifier.widthIn(max = maxContentWidth),
                    )
                }
            }
        }

        if (sources.deletedBuiltins.isNotEmpty() && allOptions.isNotEmpty()) {
            item(key = "restore_builtins") {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Row(
                        modifier = Modifier
                            .widthIn(max = maxContentWidth)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = if (compactHeight) 8.dp else 12.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        TextButton(
                            onClick = {
                                MusicSourcePrefs.restoreBuiltins(context)
                                Hints.show(sm.builtinsRestored)
                            },
                            enabled = available,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                text = sm.restoreBuiltins,
                                color = if (available) palette.accent else palette.onBackgroundMuted,
                            )
                        }
                    }
                }
            }
        }

        item(key = "bottom_spacer") {
            Spacer(Modifier.height(if (compactHeight) 16.dp else 24.dp))
        }
        }
    }

    if (linkDialogOpen) {
        MusicSourceLinkDialog(
            link = link,
            placeholder = sm.linkPlaceholder,
            onLinkChange = { link = it },
            palette = palette,
            onDismiss = { linkDialogOpen = false },
            onImport = {
                if (!available) return@MusicSourceLinkDialog
                if (AppPrefs.offlineOnly(context)) {
                    Hints.show(s.wbUi.offlineModeBlocked)
                    return@MusicSourceLinkDialog
                }
                linkDialogOpen = false
                importing = true
                Hints.show(s.importingMusicSource)
                val submittedLink = link
                scope.launch {
                    try {
                        val result = MusicSourcePrefs.importLink(context, submittedLink)
                        showImportToast(result)
                        if (result is MusicSourcePrefs.ImportResult.LxImported ||
                            result is MusicSourcePrefs.ImportResult.CollectionImported ||
                            result == MusicSourcePrefs.ImportResult.Imported ||
                            result == MusicSourcePrefs.ImportResult.Updated
                        ) {
                            link = ""
                        }
                    } finally {
                        importing = false
                    }
                }
            },
        )
    }

    detailOptionKey?.let { key ->
        allOptions.firstOrNull { it.key == key }?.let { option ->
            SourceDetailDialog(
                option = option,
                label = s.sourceOptionLabel(option),
                palette = palette,
                onDismiss = { detailOptionKey = null },
            )
        }
    }

    removingOptionKey?.let { key ->
        allOptions.firstOrNull { it.key == key }?.let { option ->
            SourceRemoveDialog(
                option = option,
                label = s.sourceOptionLabel(option),
                palette = palette,
                onDismiss = { removingOptionKey = null },
                onConfirm = {
                    removingOptionKey = null
                    val resolver = option.resolver
                    val plugin = option.plugin
                    val config = option.config
                    when {
                        plugin != null -> MusicSourcePrefs.removeMusicFreePlugin(context, plugin.id)
                        resolver != null -> MusicSourcePrefs.removeLxSource(context, resolver.id)
                        config != null && (config.isBuiltin || config.isOpenExtension) ->
                            MusicSourcePrefs.deleteBuiltin(context, config.id)
                        config != null -> MusicSourcePrefs.remove(context, config.id)
                    }
                },
            )
        }
    }
}
