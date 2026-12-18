package com.qinly.music.playback

import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * 当前播放音频的真实规格信息，全部来自解码器 Format 或本地文件元数据，绝不编造参数。
 */
data class AudioSpec(
    val formatLabel: String? = null,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val bitrateBps: Int? = null,
) {
    /** 拼接播放页真实音质徽标文案，例如 `FLAC · 48 kHz · 24-bit` 或 `MP3 · 320 kbps`。 */
    fun badgeText(): String? {
        val parts = mutableListOf<String>()
        formatLabel?.takeIf { it.isNotBlank() }?.let { parts += it }
        sampleRateHz?.takeIf { it > 0 }?.let { parts += formatSampleRate(it) }
        if (bitDepth != null && bitDepth > 0) {
            parts += "$bitDepth-bit"
        } else if (bitrateBps != null && bitrateBps > 0) {
            val kbps = (bitrateBps + 500) / 1000
            if (kbps > 0) parts += "$kbps kbps"
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    val isHighRes: Boolean
        get() = (bitDepth != null && bitDepth >= 24) ||
            (sampleRateHz != null && sampleRateHz > 48_000) ||
            formatLabel == "FLAC" || formatLabel == "ALAC" || formatLabel == "WAV"

    companion object {
        fun formatLabelFromMime(mimeType: String?): String? {
            val mime = mimeType?.lowercase()?.trim() ?: return null
            return when {
                mime.contains("flac") -> "FLAC"
                mime.contains("alac") -> "ALAC"
                mime.contains("mpeg") || mime.contains("mp3") -> "MP3"
                mime.contains("mp4a") || mime.contains("aac") -> "AAC"
                mime.contains("opus") -> "OPUS"
                mime.contains("vorbis") || mime.contains("ogg") -> "OGG"
                mime.contains("raw") || mime.contains("wav") || mime.contains("pcm") -> "WAV"
                else -> null
            }
        }

        fun formatSampleRate(hz: Int): String {
            val khz10 = (hz + 50) / 100
            return if (khz10 % 10 == 0) "${khz10 / 10} kHz" else "${khz10 / 10}.${khz10 % 10} kHz"
        }

        /** 由 Media3 C.PcmEncoding 值转换为真实位深（仅无损格式展示）。 */
        fun bitDepthFromPcmEncoding(pcmEncoding: Int): Int? = when (pcmEncoding) {
            2 -> 16       // C.ENCODING_PCM_16BIT
            21 -> 24      // C.ENCODING_PCM_24BIT
            22 -> 32      // C.ENCODING_PCM_32BIT
            4 -> 32       // C.ENCODING_PCM_FLOAT
            else -> null
        }
    }
}

/** 8 档内置均衡器预设 + 自定义模式。 */
enum class EqPreset(val gainsDb: List<Float>) {
    Flat(listOf(0f, 0f, 0f, 0f, 0f)),
    Pop(listOf(-1.5f, 2.5f, 4.0f, 2.0f, -1.0f)),
    Rock(listOf(4.5f, 2.0f, -1.5f, 2.5f, 4.5f)),
    Jazz(listOf(3.0f, 1.5f, -1.0f, 2.0f, 3.5f)),
    Classical(listOf(3.5f, 1.5f, -1.0f, 2.0f, 4.0f)),
    Vocal(listOf(-2.0f, 1.0f, 4.5f, 3.0f, 0.5f)),
    BassBoost(listOf(6.0f, 4.0f, 0.5f, -0.5f, 0f)),
    Acoustic(listOf(2.5f, 2.0f, 1.0f, 2.5f, 3.0f)),
    Custom(listOf(0f, 0f, 0f, 0f, 0f));

    companion object {
        /** 8 个内置可选预设（不含 Custom，拖动滑块自动切换为 Custom）。 */
        val BUILT_IN: List<EqPreset> = listOf(Flat, Pop, Rock, Jazz, Classical, Vocal, BassBoost, Acoustic)

        fun fromName(name: String?): EqPreset =
            entries.firstOrNull { it.name == name } ?: Flat
    }
}

/** 均衡器与音效持久化快照。 */
data class EqualizerSettings(
    val enabled: Boolean = false,
    val preset: EqPreset = EqPreset.Flat,
    val bandsDb: List<Float> = EqPreset.Flat.gainsDb,
    val bassBoostStrength: Int = 0, // 0..1000
    val loudnessEnabled: Boolean = false,
    val loudnessGainMb: Int = 300, // 0..1000 mB (默认 +3 dB)
) {
    fun normalized(): EqualizerSettings {
        val fixedBands = List(BAND_FREQS_HZ.size) { index ->
            bandsDb.getOrElse(index) { 0f }.coerceIn(MIN_DB, MAX_DB)
        }
        return copy(
            bandsDb = fixedBands,
            bassBoostStrength = bassBoostStrength.coerceIn(0, 1000),
            loudnessGainMb = loudnessGainMb.coerceIn(0, 1000),
        )
    }

    companion object {
        const val MIN_DB = -12f
        const val MAX_DB = 12f
        val BAND_FREQS_HZ = listOf(60, 230, 910, 3600, 14000)
        val BAND_LABELS = listOf("60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz")

        /**
         * 将 5 段标准 dB 曲线按对数频率插值映射到任意硬件频点（毫贝 mB），
         * 并钳位到硬件支持的 [minLevelMb, maxLevelMb] 范围，兼容 5 段 / 10 段等不同 DSP。
         */
        fun interpolateLevelMb(
            targetFreqHz: Int,
            bandsDb: List<Float>,
            minLevelMb: Int,
            maxLevelMb: Int,
        ): Short {
            val safeBands = List(BAND_FREQS_HZ.size) { i -> bandsDb.getOrElse(i) { 0f } }
            val freq = targetFreqHz.coerceAtLeast(20)
            val db = when {
                freq <= BAND_FREQS_HZ.first() -> safeBands.first()
                freq >= BAND_FREQS_HZ.last() -> safeBands.last()
                else -> {
                    var idx = 0
                    while (idx < BAND_FREQS_HZ.lastIndex && BAND_FREQS_HZ[idx + 1] < freq) {
                        idx++
                    }
                    val f0 = ln(BAND_FREQS_HZ[idx].toDouble())
                    val f1 = ln(BAND_FREQS_HZ[idx + 1].toDouble())
                    val f = ln(freq.toDouble())
                    val ratio = ((f - f0) / (f1 - f0)).coerceIn(0.0, 1.0)
                    (safeBands[idx] + (safeBands[idx + 1] - safeBands[idx]) * ratio).toFloat()
                }
            }
            val mb = (db * 100f).roundToInt().coerceIn(minLevelMb, maxLevelMb)
            return mb.toShort()
        }
    }
}
