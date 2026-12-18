package com.qinly.music.playback

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest

/**
 * MediaStore 没有跨文件原子替换。先同步原件、副本和记录，再修改已锁定的描述符。
 * 只在核对完整内容后清理记录。异常退出后，下次打开同一目标可继续恢复。
 * 调用方须串行操作同一目录，在整个写回和回滚期间保持描述符打开。
 */
internal class TagWriteJournal(private val directory: File) {
    val original = File(directory, "original.mp3")
    val tagged = File(directory, "tagged.mp3")
    private val pending = File(directory, "pending")
    private val staging = File(directory, "staging")
    val hasPending: Boolean get() = pending.exists()

    data class Target(val uri: String, val name: String, val identity: String, val digest: String)
    data class Entry(val target: Target, val taggedDigest: String)

    fun readEntry(): Entry? {
        if (!hasPending) return null
        return DataInputStream(pending.inputStream()).use { input ->
            val target = Target(input.readUTF(), input.readUTF(), input.readUTF(), input.readUTF())
            Entry(target, input.readUTF())
        }
    }

    /** 只清理本模块尚未开始写入或已完整核验过的临时副本。 */
    fun cleanUnused() {
        if (!hasPending) {
            original.delete()
            tagged.delete()
            staging.delete()
        }
    }

    fun snapshot(target: Target, input: InputStream) {
        check(!hasPending)
        check(directory.isDirectory || directory.mkdirs())
        FileOutputStream(original).use { out ->
            require(input.copyTo(out, BUFFER_SIZE) > 0L)
            out.fd.sync()
        }
        require(original.digest() == target.digest)
    }

    fun commit(
        target: Target,
        input: FileChannel,
        output: FileChannel,
        write: (File, FileChannel) -> Unit = ::replace,
    ): Boolean {
        check(!hasPending)
        val entry = Entry(target, tagged.digest())
        require(tagged.length() > 0 && original.digest() == target.digest)
        require(input.digest() == target.digest)
        FileOutputStream(staging).use { file ->
            val stream = DataOutputStream(file)
            stream.writeUTF(target.uri)
            stream.writeUTF(target.name)
            stream.writeUTF(target.identity)
            stream.writeUTF(target.digest)
            stream.writeUTF(entry.taggedDigest)
            stream.flush()
            file.fd.sync()
        }
        check(staging.renameTo(pending))
        try {
            write(tagged, output)
            check(input.digest() == entry.taggedDigest)
        } catch (_: Exception) {
            // 包含磁盘满、权限撤销和短写；恢复本身失败时保留两份副本与记录。
            recover(entry, input, output)
            return false
        }
        finish()
        return true
    }

    fun recover(entry: Entry, input: FileChannel, output: FileChannel): Boolean {
        return try {
            check(entry == readEntry())
            val digest = input.digest()
            if (digest != entry.target.digest) {
                check(original.digest() == entry.target.digest)
                // 其他编辑器改过、目标被替换或原件不完整时，绝不自动覆盖。
                check(digest == entry.taggedDigest || (tagged.digest() == entry.taggedDigest && isInterruptedCopy(input)))
                replace(original, output)
                check(input.digest() == entry.target.digest)
            }
            output.force(true)
            finish()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun finish() {
        check(pending.delete())
        cleanUnused()
    }

    /**
     * 顺序写入且仅在末尾截短。即使恢复也被打断，目标只能由原件前缀、已写的新字节和原件后缀组成。
     * 比对整段内容以区分外部编辑，无法归属的字节一律保留给用户处理。
     */
    private fun isInterruptedCopy(input: FileChannel): Boolean {
        val size = input.size()
        val oldLength = original.length()
        val newLength = tagged.length()
        if (size !in minOf(oldLength, newLength)..maxOf(oldLength, newLength)) return false
        val actual = ByteArray(BUFFER_SIZE)
        val old = ByteArray(BUFFER_SIZE)
        val new = ByteArray(BUFFER_SIZE)
        var offset = 0L
        var inTagged = false
        var inSuffix = false
        DataInputStream(original.inputStream()).use { before ->
            DataInputStream(tagged.inputStream()).use { after ->
                while (offset < size) {
                    val count = minOf(size - offset, BUFFER_SIZE.toLong()).toInt()
                    val block = ByteBuffer.wrap(actual, 0, count)
                    while (block.hasRemaining()) check(input.read(block, offset + block.position()) > 0)
                    val oldCount = minOf(count.toLong(), (oldLength - offset).coerceAtLeast(0)).toInt()
                    val newCount = minOf(count.toLong(), (newLength - offset).coerceAtLeast(0)).toInt()
                    before.readFully(old, 0, oldCount)
                    after.readFully(new, 0, newCount)
                    for (i in 0 until count) {
                        val matchesOld = i < oldCount && old[i] == actual[i]
                        val matchesNew = i < newCount && new[i] == actual[i]
                        if (!matchesOld) {
                            if (!matchesNew || inSuffix) return false
                            inTagged = true
                        } else if (inTagged && !matchesNew) {
                            inSuffix = true
                        }
                    }
                    offset += count
                }
            }
        }
        return inTagged
    }

    companion object {
        private const val BUFFER_SIZE = 64 * 1024

        private fun replace(source: File, output: FileChannel) {
            source.inputStream().use { stream ->
                val buffer = ByteBuffer.allocate(BUFFER_SIZE)
                var offset = 0L
                while (stream.channel.read(buffer) > 0) {
                    buffer.flip()
                    while (buffer.hasRemaining()) {
                        val written = output.write(buffer, offset)
                        check(written > 0)
                        offset += written
                    }
                    buffer.clear()
                }
                check(offset == source.length())
                output.truncate(offset)
                output.force(true)
            }
        }

        private fun File.digest(): String = inputStream().use { it.channel.digest() }

        fun FileChannel.digest(): String {
            val sha = MessageDigest.getInstance("SHA-256")
            val buffer = ByteBuffer.allocate(BUFFER_SIZE)
            var offset = 0L
            while (true) {
                val n = read(buffer, offset)
                if (n <= 0) break
                sha.update(buffer.array(), 0, n)
                offset += n
                buffer.clear()
            }
            check(offset == size() && offset > 0L)
            return sha.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
