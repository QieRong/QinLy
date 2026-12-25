package com.qinly.music.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qinly.music.data.PresetMusicFreePlugin
import com.qinly.music.data.PresetResolver
import com.qinly.music.data.SourceOption
import com.qinly.music.data.isMusicFreePlugin
import com.qinly.music.data.isOpenExtension
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.sourceManage
import com.qinly.music.i18n.sourceManagerExtras
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette

@Composable
internal fun SourceDetailDialog(
    option: SourceOption,
    label: String,
    palette: Palette,
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    val ex = s.sourceManagerExtras
    val resolver = option.resolver
    val config = option.config
    val plugin = option.plugin
    val isPreset = resolver != null && PresetResolver.find(resolver.id) != null
    val isPresetPlugin = plugin != null && PresetMusicFreePlugin.find(plugin.id) != null
    val rows = buildList {
        (resolver?.version ?: plugin?.version)?.let(::formatSourceVersion)?.let { add(ex.versionLabel to it) }
        (resolver?.author ?: plugin?.author)?.trim()?.takeIf(String::isNotEmpty)?.let { add(ex.authorLabel to it) }
        val host = when {
            plugin != null && !isPresetPlugin -> plugin.displayHost.takeIf(String::isNotBlank)
            config != null && !config.isBuiltin && !config.isOpenExtension && !config.isMusicFreePlugin ->
                config.displayHost.takeIf(String::isNotBlank)
            resolver != null && !isPreset -> extractDisplayHost(resolver.sourceUrl) ?: extractDisplayHost(resolver.homepage)
            else -> null
        }
        host?.let { add(ex.hostLabel to it) }
        if (config?.isOpenExtension == true) {
            add(ex.descriptionLabel to ex.openExtensionDetail)
        }
        if (plugin != null) {
            add(ex.descriptionLabel to ex.pluginExtensionDetail)
        }
        resolver?.description?.trim()?.takeIf(String::isNotEmpty)?.let { add(ex.descriptionLabel to it) }
    }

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
                    .widthIn(max = 460.dp)
                    .fillMaxWidth(0.92f)
                    .heightIn(max = maxHeight * 0.88f),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, palette.divider),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = label,
                        style = AppTypography.displaySmall,
                        color = palette.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (rows.isEmpty()) {
                        Text(
                            text = ex.noExtraDetails,
                            style = AppTypography.bodyMedium,
                            color = palette.onBackgroundMuted,
                        )
                    } else {
                        rows.forEach { (field, value) ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = field,
                                    style = AppTypography.bodySmall,
                                    color = palette.onBackgroundMuted,
                                )
                                Text(
                                    text = value,
                                    style = AppTypography.bodyMedium,
                                    color = palette.onBackground,
                                )
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(s.close, color = palette.accent)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MusicSourceLinkDialog(
    link: String,
    placeholder: String,
    onLinkChange: (String) -> Unit,
    palette: Palette,
    onDismiss: () -> Unit,
    onImport: () -> Unit,
) {
    val s = LocalStrings.current
    val canImport = link.isNotBlank()
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth(0.92f)
                    .heightIn(max = maxHeight * 0.90f),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, palette.divider),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        text = s.importMusicSourceLink,
                        style = AppTypography.displaySmall,
                        color = palette.onBackground,
                    )
                    OutlinedTextField(
                        value = link,
                        onValueChange = onLinkChange,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(s.musicSourceLinkLabel) },
                        placeholder = {
                            Text(
                                text = placeholder,
                                style = AppTypography.bodySmall,
                                color = palette.onBackgroundMuted,
                            )
                        },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = palette.accent,
                            unfocusedBorderColor = palette.divider,
                            cursorColor = palette.accent,
                        ),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { if (canImport) onImport() }),
                    )
                    SourceAdaptiveDialogActions(
                        dismissLabel = s.cancel,
                        confirmLabel = s.importLabel,
                        confirmEnabled = canImport,
                        palette = palette,
                        onDismiss = onDismiss,
                        onConfirm = onImport,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SourceRemoveDialog(
    option: SourceOption,
    label: String,
    palette: Palette,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val s = LocalStrings.current
    val sm = s.sourceManage
    val restorable = option.config?.isBuiltin == true ||
        option.config?.isOpenExtension == true ||
        option.resolver?.let { PresetResolver.find(it.id) != null } == true ||
        option.plugin?.let { PresetMusicFreePlugin.find(it.id) != null } == true
    val bodyText = if (restorable) "$label\n${sm.deleteBuiltinMessage}" else label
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
                    .widthIn(max = 460.dp)
                    .fillMaxWidth(0.92f)
                    .heightIn(max = maxHeight * 0.88f),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, palette.divider),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        text = s.removeMusicSource,
                        style = AppTypography.displaySmall,
                        color = palette.onBackground,
                    )
                    Text(
                        text = bodyText,
                        style = AppTypography.bodyMedium,
                        color = palette.onBackgroundMuted,
                    )
                    SourceAdaptiveDialogActions(
                        dismissLabel = s.cancel,
                        confirmLabel = s.removeMusicSource,
                        confirmEnabled = true,
                        palette = palette,
                        onDismiss = onDismiss,
                        onConfirm = onConfirm,
                    )
                }
            }
        }
    }
}

/** 复用纯函数按实测单行宽自适应横排/竖排双按钮，防止六语种与 2.0x 大字号挤出孤字。 */
@Composable
private fun SourceAdaptiveDialogActions(
    dismissLabel: String,
    confirmLabel: String,
    confirmEnabled: Boolean,
    palette: Palette,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val labelStyle = MaterialTheme.typography.labelLarge
    val btnPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)

    @Composable
    fun dismissBtn(modifier: Modifier, singleLine: Boolean) {
        TextButton(
            onClick = onDismiss,
            contentPadding = btnPadding,
            modifier = modifier.heightIn(min = 48.dp),
        ) {
            Text(
                text = dismissLabel,
                color = palette.onBackground,
                style = labelStyle,
                textAlign = TextAlign.Center,
                maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                softWrap = !singleLine,
            )
        }
    }

    @Composable
    fun confirmBtn(modifier: Modifier, singleLine: Boolean) {
        Button(
            onClick = onConfirm,
            enabled = confirmEnabled,
            contentPadding = btnPadding,
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.accent,
                contentColor = palette.onAccent,
                disabledContainerColor = palette.divider,
                disabledContentColor = palette.onBackgroundMuted,
            ),
            modifier = modifier.heightIn(min = 48.dp),
        ) {
            Text(
                text = confirmLabel,
                style = labelStyle,
                textAlign = TextAlign.Center,
                maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                softWrap = !singleLine,
            )
        }
    }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val measure = rememberTextMeasurer()
        val density = LocalDensity.current
        val leftPx = measure.measure(dismissLabel, labelStyle, maxLines = 1, softWrap = false).size.width
        val rightPx = measure.measure(confirmLabel, labelStyle, maxLines = 1, softWrap = false).size.width
        val layout = computeAgreementButtonsLayout(
            leftTextPx = leftPx,
            rightTextPx = rightPx,
            maxWidthPx = constraints.maxWidth,
            horizontalPaddingPx = with(density) { 28.dp.roundToPx() },
            gapPx = with(density) { 10.dp.roundToPx() },
            minButtonPx = with(density) { 64.dp.roundToPx() },
        )
        if (!layout.stacked) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                dismissBtn(Modifier.weight(layout.leftMinPx.toFloat()), singleLine = true)
                confirmBtn(Modifier.weight(layout.rightMinPx.toFloat()), singleLine = true)
            }
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                dismissBtn(Modifier.fillMaxWidth(), singleLine = false)
                confirmBtn(Modifier.fillMaxWidth(), singleLine = false)
            }
        }
    }
}
