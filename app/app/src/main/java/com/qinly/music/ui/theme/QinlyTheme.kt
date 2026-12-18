package com.qinly.music.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp

private const val THEME_SURFACE_TRANSITION_MS = 360
private const val THEME_INK_TRANSITION_MS = 240

private val qinlyShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private val qinlyTypography = Typography(
    displayLarge = AppTypography.displayLarge,
    titleLarge = AppTypography.titleLarge,
    titleMedium = AppTypography.titleMedium,
    bodyLarge = AppTypography.bodyLarge,
    bodyMedium = AppTypography.bodyMedium,
    bodySmall = AppTypography.bodySmall,
)

internal fun themeColors(palette: Palette): ColorScheme {
    fun tint(alpha: Float, onto: Color = palette.surface) = palette.accent.copy(alpha = alpha).compositeOver(onto)
    val base = if (palette.isDark) darkColorScheme() else lightColorScheme()
    // 浅色护眼纸感建立四层温润阶梯：主底(#EAE6DD) / 导航暖石(#E2DDD2) / 分组卡片(#F3F0EA) / 弹层(#F6F3EE)
    val navSurface = if (palette.isDark) tint(0.055f, palette.background) else Color(0xFFE2DDD2)
    val cardSurface = if (palette.isDark) tint(0.035f, palette.surface) else palette.surface
    val sheetSurface = if (palette.isDark) tint(0.085f, palette.surface) else Color(0xFFF6F3EE)
    val highSurface = if (palette.isDark) tint(0.11f, palette.surface) else Color(0xFFF5F2EC)
    return base.copy(
        primary = palette.accent,
        onPrimary = palette.onAccent,
        primaryContainer = tint(if (palette.isDark) 0.22f else 0.16f),
        onPrimaryContainer = palette.onBackground,
        secondary = palette.accent,
        onSecondary = palette.onAccent,
        secondaryContainer = tint(if (palette.isDark) 0.24f else 0.17f, navSurface),
        onSecondaryContainer = palette.onBackground,
        background = palette.background,
        onBackground = palette.onBackground,
        surface = palette.surface,
        onSurface = palette.onBackground,
        surfaceVariant = tint(0.10f),
        onSurfaceVariant = palette.onBackgroundMuted,
        surfaceTint = palette.accent,
        outline = palette.onBackgroundMuted,
        outlineVariant = palette.divider,
        surfaceContainerLowest = sheetSurface,
        surfaceContainerLow = cardSurface,
        surfaceContainer = navSurface,
        surfaceContainerHigh = highSurface,
        surfaceContainerHighest = tint(if (palette.isDark) 0.15f else 0.11f, palette.surface),
    )
}

/**
 * 护眼全屏语义色板同步过渡：
 * - 底面（背景/卡片/分割线）走 360ms 柔缓过渡，给瞳孔留出深浅亮度适应缓冲；
 * - 前景文字与强调色走 240ms 略快缓出，避免切换中段出现灰底灰字低对比；
 * - 快速连点深浅主题时 Compose 原生中断并从当前色值平滑折返，无闪屏、无触控阻塞；
 * - 系统「减少动画」开启时自动退回 0ms 即切。
 */
@Composable
internal fun rememberAnimatedPalette(target: Palette): Palette {
    val reducedMotion = rememberReducedMotion()
    if (reducedMotion) return target
    val surfaceSpec = remember { tween<Color>(THEME_SURFACE_TRANSITION_MS, easing = MotionSpec.GentleEase) }
    val inkSpec = remember { tween<Color>(THEME_INK_TRANSITION_MS, easing = MotionSpec.SoftDecelerate) }
    val background by animateColorAsState(target.background, surfaceSpec, label = "themeBg")
    val surface by animateColorAsState(target.surface, surfaceSpec, label = "themeSurface")
    val divider by animateColorAsState(target.divider, surfaceSpec, label = "themeDivider")
    val onBackground by animateColorAsState(target.onBackground, inkSpec, label = "themeInk")
    val onBackgroundMuted by animateColorAsState(target.onBackgroundMuted, inkSpec, label = "themeMuted")
    val accent by animateColorAsState(target.accent, inkSpec, label = "themeAccent")
    val onAccent by animateColorAsState(target.onAccent, inkSpec, label = "themeOnAccent")
    return Palette(
        background = background,
        surface = surface,
        onBackground = onBackground,
        onBackgroundMuted = onBackgroundMuted,
        divider = divider,
        accent = accent,
        onAccent = onAccent,
        isDark = target.isDark,
    )
}

@Composable
internal fun QinlyTheme(
    palette: Palette,
    content: @Composable () -> Unit,
) {
    val reducedMotion = rememberReducedMotion()
    val targetScheme = remember(palette.isDark) {
        themeColors(if (palette.isDark) DarkPalette else LightPalette)
    }
    val scheme = if (reducedMotion) {
        remember(palette) { themeColors(palette) }
    } else {
        val surfaceSpec = remember { tween<Color>(THEME_SURFACE_TRANSITION_MS, easing = MotionSpec.GentleEase) }
        val primaryContainer by animateColorAsState(targetScheme.primaryContainer, surfaceSpec, label = "themePrimaryC")
        val secondaryContainer by animateColorAsState(targetScheme.secondaryContainer, surfaceSpec, label = "themeSecC")
        val surfaceVariant by animateColorAsState(targetScheme.surfaceVariant, surfaceSpec, label = "themeSurfVar")
        val containerLowest by animateColorAsState(targetScheme.surfaceContainerLowest, surfaceSpec, label = "themeCLowest")
        val containerLow by animateColorAsState(targetScheme.surfaceContainerLow, surfaceSpec, label = "themeCLow")
        val container by animateColorAsState(targetScheme.surfaceContainer, surfaceSpec, label = "themeC")
        val containerHigh by animateColorAsState(targetScheme.surfaceContainerHigh, surfaceSpec, label = "themeCHigh")
        val containerHighest by animateColorAsState(targetScheme.surfaceContainerHighest, surfaceSpec, label = "themeCHighest")
        targetScheme.copy(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            primaryContainer = primaryContainer,
            onPrimaryContainer = palette.onBackground,
            secondary = palette.accent,
            onSecondary = palette.onAccent,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = palette.onBackground,
            background = palette.background,
            onBackground = palette.onBackground,
            surface = palette.surface,
            onSurface = palette.onBackground,
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = palette.onBackgroundMuted,
            surfaceTint = palette.accent,
            outline = palette.onBackgroundMuted,
            outlineVariant = palette.divider,
            surfaceContainerLowest = containerLowest,
            surfaceContainerLow = containerLow,
            surfaceContainer = container,
            surfaceContainerHigh = containerHigh,
            surfaceContainerHighest = containerHighest,
        )
    }
    MaterialTheme(colorScheme = scheme, typography = qinlyTypography, shapes = qinlyShapes, content = content)
}
