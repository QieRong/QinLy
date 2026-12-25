package com.qinly.music.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qinly.music.data.MusicSourceSelection
import com.qinly.music.data.PresetMusicFreePlugin
import com.qinly.music.data.SourceOption
import com.qinly.music.data.isMusicFreePlugin
import com.qinly.music.data.isOpenExtension
import com.qinly.music.data.userScriptCount
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.downloadCenter
import com.qinly.music.i18n.sourceManagerExtras
import com.qinly.music.ui.components.QinlyDropdownMenu
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import java.net.URI

internal const val SOURCE_FILTER_SHOW_THRESHOLD = 7

internal fun countUserImportedSources(selection: MusicSourceSelection): Int =
    selection.userScriptCount + selection.configs.size +
        selection.mfPlugins.count { PresetMusicFreePlugin.find(it.id) == null }

internal fun canTestSourceOption(option: SourceOption): Boolean =
    option.resolver != null || option.config?.isBuiltin == false

internal fun hasSourceDetails(option: SourceOption): Boolean =
    option.resolver != null || option.config?.isBuiltin == false

internal fun formatSourceVersion(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    return if (trimmed.startsWith("v", ignoreCase = true)) trimmed else "v$trimmed"
}

internal fun extractDisplayHost(rawUrl: String?): String? {
    val trimmed = rawUrl?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    return runCatching {
        val uri = URI(trimmed)
        val host = uri.host?.trim().orEmpty()
        if (host.isEmpty()) null else if (uri.port in 1..65535 && uri.port != 80 && uri.port != 443) "$host:${uri.port}" else host
    }.getOrNull()
}

internal enum class SourceFilterMode { All, Enabled, Disabled }

internal fun filterSourceOptions(
    options: List<SourceOption>,
    query: String,
    filterMode: SourceFilterMode = SourceFilterMode.All,
    labelOf: (SourceOption) -> String,
): List<SourceOption> {
    val byState = when (filterMode) {
        SourceFilterMode.All -> options
        SourceFilterMode.Enabled -> options.filter { it.enabled }
        SourceFilterMode.Disabled -> options.filterNot { it.enabled }
    }
    val q = query.trim()
    if (q.isEmpty()) return byState
    return byState.filter { option ->
        labelOf(option).contains(q, ignoreCase = true) ||
            option.resolver?.version?.contains(q, ignoreCase = true) == true ||
            option.resolver?.author?.contains(q, ignoreCase = true) == true ||
            option.plugin?.version?.contains(q, ignoreCase = true) == true ||
            option.plugin?.author?.contains(q, ignoreCase = true) == true ||
            (option.config?.takeIf { !it.isBuiltin && !it.isOpenExtension && !it.isMusicFreePlugin }
                ?.displayHost?.contains(q, ignoreCase = true) == true)
    }
}

/** 音源管理页顶部名额摘要（已启用 n/10）与三态筛选条（全部 / 已启用 / 未启用），48dp 触控区自动换行。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SourceQuotaAndFilterBar(
    enabledCount: Int,
    maxEnabled: Int,
    filterMode: SourceFilterMode,
    palette: Palette,
    onFilterChange: (SourceFilterMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ex = LocalStrings.current.sourceManagerExtras
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = ex.enabledQuotaLabel(enabledCount, maxEnabled),
            style = AppTypography.bodySmall,
            color = if (enabledCount >= maxEnabled) palette.accent else palette.onBackgroundMuted,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                SourceFilterMode.All to ex.filterAll,
                SourceFilterMode.Enabled to ex.filterEnabled,
                SourceFilterMode.Disabled to ex.filterDisabled,
            ).forEach { (mode, label) ->
                val selected = filterMode == mode
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (selected) palette.accent.copy(alpha = 0.14f) else palette.surface,
                    border = BorderStroke(1.dp, if (selected) palette.accent else palette.divider),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .selectable(selected = selected, role = Role.Tab, onClick = { onFilterChange(mode) }),
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = AppTypography.bodySmall,
                            color = if (selected) palette.accent else palette.onBackground,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun sourceSwitchColors(palette: Palette) = SwitchDefaults.colors(
    checkedThumbColor = palette.onAccent,
    checkedTrackColor = palette.accent,
    checkedBorderColor = palette.accent,
    uncheckedThumbColor = palette.onBackgroundMuted,
    uncheckedTrackColor = palette.surface,
    uncheckedBorderColor = palette.divider,
    disabledCheckedThumbColor = palette.onAccent.copy(alpha = 0.7f),
    disabledCheckedTrackColor = palette.accent.copy(alpha = 0.45f),
    disabledCheckedBorderColor = palette.accent.copy(alpha = 0.45f),
    disabledUncheckedThumbColor = palette.onBackgroundMuted.copy(alpha = 0.5f),
    disabledUncheckedTrackColor = palette.surface,
    disabledUncheckedBorderColor = palette.divider.copy(alpha = 0.6f),
)

@Composable
internal fun SourceGroupCard(
    palette: Palette,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(16.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.divider.copy(alpha = 0.65f)),
    ) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
internal fun SourceFilterBar(
    query: String,
    palette: Palette,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    val ex = s.sourceManagerExtras
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        placeholder = {
            Text(
                text = ex.filterHint,
                style = AppTypography.bodyMedium,
                color = palette.onBackgroundMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingIcon = {
            Icon(
                imageVector = Lucide.Search,
                contentDescription = null,
                tint = palette.onBackgroundMuted,
                modifier = Modifier.size(18.dp),
            )
        },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = onClear, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Lucide.X,
                        contentDescription = s.clearSearch,
                        tint = palette.onBackgroundMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        } else null,
        singleLine = true,
        textStyle = AppTypography.bodyMedium.copy(color = palette.onBackground),
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = palette.accent,
            unfocusedBorderColor = palette.divider,
            focusedContainerColor = palette.surface,
            unfocusedContainerColor = palette.surface,
            cursorColor = palette.accent,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    )
}

/**
 * 单层音源行：名称 + 启用开关 + 横向三点更多菜单。
 * 开关区与右侧更多按钮触控分离，忙态或加载期间禁用防重入且保持视觉可辨。
 */
@Composable
internal fun SourceOptionRow(
    optionKey: String,
    label: String,
    enabled: Boolean,
    loading: Boolean,
    testing: Boolean,
    actionsAvailable: Boolean,
    canTest: Boolean,
    hasDetails: Boolean,
    compactHeight: Boolean,
    palette: Palette,
    onToggle: (Boolean) -> Unit,
    onTest: () -> Unit,
    onDetails: () -> Unit,
    onRemove: () -> Unit,
) {
    val s = LocalStrings.current
    val dc = s.downloadCenter
    val ex = s.sourceManagerExtras
    var menuOpen by remember(optionKey) { mutableStateOf(false) }
    val statusText = when {
        loading -> s.importingMusicSource
        testing -> dc.testingConnection
        else -> null
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (compactHeight) 52.dp else 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 快速连点开关时由外层 actionsAvailable 与统一 sourceOptionToggle 共同防重入。
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = if (compactHeight) 52.dp else 56.dp)
                .toggleable(
                    value = enabled,
                    enabled = actionsAvailable,
                    role = Role.Switch,
                    onValueChange = onToggle,
                )
                .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = label,
                    style = AppTypography.bodyLarge,
                    color = if (enabled) palette.onBackground else palette.onBackgroundMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (statusText != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = statusText,
                        style = AppTypography.bodySmall,
                        color = palette.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Switch(
                checked = enabled,
                enabled = actionsAvailable,
                onCheckedChange = null,
                colors = sourceSwitchColors(palette),
            )
        }
        Box(Modifier.padding(start = 4.dp, end = 4.dp)) {
            IconButton(
                onClick = { menuOpen = true },
                enabled = actionsAvailable,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Lucide.Ellipsis,
                    contentDescription = "${s.more} · $label",
                    tint = if (actionsAvailable) palette.onBackgroundMuted else palette.divider,
                    modifier = Modifier.size(20.dp),
                )
            }
            QinlyDropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                palette = palette,
                modifier = Modifier.widthIn(min = 168.dp),
            ) {
                if (canTest) {
                    DropdownMenuItem(
                        modifier = Modifier.heightIn(min = 48.dp),
                        enabled = actionsAvailable,
                        text = {
                            Text(
                                text = if (testing) dc.testingConnection else dc.testConnection,
                                style = AppTypography.bodyMedium,
                                color = if (actionsAvailable) palette.onBackground else palette.onBackgroundMuted,
                            )
                        },
                        onClick = {
                            menuOpen = false
                            onTest()
                        },
                    )
                }
                if (hasDetails) {
                    DropdownMenuItem(
                        modifier = Modifier.heightIn(min = 48.dp),
                        enabled = actionsAvailable,
                        text = {
                            Text(
                                text = ex.details,
                                style = AppTypography.bodyMedium,
                                color = palette.onBackground,
                            )
                        },
                        onClick = {
                            menuOpen = false
                            onDetails()
                        },
                    )
                }
                DropdownMenuItem(
                    modifier = Modifier.heightIn(min = 48.dp),
                    enabled = actionsAvailable,
                    text = {
                        Text(
                            text = s.removeMusicSource,
                            style = AppTypography.bodyMedium,
                            color = palette.accent,
                        )
                    },
                    onClick = {
                        menuOpen = false
                        onRemove()
                    },
                )
            }
        }
    }
}

@Composable
internal fun SourceEmptyCard(
    title: String,
    hint: String?,
    actionLabel: String?,
    palette: Palette,
    onAction: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    SourceGroupCard(palette = palette, modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                style = AppTypography.bodyLarge,
                color = palette.onBackground,
                textAlign = TextAlign.Center,
            )
            if (!hint.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = hint,
                    style = AppTypography.bodySmall,
                    color = palette.onBackgroundMuted,
                    textAlign = TextAlign.Center,
                )
            }
            if (!actionLabel.isNullOrBlank() && onAction != null) {
                Spacer(Modifier.height(10.dp))
                TextButton(
                    onClick = onAction,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(actionLabel, color = palette.accent)
                }
            }
        }
    }
}
