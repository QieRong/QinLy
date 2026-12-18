package com.qinly.music.playback

/**
 * 在线榜单与推荐歌单标题脱敏净化器（纯 JVM 单测覆盖）：
 * 统一去除外部目录接口原始名称中的真实商业平台品牌前缀/中缀，守住全站匿名红线，
 * 同时避免误伤「云端」「酷炫」等正常中文词。
 */
internal object CollectionTitleSanitizer {
    private val musicianMap = listOf(
        Regex("(?i)酷狗音乐人") to "原创音乐人",
        Regex("(?i)腾讯音乐人") to "原创音乐人",
        Regex("(?i)网易云音乐人") to "原创音乐人",
    )

    private val brandTokens = Regex(
        "(?i)(?:网易云音乐|网易云|云音乐|酷我音乐|酷我|酷狗音乐|酷狗|QQ\\s*音乐|腾讯音乐|咪咕音乐|咪咕|5sing|千千音乐|虾米音乐|汽水音乐)",
    )

    private val edgeSeparators = Regex("""^[\s\-·•:：/|丨]+|[\s\-·•:：/|丨]+$""")
    private val repeatedSpaces = Regex("""\s{2,}""")

    fun sanitize(raw: String, isChart: Boolean): String {
        var text = raw.trim()
        if (text.isEmpty()) return fallback(isChart)
        for ((pattern, replacement) in musicianMap) {
            text = pattern.replace(text, replacement)
        }
        text = brandTokens.replace(text, "")
        text = edgeSeparators.replace(text, "")
        text = repeatedSpaces.replace(text, " ").trim()
        // 避免剥离后退化为单个“榜”或“歌单”
        return when {
            text.isEmpty() || text == "榜" || text == "榜单" || text == "音乐榜" -> fallback(isChart)
            else -> text
        }
    }

    private fun fallback(isChart: Boolean): String = if (isChart) "综合热榜" else "精选歌单"
}
