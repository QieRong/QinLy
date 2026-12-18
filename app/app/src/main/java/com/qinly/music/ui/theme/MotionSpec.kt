package com.qinly.music.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * 动效与减弱动画感知工具。
 * 尊重系统「移除动画 / 动画程序时长缩放 = 0」设置，避免关闭动画后状态卡死或出现多余过渡。
 */
internal object MotionSpec {

    /** 柔和减速曲线（ease-out-quint 风格）：适合封面/标题/歌词切换，无生硬弹跳。 */
    val SoftDecelerate = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

    /** 舒缓过渡曲线（ease-out-quart 风格）：适合主题全屏色板渐变与氛围柔光晕染。 */
    val GentleEase = CubicBezierEasing(0.25f, 1f, 0.5f, 1f)

    fun isReducedMotion(context: Context): Boolean {
        val scale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        return scale <= 0.01f
    }

    fun duration(context: Context, normalMs: Int): Int = if (isReducedMotion(context)) 0 else normalMs
}

@Composable
internal fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) { MotionSpec.isReducedMotion(context) }
}
