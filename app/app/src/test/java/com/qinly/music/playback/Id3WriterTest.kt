package com.qinly.music.playback

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Id3WriterTest {

    @Test
    fun writesTagsPreservingAudioPayloadAndOmitsApicWhenCoverIsNull() {
        val dir = kotlin.io.path.createTempDirectory("qinly-id3-test").toFile()
        try {
            val mp3 = File(dir, "sample.mp3")
            val audioPayload = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64, 1, 2, 3, 4, 5)
            mp3.writeBytes(audioPayload)

            val ok = Id3Writer.write(
                file = mp3,
                title = "任天堂",
                artist = "G.E.M.邓紫棋",
                album = "启示录",
                lyrics = "[00:01.00]Hello\n[00:01.00]你好",
                cover = null,
            )
            assertTrue(ok)
            val bytes = mp3.readBytes()
            val text = String(bytes, Charsets.ISO_8859_1)
            assertTrue(text.startsWith("ID3"))
            assertTrue(text.contains("TIT2"))
            assertTrue(text.contains("TPE1"))
            assertTrue(text.contains("TALB"))
            assertTrue(text.contains("USLT"))
            // 无真实封面时不写伪造占位 APIC（审查报告 #12）
            assertFalse(text.contains("APIC"))
            assertArrayEquals(audioPayload, bytes.copyOfRange(bytes.size - audioPayload.size, bytes.size))

            // 带真实封面重写时替换旧 ID3 头，不叠加且含 APIC
            val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
            assertTrue(Id3Writer.write(mp3, "任天堂", "G.E.M.邓紫棋", "启示录", null, fakeJpeg, "image/jpeg"))
            val bytesWithCover = mp3.readBytes()
            val textWithCover = String(bytesWithCover, Charsets.ISO_8859_1)
            assertTrue(textWithCover.contains("APIC"))
            assertArrayEquals(audioPayload, bytesWithCover.copyOfRange(bytesWithCover.size - audioPayload.size, bytesWithCover.size))
        } finally {
            dir.deleteRecursively()
        }
    }
}
