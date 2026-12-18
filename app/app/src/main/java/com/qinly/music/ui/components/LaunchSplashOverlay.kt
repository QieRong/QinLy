package com.qinly.music.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * 冷启动品牌声波开场揭幕动画（全屏穿透状态栏、手势条与横屏挖孔）。
 *
 * 三段节奏约 1650ms。三柱声波与光环展开至 1080ms，字标从 240ms 淡入，完整标志停留至 1300ms，再用 350ms 退场。
 * 底层主界面并行完成初始化，揭幕后即刻可交互；关闭系统动画时 0ms 直接结束；播完从组合树移除。
 */
@Composable
internal fun LaunchSplashOverlay(
    palette: Palette,
    onFinished: () -> Unit,
) {
    val s = LocalStrings.current
    val reducedMotion = rememberReducedMotion()
    val emblemProgress = remember { Animatable(0f) }
    val wavePhase = remember { Animatable(0f) }
    val titleAlpha = remember { Animatable(0f) }
    val exitProgress = remember { Animatable(0f) }

    // 快速连点/滑动由根容器静默消费以防误触底层；切后台或系统关闭动画时直接安全收尾，不卡在启动幕布。
    LaunchedEffect(reducedMotion) {
        if (reducedMotion) {
            onFinished()
            return@LaunchedEffect
        }
        launch {
            emblemProgress.animateTo(1f, tween(460, easing = FastOutSlowInEasing))
        }
        launch {
            wavePhase.animateTo(1f, tween(1080, easing = LinearOutSlowInEasing))
        }
        launch {
            delay(240)
            titleAlpha.animateTo(1f, tween(380, easing = FastOutSlowInEasing))
        }
        delay(1300)
        exitProgress.animateTo(1f, tween(350, easing = FastOutSlowInEasing))
        onFinished()
    }

    val overlayAlpha = (1f - exitProgress.value).coerceIn(0f, 1f)
    val overlayScale = 1f + exitProgress.value * 0.045f
    val emblemScale = 0.86f + emblemProgress.value * 0.14f

    Box(
        modifier = Modifier
            .fillMaxSize()
            // 幕布驻留期间拦截并消费触摸，避免延长动画后用户误触穿透到底层主界面。
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            }
            .clearAndSetSemantics { }
            .graphicsLayer {
                alpha = overlayAlpha
                scaleX = overlayScale
                scaleY = overlayScale
            }
            .background(palette.background),
        contentAlignment = Alignment.Center,
    ) {
        // 柔和中心光晕：与全站播放页氛围光晕保持同一色阶克制感。
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension * 0.52f
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        palette.accent.copy(alpha = if (palette.isDark) 0.20f else 0.12f),
                        palette.accent.copy(alpha = if (palette.isDark) 0.06f else 0.04f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.46f),
                    radius = radius,
                ),
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .graphicsLayer {
                        scaleX = emblemScale
                        scaleY = emblemScale
                        alpha = emblemProgress.value
                    },
                contentAlignment = Alignment.Center,
            ) {
                // 外圈扩散微光环
                val ring = wavePhase.value
                Canvas(Modifier.fillMaxSize()) {
                    val r = size.minDimension * (0.34f + ring * 0.16f)
                    drawCircle(
                        color = palette.accent.copy(alpha = (1f - ring) * (if (palette.isDark) 0.34f else 0.28f)),
                        radius = r,
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                }
                // 中央柔底圆章 + 三根律动声波柱
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(CircleShape)
                        .background(palette.accent.copy(alpha = if (palette.isDark) 0.16f else 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(32.dp)) {
                        drawBrandWave(center, size.minDimension, wavePhase.value, palette.accent)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.graphicsLayer {
                    alpha = titleAlpha.value
                    translationY = (1f - titleAlpha.value) * 14f
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = s.appName,
                    style = AppTypography.titleLarge.copy(
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 2.sp,
                    ),
                    color = palette.onBackground,
                )
            }
        }
    }
}

/** 启动页与律脉共用的三柱声波，extent 为原 32dp 方形画布对应的像素边长。 */
internal fun DrawScope.drawBrandWave(center: Offset, extent: Float, phase: Float, color: Color) {
    val width = extent * (4.5f / 32f)
    val spacing = extent * (10f / 32f)
    val radius = CornerRadius(width / 2f, width / 2f)
    fun bar(dx: Float, heightRatio: Float) {
        val height = extent * heightRatio
        drawRoundRect(
            color = color,
            topLeft = Offset(center.x + dx - width / 2f, center.y - height / 2f),
            size = Size(width, height),
            cornerRadius = radius,
        )
    }
    fun pulse(t: Float) = sin((t.coerceIn(0f, 1f) * PI).toFloat())
    bar(-spacing, 0.40f + 0.32f * pulse(phase))
    bar(0f, 0.58f + 0.34f * pulse(phase * 0.90f + 0.18f))
    bar(spacing, 0.36f + 0.30f * pulse(phase * 0.85f + 0.32f))
}
