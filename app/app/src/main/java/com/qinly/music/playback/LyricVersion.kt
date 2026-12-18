package com.qinly.music.playback

import java.text.Normalizer

/** 比较自动歌词与当前录音的明确版本标记。 */
internal class LyricVersion(
    title: String,
    artist: String,
    album: String,
    audioBasename: String? = null,
) {
    private val artistName = normalize(artist)
    private val song = qualifiedTitle(normalize(title))
    private val recording = song.version ?: audioBasename?.let(::versionForSong)
        ?: versionForSong(album) ?: "original"

    fun hasTitleConflict(candidate: String): Boolean =
        versionForSong(candidate)?.let { it != recording } ?: false

    fun hasLyricsConflict(text: String, firstLines: List<String>): Boolean =
        metadata.findAll(text.removePrefix("\uFEFF")).any { hasTitleConflict(it.groupValues[1]) } ||
            firstLines.mapNotNull { creditedTitle(normalize(it)) }.any(::hasTitleConflict)

    private fun versionForSong(value: String): String? {
        val name = normalize(value).removeSuffix(" - single").removeSuffix(" - ep")
        val candidate = qualifiedTitle(creditedTitle(name) ?: name)
        return candidate.version.takeIf { candidate.title == song.title }
    }

    private fun creditedTitle(line: String): String? {
        if (artistName.isEmpty()) return null
        return when {
            line.endsWith(" - $artistName") -> line.removeSuffix(" - $artistName")
            line.startsWith("$artistName - ") -> line.removePrefix("$artistName - ")
            else -> null
        }
    }

    private data class QualifiedTitle(val title: String, val version: String? = null)

    private companion object {
        val metadata = Regex("""^[ \t]*\[(?:ti|al)[ \t]*:[ \t]*([^\r\n]+)\][ \t]*$""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
        val brackets = Regex("""\(([^()]+)\)$|\[([^\[\]]+)]$""")
        val gluedSuffix = Regex("""(?:dj|混音|现场|演唱会|伴奏)\s*版$""")
        val separator = Regex("""\s+[-–—]\s+""")
        val whitespace = Regex("""\s+""")

        fun normalize(value: String): String =
            Normalizer.normalize(value, Normalizer.Form.NFKC).trim().lowercase()
                .replace(separator, " - ").replace(whitespace, " ")

        fun qualifiedTitle(name: String): QualifiedTitle {
            val group = brackets.find(name)
            val dash = name.lastIndexOf(" - ")
            val glued = gluedSuffix.find(name)
            val (start, label) = when {
                group != null -> group.range.first to group.groupValues[1].ifEmpty { group.groupValues[2] }
                dash >= 0 -> dash to name.substring(dash + 3)
                glued != null -> glued.range.first to glued.value
                else -> return QualifiedTitle(name)
            }
            val version = when (val tag = label.trim()) {
                "original", "original mix", "original version", "studio version", "原版", "录音室版" -> "original"
                "dj", "dj版", "dj 版", "dj mix", "dj remix", "dj version" -> "dj"
                "remix", "remix版", "混音版" -> "remix"
                "live", "live version", "现场", "现场版", "演唱会版" -> "live"
                "instrumental", "instrumental version", "伴奏", "伴奏版" -> "instrumental"
                else -> tag.takeIf { it.endsWith(" remix") || it.startsWith("live at ") || it.startsWith("live in ") }
            }
            val title = name.take(start).trimEnd()
            return if (version == null || title.isEmpty()) QualifiedTitle(name) else QualifiedTitle(title, version)
        }
    }
}
