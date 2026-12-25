package com.qinly.music.i18n

import com.qinly.music.data.LxSourceEntry
import com.qinly.music.data.PresetResolver
import com.qinly.music.data.ResolverResult

internal data class ResolverStrings(
    val changed: String,
    val invalid: String,
)

internal val AppStrings.resolvers: ResolverStrings
    get() = when (this) {
        ZhStrings -> ResolverStrings("脚本内容已变更，未通过校验", "解析源初始化失败，请重试或切换音源")
        ZhHantStrings -> ResolverStrings("腳本內容已變更，未通過驗證", "解析來源初始化失敗，請重試或切換來源")
        JaStrings -> ResolverStrings("スクリプトが変更され、検証に失敗しました", "初期化できません。再試行するか別のソースを選択してください")
        KoStrings -> ResolverStrings("스크립트가 변경되어 검증에 실패했습니다", "초기화에 실패했습니다. 다시 시도하거나 다른 소스를 선택하세요")
        EsStrings -> ResolverStrings("El script ha cambiado y no pasó la verificación", "No se pudo iniciar. Reintenta o elige otra fuente")
        else -> ResolverStrings("Script changed and failed verification", "Couldn’t initialize. Retry or choose another source")
    }

internal fun AppStrings.resolverName(entry: LxSourceEntry): String = entry.name

internal fun AppStrings.resolverError(result: ResolverResult): String? = when (result) {
    ResolverResult.Offline -> wbUi.offlineModeBlocked
    ResolverResult.Changed -> resolvers.changed
    ResolverResult.Unavailable -> musicSourceLinkUnavailable
    ResolverResult.Invalid -> resolvers.invalid
    ResolverResult.QuotaFull -> musicSourcesFull
    ResolverResult.Ready, ResolverResult.Busy -> null
}
