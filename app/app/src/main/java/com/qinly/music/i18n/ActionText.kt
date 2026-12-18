package com.qinly.music.i18n

import android.content.Context
import androidx.compose.runtime.Composable
import com.qinly.music.data.AppPrefs

/** 操作结果提示，与现有六套 AppStrings 同步切换。 */
internal class ActionText private constructor(
    val addedQueue: String,
    val filesDeleted: (Int) -> String,
    val duplicatePlaylistName: String,
    val playlistCreated: String,
    val playlistDeleted: String,
    val playlistRemoved: String,
    val playlistFailed: String,
    val alreadyAdded: String,
    val downloadQueued: String,
    val downloadCancelled: String,
    val downloadNotQueued: String,
    val batchUnavailable: String,
    val lyricsImported: String,
    val lyricsChosen: String,
    val folderSet: String,
    val folderFailed: String,
    val outputFailed: String,
    val readingOn: String,
    val readingOff: String,
    val translationOn: String,
    val translationOff: String,
) {
    companion object {
        val current: ActionText
            @Composable get() = of(LocalStrings.current)

        fun forContext(context: Context) = of(AppLanguage.stringsFor(AppPrefs.lang(context)))

        internal fun of(strings: AppStrings): ActionText = when {
            strings === ZhStrings -> zh
            strings === ZhHantStrings -> zhhant
            strings === EnStrings -> en
            strings === JaStrings -> ja
            strings === KoStrings -> ko
            strings === EsStrings -> es
            else -> en
        }

        private val zh = ActionText(
            addedQueue = "已加入播放队列",
            filesDeleted = { n -> "已删除 $n 个文件" },
            duplicatePlaylistName = "已有同名歌单，请换个名称",
            playlistCreated = "已创建歌单",
            playlistDeleted = "已删除歌单",
            playlistRemoved = "已从歌单移除",
            playlistFailed = "歌单保存失败",
            alreadyAdded = "已在歌单中",
            downloadQueued = "已加入下载队列",
            downloadCancelled = "已取消下载",
            downloadNotQueued = "未加入下载队列",
            batchUnavailable = "当前来源不支持批量下载",
            lyricsImported = "已导入歌词",
            lyricsChosen = "已使用所选歌词",
            folderSet = "已设置歌词文件夹",
            folderFailed = "无法访问歌词文件夹",
            outputFailed = "无法打开音频输出选择器",
            readingOn = "已显示音译",
            readingOff = "已隐藏音译",
            translationOn = "已显示翻译",
            translationOff = "已隐藏翻译",
        )

        private val zhhant = ActionText(
            addedQueue = "已加入播放佇列",
            filesDeleted = { n -> "已刪除 $n 個檔案" },
            duplicatePlaylistName = "已有同名歌單，請換個名稱",
            playlistCreated = "已建立歌單",
            playlistDeleted = "已刪除歌單",
            playlistRemoved = "已從歌單移除",
            playlistFailed = "歌單儲存失敗",
            alreadyAdded = "已在歌單中",
            downloadQueued = "已加入下載佇列",
            downloadCancelled = "已取消下載",
            downloadNotQueued = "未加入下載佇列",
            batchUnavailable = "目前來源不支援批次下載",
            lyricsImported = "已匯入歌詞",
            lyricsChosen = "已套用所選歌詞",
            folderSet = "已設定歌詞資料夾",
            folderFailed = "無法存取歌詞資料夾",
            outputFailed = "無法開啟音訊輸出選擇器",
            readingOn = "已顯示音譯",
            readingOff = "已隱藏音譯",
            translationOn = "已顯示翻譯",
            translationOff = "已隱藏翻譯",
        )

        private val en = ActionText(
            addedQueue = "Added to queue",
            filesDeleted = { n -> if (n == 1) "1 file deleted" else "$n files deleted" },
            duplicatePlaylistName = "A playlist with this name already exists. Choose another name.",
            playlistCreated = "Playlist created",
            playlistDeleted = "Playlist deleted",
            playlistRemoved = "Removed from playlist",
            playlistFailed = "Couldn’t save playlist",
            alreadyAdded = "Already in playlist",
            downloadQueued = "Download queued",
            downloadCancelled = "Download canceled",
            downloadNotQueued = "Download not queued",
            batchUnavailable = "This source doesn’t support batch downloads",
            lyricsImported = "Lyrics imported",
            lyricsChosen = "Selected lyrics applied",
            folderSet = "Lyrics folder set",
            folderFailed = "Can’t access lyrics folder",
            outputFailed = "Can’t open audio output controls",
            readingOn = "Pronunciation shown",
            readingOff = "Pronunciation hidden",
            translationOn = "Translation shown",
            translationOff = "Translation hidden",
        )

        private val ja = ActionText(
            addedQueue = "再生キューに追加しました",
            filesDeleted = { n -> "$n 件のファイルを削除しました" },
            duplicatePlaylistName = "同じ名前のプレイリストがあります。別の名前を入力してください。",
            playlistCreated = "プレイリストを作成しました",
            playlistDeleted = "プレイリストを削除しました",
            playlistRemoved = "プレイリストから削除しました",
            playlistFailed = "プレイリストを保存できませんでした",
            alreadyAdded = "追加済み",
            downloadQueued = "ダウンロード待ちに追加しました",
            downloadCancelled = "ダウンロードをキャンセルしました",
            downloadNotQueued = "ダウンロード待ちに追加されませんでした",
            batchUnavailable = "この配信元は一括ダウンロードに対応していません",
            lyricsImported = "歌詞を読み込みました",
            lyricsChosen = "選択した歌詞を適用しました",
            folderSet = "歌詞フォルダを設定しました",
            folderFailed = "歌詞フォルダにアクセスできません",
            outputFailed = "音声出力の選択画面を開けません",
            readingOn = "読みを表示しました",
            readingOff = "読みを非表示にしました",
            translationOn = "翻訳を表示しました",
            translationOff = "翻訳を非表示にしました",
        )

        private val ko = ActionText(
            addedQueue = "재생 대기열에 추가했어요",
            filesDeleted = { n -> "파일 ${n}개를 삭제했어요" },
            duplicatePlaylistName = "같은 이름의 재생목록이 있어요. 다른 이름을 입력해 주세요.",
            playlistCreated = "재생목록을 만들었어요",
            playlistDeleted = "재생목록을 삭제했어요",
            playlistRemoved = "재생목록에서 삭제했어요",
            playlistFailed = "재생목록을 저장하지 못했어요",
            alreadyAdded = "이미 추가됨",
            downloadQueued = "다운로드 대기열에 추가했어요",
            downloadCancelled = "다운로드를 취소했어요",
            downloadNotQueued = "다운로드 대기열에 추가되지 않았어요",
            batchUnavailable = "이 소스는 일괄 다운로드를 지원하지 않아요",
            lyricsImported = "가사를 가져왔어요",
            lyricsChosen = "선택한 가사를 적용했어요",
            folderSet = "가사 폴더를 설정했어요",
            folderFailed = "가사 폴더에 접근할 수 없어요",
            outputFailed = "오디오 출력 선택기를 열 수 없어요",
            readingOn = "발음 표시 켜짐",
            readingOff = "발음 표시 꺼짐",
            translationOn = "번역 표시 켜짐",
            translationOff = "번역 표시 꺼짐",
        )

        private val es = ActionText(
            addedQueue = "Se añadió a la cola",
            filesDeleted = { n -> if (n == 1) "Se eliminó 1 archivo" else "Se eliminaron $n archivos" },
            duplicatePlaylistName = "Ya hay una lista con ese nombre. Elige otro.",
            playlistCreated = "Lista creada",
            playlistDeleted = "Lista eliminada",
            playlistRemoved = "Se quitó de la lista",
            playlistFailed = "No se pudo guardar la lista",
            alreadyAdded = "Ya está en la lista",
            downloadQueued = "Descarga en cola",
            downloadCancelled = "Descarga cancelada",
            downloadNotQueued = "No se añadió a la cola de descargas",
            batchUnavailable = "Esta fuente no admite descargas en lote",
            lyricsImported = "Letra importada",
            lyricsChosen = "Letra seleccionada aplicada",
            folderSet = "Carpeta de letras seleccionada",
            folderFailed = "No se puede acceder a la carpeta de letras",
            outputFailed = "No se pudo abrir el selector de audio",
            readingOn = "Pronunciación visible",
            readingOff = "Pronunciación oculta",
            translationOn = "Traducción visible",
            translationOff = "Traducción oculta",
        )
    }
}
