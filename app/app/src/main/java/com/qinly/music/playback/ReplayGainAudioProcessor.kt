package com.qinly.music.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 独立于 `player.volume` 与硬件均衡器的 ExoPlayer ReplayGain PCM 音频处理器。
 *
 * 设计要点：
 * - 不修改 `player.volume`，与播停/睡眠淡入淡出控制器（VolumeFadeController）彻底解耦互不干扰；
 * - 不绑定均衡器总开关，稳定支持正/负 dB 增益；
 * - 增益变化时按约 15ms 线性斜坡逐帧过渡，切歌或拖动预放大滑块无爆音咔哒声；
 * - 单位增益（1.0f）时走零计算批量透传，关闭回放增益时无额外 CPU 开销；
 * - 全位深（PCM 16/24/32-bit 与 Float）输出均执行严格饱和夹紧，防止极端信号数字溢出回绕。
 */
@UnstableApi
internal class ReplayGainAudioProcessor : BaseAudioProcessor() {

    @Volatile
    private var targetLinearGain: Float = 1f

    // 仅由 ExoPlayer 音频渲染线程在 queueInput / onFlush / onReset 读写。
    private var currentLinearGain: Float = 1f
    private var maxStepPerFrame: Float = DEFAULT_STEP_PER_FRAME

    /** 更新目标线性增益乘数（主线程可随时安全调用，无需重建 AudioSink）。 */
    fun setTargetLinearGain(linearGain: Float) {
        val safe = if (linearGain.isFinite() && linearGain > 0f) {
            linearGain.coerceIn(MIN_LINEAR_GAIN, MAX_LINEAR_GAIN)
        } else {
            1f
        }
        targetLinearGain = safe
    }

    internal fun currentTargetLinearGain(): Float = targetLinearGain

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val encoding = inputAudioFormat.encoding
        if (encoding != C.ENCODING_PCM_16BIT &&
            encoding != C.ENCODING_PCM_24BIT &&
            encoding != C.ENCODING_PCM_32BIT &&
            encoding != C.ENCODING_PCM_FLOAT
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        val rampFrames = (inputAudioFormat.sampleRate * RAMP_DURATION_SEC).coerceAtLeast(64f)
        maxStepPerFrame = 1f / rampFrames
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        currentLinearGain = targetLinearGain
    }

    override fun onReset() {
        currentLinearGain = targetLinearGain
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val output = replaceOutputBuffer(remaining)
        val target = targetLinearGain
        val cur = currentLinearGain
        // 单位增益直通快路径：无乘法开销。
        if (abs(cur - 1f) < EPSILON && abs(target - 1f) < EPSILON) {
            currentLinearGain = 1f
            output.put(inputBuffer)
            output.flip()
            return
        }

        val channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> processPcm16(inputBuffer, output, channels, target)
            C.ENCODING_PCM_FLOAT -> processPcmFloat(inputBuffer, output, channels, target)
            C.ENCODING_PCM_24BIT -> processPcm24(inputBuffer, output, channels, target)
            C.ENCODING_PCM_32BIT -> processPcm32(inputBuffer, output, channels, target)
            else -> output.put(inputBuffer)
        }
        output.flip()
    }

    private fun advanceFrameGain(target: Float): Float {
        val cur = currentLinearGain
        val diff = target - cur
        if (abs(diff) <= EPSILON) {
            currentLinearGain = target
            return target
        }
        val step = maxOf(maxStepPerFrame, abs(diff) * MIN_RELATIVE_STEP)
        val next = if (abs(diff) <= step) target else cur + if (diff > 0f) step else -step
        currentLinearGain = next
        return next
    }

    private fun processPcm16(input: ByteBuffer, output: ByteBuffer, channels: Int, target: Float) {
        val frameBytes = channels * 2
        while (input.remaining() >= frameBytes) {
            val gain = advanceFrameGain(target)
            for (c in 0 until channels) {
                val sample = input.short
                val scaled = (sample * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                output.putShort(scaled.toShort())
            }
        }
        while (input.hasRemaining()) output.put(input.get())
    }

    private fun processPcmFloat(input: ByteBuffer, output: ByteBuffer, channels: Int, target: Float) {
        val frameBytes = channels * 4
        while (input.remaining() >= frameBytes) {
            val gain = advanceFrameGain(target)
            for (c in 0 until channels) {
                val sample = input.float
                output.putFloat((sample * gain).coerceIn(-1f, 1f))
            }
        }
        while (input.hasRemaining()) output.put(input.get())
    }

    private fun processPcm24(input: ByteBuffer, output: ByteBuffer, channels: Int, target: Float) {
        val frameBytes = channels * 3
        while (input.remaining() >= frameBytes) {
            val gain = advanceFrameGain(target)
            for (c in 0 until channels) {
                val b0 = input.get().toInt() and 0xFF
                val b1 = input.get().toInt() and 0xFF
                val b2 = input.get().toInt()
                val sample = b0 or (b1 shl 8) or (b2 shl 16)
                val scaled = (sample * gain.toDouble()).toLong().coerceIn(-8_388_608L, 8_388_607L).toInt()
                output.put((scaled and 0xFF).toByte())
                output.put(((scaled shr 8) and 0xFF).toByte())
                output.put(((scaled shr 16) and 0xFF).toByte())
            }
        }
        while (input.hasRemaining()) output.put(input.get())
    }

    private fun processPcm32(input: ByteBuffer, output: ByteBuffer, channels: Int, target: Float) {
        val frameBytes = channels * 4
        while (input.remaining() >= frameBytes) {
            val gain = advanceFrameGain(target)
            for (c in 0 until channels) {
                val sample = input.int
                val scaled = (sample * gain.toDouble()).toLong()
                    .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
                    .toInt()
                output.putInt(scaled)
            }
        }
        while (input.hasRemaining()) output.put(input.get())
    }

    companion object {
        private const val EPSILON = 1e-4f
        private const val RAMP_DURATION_SEC = 0.015f
        private const val MIN_RELATIVE_STEP = 1f / 256f
        private const val DEFAULT_STEP_PER_FRAME = 1f / 660f
        private const val MIN_LINEAR_GAIN = 0.063f // ~ -24 dB
        private const val MAX_LINEAR_GAIN = 4.0f   // ~ +12 dB
    }
}
