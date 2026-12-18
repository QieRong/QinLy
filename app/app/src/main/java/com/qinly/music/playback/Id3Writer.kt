package com.qinly.music.playback

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

/** 保留原有 ID3v2.3 / v2.4 版本和未编辑的帧。无法安全解析时原样保留源文件。 */
object Id3Writer {
    private const val UTF16 = 1
    private const val MAX_TAG_BYTES = 0x0fffffff

    /** 下载用的临时文件。只有完整的新副本落盘后才同目录替换，失败时调用方仍可使用原件。 */
    fun write(
        file: File,
        title: String,
        artist: String,
        album: String,
        lyrics: String?,
        cover: ByteArray?,
        coverMime: String = "image/png",
    ): Boolean {
        val temp = try {
            File.createTempFile("qinly-id3-", ".tmp", file.absoluteFile.parentFile)
        } catch (_: Exception) {
            return false
        }
        return try {
            writeTo(file, temp, title, artist, album, lyrics, cover, coverMime)
            // Android 的同目录 rename 可替换已存在的文件，Windows JVM 的 renameTo 会直接拒绝。
            if (File.separatorChar == '\\') replaceWindowsTemp(temp, file) else temp.renameTo(file)
        } catch (_: Exception) {
            false
        } finally {
            temp.delete()
        }
    }

    // 仅桌面 JVM 使用 NIO 原子替换。Android 7 的文件分隔符为 /，不会执行这段代码。
    @android.annotation.SuppressLint("NewApi")
    private fun replaceWindowsTemp(temp: File, file: File): Boolean {
        java.nio.file.Files.move(
            temp.toPath(), file.toPath(),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
        )
        return true
    }

    /**
     * 只向独立工作文件写入。preserve 中的字段已有帧时不重新编码，缺失时仍可补齐。
     * 未指定歌词或封面表示保留，显式清空歌词时仅移除首个 USLT，不影响其他语言或 SYLT。
     */
    internal fun writeTo(
        source: File,
        destination: File,
        title: String,
        artist: String,
        album: String,
        lyrics: String?,
        cover: ByteArray?,
        coverMime: String,
        preserve: Set<String> = emptySet(),
    ) {
        require(source.canonicalFile != destination.canonicalFile)
        val changes = linkedMapOf<String, ByteArray?>(
            "TIT2" to textData(title), "TPE1" to textData(artist), "TALB" to textData(album),
        )
        if (lyrics != null) changes["USLT"] = lyrics.takeIf(String::isNotBlank)?.let(::usltData)
        if (cover != null && cover.isNotEmpty()) changes["APIC"] = apicData(cover, coverMime)
        RandomAccessFile(source, "r").use { input ->
            val (version, audioStart) = readHeader(input)
            val audioLength = input.length() - audioStart
            val buffer = ByteArray(64 * 1024)
            RandomAccessFile(destination, "rw").use { output ->
                output.setLength(0)
                output.writeBytes("ID3")
                output.writeByte(version)
                output.writeShort(0)
                output.writeInt(0) // 完成后回填标签体长度。
                while (input.filePointer < audioStart) {
                    val start = input.filePointer
                    if (input.readUnsignedByte() == 0) {
                        // 只跳过全零填充。非法帧、异常帧长或隐藏的非零尾部一律不覆盖。
                        while (input.filePointer < audioStart) {
                            val n = minOf(buffer.size.toLong(), audioStart - input.filePointer).toInt()
                            input.readFully(buffer, 0, n)
                            require((0 until n).all { buffer[it] == 0.toByte() })
                        }
                        break
                    }
                    require(start + 10 <= audioStart)
                    input.seek(start)
                    val id = String(ByteArray(4).also { input.readFully(it) }, Charsets.ISO_8859_1)
                    require(id.all { it in 'A'..'Z' || it in '0'..'9' })
                    val size = if (version == 4) input.readSynchsafe() else input.readInt()
                    val flags = input.readUnsignedShort()
                    val end = input.filePointer + size
                    require(size > 0 && end <= audioStart)
                    val keep = when {
                        id !in changes -> true
                        id in preserve -> {
                            changes.remove(id)
                            true
                        }
                        else -> {
                            // 不改写受保护、压缩、加密或分组帧，不把背面图当封面替换。
                            require(flags == 0)
                            id == "APIC" && !isFrontCover(input, end)
                        }
                    }
                    if (keep) {
                        input.seek(start)
                        input.copyBytesTo(output, end - start, buffer)
                    } else {
                        changes.remove(id)?.let { output.writeFrame(id, it, version) }
                        input.seek(end)
                    }
                }
                changes.forEach { (id, data) -> if (data != null) output.writeFrame(id, data, version) }
                val bodySize = output.filePointer - 10
                require(bodySize in 1L..MAX_TAG_BYTES.toLong())
                output.seek(6)
                output.writeSynchsafe(bodySize.toInt())
                output.seek(10 + bodySize)
                input.copyBytesTo(output, audioLength, buffer)
                output.fd.sync()
            }
        }
    }

    private fun readHeader(input: RandomAccessFile): Pair<Int, Long> {
        val magic = ByteArray(3).also { input.readFully(it) }
        var version = 3
        var start = 0L
        if (String(magic, Charsets.ISO_8859_1) == "ID3") {
            version = input.readUnsignedByte()
            // 扩展头、不同步处理、footer 及旧版标签不做有损转换。
            require(version in 3..4 && input.readUnsignedShort() == 0)
            start = 10L + input.readSynchsafe()
        }
        require(start + 4 <= input.length())
        input.seek(start)
        val header = input.readInt()
        require(header ushr 21 == 0x7ff && (header ushr 19 and 3) != 1)
        require((header ushr 17 and 3) == 1 && (header ushr 12 and 15) in 1..14)
        require((header ushr 10 and 3) != 3)
        input.seek(if (start == 0L) 0L else 10L)
        return version to start
    }

    private fun isFrontCover(input: RandomAccessFile, end: Long): Boolean {
        input.readUnsignedByte()
        while (input.filePointer < end && input.readUnsignedByte() != 0) Unit
        require(input.filePointer < end)
        return input.readUnsignedByte() == 3
    }

    private fun RandomAccessFile.copyBytesTo(output: RandomAccessFile, length: Long, buffer: ByteArray) {
        var remaining = length
        while (remaining > 0) {
            val n = minOf(remaining, buffer.size.toLong()).toInt()
            readFully(buffer, 0, n)
            output.write(buffer, 0, n)
            remaining -= n
        }
    }

    private fun RandomAccessFile.readSynchsafe(): Int {
        var value = 0
        repeat(4) {
            val b = readUnsignedByte()
            require(b < 128)
            value = (value shl 7) or b
        }
        return value
    }

    private fun RandomAccessFile.writeSynchsafe(value: Int) {
        require(value in 0..MAX_TAG_BYTES)
        for (shift in 21 downTo 0 step 7) writeByte(value ushr shift and 127)
    }

    private fun RandomAccessFile.writeFrame(id: String, data: ByteArray, version: Int) {
        writeBytes(id)
        if (version == 4) writeSynchsafe(data.size) else writeInt(data.size)
        writeShort(0)
        write(data)
    }

    private fun textData(value: String): ByteArray = byteArrayOf(UTF16.toByte()) + value.toByteArray(Charsets.UTF_16)

    private fun usltData(lyric: String): ByteArray = ByteArrayOutputStream().apply {
        write(UTF16)
        write("chi".toByteArray(Charsets.ISO_8859_1))
        write(0)
        write(0)
        write(lyric.toByteArray(Charsets.UTF_16))
    }.toByteArray()

    private fun apicData(cover: ByteArray, mime: String): ByteArray = ByteArrayOutputStream().apply {
        write(0)
        write(mime.toByteArray(Charsets.ISO_8859_1))
        write(0)
        write(3)
        write(0)
        write(cover)
    }.toByteArray()
}
