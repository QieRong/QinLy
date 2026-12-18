package com.qinly.music.i18n

import java.util.Locale

/**
 * 应用语言枚举与统一解析器。
 *
 * 支持「跟随系统 + 6 种语言」并完全兼容旧版持久化值（"zh" / "en"）。
 * 每种语言均自带原语名称（nativeLabel），防止用户误切外语后找不到母语选项。
 */
enum class AppLanguage(val code: String, val nativeLabel: String) {
    System("system", "Follow system"),
    ZhHans("zh", "简体中文"),
    ZhHant("zh-TW", "繁體中文"),
    En("en", "English"),
    Ja("ja", "日本語"),
    Ko("ko", "한국어"),
    Es("es", "Español");

    companion object {
        val selectableEntries: List<AppLanguage> = entries

        /** 从偏好代码解析已保存选项；未知代码安全回退至简体中文以兼容旧默认。 */
        fun fromCode(code: String?): AppLanguage = when (code?.trim()?.lowercase(Locale.ROOT)) {
            "system", "auto" -> System
            "zh", "zh-cn", "zh-hans", "zh-sg" -> ZhHans
            "zh-tw", "zh-hk", "zh-mo", "zh-hant" -> ZhHant
            "en", "en-us", "en-gb" -> En
            "ja", "ja-jp" -> Ja
            "ko", "ko-kr" -> Ko
            "es", "es-es", "es-mx", "es-419" -> Es
            else -> ZhHans
        }

        /** 将包含 System 在内的语言选项解析为具体展示语言。 */
        fun resolve(code: String?, systemLocale: Locale = Locale.getDefault()): AppLanguage {
            val saved = fromCode(code)
            if (saved != System) return saved
            return fromLocale(systemLocale)
        }

        /** 按系统 Locale 映射到最贴近的内置语言；未覆盖语种回退至 English。 */
        fun fromLocale(locale: Locale): AppLanguage {
            val lang = locale.language.lowercase(Locale.ROOT)
            val script = locale.script.lowercase(Locale.ROOT)
            val country = locale.country.uppercase(Locale.ROOT)
            return when (lang) {
                "zh" -> if (script == "hant" || country in setOf("TW", "HK", "MO")) ZhHant else ZhHans
                "ja" -> Ja
                "ko" -> Ko
                "es" -> Es
                "en" -> En
                else -> En
            }
        }

        fun stringsFor(code: String?, systemLocale: Locale = Locale.getDefault()): AppStrings =
            when (resolve(code, systemLocale)) {
                ZhHans -> ZhStrings
                ZhHant -> ZhHantStrings
                En -> EnStrings
                Ja -> JaStrings
                Ko -> KoStrings
                Es -> EsStrings
                System -> EnStrings
            }

        /** 简体或繁体均视为中文界面（供在线歌词优先中文与协议中文切换使用）。 */
        fun isChinese(code: String?, systemLocale: Locale = Locale.getDefault()): Boolean =
            resolve(code, systemLocale) in setOf(ZhHans, ZhHant)

        /** 仅简体中文界面自动将繁体歌词转为简体，繁体中文保留原繁字。 */
        fun preferSimplifiedLyrics(code: String?, systemLocale: Locale = Locale.getDefault()): Boolean =
            resolve(code, systemLocale) == ZhHans

        /** 在设置页单行入口展示当前语言简称；选「跟随系统」时展示本地化「跟随系统」。 */
        fun displaySummary(code: String?, strings: AppStrings, systemLocale: Locale = Locale.getDefault()): String {
            val saved = fromCode(code)
            return if (saved == System) {
                "${strings.systemLanguage} · ${resolve(code, systemLocale).nativeLabel}"
            } else {
                saved.nativeLabel
            }
        }
    }
}
