package com.qinly.music.data

/** 全类型（自带、开放扩展、预置与自导）共用最多 10 个独立启用名额；导入条数不限。 */
internal const val MAX_ENABLED_SOURCES = 10
internal const val MAX_USER_SOURCES = MAX_ENABLED_SOURCES

internal val MusicSourceSelection.userScriptCount: Int
    get() = lxSources.count { PresetResolver.find(it.id) == null }

/** D2：导入与保存不按条数拒绝，恒返回 true（仍受单文件体积与格式校验约束）。 */
internal fun MusicSourceSelection.acceptsScript(id: String): Boolean = true

/** 导入时固定无名项的显示名，跳过公开扩展源保留代号，删除前项不会让其余项改号。 */
internal fun MusicSourceSelection.nextSourceName(): String {
    val used = (configs.map { it.name } + lxSources.map { it.name } + OpenCatalogCatalog.reservedNames).toSet()
    val single = ('E'..'Z').asSequence().map { "音源 $it" }
    val double = ('A'..'Z').asSequence().flatMap { a -> ('A'..'Z').asSequence().map { b -> "音源 $a$b" } }
    return (single + double).firstOrNull { it !in used }
        ?: generateSequence(1) { it + 1 }.map { "音源 #$it" }.first { it !in used }
}

internal data class SourceOption(
    val key: String,
    val enabled: Boolean,
    val config: MusicSourceConfig? = null,
    val resolver: LxSourceEntry? = null,
    val ordinal: Int = 1,
    val plugin: MusicFreePluginEntry? = null,
) {
    val isSearchable: Boolean get() = config != null
}

internal data class SourceChangeResult(
    val selection: MusicSourceSelection,
    val quotaBlocked: Boolean = false,
)

internal data class QuotaReconcileResult(
    val selection: MusicSourceSelection,
    val disabledExcessKeys: List<String>,
    val originalEnabledKeys: Set<String>,
)

/** 管理与搜索共用顺序，同一脚本合集（支持多平台）只占 1 个独立开关。 */
internal val MusicSourceSelection.sourceOptions: List<SourceOption>
    get() = buildList {
        val counts = mutableMapOf<String, Int>()
        fun ordinal(name: String): Int {
            val key = name.trim().lowercase()
            val n = (counts[key] ?: 0) + 1
            counts[key] = n
            return n
        }
        for (c in visibleBuiltins) {
            add(SourceOption(c.id, isBuiltinEnabled(c.id), config = c, ordinal = ordinal("音源 " + c.displayCode)))
        }
        for (r in visibleResolvers) {
            add(
                SourceOption(
                    key = r.id,
                    enabled = (r.id == activeLxSourceId || r.id in enabledBuiltins) && r.id !in deletedBuiltins,
                    resolver = r,
                    ordinal = ordinal(r.name),
                ),
            )
        }
        for (c in configs) {
            add(SourceOption(c.id, c.id !in disabledUnlockedBuiltins, config = c, ordinal = ordinal(c.name)))
        }
    }

/** 扩展插件（含 18 个默认关闭预置与用户合集/单体导入）独立分组，启用项共享 10 名额且可搜索。 */
internal val MusicSourceSelection.musicFreeSourceOptions: List<SourceOption>
    get() = visibleMusicFreePlugins.map { entry ->
        SourceOption(
            key = entry.id,
            enabled = entry.id in enabledBuiltins && entry.id !in deletedBuiltins,
            config = entry.toSourceConfig(),
            plugin = entry,
        )
    }

/** 主列表、开放扩展与扩展插件分组的合并视图，供名额统计、搜索选源与管理页筛选共用。 */
internal val MusicSourceSelection.allSourceOptions: List<SourceOption>
    get() = sourceOptions + openSourceOptions + musicFreeSourceOptions

/** 搜索菜单仅列出已启用且具备搜索能力的曲库项（解析脚本单列于管理页，不再冒充搜索曲库）。 */
internal val MusicSourceSelection.searchableSourceOptions: List<SourceOption>
    get() = allSourceOptions.filter { it.enabled && it.isSearchable }

/** 当前所有独立启用开关的稳定唯一键集合（全类型合一，按 key 去重，合集容器不额外计数）。 */
internal val MusicSourceSelection.enabledSourceKeys: Set<String>
    get() = allSourceOptions.filter { it.enabled }.mapTo(linkedSetOf()) { it.key }

internal val MusicSourceSelection.enabledSourceCount: Int
    get() = enabledSourceKeys.size

internal fun MusicSourceSelection.canEnableSource(key: String): Boolean =
    key in enabledSourceKeys || enabledSourceCount < MAX_ENABLED_SOURCES

/** 评审 13：搜索框始终展示实际接收关键词的可搜索曲库，不再被解析脚本覆盖。 */
internal val MusicSourceSelection.selectedOptionKey: String?
    get() = selected?.id

/**
 * 兼容旧版超过 10 个启用项的状态：
 * - 保留全部原始配置与原始启用快照，不悄悄丢配置；
 * - 优先保留当前选中曲库 `selectedId` 与当前解析器 `activeLxSourceId`，其余按稳定显示顺序保留至 10 项；
 * - 重复调用幂等，结果一致。
 */
internal fun MusicSourceSelection.reconcileLegacyEnabledQuota(
    maxEnabled: Int = MAX_ENABLED_SOURCES,
): QuotaReconcileResult {
    val enabledOptions = allSourceOptions.filter { it.enabled }
    val originalKeys = enabledOptions.mapTo(linkedSetOf()) { it.key }
    if (enabledOptions.size <= maxEnabled) {
        return QuotaReconcileResult(this, emptyList(), originalKeys)
    }
    val kept = linkedSetOf<String>()
    selected?.id?.takeIf { it in originalKeys }?.let { kept += it }
    activeLxSource?.id?.takeIf { it in originalKeys && kept.size < maxEnabled }?.let { kept += it }
    for (opt in enabledOptions) {
        if (kept.size >= maxEnabled) break
        kept += opt.key
    }
    val disabledExcess = enabledOptions.map { it.key }.filterNot { it in kept }
    var current = this
    for (excessKey in disabledExcess) {
        current = current.changeOptionWithQuota(excessKey, enabled = false, select = false).selection
    }
    return QuotaReconcileResult(current, disabledExcess, originalKeys)
}

/** 带 10 名额原子校验的开关切换（并发写入口统一走此纯函数，绝不暗换已有启用项）。 */
internal fun MusicSourceSelection.changeOptionWithQuota(
    key: String,
    enabled: Boolean,
    select: Boolean,
): SourceChangeResult {
    val option = allSourceOptions.find { it.key == key } ?: return SourceChangeResult(this)
    if (select && !option.enabled) return SourceChangeResult(this)
    if (enabled && !option.enabled && !canEnableSource(key)) {
        return SourceChangeResult(this, quotaBlocked = true)
    }
    val script = option.resolver
    val isCustomV1 = option.config?.let { !it.isBuiltin && !it.isOpenExtension && !it.isMusicFreePlugin } == true
    val baseEnabled = activeLxSourceId?.let { enabledBuiltins + it } ?: enabledBuiltins
    val nextEnabled = when {
        isCustomV1 -> baseEnabled
        enabled -> baseEnabled + key
        else -> baseEnabled - key
    }
    val nextDisabled = when {
        !isCustomV1 -> disabledUnlockedBuiltins - key
        enabled -> disabledUnlockedBuiltins - key
        else -> disabledUnlockedBuiltins + key
    }
    // 关闭当前解析器时若还有其他已启用脚本则切到最靠前的已启用脚本，否则置 null；启用某脚本时将其设为唯一当前解析器。
    val nextActiveLx = when {
        script != null && enabled -> if (lxSources.any { it.id == key }) key else activeLxSourceId
        script != null && !enabled && activeLxSourceId == key ->
            lxSources.firstOrNull { it.id != key && it.id in nextEnabled && it.id !in deletedBuiltins }?.id
        else -> activeLxSourceId
    }
    val next = copy(
        enabledBuiltins = nextEnabled - deletedBuiltins,
        disabledUnlockedBuiltins = nextDisabled,
        activeLxSourceId = nextActiveLx,
    )
    if (!enabled) {
        val fixedSelected = if (next.selectedId == key) next.activeSearchSources.firstOrNull()?.id else next.selectedId
        return SourceChangeResult(next.copy(selectedId = fixedSelected))
    }
    if (script != null) {
        if (lxSources.none { it.id == key }) return SourceChangeResult(this)
        return SourceChangeResult(next.withResolver(script, activate = true))
    }
    val nextSelected = if (select || next.selected == null) key else next.selectedId
    return SourceChangeResult(next.copy(selectedId = nextSelected))
}

/** 兼容既有调用签名：若被 10 名额拦下则返回原选择不变。 */
internal fun MusicSourceSelection.changeOption(key: String, enabled: Boolean, select: Boolean): MusicSourceSelection =
    changeOptionWithQuota(key, enabled, select).selection
