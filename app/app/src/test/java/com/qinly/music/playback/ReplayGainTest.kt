package com.qinly.music.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.qinly.music.i18n.EnStrings
import com.qinly.music.i18n.EsStrings
import com.qinly.music.i18n.JaStrings
import com.qinly.music.i18n.KoStrings
import com.qinly.music.i18n.ZhHantStrings
import com.qinly.music.i18n.ZhStrings
import com.qinly.music.i18n.replayGainUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ReplayGainTest {

    @Test
    fun calculatorHandlesOffUntaggedTrackAlbumFallbackAndClipping() {
        val tags = ReplayGainTags(trackGainDb = -6.0f, trackPeak = 0.95f, albumGainDb = -3.0f, albumPeak = 0.98f)

        // 关闭模式不生效
        val off = ReplayGainCalculator.compute(tags, ReplayGainSettings(ReplayGainMode.Off, preampDb = 3f))
        assertFalse(off.isActive)
        assertEquals(1f, off.linearGain, 0.0001f)
        assertNull(off.appliedDb)

        // 无标签曲目保持 0 dB 不处理
        val untagged = ReplayGainCalculator.compute(null, ReplayGainSettings(ReplayGainMode.Track, preampDb = 4f))
        assertFalse(untagged.isActive)
        assertEquals(1f, untagged.linearGain, 0.0001f)

        // 曲目模式负增益 + 预放大
        val trackNeg = ReplayGainCalculator.compute(tags, ReplayGainSettings(ReplayGainMode.Track, preampDb = 1.5f))
        assertTrue(trackNeg.isActive)
        assertEquals(ReplayGainSource.Track, trackNeg.source)
        assertEquals(-4.5f, trackNeg.appliedDb!!, 0.02f)
        assertEquals(ReplayGainCalculator.dbToLinear(-4.5f), trackNeg.linearGain, 0.001f)
        assertFalse(trackNeg.clipped)

        // 专辑模式优先专辑增益；缺专辑标签自动回落曲目标签
        val albumRes = ReplayGainCalculator.compute(tags, ReplayGainSettings(ReplayGainMode.Album))
        assertEquals(ReplayGainSource.Album, albumRes.source)
        assertEquals(-3.0f, albumRes.appliedDb!!, 0.02f)

        val fallbackTags = ReplayGainTags(trackGainDb = -4.2f, trackPeak = 0.8f)
        val fallbackRes = ReplayGainCalculator.compute(fallbackTags, ReplayGainSettings(ReplayGainMode.Album))
        assertEquals(ReplayGainSource.Track, fallbackRes.source)
        assertEquals(-4.2f, fallbackRes.appliedDb!!, 0.02f)

        // 峰值防削波：+6 dB (2.0x) 配 peak=0.8 必须被限幅到 1/0.8 = 1.25x (~ +1.94 dB)
        val hotTags = ReplayGainTags(trackGainDb = 4.0f, trackPeak = 0.8f)
        val limited = ReplayGainCalculator.compute(
            hotTags,
            ReplayGainSettings(ReplayGainMode.Track, preampDb = 2.0f, preventClipping = true),
        )
        assertTrue(limited.clipped)
        assertEquals(1.25f, limited.linearGain, 0.002f)
        assertTrue(limited.linearGain * 0.8f <= 1.0001f)

        // 关闭防削波则完整应用 +6 dB
        val unlimited = ReplayGainCalculator.compute(
            hotTags,
            ReplayGainSettings(ReplayGainMode.Track, preampDb = 2.0f, preventClipping = false),
        )
        assertFalse(unlimited.clipped)
        assertEquals(6.0f, unlimited.appliedDb!!, 0.02f)
    }

    @Test
    fun calculatorFiltersMalformedAndExtremeValues() {
        val bad = ReplayGainTags(
            trackGainDb = Float.NaN,
            trackPeak = -0.5f,
            albumGainDb = 999f,
            albumPeak = Float.POSITIVE_INFINITY,
        )
        val res = ReplayGainCalculator.compute(bad, ReplayGainSettings(ReplayGainMode.Album))
        assertFalse(res.isActive)
        assertEquals(1f, res.linearGain, 0.0001f)
    }

    @Test
    fun parsesId3TxxxFlacVorbisMp4FreeformAndOggR128Bytes() {
        // 1. 合成 ID3v2.3 TXXX
        val id3 = buildId3v23(
            "REPLAYGAIN_TRACK_GAIN" to "-7.25 dB",
            "REPLAYGAIN_TRACK_PEAK" to "0.9123",
        )
        val fromId3 = ReplayGainParser.parseBytes(id3)
        assertNotNull(fromId3)
        assertEquals(-7.25f, fromId3!!.trackGainDb!!, 0.01f)
        assertEquals(0.9123f, fromId3.trackPeak!!, 0.001f)

        // 2. 合成 FLAC VORBIS_COMMENT
        val flac = buildFlacWithVorbis(
            "REPLAYGAIN_ALBUM_GAIN=-5.50 dB",
            "REPLAYGAIN_ALBUM_PEAK=0.985",
            "REPLAYGAIN_TRACK_GAIN=-4.10 dB",
        )
        val fromFlac = ReplayGainParser.parseBytes(flac)
        assertNotNull(fromFlac)
        assertEquals(-5.50f, fromFlac!!.albumGainDb!!, 0.01f)
        assertEquals(0.985f, fromFlac.albumPeak!!, 0.001f)
        assertEquals(-4.10f, fromFlac.trackGainDb!!, 0.01f)

        // 3. 合成 M4A ---- atom
        val m4a = buildMp4WithFreeform(
            "replaygain_track_gain" to "+1.75 dB",
            "replaygain_track_peak" to "0.62",
        )
        val fromM4a = ReplayGainParser.parseBytes(m4a)
        assertNotNull(fromM4a)
        assertEquals(1.75f, fromM4a!!.trackGainDb!!, 0.01f)
        assertEquals(0.62f, fromM4a.trackPeak!!, 0.001f)

        // 4. 合成 Ogg OpusTags R128_TRACK_GAIN (-1536 -> -6.0 + 5.0 = -1.0 dB)
        val opus = buildOggOpus("R128_TRACK_GAIN=-1536")
        val fromOpus = ReplayGainParser.parseBytes(opus)
        assertNotNull(fromOpus)
        assertEquals(-1.0f, fromOpus!!.trackGainDb!!, 0.01f)
    }

    @Test
    fun audioProcessorAttenuatesSaturatesAndPassesThroughCleanly() {
        val processor = ReplayGainAudioProcessor()
        val format16 = AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT)
        assertEquals(format16, processor.configure(format16))

        // 1. 0.5x 衰减（flush 对齐斜坡后立即稳定在 0.5x）
        processor.setTargetLinearGain(0.5f)
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val input16 = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder()).apply {
            putShort(20_000)
            putShort(-10_000)
            putShort(4_000)
            putShort(-4_000)
            flip()
        }
        processor.queueInput(input16)
        val out16 = processor.output.order(ByteOrder.nativeOrder())
        assertEquals(10_000, out16.short.toInt())
        assertEquals(-5_000, out16.short.toInt())
        assertEquals(2_000, out16.short.toInt())
        assertEquals(-2_000, out16.short.toInt())

        // 2. 正增益 3.0x 饱和防溢出夹紧（不发生 Short 回绕变负）
        processor.setTargetLinearGain(3.0f)
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val hot16 = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).apply {
            putShort(20_000)
            putShort(-20_000)
            flip()
        }
        processor.queueInput(hot16)
        val clipped16 = processor.output.order(ByteOrder.nativeOrder())
        assertEquals(Short.MAX_VALUE, clipped16.short)
        assertEquals(Short.MIN_VALUE, clipped16.short)

        // 3. PCM Float 饱和夹紧在 [-1f, 1f]
        val formatFloat = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT)
        assertEquals(formatFloat, processor.configure(formatFloat))
        processor.setTargetLinearGain(2.0f)
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val inFloat = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder()).apply {
            putFloat(0.75f)
            putFloat(-0.25f)
            flip()
        }
        processor.queueInput(inFloat)
        val outFloat = processor.output.order(ByteOrder.nativeOrder())
        assertEquals(1.0f, outFloat.float, 0.0001f)
        assertEquals(-0.5f, outFloat.float, 0.0001f)
    }

    @Test
    fun allSixLocalesProvideReplayGainStrings() {
        val locales = listOf(ZhStrings, ZhHantStrings, EnStrings, JaStrings, KoStrings, EsStrings)
        val result = ReplayGainResult(appliedDb = -4.2f, linearGain = 0.616f, source = ReplayGainSource.Track, clipped = false)
        locales.forEach { strings ->
            val ui = strings.replayGainUi
            assertTrue(ui.title.isNotBlank())
            assertTrue(ui.description.isNotBlank())
            assertTrue(ui.modeOff.isNotBlank())
            assertTrue(ui.modeTrack.isNotBlank())
            assertTrue(ui.modeAlbum.isNotBlank())
            assertTrue(ui.liveStatus(ReplayGainSettings(ReplayGainMode.Track), result).contains("-4.2 dB"))
        }
    }

    private fun buildId3v23(vararg txxx: Pair<String, String>): ByteArray {
        val body = ByteArrayOutputStream()
        for ((desc, value) in txxx) {
            val payload = ByteArrayOutputStream().apply {
                write(3) // UTF-8
                write(desc.toByteArray(Charsets.UTF_8))
                write(0)
                write(value.toByteArray(Charsets.UTF_8))
            }.toByteArray()
            body.write("TXXX".toByteArray(Charsets.ISO_8859_1))
            writeBe32(body, payload.size)
            body.write(0)
            body.write(0)
            body.write(payload)
        }
        val bodyBytes = body.toByteArray()
        val out = ByteArrayOutputStream()
        out.write("ID3".toByteArray(Charsets.ISO_8859_1))
        out.write(3) // v2.3
        out.write(0)
        out.write(0)
        out.write((bodyBytes.size ushr 21) and 0x7F)
        out.write((bodyBytes.size ushr 14) and 0x7F)
        out.write((bodyBytes.size ushr 7) and 0x7F)
        out.write(bodyBytes.size and 0x7F)
        out.write(bodyBytes)
        return out.toByteArray()
    }

    private fun buildFlacWithVorbis(vararg comments: String): ByteArray {
        val vc = buildVorbisPayload(*comments)
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray(Charsets.ISO_8859_1))
        // block type 4 (VORBIS_COMMENT) + isLast bit (0x80)
        out.write(0x84)
        out.write((vc.size ushr 16) and 0xFF)
        out.write((vc.size ushr 8) and 0xFF)
        out.write(vc.size and 0xFF)
        out.write(vc)
        return out.toByteArray()
    }

    private fun buildOggOpus(vararg comments: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("OggS".toByteArray(Charsets.ISO_8859_1))
        out.write(ByteArray(24))
        out.write("OpusTags".toByteArray(Charsets.ISO_8859_1))
        out.write(buildVorbisPayload(*comments))
        return out.toByteArray()
    }

    private fun buildVorbisPayload(vararg comments: String): ByteArray {
        val out = ByteArrayOutputStream()
        val vendor = "QinlyTest".toByteArray(Charsets.UTF_8)
        writeLe32(out, vendor.size)
        out.write(vendor)
        writeLe32(out, comments.size)
        for (c in comments) {
            val b = c.toByteArray(Charsets.UTF_8)
            writeLe32(out, b.size)
            out.write(b)
        }
        return out.toByteArray()
    }

    private fun buildMp4WithFreeform(vararg items: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        // ftyp box (16 bytes)
        writeBe32(out, 16)
        out.write("ftyp".toByteArray(Charsets.ISO_8859_1))
        out.write("M4A ".toByteArray(Charsets.ISO_8859_1))
        writeBe32(out, 0)
        for ((name, value) in items) {
            val meanBytes = "com.apple.iTunes".toByteArray(Charsets.UTF_8)
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            val valBytes = value.toByteArray(Charsets.UTF_8)
            val inner = ByteArrayOutputStream().apply {
                writeBe32(this, 12 + meanBytes.size)
                write("mean".toByteArray(Charsets.ISO_8859_1))
                writeBe32(this, 0)
                write(meanBytes)

                writeBe32(this, 12 + nameBytes.size)
                write("name".toByteArray(Charsets.ISO_8859_1))
                writeBe32(this, 0)
                write(nameBytes)

                writeBe32(this, 16 + valBytes.size)
                write("data".toByteArray(Charsets.ISO_8859_1))
                writeBe32(this, 1) // UTF-8 type
                writeBe32(this, 0) // locale
                write(valBytes)
            }.toByteArray()
            writeBe32(out, 8 + inner.size)
            out.write("----".toByteArray(Charsets.ISO_8859_1))
            out.write(inner)
        }
        return out.toByteArray()
    }

    private fun writeBe32(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writeLe32(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }
}
