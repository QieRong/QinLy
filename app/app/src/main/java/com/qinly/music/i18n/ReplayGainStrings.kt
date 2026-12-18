package com.qinly.music.i18n

import com.qinly.music.playback.ReplayGainMode
import com.qinly.music.playback.ReplayGainResult
import com.qinly.music.playback.ReplayGainSettings
import com.qinly.music.playback.ReplayGainSource
import java.util.Locale

internal data class ReplayGainStrings(
    val title: String,
    val description: String,
    val modeSection: String,
    val modeOff: String,
    val modeTrack: String,
    val modeAlbum: String,
    val preamp: String,
    val preampReset: String,
    val preventClipping: String,
    val preventClippingHint: String,
    val currentStatusLabel: String,
    val statusOff: String,
    val statusNoTag: String,
    val statusApplied: (db: String, sourceLabel: String, clipped: Boolean) -> String,
    val summaryFor: (ReplayGainSettings) -> String,
) {
    fun modeLabel(mode: ReplayGainMode): String = when (mode) {
        ReplayGainMode.Off -> modeOff
        ReplayGainMode.Track -> modeTrack
        ReplayGainMode.Album -> modeAlbum
    }

    fun sourceLabel(source: ReplayGainSource): String = when (source) {
        ReplayGainSource.Track -> modeTrack
        ReplayGainSource.Album -> modeAlbum
        ReplayGainSource.None -> modeOff
    }

    fun liveStatus(settings: ReplayGainSettings, result: ReplayGainResult): String {
        if (settings.mode == ReplayGainMode.Off) return statusOff
        val db = result.formatDb() ?: return statusNoTag
        return statusApplied(db, sourceLabel(result.source), result.clipped)
    }
}

private fun formatPreampShort(db: Float): String {
    val sign = if (db > 0.05f) "+" else ""
    return "$sign${String.format(Locale.ROOT, "%.1f", db)} dB"
}

internal val AppStrings.replayGainUi: ReplayGainStrings
    get() = when (this) {
        ZhStrings -> ReplayGainStrings(
            title = "回放增益",
            description = "按音频标签自动均衡不同曲目响度，无标签曲目保持原音量",
            modeSection = "增益模式",
            modeOff = "关",
            modeTrack = "曲目",
            modeAlbum = "专辑",
            preamp = "预放大",
            preampReset = "归零",
            preventClipping = "防削波保护",
            preventClippingHint = "存在峰值标签时自动限制增益，避免爆音",
            currentStatusLabel = "当前曲目",
            statusOff = "未开启",
            statusNoTag = "无回放增益标签（保持原音量）",
            statusApplied = { db, src, clipped ->
                if (clipped) "$db · $src · 已限幅" else "$db · $src"
            },
            summaryFor = { cfg ->
                when (cfg.mode) {
                    ReplayGainMode.Off -> "关"
                    ReplayGainMode.Track -> if (cfg.preampDb != 0f) "曲目 · ${formatPreampShort(cfg.preampDb)}" else "曲目"
                    ReplayGainMode.Album -> if (cfg.preampDb != 0f) "专辑 · ${formatPreampShort(cfg.preampDb)}" else "专辑"
                }
            },
        )
        ZhHantStrings -> ReplayGainStrings(
            title = "回放增益",
            description = "依音訊標籤自動均衡不同曲目響度，無標籤曲目維持原音量",
            modeSection = "增益模式",
            modeOff = "關",
            modeTrack = "曲目",
            modeAlbum = "專輯",
            preamp = "預放大",
            preampReset = "歸零",
            preventClipping = "防削波保護",
            preventClippingHint = "有峰值標籤時自動限制增益，避免破音",
            currentStatusLabel = "目前曲目",
            statusOff = "未開啟",
            statusNoTag = "無回放增益標籤（維持原音量）",
            statusApplied = { db, src, clipped ->
                if (clipped) "$db · $src · 已限幅" else "$db · $src"
            },
            summaryFor = { cfg ->
                when (cfg.mode) {
                    ReplayGainMode.Off -> "關"
                    ReplayGainMode.Track -> if (cfg.preampDb != 0f) "曲目 · ${formatPreampShort(cfg.preampDb)}" else "曲目"
                    ReplayGainMode.Album -> if (cfg.preampDb != 0f) "專輯 · ${formatPreampShort(cfg.preampDb)}" else "專輯"
                }
            },
        )
        JaStrings -> ReplayGainStrings(
            title = "リプレイゲイン",
            description = "タグ情報で曲ごとの音量差を自動調整します（未設定曲は変更しません）",
            modeSection = "モード",
            modeOff = "オフ",
            modeTrack = "トラック",
            modeAlbum = "アルバム",
            preamp = "プリアンプ",
            preampReset = "リセット",
            preventClipping = "クリッピング防止",
            preventClippingHint = "ピーク値がある場合は音割れしない範囲に制限します",
            currentStatusLabel = "再生中の曲",
            statusOff = "オフ",
            statusNoTag = "タグなし（原音のまま）",
            statusApplied = { db, src, clipped ->
                if (clipped) "$db · $src · 制限中" else "$db · $src"
            },
            summaryFor = { cfg ->
                when (cfg.mode) {
                    ReplayGainMode.Off -> "オフ"
                    ReplayGainMode.Track -> if (cfg.preampDb != 0f) "トラック · ${formatPreampShort(cfg.preampDb)}" else "トラック"
                    ReplayGainMode.Album -> if (cfg.preampDb != 0f) "アルバム · ${formatPreampShort(cfg.preampDb)}" else "アルバム"
                }
            },
        )
        KoStrings -> ReplayGainStrings(
            title = "리플레이 게인",
            description = "오디오 태그로 곡 간 음량 차이를 자동 균형화합니다 (태그 없는 곡은 유지)",
            modeSection = "모드",
            modeOff = "끄기",
            modeTrack = "트랙",
            modeAlbum = "앨범",
            preamp = "프리앰프",
            preampReset = "초기화",
            preventClipping = "클리핑 방지",
            preventClippingHint = "피크 태그가 있을 때 왜곡을 막도록 게인을 제한합니다",
            currentStatusLabel = "현재 곡",
            statusOff = "꺼짐",
            statusNoTag = "리플레이 게인 태그 없음",
            statusApplied = { db, src, clipped ->
                if (clipped) "$db · $src · 제한됨" else "$db · $src"
            },
            summaryFor = { cfg ->
                when (cfg.mode) {
                    ReplayGainMode.Off -> "끄기"
                    ReplayGainMode.Track -> if (cfg.preampDb != 0f) "트랙 · ${formatPreampShort(cfg.preampDb)}" else "트랙"
                    ReplayGainMode.Album -> if (cfg.preampDb != 0f) "앨범 · ${formatPreampShort(cfg.preampDb)}" else "앨범"
                }
            },
        )
        EsStrings -> ReplayGainStrings(
            title = "ReplayGain",
            description = "Equilibra el volumen entre pistas según etiquetas; sin etiqueta no se altera",
            modeSection = "Modo",
            modeOff = "Desactivado",
            modeTrack = "Pista",
            modeAlbum = "Álbum",
            preamp = "Preamplificación",
            preampReset = "Restablecer",
            preventClipping = "Evitar distorsión",
            preventClippingHint = "Limita la ganancia con el valor pico para evitar saturación",
            currentStatusLabel = "Pista actual",
            statusOff = "Desactivado",
            statusNoTag = "Sin etiqueta ReplayGain",
            statusApplied = { db, src, clipped ->
                if (clipped) "$db · $src · limitado" else "$db · $src"
            },
            summaryFor = { cfg ->
                when (cfg.mode) {
                    ReplayGainMode.Off -> "Desactivado"
                    ReplayGainMode.Track -> if (cfg.preampDb != 0f) "Pista · ${formatPreampShort(cfg.preampDb)}" else "Pista"
                    ReplayGainMode.Album -> if (cfg.preampDb != 0f) "Álbum · ${formatPreampShort(cfg.preampDb)}" else "Álbum"
                }
            },
        )
        else -> ReplayGainStrings(
            title = "ReplayGain",
            description = "Automatically levels loudness from audio tags; untagged tracks stay unchanged",
            modeSection = "Mode",
            modeOff = "Off",
            modeTrack = "Track",
            modeAlbum = "Album",
            preamp = "Preamp",
            preampReset = "Reset",
            preventClipping = "Prevent clipping",
            preventClippingHint = "Limit positive gain using peak tag to avoid distortion",
            currentStatusLabel = "Current track",
            statusOff = "Off",
            statusNoTag = "No ReplayGain tag (unchanged)",
            statusApplied = { db, src, clipped ->
                if (clipped) "$db · $src · limited" else "$db · $src"
            },
            summaryFor = { cfg ->
                when (cfg.mode) {
                    ReplayGainMode.Off -> "Off"
                    ReplayGainMode.Track -> if (cfg.preampDb != 0f) "Track · ${formatPreampShort(cfg.preampDb)}" else "Track"
                    ReplayGainMode.Album -> if (cfg.preampDb != 0f) "Album · ${formatPreampShort(cfg.preampDb)}" else "Album"
                }
            },
        )
    }
