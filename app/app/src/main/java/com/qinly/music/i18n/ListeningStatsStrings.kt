package com.qinly.music.i18n

import java.util.Locale

/** 本机听歌回顾与工具分组六语种文案（零商业平台名，全量本机离线统计说明）。 */
internal data class ListeningStatsStrings(
    val toolsSection: String,
    val reviewTitle: String,
    val reviewSubtitle: String,
    val rangeMonth: String,
    val range90Days: String,
    val rangeAll: String,
    val totalPlaysLabel: String,
    val totalTimeLabel: String,
    val uniqueSummary: (tracks: Int, artists: Int) -> String,
    val formatDuration: (totalMinutes: Long) -> String,
    val playsCount: (Int) -> String,
    val activeHoursTitle: String,
    val peakHourSummary: (Int) -> String,
    val topTracksTitle: String,
    val topArtistsTitle: String,
    val artistDetail: (tracks: Int, durationLabel: String) -> String,
    val privacyFooter: String,
    val emptyTitle: String,
    val emptyHint: String,
    val clearAction: String,
    val clearConfirmTitle: String,
    val clearConfirmBody: String,
    val clearDone: String,
    val clearFailed: String,
    val backupStatsCount: (Int) -> String,
)

internal val AppStrings.listeningStats: ListeningStatsStrings
    get() = when (this) {
        ZhStrings -> ListeningStatsStrings(
            toolsSection = "工具",
            reviewTitle = "听歌回顾",
            reviewSubtitle = "本机离线统计 · 单曲实听满 30 秒计入",
            rangeMonth = "本月",
            range90Days = "近 90 天",
            rangeAll = "累计",
            totalPlaysLabel = "有效播放",
            totalTimeLabel = "听歌时长",
            uniqueSummary = { tracks, artists -> "涵盖 $tracks 首曲目 · $artists 位歌手" },
            formatDuration = { mins -> formatDurationZh(mins, traditional = false) },
            playsCount = { n -> "$n 次" },
            activeHoursTitle = "活跃时段",
            peakHourSummary = { h -> "高峰时段 ${formatHourWindow(h)}" },
            topTracksTitle = "常听曲目",
            topArtistsTitle = "常听歌手",
            artistDetail = { tracks, duration -> "$tracks 首 · $duration" },
            privacyFooter = "所有听歌统计仅保留在本机，不上传云端，并会随数据备份一同保存。",
            emptyTitle = "暂无听歌记录",
            emptyHint = "连续收听单曲满 30 秒会自动计入回顾，本机离线统计可随时清除。",
            clearAction = "清除统计",
            clearConfirmTitle = "清除全部听歌统计",
            clearConfirmBody = "将永久清空本机记录的听歌次数、时长与活跃时段，不影响本地音乐、歌单与收藏。",
            clearDone = "已清除听歌统计",
            clearFailed = "清除失败，请重试",
            backupStatsCount = { n -> "听歌记录：$n 条" },
        )
        ZhHantStrings -> ListeningStatsStrings(
            toolsSection = "工具",
            reviewTitle = "聽歌回顧",
            reviewSubtitle = "本機離線統計 · 單曲實聽滿 30 秒計入",
            rangeMonth = "本月",
            range90Days = "近 90 天",
            rangeAll = "累計",
            totalPlaysLabel = "有效播放",
            totalTimeLabel = "聽歌時長",
            uniqueSummary = { tracks, artists -> "涵蓋 $tracks 首曲目 · $artists 位歌手" },
            formatDuration = { mins -> formatDurationZh(mins, traditional = true) },
            playsCount = { n -> "$n 次" },
            activeHoursTitle = "活躍時段",
            peakHourSummary = { h -> "高峰時段 ${formatHourWindow(h)}" },
            topTracksTitle = "常聽曲目",
            topArtistsTitle = "常聽歌手",
            artistDetail = { tracks, duration -> "$tracks 首 · $duration" },
            privacyFooter = "所有聽歌統計僅保留在本機，不上傳雲端，並會隨資料備份一同儲存。",
            emptyTitle = "暫無聽歌紀錄",
            emptyHint = "連續收聽單曲滿 30 秒會自動計入回顧，本機離線統計可隨時清除。",
            clearAction = "清除統計",
            clearConfirmTitle = "清除全部聽歌統計",
            clearConfirmBody = "將永久清空本機記錄的聽歌次數、時長與活躍時段，不影響本機音樂、歌單與收藏。",
            clearDone = "已清除聽歌統計",
            clearFailed = "清除失敗，請重試",
            backupStatsCount = { n -> "聽歌紀錄：$n 筆" },
        )
        JaStrings -> ListeningStatsStrings(
            toolsSection = "ツール",
            reviewTitle = "再生の振り返り",
            reviewSubtitle = "端末内オフライン集計・30秒以上の再生を記録",
            rangeMonth = "今月",
            range90Days = "過去90日",
            rangeAll = "全期間",
            totalPlaysLabel = "有効再生",
            totalTimeLabel = "再生時間",
            uniqueSummary = { tracks, artists -> "${tracks}曲・${artists}組のアーティスト" },
            formatDuration = ::formatDurationJa,
            playsCount = { n -> "${n}回" },
            activeHoursTitle = "よく聴く時間帯",
            peakHourSummary = { h -> "ピーク ${formatHourWindow(h)}" },
            topTracksTitle = "よく聴く曲",
            topArtistsTitle = "よく聴くアーティスト",
            artistDetail = { tracks, duration -> "${tracks}曲・$duration" },
            privacyFooter = "すべての再生統計はこの端末内のみに保存され、クラウドには送信されません。バックアップにも含まれます。",
            emptyTitle = "再生履歴はまだありません",
            emptyHint = "1曲を30秒以上再生すると自動で記録されます。統計はいつでも消去できます。",
            clearAction = "統計を消去",
            clearConfirmTitle = "再生統計をすべて消去",
            clearConfirmBody = "端末に記録された再生回数・時間・時間帯データを完全に消去します。ローカル曲、プレイリスト、お気に入りには影響しません。",
            clearDone = "再生統計を消去しました",
            clearFailed = "消去できませんでした",
            backupStatsCount = { n -> "再生記録：${n}件" },
        )
        KoStrings -> ListeningStatsStrings(
            toolsSection = "도구",
            reviewTitle = "청취 돌아보기",
            reviewSubtitle = "기기 내 오프라인 집계 · 30초 이상 재생 시 기록",
            rangeMonth = "이번 달",
            range90Days = "최근 90일",
            rangeAll = "전체 기간",
            totalPlaysLabel = "유효 재생",
            totalTimeLabel = "청취 시간",
            uniqueSummary = { tracks, artists -> "${tracks}곡 · 아티스트 ${artists}명" },
            formatDuration = ::formatDurationKo,
            playsCount = { n -> "${n}회" },
            activeHoursTitle = "주로 듣는 시간대",
            peakHourSummary = { h -> "가장 활발한 시간 ${formatHourWindow(h)}" },
            topTracksTitle = "자주 들은 곡",
            topArtistsTitle = "자주 들은 아티스트",
            artistDetail = { tracks, duration -> "${tracks}곡 · $duration" },
            privacyFooter = "모든 청취 통계는 이 기기에만 저장되며 외부로 전송되지 않습니다. 데이터 백업에도 함께 포함됩니다.",
            emptyTitle = "청취 기록이 없습니다",
            emptyHint = "한 곡을 30초 이상 들으면 자동으로 기록됩니다. 통계는 언제든 지울 수 있습니다.",
            clearAction = "통계 지우기",
            clearConfirmTitle = "모든 청취 통계 지우기",
            clearConfirmBody = "기기에 저장된 재생 횟수, 청취 시간, 시간대 분포가 영구 삭제됩니다. 로컬 음악, 플레이리스트, 즐겨찾기는 유지됩니다.",
            clearDone = "청취 통계를 지웠습니다",
            clearFailed = "지우지 못했습니다. 다시 시도해 주세요",
            backupStatsCount = { n -> "청취 기록: ${n}건" },
        )
        EsStrings -> ListeningStatsStrings(
            toolsSection = "Herramientas",
            reviewTitle = "Resumen de escucha",
            reviewSubtitle = "Solo en el dispositivo · cuenta reproducciones ≥ 30 s",
            rangeMonth = "Este mes",
            range90Days = "Últimos 90 días",
            rangeAll = "Total",
            totalPlaysLabel = "Reproducciones",
            totalTimeLabel = "Tiempo escuchado",
            uniqueSummary = { tracks, artists -> "$tracks canciones · $artists artistas" },
            formatDuration = ::formatDurationEs,
            playsCount = { n -> if (n == 1) "1 vez" else "$n veces" },
            activeHoursTitle = "Horas activas",
            peakHourSummary = { h -> "Hora pico ${formatHourWindow(h)}" },
            topTracksTitle = "Canciones más escuchadas",
            topArtistsTitle = "Artistas más escuchados",
            artistDetail = { tracks, duration -> "$tracks canciones · $duration" },
            privacyFooter = "Todas las estadísticas permanecen solo en este dispositivo, sin subirse a la nube, y se incluyen en tus copias de seguridad.",
            emptyTitle = "Sin historial de escucha",
            emptyHint = "Escucha una canción al menos 30 segundos para registrarla automáticamente. Puedes borrar los datos cuando quieras.",
            clearAction = "Borrar estadísticas",
            clearConfirmTitle = "Borrar todas las estadísticas",
            clearConfirmBody = "Se eliminarán permanentemente los conteos, tiempos y horarios registrados en este dispositivo. Tu música local, listas y favoritos no se verán afectados.",
            clearDone = "Estadísticas borradas",
            clearFailed = "No se pudieron borrar",
            backupStatsCount = { n -> "Registros de escucha: $n" },
        )
        else -> ListeningStatsStrings(
            toolsSection = "Tools",
            reviewTitle = "Listening Review",
            reviewSubtitle = "On-device only · counts plays ≥ 30s",
            rangeMonth = "This month",
            range90Days = "Last 90 days",
            rangeAll = "All time",
            totalPlaysLabel = "Valid plays",
            totalTimeLabel = "Listening time",
            uniqueSummary = { tracks, artists -> "$tracks tracks · $artists artists" },
            formatDuration = ::formatDurationEn,
            playsCount = { n -> if (n == 1) "1 play" else "$n plays" },
            activeHoursTitle = "Active hours",
            peakHourSummary = { h -> "Peak ${formatHourWindow(h)}" },
            topTracksTitle = "Most played tracks",
            topArtistsTitle = "Most played artists",
            artistDetail = { tracks, duration -> "$tracks tracks · $duration" },
            privacyFooter = "All listening stats stay strictly on this device, never leave your phone, and are included in your local backups.",
            emptyTitle = "No listening stats yet",
            emptyHint = "Listen to a track for at least 30 seconds to log it automatically. You can clear stats anytime.",
            clearAction = "Clear stats",
            clearConfirmTitle = "Clear all listening stats",
            clearConfirmBody = "Permanently clears recorded play counts, listening duration, and hourly activity on this device. Your local library, playlists, and favorites stay untouched.",
            clearDone = "Listening stats cleared",
            clearFailed = "Couldn't clear stats",
            backupStatsCount = { n -> "Listening records: $n" },
        )
    }

private fun formatHourWindow(hour: Int): String {
    val start = hour.coerceIn(0, 23)
    val end = (start + 1) % 24
    return String.format(Locale.ROOT, "%02d:00–%02d:00", start, end)
}

private fun formatDurationZh(totalMinutes: Long, traditional: Boolean): String {
    val safe = totalMinutes.coerceAtLeast(0L)
    val h = safe / 60L
    val m = safe % 60L
    val hUnit = if (traditional) "小時" else "小时"
    val mUnit = if (traditional) "分鐘" else "分钟"
    return when {
        h == 0L -> "$m $mUnit"
        m == 0L -> "$h $hUnit"
        else -> "$h $hUnit $m $mUnit"
    }
}

private fun formatDurationEn(totalMinutes: Long): String {
    val safe = totalMinutes.coerceAtLeast(0L)
    val h = safe / 60L
    val m = safe % 60L
    return when {
        h == 0L -> "$m min"
        m == 0L -> "${h}h"
        else -> "${h}h ${m}m"
    }
}

private fun formatDurationJa(totalMinutes: Long): String {
    val safe = totalMinutes.coerceAtLeast(0L)
    val h = safe / 60L
    val m = safe % 60L
    return when {
        h == 0L -> "${m}分"
        m == 0L -> "${h}時間"
        else -> "${h}時間${m}分"
    }
}

private fun formatDurationKo(totalMinutes: Long): String {
    val safe = totalMinutes.coerceAtLeast(0L)
    val h = safe / 60L
    val m = safe % 60L
    return when {
        h == 0L -> "${m}분"
        m == 0L -> "${h}시간"
        else -> "${h}시간 ${m}분"
    }
}

private fun formatDurationEs(totalMinutes: Long): String {
    val safe = totalMinutes.coerceAtLeast(0L)
    val h = safe / 60L
    val m = safe % 60L
    return when {
        h == 0L -> "$m min"
        m == 0L -> "${h} h"
        else -> "${h} h ${m} min"
    }
}
