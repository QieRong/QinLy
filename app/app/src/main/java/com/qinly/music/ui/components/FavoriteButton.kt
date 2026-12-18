package com.qinly.music.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion
import kotlinx.coroutines.launch

/**
 * 收藏按钮。
 *
 * 点亮收藏时形状（空心→实心）、颜色、1.18x 微弹缩放与一圈细腻强调色涟漪同步触发；
 * 取消收藏仅柔和切换，不播涟漪。首次组合不播动效，尊重系统减弱动画。
 */
@Composable
fun FavoriteButton(
    palette: Palette,
    favorite: Boolean,
    descriptionOn: String,
    descriptionOff: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = rememberReducedMotion()
    val scale = remember { Animatable(1f) }
    val ripple = remember { Animatable(1f) }
    var first by remember { mutableStateOf(true) }
    // 快速连续点击时 LaunchedEffect(favorite) 自动取消旧动画并从当前帧接续，不堆积。
    LaunchedEffect(favorite) {
        if (first) {
            first = false
            return@LaunchedEffect
        }
        if (reducedMotion) {
            scale.snapTo(1f)
            ripple.snapTo(1f)
            return@LaunchedEffect
        }
        if (favorite) {
            launch {
                ripple.snapTo(0f)
                ripple.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
            }
        } else {
            ripple.snapTo(1f)
        }
        scale.animateTo(1.18f, tween(90, easing = LinearOutSlowInEasing))
        scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow))
    }
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { selected = favorite },
        contentAlignment = Alignment.Center,
    ) {
        val progress = ripple.value
        if (progress in 0.01f..0.99f) {
            Canvas(Modifier.size(44.dp)) {
                val radius = size.minDimension * (0.24f + 0.24f * progress)
                drawCircle(
                    color = palette.accent.copy(alpha = (1f - progress) * 0.42f),
                    radius = radius,
                    style = Stroke(width = (2.dp.toPx() * (1f - progress * 0.6f)).coerceAtLeast(1f)),
                )
            }
        }
        Icon(
            imageVector = if (favorite) Lucide.HeartFilled else Lucide.Heart,
            contentDescription = if (favorite) descriptionOn else descriptionOff,
            tint = if (favorite) palette.accent else palette.onBackground,
            modifier = Modifier
                .size(24.dp)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                },
        )
    }
}

/** 列表行里的小号收藏键：命中区仍是 48dp，图标 22dp。 */
@Composable
fun FavoriteRowAction(
    palette: Palette,
    favorite: Boolean,
    descriptionOn: String,
    descriptionOff: String,
    onClick: () -> Unit,
) {
    FavoriteButton(
        palette = palette,
        favorite = favorite,
        descriptionOn = descriptionOn,
        descriptionOff = descriptionOff,
        onClick = onClick,
    )
}
