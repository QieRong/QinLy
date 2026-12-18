package com.qinly.music.data

import com.qinly.music.playback.LxInitReport
import java.security.MessageDigest

/**
 * 可选预置远程外部音源注册表（公开开源版本默认留空，不内置任何第三方脚本地址与摘要）。
 * 外部音源统一由用户在应用内通过链接或本机文件自行导入与管理。
 */
internal enum class PresetResolver(val url: String, private val digest: String) {
    ;

    val id: String = LxSourceStore.stableId(url, "")
    val entry: LxSourceEntry = LxSourceEntry(id = id, name = name, sourceUrl = url)

    fun accepts(bytes: ByteArray): Boolean =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) } == digest

    companion object {
        fun find(id: String): PresetResolver? = entries.firstOrNull { it.id == id }
    }
}

/** 列表占位只用于显示，不能写进已安装列表，也不能凭推测开启曲库。 */
internal val MusicSourceSelection.visibleResolvers: List<LxSourceEntry>
    get() = buildList {
        for (preset in PresetResolver.entries) {
            if (preset.id !in deletedBuiltins) add(lxSources.firstOrNull { it.id == preset.id } ?: preset.entry)
        }
        addAll(lxSources.filter { PresetResolver.find(it.id) == null })
    }

internal fun MusicSourceSelection.withoutResolver(id: String): MusicSourceSelection = copy(
    lxSources = lxSources.filterNot { it.id == id },
    activeLxSourceId = activeLxSourceId.takeUnless { it == id },
    deletedBuiltins = if (PresetResolver.find(id) == null) deletedBuiltins else deletedBuiltins + id,
    loadingResolverId = loadingResolverId.takeUnless { it == id },
)

internal fun MusicSourceSelection.withResolver(entry: LxSourceEntry, activate: Boolean): MusicSourceSelection {
    val entries = if (lxSources.any { it.id == entry.id }) {
        lxSources.map { if (it.id == entry.id) entry else it }
    } else lxSources + entry
    val next = copy(
        lxSources = entries,
        activeLxSourceId = if (activate) entry.id else activeLxSourceId,
        deletedBuiltins = deletedBuiltins - entry.id,
    )
    if (!activate) return next
    val channel = next.activeSearchSources.firstOrNull { it.platformCode?.let(entry::supportsPlatform) == true }
    return if (next.selected?.platformCode?.let(entry::supportsPlatform) == true || channel == null) next
    else next.copy(selectedId = channel.id)
}

internal fun LxInitReport.canResolvePreset(): Boolean =
    ok && "musicUrl" in actions && platforms.any { p ->
        MusicSourceSelection.ALL_BUILTINS.any { it.platformCode.equals(p, ignoreCase = true) }
    }

internal enum class ResolverResult { Ready, Offline, Unavailable, Changed, Invalid, Busy }
