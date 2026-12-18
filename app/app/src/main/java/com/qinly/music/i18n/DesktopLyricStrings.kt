package com.qinly.music.i18n

import com.qinly.music.playback.DesktopLyricColor

internal data class DesktopLyricStrings(
    val styleSection: String,
    val previewSample: String,
    val colorLabel: (DesktopLyricColor) -> String,
    val systemCheckSection: String,
    val notificationPerm: String,
    val notificationPermHint: String,
    val overlayPerm: String,
    val batteryPerm: String,
    val batteryPermHint: String,
    val statusReady: String,
    val statusFix: String,
)

internal val AppStrings.desktopLyricUi: DesktopLyricStrings
    get() = when (this) {
        ZhStrings -> DesktopLyricStrings(
            styleSection = "桌面歌词颜色",
            previewSample = "青律 · 此刻旋律正轻柔流淌",
            colorLabel = {
                when (it) {
                    DesktopLyricColor.Purple -> "流光紫"
                    DesktopLyricColor.White -> "纯净白"
                    DesktopLyricColor.Mint -> "青律绿"
                    DesktopLyricColor.Amber -> "暖琥珀"
                    DesktopLyricColor.Sky -> "晴空蓝"
                }
            },
            systemCheckSection = "锁屏、灵动岛与后台权限自检",
            notificationPerm = "通知权限（锁屏 / 灵动岛）",
            notificationPermHint = "关闭通知权限会隐藏锁屏卡片与原子岛/超级岛",
            overlayPerm = "悬浮窗权限（桌面歌词）",
            batteryPerm = "允许后台运行（防杀后台）",
            batteryPermHint = "避免切后台后桌面歌词停滞或媒体卡片消失",
            statusReady = "已就绪",
            statusFix = "去开启",
        )
        ZhHantStrings -> DesktopLyricStrings(
            styleSection = "桌面歌詞顏色",
            previewSample = "青律 · 此刻旋律正輕柔流淌",
            colorLabel = {
                when (it) {
                    DesktopLyricColor.Purple -> "流光紫"
                    DesktopLyricColor.White -> "純淨白"
                    DesktopLyricColor.Mint -> "青律綠"
                    DesktopLyricColor.Amber -> "暖琥珀"
                    DesktopLyricColor.Sky -> "晴空藍"
                }
            },
            systemCheckSection = "鎖屏、靈動島與背景權限自檢",
            notificationPerm = "通知權限（鎖屏 / 靈動島）",
            notificationPermHint = "關閉通知會隱藏鎖屏卡片與即時活動膠囊",
            overlayPerm = "懸浮窗權限（桌面歌詞）",
            batteryPerm = "允許背景執行（防殺背景）",
            batteryPermHint = "避免切換背景後桌面歌詞停滯或媒體卡片消失",
            statusReady = "已就緒",
            statusFix = "去開啟",
        )
        JaStrings -> DesktopLyricStrings(
            styleSection = "デスクトップ歌詞の色",
            previewSample = "Qinly · 流れるメロディとともに",
            colorLabel = {
                when (it) {
                    DesktopLyricColor.Purple -> "パープル"
                    DesktopLyricColor.White -> "ホワイト"
                    DesktopLyricColor.Mint -> "ミント"
                    DesktopLyricColor.Amber -> "アンバー"
                    DesktopLyricColor.Sky -> "スカイ"
                }
            },
            systemCheckSection = "ロック画面・バックグラウンド権限チェック",
            notificationPerm = "通知権限（ロック画面・メディア島）",
            notificationPermHint = "無効だとロック画面やステータスバー表示が隠れます",
            overlayPerm = "重ねて表示（デスクトップ歌詞）",
            batteryPerm = "バックグラウンド制限を解除",
            batteryPermHint = "最小化後に歌詞更新や再生が止まるのを防ぎます",
            statusReady = "有効",
            statusFix = "設定",
        )
        KoStrings -> DesktopLyricStrings(
            styleSection = "데스크톱 가사 색상",
            previewSample = "Qinly · 흐르는 멜로디와 함께",
            colorLabel = {
                when (it) {
                    DesktopLyricColor.Purple -> "퍼플"
                    DesktopLyricColor.White -> "화이트"
                    DesktopLyricColor.Mint -> "민트"
                    DesktopLyricColor.Amber -> "앰버"
                    DesktopLyricColor.Sky -> "스카이"
                }
            },
            systemCheckSection = "잠금화면·실시간 알림 및 백그라운드 점검",
            notificationPerm = "알림 권한 (잠금화면 / 다이나믹 바)",
            notificationPermHint = "꺼져 있으면 잠금화면 카드와 실시간 표시가 숨겨집니다",
            overlayPerm = "다른 앱 위에 표시 (데스크톱 가사)",
            batteryPerm = "배터리 최적화 제외",
            batteryPermHint = "백그라운드에서 가사 동기화가 멈추는 것을 방지합니다",
            statusReady = "준비됨",
            statusFix = "설정",
        )
        EsStrings -> DesktopLyricStrings(
            styleSection = "Color de letras flotantes",
            previewSample = "Qinly · La melodía fluye contigo",
            colorLabel = {
                when (it) {
                    DesktopLyricColor.Purple -> "Púrpura"
                    DesktopLyricColor.White -> "Blanco"
                    DesktopLyricColor.Mint -> "Menta"
                    DesktopLyricColor.Amber -> "Ámbar"
                    DesktopLyricColor.Sky -> "Cielo"
                }
            },
            systemCheckSection = "Comprobación de bloqueo y segundo plano",
            notificationPerm = "Notificaciones (bloqueo / isla)",
            notificationPermHint = "Sin este permiso se ocultan la tarjeta de bloqueo y la isla",
            overlayPerm = "Mostrar sobre otras apps",
            batteryPerm = "Ejecución en segundo plano",
            batteryPermHint = "Evita que el sistema detenga las letras al minimizar",
            statusReady = "Activo",
            statusFix = "Activar",
        )
        else -> DesktopLyricStrings(
            styleSection = "Desktop lyrics color",
            previewSample = "Qinly · Lyrics stay clear everywhere",
            colorLabel = {
                when (it) {
                    DesktopLyricColor.Purple -> "Purple"
                    DesktopLyricColor.White -> "White"
                    DesktopLyricColor.Mint -> "Mint"
                    DesktopLyricColor.Amber -> "Amber"
                    DesktopLyricColor.Sky -> "Sky"
                }
            },
            systemCheckSection = "Lock screen, live island & background check",
            notificationPerm = "Notifications (lock screen / island)",
            notificationPermHint = "Required for lock-screen media card and live island",
            overlayPerm = "Display over other apps",
            batteryPerm = "Unrestricted background activity",
            batteryPermHint = "Prevents ROM battery savers from stopping lyrics",
            statusReady = "Ready",
            statusFix = "Enable",
        )
    }
