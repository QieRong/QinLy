package com.qinly.music.playback

import android.content.Context
import android.util.Log
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.LxSourceEntry
import com.qinly.music.data.LxSourceStore
import com.qinly.music.data.MusicSourceConfig
import com.qinly.music.data.MusicSourcePrefs
import com.qinly.music.data.MusicSourceSelection
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.data.normalizedIsrc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.abs

internal data class MusicSearchPage(val tracks: List<Track>, val nextPage: Int?)
internal data class DownloadSourceOption(
    val code: String,
    val track: Track,
    val sourceId: String = "",
    val host: String? = null,
    val isPrimary: Boolean = false,
)

/** 音源连通性测试结果，用于音源管理页「测试连接」结构化反馈。 */
internal data class ConnectionTestResult(
    val ok: Boolean,
    val elapsedMs: Long,
    val statusCode: Int? = null,
    val errorKind: HttpErrorKind? = null,
    val workingChannels: List<String> = emptyList(),
    val totalChannels: Int = 0,
    val detail: String? = null,
)

/** 下载弹窗可选音源渠道条目（按当前源 → 激活洛雪 JS → 自定义 v1 → 其余已启用自带源顺序排列）。 */
internal data class DownloadChannelChoice(
    val source: MusicSourceConfig,
    val isCurrentSource: Boolean,
    val poweredByLxName: String?,
    val host: String?,
)

internal object OnlineMusicSources {
    private const val TAG = "OnlineMusicSources"
    private const val DOWNLOAD_URL_CACHE_TTL_MS = 90_000L
    private val lookupSlots = Semaphore(3)
    private data class CachedLink(val url: String, val expiresAtMs: Long)
    private val downloadUrlCache = java.util.concurrent.ConcurrentHashMap<String, CachedLink>()

    private fun downloadCacheKey(trackId: String, quality: Quality, lxId: String?, allowCross: Boolean): String =
        "$trackId|${quality.name}|${lxId.orEmpty()}|$allowCross"

    internal fun invalidateDownloadUrl(trackId: String) {
        downloadUrlCache.keys.removeAll { it.startsWith("$trackId|") }
    }

    internal fun clearDownloadUrlCacheForTest() {
        downloadUrlCache.clear()
    }

    suspend fun search(
        source: MusicSourceConfig?,
        query: String,
        page: Int = 0,
        activeLx: LxSourceEntry? = null,
    ): MusicSearchPage? = withContext(Dispatchers.Default) {
        if (source == null) return@withContext null
        val platform = source.platformCode
        val lxUnlocked = platform != null && activeLx?.supportsPlatform(platform) == true
        when (source.id) {
            MusicSourceSelection.KUWO.id -> KuwoSource.search(query, page)
            MusicSourceSelection.NET_EASE.id -> NetEaseCatalog.search(query, page, unlockedByLx = lxUnlocked)
            MusicSourceSelection.QQ.id -> NativeCatalogs.searchQQ(query, page, downloadable = lxUnlocked)
            MusicSourceSelection.KUGOU.id -> NativeCatalogs.searchKugou(
                query, page, downloadable = true, prioritizeFree = !lxUnlocked,
            )
            MusicSourceSelection.MIGU.id -> NativeCatalogs.searchMigu(query, page, downloadable = lxUnlocked)
            MusicSourceSelection.FIVESING.id -> NativeCatalogs.searchFiveSing(query, page)
            else -> ImportedMusicSource.search(source, query, page)
        }
    }

    suspend fun discoverCharts(platform: String): List<MusicCollection>? = when (platform) {
        "kw" -> KuwoCollections.charts()
        "wy" -> NetEaseCatalog.charts()
        "tx" -> NativeCatalogs.qqCharts()
        "kg" -> NativeCatalogs.kugouCharts()
        else -> null
    }

    suspend fun discoverGroups(platform: String): List<CollectionGroup>? = when (platform) {
        "kw" -> KuwoCollections.groups()
        "wy" -> NetEaseCatalog.playlistGroups()
        "kg" -> NativeCatalogs.kugouPlaylistGroups()
        "tx" -> NativeCatalogs.qqPlaylistGroups()
        else -> null
    }

    suspend fun discoverPlaylists(platform: String, tagId: String?): List<MusicCollection>? = when (platform) {
        "kw" -> KuwoCollections.playlists(tagId)
        "wy" -> NetEaseCatalog.playlists(tagId)
        "kg" -> NativeCatalogs.kugouPlaylists(tagId)
        "tx" -> NativeCatalogs.qqPlaylists(tagId)
        else -> null
    }

    suspend fun discoverTracks(item: MusicCollection, page: Int, unlockedByLx: Boolean): MusicSearchPage? =
        when (item.platform) {
            "kw" -> KuwoCollections.tracks(item, page)?.let { result ->
                result.copy(tracks = result.tracks.map { it.copy(downloadable = true) })
            }
            "wy" -> if (page == 0) NetEaseCatalog.chartTracks(item.id) else null
            "tx" -> if (page == 0) {
                if (item.chart) NativeCatalogs.qqChartTracks(item.id, unlockedByLx)
                else NativeCatalogs.qqPlaylistTracks(item.id, unlockedByLx)
            } else null
            "kg" -> if (item.chart) NativeCatalogs.kugouChartTracks(item.id, page, downloadable = true)
            else NativeCatalogs.kugouPlaylistTracks(item.id, page, downloadable = true)
            else -> null
        }

    suspend fun playUrl(context: Context, track: Track, refresh: Boolean): String? {
        if (AppPrefs.offlineOnly(context)) return null
        val sel = MusicSourcePrefs.observe(context).value
        val preferred = AppPrefs.streamQuality(context)
        val effectiveQuality = resolvePlaybackQuality(sel, track, preferred)
        return resolvePlayUrl(
            track = track,
            quality = effectiveQuality,
            imported = { resolveViaLxOrNative(context, track, quality = effectiveQuality, download = false) },
            kuwoPrimary = {
                resolveKuwoWithLx(context, track, effectiveQuality, refresh = refresh, download = false)
            },
        )
    }

    /**
     * 计算当前音源支持的全部下载/播放档位（按 128k → 320k → FLAC 升序）：
     * - 激活洛雪 JS 且声明了具体音质表时，以脚本声明与原生自带能力取并集（不虚标不支持的高档）；
     * - 5sing 原生支持无损，自带 A/B 支持 128k+320k，自带 C 免登仅 128k。
     */
    internal fun supportedQualitiesFor(sources: MusicSourceSelection, cfg: MusicSourceConfig?): List<Quality> {
        if (cfg == null) return listOf(Quality.NORMAL, Quality.HIGH)
        val result = linkedSetOf<Quality>()
        val platform = cfg.platformCode
        val lx = sources.activeLxSource
        val lxSupports = platform != null && lx?.supportsPlatform(platform) == true
        if (lxSupports) {
            val qs = lx!!.qualitiesFor(platform!!).map { it.lowercase() }
            if (qs.isEmpty()) {
                result += listOf(Quality.NORMAL, Quality.HIGH, Quality.LOSSLESS)
            } else {
                if (qs.any { it == "128k" || it == "192k" }) result += Quality.NORMAL
                if (qs.any { it == "320k" }) result += Quality.HIGH
                if (qs.any { it.contains("flac") }) result += Quality.LOSSLESS
                if (result.isEmpty()) result += Quality.NORMAL
            }
        }
        val builtinOn = !cfg.isBuiltin || sources.isBuiltinEnabled(cfg.id)
        if (builtinOn) {
            when (cfg.id) {
                MusicSourceSelection.KUWO.id, MusicSourceSelection.NET_EASE.id -> {
                    result += Quality.NORMAL
                    result += Quality.HIGH
                }
                MusicSourceSelection.FIVESING.id -> {
                    result += listOf(Quality.NORMAL, Quality.HIGH, Quality.LOSSLESS)
                }
                MusicSourceSelection.KUGOU.id -> {
                    result += Quality.NORMAL
                }
                else -> if (!cfg.isBuiltin) result += Quality.NORMAL
            }
        }
        if (result.isEmpty()) result += Quality.NORMAL
        return listOf(Quality.NORMAL, Quality.HIGH, Quality.LOSSLESS).filter { it in result }
    }

    /**
     * 在线播放音质解析：在用户偏好档位（默认中档 HIGH）范围内取当前音源支持的最高品质；
     * 若用户选择「最高可用（LOSSLESS）」，则音源支持多高即按多高请求（缺档再由各源逐级向下回落）。
     */
    internal fun resolvePlaybackQuality(
        sources: MusicSourceSelection,
        track: Track,
        preferred: Quality,
    ): Quality {
        val supported = supportedQualitiesFor(sources, sourceOfTrack(sources, track))
        val highest = supported.lastOrNull() ?: Quality.NORMAL
        return when (preferred) {
            Quality.LOSSLESS -> highest
            Quality.HIGH -> if (Quality.HIGH in supported) Quality.HIGH else highest
            Quality.NORMAL, Quality.LOW -> Quality.NORMAL
        }
    }

    /** 判断音源通道当前是否具备实际取链能力（排除未激活对应脚本的 E/F 空壳通道）。 */
    internal fun canResolveChannel(sources: MusicSourceSelection, cfg: MusicSourceConfig): Boolean {
        val platform = cfg.platformCode
        val lxSupports = platform != null && sources.activeLxSource?.supportsPlatform(platform) == true
        if (lxSupports) return true
        if (!cfg.isBuiltin) return true
        if (!sources.isBuiltinEnabled(cfg.id)) return false
        return cfg.id in setOf(
            MusicSourceSelection.KUWO.id,
            MusicSourceSelection.NET_EASE.id,
            MusicSourceSelection.KUGOU.id,
            MusicSourceSelection.FIVESING.id,
        )
    }

    /**
     * 按音质档位获取下载直链：
     * - 90 秒短 TTL 复用下载弹窗预览探测已校验的直链，避免 1 秒双连击触发上游接口频控；
     * - 优先使用用户激活的洛雪 JS 音源，失败按已启用原生源及单次跨源同录音回落（不重复执行两遍）。
     */
    suspend fun downloadUrl(
        context: Context,
        track: Track,
        quality: Quality = Quality.HIGH,
        allowCrossFallback: Boolean = false,
        bypassCache: Boolean = false,
    ): String? {
        if (AppPrefs.offlineOnly(context)) return null
        val sel = MusicSourcePrefs.observe(context).value
        val activeLxId = sel.activeLxSourceId
        val cacheKey = downloadCacheKey(track.id, quality, activeLxId, allowCrossFallback)
        val exactKey = downloadCacheKey(track.id, quality, activeLxId, false)
        val now = System.currentTimeMillis()
        if (!bypassCache) {
            (downloadUrlCache[cacheKey] ?: downloadUrlCache[exactKey])
                ?.takeIf { it.expiresAtMs > now }
                ?.let { return it.url }
        }
        val activeLx = sel.activeLxSource
        val unlockedByLx = activeLx != null && sourceOfTrack(sel, track)?.platformCode?.let(activeLx::supportsPlatform) == true
        val effectiveTrack = if (unlockedByLx || allowCrossFallback) track.copy(downloadable = true) else track
        val primary = resolveDownloadUrl(
            track = effectiveTrack,
            quality = quality,
            imported = {
                // 统一在顶层做单次跨源回落，避免 resolveViaLxOrNative 与外层重复查两遍。
                resolveViaLxOrNative(
                    context, effectiveTrack, quality = quality, download = true, allowCrossFallback = false,
                )
            },
            kuwoPrimary = {
                resolveKuwoWithLx(context, effectiveTrack, quality, refresh = false, download = true)
            },
        )
        val resolved = primary ?: if (allowCrossFallback) {
            val originId = sourceOfTrack(sel, track)?.id.orEmpty()
            crossSourceFallbackUrl(context, sel, track, originId, quality, download = true)
        } else {
            null
        }
        if (!resolved.isNullOrBlank()) {
            val exp = System.currentTimeMillis() + DOWNLOAD_URL_CACHE_TTL_MS
            downloadUrlCache[cacheKey] = CachedLink(resolved, exp)
            if (primary != null) downloadUrlCache[exactKey] = CachedLink(resolved, exp)
            if (downloadUrlCache.size > 64) {
                val cutoff = System.currentTimeMillis()
                downloadUrlCache.entries.removeIf { it.value.expiresAtMs <= cutoff }
            }
        }
        return resolved
    }

    /** 播放直链分发核心（无 Context 依赖，便于纯 JVM 单测验证回落与异常边界）。 */
    internal suspend fun resolvePlayUrl(
        track: Track,
        quality: Quality = Quality.NORMAL,
        imported: suspend () -> String? = { null },
        kuwoPrimary: suspend () -> String? = { null },
        fallback: MusicLinkProvider = YinyueSource,
    ): String? = when (track.source) {
        TrackSource.Imported -> imported()
        TrackSource.Kuwo -> kuwoPrimary() ?: safeFallback("playUrl") { fallback.playUrl(track.id, quality) }
        else -> null
    }

    /** 下载直链分发核心（默认 HIGH 档，异常由内部吞掉并写日志后返回 null）。 */
    internal suspend fun resolveDownloadUrl(
        track: Track,
        quality: Quality = Quality.HIGH,
        imported: suspend () -> String? = { null },
        kuwoPrimary: suspend () -> String? = { null },
        fallback: MusicLinkProvider = YinyueSource,
    ): String? =
        if (!track.downloadable) null
        else when (track.source) {
            TrackSource.Imported -> imported()
            TrackSource.Kuwo -> kuwoPrimary() ?: safeFallback("downloadUrl") { fallback.downloadUrl(track.id, quality) }
            else -> null
        }

    private suspend fun resolveKuwoWithLx(
        context: Context,
        track: Track,
        quality: Quality,
        refresh: Boolean,
        download: Boolean,
    ): String? {
        val rid = track.id.removePrefix("kuwo:").takeIf { it.isNotEmpty() && it != track.id } ?: return null
        val sel = MusicSourcePrefs.observe(context).value
        val activeLx = sel.activeLxSource
        if (activeLx != null && activeLx.supportsPlatform("kw")) {
            LxJsEngine.resolveMusicUrl(context, activeLx, "kw", rid, track, quality)?.let { return it }
        }
        if (!sel.isBuiltinEnabled(MusicSourceSelection.KUWO.id)) return null
        val direct = if (download) KuwoSource.downloadUrl(context, track, quality)
        else KuwoSource.playUrl(context, track, refresh, quality)
        if (direct != null) return direct
        if (!download) {
            return crossSourceFallbackUrl(context, sel, track, MusicSourceSelection.KUWO.id, quality, download = false)
        }
        return null
    }

    private suspend fun resolveViaLxOrNative(
        context: Context,
        track: Track,
        quality: Quality,
        download: Boolean,
        allowCrossFallback: Boolean = !download,
    ): String? {
        val sel = MusicSourcePrefs.observe(context).value
        val activeLx = sel.activeLxSource
        var originSourceId: String? = null
        // 1. 匹配标准通道（A~D 原生免登播/下全放开；E/F 与 A~D 均优先走已激活洛雪 JS 解析源）
        for (platformCfg in MusicSourceSelection.ALL_PLATFORMS) {
            val remoteId = platformCfg.remoteTrackId(track.id) ?: continue
            originSourceId = platformCfg.id
            val platform = platformCfg.platformCode
            if (platform != null && activeLx != null && activeLx.supportsPlatform(platform)) {
                LxJsEngine.resolveMusicUrl(context, activeLx, platform, remoteId, track, quality)?.let { return it }
            }
            if (sel.isBuiltinEnabled(platformCfg.id)) {
                val direct = when (platformCfg.id) {
                    MusicSourceSelection.NET_EASE.id -> NetEaseCatalog.playUrl(remoteId, quality)
                        ?: NetEaseCatalog.findFreeAlternativeUrl(track, remoteId, quality)
                    MusicSourceSelection.KUGOU.id -> NativeCatalogs.kugouFreePlayUrl(remoteId)
                        ?: NativeCatalogs.findKugouFreeAlternativeUrl(track, remoteId)
                    MusicSourceSelection.FIVESING.id -> NativeCatalogs.fiveSingAudioUrl(remoteId, quality)
                    else -> null
                }
                if (direct != null) return direct
            }
            // 原生免费直链不可用（如音源 C 付费曲目）时，自动从其他已启用音源匹配同录音无缝回落。
            if (allowCrossFallback) {
                crossSourceFallbackUrl(context, sel, track, originSourceId, quality, download)?.let { return it }
            }
            return null
        }
        // 2. 匹配用户导入的青律 v1 JSON 源
        val config = sel.configs.firstOrNull { it.remoteTrackId(track.id) != null } ?: return null
        val id = config.remoteTrackId(track.id) ?: return null
        val path = if (download) config.downloadPath ?: return null else config.playPath
        return ImportedMusicSource.link(config, path, id)
    }

    /** 定位曲目当前所属的音源配置（内置 A~F 或自定义 v1）。 */
    internal fun sourceOfTrack(sources: MusicSourceSelection, track: Track): MusicSourceConfig? {
        if (track.source == TrackSource.Kuwo) return MusicSourceSelection.KUWO
        return (MusicSourceSelection.ALL_PLATFORMS + sources.configs)
            .firstOrNull { it.remoteTrackId(track.id) != null }
    }

    /**
     * 按确定优先级排列下载弹窗的可选音源：
     * 1. 当前曲目所在音源置顶（若仍处于启用/可用状态）；
     * 2. 被激活洛雪 JS 赋能的其他已启用标准通道（按 A→B→C→D→E→F）；
     * 3. 已导入的可下载自定义 v1 源；
     * 4. 其余已启用的自带免登源（按 A→B→C→D）。
     */
    internal fun orderDownloadChannels(
        sources: MusicSourceSelection,
        track: Track,
    ): List<DownloadChannelChoice> {
        val current = sourceOfTrack(sources, track)
        val activeLx = sources.activeLxSource
        val enabledList = sources.activeSearchSources.filter { cfg ->
            if (cfg.isBuiltin) {
                val lxSupports = activeLx != null && cfg.platformCode?.let(activeLx::supportsPlatform) == true
                cfg.id in MusicSourceSelection.ALL_BUILTINS.map { it.id } || lxSupports
            } else {
                cfg.downloadPath != null
            }
        }
        val candidates = linkedMapOf<String, MusicSourceConfig>()
        if (current != null && (current.downloadPath != null || current.isBuiltin)) {
            val currentAllowed = current.id in enabledList.map { it.id } || track.downloadable
            if (currentAllowed) candidates[current.id] = current
        }
        // 优先排入由激活洛雪 JS 支持的通道
        if (activeLx != null) {
            enabledList.filter { cfg ->
                cfg.isBuiltin && cfg.platformCode?.let(activeLx::supportsPlatform) == true
            }.forEach { candidates.putIfAbsent(it.id, it) }
        }
        // 其次排入自定义 v1 可下载源
        enabledList.filterNot { it.isBuiltin }.forEach { candidates.putIfAbsent(it.id, it) }
        // 最后排入其余已启用自带源（顺序已按 A→B→C→D）
        enabledList.filter { it.isBuiltin }.forEach { candidates.putIfAbsent(it.id, it) }

        return candidates.values.map { cfg ->
            val lxName = if (cfg.isBuiltin && activeLx != null && cfg.platformCode?.let(activeLx::supportsPlatform) == true) {
                activeLx.name
            } else null
            DownloadChannelChoice(
                source = cfg,
                isCurrentSource = cfg.id == current?.id,
                poweredByLxName = lxName,
                host = if (cfg.isBuiltin) null else cfg.displayHost,
            )
        }
    }

    /** 在指定目标音源中搜索并严格校验同录音曲目（防错配成 Live / DJ / 伴奏 / 翻唱）。 */
    suspend fun findSameTrackInSource(
        source: MusicSourceConfig,
        target: Track,
        activeLx: LxSourceEntry? = null,
        allowRelaxedDuration: Boolean = false,
    ): Track? {
        if (source.id == sourceOfTrack(MusicSourceSelection(configs = listOf(source)), target)?.id) return target
        if (source.recordingPath != null && !target.isrc.isNullOrBlank()) {
            ImportedMusicSource.recording(source, target.isrc)?.takeIf { sameRecording(target, it) }?.let { return it }
        }
        val query = listOf(target.title, target.artist).filter(String::isNotBlank).joinToString(" ").trim()
        if (query.isEmpty()) return null
        val page = search(source, query, page = 0, activeLx = activeLx) ?: return null
        return pickBestSameTrack(target, page.tracks) ?: if (allowRelaxedDuration) {
            rankSameTrackCandidates(
                target = target,
                candidates = page.tracks.filter { it.durationMs <= 0L || it.durationMs >= 60_000L },
                maxDurationDiffMs = 25_000L,
                requireExactTitleWhenRelaxed = true,
            ).firstOrNull()
        } else null
    }

    /** 纯逻辑同曲匹配打分：校验歌名归一化、艺人交集、时长误差与录音版本无冲突。 */
    internal fun pickBestSameTrack(
        target: Track,
        candidates: List<Track>,
        maxDurationDiffMs: Long = 5_000L,
    ): Track? = rankSameTrackCandidates(target, candidates, maxDurationDiffMs).firstOrNull()

    /** 返回按匹配分降序排列的全部合规同曲候选，供同源替代与跨源回落复用。 */
    internal fun rankSameTrackCandidates(
        target: Track,
        candidates: List<Track>,
        maxDurationDiffMs: Long = 5_000L,
        requireExactTitleWhenRelaxed: Boolean = false,
    ): List<Track> {
        val normTitle = normalizeMatchKey(target.title)
        if (normTitle.isEmpty()) return emptyList()
        val targetArtists = splitArtists(target.artist)
        val targetVersion = LyricVersion(target.title, target.artist, target.album)
        val scored = mutableListOf<Pair<Track, Int>>()
        for (cand in candidates) {
            if (!cand.downloadable && cand.source == TrackSource.Local) continue
            val candTitle = normalizeMatchKey(cand.title)
            val titleExact = candTitle == normTitle
            val titleContains = !titleExact && (candTitle.contains(normTitle) || normTitle.contains(candTitle))
            if (!titleExact && !titleContains) continue
            if (targetVersion.hasTitleConflict(cand.title)) continue
            val diffMs = if (target.durationMs > 0L && cand.durationMs > 0L) abs(target.durationMs - cand.durationMs) else 0L
            if (target.durationMs > 0L && cand.durationMs > 0L && diffMs > maxDurationDiffMs) continue
            if (requireExactTitleWhenRelaxed && diffMs > 5_000L && !titleExact) continue
            val candArtists = splitArtists(cand.artist)
            val artistOverlap = targetArtists.isEmpty() || candArtists.isEmpty() ||
                targetArtists.any { ta -> candArtists.any { ca -> ca == ta || ca.contains(ta) || ta.contains(ca) } }
            if (!artistOverlap) continue
            var score = if (titleExact) 100 else 60
            if (targetArtists.isNotEmpty() && candArtists.isNotEmpty() &&
                targetArtists.any { it in candArtists }
            ) score += 35
            if (target.durationMs > 0L && cand.durationMs > 0L) {
                score += when {
                    diffMs <= 1500L -> 25
                    diffMs <= 3000L -> 15
                    diffMs <= 5000L -> 5
                    else -> -10
                }
            }
            scored += cand to score
        }
        return scored.sortedByDescending { it.second }.map { it.first }
    }

    private fun normalizeMatchKey(raw: String): String =
        raw.lowercase().replace(Regex("""[\s\-_()（）\[\]【】·.,，。'"!?！？/]+"""), "")

    private fun splitArtists(raw: String): Set<String> =
        raw.split('/', '&', '、', ',', '，', ';')
            .map { normalizeMatchKey(it) }
            .filter { it.isNotEmpty() }
            .toSet()

    private suspend fun crossSourceFallbackUrl(
        context: Context,
        sel: MusicSourceSelection,
        track: Track,
        originSourceId: String,
        quality: Quality,
        download: Boolean,
    ): String? {
        // 仅尝试真正具备取链能力的备选通道（过滤未激活脚本的空壳 E/F），不再硬截断前 3 个。
        val fallbackSources = sel.activeSearchSources.filter { cfg ->
            cfg.id != originSourceId && canResolveChannel(sel, cfg)
        }
        for (altSource in fallbackSources) {
            val matched = findSameTrackInSource(
                source = altSource,
                target = track,
                activeLx = sel.activeLxSource,
                allowRelaxedDuration = !download,
            ) ?: continue
            val altQuality = if (download) quality else resolvePlaybackQuality(sel, matched, quality)
            val url = when (matched.source) {
                TrackSource.Kuwo -> resolveKuwoWithLx(context, matched, altQuality, refresh = false, download = download)
                TrackSource.Imported -> resolveViaLxOrNative(context, matched, altQuality, download, allowCrossFallback = false)
                else -> null
            }
            if (!url.isNullOrBlank()) return url
        }
        return null
    }

    /** 探测洛雪 JS 脚本在各支持通道的真实取链连通性，供音源页「测试连接」按钮使用。 */
    suspend fun testLxSource(context: Context, entry: LxSourceEntry): ConnectionTestResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val raw = LxSourceStore.readScript(context, entry.id)
            ?: return@withContext ConnectionTestResult(
                ok = false, elapsedMs = System.currentTimeMillis() - start,
                errorKind = HttpErrorKind.ParseError, detail = "Script missing",
            )
        val report = LxJsEngine.ensureLoaded(context, entry, raw)
        if (!report.ok) {
            return@withContext ConnectionTestResult(
                ok = false, elapsedMs = System.currentTimeMillis() - start,
                errorKind = HttpErrorKind.Network, detail = report.error,
            )
        }
        val channels = (if (report.platforms.isNotEmpty()) report.platforms else entry.platforms).distinct()
        val probeMap = mapOf(
            "kw" to Track("kuwo:228908", "晴天", "周杰伦", "叶惠美", "4:29", durationMs = 269_000L, source = TrackSource.Kuwo),
            "wy" to Track(MusicSourceSelection.NET_EASE.trackId("186016") ?: "wy:186016", "晴天", "周杰伦", "叶惠美", "4:29", durationMs = 269_000L, source = TrackSource.Imported),
            "tx" to Track(MusicSourceSelection.QQ.trackId("0039MnYb0qxYhV") ?: "tx:0039MnYb0qxYhV", "晴天", "周杰伦", "叶惠美", "4:29", durationMs = 269_000L, source = TrackSource.Imported),
            "kg" to Track(MusicSourceSelection.KUGOU.trackId("F7DEE95F6CEB9733F8AF59EC636F888C") ?: "kg:1", "刚好遇见你", "冯提莫", "", "3:20", durationMs = 200_000L, source = TrackSource.Imported),
            "mg" to Track(MusicSourceSelection.MIGU.trackId("60054701923") ?: "mg:1", "晴天", "周杰伦", "叶惠美", "4:29", durationMs = 269_000L, source = TrackSource.Imported),
        )
        val working = mutableListOf<String>()
        var tested = 0
        for (platform in channels) {
            val sample = probeMap[platform.lowercase()] ?: continue
            tested++
            val rid = when (platform.lowercase()) {
                "kw" -> "228908"
                "wy" -> "186016"
                "tx" -> "0039MnYb0qxYhV"
                "kg" -> "F7DEE95F6CEB9733F8AF59EC636F888C"
                "mg" -> "60054701923"
                else -> continue
            }
            val url = LxJsEngine.resolveMusicUrl(context, entry, platform.lowercase(), rid, sample, Quality.NORMAL)
            if (!url.isNullOrBlank()) {
                MusicSourceSelection.builtinForPlatform(platform)?.displayCode?.let { working += it }
            }
        }
        val elapsed = System.currentTimeMillis() - start
        val orderedWorking = MusicSourceSelection.ALL_PLATFORMS.map { it.displayCode }.filter { it in working }
        ConnectionTestResult(
            ok = orderedWorking.isNotEmpty(),
            elapsedMs = elapsed,
            workingChannels = orderedWorking,
            totalChannels = tested.coerceAtLeast(channels.size),
        )
    }

    private suspend fun safeFallback(stage: String, block: suspend () -> String?): String? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val msg = "$stage fallback failed: ${e.javaClass.simpleName}: ${e.message}"
        runCatching { Log.w(TAG, msg, e) }.onFailure { System.err.println("$TAG: $msg") }
        null
    }

    fun sameRecording(track: Track, other: Track): Boolean =
        track.isrc != null && track.isrc == other.isrc && other.downloadable &&
            track.durationMs > 0 && other.durationMs > 0 && abs(track.durationMs - other.durationMs) <= 2000

    fun hasAlternative(configs: List<MusicSourceConfig>, track: Track): Boolean =
        track.isrc != null && track.durationMs > 0 && configs.any { it.canLookUp(track) }

    suspend fun downloadAlternatives(configs: List<MusicSourceConfig>, track: Track): List<DownloadSourceOption> =
        coroutineScope {
            val isrc = track.isrc ?: return@coroutineScope emptyList()
            configs.filter { it.canLookUp(track) }.map { config ->
                async {
                    lookupSlots.withPermit {
                        val matched = ImportedMusicSource.recording(config, isrc)
                        matched?.takeIf { sameRecording(track, it) }?.let { DownloadSourceOption(config.displayCode, it) }
                    }
                }
            }.awaitAll().filterNotNull()
        }

    private fun MusicSourceConfig.canLookUp(track: Track): Boolean =
        downloadPath != null && recordingPath != null && remoteTrackId(track.id) == null
}

internal object ImportedMusicSource {
    private const val PAGE_SIZE = 30
    private const val MAX_RESPONSE_CHARS = 1024 * 1024

    @Volatile var lastFailure: HttpOutcome.Failure? = null
        private set

    suspend fun search(source: MusicSourceConfig, query: String, page: Int): MusicSearchPage? {
        val response = request(source.origin + source.searchPath + "?q=${encode(query)}&page=$page&limit=$PAGE_SIZE")
            ?: return null
        return parsePage(source, query, page, response)
    }

    suspend fun link(source: MusicSourceConfig, path: String, id: String): String? =
        request(source.origin + path + "?id=${encode(id)}")?.let(::parseLink)

    suspend fun recording(source: MusicSourceConfig, isrc: String): Track? {
        val path = source.recordingPath ?: return null
        val row = request(source.origin + path + "?isrc=${encode(isrc)}")?.optJSONObject("item") ?: return null
        return parseTrack(source, row)
    }

    /** 发送一次最小查询验证自定义 v1 音源连通性、响应状态码、JSON 协议合规性与耗时。 */
    suspend fun testConnection(source: MusicSourceConfig): ConnectionTestResult {
        val url = source.origin + source.searchPath + "?q=music&page=0&limit=1"
        val outcome = QinlyHttp.getText(
            url = url,
            headers = mapOf("Accept" to "application/json"),
            connectTimeoutMs = 8_000,
            readTimeoutMs = 8_000,
            maxBytes = MAX_RESPONSE_CHARS,
            followRedirects = false,
            allowHttp = false,
            allowPrivateHosts = false,
            retryOnce = false,
            breaker = null,
        )
        return when (outcome) {
            is HttpOutcome.Failure -> ConnectionTestResult(
                ok = false,
                elapsedMs = outcome.elapsedMs,
                statusCode = outcome.statusCode,
                errorKind = outcome.kind,
                detail = outcome.detail,
            )
            is HttpOutcome.Ok -> {
                val parsed = try { JSONObject(outcome.value) } catch (_: JSONException) { null }
                val validSchema = parsed?.optJSONArray("items") != null
                ConnectionTestResult(
                    ok = validSchema,
                    elapsedMs = outcome.elapsedMs,
                    statusCode = outcome.statusCode,
                    errorKind = if (validSchema) null else HttpErrorKind.ParseError,
                )
            }
        }
    }

    internal fun parseLink(response: JSONObject): String? =
        response.optString("url").trim().let(MusicSourceConfig::httpsUri)?.toASCIIString()

    internal fun parsePage(
        source: MusicSourceConfig,
        query: String,
        page: Int,
        response: JSONObject,
    ): MusicSearchPage? {
        val rows = response.optJSONArray("items") ?: return null
        val candidates = (0 until minOf(rows.length(), PAGE_SIZE)).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val track = parseTrack(source, row) ?: return@mapNotNull null
            SearchHit(track, original = row.opt("original") as? Boolean)
        }
        if (candidates.isEmpty() && rows.length() > 0) return null
        val nextPage = response.optInt("nextPage", -1).takeIf { it > page && candidates.isNotEmpty() }
        return MusicSearchPage(SearchRanking.rank(candidates, query), nextPage)
    }

    private fun parseTrack(source: MusicSourceConfig, row: JSONObject): Track? {
        val id = (row.opt("id") as? String)?.let(source::trackId) ?: return null
        val title = (row.opt("title") as? String)?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val durationMs = row.optLong("durationMs").takeIf { it in 1..86_400_000L } ?: 0L
        val seconds = durationMs / 1000
        val duration = if (durationMs <= 0) "--:--" else "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
        return Track(
            id = id,
            title = title.take(300),
            artist = (row.opt("artist") as? String).orEmpty().take(300),
            album = (row.opt("album") as? String).orEmpty().take(300),
            duration = duration,
            durationMs = durationMs,
            source = TrackSource.Imported,
            artworkUrl = (row.opt("artworkUrl") as? String)?.trim()
                ?.let(MusicSourceConfig::httpsUri)?.toASCIIString(),
            downloadable = source.downloadPath != null && row.optBoolean("downloadable", true),
            isrc = row.optString("isrc").normalizedIsrc(),
        )
    }

    private suspend fun request(url: String): JSONObject? {
        val outcome = QinlyHttp.getText(
            url = url,
            headers = mapOf("Accept" to "application/json"),
            connectTimeoutMs = 8_000,
            readTimeoutMs = 8_000,
            maxBytes = MAX_RESPONSE_CHARS,
            followRedirects = false,
            allowHttp = false,
            allowPrivateHosts = false,
            retryOnce = true,
            breaker = QinlyHttp.sourceBreaker,
        )
        return when (outcome) {
            is HttpOutcome.Ok -> {
                lastFailure = null
                try {
                    JSONObject(outcome.value)
                } catch (_: JSONException) {
                    lastFailure = HttpOutcome.Failure(HttpErrorKind.ParseError, outcome.statusCode, elapsedMs = outcome.elapsedMs)
                    null
                }
            }
            is HttpOutcome.Failure -> {
                lastFailure = outcome
                null
            }
        }
    }

    private fun encode(text: String) = URLEncoder.encode(text, "UTF-8")
}
