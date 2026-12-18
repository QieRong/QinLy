package com.qinly.music.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.Palette

/**
 * 「收起歌词」按钮。
 *
 * 单纯一个下箭头点了就切页太生硬，这里给两级反馈：
 * 按下时图标缩到 0.9 并浮出一圈极淡的圆底（120ms），松手弹回；
 * 抬起后整页由 LyricsView 的进场/退场过渡负责下沉淡出。
 * 不用水波纹：这个位置在深色封面上会糊成一块脏影。
 */
@Composable
fun CollapseButton(
    palette: Palette,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.9f else 1f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = 720f),
        label = "collapseScale",
    )
    val halo by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = tween(120),
        label = "collapseHalo",
    )
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(palette.onBackground.copy(alpha = 0.08f * halo))
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Lucide.ChevronDown,
            contentDescription = contentDescription,
            tint = palette.onBackground,
            modifier = Modifier
                .size(24.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
        )
    }
}
