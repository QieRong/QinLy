package com.qinly.music.data

import android.content.Context
import com.qinly.music.playback.DesktopLyricColor
import com.qinly.music.playback.DesktopLyricsOverlay
import com.qinly.music.playback.EqPreset
import com.qinly.music.playback.EqualizerSettings
import com.qinly.music.playback.Quality
import com.qinly.music.playback.ReplayGainMode
import com.qinly.music.playback.ReplayGainSettings
import com.qinly.music.playback.TempCacheEvictor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException

/**
 * 轻量持久化：只用 SharedPreferences，不引 Room / DataStore。
 * 存三样东西：上次播放的曲目与位置、收藏的曲目 ID。
 * 包体积优先（AGENTS.md §9.1），这几项用不上数据库。
 */
object AppPrefs {

    private const val NAME = "qinly_prefs"
    private const val LEGACY_UI_NAME = "qinly_ui"
    private const val KEY_UI_MIGRATED = "ui_prefs_migrated"
    private const val KEY_LAST_ID = "last_track_id"
    private const val KEY_LAST_POS = "last_track_pos"
    private const val KEY_LAST_URI = "last_track_uri"
    private const val KEY_LAST_TITLE = "last_track_title"
    private const val KEY_LAST_ARTIST = "last_track_artist"
    private const val KEY_LAST_ALBUM = "last_track_album"
    private const val KEY_LAST_DUR = "last_track_dur"
    private const val KEY_FAV = "favorites"
    private const val KEY_ONLINE_FAVORITES = "favorite_online_tracks"
    private const val KEY_QUEUE = "playback_queue"
    private const val KEY_MODE = "playback_mode"
    private const val KEY_DOWNLOADED = "downloaded"
    private const val KEY_WIFI_DOWNLOADS = "wifi_downloads_only"
    private const val KEY_LYRIC_TRANSLATION = "show_lyric_translation"
    private const val KEY_LYRIC_ROMAJI = "show_lyric_romaji"
    private const val KEY_SYSTEM_LYRIC_TICKER = "system_lyric_ticker"
    private const val KEY_LOCK_SCREEN_LYRICS = "lock_screen_lyrics"
    private const val KEY_BLUETOOTH_LYRICS = "bluetooth_lyrics"
    private const val KEY_DESKTOP_LYRICS = "desktop_lyrics"
    private const val KEY_DESKTOP_LYRIC_COLOR = "desktop_lyric_color"
    private const val KEY_MICRO_FADE = "audio_micro_fade"
    private const val KEY_EQ_ENABLED = "eq_enabled"
    private const val KEY_EQ_PRESET = "eq_preset"
    private const val KEY_EQ_BANDS = "eq_bands_db"
    private const val KEY_EQ_BASS = "eq_bass_strength"
    private const val KEY_EQ_LOUDNESS = "eq_loudness_enabled"
    private const val KEY_EQ_LOUDNESS_GAIN = "eq_loudness_gain_mb"
    private const val KEY_RG_MODE = "replay_gain_mode"
    private const val KEY_RG_PREAMP = "replay_gain_preamp_db"
    private const val KEY_RG_PREVENT_CLIPPING = "replay_gain_prevent_clipping"
    private const val KEY_OFFLINE_ONLY = "offline_only_mode"
    private const val KEY_TEMP_CACHE_LIMIT_MB = "temp_cache_limit_mb"
    private const val KEY_LAST_BACKUP_EXPORT_MS = "last_backup_export_ms"
    private const val KEY_MIN_LOCAL_DURATION_SEC = "min_local_duration_sec"
    private const val KEY_LINKED_SAF_FOLDERS = "linked_saf_folders"
    private const val KEY_STREAM_QUALITY = "stream_quality_v1"
    private const val DOWNLOAD_URI_PREFIX = "download_uri:"

    private val _lyricTranslation = MutableStateFlow(true)
    private val _lyricRomaji = MutableStateFlow(true)
    private val _systemLyricTicker = MutableStateFlow(false)
    private val _lockScreenLyrics = MutableStateFlow(false)
    private val _bluetoothLyrics = MutableStateFlow(false)
    private val _desktopLyrics = MutableStateFlow(false)
    private val _desktopLyricColor = MutableStateFlow(DesktopLyricColor.Purple)
    private val _microFade = MutableStateFlow(true)
    private val _replayGain = MutableStateFlow(ReplayGainSettings())
    private val _offlineOnly = MutableStateFlow(false)
    private val _tempCacheLimitMb = MutableStateFlow(TempCacheEvictor.DEFAULT_LIMIT_MB)
    private val _minLocalDurationSec = MutableStateFlow(30)
    private val _linkedFolders = MutableStateFlow<List<String>>(emptyList())
    private val _streamQuality = MutableStateFlow(Quality.HIGH)
    private val _favorites = MutableStateFlow<Set<String>>(emptySet())
    @Volatile private var lyricPrefsLoaded = false
    @Volatile private var audioPrefsLoaded = false
    @Volatile private var appPolicyPrefsLoaded = false
    @Volatile private var favoritesLoaded = false

    private fun ensureLyricPrefs(ctx: Context) {
        if (lyricPrefsLoaded) return
        val p = prefs(ctx)
        _lyricTranslation.value = p.getBoolean(KEY_LYRIC_TRANSLATION, true)
        _lyricRomaji.value = p.getBoolean(KEY_LYRIC_ROMAJI, true)
        val legacySystemTicker = p.getBoolean(KEY_SYSTEM_LYRIC_TICKER, false)
        _systemLyricTicker.value = legacySystemTicker
        // 向下兼容旧版合并开关：新键尚未写入时继承旧键状态，老用户偏好不丢失。
        _lockScreenLyrics.value = if (p.contains(KEY_LOCK_SCREEN_LYRICS)) {
            p.getBoolean(KEY_LOCK_SCREEN_LYRICS, false)
        } else {
            legacySystemTicker
        }
        _bluetoothLyrics.value = if (p.contains(KEY_BLUETOOTH_LYRICS)) {
            p.getBoolean(KEY_BLUETOOTH_LYRICS, false)
        } else {
            legacySystemTicker
        }
        _desktopLyrics.value = p.getBoolean(KEY_DESKTOP_LYRICS, false)
        _desktopLyricColor.value = DesktopLyricColor.fromId(p.getString(KEY_DESKTOP_LYRIC_COLOR, null))
        lyricPrefsLoaded = true
    }

    private fun ensureAudioPrefs(ctx: Context) {
        if (audioPrefsLoaded) return
        val p = prefs(ctx)
        _microFade.value = p.getBoolean(KEY_MICRO_FADE, true)
        _replayGain.value = ReplayGainSettings(
            mode = ReplayGainMode.fromName(p.getString(KEY_RG_MODE, null)),
            preampDb = p.getFloat(KEY_RG_PREAMP, 0f),
            preventClipping = p.getBoolean(KEY_RG_PREVENT_CLIPPING, true),
        ).normalized()
        audioPrefsLoaded = true
    }

    private fun ensureFavoritesLoaded(ctx: Context) {
        if (favoritesLoaded) return
        _favorites.value = prefs(ctx).getStringSet(KEY_FAV, emptySet())?.toSet() ?: emptySet()
        favoritesLoaded = true
    }

    private fun ensureAppPolicyPrefs(ctx: Context) {
        if (appPolicyPrefsLoaded) return
        val p = prefs(ctx)
        _offlineOnly.value = p.getBoolean(KEY_OFFLINE_ONLY, false)
        _tempCacheLimitMb.value = p.getInt(KEY_TEMP_CACHE_LIMIT_MB, TempCacheEvictor.DEFAULT_LIMIT_MB)
            .let { if (it in TempCacheEvictor.LIMIT_OPTIONS_MB) it else TempCacheEvictor.DEFAULT_LIMIT_MB }
        _minLocalDurationSec.value = p.getInt(KEY_MIN_LOCAL_DURATION_SEC, 30).let {
            if (it in setOf(0, 30, 60)) it else 30
        }
        _linkedFolders.value = decodeStringList(p.getString(KEY_LINKED_SAF_FOLDERS, null))
        _streamQuality.value = parseStreamQuality(p.getString(KEY_STREAM_QUALITY, null))
        appPolicyPrefsLoaded = true
    }

    private fun parseStreamQuality(raw: String?): Quality = when (raw?.uppercase()) {
        "NORMAL" -> Quality.NORMAL
        "LOSSLESS" -> Quality.LOSSLESS
        else -> Quality.HIGH
    }

    /** 在线播放期望音质（默认中档 HIGH 320k；支持 NORMAL 128k / HIGH 320k / LOSSLESS 最高无损）。 */
    fun streamQuality(ctx: Context): Quality {
        ensureAppPolicyPrefs(ctx)
        return _streamQuality.value
    }

    fun streamQualityFlow(ctx: Context): StateFlow<Quality> {
        ensureAppPolicyPrefs(ctx)
        return _streamQuality.asStateFlow()
    }

    fun setStreamQuality(ctx: Context, quality: Quality) {
        val normalized = when (quality) {
            Quality.LOW, Quality.NORMAL -> Quality.NORMAL
            Quality.LOSSLESS -> Quality.LOSSLESS
            Quality.HIGH -> Quality.HIGH
        }
        ensureAppPolicyPrefs(ctx)
        _streamQuality.value = normalized
        prefs(ctx).edit().putString(KEY_STREAM_QUALITY, normalized.name).apply()
    }

    private fun decodeStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.distinct()
        } catch (_: JSONException) {
            emptyList()
        }
    }

    fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    /**
     * 合并旧版 `qinly_ui` 与 `qinly_prefs` 为单一偏好文件，覆盖安装时无感保留协议版本、主题和语言。
     */
    fun unifiedPrefs(ctx: Context): android.content.SharedPreferences {
        val target = prefs(ctx)
        if (!target.getBoolean(KEY_UI_MIGRATED, false)) {
            val legacy = ctx.applicationContext.getSharedPreferences(LEGACY_UI_NAME, Context.MODE_PRIVATE)
            val edit = target.edit()
            if (!target.contains("accepted_user_agreement_version") && legacy.contains("accepted_user_agreement_version")) {
                edit.putInt("accepted_user_agreement_version", legacy.getInt("accepted_user_agreement_version", 0))
            }
            if (!target.contains("theme_mode")) {
                legacy.getString("theme_mode", null)?.let { edit.putString("theme_mode", it) }
            }
            if (!target.contains("lang")) {
                legacy.getString("lang", null)?.let { edit.putString("lang", it) }
            }
            edit.putBoolean(KEY_UI_MIGRATED, true).apply()
        }
        return target
    }

    // ---- 上次播放 ----
    data class LastPlayed(
        val id: String,
        val uri: String?,
        val title: String,
        val artist: String,
        val album: String,
        val duration: String,
        val positionMs: Long,
    )

    fun savePlayback(ctx: Context, current: Track?, queue: List<Track>?, mode: String, positionMs: Long) {
        val edit = prefs(ctx).edit()
            .putString(KEY_LAST_ID, current?.id)
            .putString(KEY_LAST_URI, current?.uri)
            .putString(KEY_LAST_TITLE, current?.title)
            .putString(KEY_LAST_ARTIST, current?.artist)
            .putString(KEY_LAST_ALBUM, current?.album)
            .putString(KEY_LAST_DUR, current?.duration)
            .putLong(KEY_LAST_POS, positionMs)
            .putString(KEY_MODE, mode)
        if (queue != null) {
            edit.putString(KEY_QUEUE, encodeTracks(queue))
        }
        edit.apply()
    }

    /** 20s 低频恢复检查点专用：仅写标量播放进度，绝不重复序列化整条队列 JSON。 */
    fun savePlaybackPosition(ctx: Context, trackId: String?, positionMs: Long) {
        if (trackId.isNullOrBlank()) return
        val p = prefs(ctx)
        if (p.getString(KEY_LAST_ID, null) != trackId) return
        p.edit().putLong(KEY_LAST_POS, positionMs.coerceAtLeast(0L)).apply()
    }

    fun readMode(ctx: Context): String? = prefs(ctx).getString(KEY_MODE, null)

    fun readQueue(ctx: Context): List<Track> = decodeTracks(prefs(ctx).getString(KEY_QUEUE, null))

    internal fun encodeTracks(tracks: List<Track>): String = JSONArray().apply {
        tracks.forEach { track ->
            put(JSONArray().put(track.id).put(track.uri).put(track.title)
                .put(track.artist).put(track.album).put(track.duration).put(track.durationMs).put(track.dateAdded)
                .put(track.source.name).put(track.artworkUrl).put(track.downloadable).put(track.isrc))
        }
    }.toString()

    internal fun decodeTracks(encoded: String?): List<Track> {
        if (encoded == null) return emptyList()
        return try {
            val items = JSONArray(encoded)
            List(items.length()) { index ->
                val item = items.getJSONArray(index)
                val id = item.getString(0)
                val source = TrackSource.entries.firstOrNull { it.name == item.optString(8) } ?: TrackSource.forId(id)
                Track(
                    id = id,
                    uri = item.optString(1).takeUnless { item.isNull(1) },
                    title = item.getString(2),
                    artist = item.getString(3),
                    album = item.getString(4),
                    duration = item.getString(5),
                    durationMs = item.getLong(6),
                    dateAdded = item.optLong(7),
                    source = source,
                    artworkUrl = item.optString(9).takeUnless { item.isNull(9) },
                    downloadable = item.optBoolean(10, source != TrackSource.Local),
                    isrc = item.optString(11).normalizedIsrc(),
                )
            }
        } catch (_: JSONException) {
            emptyList()
        }
    }

    fun readLast(ctx: Context): LastPlayed? {
        val p = prefs(ctx)
        val id = p.getString(KEY_LAST_ID, null) ?: return null
        val uri = p.getString(KEY_LAST_URI, null)
        if (uri == null && TrackSource.forId(id) == TrackSource.Local) return null
        return LastPlayed(
            id = id,
            uri = uri,
            title = p.getString(KEY_LAST_TITLE, "") ?: "",
            artist = p.getString(KEY_LAST_ARTIST, "") ?: "",
            album = p.getString(KEY_LAST_ALBUM, "") ?: "",
            duration = p.getString(KEY_LAST_DUR, "") ?: "",
            positionMs = p.getLong(KEY_LAST_POS, 0L),
        )
    }

    // ---- 收藏 ----
    fun favorites(ctx: Context): Set<String> {
        ensureFavoritesLoaded(ctx)
        return _favorites.value
    }

    fun favoritesFlow(ctx: Context): StateFlow<Set<String>> {
        ensureFavoritesLoaded(ctx)
        return _favorites.asStateFlow()
    }

    fun isFavorite(ctx: Context, id: String): Boolean = favorites(ctx).contains(id)

    fun onlineFavorites(ctx: Context): List<Track> =
        decodeTracks(prefs(ctx).getString(KEY_ONLINE_FAVORITES, null))

    // ---- 已下载 ----
    fun wifiDownloadsOnly(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_WIFI_DOWNLOADS, false)

    fun setWifiDownloadsOnly(ctx: Context, value: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_WIFI_DOWNLOADS, value).apply()
    }

    /** 一键仅离线模式：关闭全部外部网络请求，本地曲库与已保存信息完全可用。 */
    internal val networkDisabled: Boolean get() = _offlineOnly.value

    fun offlineOnly(ctx: Context): Boolean {
        ensureAppPolicyPrefs(ctx)
        return _offlineOnly.value
    }

    fun offlineOnlyFlow(ctx: Context): StateFlow<Boolean> {
        ensureAppPolicyPrefs(ctx)
        return _offlineOnly.asStateFlow()
    }

    fun setOfflineOnly(ctx: Context, value: Boolean) {
        ensureAppPolicyPrefs(ctx)
        _offlineOnly.value = value
        prefs(ctx).edit().putBoolean(KEY_OFFLINE_ONLY, value).apply()
    }

    /** 可再生临时缓存软上限（MiB，默认 100 MiB）。 */
    fun tempCacheLimitMb(ctx: Context): Int {
        ensureAppPolicyPrefs(ctx)
        return _tempCacheLimitMb.value
    }

    fun tempCacheLimitMbFlow(ctx: Context): StateFlow<Int> {
        ensureAppPolicyPrefs(ctx)
        return _tempCacheLimitMb.asStateFlow()
    }

    fun setTempCacheLimitMb(ctx: Context, limitMb: Int) {
        ensureAppPolicyPrefs(ctx)
        val safe = if (limitMb in TempCacheEvictor.LIMIT_OPTIONS_MB) limitMb else TempCacheEvictor.DEFAULT_LIMIT_MB
        _tempCacheLimitMb.value = safe
        prefs(ctx).edit().putInt(KEY_TEMP_CACHE_LIMIT_MB, safe).apply()
    }

    /** 上次导出 JSON 备份时间戳（毫秒，未导出过返回 0）。 */
    fun lastBackupExportMs(ctx: Context): Long = prefs(ctx).getLong(KEY_LAST_BACKUP_EXPORT_MS, 0L)

    fun setLastBackupExportMs(ctx: Context, timestampMs: Long) {
        prefs(ctx).edit().putLong(KEY_LAST_BACKUP_EXPORT_MS, timestampMs).apply()
    }

    /** 本地曲库最短时长过滤（秒，默认 30 秒，支持 0 / 30 / 60）。 */
    fun minLocalDurationSec(ctx: Context): Int {
        ensureAppPolicyPrefs(ctx)
        return _minLocalDurationSec.value
    }

    fun minLocalDurationSecFlow(ctx: Context): StateFlow<Int> {
        ensureAppPolicyPrefs(ctx)
        return _minLocalDurationSec.asStateFlow()
    }

    fun setMinLocalDurationSec(ctx: Context, seconds: Int) {
        ensureAppPolicyPrefs(ctx)
        val safe = if (seconds in setOf(0, 30, 60)) seconds else 30
        _minLocalDurationSec.value = safe
        prefs(ctx).edit().putInt(KEY_MIN_LOCAL_DURATION_SEC, safe).apply()
    }

    /** 用户通过 SAF 关联扫描的外部文件夹树 URI 列表（只关联不复制文件）。 */
    fun linkedFolders(ctx: Context): List<String> {
        ensureAppPolicyPrefs(ctx)
        return _linkedFolders.value
    }

    fun linkedFoldersFlow(ctx: Context): StateFlow<List<String>> {
        ensureAppPolicyPrefs(ctx)
        return _linkedFolders.asStateFlow()
    }

    fun addLinkedFolder(ctx: Context, uriString: String): Boolean {
        ensureAppPolicyPrefs(ctx)
        val trimmed = uriString.trim()
        if (trimmed.isEmpty() || trimmed in _linkedFolders.value) return false
        val next = _linkedFolders.value + trimmed
        _linkedFolders.value = next
        prefs(ctx).edit().putString(KEY_LINKED_SAF_FOLDERS, JSONArray(next).toString()).apply()
        return true
    }

    fun removeLinkedFolder(ctx: Context, uriString: String): Boolean {
        ensureAppPolicyPrefs(ctx)
        if (uriString !in _linkedFolders.value) return false
        val next = _linkedFolders.value.filterNot { it == uriString }
        _linkedFolders.value = next
        prefs(ctx).edit().putString(KEY_LINKED_SAF_FOLDERS, JSONArray(next).toString()).apply()
        return true
    }

    fun pruneLinkedFolders(ctx: Context, validUris: Set<String>) {
        ensureAppPolicyPrefs(ctx)
        val next = _linkedFolders.value.filter { it in validUris }
        if (next != _linkedFolders.value) {
            _linkedFolders.value = next
            prefs(ctx).edit().putString(KEY_LINKED_SAF_FOLDERS, JSONArray(next).toString()).apply()
        }
    }

    /** 当前应用界面语言（"zh" / "en"），读自统一偏好文件。 */
    fun lang(ctx: Context): String = unifiedPrefs(ctx).getString("lang", "zh") ?: "zh"

    /** 外文歌词翻译显示开关（默认开启，跨页实时联动）。 */
    fun showLyricTranslation(ctx: Context): Boolean {
        ensureLyricPrefs(ctx)
        return _lyricTranslation.value
    }

    fun lyricTranslationFlow(ctx: Context): StateFlow<Boolean> {
        ensureLyricPrefs(ctx)
        return _lyricTranslation.asStateFlow()
    }

    fun setShowLyricTranslation(ctx: Context, value: Boolean) {
        ensureLyricPrefs(ctx)
        _lyricTranslation.value = value
        prefs(ctx).edit().putBoolean(KEY_LYRIC_TRANSLATION, value).apply()
    }

    /** 日语/外语罗马音显示开关（默认开启，跨页实时联动）。 */
    fun showLyricRomaji(ctx: Context): Boolean {
        ensureLyricPrefs(ctx)
        return _lyricRomaji.value
    }

    fun lyricRomajiFlow(ctx: Context): StateFlow<Boolean> {
        ensureLyricPrefs(ctx)
        return _lyricRomaji.asStateFlow()
    }

    fun setShowLyricRomaji(ctx: Context, value: Boolean) {
        ensureLyricPrefs(ctx)
        _lyricRomaji.value = value
        prefs(ctx).edit().putBoolean(KEY_LYRIC_ROMAJI, value).apply()
    }

    /** 锁屏 / 蓝牙 AVRCP 单行实时歌词推送开关（默认关闭）。 */
    fun systemLyricTicker(ctx: Context): Boolean {
        ensureLyricPrefs(ctx)
        return _systemLyricTicker.value
    }

    fun systemLyricTickerFlow(ctx: Context): StateFlow<Boolean> {
        ensureLyricPrefs(ctx)
        return _systemLyricTicker.asStateFlow()
    }

    fun setSystemLyricTicker(ctx: Context, value: Boolean) {
        ensureLyricPrefs(ctx)
        _systemLyricTicker.value = value
        _lockScreenLyrics.value = value
        _bluetoothLyrics.value = value
        prefs(ctx).edit()
            .putBoolean(KEY_SYSTEM_LYRIC_TICKER, value)
            .putBoolean(KEY_LOCK_SCREEN_LYRICS, value)
            .putBoolean(KEY_BLUETOOTH_LYRICS, value)
            .apply()
    }

    /** 锁屏与通知栏媒体卡片单行歌词开关（默认关闭）。 */
    fun lockScreenLyrics(ctx: Context): Boolean {
        ensureLyricPrefs(ctx)
        return _lockScreenLyrics.value
    }

    fun lockScreenLyricsFlow(ctx: Context): StateFlow<Boolean> {
        ensureLyricPrefs(ctx)
        return _lockScreenLyrics.asStateFlow()
    }

    fun setLockScreenLyrics(ctx: Context, value: Boolean) {
        ensureLyricPrefs(ctx)
        _lockScreenLyrics.value = value
        prefs(ctx).edit().putBoolean(KEY_LOCK_SCREEN_LYRICS, value).apply()
    }

    /** 车载中控与蓝牙手表等外设单行歌词推送开关（仅连接蓝牙外设时推送，默认关闭）。 */
    fun bluetoothLyrics(ctx: Context): Boolean {
        ensureLyricPrefs(ctx)
        return _bluetoothLyrics.value
    }

    fun bluetoothLyricsFlow(ctx: Context): StateFlow<Boolean> {
        ensureLyricPrefs(ctx)
        return _bluetoothLyrics.asStateFlow()
    }

    fun setBluetoothLyrics(ctx: Context, value: Boolean) {
        ensureLyricPrefs(ctx)
        _bluetoothLyrics.value = value
        prefs(ctx).edit().putBoolean(KEY_BLUETOOTH_LYRICS, value).apply()
    }

    /** 桌面悬浮单行歌词开关（默认关闭，需系统悬浮窗权限）。 */
    fun desktopLyrics(ctx: Context): Boolean {
        ensureLyricPrefs(ctx)
        return _desktopLyrics.value
    }

    fun desktopLyricsFlow(ctx: Context): StateFlow<Boolean> {
        ensureLyricPrefs(ctx)
        return _desktopLyrics.asStateFlow()
    }

    fun setDesktopLyrics(ctx: Context, value: Boolean) {
        ensureLyricPrefs(ctx)
        _desktopLyrics.value = value
        prefs(ctx).edit().putBoolean(KEY_DESKTOP_LYRICS, value).apply()
    }

    /** 桌面歌词字色预设（无胶囊底直出，修改后立即同步到已挂起悬浮窗）。 */
    fun desktopLyricColor(ctx: Context): DesktopLyricColor {
        ensureLyricPrefs(ctx)
        return _desktopLyricColor.value
    }

    fun desktopLyricColorFlow(ctx: Context): StateFlow<DesktopLyricColor> {
        ensureLyricPrefs(ctx)
        return _desktopLyricColor.asStateFlow()
    }

    fun setDesktopLyricColor(ctx: Context, color: DesktopLyricColor) {
        ensureLyricPrefs(ctx)
        _desktopLyricColor.value = color
        prefs(ctx).edit().putString(KEY_DESKTOP_LYRIC_COLOR, color.id).apply()
        DesktopLyricsOverlay.updateColor(color)
    }

    /** 播放/暂停微淡入淡出开关（默认开启）。 */
    fun microFade(ctx: Context): Boolean {
        ensureAudioPrefs(ctx)
        return _microFade.value
    }

    fun microFadeFlow(ctx: Context): StateFlow<Boolean> {
        ensureAudioPrefs(ctx)
        return _microFade.asStateFlow()
    }

    fun setMicroFade(ctx: Context, value: Boolean) {
        ensureAudioPrefs(ctx)
        _microFade.value = value
        prefs(ctx).edit().putBoolean(KEY_MICRO_FADE, value).apply()
    }

    /** ReplayGain 回放增益配置（默认关闭，跨设置页/播放页/音频处理器实时联动）。 */
    fun replayGain(ctx: Context): ReplayGainSettings {
        ensureAudioPrefs(ctx)
        return _replayGain.value
    }

    fun replayGainFlow(ctx: Context): StateFlow<ReplayGainSettings> {
        ensureAudioPrefs(ctx)
        return _replayGain.asStateFlow()
    }

    fun setReplayGain(ctx: Context, settings: ReplayGainSettings) {
        ensureAudioPrefs(ctx)
        val safe = settings.normalized()
        _replayGain.value = safe
        prefs(ctx).edit()
            .putString(KEY_RG_MODE, safe.mode.name)
            .putFloat(KEY_RG_PREAMP, safe.preampDb)
            .putBoolean(KEY_RG_PREVENT_CLIPPING, safe.preventClipping)
            .apply()
    }

    /** 读取原生多段均衡器与音效持久化配置。 */
    fun readEqualizer(ctx: Context): EqualizerSettings {
        val p = prefs(ctx)
        val preset = EqPreset.fromName(p.getString(KEY_EQ_PRESET, null))
        val encodedBands = p.getString(KEY_EQ_BANDS, null)
        val bands = parseBandsDb(encodedBands) ?: preset.gainsDb
        return EqualizerSettings(
            enabled = p.getBoolean(KEY_EQ_ENABLED, false),
            preset = preset,
            bandsDb = bands,
            bassBoostStrength = p.getInt(KEY_EQ_BASS, 0),
            loudnessEnabled = p.getBoolean(KEY_EQ_LOUDNESS, false),
            loudnessGainMb = p.getInt(KEY_EQ_LOUDNESS_GAIN, 300),
        ).normalized()
    }

    fun saveEqualizer(ctx: Context, settings: EqualizerSettings) {
        val safe = settings.normalized()
        prefs(ctx).edit()
            .putBoolean(KEY_EQ_ENABLED, safe.enabled)
            .putString(KEY_EQ_PRESET, safe.preset.name)
            .putString(KEY_EQ_BANDS, encodeBandsDb(safe.bandsDb))
            .putInt(KEY_EQ_BASS, safe.bassBoostStrength)
            .putBoolean(KEY_EQ_LOUDNESS, safe.loudnessEnabled)
            .putInt(KEY_EQ_LOUDNESS_GAIN, safe.loudnessGainMb)
            .apply()
    }

    internal fun encodeBandsDb(bands: List<Float>): String =
        bands.joinToString(",") { "%.1f".format(java.util.Locale.ROOT, it) }

    internal fun parseBandsDb(encoded: String?): List<Float>? {
        if (encoded.isNullOrBlank()) return null
        val parsed = encoded.split(',').mapNotNull { it.trim().toFloatOrNull() }
        return parsed.takeIf { it.size == EqualizerSettings.BAND_FREQS_HZ.size }
    }

    fun downloaded(ctx: Context): Set<String> =
        prefs(ctx).getStringSet(KEY_DOWNLOADED, emptySet())?.toSet() ?: emptySet()

    fun downloadedUri(ctx: Context, id: String): String? =
        prefs(ctx).getString(DOWNLOAD_URI_PREFIX + id, null)

    @Synchronized
    fun markDownloaded(ctx: Context, id: String, uri: String) {
        prefs(ctx).edit()
            .putStringSet(KEY_DOWNLOADED, downloaded(ctx) + id)
            .putString(DOWNLOAD_URI_PREFIX + id, uri)
            .apply()
    }

    /** 删除已下载本地文件后清除单条已下载标记，防止搜索/歌单继续误显「已下载」。 */
    @Synchronized
    fun unmarkDownloaded(ctx: Context, id: String) {
        val current = downloaded(ctx)
        prefs(ctx).edit()
            .putStringSet(KEY_DOWNLOADED, current - id)
            .remove(DOWNLOAD_URI_PREFIX + id)
            .apply()
    }

    /** 按已删除的媒体 URI 集合反查并清除全部对应已下载标记。 */
    @Synchronized
    fun unmarkDownloadedByUris(ctx: Context, uris: Set<String>) {
        if (uris.isEmpty()) return
        val p = prefs(ctx)
        val current = downloaded(ctx)
        val toRemove = current.filter { id ->
            val savedUri = p.getString(DOWNLOAD_URI_PREFIX + id, null)
            savedUri != null && savedUri in uris
        }
        if (toRemove.isEmpty()) return
        val editor = p.edit().putStringSet(KEY_DOWNLOADED, current - toRemove.toSet())
        toRemove.forEach { editor.remove(DOWNLOAD_URI_PREFIX + it) }
        editor.apply()
    }

    /**
     * 明确写成「收藏 / 取消收藏」。
     *
     * 用 commit 而不是 apply：只有 commit 会告诉我们写盘成功与否，
     * 收藏按钮要能失败回滚就不能靠一支不返回结果的异步写。
     */
    private val favoriteWrites = Mutex()

    // 快速操作时 UI 与系统媒体卡片共用同一串行写入，失败不发布新状态。
    suspend fun setFavorite(ctx: Context, track: Track, favorite: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            favoriteWrites.withLock { commitFavorite(ctx, track, favorite) }
        }

    /** 批量收藏整张歌单中尚未收藏的曲目，单次原子 commit，返回本次新增收藏数（失败返回 -1）。 */
    suspend fun addFavorites(ctx: Context, tracks: List<Track>): Int =
        withContext(Dispatchers.IO) {
            favoriteWrites.withLock {
                ensureFavoritesLoaded(ctx)
                val cur = _favorites.value.toMutableSet()
                val added = tracks.distinctBy(Track::id).filter { cur.add(it.id) }
                if (added.isEmpty()) return@withLock 0
                val editor = prefs(ctx).edit().putStringSet(KEY_FAV, cur)
                val onlineAdded = added.filter { it.source != TrackSource.Local }
                if (onlineAdded.isNotEmpty()) {
                    val existingOnline = onlineFavorites(ctx)
                    val existingIds = existingOnline.mapTo(mutableSetOf(), Track::id)
                    val merged = existingOnline + onlineAdded.filterNot { it.id in existingIds }
                    editor.putString(KEY_ONLINE_FAVORITES, encodeTracks(merged))
                }
                val ok = editor.commit()
                if (ok) {
                    _favorites.value = cur.toSet()
                    added.size
                } else -1
            }
        }

    /** 供备份恢复使用：按合并或覆盖模式原子更新收藏 ID 与在线收藏元数据。 */
    suspend fun restoreFavorites(
        ctx: Context,
        ids: Set<String>,
        onlineTracks: List<Track>,
        overwrite: Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        favoriteWrites.withLock {
            ensureFavoritesLoaded(ctx)
            val nextIds = if (overwrite) ids.toSet() else (_favorites.value + ids)
            val nextOnline = if (overwrite) {
                onlineTracks.distinctBy(Track::id)
            } else {
                val existing = onlineFavorites(ctx)
                val existingIds = existing.mapTo(mutableSetOf(), Track::id)
                existing + onlineTracks.filterNot { it.id in existingIds }
            }
            val ok = prefs(ctx).edit()
                .putStringSet(KEY_FAV, nextIds)
                .putString(KEY_ONLINE_FAVORITES, encodeTracks(nextOnline))
                .commit()
            if (ok) _favorites.value = nextIds
            ok
        }
    }

    private fun commitFavorite(ctx: Context, track: Track, favorite: Boolean): Boolean {
        ensureFavoritesLoaded(ctx)
        val cur = _favorites.value.toMutableSet()
        if (favorite) cur.add(track.id) else cur.remove(track.id)
        val editor = prefs(ctx).edit().putStringSet(KEY_FAV, cur)
        if (track.source != TrackSource.Local) {
            val stored = onlineFavorites(ctx).filterNot { it.id == track.id }
            editor.putString(KEY_ONLINE_FAVORITES, encodeTracks(if (favorite) stored + track else stored))
        }
        val ok = editor.commit()
        if (ok) _favorites.value = cur.toSet()
        return ok
    }
}
