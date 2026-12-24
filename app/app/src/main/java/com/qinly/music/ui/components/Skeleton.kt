package com.qinly.music.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion

/**
 * 统一轻量原生骨架屏脉冲透明度：
 * 基于 `Palette` 与 `MaterialTheme.colorScheme` 语义色（零硬编码色值），
 * 尊重系统减少动画设置（关闭动画时固定展示温和静态底色，零高频闪烁）。
 */
@Composable
internal fun rememberSkeletonColor(palette: Palette): Color {
    val reducedMotion = rememberReducedMotion()
    val alpha = if (reducedMotion) {
        0.55f
    } else {
        val transition = rememberInfiniteTransition(label = "qinlySkeletonPulse")
        val animated by transition.animateFloat(
            initialValue = 0.36f,
            targetValue = 0.72f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1050, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "qinlySkeletonAlpha",
        )
        animated
    }
    val base = MaterialTheme.colorScheme.surfaceContainerHighest
    return base.copy(alpha = if (palette.isDark) alpha else (alpha * 0.92f).coerceIn(0.32f, 0.72f))
}

/** 曲目行骨架屏（用于搜索加载、榜单/歌单详情、我喜欢与最近记录首次加载）。 */
@Composable
internal fun TrackListSkeleton(
    palette: Palette,
    modifier: Modifier = Modifier,
    count: Int = 6,
    showIndex: Boolean = false,
) {
    val tone = rememberSkeletonColor(palette)
    val subTone = tone.copy(alpha = tone.alpha * 0.78f)
    Column(modifier.fillMaxWidth()) {
        repeat(count) { idx ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(TRACK_ROW_HEIGHT)
                    .padding(start = 16.dp, end = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showIndex) {
                    Box(
                        Modifier
                            .width(20.dp)
                            .height(12.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(subTone),
                    )
                    Spacer(Modifier.width(14.dp))
                }
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(tone),
                )
                Spacer(Modifier.width(12.dp))
                Column(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val titleFraction = when (idx % 3) {
                        0 -> 0.64f
                        1 -> 0.48f
                        else -> 0.74f
                    }
                    Box(
                        Modifier
                            .fillMaxWidth(titleFraction)
                            .height(14.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(tone),
                    )
                    Box(
                        Modifier
                            .fillMaxWidth(if (idx % 2 == 0) 0.38f else 0.46f)
                            .height(11.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(subTone),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Box(
                    Modifier
                        .width(34.dp)
                        .height(11.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(subTone),
                )
            }
        }
    }
}

/**
 * 卡片网格骨架屏（用于发现页榜单与推荐歌单分类切换加载）：
 * 与 `CollectionGrid` 共用同一列数断点与 1:1 封面比例，确保切换分类时列表总高度不塌缩跳回顶部。
 */
@Composable
internal fun CollectionGridSkeleton(
    palette: Palette,
    modifier: Modifier = Modifier,
    itemCount: Int = 6,
) {
    val tone = rememberSkeletonColor(palette)
    val subTone = tone.copy(alpha = tone.alpha * 0.78f)
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val columns = ((maxWidth.value + 12) / 116).toInt().coerceIn(3, 6)
        val rows = ((itemCount + columns - 1) / columns).coerceAtLeast(1)
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            repeat(rows) { rowIndex ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    repeat(columns) { colIndex ->
                        val flatIndex = rowIndex * columns + colIndex
                        if (flatIndex < itemCount) {
                            Column(Modifier.weight(1f).padding(bottom = 4.dp)) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(tone),
                                )
                                Spacer(Modifier.height(7.dp))
                                Box(
                                    Modifier
                                        .fillMaxWidth(if (flatIndex % 2 == 0) 0.85f else 0.72f)
                                        .height(13.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(tone),
                                )
                                Spacer(Modifier.height(6.dp))
                                Box(
                                    Modifier
                                        .fillMaxWidth(0.54f)
                                        .height(11.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(subTone),
                                )
                            }
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

/** 听歌回顾页概览与榜单骨架屏。 */
@Composable
internal fun ReviewOverviewSkeleton(
    palette: Palette,
    modifier: Modifier = Modifier,
) {
    val tone = rememberSkeletonColor(palette)
    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(2) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(84.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(tone),
                )
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(96.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(tone),
        )
        TrackListSkeleton(palette = palette, count = 4)
    }
}
