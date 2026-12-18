package com.qinly.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.io.path.createTempDirectory

class AudioContainerProbeTest {

    private fun buildMinimalFlac(audioPayload: ByteArray = byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 0x69, 0x0C, 0x00, 0x11)): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte()))
        // STREAMINFO block (type 0, last=1 -> 0x80), length = 34
        out.write(0x80)
        out.write(0x00)
        out.write(0x00)
        out.write(34)
        val info = ByteArray(34)
        // min/max block size = 4096 (0x1000)
        info[0] = 0x10; info[2] = 0x10
        // sampleRate = 44100 (20-bit), channels = 2 (stored 1, 3-bit), bps = 16 (stored 15, 5-bit), totalSamples = 44100 * 10 = 441000
        val packed = (44100L shl 44) or (1L shl 41) or (15L shl 36) or 441_000L
        for (i in 0 until 8) {
            info[10 + i] = ((packed ushr (56 - i * 8)) and 0xFFL).toByte()
        }
        out.write(info)
        out.write(audioPayload)
        return out.toByteArray()
    }

    @Test
    fun detectMagicIdentifiesFlacM4aOggMp3AndRejectsHtmlJson() {
        val flac = buildMinimalFlac()
        assertEquals(AudioContainer.FLAC, AudioContainerProbe.detectContainerByMagic(flac, flac.size))

        val m4a = byteArrayOf(0, 0, 0, 20, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'M'.code.toByte(), '4'.code.toByte(), 'A'.code.toByte(), ' '.code.toByte())
        assertEquals(AudioContainer.M4A, AudioContainerProbe.detectContainerByMagic(m4a, m4a.size))

        val ogg = "OggS\u0000\u0002\u0000\u0000\u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
        assertEquals(AudioContainer.OGG, AudioContainerProbe.detectContainerByMagic(ogg, ogg.size))

        val html = "  <!DOCTYPE html><html><body>404</body></html>".toByteArray(Charsets.UTF_8)
        assertNull(AudioContainerProbe.detectContainerByMagic(html, html.size))

        val json = """{"code":404,"msg":"not found"}""".toByteArray(Charsets.UTF_8)
        assertNull(AudioContainerProbe.detectContainerByMagic(json, json.size))
    }

    @Test
    fun probePrefixEstimatesFlacLosslessWithoutFalselyMarkingMp3AsLossless() {
        val flac = buildMinimalFlac()
        // 10 秒音频约 1,200,000 字节 -> ~960 kbps -> LOSSLESS
        val flacDetails = AudioContainerProbe.probePrefix(flac, flac.size, sizeBytes = 1_200_000L)
        assertNotNull(flacDetails)
        assertEquals(AudioContainer.FLAC, flacDetails!!.container)
        assertEquals(Quality.LOSSLESS, flacDetails.actualQuality)
        assertTrue((flacDetails.bitrateBps ?: 0) >= 900_000)

        // MP3 容器即使标高码率也不能虚标为 LOSSLESS
        assertEquals(Quality.HIGH, AudioContainerProbe.resolveActualQuality(AudioContainer.MP3, 320_000))
        assertEquals(Quality.NORMAL, AudioContainerProbe.resolveActualQuality(AudioContainer.MP3, 128_000))
        assertEquals(Quality.LOSSLESS, AudioContainerProbe.resolveActualQuality(AudioContainer.FLAC, 850_000))
    }

    @Test
    fun flacTagWriterEmbedsVorbisCommentsAndPictureWhilePreservingAudioFrames() {
        val dir = createTempDirectory("qinly-flac-test").toFile()
        try {
            val payload = byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 0x69, 0x0C, 0x12, 0x34, 0x56, 0x78)
            val file = File(dir, "sample.flac")
            file.writeBytes(buildMinimalFlac(payload))
            val fakeCover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)

            val ok = FlacTagWriter.write(
                file = file,
                title = "晴天",
                artist = "周杰伦",
                album = "叶惠美",
                lyrics = "[00:01.00]故事的小黄花",
                cover = fakeCover,
                coverMime = "image/jpeg",
            )
            assertTrue(ok)

            val written = file.readBytes()
            assertEquals(AudioContainer.FLAC, AudioContainerProbe.detectContainerByMagic(written, written.size))
            val asLatin = String(written, Charsets.UTF_8)
            assertTrue(asLatin.contains("TITLE=晴天"))
            assertTrue(asLatin.contains("ARTIST=周杰伦"))
            assertTrue(asLatin.contains("ALBUM=叶惠美"))
            assertTrue(asLatin.contains("LYRICS=[00:01.00]故事的小黄花"))
            // 音频帧必须完整保留在末尾
            val tail = written.copyOfRange(written.size - payload.size, written.size)
            assertTrue(payload.contentEquals(tail))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun flacTagWriterRejectsNonFlacFile() {
        val dir = createTempDirectory("qinly-flac-bad").toFile()
        try {
            val file = File(dir, "notflac.bin")
            file.writeText("hello world")
            assertFalse(FlacTagWriter.write(file, "A", "B", "C", null, null))
        } finally {
            dir.deleteRecursively()
        }
    }
}
