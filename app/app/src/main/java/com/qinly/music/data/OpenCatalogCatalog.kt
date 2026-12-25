package com.qinly.music.data

/**
 * 公开开放/CC 扩展音源只读目录（延续匿名代号 G/H，默认全关、可删可恢复、不占 10 个用户导入名额）。
 * 仅收录经本机隔离实测证实且为官方公开 JSON API 的免密钥源；UI 与详情严禁展示真实平台名或域名。
 */
internal object OpenCatalogCatalog {
    const val ID_PREFIX = "open:"

    val OPEN_G = MusicSourceConfig(
        id = "open:g",
        name = "G",
        origin = "https://api.audius.co",
        searchPath = "/v1/tracks/search",
        playPath = "/v1/tracks",
        downloadPath = "/v1/tracks",
        recordingPath = null,
    )

    val OPEN_H = MusicSourceConfig(
        id = "open:h",
        name = "H",
        origin = "https://ccmixter.org",
        searchPath = "/api/query",
        playPath = "/api/query",
        downloadPath = "/api/query",
        recordingPath = null,
    )

    val ALL_OPEN_SOURCES: List<MusicSourceConfig> = listOf(OPEN_G, OPEN_H)

    /** 供无名自定义导入源避让的保留代号集合，防止撞名。 */
    val reservedNames: Set<String> = ALL_OPEN_SOURCES.map { "音源 ${it.name}" }.toSet()

    fun findById(id: String): MusicSourceConfig? = ALL_OPEN_SOURCES.firstOrNull { it.id == id }

    fun displayCodeOf(id: String): String? = findById(id)?.name
}

internal val MusicSourceConfig.isOpenExtension: Boolean
    get() = id.startsWith(OpenCatalogCatalog.ID_PREFIX)

/** 设置页中可见的公开扩展音源（已删除的不展示；全部默认关闭）。 */
internal val MusicSourceSelection.visibleOpenSources: List<MusicSourceConfig>
    get() = OpenCatalogCatalog.ALL_OPEN_SOURCES.filterNot { it.id in deletedBuiltins }

/** 音源管理页「独立扩展音源分组」副卡条目。 */
internal val MusicSourceSelection.openSourceOptions: List<SourceOption>
    get() = visibleOpenSources.map { cfg ->
        SourceOption(
            key = cfg.id,
            enabled = isBuiltinEnabled(cfg.id),
            config = cfg,
            ordinal = 1,
        )
    }
