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

    /** 对应洛雪平台代号（kw/wy/tx/kg/mg/5sing），非内置标准平台返回 null。 */
    val platformCode: String?
        get() = when (id) {
            MusicSourceSelection.KUWO.id -> "kw"
            MusicSourceSelection.NET_EASE.id -> "wy"
            MusicSourceSelection.QQ.id -> "tx"
            MusicSourceSelection.KUGOU.id -> "kg"
            MusicSourceSelection.MIGU.id -> "mg"
            MusicSourceSelection.FIVESING.id -> "5sing"
            else -> null
        }

    val displayCode: String = when (id) {
        "builtin:kuwo" -> "A"
        "builtin:netease" -> "B"
        "builtin:kugou" -> "C"
        "builtin:fivesing" -> "D"
        "builtin:qq" -> "E"
        "builtin:migu" -> "F"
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

        fun parse(text: String): MusicSourceConfig? {
            val json = try {
                JSONObject(text.removePrefix("\uFEFF"))
            } catch (_: JSONException) {
                return null
            }
            if (json.optInt("version") != 1) return null
            val id = json.optString("id").takeIf(idPattern::matches) ?: return null
            val name = (json.opt("name") as? String)?.trim()?.takeIf {
                it.length in 1..48 && it.none(Char::isISOControl)
            } ?: return null
            val uri = httpsUri(json.optString("baseUrl").trim()) ?: return null
            if (uri.rawQuery != null || uri.rawPath !in listOf("", "/")) return null
            val origin = "https://${uri.host.lowercase()}" + if (uri.port in 1..65535 && uri.port != 443) ":${uri.port}" else ""
            val search = path(json, "searchPath") ?: return null
            val play = path(json, "playPath") ?: return null
            val download = if (json.isNull("downloadPath")) null else path(json, "downloadPath") ?: return null
            val recording = if (json.isNull("recordingPath")) null else path(json, "recordingPath") ?: return null
            val sourceUrl = json.optString("sourceUrl").trim().takeIf { httpOrHttpsUri(it) != null }
            return MusicSourceConfig(id, name, origin, search, play, download, recording, sourceUrl)
        }

        private fun path(json: JSONObject, key: String): String? = json.optString(key).takeIf { value ->
            pathPattern.matches(value) && !value.startsWith("//") &&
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
     * 搜索页当前可用的全部曲库源（默认自带 A→B→C→D + 用户自增导入源）：
     * 1. 用户开启的自带默认通道（A~D）以及被激活外部源支持且未手动关闭的 A~D 通道；
     * 2. 用户导入的自定义 v1 JSON 源（按源自身名称展示）。
     */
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
            configs.forEach { out[it.id] = it }
            return out.values.toList()
        }

    /** 兼容既有字段：返回当前可检索音源集合。 */
    val available: List<MusicSourceConfig> get() = activeSearchSources

    /** 是否至少开启了一个在线音源（内置启用、洛雪 JS 激活或导入 v1 JSON）。 */
    val hasAnyOnlineSource: Boolean get() = activeSearchSources.isNotEmpty()

    /** 当前搜索页选中的音源配置（无任何启用源时为 null）。 */
    val selected: MusicSourceConfig?
        get() = activeSearchSources.firstOrNull { it.id == selectedId } ?: activeSearchSources.firstOrNull()

    fun isBuiltinEnabled(id: String): Boolean = id in enabledBuiltins && id !in deletedBuiltins

    /** 通道是否在搜索页处于开启态（A~D 看自带启用或洛雪解锁未关闭；E/F 看洛雪解锁且未手动关闭）。 */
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
        val KUWO = MusicSourceConfig(
            "builtin:kuwo", "A", "https://search.kuwo.cn",
            "/r.s", "/anti.s", "/anti.s", null,
        )
        val NET_EASE = MusicSourceConfig(
            "builtin:netease", "B", "https://music.163.com",
            "/api/search/get/web", "/api/song/enhance/player/url/v1", "/api/song/enhance/player/url/v1", null,
        )
        val KUGOU = MusicSourceConfig(
            "builtin:kugou", "C", "https://songsearch.kugou.com",
            "/song_search_v2", "/app/i/getSongInfo.php", "/app/i/getSongInfo.php", null,
        )
        val FIVESING = MusicSourceConfig(
            "builtin:fivesing", "D", "https://search.5sing.kugou.com",
            "/home/json", "/song/getSongUrl", "/song/getSongUrl", null,
        )
        val QQ = MusicSourceConfig(
            "builtin:qq", "E", "https://u.y.qq.com",
            "/cgi-bin/musics.fcg", "/cgi-bin/musics.fcg", null, null,
        )
        val MIGU = MusicSourceConfig(
            "builtin:migu", "F", "https://pd.musicapp.migu.cn",
            "/MIGUM2.0/v1.0/content/search_all.do", "/MIGUM2.0/v1.0/content/search_all.do", null, null,
        )

        /** 音源管理页内置自带源：仅保留免登录可直播可直下的 A~D 通道；E/F 在激活对应自定义解析源后自动解锁。 */
        val ALL_BUILTINS: List<MusicSourceConfig> = listOf(KUWO, NET_EASE, KUGOU, FIVESING)

        /** 全部标准通道定义（含需解析源解锁的 E/F），供曲目 ID 反查与洛雪 JS 平台路由使用。 */
        val ALL_PLATFORMS: List<MusicSourceConfig> = listOf(KUWO, NET_EASE, KUGOU, FIVESING, QQ, MIGU)

        fun builtinForPlatform(platform: String): MusicSourceConfig? = when (platform.lowercase()) {
            "kw" -> KUWO
            "wy" -> NET_EASE
            "tx", "qq" -> QQ
            "kg" -> KUGOU
            "mg" -> MIGU
            "5sing" -> FIVESING
            else -> null
        }

        /** 将洛雪脚本声明的支持平台列表规范化为 A → B → C → D → E → F 字母序代号。 */
        fun orderedDisplayCodes(platforms: List<String>): List<String> {
            val normalized = platforms.mapNotNull { builtinForPlatform(it)?.id }.toSet()
            return ALL_PLATFORMS.filter { it.id in normalized }.map { it.displayCode }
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
    private const val MAX_SOURCES = 24
    private const val MAX_REDIRECTS = 5
    private val state = MutableStateFlow(MusicSourceSelection())
    private var loaded = false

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
            val selectedId = prefs.getString(SELECTED, null)
            state.value = MusicSourceSelection(
                configs = configs,
                selectedId = selectedId,
                enabledBuiltins = enabledBuiltins - deletedBuiltins,
                deletedBuiltins = deletedBuiltins,
                disabledUnlockedBuiltins = disabledUnlocked,
                lxSources = lxList,
                activeLxSourceId = activeLx,
            )
            loaded = true
        }
        return state.asStateFlow()
    }

    /** 从本机文件导入：自动识别洛雪 JS（真正导入并初始化生效）或青律 v1 JSON。 */
    suspend fun importFile(context: Context, uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { readBytes(it, LxSourceStore.MAX_SCRIPT_BYTES) }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } ?: return@withContext ImportResult.Invalid
        ensureActive()
        val raw = String(bytes, Charsets.UTF_8)
        val trimmed = raw.removePrefix("\uFEFF").trimStart()
        if (trimmed.startsWith("{")) {
            if (bytes.size > MAX_FILE_BYTES) return@withContext ImportResult.Invalid
            val config = MusicSourceConfig.parse(raw) ?: return@withContext ImportResult.Invalid
            ensureActive()
            return@withContext install(context, config)
        }
        if (LxSourceStore.looksLikeLxScript(raw)) {
            return@withContext installLxScript(context, raw, sourceUrl = null)
        }
        ImportResult.Invalid
    }

    /** 从链接导入：支持 HTTP/HTTPS 与重定向，自动识别洛雪 JS 音源或青律 v1 JSON。 */
    suspend fun importLink(context: Context, link: String): ImportResult = withContext(Dispatchers.IO) {
        val initialUri = MusicSourceConfig.httpOrHttpsUri(link.trim()) ?: return@withContext ImportResult.InvalidLink
        val rawBytes = downloadWithRedirects(initialUri.toASCIIString(), LxSourceStore.MAX_SCRIPT_BYTES)
            ?: return@withContext ImportResult.LinkUnavailable
        ensureActive()
        val raw = String(rawBytes, Charsets.UTF_8)
        val trimmed = raw.removePrefix("\uFEFF").trimStart()
        if (trimmed.startsWith("{")) {
            if (rawBytes.size > MAX_FILE_BYTES) return@withContext ImportResult.Invalid
            val config = MusicSourceConfig.parse(raw)?.copy(sourceUrl = link.trim()) ?: return@withContext ImportResult.Invalid
            ensureActive()
            return@withContext install(context, config)
        }
        if (LxSourceStore.looksLikeLxScript(raw)) {
            return@withContext installLxScript(context, raw, sourceUrl = link.trim())
        }
        ImportResult.Invalid
    }

    private suspend fun installLxScript(context: Context, rawScript: String, sourceUrl: String?): ImportResult {
        val header = LxSourceStore.parseHeader(rawScript)
        val id = LxSourceStore.stableId(sourceUrl, header.name)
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
        val report = LxJsEngine.ensureLoaded(context, tempEntry, rawScript)
        // 初始化成功时严格以脚本实际声明的平台为准，避免用静态正则误添后端已下线的通道。
        val finalPlatforms = when {
            report.ok -> report.platforms
            else -> tempEntry.platforms
        }
        val finalEntry = tempEntry.copy(
            platforms = finalPlatforms,
            qualities = report.qualities,
            actions = if (report.actions.isNotEmpty()) report.actions else listOf("musicUrl"),
        )
        if (!LxSourceStore.writeScript(context, id, rawScript)) return ImportResult.Invalid
        var updated = false
        synchronized(this) {
            val current = observe(context).value
            val exists = current.lxSources.any { it.id == id }
            if (!exists && current.lxSources.size >= MAX_SOURCES) return ImportResult.Full
            updated = exists
            save(context, current.withResolver(finalEntry, activate = true))
        }
        return ImportResult.LxImported(finalEntry, updated = updated, initialized = report.ok)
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
            // 快速连点或跨页切换只受理一次；移除后迟到结果不可把入口加回。
            if (current.loadingResolverId != null || id in current.deletedBuiltins) {
                return@withContext ResolverResult.Busy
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
                if (AppPrefs.offlineOnly(context)) return@withContext ResolverResult.Offline
                if (cached == null && !LxSourceStore.writeScript(context, id, raw)) return@withContext ResolverResult.Unavailable
                save(context, cur.withResolver(ready, activate))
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
        val v1Targets = snapshot.configs.filter { !it.sourceUrl.isNullOrBlank() }
        val builtinCount = snapshot.enabledBuiltins.size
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
                name = header.name,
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

        // 2. 更新所有通过链接导入的青律 v1 JSON 源
        for (cfg in v1Targets) {
            ensureActive()
            val url = cfg.sourceUrl?.trim().orEmpty()
            val uri = MusicSourceConfig.httpOrHttpsUri(url)
            val bytes = uri?.let { downloadWithRedirects(it.toASCIIString(), MAX_FILE_BYTES) }
            val parsed = bytes?.let { MusicSourceConfig.parse(String(it, Charsets.UTF_8)) }
                ?.takeIf { it.id == cfg.id && it.origin == cfg.origin }
                ?.copy(sourceUrl = url)
            if (parsed != null) {
                synchronized(this@MusicSourcePrefs) {
                    val cur = observe(context).value
                    val nextConfigs = cur.configs.map { if (it.id == cfg.id) parsed else it }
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

    /** 开启/关闭某个自带源或洛雪解锁通道（A~D 自带源与 E/F 解锁通道均支持自由切换）。 */
    @Synchronized
    fun setBuiltinEnabled(context: Context, id: String, enabled: Boolean) {
        if (MusicSourceSelection.ALL_PLATFORMS.none { it.id == id }) return
        val current = observe(context).value
        val isBase = MusicSourceSelection.ALL_BUILTINS.any { it.id == id }
        if (isBase && id in current.deletedBuiltins) return
        val nextEnabled = if (isBase) {
            if (enabled) current.enabledBuiltins + id else current.enabledBuiltins - id
        } else {
            current.enabledBuiltins
        }
        val nextDisabledUnlocked = if (enabled) {
            current.disabledUnlockedBuiltins - id
        } else {
            current.disabledUnlockedBuiltins + id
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
    }

    /** 删除某个自带源（同时关闭并从列表隐藏）。 */
    @Synchronized
    fun deleteBuiltin(context: Context, id: String) {
        if (MusicSourceSelection.ALL_BUILTINS.none { it.id == id }) return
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

    /** 切换/停用当前激活的洛雪 JS 音源（传 null 表示停用全部洛雪源）。 */
    @Synchronized
    fun setActiveLxSource(context: Context, id: String?) {
        val current = observe(context).value
        if (id != null && current.lxSources.none { it.id == id }) return
        if (current.activeLxSourceId == id) return
        if (id == null) LxJsEngine.release()
        save(context, current.copy(activeLxSourceId = id))
    }

    /** 删除已导入的洛雪 JS 音源及其本地脚本文件。 */
    @Synchronized
    fun removeLxSource(context: Context, id: String) {
        val current = observe(context).value
        LxSourceStore.deleteScript(context, id)
        if (current.activeLxSourceId == id) LxJsEngine.release()
        save(context, current.withoutResolver(id))
    }

    private fun downloadWithRedirects(initialUrl: String, limit: Int): ByteArray? {
        var currentUrl = initialUrl
        for (hop in 0..MAX_REDIRECTS) {
            var conn: HttpURLConnection? = null
            try {
                val uri = MusicSourceConfig.httpOrHttpsUri(currentUrl) ?: return null
                conn = (uri.toURL().openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 20_000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36")
                    setRequestProperty("Accept", "*/*")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                    if (loc.isEmpty()) return null
                    currentUrl = URL(uri.toURL(), loc).toExternalForm()
                    continue
                }
                if (code !in 200..299) return null
                return conn.inputStream.use { readBytes(it, limit) }
            } catch (_: IOException) {
                return null
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }

    private fun readBytes(input: InputStream, limit: Int): ByteArray? {
        val bytes = ByteArray(limit + 1)
        var size = 0
        while (size < bytes.size) {
            val count = input.read(bytes, size, bytes.size - size)
            if (count < 0) break
            if (count == 0) return null
            size += count
        }
        return if (size <= limit) bytes.copyOf(size) else null
    }

    @Synchronized
    private fun install(context: Context, config: MusicSourceConfig): ImportResult {
        val current = observe(context).value
        val result = importResult(current.configs, config)
        val configs = when (result) {
            ImportResult.Imported -> current.configs + config
            ImportResult.Updated -> current.configs.map { if (it.id == config.id) config else it }
            else -> return result
        }
        save(context, current.copy(configs = configs, selectedId = config.id))
        return result
    }

    internal fun importResult(configs: List<MusicSourceConfig>, config: MusicSourceConfig): ImportResult {
        val existing = configs.firstOrNull { it.id == config.id }
        return when {
            existing != null && existing.origin != config.origin -> ImportResult.Conflict
            existing != null -> ImportResult.Updated
            configs.size >= MAX_SOURCES -> ImportResult.Full
            else -> ImportResult.Imported
        }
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
            selectedId = current.selectedId.takeUnless { it == id },
        ))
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
        state.value = normalized
    }

    private fun parseConfigs(raw: String?): List<MusicSourceConfig> = try {
        val array = JSONArray(raw ?: "[]")
        (0 until array.length()).mapNotNull { i ->
            array.optJSONObject(i)?.toString()?.let(MusicSourceConfig::parse)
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
