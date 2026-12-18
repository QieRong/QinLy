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
 * 历史版本更新与修复记录（严禁出现任何真实商业平台名）。
 * 新版本提供六语记录，旧版本沿用中英文记录。默认全部折叠，点击卡片平滑展开。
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
        val v061Sources = when (AppLanguage.resolve(lang)) {
            AppLanguage.ZhHans -> "重构音源管理页为圆角分组卡片：默认音源固定为 A～D，新导入的自定义音源统一按源自身名称显示并同步搜索页与下载选源；同步优化搜索结果曲目编号与缩进排版。"
            AppLanguage.ZhHant -> "重構音源管理頁為圓角分組卡片：預設音源固定為 A～D，新匯入的自訂音源統一依來源本身名稱顯示並同步搜尋頁與下載選源；同步最佳化搜尋結果曲目編號與縮排排版。"
            AppLanguage.Ja -> "音源管理を角丸カード構成に刷新し、既定ソースは A〜D に統一、追加したカスタム音源は元の名前で検索・ダウンロード画面と同期表示。検索結果の番号表示と区切りも整えました。"
            AppLanguage.Ko -> "음원 관리 화면을 둥근 카드 그룹으로 개편했습니다. 기본 음원은 A~D로 유지하고 새로 가져온 음원은 원래 이름으로 검색 및 다운로드와 동기화되며, 검색 목록 정렬도 다듬었습니다."
            AppLanguage.Es -> "Rediseñamos Fuentes con tarjetas agrupadas: las fuentes predeterminadas son A–D y las importadas muestran su nombre real en Búsqueda y Descargas. También mejoramos el diseño de la lista de resultados."
            AppLanguage.En, AppLanguage.System -> "Redesigned Music sources with rounded grouped cards: default sources stay A–D while imported sources use their own names across Search and Downloads, plus cleaner numbered search results."
        }
        val v061Menu = when (AppLanguage.resolve(lang)) {
            AppLanguage.ZhHans -> "本地音乐页恢复顶栏独立排序图标（点开勾选按歌名或添加时间），精简右上角更多菜单为常用操作与紧凑短音频过滤胶囊，并全站统一深浅双主题高对比浮层边框。"
            AppLanguage.ZhHant -> "本機音樂頁恢復頂欄獨立排序圖示（點開勾選依歌名或加入時間），精簡右上角更多選單為常用操作與緊湊短音訊過濾膠囊，並全站統一深淺雙主題高對比浮層邊框。"
            AppLanguage.Ja -> "ローカル音楽の上部バーに独立した並び替えアイコンを復活させ、その他メニューを整理。ライト・ダーク両テーマで見やすい枠線付きメニューに統一しました。"
            AppLanguage.Ko -> "로컬 음악 상단에 정렬 아이콘을 복원하고 더 보기 메뉴를 간결하게 정리했으며, 라이트·다크 테마 모두에서 경계가 선명한 메뉴 스타일을 적용했습니다."
            AppLanguage.Es -> "Restauramos el icono de orden en Música local, simplificamos el menú adicional con filtros compactos y unificamos bordes claros para temas claro y oscuro."
            AppLanguage.En, AppLanguage.System -> "Restored the top-bar sort icon in Local music, streamlined the overflow menu with compact duration filters, and added crisp themed borders to dropdown menus."
        }
        val highlight = when (AppLanguage.resolve(lang)) {
            AppLanguage.ZhHans -> "搜索和音源管理实时同步外部音源状态，支持便捷切换、移除与导入自定义音源。"
            AppLanguage.ZhHant -> "搜尋和音源管理即時同步外部音源狀態，支援便捷切換、移除與匯入自訂音源。"
            AppLanguage.Ja -> "検索と音源管理で外部音源の状態をリアルタイム同期し、切り替え・削除・カスタム音源のインポートに対応しました。"
            AppLanguage.Ko -> "검색과 음원 관리에서 외부 음원 상태를 실시간으로 동기화하고 전환, 삭제 및 사용자 지정 음원 가져오기를 지원합니다."
            AppLanguage.Es -> "Buscar y Fuentes sincronizan en tiempo real el estado de las fuentes externas para alternarlas, quitarlas o importar fuentes personalizadas."
            AppLanguage.En, AppLanguage.System -> "Search and Music sources now stay in sync for external sources, letting you toggle, remove, and import custom sources seamlessly."
        }
        val lyrics = when (AppLanguage.resolve(lang)) {
            AppLanguage.ZhHans -> "编辑歌曲时可左右滑动预览完整歌词。使用歌词会立即生效，其他修改仍需保存。主题选项和协议按钮会随可用空间调整排列。"
            AppLanguage.ZhHant -> "編輯歌曲時可左右滑動預覽完整歌詞。使用歌詞會立即生效，其他變更仍需儲存。主題選項與協議按鈕會依可用空間調整排列。"
            AppLanguage.Ja -> "曲の編集中に左右にスワイプして歌詞全文を比較できます。歌詞はすぐに適用され、その他の編集は保存が必要です。テーマと規約のボタン配置も画面に合わせて変わります。"
            AppLanguage.Ko -> "곡 편집 중 좌우로 밀어 전체 가사를 비교할 수 있습니다. 가사는 바로 적용되며 다른 변경 사항은 저장해야 합니다. 테마와 약관 버튼도 화면에 맞게 배치됩니다."
            AppLanguage.Es -> "Desliza para comparar letras completas al editar una canción. La letra se aplica al instante. Guarda los demás cambios por separado. Los botones de tema y del acuerdo se adaptan al espacio disponible."
            AppLanguage.En, AppLanguage.System -> "Swipe to compare full lyrics while editing a song. Lyrics apply immediately. Save other edits separately. Theme options and agreement buttons now fit the available space."
        }
        val previous = if (AppLanguage.isChinese(lang)) chineseNotes else englishNotes
        return listOf(
            VersionReleaseNote("v0.6.1", "2026-12-18", listOf(v061Sources, v061Menu)),
            VersionReleaseNote("v0.6.0", "2026-12-18", listOf(highlight, lyrics)),
        ) + previous
    }

    private val chineseNotes = listOf(
        VersionReleaseNote(
            version = "v0.5.1",
            date = "2026-12-18",
            highlights = listOf(
                "修复音源 A / B / C 榜单及搜索中部分受限曲目直接播放失败的问题：自动在同源站内检索完整可播替代版本，并移除跨源回落前 3 源截断与过严时长限制。",
                "新增设置页「在线播放音质」选项（默认中档高品 320k，可选标准 128k 或最高可用无损优先），下载弹窗严格按当前音源实际支持品质动态展示并供自由选择。",
                "优化设置页「历史版本记录」交互：默认折叠各版本卡片，点击任意版本平滑展开或收起详细记录。",
                "升级音源管理页一键刷新：同步自动更新所有远程/本地解析脚本、链接导入的自定义音源并清理直链缓存与熔断状态。",
            ),
        ),
        VersionReleaseNote(
            version = "v0.5.0",
            date = "2026-12-18",
            highlights = listOf(
                "强化首启与设置页同步的用户协议与免责声明（v5），明确非商业开源性质及第三方下载内容 24 小时自行删除要求。",
                "修复全屏与平板歌词页拖动松手不回正的问题（停稳 1.2 秒平滑回当前句），点击歌词精准跳播；新增歌词工作台（来源展示与逐曲 ±0.5s 时间轴偏移）。",
                "已匹配歌词与专辑封面迁入永久数据目录（自动无损迁移老缓存），常规清理缓存与系统清理均不删除；新增 100 MiB 临时缓存软上限与一键「仅离线模式」。",
                "新增「数据备份与恢复」独立页（SAF JSON 导出、SHA-256 校验、跨机曲目指纹匹配与合并/覆盖事务回滚）。",
                "本地音乐支持关联外部文件夹（不复制原文件）、重新扫描与短音频过滤（默认 < 30 秒，可选关/30s/60s），切回本地页自动静默刷新并修复自下载与外部下载曲目漏刷问题。",
                "修复首次单曲下载偶发提示「暂无可用直链」、点重试即成功的竞态与直链重复请求问题。",
                "优化歌单/榜单头部随机播放为纯图标强调色胶囊（彻底消除「随…」截断），净化在线榜单标题；悬浮定位准星与右侧细滚动条实现 1.2 秒同帧同步显隐。",
            ),
        ),
        VersionReleaseNote(
            version = "v0.4.1",
            date = "2026-12-18",
            highlights = listOf(
                "还原本地页并在自建歌单、我喜欢、最近播放与在线榜单详情统一配备右下角双主题悬浮定位准星，移除底部黑边。",
                "新增本地与已下载曲目无缝播放（Gapless）及 20 秒低频恢复检查点。",
                "将 100ms 播放进度流下沉至迷你条/播控/歌词叶组件，配合 120Hz 高刷窗口适配与封面双池缓存显著降低滑行重组。",
                "新增独立音频处理器的 ReplayGain 回放增益（支持 ID3/FLAC/M4A/Opus 标签、关/曲目/专辑模式、预放大与防削波）。",
            ),
        ),
        VersionReleaseNote(
            version = "v0.4.0",
            date = "2026-12-18",
            highlights = listOf(
                "上线持久化下载管理中心与前台保活服务，支持断点续传、多容器校验与零依赖 FLAC/MP3 标签写入。",
                "全站补齐单曲与人性化批量下载（搜索页/榜单/歌单/收藏多选与跨源补齐），已下载曲目优先零流量秒播。",
                "音源管理页支持解析脚本与曲库通道分区管理、自由开关与一键连接测试；完成 MIT 开源工程化与 16 KB 对齐规范。",
            ),
        ),
        VersionReleaseNote(
            version = "v0.3.2",
            date = "2026-12-17",
            highlights = listOf(
                "升级护眼 360ms 同步语义色渐变与柔化切歌动效，全站图标统一至 Lucide 线性体系。",
                "桌面悬浮歌词改为纯无底描边 5 色方案，并确保青律处于前台时自动隐藏不遮挡。",
            ),
        ),
        VersionReleaseNote(
            version = "v0.3.0",
            date = "2026-12-16",
            highlights = listOf(
                "上线无头兼容脚本运行时与多源匿名体系（音源 A~F、词库通道），支持六语种国际化界面与深浅双主题。",
                "支持外文歌词译文、注音分轨切换、锁屏与车载蓝牙单行歌词推送及多段硬件均衡器。",
            ),
        ),
        VersionReleaseNote(
            version = "v0.2.0",
            date = "2026-12-14",
            highlights = listOf(
                "完善本地曲库管理、自建歌单、我喜欢、播放队列重排、睡眠定时与本地曲目信息/歌词编辑。",
            ),
        ),
        VersionReleaseNote(
            version = "v0.1.0",
            date = "2026-12-10",
            highlights = listOf(
                "青律（Qinly）首个本地音频播放器基线发布：支持 Media3 后台播放、系统媒体控件与手机/平板自适应界面。",
            ),
        ),
    )

    private val englishNotes = listOf(
        VersionReleaseNote(
            version = "v0.5.1",
            date = "2026-12-18",
            highlights = listOf(
                "Fixed playback failures on restricted chart/search tracks across sources A/B/C with automatic same-source free full-track fallback and full cross-source channel resolution.",
                "Added Streaming Quality preference in Settings (default medium High 320k, optional Standard 128k or Highest lossless-first) and aligned Download quality tiers with each source's actual capabilities.",
                "Made Version History entries collapsed by default with smooth tap-to-expand cards.",
                "Upgraded Sources refresh button to auto-update remote/local parser scripts, link-imported v1 JSON sources, and reset cached stream links and circuit breakers.",
            ),
        ),
        VersionReleaseNote(
            version = "v0.5.0",
            date = "2026-12-18",
            highlights = listOf(
                "Strengthened user agreement & disclaimer (v5, synced in Settings) clarifying non-commercial open-source nature and 24-hour deletion for third-party downloads.",
                "Fixed lyrics auto-recentering after scrolling (1.2s smooth return to active line) and accurate tap-to-seek; added Lyrics Workbench with source display and per-track ±0.5s timing offset.",
                "Moved matched lyrics and album covers into permanent app storage (lossless auto-migration) so clearing cache preserves them; added 100 MiB temp cache soft limit and Offline-only mode.",
                "Added dedicated Backup & Restore screen (SAF JSON export, SHA-256 verification, cross-device track fingerprint matching, merge/overwrite rollback).",
                "Added external music folder linking without copying files, manual library rescan, short-audio filter (default <30s), and silent auto-refresh when returning to Local tab.",
                "Fixed first-attempt download link errors caused by preview double-fetching, script cold-start races, and disabled cross-source fallback.",
                "Updated playlist header shuffle button to a clean icon-only accent pill (never truncates), sanitized chart titles, and synced locate FAB with the thin scrollbar (1.2s).",
            ),
        ),
        VersionReleaseNote(
            version = "v0.4.1",
            date = "2026-12-18",
            highlights = listOf(
                "Restored floating locate-current FAB across Local, playlists, favorites, and charts with dual-theme styling and zero bottom bar gap.",
                "Added gapless playback for local/downloaded tracks, 120Hz display refresh preference, decoupled 100ms progress updates, and ReplayGain AudioProcessor.",
            ),
        ),
        VersionReleaseNote(
            version = "v0.4.0",
            date = "2026-12-18",
            highlights = listOf(
                "Added persistent Download Manager with foreground service, resumable transfers, FLAC/MP3 tagging, batch downloads, and offline playback priority for downloaded tracks.",
                "Organized source management into parser scripts & catalog channels with connection tests; completed MIT open-source setup and 16 KB page alignment.",
            ),
        ),
        VersionReleaseNote(
            version = "v0.3.2",
            date = "2026-12-17",
            highlights = listOf(
                "Added 360ms eye-friendly theme transitions, unified Lucide iconography, and clean borderless 5-color desktop lyrics hidden while Qinly is in foreground.",
            ),
        ),
        VersionReleaseNote(
            version = "v0.3.0",
            date = "2026-12-16",
            highlights = listOf(
                "Added headless compatible script runtime, 6-language UI, dual-track lyric translation/reading toggles, lock-screen/Bluetooth lyrics, and multi-band equalizer.",
            ),
        ),
        VersionReleaseNote(
            version = "v0.2.0",
            date = "2026-12-14",
            highlights = listOf(
                "Added custom playlists, favorites, queue reordering, sleep timer, and local track/lyrics editing.",
            ),
        ),
        VersionReleaseNote(
            version = "v0.1.0",
            date = "2026-12-10",
            highlights = listOf(
                "Initial Qinly baseline: Media3 background playback, system media controls, and phone/tablet adaptive layouts.",
            ),
        ),
    )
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
