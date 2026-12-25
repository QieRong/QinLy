package com.qinly.music.data

import com.qinly.music.playback.LxInitReport
import java.security.MessageDigest

/**
 * 预置远程解析源扩展点。
 * 公开版本不内置任何第三方脚本入口与摘要，所有外部解析脚本均由用户自行导入。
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

/** 仅返回用户自行导入的解析脚本列表。 */
internal val MusicSourceSelection.visibleResolvers: List<LxSourceEntry>
    get() = lxSources.filter { PresetResolver.find(it.id) == null }

internal fun MusicSourceSelection.withoutResolver(id: String): MusicSourceSelection = copy(
    lxSources = lxSources.filterNot { it.id == id },
    enabledBuiltins = enabledBuiltins - id,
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
        enabledBuiltins = if (activate) enabledBuiltins + entry.id else enabledBuiltins,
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
        MusicSourceSelection.ALL_PLATFORMS.any { it.platformCode.equals(p, ignoreCase = true) }
    }

internal enum class ResolverResult { Ready, Offline, Unavailable, Changed, Invalid, Busy, QuotaFull }
