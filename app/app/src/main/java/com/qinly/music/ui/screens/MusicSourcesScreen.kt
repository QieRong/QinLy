package com.qinly.music.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.LxSourceEntry
import com.qinly.music.data.PresetResolver
import com.qinly.music.data.ResolverResult
import com.qinly.music.data.visibleResolvers
import com.qinly.music.data.MusicSourceConfig
import com.qinly.music.data.MusicSourcePrefs
import com.qinly.music.data.MusicSourceSelection
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.catalogSourceLabel
import com.qinly.music.i18n.downloadCenter
import com.qinly.music.i18n.resolverError
import com.qinly.music.i18n.resolverName
import com.qinly.music.i18n.resolvers
import com.qinly.music.i18n.wbUi
import com.qinly.music.i18n.sourceManage
import com.qinly.music.playback.HttpErrorKind
import com.qinly.music.playback.ImportedMusicSource
import com.qinly.music.playback.OnlineMusicSources
import com.qinly.music.ui.HintTone
import com.qinly.music.ui.Hints
import com.qinly.music.ui.components.Hairline
import com.qinly.music.ui.components.IconAction
import com.qinly.music.ui.components.LineIcon
import com.qinly.music.ui.components.QinlyDropdownMenu
import com.qinly.music.ui.components.ScrollableList
import com.qinly.music.ui.components.resolverToggle
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion
import kotlinx.coroutines.launch

private sealed interface RemovingSource {
    data class CustomV1(val config: MusicSourceConfig) : RemovingSource
    data class CustomLx(val entry: LxSourceEntry) : RemovingSource
    data class Builtin(val config: MusicSourceConfig) : RemovingSource
}

@Composable
private fun sourceSwitchColors(palette: Palette) = SwitchDefaults.colors(
    checkedThumbColor = palette.onAccent,
    checkedTrackColor = palette.accent,
    checkedBorderColor = palette.accent,
    uncheckedThumbColor = palette.onBackgroundMuted,
    uncheckedTrackColor = palette.surface,
    uncheckedBorderColor = palette.divider,
)

@Composable
internal fun MusicSourcesScreen(palette: Palette, onBack: () -> Unit) {
    val s = LocalStrings.current
    val sm = s.sourceManage
    val dc = s.downloadCenter
    val context = LocalContext.current
    val sources by remember(context) { MusicSourcePrefs.observe(context) }.collectAsState()
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotion()
    var importing by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var testingId by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<RemovingSource?>(null) }
    var importMenuOpen by remember { mutableStateOf(false) }
    var linkDialogOpen by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf("") }

    fun showImportToast(result: MusicSourcePrefs.ImportResult) {
        val (text, isError) = when (result) {
            is MusicSourcePrefs.ImportResult.LxImported -> buildString {
                append(if (result.updated) sm.lxUpdatedOk else sm.lxImportedOk)
                append(" · ")
            append(s.resolverName(result.entry))
                if (result.entry.version.isNotBlank()) append(" (v${result.entry.version.removePrefix("v")})")
                if (!result.initialized) append(" · " + sm.lxOfflineInit)
            } to false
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
                val result = MusicSourcePrefs.importFile(context, uri)
                showImportToast(result)
                importing = false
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

    val resolvers = sources.visibleResolvers
    val toggle = resolverToggle()
    val available = !importing && !refreshing && testingId == null && sources.loadingResolverId == null
    val hasCustom = resolvers.isNotEmpty() || sources.configs.isNotEmpty()

    ScrollableList(palette) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconAction(Lucide.ChevronLeft, palette, s.back, onClick = onBack)
                Text(s.musicSources, Modifier.weight(1f), style = AppTypography.displayMedium, color = palette.onBackground)
                // 一键更新远程链接音源：刷新中禁重入，旋转图标提供即时过程反馈，结果走悬浮 Toast 自动消失。
                IconButton(
                    onClick = {
                        if (available && AppPrefs.offlineOnly(context)) {
                            Hints.show(s.wbUi.offlineModeBlocked)
                        } else if (available) {
                            refreshing = true
                            scope.launch {
                                val res = MusicSourcePrefs.refreshRemoteSources(context)
                                if (res.total == 0) {
                                    Hints.show(sm.noRefreshableSources)
                                } else {
                                    Hints.show(
                                        sm.refreshSummary(res.updated, res.failed),
                                        tone = if (res.failed > 0 && res.updated == 0) HintTone.Error else HintTone.Info,
                                    )
                                }
                                refreshing = false
                            }
                        }
                    },
                    enabled = available,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Lucide.RotateCw,
                        contentDescription = sm.refreshSources,
                        tint = if (refreshing) palette.accent else palette.onBackground,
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
                    ) { Text(s.importMusicSource, color = palette.accent) }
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
                                // 占用期间禁用导入，快速连点只打开一个选择器或启动一次请求。
                                if (!importing && !refreshing) {
                                    importing = true
                                    importer.launch(arrayOf("*/*"))
                                }
                            },
                        )
                    }
                }
            }
        }

        if (hasCustom) {
            item(key = "external_sources_card") {
                SourceSectionLabel(dc.parsedScriptsSection, palette)
                SourceGroupCard(palette) {
                    resolvers.forEachIndexed { idx, entry ->
                        val active = sources.activeLxSourceId == entry.id
                        val channels = MusicSourceSelection.orderedDisplayCodes(entry.platforms)
                            .filter { it in setOf("A", "B", "C", "D") }
                            .joinToString(" · ")
                        val isTesting = testingId == entry.id
                        LxSourceRow(
                            entry = entry,
                            active = active,
                            badge = sm.lxBadge,
                            channelsText = channels,
                            testing = isTesting,
                            testEnabled = available,
                            loading = sources.loadingResolverId == entry.id,
                            palette = palette,
                            onToggle = { on -> toggle(entry, on) },
                            onTest = {
                                if (!available) return@LxSourceRow
                                if (AppPrefs.offlineOnly(context)) {
                                    Hints.show(s.wbUi.offlineModeBlocked)
                                    return@LxSourceRow
                                }
                                testingId = entry.id
                                val name = s.resolverName(entry)
                                Hints.show("${dc.testingConnection} · $name")
                                scope.launch {
                                    try {
                                        val preset = PresetResolver.find(entry.id)
                                        if (preset != null) {
                                            val result = MusicSourcePrefs.preparePreset(context, preset, activate = false)
                                            if (result != ResolverResult.Ready) {
                                                s.resolverError(result)?.let { Hints.show(it, tone = HintTone.Error) }
                                                return@launch
                                            }
                                        }
                                        val ready = MusicSourcePrefs.observe(context).value.lxSources.firstOrNull { it.id == entry.id }
                                            ?: return@launch
                                        val res = OnlineMusicSources.testLxSource(context, ready)
                                        val msg = if (res.totalChannels > 0) {
                                            dc.testLxResult(res.workingChannels.size, res.totalChannels, res.elapsedMs)
                                        } else s.resolvers.invalid
                                        Hints.show("$name · $msg", tone = if (res.ok) HintTone.Info else HintTone.Error)
                                    } finally {
                                        testingId = null
                                    }
                                }
                            },
                            onRemove = { removing = RemovingSource.CustomLx(entry) },
                        )
                        if (idx < resolvers.lastIndex || sources.configs.isNotEmpty()) {
                            Hairline(palette, Modifier.padding(horizontal = 16.dp))
                        }
                    }
                    sources.configs.forEachIndexed { idx, config ->
                        val isTesting = testingId == config.id
                        V1SourceRow(
                            name = s.catalogSourceLabel(config),
                            badge = sm.v1Badge,
                            subtitle = config.displayHost,
                            selected = sources.selected?.id == config.id,
                            testing = isTesting,
                            testEnabled = testingId == null && !importing && !refreshing,
                            palette = palette,
                            onSelect = { MusicSourcePrefs.select(context, config.id) },
                            onTest = {
                                if (testingId != null) return@V1SourceRow
                                testingId = config.id
                                Hints.show(dc.testingConnection)
                                scope.launch {
                                    val res = ImportedMusicSource.testConnection(config)
                                    testingId = null
                                    val msg = if (res.ok) {
                                        dc.testSuccess(res.elapsedMs)
                                    } else {
                                        val reason = when {
                                            res.statusCode != null -> "HTTP ${res.statusCode}"
                                            res.errorKind == HttpErrorKind.Timeout -> "Timeout"
                                            res.errorKind == HttpErrorKind.ParseError -> "Schema"
                                            else -> res.errorKind?.name ?: "Network"
                                        }
                                        dc.testFailed(reason)
                                    }
                                    Hints.show(msg, tone = if (res.ok) HintTone.Info else HintTone.Error)
                                }
                            },
                            onRemove = { removing = RemovingSource.CustomV1(config) },
                        )
                        if (idx < sources.configs.lastIndex) {
                            Hairline(palette, Modifier.padding(horizontal = 16.dp))
                        }
                    }
                }
            }
        }

        if (sources.visibleCatalogChannels.isNotEmpty()) {
            item(key = "default_sources_card") {
                Spacer(Modifier.height(if (hasCustom) 8.dp else 4.dp))
                SourceSectionLabel(dc.catalogChannelsSection, palette)
                SourceGroupCard(palette) {
                    val channels = sources.visibleCatalogChannels
                    channels.forEachIndexed { idx, channel ->
                        val label = s.catalogSourceLabel(channel)
                        val enabled = sources.isChannelEnabled(channel)
                        BuiltinSourceRow(
                            label = label,
                            subtitle = null,
                            enabled = enabled,
                            deletable = true,
                            palette = palette,
                            onToggle = { on -> MusicSourcePrefs.setBuiltinEnabled(context, channel.id, on) },
                            onDelete = { removing = RemovingSource.Builtin(channel) },
                        )
                        if (idx < channels.lastIndex) {
                            Hairline(palette, Modifier.padding(horizontal = 16.dp))
                        }
                    }
                }
            }
        }

        if (sources.deletedBuiltins.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    TextButton(
                        onClick = {
                            MusicSourcePrefs.restoreBuiltins(context)
                            Hints.show(sm.builtinsRestored)
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(sm.restoreBuiltins, color = palette.accent)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }

    if (linkDialogOpen) {
        MusicSourceLinkDialog(
            link = link,
            placeholder = sm.linkPlaceholder,
            onLinkChange = { link = it },
            palette = palette,
            onDismiss = { linkDialogOpen = false },
            onImport = {
                if (!importing && !refreshing) {
                    linkDialogOpen = false
                    importing = true
                    Hints.show(s.importingMusicSource)
                    val submittedLink = link
                    scope.launch {
                        val result = MusicSourcePrefs.importLink(context, submittedLink)
                        showImportToast(result)
                        if (result is MusicSourcePrefs.ImportResult.LxImported ||
                            result == MusicSourcePrefs.ImportResult.Imported ||
                            result == MusicSourcePrefs.ImportResult.Updated
                        ) link = ""
                        importing = false
                    }
                }
            },
        )
    }

    removing?.let { target ->
        val (titleText, bodyText) = when (target) {
            is RemovingSource.CustomV1 -> s.removeMusicSource to s.catalogSourceLabel(target.config)
            is RemovingSource.CustomLx -> s.removeMusicSource to if (PresetResolver.find(target.entry.id) != null) {
                "${s.resolverName(target.entry)}\n${sm.deleteBuiltinMessage}"
            } else s.resolverName(target.entry)
            is RemovingSource.Builtin -> s.removeMusicSource to
                "${s.catalogSourceLabel(target.config)}\n${sm.deleteBuiltinMessage}"
        }
        AlertDialog(
            onDismissRequest = { removing = null },
            containerColor = palette.background,
            title = { Text(titleText, color = palette.onBackground) },
            text = { Text(bodyText, color = palette.onBackgroundMuted) },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    when (target) {
                        is RemovingSource.CustomV1 -> MusicSourcePrefs.remove(context, target.config.id)
                        is RemovingSource.CustomLx -> MusicSourcePrefs.removeLxSource(context, target.entry.id)
                        is RemovingSource.Builtin -> MusicSourcePrefs.deleteBuiltin(context, target.config.id)
                    }
                }) { Text(s.removeMusicSource, color = palette.accent) }
            },
            dismissButton = {
                TextButton(onClick = { removing = null }) { Text(s.cancel, color = palette.onBackground) }
            },
        )
    }
}

@Composable
private fun SourceGroupCard(palette: Palette, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(16.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.divider.copy(alpha = 0.65f)),
    ) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
private fun SourceSectionLabel(title: String, palette: Palette) {
    Text(
        text = title,
        style = AppTypography.bodySmall,
        color = palette.onBackgroundMuted,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp),
    )
}

@Composable
private fun SourceTypeBadge(label: String, palette: Palette) {
    Text(
        text = label,
        style = AppTypography.bodySmall,
        color = palette.accent,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(palette.accent.copy(alpha = 0.14f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun LxSourceRow(
    entry: LxSourceEntry,
    active: Boolean,
    badge: String,
    channelsText: String,
    testing: Boolean,
    testEnabled: Boolean,
    loading: Boolean,
    palette: Palette,
    onToggle: (Boolean) -> Unit,
    onTest: () -> Unit,
    onRemove: () -> Unit,
) {
    val s = LocalStrings.current
    val dc = s.downloadCenter
    val versionLabel = entry.version.trim().takeIf(String::isNotEmpty)?.let { v ->
        if (v.startsWith("v", ignoreCase = true)) v else "v$v"
    }
    val name = s.resolverName(entry)
    val meta = if (loading) s.importingMusicSource
        else listOfNotNull(versionLabel, channelsText.takeIf(String::isNotBlank)).joinToString(" · ")
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .toggleable(value = active, enabled = testEnabled, role = Role.Switch, onValueChange = onToggle)
                .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).padding(end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = name,
                    style = AppTypography.bodyLarge,
                    color = if (active) palette.onBackground else palette.onBackgroundMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                SourceTypeBadge(badge, palette)
            }
            Switch(checked = active, enabled = testEnabled, onCheckedChange = null, colors = sourceSwitchColors(palette))
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = meta,
                style = AppTypography.bodySmall,
                color = palette.onBackgroundMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onTest,
                enabled = testEnabled,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(
                    text = if (testing) dc.testingConnection else dc.testConnection,
                    style = AppTypography.bodySmall,
                    color = if (testEnabled || testing) palette.accent else palette.onBackgroundMuted,
                )
            }
            IconButton(enabled = testEnabled, onClick = onRemove, modifier = Modifier.size(48.dp)) {
                Icon(Lucide.Trash2, "${s.removeMusicSource} · $name", tint = if (testEnabled) palette.onBackgroundMuted else palette.divider)
            }
        }
    }
}

@Composable
private fun V1SourceRow(
    name: String,
    badge: String,
    subtitle: String,
    selected: Boolean,
    testing: Boolean,
    testEnabled: Boolean,
    palette: Palette,
    onSelect: () -> Unit,
    onTest: () -> Unit,
    onRemove: () -> Unit,
) {
    val s = LocalStrings.current
    val dc = s.downloadCenter
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onSelect)
                .heightIn(min = 52.dp).padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).padding(end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = name,
                    style = AppTypography.bodyLarge,
                    color = palette.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                SourceTypeBadge(badge, palette)
            }
            if (selected) LineIcon(Lucide.Check, palette, tint = palette.accent)
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = subtitle,
                style = AppTypography.bodySmall,
                color = palette.onBackgroundMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onTest,
                enabled = testEnabled,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(
                    text = if (testing) dc.testingConnection else dc.testConnection,
                    style = AppTypography.bodySmall,
                    color = if (testEnabled || testing) palette.accent else palette.onBackgroundMuted,
                )
            }
            IconButton(enabled = testEnabled, onClick = onRemove, modifier = Modifier.size(48.dp)) {
                Icon(Lucide.Trash2, "${s.removeMusicSource} · $name", tint = if (testEnabled) palette.onBackgroundMuted else palette.divider)
            }
        }
    }
}

@Composable
private fun BuiltinSourceRow(
    label: String,
    subtitle: String?,
    enabled: Boolean,
    deletable: Boolean,
    palette: Palette,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    val s = LocalStrings.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .toggleable(value = enabled, role = Role.Switch, onValueChange = onToggle)
            .padding(start = 16.dp, end = if (deletable) 4.dp else 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = label,
                style = AppTypography.bodyLarge,
                color = if (enabled) palette.onBackground else palette.onBackgroundMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = AppTypography.bodySmall,
                    color = palette.onBackgroundMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Switch(checked = enabled, onCheckedChange = null, colors = sourceSwitchColors(palette))
        if (deletable) {
            IconAction(Lucide.Trash2, palette, "${s.removeMusicSource} · $label", onClick = onDelete)
        }
    }
}

@Composable
private fun MusicSourceLinkDialog(
    link: String,
    placeholder: String,
    onLinkChange: (String) -> Unit,
    palette: Palette,
    onDismiss: () -> Unit,
    onImport: () -> Unit,
) {
    val s = LocalStrings.current
    val canImport = link.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.background,
        title = { Text(s.importMusicSourceLink, color = palette.onBackground) },
        text = {
            OutlinedTextField(
                value = link,
                onValueChange = onLinkChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(s.musicSourceLinkLabel) },
                placeholder = { Text(placeholder, style = AppTypography.bodySmall) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (canImport) onImport() }),
            )
        },
        confirmButton = {
            TextButton(onClick = onImport, enabled = canImport, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(s.importLabel, color = if (canImport) palette.accent else palette.onBackgroundMuted)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(s.cancel, color = palette.onBackground)
            }
        },
    )
}
