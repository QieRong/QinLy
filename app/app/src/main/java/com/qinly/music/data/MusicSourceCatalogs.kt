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
) {
    /** 当前激活的兼容解析脚本（仅单选激活）。 */
    val activeLxSource: LxSourceEntry?
        get() = lxSources.firstOrNull { it.id == activeLxSourceId }

    /** 公开版本不内置任何商业平台通道，默认返回空列表。 */
    val visibleBuiltins: List<MusicSourceConfig>
        get() = ALL_BUILTINS.filterNot { it.id in deletedBuiltins }

    val unlockedExtraChannels: List<MusicSourceConfig>
        get() = emptyList()

    val visibleCatalogChannels: List<MusicSourceConfig>
        get() = visibleBuiltins

    /** 搜索页当前可用的全部自定义曲库源。 */
    val activeSearchSources: List<MusicSourceConfig>
        get() {
            val out = linkedMapOf<String, MusicSourceConfig>()
            val lx = activeLxSource
            for (cfg in ALL_BUILTINS) {
                val lxSupported = lx != null && cfg.platformCode?.let(lx::supportsPlatform) == true
                val include = (cfg.id !in deletedBuiltins && cfg.id in enabledBuiltins) ||
                    (lxSupported && cfg.id !in disabledUnlockedBuiltins)
                if (include) out[cfg.id] = cfg
            }
            configs.filterNot { it.id in disabledUnlockedBuiltins }.forEach { out[it.id] = it }
            return out.values.toList()
        }

    /** 兼容既有字段：返回当前可检索音源集合。 */
    val available: List<MusicSourceConfig> get() = activeSearchSources

    /** 是否至少开启了一个用户导入音源。 */
    val hasAnyOnlineSource: Boolean get() = activeSearchSources.isNotEmpty()

    /** 当前搜索页选中的音源配置（无任何启用源时为 null）。 */
    val selected: MusicSourceConfig?
        get() = activeSearchSources.firstOrNull { it.id == selectedId } ?: activeSearchSources.firstOrNull()

    fun isBuiltinEnabled(id: String): Boolean = id in enabledBuiltins && id !in deletedBuiltins

    fun isChannelEnabled(cfg: MusicSourceConfig): Boolean {
        val isBase = ALL_BUILTINS.any { it.id == cfg.id }
        val lxSupported = activeLxSource?.let { lx -> cfg.platformCode?.let(lx::supportsPlatform) == true } == true
        return if (isBase) {
            isBuiltinEnabled(cfg.id) || (lxSupported && cfg.id !in disabledUnlockedBuiltins)
        } else {
            lxSupported && cfg.id !in disabledUnlockedBuiltins
        }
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

        /** 公开版本内置自带源为空，所有在线源均由用户按协议自行导入。 */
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
