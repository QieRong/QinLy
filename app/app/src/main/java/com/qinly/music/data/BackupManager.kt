package com.qinly.music.data

import android.content.Context
import com.qinly.music.qinlyContainer
import com.qinly.music.playback.AudioEffectsEngine
import com.qinly.music.playback.DesktopLyricColor
import com.qinly.music.playback.EqPreset
import com.qinly.music.playback.EqualizerSettings
import com.qinly.music.playback.LyricScrollPolicy
import com.qinly.music.playback.ReplayGainMode
import com.qinly.music.playback.ReplayGainSettings
import com.qinly.music.playback.TempCacheEvictor
import com.qinly.music.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.OutputStream
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs

internal enum class RestoreStrategy { Merge, Overwrite }

internal data class BackupSettings(
    val themeMode: String = ThemeMode.System.name,
    val lang: String = "zh",
    val microFade: Boolean = true,
    val lyricTranslation: Boolean = true,
    val lyricRomaji: Boolean = true,
    val lockScreenLyrics: Boolean = false,
    val bluetoothLyrics: Boolean = false,
    val desktopLyrics: Boolean = false,
    val desktopLyricColor: String = DesktopLyricColor.Purple.id,
    val wifiDownloadsOnly: Boolean = false,
    val offlineOnly: Boolean = false,
    val tempCacheLimitMb: Int = TempCacheEvictor.DEFAULT_LIMIT_MB,
    val minLocalDurationSec: Int = 30,
    val replayGain: ReplayGainSettings = ReplayGainSettings(),
    val equalizer: EqualizerSettings = EqualizerSettings(),
)

internal data class TrackFingerprint(
    val originalId: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
)

internal data class BackupPayload(
    val schemaVersion: Int = BackupManager.CURRENT_SCHEMA_VERSION,
    val appVersion: String = "0.7.0.3",
    val exportedAtMs: Long = System.currentTimeMillis(),
    val playlists: List<UserPlaylist> = emptyList(),
    val favoriteIds: Set<String> = emptySet(),
    val favoriteOnlineTracks: List<Track> = emptyList(),
    val favoriteLocalFingerprints: List<TrackFingerprint> = emptyList(),
    val songEdits: List<StoredSongEdit> = emptyList(),
    val settings: BackupSettings = BackupSettings(),
    val listeningRecords: List<ListeningRecord> = emptyList(),
    val hasListeningRecords: Boolean = true,
)

internal sealed interface BackupParseResult {
    data class Valid(val payload: BackupPayload) : BackupParseResult
    data object InvalidFormat : BackupParseResult
    data object ChecksumMismatch : BackupParseResult
    data class UnsupportedVersion(val version: Int) : BackupParseResult
}

internal data class BackupMatchPreview(
    val matchedLocalTracks: Int,
    val totalLocalTracks: Int,
    val skippedCount: Int = (totalLocalTracks - matchedLocalTracks).coerceAtLeast(0),
    val skippedByReason: Map<BackupMatchSkipReason, Int> = emptyMap(),
)

internal data class BackupRestoreOutcome(
    val ok: Boolean,
    val playlistsCount: Int = 0,
    val favoritesCount: Int = 0,
    val editsCount: Int = 0,
    val rollbackFailed: Boolean = false,
    val catalogChanged: Boolean = false,
)

/**
 * SAF JSON 备份与恢复管理器（零第三方依赖、纯 Kotlin 编解码、SHA-256 校验、跨机指纹重绑与事务快照回滚）。
 * 隐私边界：绝不包含音频原件二进制、外部音源脚本、凭据与下载临时路径。
 */
internal object BackupManager {
    const val CURRENT_SCHEMA_VERSION = 2
    private const val APP_NAME = "Qinly"

    private val restoreMutex = Mutex()
    const val FILE_LIMIT = 16 * 1024 * 1024

    private fun envelope(payload: BackupPayload, limit: Int): Map<String, Any?> {
        val body = encodeBodyMap(payload)
        val checksum = digestJson(body, limit)
        return linkedMapOf(
            "schemaVersion" to payload.schemaVersion,
            "app" to APP_NAME,
            "appVersion" to payload.appVersion,
            "exportedAt" to payload.exportedAtMs,
            "checksumSha256" to checksum,
            "body" to body,
        )
    }

    fun encode(payload: BackupPayload, pretty: Boolean = true): String =
        BackupJson.stringify(envelope(payload, FILE_LIMIT), pretty)

    // 先按实际 UTF-8 字节预检整个文件，超限时不打开、更不截断目标文件。
    fun writeLimited(payload: BackupPayload, limit: Int = FILE_LIMIT, open: () -> OutputStream) {
        val root = envelope(payload, limit)
        BackupByteSink(limit).bufferedWriter().use { BackupJson.writeValue(it, root) }
        open().bufferedWriter().use { BackupJson.writeValue(it, root) }
    }

    private fun digestJson(value: Any?, limit: Int): String {
        val digest = MessageDigest.getInstance("SHA-256")
        BackupByteSink(limit, digest).bufferedWriter().use { BackupJson.writeValue(it, value) }
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    fun decode(rawJson: String): BackupParseResult {
        val root = BackupJson.parseObject(rawJson) ?: return BackupParseResult.InvalidFormat
        val app = root["app"] as? String ?: return BackupParseResult.InvalidFormat
        if (app != APP_NAME) return BackupParseResult.InvalidFormat
        val rawVersion = root["schemaVersion"] as? Number ?: return BackupParseResult.InvalidFormat
        val versionDouble = rawVersion.toDouble()
        val version = rawVersion.toInt()
        if (versionDouble != version.toDouble() || version <= 0) return BackupParseResult.InvalidFormat
        if (version > CURRENT_SCHEMA_VERSION) return BackupParseResult.UnsupportedVersion(version)

        @Suppress("UNCHECKED_CAST")
        val bodyMap = root["body"] as? Map<String, Any?> ?: return BackupParseResult.InvalidFormat
        val expectedChecksum = (root["checksumSha256"] as? String)?.trim().orEmpty()
        val actualChecksum = try {
            digestJson(bodyMap, FILE_LIMIT)
        } catch (_: BackupTooLarge) {
            return BackupParseResult.InvalidFormat
        }
        if (expectedChecksum.isEmpty() || !expectedChecksum.equals(actualChecksum, ignoreCase = true)) {
            return BackupParseResult.ChecksumMismatch
        }

        val appVersion = (root["appVersion"] as? String)?.ifBlank { "0.7.0.3" } ?: "0.7.0.3"
        val exportedAt = (root["exportedAt"] as? Number)?.toLong() ?: 0L
        val payload = decodeBody(version, appVersion, exportedAt, bodyMap) ?: return BackupParseResult.InvalidFormat
        return BackupParseResult.Valid(payload)
    }

    /** 构造预览与提交共用的跨设备本地曲目匹配表（绑定曲库快照指纹）。 */
    fun previewLocalMatchPlan(
        payload: BackupPayload,
        localCatalog: List<Track>,
        catalogReady: Boolean = true,
        hasPermission: Boolean = true,
    ): BackupLocalMatchPlan = BackupLocalMatcher.buildPlan(payload, localCatalog, catalogReady, hasPermission)

    /** 跨设备本地曲目指纹匹配预览：计算备份里的本地曲目在本机曲库能重绑的数量与跳过明细。 */
    fun previewLocalMatch(
        payload: BackupPayload,
        localCatalog: List<Track>,
        catalogReady: Boolean = true,
        hasPermission: Boolean = true,
    ): BackupMatchPreview = previewLocalMatchPlan(payload, localCatalog, catalogReady, hasPermission).toPreview()

    /**
     * 流式限额读取 UTF-8 备份文本：累计超过 [maxBytes] 立即终止返回 null，
     * 避免用户误选超大文件时一次性 `readBytes()` 引发 OOM。
     */
    internal fun readUtf8Limited(input: InputStream, maxBytes: Int): String? {
        if (maxBytes <= 0) return null
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    /** 跨设备重绑歌单、收藏与歌曲编辑（与预览共用同一匹配表，严禁错绑占旧键的本机其他曲目）。 */
    fun rebindToLocalCatalog(
        payload: BackupPayload,
        localCatalog: List<Track>,
        plan: BackupLocalMatchPlan = previewLocalMatchPlan(payload, localCatalog),
    ): BackupPayload = BackupLocalMatcher.rebind(payload, plan)

    /** 为缺少原曲指纹的本地编辑补齐曲库原始信息；找不到原曲则保留 null，绝不拿改过显示名捏造指纹。 */
    internal fun enrichEditsWithOriginalFingerprints(
        edits: List<StoredSongEdit>,
        localCatalog: List<Track>,
    ): List<StoredSongEdit> {
        if (edits.isEmpty() || localCatalog.isEmpty()) return edits
        val byKey = LinkedHashMap<String, Track>(localCatalog.size * 2)
        for (t in localCatalog) {
            if (t.source != TrackSource.Local || t.title.isBlank()) continue
            byKey[SongEdits.keyFor(t)] = t
            byKey.putIfAbsent(t.id, t)
        }
        return edits.map { e ->
            if (e.originalFingerprint != null) e
            else {
                val orig = byKey[e.key]
                if (orig != null) {
                    e.copy(
                        originalFingerprint = TrackFingerprint(
                            originalId = orig.id,
                            title = orig.title,
                            artist = orig.artist,
                            album = orig.album,
                            durationMs = orig.durationMs,
                        ),
                    )
                } else e
            }
        }
    }

    /** 过滤备份导出中的本机封面 URI；仅内部回滚快照可保留完整本机 URI，防止回滚丢失原封面。 */
    internal fun sanitizeEditsForSnapshot(
        edits: List<StoredSongEdit>,
        includeLocalArtworkUris: Boolean,
    ): List<StoredSongEdit> = if (includeLocalArtworkUris) edits else edits.map { it.copy(artworkUri = null) }

    /** 采集当前设备的完整可备份数据快照。对外导出默认剥离本机封面 URI；回滚快照传 `includeLocalArtworkUris = true`。 */
    suspend fun capture(
        context: Context,
        localCatalog: List<Track>,
        includeLocalArtworkUris: Boolean = false,
    ): BackupPayload = withContext(Dispatchers.IO) {
        val prefs = AppPrefs.unifiedPrefs(context)
        val playlists = UserPlaylists.observe(context).value
        val favIds = AppPrefs.favorites(context)
        val onlineFavs = AppPrefs.onlineFavorites(context)
        val localById = localCatalog.associateBy(Track::id)
        val favLocalFps = favIds.mapNotNull { id ->
            localById[id]?.let { TrackFingerprint(it.id, it.title, it.artist, it.album, it.durationMs) }
        }
        val rawEdits = sanitizeEditsForSnapshot(SongEdits.exportAll(context), includeLocalArtworkUris)
        val edits = enrichEditsWithOriginalFingerprints(rawEdits, localCatalog)
        val listening = context.qinlyContainer().listeningStatsStore.snapshot()
        val appVer = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty().ifBlank { "0.7.0.3" }

        BackupPayload(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            appVersion = appVer,
            exportedAtMs = System.currentTimeMillis(),
            playlists = playlists,
            favoriteIds = favIds,
            favoriteOnlineTracks = onlineFavs,
            favoriteLocalFingerprints = favLocalFps,
            songEdits = edits,
            settings = BackupSettings(
                themeMode = ThemeMode.read(prefs).name,
                lang = AppPrefs.lang(context),
                microFade = AppPrefs.microFade(context),
                lyricTranslation = AppPrefs.showLyricTranslation(context),
                lyricRomaji = AppPrefs.showLyricRomaji(context),
                lockScreenLyrics = AppPrefs.lockScreenLyrics(context),
                bluetoothLyrics = AppPrefs.bluetoothLyrics(context),
                desktopLyrics = AppPrefs.desktopLyrics(context),
                desktopLyricColor = AppPrefs.desktopLyricColor(context).id,
                wifiDownloadsOnly = AppPrefs.wifiDownloadsOnly(context),
                offlineOnly = AppPrefs.offlineOnly(context),
                tempCacheLimitMb = AppPrefs.tempCacheLimitMb(context),
                minLocalDurationSec = AppPrefs.minLocalDurationSec(context),
                replayGain = AppPrefs.replayGain(context),
                equalizer = AppPrefs.readEqualizer(context),
            ),
            listeningRecords = listening,
        )
    }

    /**
     * 恢复前保存独立快照。
     * - 默认不覆盖本机设备设置（离线、仅 Wi-Fi、主题、语言），仅在 [restoreSettings] 为 true 时恢复；
     * - 若提交前曲库快照发生变化则拒绝写入并返 `catalogChanged = true`，要求界面重算并重新确认；
     * - 写入失败时逐项回滚，有任一项未恢复则明确反馈。
     */
    suspend fun restore(
        context: Context,
        rawPayload: BackupPayload,
        localCatalog: List<Track>,
        strategy: RestoreStrategy,
        onApplyTheme: (ThemeMode) -> Unit,
        onApplyLang: (String) -> Unit,
        restoreSettings: Boolean = false,
        matchPlan: BackupLocalMatchPlan? = null,
        catalogReady: Boolean = true,
        hasPermission: Boolean = true,
    ): BackupRestoreOutcome = withContext(Dispatchers.IO) {
        // 多次确认串行化，恢复中途退后台也必须完成提交或回滚。
        restoreMutex.withLock {
            val currentCatalogFp = BackupLocalMatcher.catalogFingerprint(localCatalog)
            if (matchPlan != null && (matchPlan.catalogFingerprint != currentCatalogFp ||
                    matchPlan.catalogReady != catalogReady || matchPlan.hasPermission != hasPermission)
            ) {
                return@withLock BackupRestoreOutcome(ok = false, catalogChanged = true)
            }
            val effectivePlan = matchPlan ?: previewLocalMatchPlan(rawPayload, localCatalog, catalogReady, hasPermission)
            val store = context.qinlyContainer().listeningStatsStore
            val revision = store.revision.value
            val snapshot = try {
                capture(context, localCatalog, includeLocalArtworkUris = true)
            } catch (_: Exception) {
                return@withLock BackupRestoreOutcome(false)
            }
            val data = rebindToLocalCatalog(rawPayload, localCatalog, effectivePlan)
            val overwrite = strategy == RestoreStrategy.Overwrite
            withContext(NonCancellable) {
                val rollbacks = buildList<suspend () -> Unit> {
                    add { check(UserPlaylists.restoreAll(context, snapshot.playlists, overwrite = true)) }
                    add { check(AppPrefs.restoreFavorites(context, snapshot.favoriteIds, snapshot.favoriteOnlineTracks, true)) }
                    add { SongEdits.restoreAll(context, snapshot.songEdits, overwrite = true) }
                    if (restoreSettings) {
                        add { applySettings(context, snapshot.settings, onApplyTheme, onApplyLang) }
                    }
                }
                restoreTransaction(
                    apply = {
                        check(UserPlaylists.restoreAll(context, data.playlists, overwrite))
                        check(AppPrefs.restoreFavorites(context, data.favoriteIds, data.favoriteOnlineTracks, overwrite))
                        SongEdits.restoreAll(context, data.songEdits, overwrite)
                        if (restoreSettings) {
                            applySettings(context, data.settings, onApplyTheme, onApplyLang)
                        }
                        // 统计是最后一次原子写入。失败时文件保持不变，避免回滚覆盖期间新增的记录。
                        check(restoreListening(store, data, overwrite, revision))
                        BackupRestoreOutcome(true, data.playlists.size, data.favoriteIds.size, data.songEdits.size)
                    },
                    rollback = rollbacks.toTypedArray(),
                )
            }
        }
    }

    internal fun restoreListening(
        store: ListeningStatsStore, data: BackupPayload, overwrite: Boolean, revision: Int,
    ): Boolean {
        if (!data.hasListeningRecords || (!overwrite && data.listeningRecords.isEmpty())) return true
        return store.restore(data.listeningRecords, overwrite, revision)
    }

    internal suspend fun restoreTransaction(
        apply: suspend () -> BackupRestoreOutcome,
        vararg rollback: suspend () -> Unit,
    ): BackupRestoreOutcome = try {
        apply()
    } catch (_: Exception) {
        var failed = false
        for (step in rollback) {
            try {
                step()
            } catch (_: Exception) {
                failed = true
            }
        }
        BackupRestoreOutcome(false, rollbackFailed = failed)
    }

    private fun applySettings(
        context: Context,
        s: BackupSettings,
        onApplyTheme: (ThemeMode) -> Unit,
        onApplyLang: (String) -> Unit,
    ) {
        AppPrefs.setMicroFade(context, s.microFade)
        AppPrefs.setShowLyricTranslation(context, s.lyricTranslation)
        AppPrefs.setShowLyricRomaji(context, s.lyricRomaji)
        AppPrefs.setLockScreenLyrics(context, s.lockScreenLyrics)
        AppPrefs.setBluetoothLyrics(context, s.bluetoothLyrics)
        AppPrefs.setDesktopLyrics(context, s.desktopLyrics)
        AppPrefs.setDesktopLyricColor(context, DesktopLyricColor.fromId(s.desktopLyricColor))
        AppPrefs.setWifiDownloadsOnly(context, s.wifiDownloadsOnly)
        AppPrefs.setOfflineOnly(context, s.offlineOnly)
        AppPrefs.setTempCacheLimitMb(context, s.tempCacheLimitMb)
        AppPrefs.setMinLocalDurationSec(context, s.minLocalDurationSec)
        AppPrefs.setReplayGain(context, s.replayGain)
        AudioEffectsEngine.update(context) { s.equalizer }
        val mode = ThemeMode.entries.firstOrNull { it.name == s.themeMode } ?: ThemeMode.System
        onApplyTheme(mode)
        if (s.lang.isNotBlank()) onApplyLang(s.lang)
    }

    // ---------- 编解码细节 ----------

    private fun encodeBodyMap(p: BackupPayload): Map<String, Any?> = linkedMapOf<String, Any?>(
        "playlists" to p.playlists.map { pl ->
            linkedMapOf(
                "id" to pl.id,
                "title" to pl.title,
                "tracks" to pl.tracks.map(::encodeTrack),
            )
        },
        "favorites" to linkedMapOf(
            "ids" to p.favoriteIds.sorted(),
            "onlineTracks" to p.favoriteOnlineTracks.map(::encodeTrack),
            "localFingerprints" to p.favoriteLocalFingerprints.map { fp ->
                linkedMapOf(
                    "originalId" to fp.originalId,
                    "title" to fp.title,
                    "artist" to fp.artist,
                    "album" to fp.album,
                    "durationMs" to fp.durationMs,
                )
            },
        ),
        "songEdits" to p.songEdits.map { e ->
            linkedMapOf<String, Any?>(
                "key" to e.key,
                "title" to e.title,
                "artist" to e.artist,
                "album" to e.album,
                "lyrics" to e.lyrics,
                "lyricOffsetMs" to e.lyricOffsetMs,
            ).apply {
                e.originalFingerprint?.let { fp ->
                    put(
                        "originalFingerprint",
                        linkedMapOf(
                            "originalId" to fp.originalId,
                            "title" to fp.title,
                            "artist" to fp.artist,
                            "album" to fp.album,
                            "durationMs" to fp.durationMs,
                        ),
                    )
                }
            }
        },
        "settings" to linkedMapOf(
            "themeMode" to p.settings.themeMode,
            "lang" to p.settings.lang,
            "microFade" to p.settings.microFade,
            "lyricTranslation" to p.settings.lyricTranslation,
            "lyricRomaji" to p.settings.lyricRomaji,
            "lockScreenLyrics" to p.settings.lockScreenLyrics,
            "bluetoothLyrics" to p.settings.bluetoothLyrics,
            "desktopLyrics" to p.settings.desktopLyrics,
            "desktopLyricColor" to p.settings.desktopLyricColor,
            "wifiDownloadsOnly" to p.settings.wifiDownloadsOnly,
            "offlineOnly" to p.settings.offlineOnly,
            "tempCacheLimitMb" to p.settings.tempCacheLimitMb,
            "minLocalDurationSec" to p.settings.minLocalDurationSec,
            "replayGain" to linkedMapOf(
                "mode" to p.settings.replayGain.mode.name,
                "preampDb" to p.settings.replayGain.preampDb.toDouble(),
                "preventClipping" to p.settings.replayGain.preventClipping,
            ),
            "equalizer" to linkedMapOf(
                "enabled" to p.settings.equalizer.enabled,
                "preset" to p.settings.equalizer.preset.name,
                "bandsDb" to p.settings.equalizer.bandsDb.map { it.toDouble() },
                "bassBoostStrength" to p.settings.equalizer.bassBoostStrength,
                "loudnessEnabled" to p.settings.equalizer.loudnessEnabled,
                "loudnessGainMb" to p.settings.equalizer.loudnessGainMb,
            ),
        ),
    ).apply {
        if (p.hasListeningRecords) put("listeningRecords", p.listeningRecords.map(ListeningStatsStore::encodeCompact))
    }

    private fun encodeTrack(t: Track): Map<String, Any?> = linkedMapOf(
        "id" to t.id,
        "uri" to t.uri,
        "title" to t.title,
        "artist" to t.artist,
        "album" to t.album,
        "duration" to t.duration,
        "durationMs" to t.durationMs,
        "dateAdded" to t.dateAdded,
        "source" to t.source.name,
        "artworkUrl" to t.artworkUrl,
        "downloadable" to t.downloadable,
        "isrc" to t.isrc,
    )

    @Suppress("UNCHECKED_CAST")
    private fun decodeBody(version: Int, appVersion: String, exportedAt: Long, body: Map<String, Any?>): BackupPayload? {
        val playlistsRaw = body["playlists"] as? List<*> ?: return null
        val playlists = playlistsRaw.mapNotNull { item ->
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val id = (m["id"] as? String)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val title = (m["title"] as? String)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val tracks = (m["tracks"] as? List<*>).orEmpty().mapNotNull { decodeTrack(it as? Map<String, Any?>) }
            UserPlaylist(id, title, tracks)
        }
        val favMap = body["favorites"] as? Map<String, Any?> ?: emptyMap()
        val favIds = (favMap["ids"] as? List<*>).orEmpty().mapNotNullTo(linkedSetOf()) { (it as? String)?.takeIf(String::isNotBlank) }
        val favOnline = (favMap["onlineTracks"] as? List<*>).orEmpty().mapNotNull { decodeTrack(it as? Map<String, Any?>) }
        val favFps = (favMap["localFingerprints"] as? List<*>).orEmpty().mapNotNull { item ->
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val origId = (m["originalId"] as? String)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val title = (m["title"] as? String)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            TrackFingerprint(
                originalId = origId,
                title = title,
                artist = (m["artist"] as? String).orEmpty(),
                album = (m["album"] as? String).orEmpty(),
                durationMs = (m["durationMs"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L,
            )
        }
        val edits = (body["songEdits"] as? List<*>).orEmpty().mapNotNull { item ->
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val key = (m["key"] as? String)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val fpMap = m["originalFingerprint"] as? Map<String, Any?>
            val origFp = fpMap?.let { fm ->
                val oid = (fm["originalId"] as? String)?.takeIf(String::isNotBlank) ?: return@let null
                val otitle = (fm["title"] as? String)?.takeIf(String::isNotBlank) ?: return@let null
                TrackFingerprint(
                    originalId = oid,
                    title = otitle,
                    artist = (fm["artist"] as? String).orEmpty(),
                    album = (fm["album"] as? String).orEmpty(),
                    durationMs = (fm["durationMs"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L,
                )
            }
            StoredSongEdit(
                key = key,
                title = (m["title"] as? String)?.takeIf(String::isNotBlank),
                artist = (m["artist"] as? String)?.takeIf(String::isNotBlank),
                album = (m["album"] as? String)?.takeIf(String::isNotBlank),
                lyrics = (m["lyrics"] as? String)?.takeIf(String::isNotBlank),
                artworkUri = null,
                lyricOffsetMs = LyricScrollPolicy.clampOffset((m["lyricOffsetMs"] as? Number)?.toLong() ?: 0L),
                originalFingerprint = origFp,
            )
        }
        val sMap = body["settings"] as? Map<String, Any?> ?: emptyMap()
        val rgMap = sMap["replayGain"] as? Map<String, Any?> ?: emptyMap()
        val eqMap = sMap["equalizer"] as? Map<String, Any?> ?: emptyMap()
        val eqPreset = EqPreset.fromName(eqMap["preset"] as? String)
        val eqBands = (eqMap["bandsDb"] as? List<*>)?.mapNotNull { (it as? Number)?.toFloat() }
            ?.takeIf { it.size == EqualizerSettings.BAND_FREQS_HZ.size }
            ?: eqPreset.gainsDb
        val settings = BackupSettings(
            themeMode = (sMap["themeMode"] as? String) ?: ThemeMode.System.name,
            lang = (sMap["lang"] as? String) ?: "zh",
            microFade = (sMap["microFade"] as? Boolean) ?: true,
            lyricTranslation = (sMap["lyricTranslation"] as? Boolean) ?: true,
            lyricRomaji = (sMap["lyricRomaji"] as? Boolean) ?: true,
            lockScreenLyrics = (sMap["lockScreenLyrics"] as? Boolean) ?: false,
            bluetoothLyrics = (sMap["bluetoothLyrics"] as? Boolean) ?: false,
            desktopLyrics = (sMap["desktopLyrics"] as? Boolean) ?: false,
            desktopLyricColor = (sMap["desktopLyricColor"] as? String) ?: DesktopLyricColor.Purple.id,
            wifiDownloadsOnly = (sMap["wifiDownloadsOnly"] as? Boolean) ?: false,
            offlineOnly = (sMap["offlineOnly"] as? Boolean) ?: false,
            tempCacheLimitMb = (sMap["tempCacheLimitMb"] as? Number)?.toInt() ?: TempCacheEvictor.DEFAULT_LIMIT_MB,
            minLocalDurationSec = (sMap["minLocalDurationSec"] as? Number)?.toInt() ?: 30,
            replayGain = ReplayGainSettings(
                mode = ReplayGainMode.fromName(rgMap["mode"] as? String),
                preampDb = (rgMap["preampDb"] as? Number)?.toFloat() ?: 0f,
                preventClipping = (rgMap["preventClipping"] as? Boolean) ?: true,
            ).normalized(),
            equalizer = EqualizerSettings(
                enabled = (eqMap["enabled"] as? Boolean) ?: false,
                preset = eqPreset,
                bandsDb = eqBands,
                bassBoostStrength = (eqMap["bassBoostStrength"] as? Number)?.toInt() ?: 0,
                loudnessEnabled = (eqMap["loudnessEnabled"] as? Boolean) ?: false,
                loudnessGainMb = (eqMap["loudnessGainMb"] as? Number)?.toInt() ?: 300,
            ).normalized(),
        )
        val hasListeningRecords = "listeningRecords" in body
        val listeningRecords = if (hasListeningRecords) {
            val rows = body["listeningRecords"] as? List<*> ?: return null
            rows.map { ListeningStatsStore.decodeCompact(it) ?: return null }
        } else emptyList()
        return BackupPayload(
            schemaVersion = version,
            appVersion = appVersion,
            exportedAtMs = exportedAt,
            playlists = playlists,
            favoriteIds = favIds,
            favoriteOnlineTracks = favOnline,
            favoriteLocalFingerprints = favFps,
            songEdits = edits,
            settings = settings,
            listeningRecords = listeningRecords,
            hasListeningRecords = hasListeningRecords,
        )
    }

    private fun decodeTrack(m: Map<String, Any?>?): Track? {
        if (m == null) return null
        val id = (m["id"] as? String)?.takeIf(String::isNotBlank) ?: return null
        val title = (m["title"] as? String)?.takeIf(String::isNotBlank) ?: return null
        val src = TrackSource.entries.firstOrNull { it.name == (m["source"] as? String) } ?: TrackSource.forId(id)
        return Track(
            id = id,
            uri = (m["uri"] as? String)?.takeIf(String::isNotBlank),
            title = title,
            artist = (m["artist"] as? String).orEmpty(),
            album = (m["album"] as? String).orEmpty(),
            duration = (m["duration"] as? String).orEmpty(),
            durationMs = (m["durationMs"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L,
            dateAdded = (m["dateAdded"] as? Number)?.toLong() ?: 0L,
            source = src,
            artworkUrl = (m["artworkUrl"] as? String)?.takeIf(String::isNotBlank),
            downloadable = (m["downloadable"] as? Boolean) ?: (src != TrackSource.Local),
            isrc = (m["isrc"] as? String)?.normalizedIsrc(),
        )
    }

    private fun norm(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace(Regex("""[\s\-_()（）\[\]【】·.,，。]+"""), "")

    internal fun sha256Hex(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(Locale.ROOT, it) }
}

internal class BackupTooLarge : java.io.IOException()

private class BackupByteSink(
    private var remaining: Int,
    private val digest: MessageDigest? = null,
) : OutputStream() {
    override fun write(b: Int) {
        if (remaining-- <= 0) throw BackupTooLarge()
        digest?.update(b.toByte())
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (len > remaining) throw BackupTooLarge()
        remaining -= len
        digest?.update(b, off, len)
    }
}
