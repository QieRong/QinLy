package com.qinly.music.ui.adaptive

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 统一窗口尺寸分类（手机竖/横 + 平板竖/横全四形态）。
 * 避免各页面分散写死 600 / 760 / 840 断点。
 */
enum class WindowSize {
    Compact,
    Medium,
    Expanded,
}

@Immutable
data class WindowMetrics(
    val width: Dp,
    val height: Dp,
    val smallestWidthDp: Int,
) {
    val size: WindowSize
        get() = when {
            width >= 840.dp -> WindowSize.Expanded
            width >= 600.dp -> WindowSize.Medium
            else -> WindowSize.Compact
        }

    val isTabletDevice: Boolean get() = smallestWidthDp >= 600
    // 当前窗口决定横竖布局。平板竖屏和方形分屏与手机共用单栏及底部播放器。
    private val landscape: Boolean get() = width > height

    /** 手机横屏等矮宽屏（约 640–960×360–480dp）：左满高封面 / 右信息播控。 */
    val isPhoneLandscape: Boolean get() = width > height && height < 500.dp && width >= 520.dp

    /** 平板类宽且高的窗口：走左封面+播控、右歌词面板布局。 */
    val isTabletPlayer: Boolean get() = landscape && width >= 600.dp && height >= 500.dp

    /** 平板（>=600dp）与手机横屏均切换左侧 NavigationRail，彻底释放横屏竖向内容空间。 */
    val showRail: Boolean get() = (landscape && width >= 600.dp && isTabletDevice) || isPhoneLandscape

    /** 手机横屏采用更紧凑的 72dp 导航栏，平板保持 84dp 舒适间距。 */
    val railWidth: Dp get() = if (isPhoneLandscape) 72.dp else 84.dp

    /** 平板大屏（且高度充裕）展示右侧常驻播放面板。 */
    val showSidePlayer: Boolean get() = isTabletDevice && useTwoPaneDetail

    /** 宽屏下队列采用右侧抽屉而非底部半高弹层。 */
    val useSideQueueDrawer: Boolean get() = landscape && width >= 600.dp

    /** 宽屏下「我的」等详情页启用舒适两栏。 */
    val useTwoPaneDetail: Boolean get() = landscape && width >= 760.dp && height >= 500.dp

    /** 设置页在手机横屏（>=640dp）和平板宽屏均采用舒适两栏，告别超宽单列拉伸。 */
    val useTwoPaneSettings: Boolean get() = landscape && width >= 640.dp

    /** 手机横屏和平板统一使用居中限高弹窗，避免底部弹层在矮屏上被裁切。 */
    val useCenteredSheetDialog: Boolean get() = useSideQueueDrawer || isPhoneLandscape

    /** 全屏歌词匹配在横屏与宽屏窗口采用左右双栏，竖屏与方形分屏采用上下布局。 */
    val splitLyricPicker: Boolean get() = isPhoneLandscape || isTabletPlayer
}

@Composable
fun rememberWindowMetrics(maxWidth: Dp, maxHeight: Dp): WindowMetrics {
    val smallestWidth = LocalConfiguration.current.smallestScreenWidthDp
    return WindowMetrics(maxWidth, maxHeight, smallestWidth)
}

@Composable
fun rememberWindowMetrics(): WindowMetrics {
    val cfg = LocalConfiguration.current
    return WindowMetrics(cfg.screenWidthDp.dp, cfg.screenHeightDp.dp, cfg.smallestScreenWidthDp)
}
