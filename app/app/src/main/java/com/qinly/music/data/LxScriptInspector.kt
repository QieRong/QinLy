package com.qinly.music.data

/** 仅返回可展示的能力标记。脚本、地址和作者提供的任意文本都不离开检查入口。 */
internal data class LxScriptInfo(
    val musicUrl: Boolean = false,
    val musicSearch: Boolean = false,
    val lyric: Boolean = false,
    val pic: Boolean = false,
    val download: Boolean = false,
    val updateAlert: Boolean = false,
)

internal object LxScriptInspector {
    const val MAX_BYTES = 256 * 1024

    fun inspect(text: String): LxScriptInfo? {
        if (text.length > MAX_BYTES || '\u0000' in text) return null
        var hasLx = false
        var hasEvents = false
        var hasUpdate = false
        val actions = mutableSetOf<String>()
        var previous = ""
        var before = ""
        val tokens = tokens(text).iterator()
        while (tokens.hasNext()) {
            val token = tokens.next()
            when {
                token == "lx" && previous == "." && (before == "globalThis" || before == "window") -> hasLx = true
                token == "EVENT_NAMES" -> hasEvents = true
                token == "updateAlert" && previous == "." && before == "EVENT_NAMES" -> hasUpdate = true
                token == "[" && (previous == ":" || previous == "=") &&
                    (before == "actions" || before == "'actions'") -> readActions(tokens, actions)
            }
            before = previous
            previous = token
        }
        if (!hasLx || !hasEvents) {
            // 混淆脚本可能只露出头注释和字符串表。只能提示疑似格式，不能推断能力。
            val header = text.take(2048)
            if ("@name" in header && "@version" in header && "EVENT_NAMES" in text &&
                ("'lx'" in text || "\"lx\"" in text) && ("'actions'" in text || "\"actions\"" in text)
            ) {
                return LxScriptInfo()
            }
            return null
        }
        return LxScriptInfo(
            musicUrl = "musicUrl" in actions,
            musicSearch = "musicSearch" in actions,
            lyric = "lyric" in actions,
            pic = "pic" in actions,
            download = "download" in actions || "downloadUrl" in actions,
            updateAlert = hasUpdate,
        )
    }

    /** 只接受完整的字符串字面量数组，条件表达式、拼接和索引取值都保留为未知。 */
    private fun readActions(tokens: Iterator<String>, actions: MutableSet<String>) {
        val items = mutableSetOf<String>()
        var expectValue = true
        while (tokens.hasNext()) {
            val token = tokens.next()
            when {
                token == "]" -> {
                    actions.addAll(items)
                    return
                }
                expectValue && token.startsWith("'") -> items.add(token.removeSurrounding("'"))
                !expectValue && token == "," -> Unit
                else -> return
            }
            expectValue = !expectValue
        }
    }

    // 正则里的引号与斜杠不能截断后续声明。只跳过字面量，不编译外部表达式。
    private fun regexEnd(text: String, start: Int): Int {
        var i = start
        var inClass = false
        while (i < text.length) {
            when (text[i++]) {
                '\n', '\r' -> return start
                '\\' -> i++
                '[' -> inClass = true
                ']' -> inClass = false
                '/' -> if (!inClass) return i
            }
        }
        return start
    }

    // 单次遍历跳过注释，不展开模板、反转义、求值或加载脚本。
    private fun tokens(text: String) = sequence {
        var i = 0
        while (i < text.length) {
            val start = i
            val c = text[i++]
            when {
                c.isWhitespace() -> Unit
                c == '/' && text.getOrNull(i) == '/' -> {
                    while (i < text.length && text[i] != '\n' && text[i] != '\r') i++
                }
                c == '/' && text.getOrNull(i) == '*' -> {
                    val end = text.indexOf("*/", i + 1)
                    if (end < 0) return@sequence
                    i = end + 2
                }
                c == '/' && text.getOrNull(start - 1) != '*' -> {
                    var prev = start - 1
                    while (prev >= 0 && text[prev].isWhitespace()) prev--
                    if (prev < 0 || text[prev] in "=(:,[!&|?;>{") i = regexEnd(text, i)
                    yield("/")
                }
                c == '\'' || c == '"' || c == '\u0060' -> {
                    while (i < text.length && text[i] != c) {
                        if (c != '\u0060' && (text[i] == '\r' || text[i] == '\n')) break
                        if (text[i++] == '\\') i++
                    }
                    if (i >= text.length) return@sequence
                    yield(if (text[i] == c) "'" + text.substring(start + 1, i) + "'" else "?")
                    i++
                }
                c.isLetterOrDigit() || c == '_' || c == '$' -> {
                    while (i < text.length && (text[i].isLetterOrDigit() || text[i] == '_' || text[i] == '$')) i++
                    yield(text.substring(start, i))
                }
                else -> yield(c.toString())
            }
        }
    }
}
