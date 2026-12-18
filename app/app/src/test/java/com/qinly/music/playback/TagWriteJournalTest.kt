package com.qinly.music.playback

import com.qinly.music.playback.TagWriteJournal.Companion.digest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer

class TagWriteJournalTest {
    @get:Rule val folder = TemporaryFolder()

    private val original = ByteArray(200_000) { (it % 100).toByte() }
    private val changed = ByteArray(210_000) { ((it % 100) + 110).toByte() }

    private fun fixture(test: (File, TagWriteJournal, TagWriteJournal.Target) -> Unit) {
        val song = folder.newFile("sample.mp3").apply { writeBytes(original) }
        val journal = TagWriteJournal(folder.root)
        val target = TagWriteJournal.Target("content://media/sample", song.name, "test", song.inputStream().use {
            it.channel.digest()
        })
        song.inputStream().use { journal.snapshot(target, it) }
        journal.tagged.writeBytes(changed)
        test(song, journal, target)
    }

    @Test fun commitVerifiesContentAndRemovesTemporaryFiles() = fixture { song, journal, target ->
        RandomAccessFile(song, "rw").use { file ->
            assertTrue(journal.commit(target, file.channel, file.channel))
        }
        assertArrayEquals(changed, song.readBytes())
        assertFalse(journal.hasPending)
        assertFalse(journal.original.exists())
    }

    @Test fun shortWriteAndExceptionBothRestoreOriginal() = fixture { song, journal, target ->
        RandomAccessFile(song, "rw").use { file ->
            assertFalse(journal.commit(target, file.channel, file.channel) { _, out ->
                out.write(ByteBuffer.wrap(changed, 0, 30_000), 0)
                throw IOException("disk full")
            })
            assertArrayEquals(original, song.readBytes())
            assertFalse(journal.hasPending)
            song.inputStream().use { journal.snapshot(target, it) }
            journal.tagged.writeBytes(changed)
            assertFalse(journal.commit(target, file.channel, file.channel) { _, out ->
                out.write(ByteBuffer.wrap(changed, 0, 77_777), 0)
            })
        }
        assertArrayEquals(original, song.readBytes())
        assertFalse(journal.hasPending)
    }

    @Test fun interruptedRecoveryKeepsOriginalAndResumesOnRestart() = fixture { song, journal, target ->
        RandomAccessFile(song, "rw").use { file ->
            assertFalse(journal.commit(target, file.channel, file.channel) { _, out ->
                out.write(ByteBuffer.wrap(changed, 0, 130_000), 0)
                out.close()
                throw IOException("interrupted")
            })
        }
        journal.cleanUnused()
        assertTrue(journal.hasPending)
        assertArrayEquals(original, journal.original.readBytes())
        val restarted = TagWriteJournal(folder.root)
        RandomAccessFile(song, "rw").use { file ->
            file.write(original, 0, 1234)
            assertTrue(restarted.recover(checkNotNull(restarted.readEntry()), file.channel, file.channel))
        }
        assertArrayEquals(original, song.readBytes())
        assertFalse(restarted.hasPending)
    }

    @Test fun externalEditsDuringRecoveryAreNeverOverwritten() = fixture { song, journal, target ->
        RandomAccessFile(song, "rw").use { file ->
            assertFalse(journal.commit(target, file.channel, file.channel) { _, out ->
                out.write(ByteBuffer.wrap(changed, 0, 60_000), 0)
                file.seek(67_000)
                file.write(240)
            })
        }
        assertTrue(journal.hasPending)
        assertArrayEquals(original, journal.original.readBytes())
        assertTrue(song.readBytes()[67_000] == 240.toByte())
    }

    @Test fun failureAfterLastByteStillRestoresOriginal() = fixture { song, journal, target ->
        RandomAccessFile(song, "rw").use { file ->
            assertFalse(journal.commit(target, file.channel, file.channel) { _, out ->
                out.write(ByteBuffer.wrap(changed), 0)
                throw IOException("flush failed")
            })
        }
        assertFalse(journal.hasPending)
        assertArrayEquals(original, song.readBytes())
    }

    @Test fun fileChangedSinceInspectionIsRejectedBeforeMutation() = fixture { song, journal, target ->
        val external = original.copyOf().apply { this[10] = 100 }
        song.writeBytes(external)
        RandomAccessFile(song, "rw").use { file ->
            val result = runCatching { journal.commit(target, file.channel, file.channel) }
            assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        }
        assertArrayEquals(external, song.readBytes())
        assertFalse(journal.hasPending)
    }
}
