package com.qinly.music.playback

import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/** ReplayGain 回放增益工作模式。 */
enum class ReplayGainMode {
    Off,
    Track,
    Album;

    companion object {
        fun fromName(name: String?): ReplayGainMode =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: Off
    }
}

/** ReplayGain 用户设置快照（与均衡器总开关及播停淡入淡出完全独立）。 */
data class ReplayGainSettings(
    val mode: ReplayGainMode = ReplayGainMode.Off,
    val preampDb: Float = 0f,
    val preventClipping: Boolean = true,
) {
    fun normalized(): ReplayGainSettings {
        val safePreamp = if (preampDb.isFinite()) {
            // 统一对齐到 0.5 dB 步进，防止浮点漂移。
            ((preampDb.coerceIn(MIN_PREAMP_DB, MAX_PREAMP_DB) * 2f).roundToInt() / 2f)
        } else {
            0f
        }
        return copy(preampDb = safePreamp)
    }

    companion object {
        const val MIN_PREAMP_DB = -6f
        const val MAX_PREAMP_DB = 6f
    }
}

/** 单首曲目解析出的原始 ReplayGain 标签（全部可选）。 */
data class ReplayGainTags(
    val trackGainDb: Float? = null,
    val trackPeak: Float? = null,
    val albumGainDb: Float? = null,
    val albumPeak: Float? = null,
) {
    val hasAnyGain: Boolean get() = trackGainDb != null || albumGainDb != null

    /** 用缺失字段合并另一来源解析结果，优先保留已有字段。 */
    fun mergeMissing(other: ReplayGainTags?): ReplayGainTags {
        if (other == null) return this
        return ReplayGainTags(
            trackGainDb = trackGainDb ?: other.trackGainDb,
            trackPeak = trackPeak ?: other.trackPeak,
            albumGainDb = albumGainDb ?: other.albumGainDb,
            albumPeak = albumPeak ?: other.albumPeak,
        )
    }
}

enum class ReplayGainSource {
    None,
    Track,
    Album,
}

/** ReplayGain 增益计算结果：同时输出可展示 dB 值与送入 AudioProcessor 的线性乘数。 */
data class ReplayGainResult(
    val appliedDb: Float? = null,
    val linearGain: Float = 1f,
    val source: ReplayGainSource = ReplayGainSource.None,
    val clipped: Boolean = false,
) {
    val isActive: Boolean get() = appliedDb != null && source != ReplayGainSource.None

    /** 格式化增益文案，例如 `-4.2 dB` 或 `+1.5 dB`。 */
    fun formatDb(): String? {
        val db = appliedDb ?: return null
        val rounded = (db * 10f).roundToInt() / 10f
        val clean = if (rounded == -0.0f) 0.0f else rounded
        val sign = if (clean > 0f) "+" else ""
        return "$sign${String.format(Locale.ROOT, "%.1f", clean)} dB"
    }
}

/**
 * 纯函数 ReplayGain 增益计算器（100% JVM 可测）。
 *
 * 规则：
 * - 关闭或曲目无标签时保持 0 dB（linearGain = 1f），不额外改变未标记曲目的响度；
 * - 专辑模式缺专辑增益时按行业惯例自动回落曲目增益；
 * - 异常标签（NaN / Infinite / 极端越界）安全过滤并钳位至 [-24 dB, +12 dB]；
 * - 开启防削波且存在合法 peak (> 0) 时，保证 `linearGain * peak <= 1.0`。
 */
internal object ReplayGainCalculator {

    const val MIN_EFFECTIVE_DB = -24f
    const val MAX_EFFECTIVE_DB = 12f
    private const val MAX_REASONABLE_TAG_DB = 40f
    private const val MAX_REASONABLE_PEAK = 8f

    fun compute(tags: ReplayGainTags?, settings: ReplayGainSettings): ReplayGainResult {
        val safeSettings = settings.normalized()
        if (safeSettings.mode == ReplayGainMode.Off || tags == null) {
            return ReplayGainResult()
        }
        val (rawGain, rawPeak, source) = when (safeSettings.mode) {
            ReplayGainMode.Off -> return ReplayGainResult()
            ReplayGainMode.Track -> Triple(tags.trackGainDb, tags.trackPeak, ReplayGainSource.Track)
            ReplayGainMode.Album -> {
                if (sanitizeGainDb(tags.albumGainDb) != null) {
                    Triple(tags.albumGainDb, tags.albumPeak, ReplayGainSource.Album)
                } else {
                    Triple(tags.trackGainDb, tags.trackPeak, ReplayGainSource.Track)
                }
            }
        }
        val baseGain = sanitizeGainDb(rawGain) ?: return ReplayGainResult()
        val combinedDb = (baseGain + safeSettings.preampDb).coerceIn(MIN_EFFECTIVE_DB, MAX_EFFECTIVE_DB)
        var linear = dbToLinear(combinedDb)
        var effectiveDb = combinedDb
        var clipped = false
        val peak = sanitizePeak(rawPeak)
        if (safeSettings.preventClipping && peak != null && linear * peak > 1f) {
            val safeLinear = (1f / peak).coerceAtMost(linear).coerceAtLeast(dbToLinear(MIN_EFFECTIVE_DB))
            linear = safeLinear
            effectiveDb = (20.0 * log10(safeLinear.toDouble())).toFloat().coerceIn(MIN_EFFECTIVE_DB, MAX_EFFECTIVE_DB)
            clipped = true
        }
        return ReplayGainResult(
            appliedDb = effectiveDb,
            linearGain = linear,
            source = source,
            clipped = clipped,
        )
    }

    internal fun sanitizeGainDb(value: Float?): Float? {
        if (value == null || !value.isFinite()) return null
        if (value < -MAX_REASONABLE_TAG_DB || value > MAX_REASONABLE_TAG_DB) return null
        return value
    }

    internal fun sanitizePeak(value: Float?): Float? {
        if (value == null || !value.isFinite()) return null
        if (value <= 0f || value > MAX_REASONABLE_PEAK) return null
        return value
    }

    internal fun dbToLinear(db: Float): Float = 10.0.pow(db.toDouble() / 20.0).toFloat()

    /** 解析标准字符串增益值，如 `"-6.42 dB"`、`"+1.5dB"`、`"-3.2"`。 */
    internal fun parseGainDb(raw: String?): Float? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim()
            .replace("dB", "", ignoreCase = true)
            .replace("db", "", ignoreCase = true)
            .replace(',', '.')
            .trim()
            .split(Regex("\\s+"))
            .firstOrNull()
            ?: return null
        return sanitizeGainDb(cleaned.toFloatOrNull())
    }

    /** 解析 Opus `R128_TRACK_GAIN` / `R128_ALBUM_GAIN`（Q7.8 定点数，单位 1/256 dB，相对 -23 LUFS 转 ReplayGain -18 LUFS 需 +5 dB）。 */
    internal fun parseR128GainDb(raw: String?): Float? {
        if (raw.isNullOrBlank()) return null
        val q78 = raw.trim().toIntOrNull() ?: return null
        val db = q78 / 256f + 5f
        return sanitizeGainDb(db)
    }

    /** 解析峰值字符串，如 `"0.988525"`。 */
    internal fun parsePeak(raw: String?): Float? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim().replace(',', '.').split(Regex("\\s+")).firstOrNull() ?: return null
        return sanitizePeak(cleaned.toFloatOrNull())
    }
}
