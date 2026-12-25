package com.qinly.music.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qinly.music.i18n.AppLanguage
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion

internal data class VersionReleaseNote(
    val version: String,
    val date: String,
    val highlights: List<String>,
)

/**
 * 历史版本更新记录（严禁出现任何真实商业平台名）。
 * 各版使用六语记录。默认全部折叠，点击卡片平滑展开。
 */
internal object VersionHistoryData {

    fun titleFor(lang: String): String = when (AppLanguage.resolve(lang)) {
        AppLanguage.ZhHans -> "历史版本记录"
        AppLanguage.ZhHant -> "歷史版本記錄"
        AppLanguage.Ja -> "バージョン履歴"
        AppLanguage.Ko -> "버전 기록"
        AppLanguage.Es -> "Historial de versiones"
        AppLanguage.En, AppLanguage.System -> "Version history"
    }

    fun itemCountLabel(lang: String, count: Int): String = when (AppLanguage.resolve(lang)) {
        AppLanguage.ZhHans -> "$count 项更新"
        AppLanguage.ZhHant -> "$count 項更新"
        AppLanguage.Ja -> "$count 件"
        AppLanguage.Ko -> "${count}개"
        AppLanguage.Es -> "$count cambios"
        AppLanguage.En, AppLanguage.System -> "$count changes"
    }

    fun notesFor(lang: String): List<VersionReleaseNote> {
        val language = AppLanguage.resolve(lang)
        fun line(hans: String, hant: String, en: String, ja: String, ko: String, es: String) = when (language) {
            AppLanguage.ZhHans -> hans
            AppLanguage.ZhHant -> hant
            AppLanguage.Ja -> ja
            AppLanguage.Ko -> ko
            AppLanguage.Es -> es
            AppLanguage.En, AppLanguage.System -> en
        }
        return listOf(
            VersionReleaseNote("v0.7.0.3", "2026-12-25", listOf(
                line(
                    "下载支持离线或网络受限时自动暂停并保留分片，恢复联网后可一键续传。",
                    "下載支援離線或網路受限時自動暫停並保留分片，恢復連線後可一鍵續傳。",
                    "Downloads pause automatically when offline or restricted, keeping partial files for one-tap resume.",
                    "オフラインや通信制限時にダウンロードを自動一時停止して途中データを保持し、復帰後にすぐ再開できます。",
                    "오프라인이나 네트워크 제한 시 다운로드를 자동 일시정지하고 조각 파일을 보존해 바로 이어받을 수 있습니다.",
                    "Las descargas se pausan automáticamente sin conexión o con restricciones, conservando el progreso para reanudarlas.",
                ),
                line(
                    "曲库支持导入扩展插件与合集清单，导入条数不限，所有通道共用十个独立开启名额。",
                    "曲庫支援匯入擴充外掛與合集清單，匯入數量不限，所有通道共用十個獨立啟用名額。",
                    "Import extension plugins and collections without count limits; all channels share ten active slots.",
                    "拡張プラグインやコレクションを件数制限なく取り込め、全チャンネルで最大10件の有効枠を共有します。",
                    "확장 플러그인과 모음을 개수 제한 없이 가져올 수 있으며 모든 채널이 최대 10개의 활성 슬롯을 공유합니다.",
                    "Importa complementos y colecciones sin límite; todos los canales comparten diez ranuras activas.",
                ),
                line(
                    "换机备份升级至新格式，精准重绑本地歌曲与编辑，并支持自选是否同步设备配置。",
                    "換機備份升級至新格式，精準重綁本機歌曲與編輯，並可自行決定是否同步裝置偏好。",
                    "Upgraded backup format matches local tracks and edits across devices, with optional device-settings restore.",
                    "バックアップ形式を刷新し、端末移行時のローカル曲と編集を正確に再照合。端末設定の復元も任意で選べます。",
                    "백업 형식을 업그레이드해 기기 변경 시 로컬 곡과 편집 내용을 정확히 다시 연결하며 기기 설정 복원도 선택할 수 있습니다.",
                    "Formato de copia mejorado para revincular pistas y ediciones al cambiar de dispositivo, con restauración opcional de ajustes.",
                ),
            )),
            VersionReleaseNote("v0.7.0.2", "2026-12-25", listOf(
                line(
                    "改善息屏时的在线播放。遇到无法播放的歌曲会自动跳过，连续三首失败后停止。",
                    "改善螢幕關閉時的線上播放。遇到無法播放的歌曲會自動跳過，連續三首失敗後停止。",
                    "Improved streaming with the screen off. Unplayable tracks are skipped until three in a row fail.",
                    "画面消灯時のストリーミングを改善しました。再生できない曲はスキップし、3曲連続で失敗すると停止します。",
                    "화면이 꺼진 상태의 스트리밍을 개선했습니다. 재생할 수 없는 곡은 건너뛰고 세 곡 연속 실패하면 멈춥니다.",
                    "Mejoras al reproducir con la pantalla apagada. Si fallan tres canciones seguidas, la reproducción se detiene.",
                ),
                line(
                    "下载和重试更稳定。导入的脚本意外退出后，可重新尝试播放。",
                    "下載和重試更穩定。匯入的指令碼意外結束後，可重新嘗試播放。",
                    "Improved download starts and retries, and added recovery when a source script stops unexpectedly.",
                    "ダウンロード開始時と再試行時の安定性を高め、外部スクリプトの予期しない終了に対応しました。",
                    "다운로드 시작과 재시도의 안정성을 높이고 음원 스크립트의 예기치 않은 종료에 대응했습니다.",
                    "Mejoras al iniciar y reintentar descargas y al recuperarse de cierres inesperados de los scripts de las fuentes.",
                ),
            )),
            VersionReleaseNote("v0.7.0.1", "2026-12-24", listOf(
                line(
                    "在搜索框旁切换曲库，长列表支持按名称筛选。",
                    "在搜尋欄旁切換曲庫，清單較長時可依名稱篩選。",
                    "Switch catalogs beside the search box and filter long lists by name.",
                    "検索欄の横でライブラリを切り替え、長い一覧を名前で絞り込めます。",
                    "검색창 옆에서 보관함을 전환하고 긴 목록을 이름으로 필터링할 수 있습니다.",
                    "Cambia de catálogo junto al buscador y filtra las listas largas por nombre.",
                ),
                line(
                    "重试下载时沿用首次选择。",
                    "重試下載時沿用第一次的選擇。",
                    "Download retries keep your original choice.",
                    "再ダウンロード時も最初の選択を引き継ぎます。",
                    "다운로드를 다시 시도할 때 처음 선택한 설정을 유지합니다.",
                    "Al reintentar una descarga se conserva la selección inicial.",
                ),
            )),
            VersionReleaseNote("v0.7.0.0", "2026-12-24", listOf(
                line(
                    "轻点封面或歌名即可查看全屏歌词。平板上可双击分隔线恢复居中布局。",
                    "輕點封面或歌名即可查看全螢幕歌詞。在平板上點兩下分隔線即可恢復置中配置。",
                    "Tap the cover or title for full-screen lyrics. Double-tap the tablet divider to center it.",
                    "ジャケットや曲名をタップすると歌詞を全画面で表示できます。タブレットでは仕切りをダブルタップすると中央に戻ります。",
                    "표지나 제목을 누르면 전체 화면 가사가 열립니다. 태블릿에서 구분선을 두 번 누르면 중앙으로 돌아옵니다.",
                    "Toca la portada o el título para ver la letra a pantalla completa. En la tableta, toca dos veces el divisor para centrarlo.",
                ),
                line(
                    "听歌回顾可查看常听曲目和活跃时段，统计数据可随备份恢复。",
                    "聆聽回顧可查看常聽歌曲和活躍時段，統計資料可隨備份還原。",
                    "Review favorite tracks and listening times, and restore your listening stats from a backup.",
                    "よく聴く曲や時間帯を振り返り、バックアップから再生統計を復元できます。",
                    "자주 듣는 곡과 시간대를 확인하고 백업에서 청취 통계를 복원할 수 있습니다.",
                    "Consulta tus canciones y horarios habituales y recupera las estadísticas desde una copia de seguridad.",
                ),
            )),
            VersionReleaseNote("v0.6.1.0", "2026-12-18", listOf(
                line(
                    "本地音乐可按歌名或添加时间排序，搜索结果显示曲目序号。",
                    "本機音樂可依歌名或加入時間排序，搜尋結果會顯示曲目編號。",
                    "Sort local music by title or date added and see numbered search results.",
                    "端末の曲を曲名や追加日で並べ替え、検索結果を番号付きで表示できます。",
                    "기기의 음악을 제목이나 추가 날짜순으로 정렬하고 검색 결과에서 곡 번호를 볼 수 있습니다.",
                    "Ordena tu música por título o fecha de incorporación y consulta los resultados numerados.",
                ),
            )),
            VersionReleaseNote("v0.6.0.0", "2026-12-18", listOf(
                line(
                    "编辑歌曲时可左右滑动预览完整歌词，选中后立即生效。",
                    "編輯歌曲時可左右滑動預覽完整歌詞，選取後立即套用。",
                    "Swipe through full lyrics while editing a song and apply your choice immediately.",
                    "曲の編集時に歌詞をスワイプして比較し、すぐに適用できます。",
                    "곡 편집 중 좌우로 밀어 전체 가사를 비교하고 바로 적용할 수 있습니다.",
                    "Desliza para comparar letras completas al editar una canción y aplica la que elijas al instante.",
                ),
            )),
            VersionReleaseNote("v0.5.1.0", "2026-12-18", listOf(
                line(
                    "可选择在线播放音质，轻点版本号即可展开更新记录。",
                    "可選擇線上播放音質，輕點版本號碼即可展開更新記錄。",
                    "Choose streaming quality and tap a version to expand its notes.",
                    "ストリーミング音質を選択でき、バージョンごとに更新内容を開けます。",
                    "스트리밍 음질을 선택하고 버전별 업데이트 내용을 펼쳐 볼 수 있습니다.",
                    "Elige la calidad de reproducción y consulta los cambios de cada versión.",
                ),
            )),
            VersionReleaseNote("v0.5.0.0", "2026-12-18", listOf(
                line(
                    "可备份与恢复曲库、关联本地文件夹并过滤短音频。",
                    "可備份與還原曲庫、連結本機資料夾並篩選短音訊。",
                    "Back up and restore your library, link local folders and filter short clips.",
                    "ライブラリのバックアップと復元、フォルダの連携、短い音声の絞り込みに対応しました。",
                    "보관함 백업과 복원, 폴더 연결, 짧은 오디오 필터링을 지원합니다.",
                    "Guarda y restaura tu biblioteca, vincula carpetas y filtra los clips breves.",
                ),
                line(
                    "拖动歌词可浏览其他段落，轻点某句即可跳播。",
                    "拖曳歌詞可瀏覽其他段落，輕點某句即可跳至該處播放。",
                    "Scroll to browse lyrics or tap a line to jump to it.",
                    "歌詞をスクロールして読み、行をタップしてその位置から再生できます。",
                    "가사를 스크롤하고 원하는 줄을 눌러 해당 위치로 이동할 수 있습니다.",
                    "Desplázate por la letra y toca una línea para saltar a ese punto.",
                ),
            )),
            VersionReleaseNote("v0.4.1.0", "2026-12-18", listOf(
                line(
                    "本地和已下载歌曲支持无缝播放，可按曲目或专辑调整回放增益。",
                    "本機和已下載歌曲支援無縫播放，可依曲目或專輯調整播放增益。",
                    "Play local and downloaded tracks without gaps and adjust ReplayGain by track or album.",
                    "端末の曲とダウンロード済みの曲のギャップレス再生、曲別・アルバム別の音量調整に対応しました。",
                    "기기 및 다운로드 곡의 끊김 없는 재생과 곡별·앨범별 음량 조절을 지원합니다.",
                    "Reproduce música local y descargada sin pausas y ajusta la ganancia por pista o álbum.",
                ),
            )),
            VersionReleaseNote("v0.4.0.0", "2026-12-18", listOf(
                line(
                    "下载管理支持批量操作、断点续传和写入歌曲信息。",
                    "下載管理支援批次操作、接續下載及寫入歌曲資訊。",
                    "Manage downloads in batches, resume transfers and save song tags.",
                    "一括ダウンロード、途中からの再開、曲情報の書き込みに対応しました。",
                    "일괄 다운로드, 이어받기, 곡 정보 저장을 지원합니다.",
                    "Gestiona descargas por lotes, reanúdalas y guarda las etiquetas de las canciones.",
                ),
            )),
            VersionReleaseNote("v0.3.2.0", "2026-12-17", listOf(
                line(
                    "桌面歌词可选择五种描边颜色，返回青律时自动隐藏。",
                    "桌面歌詞可選擇五種描邊顏色，返回青律時會自動隱藏。",
                    "Choose from five outline colors for floating lyrics. They hide when you return to Qinly.",
                    "フローティング歌詞の縁取りを5色から選べます。アプリに戻ると自動で隠れます。",
                    "플로팅 가사의 윤곽선 색상 5가지 중 하나를 선택할 수 있고 앱으로 돌아오면 가사가 숨겨집니다.",
                    "Elige entre cinco colores de contorno para la letra flotante. Se oculta al volver a Qinly.",
                ),
            )),
            VersionReleaseNote("v0.3.1.0", "2026-12-17", listOf(
                line(
                    "推荐歌单支持分类筛选，歌单顶部可直接随机播放。",
                    "推薦歌單支援分類篩選，可從歌單頂端直接隨機播放。",
                    "Filter recommended playlists by category and shuffle from the playlist header.",
                    "おすすめのプレイリストを分類で絞り込み、上部からシャッフル再生できます。",
                    "추천 재생목록을 분류별로 찾고 상단에서 셔플 재생할 수 있습니다.",
                    "Filtra las listas recomendadas por categoría y activa el modo aleatorio desde la cabecera.",
                ),
            )),
            VersionReleaseNote("v0.3.0.0", "2026-12-16", listOf(
                line(
                    "界面支持六种语言和深浅主题，歌词可切换译文与注音。",
                    "介面支援六種語言及深淺色主題，歌詞可切換譯文與標音。",
                    "Choose from six languages, light and dark themes, lyric translations and pronunciation guides.",
                    "6言語、ライト・ダークテーマ、歌詞の翻訳と読み仮名に対応しました。",
                    "6개 언어, 밝은 테마와 어두운 테마, 가사 번역과 발음 표기를 지원합니다.",
                    "Elige entre seis idiomas, temas claro y oscuro, traducciones y guías de pronunciación.",
                ),
            )),
            VersionReleaseNote("v0.2.0.0", "2026-12-14", listOf(
                line(
                    "可创建歌单、收藏歌曲、调整队列顺序和设置睡眠定时。",
                    "可建立歌單、收藏歌曲、調整佇列順序及設定睡眠計時器。",
                    "Create playlists, save favorites, reorder the queue and set a sleep timer.",
                    "プレイリストの作成、お気に入り登録、キューの並べ替え、スリープタイマーに対応しました。",
                    "재생목록 생성, 즐겨찾기, 대기열 순서 변경, 취침 타이머를 지원합니다.",
                    "Crea listas, guarda favoritos, reordena la cola y programa el temporizador de apagado.",
                ),
            )),
            VersionReleaseNote("v0.1.0.0", "2026-12-10", listOf(
                line(
                    "支持本地音乐后台播放和系统媒体控制，适配手机与平板。",
                    "支援本機音樂背景播放及系統媒體控制，適用於手機與平板。",
                    "Play local music in the background and use system media controls on phones and tablets.",
                    "スマートフォンとタブレットで端末内の音楽のバックグラウンド再生とシステム操作に対応しました。",
                    "휴대전화와 태블릿에서 로컬 음악 백그라운드 재생과 시스템 미디어 제어를 지원합니다.",
                    "Reproduce música local en segundo plano con los controles del sistema en móviles y tabletas.",
                ),
            )),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VersionHistoryDialog(
    palette: Palette,
    lang: String,
    onDismiss: () -> Unit,
) {
    val metrics = rememberWindowMetrics()
    if (metrics.useCenteredSheetDialog) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier
                        .widthIn(max = 500.dp)
                        .fillMaxWidth(0.92f)
                        .heightIn(max = (maxHeight * 0.90f).coerceAtMost(660.dp)),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    contentColor = palette.onBackground,
                ) {
                    VersionHistoryBody(palette = palette, lang = lang, onDismiss = onDismiss, isBottomSheet = false)
                }
            }
        }
    } else {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            contentColor = palette.onBackground,
        ) {
            VersionHistoryBody(palette = palette, lang = lang, onDismiss = onDismiss, isBottomSheet = true)
        }
    }
}

@Composable
private fun VersionHistoryBody(
    palette: Palette,
    lang: String,
    onDismiss: () -> Unit,
    isBottomSheet: Boolean,
) {
    val s = LocalStrings.current
    val notes = VersionHistoryData.notesFor(lang)
    val title = VersionHistoryData.titleFor(lang)
    val reducedMotion = rememberReducedMotion()
    // 进入页面时全部版本默认折叠，点击展开/收起；快速连点按版本键幂等切换。
    var expandedKeys by rememberSaveable { mutableStateOf(emptyList<String>()) }

    Column(
        Modifier
            .fillMaxWidth()
            .then(if (isBottomSheet) Modifier.navigationBarsPadding() else Modifier),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = if (isBottomSheet) 0.dp else 12.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                modifier = Modifier.weight(1f).semantics { heading() },
                style = AppTypography.titleLarge,
                color = palette.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconAction(Lucide.X, palette, s.close, onClick = onDismiss)
        }
        Hairline(palette)
        Column(
            Modifier
                .weight(1f, fill = false)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            notes.forEachIndexed { index, note ->
                val latest = index == 0
                val expanded = note.version in expandedKeys
                val arrowRotation by animateFloatAsState(
                    targetValue = if (expanded) 180f else 0f,
                    animationSpec = tween(if (reducedMotion) 0 else 180),
                    label = "versionChevron",
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(
                        1.dp,
                        if (expanded || latest) palette.accent.copy(alpha = if (expanded) 0.55f else 0.38f)
                        else palette.divider,
                    ),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .semantics {
                                    stateDescription = if (expanded) "expanded" else "collapsed"
                                }
                                .clickable(role = Role.Button) {
                                    expandedKeys = if (expanded) expandedKeys - note.version else expandedKeys + note.version
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = note.version,
                                style = AppTypography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (latest) palette.accent else palette.onBackground,
                            )
                            Text(
                                text = VersionHistoryData.itemCountLabel(lang, note.highlights.size),
                                modifier = Modifier.weight(1f),
                                style = AppTypography.bodySmall,
                                color = palette.onBackgroundMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = note.date,
                                style = AppTypography.bodySmall,
                                color = palette.onBackgroundMuted,
                            )
                            LineIcon(
                                icon = Lucide.ChevronDown,
                                palette = palette,
                                modifier = Modifier
                                    .size(18.dp)
                                    .graphicsLayer { rotationZ = arrowRotation },
                                tint = palette.onBackgroundMuted,
                            )
                        }
                        AnimatedVisibility(
                            visible = expanded,
                            enter = fadeIn(tween(if (reducedMotion) 0 else 160)) +
                                expandVertically(tween(if (reducedMotion) 0 else 180)),
                            exit = fadeOut(tween(if (reducedMotion) 0 else 120)) +
                                shrinkVertically(tween(if (reducedMotion) 0 else 160)),
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Hairline(palette)
                                Column(
                                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    note.highlights.forEach { bullet ->
                                        Text(
                                            text = "• $bullet",
                                            style = AppTypography.bodyMedium,
                                            color = palette.onBackground,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
