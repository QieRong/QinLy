package com.qinly.music.data

import android.content.Context
import android.net.Uri
import com.qinly.music.playback.KuwoSource
import com.qinly.music.playback.LxJsEngine
import com.qinly.music.playback.OnlineMusicSources
import com.qinly.music.playback.QinlyHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest

internal const val BUILT_IN_MUSIC_SOURCE_CODE = "A"

internal data class MusicSourceConfig(
    val id: String,
    val name: String,
    val origin: String,
    val searchPath: String,
    val playPath: String,
    val downloadPath: String?,
    val recordingPath: String?,
    val sourceUrl: String? = null,
) {
    val isBuiltin: Boolean get() = id.startsWith("builtin:")

    /** 便于界面与导入确认透明展示的来源域名（去除协议前缀）。 */
    val displayHost: String
        get() = origin.removePrefix("https://").removePrefix("http://").trimEnd('/')

    /** 对应兼容平台槽位代号（kw/wy/tx/kg/mg/orig），非内置标准槽位返回 null。 */
    val platformCode: String?
        get() = when (id) {
            MusicSourceSelection.KUWO.id -> "kw"
            MusicSourceSelection.NET_EASE.id -> "wy"
            MusicSourceSelection.QQ.id -> "tx"
            MusicSourceSelection.KUGOU.id -> "kg"
            MusicSourceSelection.MIGU.id -> "mg"
            MusicSourceSelection.FIVESING.id -> "orig"
            else -> null
        }

    val displayCode: String = when (id) {
        "builtin:kuwo" -> "A"
        "builtin:netease" -> "B"
        "builtin:kugou" -> "C"
        "builtin:fivesing" -> "D"
        "builtin:qq" -> "E"
        "builtin:migu" -> "F"
        "open:g" -> "G"
        "open:h" -> "H"
        else -> MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
            .take(3).joinToString("") { "%02X".format(it) }
    }

    private val namespace = "source:$id:" + MessageDigest.getInstance("SHA-256").digest(origin.toByteArray())
        .take(8).joinToString("") { "%02x".format(it) } + ":"

    fun trackId(remoteId: String): String? {
        val encoded = URLEncoder.encode(remoteId, "UTF-8")
        return if (remoteId.isNotBlank() && encoded.length in 1..150) namespace + encoded else null
    }

    fun remoteTrackId(trackId: String): String? {
        if (!trackId.startsWith(namespace)) return null
        return try {
            URLDecoder.decode(trackId.removePrefix(namespace), "UTF-8").takeIf(String::isNotBlank)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun toJson() = JSONObject().put("version", 1).put("id", id).put("name", name)
        .put("baseUrl", origin).put("searchPath", searchPath).put("playPath", playPath)
        .put("downloadPath", downloadPath ?: JSONObject.NULL)
        .put("recordingPath", recordingPath ?: JSONObject.NULL)
        .apply { if (!sourceUrl.isNullOrBlank()) put("sourceUrl", sourceUrl) }

    companion object {
        private val idPattern = Regex("[a-z0-9][a-z0-9_-]{0,39}")
        private val pathPattern = Regex("/[A-Za-z0-9._~/-]{1,160}")

        fun parse(text: String, allowLocalMetadata: Boolean = false): MusicSourceConfig? {
            val map = BackupJson.parseObject(text.removePrefix("\uFEFF")) ?: return null
            val rawVersion = map["version"] as? Number ?: return null
            if (rawVersion.toDouble() != 1.0) return null
            val id = (map["id"] as? String)?.takeIf(idPattern::matches) ?: return null
            val rawName = map["name"]
            if (rawName != null && rawName !is String) return null
            val name = rawName?.trim().orEmpty()
            if (name.length > 48 || name.any(Char::isISOControl)) return null
            val rawBase = (map["baseUrl"] as? String)?.trim() ?: return null
            val uri = httpsUri(rawBase) ?: return null
            if (uri.rawQuery != null || uri.rawPath !in listOf("", "/")) return null
            val origin = "https://${uri.host.lowercase()}" + if (uri.port in 1..65535 && uri.port != 443) ":${uri.port}" else ""
            val search = path(map, "searchPath") ?: return null
            val play = path(map, "playPath") ?: return null
            val download = if (map["downloadPath"] == null) null else path(map, "downloadPath") ?: return null
            val recording = if (map["recordingPath"] == null) null else path(map, "recordingPath") ?: return null
            // 仅本地持久化恢复时允许读取已保存的 sourceUrl 元数据；外部配置文件内携带的 sourceUrl 一律忽略。
            val sourceUrl = if (allowLocalMetadata) {
                (map["sourceUrl"] as? String)?.trim()?.takeIf { httpOrHttpsUri(it) != null }
            } else null
            return MusicSourceConfig(id, name, origin, search, play, download, recording, sourceUrl)
        }

        private fun path(map: Map<String, Any?>, key: String): String? = (map[key] as? String)?.takeIf { value ->
            pathPattern.matches(value) && !value.contains("//") &&
                value.split('/').none { it == "." || it == ".." }
        }

        fun httpsUri(value: String): URI? = try {
            URI(value).takeIf {
                it.scheme.equals("https", ignoreCase = true) && !it.host.isNullOrBlank() &&
                    it.rawUserInfo == null && it.rawFragment == null && (it.port == -1 || it.port in 1..65535)
            }
        } catch (_: URISyntaxException) {
            null
        }

        fun httpOrHttpsUri(value: String): URI? = try {
            URI(value).takeIf {
                (it.scheme.equals("https", ignoreCase = true) || it.scheme.equals("http", ignoreCase = true)) &&
                    !it.host.isNullOrBlank() && it.rawUserInfo == null &&
                    it.rawFragment == null && (it.port == -1 || it.port in 1..65535)
            }
        } catch (_: URISyntaxException) {
            null
        }
    }
}

internal object MusicSourcePrefs {
    private const val CONFIGS = "imported_music_sources"
    private const val SELECTED = "selected_music_source"
    private const val ENABLED_BUILTINS = "enabled_builtin_sources_v2"
    private const val DELETED_BUILTINS = "deleted_builtin_sources_v2"
    private const val DISABLED_UNLOCKED = "disabled_unlocked_sources_v2"
    private const val MAX_FILE_BYTES = 32 * 1024
    private const val MAX_REDIRECTS = 5
    private val state = MutableStateFlow(MusicSourceSelection())
    private val _legacyQuotaNotice = MutableStateFlow<QuotaReconcileResult?>(null)
    val legacyQuotaNotice: StateFlow<QuotaReconcileResult?> = _legacyQuotaNotice.asStateFlow()
    private var loaded = false

    fun dismissLegacyQuotaNotice() {
        _legacyQuotaNotice.value = null
    }

    data class RefreshResult(val total: Int, val updated: Int, val failed: Int)

    sealed interface ImportResult {
        data object Imported : ImportResult
        data object Updated : ImportResult
        data object Invalid : ImportResult
        data object InvalidLink : ImportResult
        data object LinkUnavailable : ImportResult
        data object Conflict : ImportResult
        data object Full : ImportResult
        data class LxImported(val entry: LxSourceEntry, val updated: Boolean, val initialized: Boolean) : ImportResult
        data class CollectionImported(val summary: CollectionImportSummary) : ImportResult
        data class Script(val info: LxScriptInfo) : ImportResult
    }

    @Synchronized
    fun observe(context: Context): StateFlow<MusicSourceSelection> {
        if (!loaded) {
            val prefs = AppPrefs.prefs(context)
            val configs = parseConfigs(prefs.getString(CONFIGS, "[]"))
            val enabledBuiltins = parseStringSet(prefs.getString(ENABLED_BUILTINS, "[]"))
            val deletedBuiltins = parseStringSet(prefs.getString(DELETED_BUILTINS, "[]"))
            val disabledUnlocked = parseStringSet(prefs.getString(DISABLED_UNLOCKED, "[]"))
            val (lxList, activeLx) = LxSourceStore.loadEntries(context)
            val mfList = MusicFreeStore.loadEntries(context)
            val selectedId = prefs.getString(SELECTED, null)
            val rawSelection = MusicSourceSelection(
                configs = configs,
                selectedId = selectedId,
                enabledBuiltins = (enabledBuiltins + listOfNotNull(activeLx)) - deletedBuiltins,
                deletedBuiltins = deletedBuiltins,
                disabledUnlockedBuiltins = disabledUnlocked,
                lxSources = lxList,
                activeLxSourceId = activeLx,
                mfPlugins = mfList,
            )
            val reconciled = rawSelection.reconcileLegacyEnabledQuota()
            if (reconciled.disabledExcessKeys.isNotEmpty()) {
                _legacyQuotaNotice.value = reconciled
                save(context, reconciled.selection)
            } else {
                state.value = rawSelection
            }
            loaded = true
        }
        return state.asStateFlow()
    }

    /** 从本机文件导入：自动识别青律 v1 JSON、MusicFree 合集 JSON、洛雪 JS 或 MusicFree 单体 JS。 */
    suspend fun importFile(context: Context, uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { readBytes(it, MusicFreeStore.MAX_PLUGIN_BYTES) }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } ?: return@withContext ImportResult.Invalid
        ensureActive()
        val raw = String(bytes, Charsets.UTF_8)
        val trimmed = raw.removePrefix("\uFEFF").trimStart()
        if (trimmed.startsWith("{")) {
            if (bytes.size <= MAX_FILE_BYTES) {
                MusicSourceConfig.parse(raw)?.let { config ->
                    ensureActive()
                    return@withContext install(context, config)
                }
            }
            if (bytes.size <= MusicFreeStore.MAX_COLLECTION_BYTES && MusicFreeStore.parseCollectionJson(raw) != null) {
                return@withContext MusicFreeSourceOps.importCollectionJson(context, raw, collectionUrl = null)
            }
            return@withContext ImportResult.Invalid
        }
        if (bytes.size <= LxSourceStore.MAX_SCRIPT_BYTES && LxSourceStore.looksLikeLxScript(raw)) {
            return@withContext installLxScript(context, raw, sourceUrl = null)
        }
        if (MusicFreeStore.looksLikeMusicFreeScript(raw)) {
            return@withContext MusicFreeSourceOps.importSingleScript(context, raw, sourceUrl = null)
        }
        ImportResult.Invalid
    }

    /** 从链接导入：v1 JSON 全链路 HTTPS；兼容 MusicFree 合集 JSON、单体插件 JS 与洛雪 JS。 */
    suspend fun importLink(context: Context, link: String): ImportResult = withContext(Dispatchers.IO) {
        val encodedLink = MusicFreeStore.encodeRemoteUrl(link.trim())
        val initialUri = MusicSourceConfig.httpOrHttpsUri(encodedLink) ?: return@withContext ImportResult.InvalidLink
        val fetched = fetchRemoteBytesWithRedirects(
            initialUrl = initialUri.toASCIIString(),
            limit = MusicFreeStore.MAX_PLUGIN_BYTES,
            requireHttps = false,
        ) ?: return@withContext ImportResult.LinkUnavailable
        ensureActive()
        val rawBytes = fetched.bytes
        val raw = String(rawBytes, Charsets.UTF_8)
        val trimmed = raw.removePrefix("\uFEFF").trimStart()
        if (trimmed.startsWith("{")) {
            // 优先识别 MusicFree 合集订阅 JSON（不占 10 名额，导入插件默认关闭）。
            if (rawBytes.size <= MusicFreeStore.MAX_COLLECTION_BYTES && MusicFreeStore.parseCollectionJson(raw) != null) {
                return@withContext MusicFreeSourceOps.importCollectionJson(context, raw, collectionUrl = fetched.finalUrl)
            }
            // 评审 08：v1 JSON 首次链接、每跳重定向与最终落点必须全链路 HTTPS，拒绝明文与降级跳转。
            if (fetched.usedHttpOrDowngrade) return@withContext ImportResult.InvalidLink
            if (rawBytes.size > MAX_FILE_BYTES) return@withContext ImportResult.Invalid
            val confirmedUrl = fetched.finalUrl.takeIf { MusicSourceConfig.httpsUri(it) != null }
                ?: return@withContext ImportResult.InvalidLink
            val config = MusicSourceConfig.parse(raw)?.copy(sourceUrl = confirmedUrl)
                ?: return@withContext ImportResult.Invalid
            ensureActive()
            return@withContext install(context, config)
        }
        if (rawBytes.size <= LxSourceStore.MAX_SCRIPT_BYTES && LxSourceStore.looksLikeLxScript(raw)) {
            return@withContext installLxScript(context, raw, sourceUrl = encodedLink)
        }
        if (MusicFreeStore.looksLikeMusicFreeScript(raw)) {
            return@withContext MusicFreeSourceOps.importSingleScript(context, raw, sourceUrl = fetched.finalUrl)
        }
        ImportResult.Invalid
    }

    /** 导入/更新洛雪 JS 脚本：导入不限条数，新项默认关闭且不初始化执行；更新保留原有开关状态。 */
    private suspend fun installLxScript(context: Context, rawScript: String, sourceUrl: String?): ImportResult {
        val header = LxSourceStore.parseHeader(rawScript)
        val unnamed = header.name == "LX Source"
        val id = LxSourceStore.stableId(sourceUrl, if (unnamed && sourceUrl == null) rawScript else header.name)
        val existingBefore = observe(context).value
        val previousBefore = existingBefore.lxSources.find { it.id == id }
        val wasEnabledBefore = previousBefore != null &&
            (existingBefore.activeLxSourceId == id || id in existingBefore.enabledBuiltins)
        val tempEntry = LxSourceEntry(
            id = id,
            name = header.name,
            description = header.description,
            version = header.version,
            author = header.author,
            homepage = header.homepage,
            sourceUrl = sourceUrl,
            platforms = LxSourceStore.inferFallbackPlatforms(rawScript),
            updatedAt = System.currentTimeMillis(),
        )
        // 未启用新项不初始化运行；仅更新已启用项时热重载刷新能力。
        val report = if (wasEnabledBefore) LxJsEngine.ensureLoaded(context, tempEntry, rawScript, forceReload = true) else null
        val finalEntry = tempEntry.copy(
            platforms = if (report?.ok == true) report.platforms else tempEntry.platforms,
            qualities = report?.qualities ?: emptyMap(),
            actions = if (!report?.actions.isNullOrEmpty()) report!!.actions else listOf("musicUrl"),
        )
        return synchronized(this) {
            val current = observe(context).value
            val previous = current.lxSources.find { it.id == id }
            val named = if (unnamed) finalEntry.copy(name = previous?.name ?: current.nextSourceName()) else finalEntry
            if (!LxSourceStore.writeScript(context, id, rawScript)) return ImportResult.Invalid
            val keepActive = previous != null && current.activeLxSourceId == id
            val nextSelection = current.withResolver(named, activate = keepActive)
            save(context, nextSelection)
            ImportResult.LxImported(named, updated = previous != null, initialized = report?.ok ?: false)
        }
    }

    /** 首次选择或连接测试时才取脚本。测试只登记真实能力，不切换正在使用的解析器。 */
    suspend fun preparePreset(
        context: Context,
        preset: PresetResolver,
        activate: Boolean,
        refresh: Boolean = false,
    ): ResolverResult = withContext(Dispatchers.IO) {
        val id = preset.id
        val before = synchronized(this@MusicSourcePrefs) {
            val current = observe(context).value
            // 快速连点或跨页切换只受理一次；移除后迟到结果不可把入口加回；拟启用前原子校验 10 名额。
            if (current.loadingResolverId != null || id in current.deletedBuiltins) {
                return@withContext ResolverResult.Busy
            }
            if (activate && !current.canEnableSource(id)) {
                return@withContext ResolverResult.QuotaFull
            }
            state.value = current.copy(loadingResolverId = id)
            current
        }
        try {
            if (AppPrefs.offlineOnly(context)) return@withContext ResolverResult.Offline
            val cached = if (!refresh && before.lxSources.any { it.id == id }) LxSourceStore.readScript(context, id) else null
            val bytes = cached?.toByteArray(Charsets.UTF_8)
                ?: downloadWithRedirects(preset.url, LxSourceStore.MAX_SCRIPT_BYTES)
                ?: return@withContext ResolverResult.Unavailable
            ensureActive()
            if (!preset.accepts(bytes)) return@withContext ResolverResult.Changed
            if (AppPrefs.offlineOnly(context)) return@withContext ResolverResult.Offline
            val raw = cached ?: String(bytes, Charsets.UTF_8)
            val header = LxSourceStore.parseHeader(raw)
            val entry = preset.entry.copy(
                name = header.name, version = header.version, author = header.author,
                description = header.description, homepage = header.homepage,
            )
            val report = LxJsEngine.ensureLoaded(context, entry, raw, forceReload = true)
            ensureActive()
            if (!report.canResolvePreset()) return@withContext ResolverResult.Invalid
            val ready = entry.copy(
                platforms = report.platforms, qualities = report.qualities,
                actions = report.actions, updatedAt = System.currentTimeMillis(),
            )
            synchronized(this@MusicSourcePrefs) {
                val cur = state.value
                if (cur.loadingResolverId != id || id in cur.deletedBuiltins || cur.activeLxSourceId != before.activeLxSourceId ||
                    cur.lxSources != before.lxSources
                ) return@withContext ResolverResult.Busy
                if (activate && !cur.canEnableSource(id)) return@withContext ResolverResult.QuotaFull
                if (AppPrefs.offlineOnly(context)) return@withContext ResolverResult.Offline
                if (cached == null && !LxSourceStore.writeScript(context, id, raw)) return@withContext ResolverResult.Unavailable
                val next = cur.withResolver(ready, activate)
                val updated = if (activate) next.copy(enabledBuiltins = next.enabledBuiltins + id) else next
                save(context, updated)
            }
            ResolverResult.Ready
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ResolverResult.Invalid
        } finally {
            synchronized(this@MusicSourcePrefs) {
                if (state.value.loadingResolverId == id) state.value = state.value.copy(loadingResolverId = null)
            }
        }
    }

    /**
     * 一键更新全部音源（远程链接洛雪 JS、本地导入洛雪 JS 热重载、远程链接青律 v1 JSON 及自带源直链缓存/熔断重置），
     * 刷新后保持用户原有激活状态不乱跳。
     */
    suspend fun refreshRemoteSources(context: Context): RefreshResult = withContext(Dispatchers.IO) {
        val snapshot = observe(context).value
        // 统一清理全部直链缓存与熔断状态，确保自带源与自定义源立刻按最新链路解析。
        OnlineMusicSources.clearDownloadUrlCacheForTest()
        KuwoSource.clearUrlCache(context)
        QinlyHttp.sourceBreaker.reset()

        val lxTargets = snapshot.lxSources.filter { PresetResolver.find(it.id) == null || it.id == snapshot.activeLxSourceId }
        // 评审 08：历史遗留的 HTTP 刷新地址停用自动刷新并保留原配置，仅对 HTTPS sourceUrl 执行自动刷新。
        val v1Targets = snapshot.configs.filter { !it.sourceUrl.isNullOrBlank() && MusicSourceConfig.httpsUri(it.sourceUrl.trim()) != null }
        val builtinCount = snapshot.visibleBuiltins.count { snapshot.isBuiltinEnabled(it.id) }
        val totalTargets = lxTargets.size + v1Targets.size + (if (lxTargets.isEmpty() && v1Targets.isEmpty()) builtinCount else 0)
        if (totalTargets == 0) return@withContext RefreshResult(total = 0, updated = 0, failed = 0)

        var updatedCount = 0
        var failedCount = 0

        // 1. 更新全部洛雪 JS 脚本（有远端链接则拉最新正文；无链接则强制热重载刷新远端版本/通道清单）
        for (entry in lxTargets) {
            ensureActive()
            val preset = PresetResolver.find(entry.id)
            if (preset != null) {
                if (preparePreset(context, preset, activate = false, refresh = true) == ResolverResult.Ready) updatedCount++
                else failedCount++
                continue
            }
            val url = entry.sourceUrl?.trim().orEmpty()
            val raw: String? = if (url.isNotEmpty()) {
                val uri = MusicSourceConfig.httpOrHttpsUri(url)
                uri?.let { downloadWithRedirects(it.toASCIIString(), LxSourceStore.MAX_SCRIPT_BYTES) }
                    ?.let { String(it, Charsets.UTF_8) }
                    ?.takeIf(LxSourceStore::looksLikeLxScript)
            } else {
                LxSourceStore.readScript(context, entry.id)?.takeIf(LxSourceStore::looksLikeLxScript)
            }
            if (raw == null) {
                failedCount++
                continue
            }
            val header = LxSourceStore.parseHeader(raw)
            val candidate = entry.copy(
                name = header.name.takeUnless { it == "LX Source" } ?: entry.name,
                description = header.description,
                version = header.version,
                author = header.author,
                homepage = header.homepage,
                platforms = LxSourceStore.inferFallbackPlatforms(raw),
                updatedAt = System.currentTimeMillis(),
            )
            val report = LxJsEngine.ensureLoaded(context, candidate, raw, forceReload = true)
            val finalEntry = candidate.copy(
                platforms = if (report.ok) report.platforms else candidate.platforms,
                qualities = report.qualities,
                actions = if (report.actions.isNotEmpty()) report.actions else candidate.actions,
            )
            val persisted = if (url.isNotEmpty()) LxSourceStore.writeScript(context, entry.id, raw) else true
            if (persisted) {
                synchronized(this@MusicSourcePrefs) {
                    val cur = observe(context).value
                    val nextList = cur.lxSources.map { if (it.id == entry.id) finalEntry else it }
                    save(context, cur.copy(lxSources = nextList))
                }
                updatedCount++
            } else {
                failedCount++
            }
        }

        // 2. 更新所有通过 HTTPS 链接导入的青律 v1 JSON 源（逐跳均强制 HTTPS，防降级劫持）
        for (cfg in v1Targets) {
            ensureActive()
            val url = cfg.sourceUrl?.trim().orEmpty()
            val uri = MusicSourceConfig.httpsUri(url) ?: continue
            val fetched = fetchRemoteBytesWithRedirects(uri.toASCIIString(), MAX_FILE_BYTES, requireHttps = true)
            val parsed = fetched?.bytes?.let { MusicSourceConfig.parse(String(it, Charsets.UTF_8)) }
                ?.takeIf { it.id == cfg.id && it.origin == cfg.origin }
                ?.copy(sourceUrl = fetched.finalUrl)
            if (parsed != null) {
                synchronized(this@MusicSourcePrefs) {
                    val cur = observe(context).value
                    val nextConfigs = cur.configs.map { if (it.id == cfg.id) parsed.copy(name = parsed.name.ifBlank { it.name }) else it }
                    save(context, cur.copy(configs = nextConfigs))
                }
                updatedCount++
            } else {
                failedCount++
            }
        }

        // 3. 若未导入自定义源但已启用自带音源通道，计入缓存与链路刷新完成
        if (lxTargets.isEmpty() && v1Targets.isEmpty() && builtinCount > 0) {
            updatedCount += builtinCount
        }
        RefreshResult(total = totalTargets, updated = updatedCount, failed = failedCount)
    }

    /** 开启/关闭某个自带源或公开扩展源；开启时在同一把锁内原子校验 10 个独立启用名额。 */
    @Synchronized
    fun setBuiltinEnabled(context: Context, id: String, enabled: Boolean): Boolean {
        val isOpen = OpenCatalogCatalog.findById(id) != null
        if (!isOpen && MusicSourceSelection.ALL_PLATFORMS.none { it.id == id }) return false
        val current = observe(context).value
        val isBase = isOpen || MusicSourceSelection.ALL_BUILTINS.any { it.id == id }
        if (isBase && id in current.deletedBuiltins) return false
        if (enabled && !current.canEnableSource(id)) return false
        val nextEnabled = if (isBase) {
            if (enabled) current.enabledBuiltins + id else current.enabledBuiltins - id
        } else {
            current.enabledBuiltins
        }
        val nextDisabledUnlocked = when {
            isOpen -> current.disabledUnlockedBuiltins - id
            enabled -> current.disabledUnlockedBuiltins - id
            else -> current.disabledUnlockedBuiltins + id
        }
        val nextSelected = if (enabled && current.selectedId == null) id else current.selectedId
        save(
            context,
            current.copy(
                enabledBuiltins = nextEnabled,
                disabledUnlockedBuiltins = nextDisabledUnlocked,
                selectedId = nextSelected,
            ),
        )
        return true
    }

    /** 删除某个自带源或公开扩展源（同时关闭并从列表隐藏，可在底部一键恢复）。 */
    @Synchronized
    fun deleteBuiltin(context: Context, id: String) {
        val valid = MusicSourceSelection.ALL_BUILTINS.any { it.id == id } || OpenCatalogCatalog.findById(id) != null
        if (!valid) return
        val current = observe(context).value
        val nextEnabled = current.enabledBuiltins - id
        val nextDeleted = current.deletedBuiltins + id
        val nextSel = current.selectedId.takeUnless { it == id }
        save(context, current.copy(enabledBuiltins = nextEnabled, deletedBuiltins = nextDeleted, selectedId = nextSel))
    }

    /** 恢复所有已删除的自带源（恢复后仍保持默认关闭状态，由用户自主开启）。 */
    @Synchronized
    fun restoreBuiltins(context: Context) {
        val current = observe(context).value
        if (current.deletedBuiltins.isEmpty()) return
        save(context, current.copy(deletedBuiltins = emptySet()))
    }

    /** 切换/停用当前激活的洛雪 JS 音源（传 null 表示停用全部洛雪源）；启用时校验 10 名额。 */
    @Synchronized
    fun setActiveLxSource(context: Context, id: String?): Boolean {
        val current = observe(context).value
        if (id != null && current.lxSources.none { it.id == id }) return false
        if (current.activeLxSourceId == id) return true
        if (id != null && !current.canEnableSource(id)) return false
        if (id == null) LxJsEngine.release()
        val nextEnabled = if (id != null) current.enabledBuiltins + id else current.enabledBuiltins
        save(context, current.copy(activeLxSourceId = id, enabledBuiltins = nextEnabled))
        return true
    }

    /** 删除已导入的洛雪 JS 音源及其本地脚本文件。 */
    @Synchronized
    fun removeLxSource(context: Context, id: String) {
        val current = observe(context).value
        LxSourceStore.deleteScript(context, id)
        if (current.activeLxSourceId == id) LxJsEngine.release()
        save(context, current.withoutResolver(id))
    }

    internal data class RemoteFetchOutcome(
        val bytes: ByteArray,
        val finalUrl: String,
        val usedHttpOrDowngrade: Boolean,
    )

    private fun downloadWithRedirects(initialUrl: String, limit: Int): ByteArray? =
        fetchRemoteBytesWithRedirects(initialUrl, limit, requireHttps = false)?.bytes

    /** 逐跳安全抓取远程配置/脚本（委托 [RemoteSourceFetcher]，保留测试注入签名）。 */
    internal fun fetchRemoteBytesWithRedirects(
        initialUrl: String,
        limit: Int,
        requireHttps: Boolean,
        open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
        dnsResolver: (String) -> Array<java.net.InetAddress> = java.net.InetAddress::getAllByName,
    ): RemoteFetchOutcome? = RemoteSourceFetcher.fetch(initialUrl, limit, requireHttps, open, dnsResolver)

    private fun readBytes(input: InputStream, limit: Int): ByteArray? =
        RemoteSourceFetcher.readBytes(input, limit)

    /** 导入/更新 v1 JSON：导入不限条数，新项默认关闭（不自动占用 10 名额），更新保留原开关态。 */
    @Synchronized
    private fun install(context: Context, incoming: MusicSourceConfig): ImportResult {
        val current = observe(context).value
        val config = if (incoming.name.isNotBlank()) incoming else incoming.copy(
            name = current.configs.find { it.id == incoming.id }?.name ?: current.nextSourceName(),
        )
        val result = importResult(current.configs, config, current.userScriptCount)
        val configs = when (result) {
            ImportResult.Imported -> current.configs + config
            ImportResult.Updated -> current.configs.map { if (it.id == config.id) config else it }
            else -> return result
        }
        val nextDisabled = when (result) {
            ImportResult.Imported -> current.disabledUnlockedBuiltins + config.id
            else -> current.disabledUnlockedBuiltins
        }
        save(
            context,
            current.copy(
                configs = configs,
                disabledUnlockedBuiltins = nextDisabled,
            ),
        )
        return result
    }

    /** D2：移除按数量拒导入，保留同 ID 不同根地址的冲突检测与原位更新。 */
    internal fun importResult(configs: List<MusicSourceConfig>, config: MusicSourceConfig, userScripts: Int = 0): ImportResult {
        val existing = configs.firstOrNull { it.id == config.id }
        return when {
            existing != null && existing.origin != config.origin -> ImportResult.Conflict
            existing != null -> ImportResult.Updated
            else -> ImportResult.Imported
        }
    }

    /** 原子切换独立开关：返回 false 表示已满 10 个启用名额，未做暗换。 */
    @Synchronized
    fun changeOption(context: Context, key: String, enabled: Boolean, select: Boolean = false): Boolean {
        val current = observe(context).value
        if (current.loadingResolverId != null) return false
        val result = current.changeOptionWithQuota(key, enabled, select)
        if (result.quotaBlocked) return false
        if (result.selection == current) return true
        if (current.activeLxSourceId != null && result.selection.activeLxSourceId == null) LxJsEngine.release()
        save(context, result.selection)
        return true
    }

    @Synchronized
    fun select(context: Context, id: String?) {
        val current = observe(context).value
        if (current.selectedId == id) return
        if (id != null && current.activeSearchSources.none { it.id == id }) return
        save(context, current.copy(selectedId = id))
    }

    @Synchronized
    fun remove(context: Context, id: String) {
        val current = observe(context).value
        save(context, current.copy(
            configs = current.configs.filterNot { it.id == id },
            disabledUnlockedBuiltins = current.disabledUnlockedBuiltins - id,
            selectedId = current.selectedId.takeUnless { it == id },
        ))
    }

    @Synchronized
    internal fun mergeMusicFreeCollection(
        context: Context,
        items: List<MusicFreeCollectionItem>,
        collectionUrl: String?,
    ): CollectionImportSummary {
        val cur = observe(context).value
        val (merged, summary) = MusicFreeSourceOps.mergeCollectionItems(cur.mfPlugins, items, collectionUrl)
        val revivedIds = merged.map { it.id }.toSet()
        save(context, cur.copy(mfPlugins = merged, deletedBuiltins = cur.deletedBuiltins - revivedIds))
        return summary
    }

    @Synchronized
    internal fun upsertMusicFreePlugin(context: Context, entry: MusicFreePluginEntry): Boolean {
        val cur = observe(context).value
        val exists = cur.mfPlugins.any { it.id == entry.id }
        val next = if (exists) cur.mfPlugins.map { if (it.id == entry.id) entry else it } else cur.mfPlugins + entry
        save(context, cur.copy(mfPlugins = next, deletedBuiltins = cur.deletedBuiltins - entry.id))
        return exists
    }

    @Synchronized
    fun removeMusicFreePlugin(context: Context, id: String) {
        val cur = observe(context).value
        MusicFreeStore.deleteScript(context, id)
        val isPreset = PresetMusicFreePlugin.find(id) != null
        save(
            context,
            cur.copy(
                mfPlugins = cur.mfPlugins.filterNot { it.id == id },
                enabledBuiltins = cur.enabledBuiltins - id,
                deletedBuiltins = if (isPreset) cur.deletedBuiltins + id else cur.deletedBuiltins,
                selectedId = cur.selectedId.takeUnless { it == id },
            ),
        )
    }

    @Synchronized
    internal fun beginPluginLoad(context: Context, id: String, activate: Boolean): MusicSourceSelection? {
        val cur = observe(context).value
        if (cur.loadingResolverId != null || id in cur.deletedBuiltins) return null
        if (activate && !cur.canEnableSource(id)) return cur
        state.value = cur.copy(loadingResolverId = id)
        return cur
    }

    @Synchronized
    internal fun commitPluginReady(context: Context, entry: MusicFreePluginEntry, activate: Boolean): ResolverResult {
        val cur = state.value
        if (cur.loadingResolverId != entry.id || entry.id in cur.deletedBuiltins) return ResolverResult.Busy
        if (activate && !cur.canEnableSource(entry.id)) return ResolverResult.QuotaFull
        val nextList = if (cur.mfPlugins.any { it.id == entry.id }) {
            cur.mfPlugins.map { if (it.id == entry.id) entry else it }
        } else cur.mfPlugins + entry
        val nextEnabled = if (activate) cur.enabledBuiltins + entry.id else cur.enabledBuiltins
        save(context, cur.copy(mfPlugins = nextList, enabledBuiltins = nextEnabled, loadingResolverId = null))
        return ResolverResult.Ready
    }

    @Synchronized
    internal fun endPluginLoad(id: String) {
        if (state.value.loadingResolverId == id) state.value = state.value.copy(loadingResolverId = null)
    }

    private fun save(context: Context, selection: MusicSourceSelection) {
        val array = JSONArray()
        selection.configs.forEach { array.put(it.toJson()) }
        val enabledArr = JSONArray().apply { selection.enabledBuiltins.forEach(::put) }
        val deletedArr = JSONArray().apply { selection.deletedBuiltins.forEach(::put) }
        val disabledUnlockedArr = JSONArray().apply { selection.disabledUnlockedBuiltins.forEach(::put) }
        val normalizedSelected = selection.selected?.id
        val normalized = selection.copy(selectedId = normalizedSelected)
        AppPrefs.prefs(context).edit()
            .putString(CONFIGS, array.toString())
            .putString(ENABLED_BUILTINS, enabledArr.toString())
            .putString(DELETED_BUILTINS, deletedArr.toString())
            .putString(DISABLED_UNLOCKED, disabledUnlockedArr.toString())
            .putString(SELECTED, normalizedSelected)
            .apply()
        LxSourceStore.saveEntries(context, normalized.lxSources, normalized.activeLxSourceId)
        MusicFreeStore.saveEntries(context, normalized.mfPlugins)
        state.value = normalized
        // 任何音源配置、开关、解析器变更立即递增下载缓存修订号，防止过期直链命中与旧请求回填。
        OnlineMusicSources.bumpSourceRevision()
    }

    private fun parseConfigs(raw: String?): List<MusicSourceConfig> = try {
        val array = JSONArray(raw ?: "[]")
        (0 until array.length()).mapNotNull { i ->
            array.optJSONObject(i)?.toString()?.let { MusicSourceConfig.parse(it, allowLocalMetadata = true) }
        }
    } catch (_: JSONException) {
        emptyList()
    }

    private fun parseStringSet(raw: String?): Set<String> = try {
        val array = JSONArray(raw ?: "[]")
        (0 until array.length()).mapNotNull { i -> array.optString(i).takeIf(String::isNotBlank) }.toSet()
    } catch (_: JSONException) {
        emptySet()
    }
}
