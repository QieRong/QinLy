package com.qinly.music.ui.theme

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 封面柔和氛围取色引擎（零第三方依赖）。
 *
 * 采样 16×16 缩略图计算加权主色，再按当前深浅主题钳位饱和度与明度：
 * - 浅色暖纸底限制高明低饱和，避免暗棕/浓色变成脏灰；
 * - 深色近黑底限制暗润饱和，既透出唱片氛围又不抢歌词与标题对比度。
 */
internal object ArtworkAura {

    private val cache = LruCache<String, Int>(64)

    suspend fun extract(cacheKey: String, bitmap: Bitmap?, palette: Palette): Color {
        val fallback = clampForTheme(palette.accent.toArgb(), palette.isDark)
        if (bitmap == null || bitmap.isRecycled) return fallback
        val fullKey = "$cacheKey:${if (palette.isDark) "D" else "L"}"
        cache.get(fullKey)?.let { return Color(it) }
        val color = withContext(Dispatchers.Default) {
            runCatching {
                val sample = Bitmap.createScaledBitmap(bitmap, 16, 16, true)
                try {
                    val pixels = IntArray(256)
                    sample.getPixels(pixels, 0, 16, 0, 0, 16, 16)
                    val dominant = dominantRgb(pixels) ?: palette.accent.toArgb()
                    clampForTheme(dominant, palette.isDark)
                } finally {
                    if (sample !== bitmap) sample.recycle()
                }
            }.getOrDefault(fallback)
        }
        cache.put(fullKey, color.toArgb())
        return color
    }

    /** 按饱和度与中明度加权挑选最具唱片代表性的色彩，避免纯黑/纯白边框主导结果。 */
    internal fun dominantRgb(pixels: IntArray): Int? {
        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        var weightSum = 0.0
        val hsv = FloatArray(3)
        for (px in pixels) {
            val a = (px ushr 24) and 0xFF
            if (a < 180) continue
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            rgbToHsv(r, g, b, hsv)
            val sat = hsv[1]
            val value = hsv[2]
            if (value < 0.12f || (value > 0.94f && sat < 0.15f)) continue
            val w = (0.25 + sat * 1.6) * (1.0 - abs(value - 0.52) * 0.7)
            if (w <= 0.05) continue
            sumR += r * w
            sumG += g * w
            sumB += b * w
            weightSum += w
        }
        if (weightSum <= 0.0) return null
        val r = (sumR / weightSum).toInt().coerceIn(0, 255)
        val g = (sumG / weightSum).toInt().coerceIn(0, 255)
        val b = (sumB / weightSum).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** 钳位氛围色的饱和度与明度，保证在浅色纸感与深色夜幕下都克制通透。 */
    internal fun clampForTheme(argb: Int, isDark: Boolean): Color {
        val hsv = FloatArray(3)
        rgbToHsv((argb ushr 16) and 0xFF, (argb ushr 8) and 0xFF, argb and 0xFF, hsv)
        if (isDark) {
            hsv[1] = hsv[1].coerceIn(0.26f, 0.56f)
            hsv[2] = hsv[2].coerceIn(0.30f, 0.52f)
        } else {
            hsv[1] = hsv[1].coerceIn(0.16f, 0.38f)
            hsv[2] = hsv[2].coerceIn(0.64f, 0.82f)
        }
        return Color(hsvToRgb(hsv[0], hsv[1], hsv[2]))
    }

    internal fun rgbToHsv(r: Int, g: Int, b: Int, out: FloatArray) {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val maxC = max(rf, max(gf, bf))
        val minC = min(rf, min(gf, bf))
        val delta = maxC - minC
        val h = when {
            delta == 0f -> 0f
            maxC == rf -> 60f * (((gf - bf) / delta) % 6f)
            maxC == gf -> 60f * (((bf - rf) / delta) + 2f)
            else -> 60f * (((rf - gf) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }
        val s = if (maxC == 0f) 0f else delta / maxC
        out[0] = h
        out[1] = s
        out[2] = maxC
    }

    internal fun hsvToRgb(h: Float, s: Float, v: Float): Int {
        val c = v * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = v - c
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).toInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).toInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
