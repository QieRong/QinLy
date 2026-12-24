package com.qinly.music.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.qinly.music.data.Track
import com.qinly.music.data.SongEdits
import com.qinly.music.playback.OnlineArtwork
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette

data class PlaylistRowLayout(val compact: Boolean, val stackDuration: Boolean)

internal fun playlistRowLayout(widthDp: Float, fontScale: Float): PlaylistRowLayout {
    // 预留封面、间距和 48dp 尾部操作。窄栏收紧操作区，大字时将时长移到副标题下。
    val stack = widthDp < 152f + 132f * fontScale
    return PlaylistRowLayout(compact = stack || widthDp < 340f || fontScale > 1.25f, stackDuration = stack)
}

/** 歌单优先显示歌手，同名单曲和缺失的专辑不重复占用第二行。 */
internal fun playlistSubtitle(track: Track): String {
    val album = OnlineArtwork.cleanMeta(track.album)
    return if (album.isEmpty() || album.equals(track.title.trim(), ignoreCase = true)) track.artist
    else listOf(track.artist, album).filter(String::isNotBlank).joinToString(" · ")
}

/** 本地曲库与「回到当前曲目」共用基准行高。 */
val TRACK_ROW_HEIGHT = 72.dp

/**
 * 曲目行。曲库保持 72dp 定位基准，歌单按字体与时长换行增高。
 * 歌单将播放标记放在歌名前，不额外占用序号列。其他列表保留原有定位基准。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(
    index: Int?,
    track: Track,
    palette: Palette,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
    onClick: () -> Unit = {},
    selected: Boolean? = null,
    enabled: Boolean = true,
    durationSpacing: Dp = 12.dp,
    /** 0..1：落点脉冲强度，按强调色混进行底色。0 时与原来的底色完全一致。 */
    highlight: Float = 0f,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    /** 副标题（歌手名）左侧的状态小标，如搜索结果本地已有/已下载时的 CircleCheck。 */
    subtitleBadge: ImageVector? = null,
    subtitleBadgeDescription: String? = null,
    playlistLayout: PlaylistRowLayout? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val revision by SongEdits.revision.collectAsState()
    val display = remember(track, revision) { SongEdits.get(context, track)?.applyTo(track) ?: track }
    val currentLabel = com.qinly.music.i18n.ExtraStrings.current.currentTrack
    val interaction = when {
        selected != null -> Modifier.toggleable(
            selected, enabled = enabled, role = Role.Checkbox, onValueChange = { onClick() },
        )
        onLongClick != null -> Modifier.combinedClickable(
            enabled = enabled, onClick = onClick, onLongClick = onLongClick, onLongClickLabel = onLongClickLabel,
        )
        else -> Modifier.clickable(enabled = enabled, onClick = onClick)
    }
    // 落点脉冲要在「行自己的底色」上做：以前这层 tint 画在父容器上，
    // 当前行又有不透明底色，结果永远被盖住，看起来像动效没生效。
    val baseColor = if (isCurrent) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent
    val rowColor = if (highlight <= 0.001f) baseColor
        else lerp(baseColor, palette.accent, highlight.coerceIn(0f, 1f))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (playlistLayout == null) Modifier.height(TRACK_ROW_HEIGHT)
                  else Modifier.heightIn(min = TRACK_ROW_HEIGHT))
            .background(rowColor)
            .then(if (isCurrent && selected == null) Modifier.semantics { stateDescription = currentLabel } else Modifier)
            .then(interaction),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (playlistLayout != null) {
            Spacer(Modifier.width(16.dp))
        } else {
            Box(
                Modifier
                    .width(2.dp)
                    .height(72.dp)
                    .background(if (isCurrent) palette.accent else androidx.compose.ui.graphics.Color.Transparent)
            )
            if (isCurrent && selected == null) {
                Box(Modifier.width(if (index == null) 28.dp else 38.dp), contentAlignment = Alignment.Center) {
                    PlayingIndicator(palette, active = isPlaying && !com.qinly.music.ui.theme.rememberReducedMotion())
                }
            } else if (index != null) {
                // 宽度按三位数留（本地库 329 首，序号会到 3 位），单行不折行
                Text(
                    text = index.toString().padStart(2, '0'),
                    modifier = Modifier
                        .width(38.dp)
                        .padding(start = 10.dp),
                    style = AppTypography.bodySmall,
                    color = palette.onBackgroundMuted,
                    maxLines = 1,
                    softWrap = false,
                )
            } else {
                Spacer(Modifier.width(12.dp))
            }
        }
        TrackArtwork(track, size = 48)
        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp, end = durationSpacing)
                .then(if (playlistLayout != null) Modifier.padding(vertical = 8.dp) else Modifier)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isCurrent && playlistLayout != null) {
                    PlayingIndicator(palette, active = isPlaying && !com.qinly.music.ui.theme.rememberReducedMotion())
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = display.title,
                    style = AppTypography.titleMedium,
                    fontWeight = if (isCurrent && playlistLayout != null) FontWeight.SemiBold else null,
                    color = if (isCurrent && playlistLayout == null) palette.accent else palette.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (subtitleBadge != null) {
                    Icon(
                        imageVector = subtitleBadge,
                        contentDescription = subtitleBadgeDescription,
                        tint = palette.accent,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    // 在线曲目经常没有专辑，空着还拼「·」会变成「周杰伦 · 」
                    text = when {
                        playlistLayout != null -> remember(display) { playlistSubtitle(display) }
                        display.album.isBlank() -> display.artist
                        else -> "${display.artist} · ${display.album}"
                    },
                    style = if (playlistLayout != null) AppTypography.bodyMedium else AppTypography.bodySmall,
                    color = palette.onBackgroundMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (playlistLayout?.stackDuration == true) {
                Text(track.duration, style = AppTypography.bodySmall, color = palette.onBackgroundMuted, maxLines = 1)
            }
        }
        if (playlistLayout?.stackDuration != true) {
            Text(track.duration, style = AppTypography.bodySmall, color = palette.onBackgroundMuted, maxLines = 1)
        }
        if (selected != null) {
            Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) {
                Checkbox(
                    checked = selected, onCheckedChange = null, modifier = Modifier.size(22.dp),
                    colors = CheckboxDefaults.colors(
                        checkedColor = palette.accent, uncheckedColor = palette.onBackgroundMuted,
                        checkmarkColor = palette.onAccent,
                    ),
                )
            }
        } else if (trailing != null) {
            trailing()
        } else Spacer(Modifier.width(20.dp))
    }
}

/** 无内嵌图时按曲目 ID 派生稳定柔和渐变，兼顾深浅两套主题对比。 */
@androidx.compose.runtime.Composable
fun brushOf(id: String): androidx.compose.ui.graphics.Brush {
    val scheme = MaterialTheme.colorScheme
    val pairs = listOf(
        scheme.surfaceContainerHighest to scheme.surfaceContainerLow,
        scheme.secondaryContainer to scheme.surfaceContainerHigh,
        scheme.tertiaryContainer to scheme.surfaceContainerLow,
        scheme.primaryContainer to scheme.surfaceContainerHigh,
    )
    val (start, end) = pairs[(id.hashCode() and Int.MAX_VALUE) % pairs.size]
    return androidx.compose.ui.graphics.Brush.linearGradient(listOf(start, end))
}
