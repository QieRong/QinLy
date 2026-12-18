package com.qinly.music.playback

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * 零依赖轻量级 FLAC 元数据写入器（严格遵循 Xiph FLAC 规范）：
 * - 完整保留 `fLaC` 魔数、首个 `STREAMINFO` 块及其他非注释/封面块（如 SEEKTABLE/CUESHEET）与全部音频帧；
 * - 写入标准 `VORBIS_COMMENT`（block type = 4，UTF-8 小端长度）：TITLE / ARTIST / ALBUM / LYRICS；
 * - 如有真实封面字节则写入 `PICTURE`（block type = 6，Cover Front = 3，大端长度）；
 * - 原子写至临时文件后替换，任何结构异常立即返回 false，调用方可无缝回退原校验音频。
 */
internal object FlacTagWriter {

    private const val BLOCK_STREAMINFO = 0
    private const val BLOCK_PADDING = 1
    private const val BLOCK_VORBIS_COMMENT = 4
    private const val BLOCK_PICTURE = 6
    private const val VENDOR = "Qinly"
    private const val MAX_METADATA_BLOCK_BYTES = 16 * 1024 * 1024 - 1

    fun write(
        file: File,
        title: String,
        artist: String,
        album: String,
        lyrics: String?,
        cover: ByteArray?,
        coverMime: String = "image/jpeg",
    ): Boolean {
        if (!file.isFile || file.length() < 42L) return false
        val temp = File(file.parentFile, file.name + ".flactag")
        return try {
            val retainedBlocks = mutableListOf<Pair<Int, ByteArray>>()
            var audioOffset = -1L
            FileInputStream(file).use { input ->
                val magic = ByteArray(4)
                if (input.readFullyBytes(magic) != 4 ||
                    magic[0] != 0x66.toByte() || magic[1] != 0x4C.toByte() ||
                    magic[2] != 0x61.toByte() || magic[3] != 0x43.toByte()
                ) return false
                var offset = 4L
                var isLast = false
                while (!isLast) {
                    val header = ByteArray(4)
                    if (input.readFullyBytes(header) != 4) return false
                    offset += 4L
                    val first = header[0].toInt() and 0xFF
                    isLast = (first and 0x80) != 0
                    val type = first and 0x7F
                    if (type == 127) return false
                    val length = ((header[1].toInt() and 0xFF) shl 16) or
                        ((header[2].toInt() and 0xFF) shl 8) or
                        (header[3].toInt() and 0xFF)
                    if (length < 0 || offset + length > file.length()) return false
                    val payload = ByteArray(length)
                    if (length > 0 && input.readFullyBytes(payload) != length) return false
                    offset += length.toLong()
                    // 保留 STREAMINFO 及除旧注释/旧封面/冗余 PADDING 外的其他结构块。
                    val dropOld = type == BLOCK_VORBIS_COMMENT || type == BLOCK_PADDING ||
                        (type == BLOCK_PICTURE && cover != null && cover.isNotEmpty())
                    if (!dropOld) {
                        retainedBlocks += type to payload
                    }
                }
                audioOffset = offset
            }
            if (retainedBlocks.isEmpty() || retainedBlocks.first().first != BLOCK_STREAMINFO || audioOffset < 42L) {
                return false
            }

            val outputBlocks = mutableListOf<Pair<Int, ByteArray>>()
            outputBlocks += retainedBlocks
            val commentBlock = buildVorbisCommentBlock(title, artist, album, lyrics)
            if (commentBlock.size <= MAX_METADATA_BLOCK_BYTES) {
                outputBlocks += BLOCK_VORBIS_COMMENT to commentBlock
            }
            if (cover != null && cover.isNotEmpty()) {
                val pictureBlock = buildPictureBlock(cover, coverMime)
                if (pictureBlock.size <= MAX_METADATA_BLOCK_BYTES) {
                    outputBlocks += BLOCK_PICTURE to pictureBlock
                }
            }

            FileOutputStream(temp).use { out ->
                out.write(byteArrayOf(0x66, 0x4C, 0x61, 0x43)) // "fLaC"
                outputBlocks.forEachIndexed { idx, (type, payload) ->
                    val lastBit = if (idx == outputBlocks.lastIndex) 0x80 else 0x00
                    val len = payload.size
                    out.write(lastBit or (type and 0x7F))
                    out.write((len ushr 16) and 0xFF)
                    out.write((len ushr 8) and 0xFF)
                    out.write(len and 0xFF)
                    if (payload.isNotEmpty()) out.write(payload)
                }
                FileInputStream(file).use { input ->
                    var skipped = 0L
                    while (skipped < audioOffset) {
                        val s = input.skip(audioOffset - skipped)
                        if (s <= 0L) return false
                        skipped += s
                    }
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                }
                out.flush()
            }
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
                temp.delete()
            }
            true
        } catch (_: Exception) {
            temp.delete()
            false
        }
    }

    internal fun buildVorbisCommentBlock(
        title: String,
        artist: String,
        album: String,
        lyrics: String?,
    ): ByteArray {
        val comments = buildList {
            if (title.isNotBlank()) add("TITLE=${title.trim()}")
            if (artist.isNotBlank()) add("ARTIST=${artist.trim()}")
            if (album.isNotBlank()) add("ALBUM=${album.trim()}")
            if (!lyrics.isNullOrBlank()) add("LYRICS=${lyrics.trim()}")
        }
        val out = ByteArrayOutputStream()
        val vendorBytes = VENDOR.toByteArray(Charsets.UTF_8)
        out.writeIntLE(vendorBytes.size)
        out.write(vendorBytes)
        out.writeIntLE(comments.size)
        for (item in comments) {
            val bytes = item.toByteArray(Charsets.UTF_8)
            out.writeIntLE(bytes.size)
            out.write(bytes)
        }
        return out.toByteArray()
    }

    internal fun buildPictureBlock(cover: ByteArray, coverMime: String): ByteArray {
        val mime = coverMime.ifBlank { "image/jpeg" }.toByteArray(Charsets.US_ASCII)
        val out = ByteArrayOutputStream(32 + mime.size + cover.size)
        out.writeIntBE(3) // 3 = Cover (front)
        out.writeIntBE(mime.size)
        out.write(mime)
        out.writeIntBE(0) // description length
        out.writeIntBE(0) // width (unknown)
        out.writeIntBE(0) // height (unknown)
        out.writeIntBE(0) // color depth
        out.writeIntBE(0) // indexed colors
        out.writeIntBE(cover.size)
        out.write(cover)
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.writeIntLE(v: Int) {
        write(v and 0xFF)
        write((v ushr 8) and 0xFF)
        write((v ushr 16) and 0xFF)
        write((v ushr 24) and 0xFF)
    }

    private fun ByteArrayOutputStream.writeIntBE(v: Int) {
        write((v ushr 24) and 0xFF)
        write((v ushr 16) and 0xFF)
        write((v ushr 8) and 0xFF)
        write(v and 0xFF)
    }

    private fun FileInputStream.readFullyBytes(dest: ByteArray): Int {
        var offset = 0
        while (offset < dest.size) {
            val n = read(dest, offset, dest.size - offset)
            if (n < 0) break
            offset += n
        }
        return offset
    }
}
