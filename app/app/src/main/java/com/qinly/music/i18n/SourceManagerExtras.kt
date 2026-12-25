package com.qinly.music.i18n

/** 音源管理页单层列表、筛选、启用名额与详情弹窗的六语种文案（零商业平台名、零技术分组词）。 */
internal data class SourceManagerExtras(
    val filterSources: String,
    val filterHint: String,
    val noFilteredSources: String,
    val emptySourcesTitle: String,
    val emptySourcesHint: String,
    val details: String,
    val versionLabel: String,
    val authorLabel: String,
    val hostLabel: String,
    val descriptionLabel: String,
    val noExtraDetails: String,
    val openExtensionsHeading: String,
    val openExtensionDetail: String,
    val enabledQuotaLabel: (Int, Int) -> String,
    val filterAll: String,
    val filterEnabled: String,
    val filterDisabled: String,
    val legacyQuotaAdjusted: (Int) -> String,
    val searchableRequiredHint: String,
    val pluginExtensionsHeading: String,
    val pluginExtensionDetail: String,
    val presetPluginLabel: (String) -> String,
    val collectionImported: (imported: Int, updated: Int, skipped: Int) -> String,
)

internal val AppStrings.sourceManagerExtras: SourceManagerExtras
    get() = when (this) {
        ZhStrings -> SourceManagerExtras(
            filterSources = "筛选音源",
            filterHint = "输入音源名称筛选",
            noFilteredSources = "没有匹配的音源",
            emptySourcesTitle = "暂无可用音源",
            emptySourcesHint = "导入音源或恢复默认音源后即可使用",
            details = "详情",
            versionLabel = "版本",
            authorLabel = "作者",
            hostLabel = "来源",
            descriptionLabel = "简介",
            noExtraDetails = "暂无更多版本信息",
            openExtensionsHeading = "开放扩展音源",
            openExtensionDetail = "开放公共音频目录，默认关闭；开启后可搜索、试听与下载。",
            enabledQuotaLabel = { used, max -> "已启用 $used/$max" },
            filterAll = "全部",
            filterEnabled = "已启用",
            filterDisabled = "未启用",
            legacyQuotaAdjusted = { count -> "原有启用项超出 10 个上限，已保留全部配置并自动关闭 $count 项，可随时重新选择。" },
            searchableRequiredHint = "当前仅启用了解析脚本，请再开启一个可搜索曲库",
            pluginExtensionsHeading = "扩展插件音源",
            pluginExtensionDetail = "CommonJS 扩展插件，默认关闭；首次开启时按需下载并校验摘要。",
            presetPluginLabel = { code -> "插件源 $code" },
            collectionImported = { imp, upd, skip ->
                buildList {
                    if (imp > 0) add("新增 $imp 项")
                    if (upd > 0) add("更新 $upd 项")
                    if (skip > 0) add("跳过重复 $skip 项")
                }.joinToString("，").ifEmpty { "已完成导入" } + "（默认关闭）"
            },
        )
        ZhHantStrings -> SourceManagerExtras(
            filterSources = "篩選音源",
            filterHint = "輸入音源名稱篩選",
            noFilteredSources = "沒有符合的音源",
            emptySourcesTitle = "暫無可用音源",
            emptySourcesHint = "匯入音源或恢復預設音源後即可使用",
            details = "詳情",
            versionLabel = "版本",
            authorLabel = "作者",
            hostLabel = "來源",
            descriptionLabel = "簡介",
            noExtraDetails = "暫無更多版本資訊",
            openExtensionsHeading = "開放擴展音源",
            openExtensionDetail = "開放公共音訊目錄，預設關閉；開啟後可搜尋、試聽與下載。",
            enabledQuotaLabel = { used, max -> "已啟用 $used/$max" },
            filterAll = "全部",
            filterEnabled = "已啟用",
            filterDisabled = "未啟用",
            legacyQuotaAdjusted = { count -> "原有啟用項超出 10 個上限，已保留全部設定並自動關閉 $count 項，可隨時重新選擇。" },
            searchableRequiredHint = "目前僅啟用了解析指令碼，請再開啟一個可搜尋曲庫",
            pluginExtensionsHeading = "擴展外掛音源",
            pluginExtensionDetail = "CommonJS 擴展外掛，預設關閉；首次開啟時按需下載並校驗摘要。",
            presetPluginLabel = { code -> "外掛源 $code" },
            collectionImported = { imp, upd, skip ->
                buildList {
                    if (imp > 0) add("新增 $imp 項")
                    if (upd > 0) add("更新 $upd 項")
                    if (skip > 0) add("略過重複 $skip 項")
                }.joinToString("，").ifEmpty { "已完成匯入" } + "（預設關閉）"
            },
        )
        JaStrings -> SourceManagerExtras(
            filterSources = "ソースを絞り込む",
            filterHint = "ソース名で絞り込む",
            noFilteredSources = "一致するソースがありません",
            emptySourcesTitle = "利用可能なソースがありません",
            emptySourcesHint = "ソースを取り込むか、既定のソースを復元してください",
            details = "詳細",
            versionLabel = "バージョン",
            authorLabel = "作成者",
            hostLabel = "提供元",
            descriptionLabel = "説明",
            noExtraDetails = "追加のバージョン情報はありません",
            openExtensionsHeading = "オープン拡張音源",
            openExtensionDetail = "公開オーディオカタログ。既定でオフ、オンにすると検索・再生・保存できます。",
            enabledQuotaLabel = { used, max -> "有効 $used/$max" },
            filterAll = "すべて",
            filterEnabled = "有効",
            filterDisabled = "無効",
            legacyQuotaAdjusted = { count -> "有効数が上限 10 件を超えていたため、設定を保持したまま $count 件をオフにしました。" },
            searchableRequiredHint = "解析スクリプトのみ有効です。検索可能なカタログを 1 つ以上オンにしてください",
            pluginExtensionsHeading = "拡張プラグイン音源",
            pluginExtensionDetail = "CommonJS 拡張プラグイン。既定でオフ、初回オン時に取得しハッシュ検証します。",
            presetPluginLabel = { code -> "プラグイン $code" },
            collectionImported = { imp, upd, skip ->
                "新規 $imp 件・更新 $upd 件・重複除外 $skip 件（既定オフ）"
            },
        )
        KoStrings -> SourceManagerExtras(
            filterSources = "소스 필터",
            filterHint = "소스 이름으로 필터링",
            noFilteredSources = "일치하는 소스가 없습니다",
            emptySourcesTitle = "사용 가능한 소스가 없습니다",
            emptySourcesHint = "소스를 가져오거나 기본 소스를 복원해 주세요",
            details = "상세 정보",
            versionLabel = "버전",
            authorLabel = "작성자",
            hostLabel = "출처",
            descriptionLabel = "설명",
            noExtraDetails = "추가 버전 정보가 없습니다",
            openExtensionsHeading = "오픈 확장 음원",
            openExtensionDetail = "공개 오디오 카탈로그입니다. 기본 비활성화되며 켜면 검색·재생·다운로드할 수 있습니다.",
            enabledQuotaLabel = { used, max -> "활성 $used/$max" },
            filterAll = "전체",
            filterEnabled = "활성",
            filterDisabled = "비활성",
            legacyQuotaAdjusted = { count -> "기존 활성 항목이 10개를 초과해 모든 설정을 유지한 채 ${count}개를 껐습니다." },
            searchableRequiredHint = "해석 스크립트만 켜져 있습니다. 검색 가능한 카탈로그를 하나 이상 켜주세요",
            pluginExtensionsHeading = "확장 플러그인 음원",
            pluginExtensionDetail = "CommonJS 확장 플러그인입니다. 기본 비활성화되며 처음 켤 때 검증 후 불러옵니다.",
            presetPluginLabel = { code -> "플러그인 $code" },
            collectionImported = { imp, upd, skip ->
                "추가 ${imp}개 · 업데이트 ${upd}개 · 중복 제외 ${skip}개 (기본 꺼짐)"
            },
        )
        EsStrings -> SourceManagerExtras(
            filterSources = "Filtrar fuentes",
            filterHint = "Filtrar por nombre",
            noFilteredSources = "No hay fuentes coincidentes",
            emptySourcesTitle = "No hay fuentes disponibles",
            emptySourcesHint = "Importa una fuente o restaura las predeterminadas",
            details = "Detalles",
            versionLabel = "Versión",
            authorLabel = "Autor",
            hostLabel = "Origen",
            descriptionLabel = "Descripción",
            noExtraDetails = "Sin información adicional de versión",
            openExtensionsHeading = "Fuentes abiertas",
            openExtensionDetail = "Catálogo público de audio, desactivado por defecto; actívalo para buscar, reproducir y descargar.",
            enabledQuotaLabel = { used, max -> "Activas $used/$max" },
            filterAll = "Todas",
            filterEnabled = "Activas",
            filterDisabled = "Inactivas",
            legacyQuotaAdjusted = { count -> "Había más de 10 fuentes activas; se conservaron todas y se desactivaron $count." },
            searchableRequiredHint = "Solo hay scripts activos; activa también un catálogo buscable",
            pluginExtensionsHeading = "Complementos de audio",
            pluginExtensionDetail = "Complementos CommonJS desactivados por defecto; se descargan y verifican al activarlos.",
            presetPluginLabel = { code -> "Complemento $code" },
            collectionImported = { imp, upd, skip ->
                "$imp nuevos, $upd actualizados, $skip duplicados (desactivados)"
            },
        )
        else -> SourceManagerExtras(
            filterSources = "Filter sources",
            filterHint = "Filter by name",
            noFilteredSources = "No matching sources",
            emptySourcesTitle = "No sources available",
            emptySourcesHint = "Import a source or restore the defaults to get started",
            details = "Details",
            versionLabel = "Version",
            authorLabel = "Author",
            hostLabel = "Host",
            descriptionLabel = "Description",
            noExtraDetails = "No additional version details",
            openExtensionsHeading = "Open catalog",
            openExtensionDetail = "Public audio catalog, off by default; enable to search, stream, and download.",
            enabledQuotaLabel = { used, max -> "Enabled $used/$max" },
            filterAll = "All",
            filterEnabled = "Enabled",
            filterDisabled = "Disabled",
            legacyQuotaAdjusted = { count -> "More than 10 sources were enabled. All configs were kept and $count were turned off." },
            searchableRequiredHint = "Only resolver scripts are enabled — enable a searchable catalog too",
            pluginExtensionsHeading = "Extension plugins",
            pluginExtensionDetail = "CommonJS audio plugins, off by default; fetched and verified on first enable.",
            presetPluginLabel = { code -> "Plugin $code" },
            collectionImported = { imp, upd, skip ->
                "$imp added, $upd updated, $skip duplicate skipped (off by default)"
            },
        )
    }
