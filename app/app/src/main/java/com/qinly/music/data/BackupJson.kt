package com.qinly.music.data

/**
 * 零外部依赖的纯 Kotlin 标准 JSON（RFC 8259）编解码器：
 * 避免依赖 Android stub `org.json.JSONObject`，确保 BackupManager 全部序列化、校验与回滚逻辑可在纯 JVM 单测 100% 实测。
 */
internal object BackupJson {

    fun stringify(value: Any?, pretty: Boolean = false): String {
        val sb = StringBuilder(256)
        writeValue(sb, value, pretty, 0)
        return sb.toString()
    }

    internal fun writeValue(sb: Appendable, value: Any?, pretty: Boolean = false, depth: Int = 0) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Int, is Long, is Short, is Byte -> sb.append(value.toString())
            is Float -> sb.append(if (value.isFinite()) value.toString() else "0")
            is Double -> sb.append(if (value.isFinite()) value.toString() else "0")
            is String -> writeString(sb, value)
            is Map<*, *> -> {
                sb.append('{')
                val entries = value.entries.toList()
                entries.forEachIndexed { idx, (k, v) ->
                    if (idx > 0) sb.append(',')
                    if (pretty) {
                        sb.append('\n')
                        indent(sb, depth + 1)
                    }
                    writeString(sb, k.toString())
                    sb.append(if (pretty) ": " else ":")
                    writeValue(sb, v, pretty, depth + 1)
                }
                if (pretty && entries.isNotEmpty()) {
                    sb.append('\n')
                    indent(sb, depth)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                val items = value.toList()
                items.forEachIndexed { idx, item ->
                    if (idx > 0) sb.append(',')
                    if (pretty) {
                        sb.append('\n')
                        indent(sb, depth + 1)
                    }
                    writeValue(sb, item, pretty, depth + 1)
                }
                if (pretty && items.isNotEmpty()) {
                    sb.append('\n')
                    indent(sb, depth)
                }
                sb.append(']')
            }
            else -> writeString(sb, value.toString())
        }
    }

    private fun indent(sb: Appendable, depth: Int) {
        repeat(depth * 2) { sb.append(' ') }
    }

    private fun writeString(sb: Appendable, s: String) {
        sb.append('"')
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append("\\u%04x".format(ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
    }

    fun parseObject(text: String): Map<String, Any?>? {
        @Suppress("UNCHECKED_CAST")
        return parseValue(text) as? Map<String, Any?>
    }

    fun parseArray(text: String): List<Any?>? {
        @Suppress("UNCHECKED_CAST")
        return parseValue(text) as? List<Any?>
    }

    private fun parseValue(text: String): Any? {
        val parser = Parser(text)
        return try {
            val v = parser.readValue()
            parser.skipWs()
            if (parser.pos != text.length) null else v
        } catch (_: Exception) {
            null
        }
    }

    private class Parser(private val s: String) {
        var pos = 0

        fun skipWs() {
            while (pos < s.length && s[pos] in charArrayOf(' ', '\t', '\r', '\n')) pos++
        }

        fun readValue(depth: Int = 0): Any? {
            require(depth <= 64) { "Excessive JSON nesting" }
            skipWs()
            if (pos >= s.length) error("EOF")
            return when (val ch = s[pos]) {
                '{' -> readObject(depth)
                '[' -> readArray(depth)
                '"' -> readString()
                't' -> expectLiteral("true", true)
                'f' -> expectLiteral("false", false)
                'n' -> expectLiteral("null", null)
                '-', in '0'..'9' -> readNumber()
                else -> error("Unexpected char: $ch")
            }
        }

        private fun readObject(depth: Int): Map<String, Any?> {
            pos++ // '{'
            val map = linkedMapOf<String, Any?>()
            skipWs()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                if (pos >= s.length || s[pos] != '"') error("Expected key")
                val key = readString()
                skipWs()
                if (pos >= s.length || s[pos] != ':') error("Expected ':'")
                pos++
                val value = readValue(depth + 1)
                map[key] = value
                skipWs()
                if (pos >= s.length) error("Unterminated object")
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> error("Expected ',' or '}'")
                }
            }
        }

        private fun readArray(depth: Int): List<Any?> {
            pos++ // '['
            val list = mutableListOf<Any?>()
            skipWs()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list += readValue(depth + 1)
                skipWs()
                if (pos >= s.length) error("Unterminated array")
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> error("Expected ',' or ']'")
                }
            }
        }

        private fun readString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < s.length) {
                val ch = s[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= s.length) error("EOF in escape")
                        when (val esc = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) error("Bad unicode")
                                val hex = s.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> error("Unknown escape: $esc")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            error("Unterminated string")
        }

        private fun readNumber(): Number {
            val start = pos
            if (s[pos] == '-') pos++
            while (pos < s.length && s[pos] in '0'..'9') pos++
            var isFloat = false
            if (pos < s.length && s[pos] == '.') {
                isFloat = true
                pos++
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            val token = s.substring(start, pos)
            return if (isFloat) token.toDouble() else token.toLong()
        }

        private fun expectLiteral(lit: String, value: Any?): Any? {
            if (!s.startsWith(lit, pos)) error("Expected $lit")
            pos += lit.length
            return value
        }
    }
}
