package com.qinly.music.playback

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class Id3PreservationTest {
    @get:Rule val folder = TemporaryFolder()

    private val audio = byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x90.toByte(), 0x64) +
        ByteArray(155_000) { (it % 245).toByte() }

    private fun sync(size: Int) = byteArrayOf(0, 0, (size / 128).toByte(), (size % 128).toByte())

    private fun tag(body: ByteArray, version: Int = 3) =
        "ID3".toByteArray() + byteArrayOf(version.toByte(), 0, 0) + sync(body.size) + body

    private fun frame(id: String, data: String) = id.toByteArray() +
        byteArrayOf(0, 0, 0, data.length.toByte(), 0, 0) + data.toByteArray(Charsets.ISO_8859_1)

    @Test fun untouchedTagsAndArtworkStayByteIdenticalWhenTitleChanges() {
        val kept = frame("COMM", "comment") + frame("TRCK", "01") + frame("TPE1", "original artist") +
            frame("TXXX", "user") + frame("APIC", "\u0000image/png\u0000\u0003\u0000picture") +
            frame("USLT", "lyrics") + frame("SYLT", "sync")
        val source = folder.newFile("input.mp3")
        val destination = folder.newFile("output.mp3")
        source.writeBytes(tag(frame("TIT2", "old title") + kept + ByteArray(128)) + audio)
        Id3Writer.writeTo(
            source, destination, "new title", "displayed", "album", "matched",
            byteArrayOf(5, 6), "image/jpeg", setOf("TPE1", "APIC", "USLT"),
        )
        val result = destination.readBytes()
        val body = result.toString(Charsets.ISO_8859_1)
        assertTrue(body.contains(kept.toString(Charsets.ISO_8859_1)))
        assertFalse(body.contains("old title"))
        assertArrayEquals(audio, result.takeLast(audio.size).toByteArray())
    }

    @Test fun v24RetainsVersionAndSynchsafeSizesAcrossEdits() {
        val file = folder.newFile("v24.mp3")
        val data = ByteArray(160) { 1 }
        val frame = "TXXX".toByteArray() + sync(data.size) + byteArrayOf(0, 0) + data
        file.writeBytes(tag(frame, 4) + audio)
        repeat(2) {
            assertTrue(Id3Writer.write(file, "title".repeat(25), "artist", "album", null, null))
            val bytes = file.readBytes()
            assertTrue(bytes[3].toInt() == 4)
            assertArrayEquals(frame, bytes.copyOfRange(10, 10 + frame.size))
            assertArrayEquals(audio, bytes.copyOfRange(bytes.size - audio.size, bytes.size))
        }
    }

    @Test fun malformedTagsAndIncorrectAudioAreNeverReplaced() {
        val file = folder.newFile("unknown.mp3")
        for (source in listOf(
            "fLaC".toByteArray() + audio,
            tag(byteArrayOf(0), 2) + audio,
            tag(frame("TIT2", "abc")).apply { this[5] = 64 } + audio,
            tag(frame("TIT2", "abc")).apply { this[7] = (-1).toByte() } + audio,
            tag(frame("COMM", "abc")).apply { this[17] = 99 } + audio,
            tag(frame("TIT2", "abc")).apply { this[18] = 32 } + audio,
        )) {
            file.writeBytes(source)
            assertFalse(Id3Writer.write(file, "title", "artist", "album", null, null))
            assertArrayEquals(source, file.readBytes())
        }
    }
}
