package com.qinly.music.data

import android.content.Context
import com.qinly.music.playback.MusicFreeJsEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 合集批量导入结果统计（合集容器本身不占 10 个独立启用名额，新导入插件一律默认关闭）。 */
internal data class CollectionImportSummary(
    val imported: Int,
    val updated: Int,
    val skippedDuplicate: Int,
    val totalInManifest: Int,
)

/**
 * 扩展插件（MusicFree 协议）的合集解析导入、单体脚本导入与预置插件按需安装协调器。
 * 拆分自 [MusicSourcePrefs]，避免单一文件膨胀超过 800 行红线。
 */
internal object MusicFreeSourceOps {

    /** 合并合集清单到既有插件表（纯函数，纯 JVM 可测）：去重、不限总导入条数、新项默认关闭。 */
    internal fun mergeCollectionItems(
        existing: List<MusicFreePluginEntry>,
        items: List<MusicFreeCollectionItem>,
        collectionUrl: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): Pair<List<MusicFreePluginEntry>, CollectionImportSummary> {
        val byId = LinkedHashMap<String, MusicFreePluginEntry>()
        existing.forEach { byId[it.id] = it }
        var imported = 0
        var updated = 0
        var skipped = 0
        val seenIds = HashSet<String>()
        for (item in items) {
            val preset = PresetMusicFreePlugin.entries.firstOrNull {
                it.url.equals(item.url, ignoreCase = true)
            }
            val id = preset?.id ?: MusicFreeStore.stableId(item.url, item.name)
            if (!seenIds.add(id)) {
                skipped++
                continue
            }
            val prev = byId[id]
            val next = MusicFreePluginEntry(
                id = id,
                name = preset?.code ?: item.name,
                version = item.version.ifBlank { prev?.version.orEmpty() },
                author = prev?.author.orEmpty(),
                sourceUrl = item.url,
                collectionUrl = collectionUrl ?: prev?.collectionUrl,
                sha256 = preset?.digest ?: prev?.sha256,
                updatedAt = nowMs,
            )
            if (prev == null) imported++ else updated++
            byId[id] = next
        }
        return byId.values.toList() to CollectionImportSummary(
            imported = imported,
            updated = updated,
            skippedDuplicate = skipped,
            totalInManifest = items.size,
        )
    }

    /** 导入合集 JSON（默认全关闭，不预先下载执行脚本，不占 10 个启用名额）。 */
    fun importCollectionJson(
        context: Context,
        rawJson: String,
        collectionUrl: String?,
    ): MusicSourcePrefs.ImportResult {
        val items = MusicFreeStore.parseCollectionJson(rawJson) ?: return MusicSourcePrefs.ImportResult.Invalid
        val summary = MusicSourcePrefs.mergeMusicFreeCollection(context, items, collectionUrl)
        return MusicSourcePrefs.ImportResult.CollectionImported(summary)
    }

    /** 导入单体 MusicFree JS 插件（不限条数，新项默认关闭不预运行，更新保留原开关）。 */
    fun importSingleScript(
        context: Context,
        rawScript: String,
        sourceUrl: String?,
        fallbackName: String = "Plugin",
    ): MusicSourcePrefs.ImportResult {
        val (name, version, author) = MusicFreeStore.parseScriptMeta(rawScript, fallbackName)
        val encodedUrl = sourceUrl?.let(MusicFreeStore::encodeRemoteUrl)?.takeIf(String::isNotBlank)
        val preset = encodedUrl?.let { u ->
            PresetMusicFreePlugin.entries.firstOrNull { it.url.equals(u, ignoreCase = true) }
        }
        val id = preset?.id ?: MusicFreeStore.stableId(encodedUrl, if (encodedUrl == null) rawScript else name)
        if (!MusicFreeStore.writeScript(context, id, rawScript)) return MusicSourcePrefs.ImportResult.Invalid
        val sha = MusicFreeStore.sha256Hex(rawScript.toByteArray(Charsets.UTF_8))
        val entry = MusicFreePluginEntry(
            id = id,
            name = preset?.code ?: name,
            version = version,
            author = author,
            sourceUrl = encodedUrl,
            sha256 = sha,
            updatedAt = System.currentTimeMillis(),
        )
        val updated = MusicSourcePrefs.upsertMusicFreePlugin(context, entry)
        return if (updated) MusicSourcePrefs.ImportResult.Updated else MusicSourcePrefs.ImportResult.Imported
    }

    /**
     * 启用预置或仅登记了 URL 的扩展插件时按需下载脚本：
     * - 预置插件（P01–P18）强制核对 SHA-256 摘要，离线立即拒连；
     * - 启用前原子校验全类型 10 名额，防连点并发竞争。
     */
    suspend fun prepareAndEnablePlugin(
        context: Context,
        plugin: MusicFreePluginEntry,
        activate: Boolean,
        refresh: Boolean = false,
    ): ResolverResult = withContext(Dispatchers.IO) {
        val id = plugin.id
        val preset = PresetMusicFreePlugin.find(id)
        val before = MusicSourcePrefs.beginPluginLoad(context, id, activate)
            ?: return@withContext ResolverResult.Busy
        if (activate && !before.canEnableSource(id)) {
            MusicSourcePrefs.endPluginLoad(id)
            return@withContext ResolverResult.QuotaFull
        }
        try {
            if (AppPrefs.offlineOnly(context)) return@withContext ResolverResult.Offline
            val cached = if (!refresh) MusicFreeStore.readScript(context, id) else null
            val bytes = cached?.toByteArray(Charsets.UTF_8) ?: run {
                val url = preset?.url ?: plugin.sourceUrl ?: return@withContext ResolverResult.Unavailable
                val fetched = MusicSourcePrefs.fetchRemoteBytesWithRedirects(
                    initialUrl = MusicFreeStore.encodeRemoteUrl(url),
                    limit = MusicFreeStore.MAX_PLUGIN_BYTES,
                    requireHttps = false,
                ) ?: return@withContext ResolverResult.Unavailable
                fetched.bytes
            }
            ensureActive()
            if (preset != null && !preset.accepts(bytes)) return@withContext ResolverResult.Changed
            if (AppPrefs.offlineOnly(context)) return@withContext ResolverResult.Offline
            val raw = cached ?: String(bytes, Charsets.UTF_8)
            val (parsedName, parsedVer, parsedAuthor) = MusicFreeStore.parseScriptMeta(raw, plugin.name)
            val ready = plugin.copy(
                name = preset?.code ?: plugin.name.ifBlank { parsedName },
                version = parsedVer.ifBlank { plugin.version },
                author = parsedAuthor.ifBlank { plugin.author },
                sha256 = MusicFreeStore.sha256Hex(bytes),
                updatedAt = System.currentTimeMillis(),
            )
            val report = MusicFreeJsEngine.ensureLoaded(context, ready, raw, forceReload = refresh)
            ensureActive()
            if (!report.ok) return@withContext ResolverResult.Invalid
            if (cached == null && !MusicFreeStore.writeScript(context, id, raw)) {
                return@withContext ResolverResult.Unavailable
            }
            MusicSourcePrefs.commitPluginReady(context, ready, activate)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ResolverResult.Invalid
        } finally {
            MusicSourcePrefs.endPluginLoad(id)
        }
    }
}
