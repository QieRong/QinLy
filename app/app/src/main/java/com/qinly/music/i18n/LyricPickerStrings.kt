package com.qinly.music.i18n

internal data class LyricPickerStrings(
    val inUse: String,
    val sourceA: String,
    val results: (Int) -> String,
)

internal val AppStrings.lyricPicker: LyricPickerStrings
    get() = when (this) {
        ZhStrings -> LyricPickerStrings("使用中", "词库 A") { "找到 $it 份歌词" }
        ZhHantStrings -> LyricPickerStrings("使用中", "詞庫 A") { "找到 $it 份歌詞" }
        JaStrings -> LyricPickerStrings("使用中", "歌詞ソース A") { "歌詞が ${it} 件見つかりました" }
        KoStrings -> LyricPickerStrings("사용 중", "가사 A") { "가사 ${it}개를 찾았습니다" }
        EsStrings -> LyricPickerStrings("En uso", "Fuente A") { if (it == 1) "1 letra encontrada" else "$it letras encontradas" }
        else -> LyricPickerStrings("In use", "Lyrics A") { if (it == 1) "1 match" else "$it matches" }
    }
