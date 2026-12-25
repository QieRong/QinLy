package com.qinly.music.i18n

import com.qinly.music.playback.Downloader

/** 下载中心、跨源下载弹窗、测试连接与细化错误文案（6 语种完整同步，零真实商业平台名）。 */
internal data class DownloadCenterStrings(
    val downloadManager: String,
    val noDownloadTasks: String,
    val noDownloadTasksHint: String,
    val activeSection: String,
    val pausedSection: String,
    val failedSection: String,
    val completedSection: String,
    val pauseDownload: String,
    val resumeDownload: String,
    val resumeAll: String,
    val retryAll: String,
    val clearCompleted: String,
    val removeRecord: String,
    val currentSourceTag: String,
    val chooseDownloadSource: String,
    val chooseQuality: String,
    val qualityLossless: String,
    val matchingInSource: String,
    val noMatchInSource: String,
    val switchAnotherSource: String,
    val downloadOnlineTracks: String,
    val testConnection: String,
    val testingConnection: String,
    val testSuccess: (Long) -> String,
    val testSearchSuccess: (Int, Long) -> String,
    val testLxResult: (Int, Int, Long) -> String,
    val testFailed: (String) -> String,
    val parsedScriptsSection: String,
    val catalogChannelsSection: String,
    val unlockedByScriptHint: String,
    val activeCountSummary: (Int) -> String,
    val batchDownload: String,
    val selectAll: String,
    val deselectAll: String,
    val selectedCount: (Int) -> String,
    val downloadCount: (Int) -> String,
    val cancelAll: String,
    val viewDownloads: String,
    val autoSourceOption: String,
    val batchAutoSourceHint: String,
    val batchForceSourceHint: String,
    val removeRecordTitle: String,
    val removeRecordOnlyHint: String,
    val alsoDeleteLocalFile: String,
    val clearCompletedTitle: String,
    val clearCompletedConfirmBody: String,
    val recordRemoved: String,
    val recordNotRemoved: String,
    val recordAndFileDeleted: String,
    val localFileDeletedOnly: String,
    val fileDeleteCancelledKept: String,
    val completedCleared: String,
    val noCompletedToClear: String,
    val errorLabel: (String?) -> String,
)

internal val AppStrings.downloadCenter: DownloadCenterStrings
    get() = when (this) {
        ZhStrings -> DownloadCenterStrings(
            downloadManager = "下载管理",
            noDownloadTasks = "暂无下载任务",
            noDownloadTasksHint = "在搜索、榜单、歌单或播放页点击下载图标即可离线保存到本地音乐库",
            activeSection = "进行中",
            pausedSection = "已暂停",
            failedSection = "待重试",
            completedSection = "已完成",
            pauseDownload = "暂停下载",
            resumeDownload = "继续下载",
            resumeAll = "全部继续",
            retryAll = "全部重试",
            clearCompleted = "清空已完成",
            removeRecord = "移除记录",
            currentSourceTag = "当前",
            chooseDownloadSource = "选择下载音源",
            chooseQuality = "选择音质",
            qualityLossless = "无损品质",
            matchingInSource = "正在该音源匹配同一录音…",
            noMatchInSource = "该音源未找到匹配的原版录音，请切换其他音源",
            switchAnotherSource = "可切换到上方其他已启用音源尝试",
            downloadOnlineTracks = "下载在线曲目",
            testConnection = "测试连接",
            testingConnection = "正在测试连接…",
            testSuccess = { ms -> "接口可达 · ${ms}ms（未验证播放）" },
            testSearchSuccess = { parsed, ms -> "可搜索 · 解析 $parsed 首 · ${ms}ms（未验证播放）" },
            testLxResult = { ok, total, ms ->
                if (ok > 0) "已解析：$ok/$total 个通道出链 · ${ms}ms（未验证播放）"
                else "解析失效：0/$total 个通道出链（后端可能已下线）"
            },
            testFailed = { reason -> "连接失败 · $reason" },
            parsedScriptsSection = "外部音源",
            catalogChannelsSection = "默认音源",
            unlockedByScriptHint = "由当前外部音源扩展，可自由开关",
            activeCountSummary = { n -> "进行中 $n 项" },
            batchDownload = "批量下载",
            selectAll = "全选",
            deselectAll = "取消全选",
            selectedCount = { n -> "已选 $n 首" },
            downloadCount = { n -> "下载 ($n)" },
            cancelAll = "全部取消",
            viewDownloads = "查看下载",
            autoSourceOption = "自动（原来源优先）",
            batchAutoSourceHint = "优先按各曲原来源下载，不可用时自动跨已启用音源补齐",
            batchForceSourceHint = "所有选中曲目将按同录音校验匹配到该音源下载",
            removeRecordTitle = "移除下载记录",
            removeRecordOnlyHint = "默认仅移除这条记录，不会删除手机里的音频文件。",
            alsoDeleteLocalFile = "同时删除手机里的音频文件",
            clearCompletedTitle = "清空已完成记录",
            clearCompletedConfirmBody = "仅清除全部已完成下载记录，不会删除手机里已保存的音频文件。",
            recordRemoved = "已移除下载记录",
            recordNotRemoved = "记录未移除，请检查任务状态",
            recordAndFileDeleted = "已移除记录并删除本地文件",
            localFileDeletedOnly = "本地文件已删除，记录未移除",
            fileDeleteCancelledKept = "已取消删除，记录与文件已保留",
            completedCleared = "已清空已完成记录",
            noCompletedToClear = "暂无可清空的已完成记录",
            errorLabel = { code -> zhErrorLabel(code) },
        )
        ZhHantStrings -> DownloadCenterStrings(
            downloadManager = "下載管理",
            noDownloadTasks = "暫無下載任務",
            noDownloadTasksHint = "在搜尋、榜單、歌單或播放頁點擊下載圖示即可離線儲存到本機音樂庫",
            activeSection = "進行中",
            pausedSection = "已暫停",
            failedSection = "待重試",
            completedSection = "已完成",
            pauseDownload = "暫停下載",
            resumeDownload = "繼續下載",
            resumeAll = "全部繼續",
            retryAll = "全部重試",
            clearCompleted = "清空已完成",
            removeRecord = "移除紀錄",
            currentSourceTag = "目前",
            chooseDownloadSource = "選擇下載音源",
            chooseQuality = "選擇音質",
            qualityLossless = "無損品質",
            matchingInSource = "正在該音源比對同一錄音…",
            noMatchInSource = "該音源未找到相符的原版錄音，請切換其他音源",
            switchAnotherSource = "可切換至上方其他已啟用音源嘗試",
            downloadOnlineTracks = "下載線上曲目",
            testConnection = "測試連線",
            testingConnection = "正在測試連線…",
            testSuccess = { ms -> "介面可達 · ${ms}ms（未驗證播放）" },
            testSearchSuccess = { parsed, ms -> "可搜尋 · 解析 $parsed 首 · ${ms}ms（未驗證播放）" },
            testLxResult = { ok, total, ms ->
                if (ok > 0) "已解析：$ok/$total 個通道出鏈 · ${ms}ms（未驗證播放）"
                else "解析失效：0/$total 個通道出鏈（服務可能已下線）"
            },
            testFailed = { reason -> "連線失敗 · $reason" },
            parsedScriptsSection = "外部音源",
            catalogChannelsSection = "預設音源",
            unlockedByScriptHint = "由目前外部音源擴充，可自由開關",
            activeCountSummary = { n -> "進行中 $n 項" },
            batchDownload = "批次下載",
            selectAll = "全選",
            deselectAll = "取消全選",
            selectedCount = { n -> "已選 $n 首" },
            downloadCount = { n -> "下載 ($n)" },
            cancelAll = "全部取消",
            viewDownloads = "查看下載",
            autoSourceOption = "自動（原來源優先）",
            batchAutoSourceHint = "優先依各曲原來源下載，無法取得時自動跨已啟用音源補齊",
            batchForceSourceHint = "所選曲目將依同一錄音驗證配對至該音源下載",
            removeRecordTitle = "移除下載紀錄",
            removeRecordOnlyHint = "預設僅移除此紀錄，不會刪除手機裡的音訊檔案。",
            alsoDeleteLocalFile = "同時刪除手機裡的音訊檔案",
            clearCompletedTitle = "清空已完成紀錄",
            clearCompletedConfirmBody = "僅清除全部已完成下載紀錄，不會刪除手機裡已儲存的音訊檔案。",
            recordRemoved = "已移除下載紀錄",
            recordNotRemoved = "紀錄未移除，請檢查任務狀態",
            recordAndFileDeleted = "已移除紀錄並刪除本機檔案",
            localFileDeletedOnly = "本機檔案已刪除，紀錄未移除",
            fileDeleteCancelledKept = "已取消刪除，紀錄與檔案已保留",
            completedCleared = "已清空已完成紀錄",
            noCompletedToClear = "暫無可清空的已完成紀錄",
            errorLabel = { code -> zhHantErrorLabel(code) },
        )
        JaStrings -> DownloadCenterStrings(
            downloadManager = "ダウンロード管理",
            noDownloadTasks = "ダウンロード履歴はありません",
            noDownloadTasksHint = "検索・ランキング・プレイリスト・再生画面のダウンロードアイコンから保存できます",
            activeSection = "進行中",
            pausedSection = "一時停止中",
            failedSection = "再試行待ち",
            completedSection = "完了",
            pauseDownload = "一時停止",
            resumeDownload = "再開",
            resumeAll = "すべて再開",
            retryAll = "すべて再試行",
            clearCompleted = "完了を削除",
            removeRecord = "履歴を削除",
            currentSourceTag = "現在",
            chooseDownloadSource = "ダウンロード元を選択",
            chooseQuality = "音質を選択",
            qualityLossless = "ロスレス",
            matchingInSource = "同一トラックを照合中…",
            noMatchInSource = "この音源では一致するトラックが見つかりませんでした",
            switchAnotherSource = "上の別の音源に切り替えてお試しください",
            downloadOnlineTracks = "オンライン曲をダウンロード",
            testConnection = "接続テスト",
            testingConnection = "接続を確認中…",
            testSuccess = { ms -> "到達可能 · ${ms}ms（再生未確認）" },
            testSearchSuccess = { parsed, ms -> "検索可 · ${parsed}件解析 · ${ms}ms（再生未確認）" },
            testLxResult = { ok, total, ms ->
                if (ok > 0) "解析成功：$ok/$total チャンネル · ${ms}ms（再生未確認）"
                else "解析不可：0/$total チャンネル利用可能"
            },
            testFailed = { reason -> "接続失敗 · $reason" },
            parsedScriptsSection = "外部ソース",
            catalogChannelsSection = "既定ソース",
            unlockedByScriptHint = "有効な外部ソースにより追加（切替可）",
            activeCountSummary = { n -> "進行中 $n 件" },
            batchDownload = "一括ダウンロード",
            selectAll = "すべて選択",
            deselectAll = "選択解除",
            selectedCount = { n -> "${n}曲を選択中" },
            downloadCount = { n -> "ダウンロード ($n)" },
            cancelAll = "すべてキャンセル",
            viewDownloads = "管理を見る",
            autoSourceOption = "自動（元の音源優先）",
            batchAutoSourceHint = "元の音源を優先し、不可時は有効な他音源で自動補完します",
            batchForceSourceHint = "選択した曲を同一録音照合で指定音源から取得します",
            removeRecordTitle = "ダウンロード履歴を削除",
            removeRecordOnlyHint = "既定では履歴のみを削除し、端末内の音声ファイルは残ります。",
            alsoDeleteLocalFile = "端末内の音声ファイルも削除する",
            clearCompletedTitle = "完了履歴をすべて削除",
            clearCompletedConfirmBody = "完了済みの履歴のみを消去します。保存済みの音声ファイルは削除されません。",
            recordRemoved = "履歴を削除しました",
            recordNotRemoved = "履歴を削除できませんでした。ダウンロード状況を確認してください",
            recordAndFileDeleted = "履歴とローカルファイルを削除しました",
            localFileDeletedOnly = "ファイルは削除されましたが、履歴は削除できませんでした",
            fileDeleteCancelledKept = "削除をキャンセルしました。履歴とファイルは保持されます",
            completedCleared = "完了履歴を消去しました",
            noCompletedToClear = "消去できる完了履歴はありません",
            errorLabel = { code -> jaErrorLabel(code) },
        )
        KoStrings -> DownloadCenterStrings(
            downloadManager = "다운로드 관리",
            noDownloadTasks = "다운로드 작업이 없습니다",
            noDownloadTasksHint = "검색, 차트, 재생목록 또는 플레이어에서 다운로드 아이콘을 눌러 저장하세요",
            activeSection = "진행 중",
            pausedSection = "일시정지됨",
            failedSection = "재시도 필요",
            completedSection = "완료됨",
            pauseDownload = "일시정지",
            resumeDownload = "이어받기",
            resumeAll = "모두 이어받기",
            retryAll = "모두 재시도",
            clearCompleted = "완료 항목 지우기",
            removeRecord = "기록 삭제",
            currentSourceTag = "현재",
            chooseDownloadSource = "다운로드 소스 선택",
            chooseQuality = "음질 선택",
            qualityLossless = "무손실",
            matchingInSource = "해당 소스에서 동일 트랙 찾는 중…",
            noMatchInSource = "해당 소스에서 일치하는 트랙을 찾지 못했습니다",
            switchAnotherSource = "상단의 다른 활성 소스로 전환해 보세요",
            downloadOnlineTracks = "온라인 곡 다운로드",
            testConnection = "연결 테스트",
            testingConnection = "연결 확인 중…",
            testSuccess = { ms -> "연결됨 · ${ms}ms (재생 미확인)" },
            testSearchSuccess = { parsed, ms -> "검색 가능 · ${parsed}곡 파싱 · ${ms}ms (재생 미확인)" },
            testLxResult = { ok, total, ms ->
                if (ok > 0) "링크 확인: $ok/$total 채널 · ${ms}ms (재생 미확인)"
                else "연결 실패: 0/$total 채널 사용 가능"
            },
            testFailed = { reason -> "연결 실패 · $reason" },
            parsedScriptsSection = "외부 음원",
            catalogChannelsSection = "기본 음원",
            unlockedByScriptHint = "활성 외부 음원으로 확장됨",
            activeCountSummary = { n -> "진행 중 ${n}개" },
            batchDownload = "일괄 다운로드",
            selectAll = "전체 선택",
            deselectAll = "선택 해제",
            selectedCount = { n -> "${n}곡 선택됨" },
            downloadCount = { n -> "다운로드 ($n)" },
            cancelAll = "모두 취소",
            viewDownloads = "다운로드 보기",
            autoSourceOption = "자동 (원래 소스 우선)",
            batchAutoSourceHint = "원래 소스를 우선 사용하고 불가 시 다른 활성 소스로 자동 보완합니다",
            batchForceSourceHint = "선택한 곡을 동일 음원 검증 후 지정 소스로 다운로드합니다",
            removeRecordTitle = "다운로드 기록 삭제",
            removeRecordOnlyHint = "기본적으로 기록만 삭제되며 기기의 오디오 파일은 유지됩니다.",
            alsoDeleteLocalFile = "기기의 오디오 파일도 함께 삭제",
            clearCompletedTitle = "완료 기록 지우기",
            clearCompletedConfirmBody = "완료된 다운로드 기록만 지우며 저장된 오디오 파일은 삭제하지 않습니다.",
            recordRemoved = "기록이 삭제되었습니다",
            recordNotRemoved = "기록을 삭제하지 못했습니다. 다운로드 상태를 확인하세요",
            recordAndFileDeleted = "기록과 로컬 파일이 삭제되었습니다",
            localFileDeletedOnly = "파일을 삭제했지만 기록은 삭제하지 못했습니다",
            fileDeleteCancelledKept = "삭제를 취소했습니다. 기록과 파일은 유지됩니다",
            completedCleared = "완료 기록을 지웠습니다",
            noCompletedToClear = "지울 완료 기록이 없습니다",
            errorLabel = { code -> koErrorLabel(code) },
        )
        EsStrings -> DownloadCenterStrings(
            downloadManager = "Descargas",
            noDownloadTasks = "Sin descargas",
            noDownloadTasksHint = "Toca el icono de descarga en Búsqueda, listas o el reproductor para guardar canciones",
            activeSection = "En curso",
            pausedSection = "En pausa",
            failedSection = "Pendientes de reintento",
            completedSection = "Completadas",
            pauseDownload = "Pausar",
            resumeDownload = "Reanudar",
            resumeAll = "Reanudar todo",
            retryAll = "Reintentar todo",
            clearCompleted = "Limpiar completadas",
            removeRecord = "Quitar",
            currentSourceTag = "Actual",
            chooseDownloadSource = "Fuente de descarga",
            chooseQuality = "Calidad",
            qualityLossless = "Sin pérdida",
            matchingInSource = "Buscando grabación equivalente…",
            noMatchInSource = "No se encontró coincidencia en esta fuente",
            switchAnotherSource = "Prueba otra fuente habilitada arriba",
            downloadOnlineTracks = "Descargar pistas en línea",
            testConnection = "Probar conexión",
            testingConnection = "Probando conexión…",
            testSuccess = { ms -> "Accesible · ${ms}ms (reproducción sin probar)" },
            testSearchSuccess = { parsed, ms -> "Búsqueda ok · $parsed pistas · ${ms}ms (sin probar audio)" },
            testLxResult = { ok, total, ms ->
                if (ok > 0) "Enlaces ok: $ok/$total canales · ${ms}ms (sin probar audio)"
                else "Sin servicio: 0/$total canales disponibles"
            },
            testFailed = { reason -> "Error de conexión · $reason" },
            parsedScriptsSection = "Fuentes externas",
            catalogChannelsSection = "Fuentes predeterminadas",
            unlockedByScriptHint = "Añadido por la fuente externa activa",
            activeCountSummary = { n -> "$n en curso" },
            batchDownload = "Descarga por lotes",
            selectAll = "Seleccionar todo",
            deselectAll = "Quitar selección",
            selectedCount = { n -> "$n seleccionadas" },
            downloadCount = { n -> "Descargar ($n)" },
            cancelAll = "Cancelar todo",
            viewDownloads = "Ver descargas",
            autoSourceOption = "Automático (origen)",
            batchAutoSourceHint = "Prioriza el origen de cada pista y completa con otras fuentes activas si falla",
            batchForceSourceHint = "Todas las pistas se emparejarán y descargarán desde esta fuente",
            removeRecordTitle = "Quitar registro de descarga",
            removeRecordOnlyHint = "De forma predeterminada solo se quita el registro y se conserva el archivo de audio.",
            alsoDeleteLocalFile = "Eliminar también el archivo de audio del dispositivo",
            clearCompletedTitle = "Limpiar completadas",
            clearCompletedConfirmBody = "Solo se borrarán los registros completados; los archivos guardados en tu dispositivo no se eliminarán.",
            recordRemoved = "Registro quitado",
            recordNotRemoved = "No se pudo quitar el registro. Comprueba el estado de la descarga.",
            recordAndFileDeleted = "Registro y archivo local eliminados",
            localFileDeletedOnly = "Se eliminó el archivo local, pero no el registro",
            fileDeleteCancelledKept = "Eliminación cancelada. Se conservan el registro y el archivo.",
            completedCleared = "Registros completados eliminados",
            noCompletedToClear = "No hay registros completados para limpiar",
            errorLabel = { code -> esErrorLabel(code) },
        )
        else -> DownloadCenterStrings(
            downloadManager = "Downloads",
            noDownloadTasks = "No downloads yet",
            noDownloadTasksHint = "Tap the download icon in Search, charts, playlists, or Player to save tracks offline",
            activeSection = "Active",
            pausedSection = "Paused",
            failedSection = "Needs retry",
            completedSection = "Completed",
            pauseDownload = "Pause",
            resumeDownload = "Resume",
            resumeAll = "Resume all",
            retryAll = "Retry all",
            clearCompleted = "Clear completed",
            removeRecord = "Remove",
            currentSourceTag = "Current",
            chooseDownloadSource = "Download source",
            chooseQuality = "Audio quality",
            qualityLossless = "Lossless",
            matchingInSource = "Matching track in this source…",
            noMatchInSource = "No matching recording found in this source",
            switchAnotherSource = "Try switching to another enabled source above",
            downloadOnlineTracks = "Download online tracks",
            testConnection = "Test connection",
            testingConnection = "Testing connection…",
            testSuccess = { ms -> "Reachable · ${ms}ms (playback unverified)" },
            testSearchSuccess = { parsed, ms -> "Searchable · $parsed parsed · ${ms}ms (playback unverified)" },
            testLxResult = { ok, total, ms ->
                if (ok > 0) "Resolved: $ok/$total channels · ${ms}ms (playback unverified)"
                else "Unreachable: 0/$total channels available"
            },
            testFailed = { reason -> "Test failed · $reason" },
            parsedScriptsSection = "External sources",
            catalogChannelsSection = "Default sources",
            unlockedByScriptHint = "Extended by active external source",
            activeCountSummary = { n -> "$n active" },
            batchDownload = "Batch download",
            selectAll = "Select all",
            deselectAll = "Clear all",
            selectedCount = { n -> "$n selected" },
            downloadCount = { n -> "Download ($n)" },
            cancelAll = "Cancel all",
            viewDownloads = "View downloads",
            autoSourceOption = "Auto (original source)",
            batchAutoSourceHint = "Prefers each track's source and falls back to other enabled sources if unavailable",
            batchForceSourceHint = "Matches and downloads all selected tracks from this source",
            removeRecordTitle = "Remove download record",
            removeRecordOnlyHint = "By default, only the record is removed and the audio file on your device stays intact.",
            alsoDeleteLocalFile = "Also delete the audio file from this device",
            clearCompletedTitle = "Clear completed records",
            clearCompletedConfirmBody = "Only completed records will be cleared. Saved audio files on your device will not be deleted.",
            recordRemoved = "Download record removed",
            recordNotRemoved = "Couldn’t remove the record. Check the download status.",
            recordAndFileDeleted = "Record and local file deleted",
            localFileDeletedOnly = "Local file deleted. Couldn’t remove the record.",
            fileDeleteCancelledKept = "Deletion cancelled. Record and file kept.",
            completedCleared = "Completed records cleared",
            noCompletedToClear = "No completed records to clear",
            errorLabel = { code -> enErrorLabel(code) },
        )
    }

private fun zhErrorLabel(code: String?): String = when {
    code == null -> "下载失败，请重试"
    code == Downloader.OFFLINE_PAUSED -> "已切换为离线模式，下载已暂停，关闭离线后点击继续"
    code == Downloader.USER_PAUSED -> "已手动暂停，点击继续续传"
    code == Downloader.WIFI_REQUIRED -> "仅允许 Wi-Fi 下载，已暂停，切换 Wi-Fi 后点击继续"
    code == Downloader.SOURCE_UNAVAILABLE -> "所选音源已停用、删除或未开放下载"
    code == Downloader.LINK_UNAVAILABLE -> "暂无可用下载直链，可尝试切换其他音源"
    code == Downloader.INVALID_AUDIO -> "音频格式校验未通过"
    code == Downloader.WRITE_REQUIRED -> "缺少存储写入权限"
    code == Downloader.DISK_FULL -> "存储空间不足，请清理后重试"
    code == Downloader.FILE_TOO_LARGE -> "文件超过 200 MB 安全上限"
    code == Downloader.DOWNLOAD_TIMEOUT -> "下载超时，请重试"
    code == Downloader.REDIRECT_BLOCKED -> "重定向目标被安全策略拦截"
    code == Downloader.LENGTH_MISMATCH -> "文件传输长度不完整，请重试"
    code == Downloader.IMPORT_FAILED -> "写入本地音乐库失败"
    code == Downloader.INTERRUPTED -> "上次下载因服务或应用中断，点击继续续传"
    code.startsWith(Downloader.HTTP_ERROR_PREFIX) -> "服务端返回 HTTP ${code.removePrefix(Downloader.HTTP_ERROR_PREFIX)}"
    else -> "网络异常，请重试"
}

private fun zhHantErrorLabel(code: String?): String = when {
    code == null -> "下載失敗，請重試"
    code == Downloader.OFFLINE_PAUSED -> "已切換為離線模式，下載已暫停，關閉離線後點擊繼續"
    code == Downloader.USER_PAUSED -> "已手動暫停，點擊繼續續傳"
    code == Downloader.WIFI_REQUIRED -> "僅允許 Wi-Fi 下載，已暫停，切換 Wi-Fi 後點擊繼續"
    code == Downloader.SOURCE_UNAVAILABLE -> "所選音源已停用、刪除或未開放下載"
    code == Downloader.LINK_UNAVAILABLE -> "暫無可用下載直鏈，可嘗試切換其他音源"
    code == Downloader.INVALID_AUDIO -> "音訊格式驗證未通過"
    code == Downloader.WRITE_REQUIRED -> "缺少儲存寫入權限"
    code == Downloader.DISK_FULL -> "儲存空間不足，請清理後重試"
    code == Downloader.FILE_TOO_LARGE -> "檔案超過 200 MB 安全上限"
    code == Downloader.DOWNLOAD_TIMEOUT -> "下載逾時，請重試"
    code == Downloader.REDIRECT_BLOCKED -> "重新導向目標被安全策略攔截"
    code == Downloader.LENGTH_MISMATCH -> "檔案傳輸長度不完整，請重試"
    code == Downloader.IMPORT_FAILED -> "寫入本機音樂庫失敗"
    code == Downloader.INTERRUPTED -> "上次下載因服務或應用中斷，點擊繼續續傳"
    code.startsWith(Downloader.HTTP_ERROR_PREFIX) -> "伺服器回應 HTTP ${code.removePrefix(Downloader.HTTP_ERROR_PREFIX)}"
    else -> "網路異常，請重試"
}

private fun jaErrorLabel(code: String?): String = when {
    code == null -> "ダウンロードに失敗しました"
    code == Downloader.OFFLINE_PAUSED -> "オフラインのため一時停止中。解除後に再開してください"
    code == Downloader.USER_PAUSED -> "一時停止中。タップして再開"
    code == Downloader.WIFI_REQUIRED -> "Wi-Fi 専用設定のため一時停止中。Wi-Fi 接続後に再開してください"
    code == Downloader.SOURCE_UNAVAILABLE -> "選択した音源は無効、削除済み、またはダウンロード非対応です"
    code == Downloader.LINK_UNAVAILABLE -> "ダウンロードリンクを取得できません。別の音源をお試しください"
    code == Downloader.INVALID_AUDIO -> "音声形式の検証に失敗しました"
    code == Downloader.WRITE_REQUIRED -> "ストレージの書き込み権限が必要です"
    code == Downloader.DISK_FULL -> "空き容量が不足しています"
    code == Downloader.FILE_TOO_LARGE -> "200 MB の安全上限を超えています"
    code == Downloader.DOWNLOAD_TIMEOUT -> "タイムアウトしました。再試行してください"
    code == Downloader.REDIRECT_BLOCKED -> "安全ポリシーによりリダイレクトをブロックしました"
    code == Downloader.LENGTH_MISMATCH -> "転送サイズが不完全です。再試行してください"
    code == Downloader.IMPORT_FAILED -> "ライブラリへの保存に失敗しました"
    code == Downloader.INTERRUPTED -> "前回の中断から再開できます"
    code.startsWith(Downloader.HTTP_ERROR_PREFIX) -> "HTTP ${code.removePrefix(Downloader.HTTP_ERROR_PREFIX)}"
    else -> "ネットワークエラーです。再試行してください"
}

private fun koErrorLabel(code: String?): String = when {
    code == null -> "다운로드에 실패했습니다"
    code == Downloader.OFFLINE_PAUSED -> "오프라인 모드로 일시정지됨. 해제 후 이어받으세요"
    code == Downloader.USER_PAUSED -> "일시정지됨. 눌러서 이어받기"
    code == Downloader.WIFI_REQUIRED -> "Wi-Fi 전용 설정으로 일시정지됨. Wi-Fi 연결 후 이어받으세요"
    code == Downloader.SOURCE_UNAVAILABLE -> "선택한 음원이 비활성화되었거나 삭제되었거나 다운로드를 지원하지 않습니다"
    code == Downloader.LINK_UNAVAILABLE -> "다운로드 링크가 없습니다. 다른 음원을 시도해 보세요"
    code == Downloader.INVALID_AUDIO -> "오디오 파일 검증에 실패했습니다"
    code == Downloader.WRITE_REQUIRED -> "저장소 쓰기 권한이 필요합니다"
    code == Downloader.DISK_FULL -> "저장 공간이 부족합니다"
    code == Downloader.FILE_TOO_LARGE -> "200 MB 안전 한도를 초과했습니다"
    code == Downloader.DOWNLOAD_TIMEOUT -> "시간이 초과되었습니다. 다시 시도하세요"
    code == Downloader.REDIRECT_BLOCKED -> "보안 정책으로 리디렉션이 차단되었습니다"
    code == Downloader.LENGTH_MISMATCH -> "전송 길이가 일치하지 않습니다. 다시 시도하세요"
    code == Downloader.IMPORT_FAILED -> "음악 라이브러리에 저장하지 못했습니다"
    code == Downloader.INTERRUPTED -> "중단된 다운로드입니다. 눌러서 이어받기"
    code.startsWith(Downloader.HTTP_ERROR_PREFIX) -> "HTTP ${code.removePrefix(Downloader.HTTP_ERROR_PREFIX)}"
    else -> "네트워크 오류입니다. 다시 시도하세요"
}

private fun esErrorLabel(code: String?): String = when {
    code == null -> "Error de descarga"
    code == Downloader.OFFLINE_PAUSED -> "En pausa por modo sin conexión. Desactívalo para reanudar"
    code == Downloader.USER_PAUSED -> "En pausa. Toca para reanudar"
    code == Downloader.WIFI_REQUIRED -> "En pausa (solo Wi-Fi). Conéctate a Wi-Fi para reanudar"
    code == Downloader.SOURCE_UNAVAILABLE -> "La fuente está desactivada, eliminada o no permite descargas"
    code == Downloader.LINK_UNAVAILABLE -> "Sin enlace de descarga; prueba otra fuente"
    code == Downloader.INVALID_AUDIO -> "Archivo de audio no válido"
    code == Downloader.WRITE_REQUIRED -> "Se requiere permiso de almacenamiento"
    code == Downloader.DISK_FULL -> "Espacio de almacenamiento insuficiente"
    code == Downloader.FILE_TOO_LARGE -> "Supera el límite seguro de 200 MB"
    code == Downloader.DOWNLOAD_TIMEOUT -> "Tiempo de espera agotado"
    code == Downloader.REDIRECT_BLOCKED -> "Redirección bloqueada por política de seguridad"
    code == Downloader.LENGTH_MISMATCH -> "Longitud de transferencia incompleta"
    code == Downloader.IMPORT_FAILED -> "No se pudo guardar en la biblioteca"
    code == Downloader.INTERRUPTED -> "Interrumpida anteriormente; toca para reanudar"
    code.startsWith(Downloader.HTTP_ERROR_PREFIX) -> "HTTP ${code.removePrefix(Downloader.HTTP_ERROR_PREFIX)}"
    else -> "Error de red; vuelve a intentarlo"
}

private fun enErrorLabel(code: String?): String = when {
    code == null -> "Download failed"
    code == Downloader.OFFLINE_PAUSED -> "Paused in offline mode — turn off offline mode to resume"
    code == Downloader.USER_PAUSED -> "Paused — tap to resume"
    code == Downloader.WIFI_REQUIRED -> "Paused (Wi-Fi only) — switch to Wi-Fi to resume"
    code == Downloader.SOURCE_UNAVAILABLE -> "Selected source is disabled, removed, or does not allow downloads"
    code == Downloader.LINK_UNAVAILABLE -> "Download link unavailable — try another source"
    code == Downloader.INVALID_AUDIO -> "Invalid audio file"
    code == Downloader.WRITE_REQUIRED -> "Storage permission required"
    code == Downloader.DISK_FULL -> "Not enough storage space"
    code == Downloader.FILE_TOO_LARGE -> "File exceeds 200 MB safety limit"
    code == Downloader.DOWNLOAD_TIMEOUT -> "Download timed out"
    code == Downloader.REDIRECT_BLOCKED -> "Blocked unsafe redirect"
    code == Downloader.LENGTH_MISMATCH -> "Incomplete transfer length"
    code == Downloader.IMPORT_FAILED -> "Failed to save into music library"
    code == Downloader.INTERRUPTED -> "Interrupted earlier — tap to resume"
    code.startsWith(Downloader.HTTP_ERROR_PREFIX) -> "HTTP ${code.removePrefix(Downloader.HTTP_ERROR_PREFIX)}"
    else -> "Network error — please retry"
}
