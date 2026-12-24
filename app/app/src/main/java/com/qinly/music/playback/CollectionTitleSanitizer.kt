package com.qinly.music.playback

/** 榜单与推荐歌单标题净化器：清理冗余前后分隔符与多余空白，为空时回退通用兜底标题。 */
internal object CollectionTitleSanitizer {
    private val edgeSeparators = Regex("""^[\s\-·•:：/|丨]+|[\s\-·•:：/|丨]+$""")
    private val repeatedSpaces = Regex("""\s{2,}""")

    fun sanitize(raw: String, isChart: Boolean): String {
        var text = raw.trim()
        if (text.isEmpty()) return fallback(isChart)
        text = edgeSeparators.replace(text, "")
        text = repeatedSpaces.replace(text, " ").trim()
        return when {
            text.isEmpty() || text == "榜" || text == "榜单" || text == "音乐榜" -> fallback(isChart)
            else -> text
        }
    }

    private fun fallback(isChart: Boolean): String = if (isChart) "综合热榜" else "精选歌单"
}
