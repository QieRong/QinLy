package com.qinly.music.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.playback.SleepTimer
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import kotlin.math.abs

/** 倍速档位。0.75 之外按 0.25 步进。 */
private val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

/** 定时档位，0 表示关闭。 */
private val SLEEP_MINUTES = listOf(0, 15, 30, 60)

private enum class SubPage { None, Speed, Sleep }

/**
 * 播放页「⋯」菜单，**两层弹窗**。
 *
 * 倍速和定时在入口上方再叠一层小窗，选完退回第一层。
 * 之所以不做成同层翻页：层叠能让人一眼看出「我在第二层，关掉就回到上一层」，
 * 以后再加设置也不会把第一层越拉越长。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerMenuSheet(
    palette: Palette,
    speed: Float,
    sleepMinutes: Int,
    sleepRemainingMs: Long,
    onSelectSpeed: (Float) -> Unit,
    onSelectSleep: (Int) -> Unit,
    soundSummary: String = "",
    outputSummary: String = "",
    onOpenSoundEffects: () -> Unit = {},
    onOpenAudioOutput: () -> Unit = {},
    onDownloadTrack: (() -> Unit)? = null,
    onEditSong: () -> Unit,
    onSearchLyrics: () -> Unit,
    onRematch: () -> Unit,
    onChooseLyricsFolder: () -> Unit,
    onDismiss: () -> Unit,
) {
    val s = LocalStrings.current
    var sub by remember { mutableStateOf(SubPage.None) }
    val mainSheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val subSheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val metrics = rememberWindowMetrics()
    val mainBody: @Composable (Boolean) -> Unit = { isBottomSheet ->
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .then(if (isBottomSheet) Modifier.navigationBarsPadding() else Modifier)
                .padding(bottom = if (isBottomSheet) 24.dp else 14.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = if (isBottomSheet) 8.dp else 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(s.more, Modifier.weight(1f), style = AppTypography.displaySmall, color = palette.onBackground)
                IconAction(Lucide.X, palette, s.close, onClick = onDismiss)
            }
            Hairline(palette)

            EntryRow(
                title = s.playbackSpeed,
                value = formatSpeed(speed),
                palette = palette,
            ) { sub = SubPage.Speed }
            Hairline(palette)

            EntryRow(
                title = s.sleepTimer,
                value = if (sleepMinutes > 0) SleepTimer.formatRemaining(sleepRemainingMs) else s.off,
                palette = palette,
            ) { sub = SubPage.Sleep }
            Hairline(palette)
            EntryRow(
                title = s.soundEffects,
                value = soundSummary,
                palette = palette,
                onClick = onOpenSoundEffects,
            )
            Hairline(palette)
            EntryRow(
                title = s.audioOutput,
                value = outputSummary,
                palette = palette,
                onClick = onOpenAudioOutput,
            )
            Hairline(palette)
            if (onDownloadTrack != null) {
                EntryRow(title = s.download, value = "", palette = palette, onClick = onDownloadTrack)
                Hairline(palette)
            }
            EntryRow(title = s.editSong, value = "", palette = palette, onClick = onEditSong)
            Hairline(palette)
            EntryRow(title = s.searchLyrics, value = "", palette = palette, onClick = onSearchLyrics)
            Hairline(palette)
            // 手动清一遍缓存再查：封面与歌词都可能停在旧结果上（LRCLIB 磁盘缓存 + 封面 LRU）
            EntryRow(title = s.rematchInfo, value = "", palette = palette, onClick = onRematch)
            Hairline(palette)
            EntryRow(title = s.chooseLyricsFolder, value = "", palette = palette, onClick = onChooseLyricsFolder)
        }
    }

    val subBody: @Composable (Boolean) -> Unit = { isBottomSheet ->
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .then(if (isBottomSheet) Modifier.navigationBarsPadding() else Modifier)
                .padding(bottom = if (isBottomSheet) 20.dp else 12.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = if (isBottomSheet) 8.dp else 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (sub == SubPage.Speed) s.playbackSpeed else s.sleepTimer,
                    modifier = Modifier.weight(1f),
                    style = AppTypography.displaySmall,
                    color = palette.onBackground,
                )
                if (sub == SubPage.Sleep && sleepRemainingMs > 0) {
                    Text(
                        text = SleepTimer.formatRemaining(sleepRemainingMs),
                        style = AppTypography.bodySmall,
                        color = palette.accent,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
                IconAction(Lucide.X, palette, s.close, onClick = { sub = SubPage.None })
            }
            Hairline(palette)

            if (sub == SubPage.Speed) {
                SPEEDS.forEach { value ->
                    PickRow(
                        label = formatSpeed(value),
                        selected = abs(value - speed) < 0.01f,
                        palette = palette,
                    ) {
                        onSelectSpeed(value)
                        sub = SubPage.None
                    }
                }
            } else {
                SLEEP_MINUTES.forEach { minutes ->
                    PickRow(
                        label = if (minutes == 0) s.off else s.minutesLabel(minutes),
                        selected = sleepMinutes == minutes,
                        palette = palette,
                    ) {
                        onSelectSleep(minutes)
                        sub = SubPage.None
                    }
                }
            }
        }
    }

    // 第一层：手机横屏与平板走居中限高弹窗，竖屏保持原生底部弹层。
    if (metrics.useCenteredSheetDialog) {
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
                        .heightIn(max = (maxHeight * 0.90f).coerceAtMost(620.dp)),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = palette.background,
                    contentColor = palette.onBackground,
                ) {
                    mainBody(false)
                }
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = mainSheet,
            containerColor = palette.background,
            contentColor = palette.onBackground,
        ) {
            mainBody(true)
        }
    }

    // 第二层：叠在第一层上面的档位窗
    if (sub != SubPage.None) {
        if (metrics.useCenteredSheetDialog) {
            Dialog(
                onDismissRequest = { sub = SubPage.None },
                properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
            ) {
                BoxWithConstraints(
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        modifier = Modifier
                            .widthIn(max = 400.dp)
                            .fillMaxWidth(0.86f)
                            .heightIn(max = (maxHeight * 0.86f).coerceAtMost(460.dp)),
                        shape = RoundedCornerShape(20.dp),
                        color = palette.background,
                        contentColor = palette.onBackground,
                    ) {
                        subBody(false)
                    }
                }
            }
        } else {
            ModalBottomSheet(
                onDismissRequest = { sub = SubPage.None },
                sheetState = subSheet,
                // 四周留白 + 全圆角：贴底的第二层会把第一层整个盖住，看不出"叠了一层"
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                shape = RoundedCornerShape(20.dp),
                containerColor = palette.background,
                contentColor = palette.onBackground,
            ) {
                subBody(true)
            }
        }
    }
}

/** 第一层的一行入口：标题 + 当前值 + 箭头。 */
@Composable
private fun EntryRow(
    title: String,
    value: String,
    palette: Palette,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = AppTypography.bodyLarge, color = palette.onBackground)
        if (value.isNotBlank()) {
            Text(value, Modifier.weight(0.7f).padding(start = 8.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                style = AppTypography.bodyMedium, color = palette.onBackgroundMuted)
        }
        Spacer(Modifier.width(6.dp))
        Icon(
            imageVector = Lucide.ChevronRight,
            contentDescription = null,
            tint = palette.onBackgroundMuted,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 第二层里的一项：选中时变强调色并打勾。 */
@Composable
private fun PickRow(
    label: String,
    selected: Boolean,
    palette: Palette,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = AppTypography.bodyLarge,
            color = if (selected) palette.accent else palette.onBackground,
        )
        if (selected) {
            Icon(
                imageVector = Lucide.Check,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(24.dp),
            )
        } else {
            Spacer(Modifier.size(24.dp))
        }
    }
    Hairline(palette)
}

/** 0.75 → 0.75x、1.5 → 1.5x、2 → 2.0x。整数除法会把 0.75 显示成 0.7，按小数位拼。 */
private fun formatSpeed(value: Float): String {
    val hundred = (value * 100).toInt()
    val whole = hundred / 100
    val frac = hundred % 100
    return when {
        frac == 0 -> "${whole}.0x"
        frac % 10 == 0 -> "${whole}.${frac / 10}x"
        else -> "${whole}.${frac.toString().padStart(2, '0')}x"
    }
}
