package com.qinly.music.i18n

/** 音源管理页单层列表、筛选与详情弹窗的六语种文案（零商业平台名、零技术分组词）。 */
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
        )
    }
