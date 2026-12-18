package com.qinly.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.qinly.music.data.AppPrefs
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.ui.theme.Palette
import kotlin.math.roundToInt

@Composable
internal fun ResizablePlayerPanes(
    palette: Palette, stacked: Boolean, modifier: Modifier = Modifier,
    cover: @Composable () -> Unit, lyrics: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember(context) { AppPrefs.prefs(context) }
    val key = if (stacked) "player_split_vertical" else "player_split_horizontal"
    var ratio by remember(key) { mutableFloatStateOf(prefs.getFloat(key, if (stacked) 0.50f else 0.535f)) }
    val latestLyrics by rememberUpdatedState(lyrics)
    val lyricContent = remember { movableContentOf { latestLyrics() } }
    val label = LocalStrings.current.resizePlayerPanes
    BoxWithConstraints(modifier) {
        val space = ((if (stacked) maxHeight else maxWidth) - 48.dp).coerceAtLeast(1.dp)
        val pixels = with(LocalDensity.current) { space.toPx() }
        val low = minOf(if (stacked) 352.dp else 264.dp, space * 0.63f) / space
        val high = 1f - minOf(if (stacked) 172.dp else 152.dp, space * 0.35f) / space
        val split = ratio.coerceIn(low, high)
        val interaction = remember { MutableInteractionSource() }
        val dragging by interaction.collectIsDraggedAsState()
        val gripColor by animateColorAsState(if (dragging) palette.accent else palette.onBackgroundMuted,
            tween(120), label = "splitGrip")
        fun save() { prefs.edit().putFloat(key, ratio.coerceIn(low, high)).apply() }
        val handle: @Composable () -> Unit = {
            Box(
                (if (stacked) Modifier.fillMaxWidth().height(48.dp) else Modifier.width(48.dp).fillMaxHeight())
                    .draggable(
                        orientation = if (stacked) Orientation.Vertical else Orientation.Horizontal,
                        // 快速拖动只更新同一比例，撞到边界即停；不在每个指针事件写偏好。
                        state = rememberDraggableState { delta ->
                            ratio = (ratio.coerceIn(low, high) + delta / pixels).coerceIn(low, high)
                        },
                        interactionSource = interaction,
                        onDragStopped = { save() },
                    )
                    .semantics {
                        contentDescription = label
                        stateDescription = "${(split * 100).roundToInt()}%"
                        progressBarRangeInfo = ProgressBarRangeInfo(split, low..high)
                        setProgress { value -> ratio = value.coerceIn(low, high); save(); true }
                    }.focusable(),
                contentAlignment = Alignment.Center,
            ) {
                Box((if (stacked) Modifier.fillMaxWidth().height(1.dp) else Modifier.width(1.dp).fillMaxHeight())
                    .background(palette.divider))
                Box((if (stacked) Modifier.size(36.dp, 4.dp) else Modifier.size(4.dp, 36.dp))
                    .background(gripColor, CircleShape))
            }
        }
        if (stacked) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.height(space * split).fillMaxWidth().clipToBounds()) { cover() }
                handle()
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) { lyricContent() }
            }
        } else {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(space * split).fillMaxHeight().clipToBounds()) { cover() }
                handle()
                Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) { lyricContent() }
            }
        }
    }
}
