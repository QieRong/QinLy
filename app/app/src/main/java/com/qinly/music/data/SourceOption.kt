package com.qinly.music.data

internal const val MAX_USER_SOURCES = 10

internal val MusicSourceSelection.userScriptCount: Int
    get() = lxSources.count { PresetResolver.find(it.id) == null }

internal fun MusicSourceSelection.acceptsScript(id: String): Boolean =
    PresetResolver.find(id) != null || lxSources.any { it.id == id } ||
        configs.size + userScriptCount < MAX_USER_SOURCES

/** 导入时固定无名项的显示名，删除前项不会让其余项改号。 */
internal fun MusicSourceSelection.nextSourceName(): String {
    val used = (configs.map { it.name } + lxSources.map { it.name }).toSet()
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
)

/** 管理与搜索共用顺序，脚本的兼容曲库只供内部路由。 */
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
            add(SourceOption(r.id, r.id == activeLxSourceId || r.id in enabledBuiltins,
                resolver = r, ordinal = ordinal(r.name)))
        }
        for (c in configs) {
            add(SourceOption(c.id, c.id !in disabledUnlockedBuiltins, config = c, ordinal = ordinal(c.name)))
        }
    }

internal val MusicSourceSelection.selectedOptionKey: String?
    get() = activeLxSource?.id ?: selected?.id

/** 快速切换原子提交，管理页可以启用多项，搜索页只激活一项。 */
internal fun MusicSourceSelection.changeOption(key: String, enabled: Boolean, select: Boolean): MusicSourceSelection {
    val option = sourceOptions.find { it.key == key } ?: return this
    if (select && !option.enabled) return this
    val script = option.resolver
    val enableSet = activeLxSourceId?.let { enabledBuiltins + it } ?: enabledBuiltins
    val next = copy(
        enabledBuiltins = when {
            option.config?.isBuiltin == false -> enableSet
            enabled -> enableSet + key
            else -> enableSet - key
        },
        disabledUnlockedBuiltins = when {
            option.config?.isBuiltin != false -> disabledUnlockedBuiltins - key
            enabled -> disabledUnlockedBuiltins - key
            else -> disabledUnlockedBuiltins + key
        },
        activeLxSourceId = activeLxSourceId.takeUnless { it == key && !enabled },
    )
    if (!enabled) return next
    if (script != null) {
        if (lxSources.none { it.id == key }) return this
        return next.withResolver(script, activate = true)
    }
    return if (select || selected == null) next.copy(selectedId = key, activeLxSourceId = null) else next
}
