package com.qinly.music.data

import com.qinly.music.playback.LocalTrackMatcher
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs

/** 跨设备本地曲目重绑时的跳过原因，用于预览透明展示并阻止不安全写入。 */
internal enum class BackupMatchSkipReason {
    CatalogNotReady,
    NoPermission,
    EmptyTitle,
    MissingFingerprint,
    NoCandidate,
    DifferentRecording,
    AmbiguousTie,
}

/** 统一匹配表单条记录：明确旧键、原曲指纹、唯一命中新曲或跳过原因。 */
internal data class BackupMatchEntry(
    val oldKey: String,
    val oldId: String?,
    val fingerprint: TrackFingerprint?,
    val matchedTrack: Track?,
    val skipReason: BackupMatchSkipReason?,
)

/** 预览与真正提交共用的不可变匹配表，绑定曲库快照指纹以检测并发变化。 */
internal data class BackupLocalMatchPlan(
    val catalogReady: Boolean,
    val hasPermission: Boolean,
    val catalogFingerprint: String,
    val entries: List<BackupMatchEntry>,
    val entriesByOldKey: Map<String, BackupMatchEntry>,
    val entriesByOldId: Map<String, BackupMatchEntry>,
    val skippedByReason: Map<BackupMatchSkipReason, Int>,
) {
    val totalCount: Int get() = entries.size
    val matchedCount: Int get() = entries.count { it.matchedTrack != null }
    val skippedCount: Int get() = entries.count { it.matchedTrack == null }

    fun toPreview(): BackupMatchPreview = BackupMatchPreview(
        matchedLocalTracks = matchedCount,
        totalLocalTracks = totalCount,
        skippedCount = skippedCount,
        skippedByReason = skippedByReason,
    )
}

/**
 * 换机备份跨设备本地曲目统一匹配与安全重绑引擎（纯 Kotlin，零 `org.json`，可 100% 纯 JVM 直测）：
 * - 按规范化标题建哈希索引，200 指纹 × 1000 首级联查找耗时控制在毫秒级；
 * - 旧 ID 或旧 URI 单独相同不足以证明同曲，严禁据此打破平局或回落绑定；
 * - 拒绝空标题、仅歌手子串匹配、两个及以上最高分平局、不同录音版本、曲库未就绪及无权限写入；
 * - 阻止将未匹配旧键写回本机，避免把曲目 A 的歌单/收藏/编辑误绑给占用旧 ID/URI 的本机曲目 B。
 */
internal object BackupLocalMatcher {
    private val artistSplit = Regex("""\s*(?:[/,&、+]|feat\.?|ft\.?)\s*""", RegexOption.IGNORE_CASE)

    /** 计算本地曲库稳定快照摘要，提交前校验曲库是否发生变化。 */
    fun catalogFingerprint(localCatalog: List<Track>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val sorted = localCatalog.sortedWith(compareBy(Track::id, { it.uri.orEmpty() }, Track::title, Track::durationMs))
        for (t in sorted) {
            val row = "${t.id}|${t.uri.orEmpty()}|${t.title}|${t.artist}|${t.album}|${t.durationMs}\n"
            digest.update(row.toByteArray(Charsets.UTF_8))
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    /** 识别编辑键是否为本地曲目键（排除明确在线命名空间前缀）。 */
    fun isLocalEditKey(key: String): Boolean {
        val k = key.trim()
        if (k.isEmpty()) return false
        if (k.startsWith("kuwo:") || k.startsWith("source:") || k.startsWith("mf:") ||
            k.startsWith("wy:") || k.startsWith("qq:") || k.startsWith("kg:") || k.startsWith("mg:") ||
            k.startsWith("open:") || k.startsWith("http://") || k.startsWith("https://")
        ) return false
        return k.startsWith("content://") || k.startsWith("file://") || k.startsWith("media:") ||
            k.startsWith("local:") || k.all(Char::isDigit) || k.startsWith("old-") || k.startsWith("new-")
    }

    /** 生成预览与提交共用的唯一匹配表。 */
    fun buildPlan(
        payload: BackupPayload,
        localCatalog: List<Track>,
        catalogReady: Boolean = true,
        hasPermission: Boolean = true,
    ): BackupLocalMatchPlan {
        val fpById = LinkedHashMap<String, TrackFingerprint>()
        val fpByKey = LinkedHashMap<String, TrackFingerprint>()
        val requestedKeys = LinkedHashMap<String, Pair<String?, TrackFingerprint?>>()

        fun register(oldKey: String, oldId: String?, fp: TrackFingerprint?) {
            if (fp != null) {
                if (fp.originalId.isNotBlank()) fpById.putIfAbsent(fp.originalId, fp)
                fpByKey.putIfAbsent(oldKey, fp)
            }
            val existing = requestedKeys[oldKey]
            if (existing == null || (existing.second == null && fp != null)) {
                requestedKeys[oldKey] = (oldId ?: existing?.first) to (fp ?: existing?.second)
            }
        }

        payload.playlists.forEach { pl ->
            pl.tracks.filter { it.source == TrackSource.Local }.forEach { t ->
                val fp = TrackFingerprint(t.id, t.title, t.artist, t.album, t.durationMs)
                val key = t.uri ?: t.id
                register(key, t.id, fp)
                if (key != t.id) fpById.putIfAbsent(t.id, fp)
            }
        }
        payload.favoriteLocalFingerprints.forEach { fp ->
            val existingKey = requestedKeys.entries.firstOrNull { it.value.first == fp.originalId }?.key
            register(existingKey ?: fp.originalId, fp.originalId, fp)
        }
        val onlineFavIds = payload.favoriteOnlineTracks.map { it.id }.toSet()
        payload.favoriteIds.forEach { favId ->
            if (favId !in onlineFavIds && isLocalEditKey(favId) && favId !in fpById) {
                register(favId, favId, null)
            }
        }
        payload.songEdits.forEach { edit ->
            val knownFp = edit.originalFingerprint ?: fpByKey[edit.key] ?: fpById[edit.key]
            val localEdit = knownFp != null || isLocalEditKey(edit.key)
            if (localEdit) {
                register(edit.key, knownFp?.originalId, knownFp)
            }
        }

        val byTitle = if (catalogReady && hasPermission) {
            localCatalog.groupBy { LocalTrackMatcher.normalizeText(it.title) }
        } else {
            emptyMap()
        }

        val entries = ArrayList<BackupMatchEntry>(requestedKeys.size)
        val byOldKey = LinkedHashMap<String, BackupMatchEntry>(requestedKeys.size)
        val byOldId = LinkedHashMap<String, BackupMatchEntry>(requestedKeys.size)
        val skippedCounts = LinkedHashMap<BackupMatchSkipReason, Int>()

        for ((oldKey, pair) in requestedKeys) {
            val (oldId, fp) = pair
            val (matched, reason) = when {
                !hasPermission -> null to BackupMatchSkipReason.NoPermission
                !catalogReady -> null to BackupMatchSkipReason.CatalogNotReady
                fp == null -> null to BackupMatchSkipReason.MissingFingerprint
                else -> matchUnique(fp, byTitle)
            }
            val entry = BackupMatchEntry(
                oldKey = oldKey,
                oldId = oldId ?: fp?.originalId,
                fingerprint = fp,
                matchedTrack = matched,
                skipReason = reason,
            )
            entries += entry
            byOldKey[oldKey] = entry
            entry.oldId?.takeIf(String::isNotBlank)?.let { id -> byOldId.putIfAbsent(id, entry) }
            if (reason != null) {
                skippedCounts[reason] = (skippedCounts[reason] ?: 0) + 1
            }
        }

        return BackupLocalMatchPlan(
            catalogReady = catalogReady,
            hasPermission = hasPermission,
            catalogFingerprint = catalogFingerprint(localCatalog),
            entries = entries,
            entriesByOldKey = byOldKey,
            entriesByOldId = byOldId,
            skippedByReason = skippedCounts,
        )
    }

    /** 唯一性匹配核心（严格顺序无关，禁止仅靠歌手子串或旧 ID/URI 打破平局）。 */
    private fun matchUnique(
        fp: TrackFingerprint,
        byTitle: Map<String, List<Track>>,
    ): Pair<Track?, BackupMatchSkipReason?> {
        val normTitle = LocalTrackMatcher.normalizeText(fp.title)
        if (normTitle.isEmpty()) return null to BackupMatchSkipReason.EmptyTitle
        val sameTitle = byTitle[normTitle].orEmpty()
        if (sameTitle.isEmpty()) return null to BackupMatchSkipReason.NoCandidate

        val targetArtist = LocalTrackMatcher.normalizeText(fp.artist)
        val targetArtistTokens = artistTokens(fp.artist)
        val targetAlbum = LocalTrackMatcher.normalizeText(fp.album)

        var bestScore = Int.MIN_VALUE
        val bestCandidates = ArrayList<Track>(2)

        for (cand in sameTitle) {
            if (fp.durationMs > 0L && cand.durationMs > 0L &&
                abs(fp.durationMs - cand.durationMs) > LocalTrackMatcher.MAX_DURATION_DIFF_MS
            ) {
                continue
            }
            val candArtist = LocalTrackMatcher.normalizeText(cand.artist)
            val candArtistTokens = artistTokens(cand.artist)
            val candAlbum = LocalTrackMatcher.normalizeText(cand.album)

            val exactArtist = targetArtist.isNotEmpty() && candArtist == targetArtist
            val tokenArtist = targetArtistTokens.isNotEmpty() && candArtistTokens == targetArtistTokens
            val sameAlbum = targetAlbum.isNotEmpty() && candAlbum == targetAlbum
            val closeDuration = fp.durationMs > 0L && cand.durationMs > 0L &&
                abs(fp.durationMs - cand.durationMs) <= 1_000L

            val artistCompatible = when {
                targetArtist.isNotEmpty() && candArtist.isNotEmpty() -> exactArtist || tokenArtist
                targetArtist.isEmpty() && candArtist.isEmpty() -> sameAlbum || closeDuration
                else -> sameAlbum && closeDuration
            }
            if (!artistCompatible) continue

            var score = 100
            if (exactArtist) score += 30 else if (tokenArtist) score += 20
            if (sameAlbum) score += 20
            if (fp.durationMs > 0L && cand.durationMs > 0L) {
                val diff = abs(fp.durationMs - cand.durationMs)
                if (diff <= 1_000L) score += 15 else if (diff <= 2_000L) score += 8
            }

            when {
                score > bestScore -> {
                    bestScore = score
                    bestCandidates.clear()
                    bestCandidates += cand
                }
                score == bestScore -> {
                    bestCandidates += cand
                }
            }
        }

        return when {
            bestCandidates.isEmpty() -> null to BackupMatchSkipReason.DifferentRecording
            bestCandidates.size > 1 -> null to BackupMatchSkipReason.AmbiguousTie
            else -> bestCandidates[0] to null
        }
    }

    /** 基于与预览完全一致的 [plan] 重绑歌单、收藏与歌曲编辑，严禁把未匹配旧键错绑给本机其他曲目。 */
    fun rebind(payload: BackupPayload, plan: BackupLocalMatchPlan): BackupPayload {
        val remappedPlaylists = payload.playlists.map { pl ->
            pl.copy(
                tracks = pl.tracks.mapNotNull { t ->
                    if (t.source != TrackSource.Local) t
                    else {
                        val key = t.uri ?: t.id
                        plan.entriesByOldKey[key]?.matchedTrack
                            ?: plan.entriesByOldId[t.id]?.matchedTrack
                    }
                }.distinctBy(Track::id),
            )
        }
        val onlineFavIds = payload.favoriteOnlineTracks.map { it.id }.toSet()
        val localFpIds = payload.favoriteLocalFingerprints.map { it.originalId }.toSet()
        val remappedFavIds = LinkedHashSet<String>()
        for (id in payload.favoriteIds) {
            val isLocalFav = id in localFpIds || (id !in onlineFavIds && isLocalEditKey(id))
            if (!isLocalFav) {
                remappedFavIds += id
            } else {
                val matched = plan.entriesByOldId[id]?.matchedTrack ?: plan.entriesByOldKey[id]?.matchedTrack
                if (matched != null) remappedFavIds += matched.id
            }
        }
        val remappedEdits = ArrayList<StoredSongEdit>(payload.songEdits.size)
        for (edit in payload.songEdits) {
            val planEntry = plan.entriesByOldKey[edit.key]
                ?: edit.originalFingerprint?.originalId?.let { plan.entriesByOldId[it] }
            val isLocal = planEntry != null || edit.originalFingerprint != null || isLocalEditKey(edit.key)
            if (!isLocal) {
                remappedEdits += edit
            } else {
                val matched = planEntry?.matchedTrack ?: continue
                remappedEdits += edit.copy(
                    key = SongEdits.keyFor(matched),
                    originalFingerprint = TrackFingerprint(
                        originalId = matched.id,
                        title = matched.title,
                        artist = matched.artist,
                        album = matched.album,
                        durationMs = matched.durationMs,
                    ),
                )
            }
        }
        return payload.copy(
            playlists = remappedPlaylists,
            favoriteIds = remappedFavIds,
            songEdits = remappedEdits.distinctBy(StoredSongEdit::key),
        )
    }

    private fun artistTokens(raw: String): Set<String> = LocalTrackMatcher.normalizeText(raw)
        .split(artistSplit)
        .map(String::trim)
        .filter(String::isNotEmpty)
        .toSet()
}
