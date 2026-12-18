package com.qinly.music.playback

import android.content.Context
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.util.Log
import com.qinly.music.data.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Android 原生音频效果挂载器（Equalizer + BassBoost + LoudnessEnhancer）。
 *
 * 零外部依赖，仅在收到有效 audioSessionId（> 0）后挂载；
 * 若当前机型 DSP 缺失某项效果，安全降级不崩溃。
 */
internal object AudioEffectsEngine {
    private const val TAG = "AudioEffectsEngine"

    private val lock = Any()
    private var attachedSessionId: Int = 0
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null

    private val _settings = MutableStateFlow(EqualizerSettings())
    val settings: StateFlow<EqualizerSettings> = _settings.asStateFlow()

    private val _supported = MutableStateFlow(true)
    val supported: StateFlow<Boolean> = _supported.asStateFlow()

    fun init(context: Context) {
        val loaded = AppPrefs.readEqualizer(context).normalized()
        _settings.value = loaded
    }

    /** 绑定到 ExoPlayer 的真实 audioSessionId；重复传入同一 ID 时直接复用，避免无谓重建。 */
    fun attachToSession(audioSessionId: Int) {
        if (audioSessionId <= 0) return
        synchronized(lock) {
            if (attachedSessionId == audioSessionId && equalizer != null) {
                applyLocked(_settings.value)
                return
            }
            releaseLocked()
            attachedSessionId = audioSessionId
            var anyOk = false
            equalizer = runCatching { Equalizer(0, audioSessionId) }
                .onSuccess { anyOk = true }
                .onFailure { logWarn("Equalizer unavailable for session=$audioSessionId: ${it.message}") }
                .getOrNull()
            bassBoost = runCatching { BassBoost(0, audioSessionId) }
                .onSuccess { anyOk = true }
                .onFailure { logWarn("BassBoost unavailable for session=$audioSessionId: ${it.message}") }
                .getOrNull()
            loudnessEnhancer = runCatching { LoudnessEnhancer(audioSessionId) }
                .onSuccess { anyOk = true }
                .onFailure { logWarn("LoudnessEnhancer unavailable for session=$audioSessionId: ${it.message}") }
                .getOrNull()
            _supported.value = anyOk
            applyLocked(_settings.value)
        }
    }

    /** 更新并持久化音效参数，同时立即下发至当前硬件音效器。 */
    fun update(context: Context, transform: (EqualizerSettings) -> EqualizerSettings) {
        val next = transform(_settings.value).normalized()
        _settings.value = next
        AppPrefs.saveEqualizer(context, next)
        synchronized(lock) {
            applyLocked(next)
        }
    }

    fun selectPreset(context: Context, preset: EqPreset) {
        update(context) { cur ->
            val bands = if (preset == EqPreset.Custom) cur.bandsDb else preset.gainsDb
            cur.copy(enabled = true, preset = preset, bandsDb = bands)
        }
    }

    fun setBandDb(context: Context, bandIndex: Int, db: Float) {
        if (bandIndex !in EqualizerSettings.BAND_FREQS_HZ.indices) return
        update(context) { cur ->
            val nextBands = cur.bandsDb.toMutableList()
            while (nextBands.size < EqualizerSettings.BAND_FREQS_HZ.size) nextBands += 0f
            nextBands[bandIndex] = db.coerceIn(EqualizerSettings.MIN_DB, EqualizerSettings.MAX_DB)
            cur.copy(enabled = true, preset = EqPreset.Custom, bandsDb = nextBands)
        }
    }

    fun reset(context: Context) {
        update(context) {
            EqualizerSettings(enabled = it.enabled)
        }
    }

    fun release() {
        synchronized(lock) {
            releaseLocked()
        }
    }

    private fun applyLocked(cfg: EqualizerSettings) {
        val eq = equalizer
        if (eq != null) {
            runCatching {
                eq.enabled = cfg.enabled
                if (cfg.enabled) {
                    val range = eq.bandLevelRange
                    val minMb = range[0].toInt()
                    val maxMb = range[1].toInt()
                    val count = eq.numberOfBands.toInt()
                    for (band in 0 until count) {
                        val centerHz = (eq.getCenterFreq(band.toShort()) / 1000).coerceAtLeast(20)
                        val level = EqualizerSettings.interpolateLevelMb(centerHz, cfg.bandsDb, minMb, maxMb)
                        eq.setBandLevel(band.toShort(), level)
                    }
                }
            }.onFailure { logWarn("apply Equalizer failed: ${it.message}") }
        }
        val bass = bassBoost
        if (bass != null) {
            runCatching {
                val active = cfg.enabled && cfg.bassBoostStrength > 0
                bass.enabled = active
                if (active && bass.strengthSupported) {
                    bass.setStrength(cfg.bassBoostStrength.toShort())
                }
            }.onFailure { logWarn("apply BassBoost failed: ${it.message}") }
        }
        val loud = loudnessEnhancer
        if (loud != null) {
            runCatching {
                val active = cfg.enabled && cfg.loudnessEnabled
                loud.enabled = active
                if (active) {
                    loud.setTargetGain(cfg.loudnessGainMb)
                }
            }.onFailure { logWarn("apply LoudnessEnhancer failed: ${it.message}") }
        }
    }

    private fun releaseLocked() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        runCatching { loudnessEnhancer?.release() }
        equalizer = null
        bassBoost = null
        loudnessEnhancer = null
        attachedSessionId = 0
    }

    private fun logWarn(msg: String) {
        runCatching { Log.w(TAG, msg) }.onFailure { System.err.println("$TAG: $msg") }
    }
}
