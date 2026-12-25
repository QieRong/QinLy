package com.qinly.music.data

internal data class MusicSourceSelection(
    val configs: List<MusicSourceConfig> = emptyList(),
    val selectedId: String? = null,
    val enabledBuiltins: Set<String> = emptySet(),
    val deletedBuiltins: Set<String> = emptySet(),
    val disabledUnlockedBuiltins: Set<String> = emptySet(),
    val lxSources: List<LxSourceEntry> = emptyList(),
    val activeLxSourceId: String? = null,
    val loadingResolverId: String? = null,
    val mfPlugins: List<MusicFreePluginEntry> = emptyList(),
) {
    /** 当前激活的洛雪 JS 音源（仅单选激活，确保解析链路确定、无盲目并发风暴）。 */
    val activeLxSource: LxSourceEntry?
        get() = lxSources.firstOrNull { it.id == activeLxSourceId }

    /** 设置页中可见的自带音源（已删除的不展示；全部默认关闭）。 */
    val visibleBuiltins: List<MusicSourceConfig>
        get() = ALL_BUILTINS.filterNot { it.id in deletedBuiltins }

    /** v0.6.1：不再由外部源自动额外解锁 E/F 通道，默认通道固定为自带 A~D，其余音源由用户自增导入。 */
    val unlockedExtraChannels: List<MusicSourceConfig>
        get() = emptyList()

    /** 音源管理页默认通道列表：固定按 A → B → C → D 顺序展示。 */
    val visibleCatalogChannels: List<MusicSourceConfig>
        get() = visibleBuiltins

    /**
     * 搜索页当前可用的全部可搜索曲库源（严格从显式开关集合推导，脚本绝不隐式放开已关闭或已删除的自带曲库）：
     * 1. 用户显式开启的自带默认通道（A~D）；
     * 2. 用户导入且显式开启的自定义 v1 JSON 源；
     * 3. 用户显式开启的公开扩展音源（G/H）。
     */
    val activeSearchSources: List<MusicSourceConfig>
        get() {
            val out = linkedMapOf<String, MusicSourceConfig>()
            for (cfg in ALL_BUILTINS) {
                if (cfg.id !in deletedBuiltins && cfg.id in enabledBuiltins) out[cfg.id] = cfg
            }
            configs.filterNot { it.id in disabledUnlockedBuiltins }.forEach { out[it.id] = it }
            for (cfg in visibleOpenSources) {
                if (cfg.id in enabledBuiltins) out[cfg.id] = cfg
            }
            for (plugin in visibleMusicFreePlugins) {
                if (plugin.id in enabledBuiltins && plugin.id !in deletedBuiltins) {
                    out[plugin.id] = plugin.toSourceConfig()
                }
            }
            return out.values.toList()
        }

    /** 兼容既有字段：返回当前可检索音源集合。 */
    val available: List<MusicSourceConfig> get() = activeSearchSources

    /** 是否至少开启了一个可搜索在线曲库源。 */
    val hasAnyOnlineSource: Boolean get() = activeSearchSources.isNotEmpty()

    /** 当前搜索页选中的可搜索音源配置（无任何启用可搜索曲库时为 null）。 */
    val selected: MusicSourceConfig?
        get() = activeSearchSources.firstOrNull { it.id == selectedId } ?: activeSearchSources.firstOrNull()

    fun isBuiltinEnabled(id: String): Boolean = id in enabledBuiltins && id !in deletedBuiltins

    /** 通道是否在搜索页处于显式开启态（严格按显式开关判定，不再凭解析脚本隐式复活已关曲库）。 */
    fun isChannelEnabled(cfg: MusicSourceConfig): Boolean {
        if (cfg.isOpenExtension || cfg.isMusicFreePlugin) return isBuiltinEnabled(cfg.id)
        if (!cfg.isBuiltin) return cfg.id !in disabledUnlockedBuiltins && configs.any { it.id == cfg.id }
        return isBuiltinEnabled(cfg.id)
    }

    companion object {
        private const val PLACEHOLDER_ORIGIN = "https://example.invalid"

        // 仅保留协议层槽位定义（占位地址），公开版本不内置任何商业音乐平台接口。
        val KUWO = MusicSourceConfig("builtin:kuwo", "A", PLACEHOLDER_ORIGIN, "/search", "/play", "/download", null)
        val NET_EASE = MusicSourceConfig("builtin:netease", "B", PLACEHOLDER_ORIGIN, "/search", "/play", "/download", null)
        val KUGOU = MusicSourceConfig("builtin:kugou", "C", PLACEHOLDER_ORIGIN, "/search", "/play", "/download", null)
        val FIVESING = MusicSourceConfig("builtin:fivesing", "D", PLACEHOLDER_ORIGIN, "/search", "/play", "/download", null)
        val QQ = MusicSourceConfig("builtin:qq", "E", PLACEHOLDER_ORIGIN, "/search", "/play", null, null)
        val MIGU = MusicSourceConfig("builtin:migu", "F", PLACEHOLDER_ORIGIN, "/search", "/play", null, null)

        /** 公开版本内置自带源为空，所有在线源均由用户按协议自行导入或显式开启公开扩展源。 */
        val ALL_BUILTINS: List<MusicSourceConfig> = emptyList()

        /** 保留协议层通道代号映射，供导入兼容脚本与历史曲目 ID 解析使用。 */
        val ALL_PLATFORMS: List<MusicSourceConfig> = listOf(KUWO, NET_EASE, KUGOU, FIVESING, QQ, MIGU)

        fun builtinForPlatform(platform: String): MusicSourceConfig? = when (platform.lowercase()) {
            "kw" -> KUWO
            "wy" -> NET_EASE
            "tx", "qq" -> QQ
            "kg" -> KUGOU
            "mg" -> MIGU
            "orig" -> FIVESING
            else -> null
        }

        /** 将兼容脚本声明的通道代号规范化为字母序标签。 */
        fun orderedDisplayCodes(platforms: List<String>): List<String> {
            val normalized = platforms.mapNotNull { builtinForPlatform(it)?.id }.toSet()
            return ALL_PLATFORMS.filter { it.id in normalized }.map { it.displayCode }
        }
    }
}
