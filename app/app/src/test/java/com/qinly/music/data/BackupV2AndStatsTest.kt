package com.qinly.music.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Locale

private sealed interface FrozenV1Result {
    data class Valid(val schemaVersion: Int, val firstPlaylistTitle: String?) : FrozenV1Result
    data object InvalidFormat : FrozenV1Result
    data object ChecksumMismatch : FrozenV1Result
    data class UnsupportedVersion(val version: Int) : FrozenV1Result
}

/**
 * 固定在 0.7.0.2 的 v1 读取器判定逻辑：仅允许 schemaVersion == 1，先校验摘要再解析旧字段。
 * 绝不随生产 CURRENT_SCHEMA_VERSION 一起升级，用于验证真实兼容边界。
 */
private fun frozenV1Decode(rawJson: String): FrozenV1Result {
    val root = BackupJson.parseObject(rawJson) ?: return FrozenV1Result.InvalidFormat
    if ((root["app"] as? String) != "Qinly") return FrozenV1Result.InvalidFormat
    val rawVersion = root["schemaVersion"] as? Number ?: return FrozenV1Result.InvalidFormat
    val version = rawVersion.toInt()
    if (rawVersion.toDouble() != version.toDouble() || version <= 0) return FrozenV1Result.InvalidFormat
    if (version > 1) return FrozenV1Result.UnsupportedVersion(version)
    val body = root["body"] as? Map<*, *> ?: return FrozenV1Result.InvalidFormat
    val expected = (root["checksumSha256"] as? String)?.trim().orEmpty()
    val actual = BackupManager.sha256Hex(BackupJson.stringify(body, pretty = false))
    if (expected.isEmpty() || !expected.equals(actual, ignoreCase = true)) {
        return FrozenV1Result.ChecksumMismatch
    }
    val playlists = body["playlists"] as? List<*> ?: return FrozenV1Result.InvalidFormat
    val firstTitle = ((playlists.firstOrNull() as? Map<*, *>)?.get("title")) as? String
    return FrozenV1Result.Valid(version, firstTitle)
}

class BackupV2AndStatsTest {

    private fun track(
        id: String,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        uri: String?,
        source: TrackSource = TrackSource.Local,
    ): Track {
        val duration = "%d:%02d".format(Locale.ROOT, durationMs / 60_000L, (durationMs / 1_000L) % 60L)
        return Track(
            id = id,
            title = title,
            artist = artist,
            album = album,
            duration = duration,
            uri = uri,
            durationMs = durationMs,
            source = source,
        )
    }

    private fun onlineTrack() = Track(
        id = "wy:1", title = "在线歌曲", artist = "在线歌手", album = "在线专辑",
        duration = "3:00", durationMs = 180_000L, source = TrackSource.Imported,
    )

    private fun encodeTrackMap(t: Track): Map<String, Any?> = linkedMapOf(
        "id" to t.id, "uri" to t.uri, "title" to t.title, "artist" to t.artist, "album" to t.album,
        "duration" to t.duration, "durationMs" to t.durationMs, "dateAdded" to t.dateAdded,
        "source" to t.source.name, "artworkUrl" to t.artworkUrl, "downloadable" to t.downloadable, "isrc" to t.isrc,
    )

    @Test
    fun frozenV1ReaderRejectsV2WhileV2ReaderReadsBothAndClassifiesErrors() {
        val fp = TrackFingerprint("1001", "晴天", "周杰伦", "叶惠美", 269_000L)
        val v2Payload = BackupPayload(
            schemaVersion = BackupManager.CURRENT_SCHEMA_VERSION,
            appVersion = "0.7.0.3",
            exportedAtMs = 1_766_100_000_000L,
            playlists = listOf(
                UserPlaylist(
                    "p1",
                    "新版歌单",
                    listOf(track("1001", "晴天", "周杰伦", "叶惠美", 269_000L, "content://old/1001")),
                ),
            ),
            favoriteIds = setOf("1001"),
            favoriteLocalFingerprints = listOf(fp),
            songEdits = listOf(
                StoredSongEdit(
                    key = "content://old/1001",
                    title = "改后标题",
                    lyricOffsetMs = 1_500L,
                    originalFingerprint = fp,
                ),
            ),
            settings = BackupSettings(offlineOnly = true, lang = "zh"),
        )
        val v2Json = BackupManager.encode(v2Payload, pretty = true)
        val v2Compact = BackupManager.encode(v2Payload, pretty = false)
        // 冻结 v1 读取器（仅允许 schemaVersion == 1）读到 v2 必须高版本拒绝
        assertEquals(FrozenV1Result.UnsupportedVersion(2), frozenV1Decode(v2Json))
        assertEquals(FrozenV1Result.UnsupportedVersion(2), frozenV1Decode(v2Compact))

        // v2 解码器完整往返 originalFingerprint 与设置
        val parsedV2 = BackupManager.decode(v2Json)
        assertTrue(parsedV2 is BackupParseResult.Valid)
        val roundV2 = (parsedV2 as BackupParseResult.Valid).payload
        assertEquals(2, roundV2.schemaVersion)
        assertEquals(fp, roundV2.songEdits.single().originalFingerprint)
        assertEquals("改后标题", roundV2.songEdits.single().title)
        assertEquals(1_500L, roundV2.songEdits.single().lyricOffsetMs)
        assertTrue(roundV2.settings.offlineOnly)
        assertEquals("晴天", roundV2.playlists.single().tracks.single().title)

        // 旧版 v1 备份（无 originalFingerprint / 无 listeningRecords）可被 v2 解码器兼容读取
        val v1Body = linkedMapOf<String, Any?>(
            "playlists" to listOf(
                linkedMapOf(
                    "id" to "p1",
                    "title" to "旧版歌单",
                    "tracks" to listOf(
                        encodeTrackMap(track("1001", "晴天", "周杰伦", "叶惠美", 269_000L, "content://old/1001")),
                    ),
                ),
            ),
            "favorites" to linkedMapOf(
                "ids" to listOf("1001"),
                "onlineTracks" to emptyList<Any>(),
                "localFingerprints" to listOf(
                    linkedMapOf(
                        "originalId" to "1001",
                        "title" to "晴天",
                        "artist" to "周杰伦",
                        "album" to "叶惠美",
                        "durationMs" to 269_000L,
                    ),
                ),
            ),
            "songEdits" to listOf(
                linkedMapOf("key" to "content://old/1001", "title" to "旧版编辑", "lyricOffsetMs" to 1_500L),
            ),
            "settings" to linkedMapOf("lang" to "zh"),
        )
        val v1Json = BackupJson.stringify(
            linkedMapOf(
                "schemaVersion" to 1,
                "app" to "Qinly",
                "appVersion" to "0.7.0.2",
                "exportedAt" to 1_766_000_000_000L,
                "checksumSha256" to BackupManager.sha256Hex(BackupJson.stringify(v1Body, pretty = false)),
                "body" to v1Body,
            ),
            pretty = false,
        )
        val frozenV1 = frozenV1Decode(v1Json)
        assertTrue(frozenV1 is FrozenV1Result.Valid)
        assertEquals(1, (frozenV1 as FrozenV1Result.Valid).schemaVersion)
        assertEquals("旧版歌单", frozenV1.firstPlaylistTitle)
        val parsedV1 = BackupManager.decode(v1Json)
        assertTrue(parsedV1 is BackupParseResult.Valid)
        val roundV1 = (parsedV1 as BackupParseResult.Valid).payload
        assertEquals(1, roundV1.schemaVersion)
        assertEquals("旧版歌单", roundV1.playlists.single().title)
        assertEquals("旧版编辑", roundV1.songEdits.single().title)
        assertEquals(1_500L, roundV1.songEdits.single().lyricOffsetMs)
        assertNull("v1 编辑缺少 originalFingerprint 应为 null", roundV1.songEdits.single().originalFingerprint)
        assertFalse(roundV1.hasListeningRecords)

        // 篡改、损坏与异常版本分别返回对应错误
        assertEquals(BackupParseResult.ChecksumMismatch, BackupManager.decode(v2Json.replace("新版歌单", "被篡改歌单")))
        assertEquals(FrozenV1Result.ChecksumMismatch, frozenV1Decode(v1Json.replace("旧版歌单", "被篡改歌单")))
        assertEquals(BackupParseResult.InvalidFormat, BackupManager.decode("{broken json"))
        assertEquals(BackupParseResult.InvalidFormat, BackupManager.decode(""))
        val rootV2 = BackupJson.parseObject(v2Json)!!
        val badChecksum = BackupJson.stringify(
            rootV2.toMutableMap().apply { put("checksumSha256", "0".repeat(64)) },
            pretty = false,
        )
        assertEquals(BackupParseResult.ChecksumMismatch, BackupManager.decode(badChecksum))

        fun withVersion(json: String, version: Any): String {
            val root = BackupJson.parseObject(json)!!
            return BackupJson.stringify(root.toMutableMap().apply { put("schemaVersion", version) }, pretty = false)
        }
        assertEquals(BackupParseResult.InvalidFormat, BackupManager.decode(withVersion(v2Json, 0L)))
        assertEquals(FrozenV1Result.InvalidFormat, frozenV1Decode(withVersion(v1Json, 0L)))
        assertEquals(BackupParseResult.InvalidFormat, BackupManager.decode(withVersion(v2Json, 1.5)))
        assertEquals(FrozenV1Result.InvalidFormat, frozenV1Decode(withVersion(v1Json, 1.5)))
        assertEquals(BackupParseResult.UnsupportedVersion(99), BackupManager.decode(withVersion(v2Json, 99L)))
        assertEquals(FrozenV1Result.UnsupportedVersion(99), frozenV1Decode(withVersion(v1Json, 99L)))
        assertEquals(
            BackupParseResult.InvalidFormat,
            BackupManager.decode(v2Compact.replace("\"Qinly\"", "\"NotQinly\"")),
        )
    }

    @Test
    fun enrichEditsPreservesOriginalMetadataEvenForEditOnlyTracksAndNeverFabricates() {
        val original = track("10", "原标题", "原艺人", "原专辑", 223_000L, "content://media/10")
        val edited = StoredSongEdit(
            key = "content://media/10",
            title = "修改后的显示名",
            artist = "修改后的艺人",
            album = "修改后的专辑",
            lyrics = "[00:01]歌词",
            lyricOffsetMs = 1_500L,
        )

        // 仅有编辑、无歌单/收藏的本地曲目也能补齐原曲指纹，且不拿改后显示名替代原名
        val enriched = BackupManager.enrichEditsWithOriginalFingerprints(listOf(edited), listOf(original))
        val fp = enriched.single().originalFingerprint
        assertNotNull(fp)
        assertEquals("10", fp!!.originalId)
        assertEquals("原标题", fp.title)
        assertEquals("原艺人", fp.artist)
        assertEquals("原专辑", fp.album)
        assertEquals(223_000L, fp.durationMs)
        assertEquals("修改后的显示名", enriched.single().title)
        assertNotEquals("修改后的显示名", fp.title)

        // 仅含编辑记录的备份也能跨设备匹配并重绑，新设备原曲指纹来自匹配到的新曲目
        val editOnlyPayload = BackupPayload(schemaVersion = 2, songEdits = enriched)
        val newPhoneTrack = track("9002", "原标题", "原艺人", "原专辑", 223_400L, "content://new/9002")
        val plan = BackupManager.previewLocalMatchPlan(editOnlyPayload, listOf(newPhoneTrack))
        assertEquals(1, plan.totalCount)
        assertEquals(1, plan.matchedCount)
        assertNull(plan.skippedByReason[BackupMatchSkipReason.MissingFingerprint])
        val rebound = BackupManager.rebindToLocalCatalog(editOnlyPayload, listOf(newPhoneTrack), plan)
        val reboundEdit = rebound.songEdits.single()
        assertEquals("content://new/9002", reboundEdit.key)
        assertEquals("修改后的显示名", reboundEdit.title)
        assertEquals("修改后的艺人", reboundEdit.artist)
        assertEquals("[00:01]歌词", reboundEdit.lyrics)
        assertEquals(TrackFingerprint("9002", "原标题", "原艺人", "原专辑", 223_400L), reboundEdit.originalFingerprint)

        // 无原曲时不捏造指纹，并进入 MissingFingerprint
        val orphan = StoredSongEdit(key = "content://media/999", title = "孤立编辑")
        val enrichedOrphan = BackupManager.enrichEditsWithOriginalFingerprints(listOf(orphan), listOf(original))
        assertNull(enrichedOrphan.single().originalFingerprint)
        val orphanPlan = BackupManager.previewLocalMatchPlan(
            BackupPayload(songEdits = enrichedOrphan),
            listOf(original),
        )
        assertEquals(BackupMatchSkipReason.MissingFingerprint, orphanPlan.entries.single().skipReason)
        assertEquals(0, orphanPlan.matchedCount)
        assertTrue(BackupManager.rebindToLocalCatalog(BackupPayload(songEdits = enrichedOrphan), listOf(original), orphanPlan).songEdits.isEmpty())

        // 已有指纹不被覆盖；空标题/非本地曲目不生成指纹；无 URI 本地曲目按 id 键补齐
        val existingFp = TrackFingerprint("77", "已有标题", "已有艺人", "已有专辑", 100_000L)
        val withFp = edited.copy(originalFingerprint = existingFp)
        assertEquals(
            existingFp,
            BackupManager.enrichEditsWithOriginalFingerprints(listOf(withFp), listOf(original)).single().originalFingerprint,
        )
        val blankTitle = track("11", "   ", "艺人", "专辑", 100_000L, "content://media/11")
        assertNull(
            BackupManager.enrichEditsWithOriginalFingerprints(
                listOf(StoredSongEdit(key = "content://media/11", title = "改")),
                listOf(blankTitle),
            ).single().originalFingerprint,
        )
        val imported = track("12", "在线", "艺人", "专辑", 100_000L, null).copy(source = TrackSource.Imported)
        assertNull(
            BackupManager.enrichEditsWithOriginalFingerprints(
                listOf(StoredSongEdit(key = "12", title = "改")),
                listOf(imported),
            ).single().originalFingerprint,
        )
        val idOnly = track("55", "无 URI 曲目", "歌手", "专辑", 120_000L, null)
        val idEnriched = BackupManager.enrichEditsWithOriginalFingerprints(
            listOf(StoredSongEdit(key = "55", title = "改")),
            listOf(idOnly),
        )
        assertEquals("55", idEnriched.single().originalFingerprint?.originalId)
        assertEquals("无 URI 曲目", idEnriched.single().originalFingerprint?.title)
        assertEquals(
            emptyList<StoredSongEdit>(),
            BackupManager.enrichEditsWithOriginalFingerprints(emptyList(), listOf(original)),
        )
        assertEquals(
            listOf(edited),
            BackupManager.enrichEditsWithOriginalFingerprints(listOf(edited), emptyList()),
        )
    }

    @Test
    fun classicThreeWaySwapRebindsEverythingToNewAWithoutTouchingOccupantB() {
        val oldUri = "content://old/1001"
        val oldA = track("1001", "晴天", "周杰伦", "叶惠美", 269_000L, oldUri)
        val newA = track("9002", "晴天", "周杰伦", "叶惠美", 269_300L, "content://new/9002")
        val occupantB = track("1001", "完全不同的歌", "其他歌手", "另一专辑", 190_000L, oldUri)
        val oldFp = TrackFingerprint("1001", "晴天", "周杰伦", "叶惠美", 269_000L)
        val online = onlineTrack()
        val payload = BackupPayload(
            schemaVersion = BackupManager.CURRENT_SCHEMA_VERSION,
            playlists = listOf(UserPlaylist("p1", "旧歌单", listOf(oldA, online))),
            favoriteIds = setOf("1001", "wy:1"),
            favoriteOnlineTracks = listOf(online),
            favoriteLocalFingerprints = listOf(oldFp),
            songEdits = listOf(
                StoredSongEdit(
                    key = oldUri,
                    title = "编辑后的标题",
                    artist = "编辑后的艺人",
                    album = "编辑后的专辑",
                    lyrics = "[00:01.00]晴天",
                    lyricOffsetMs = 1_500L,
                    originalFingerprint = oldFp,
                ),
            ),
        )
        val newCatalog = listOf(occupantB, newA)
        val plan = BackupManager.previewLocalMatchPlan(payload, newCatalog)
        assertEquals(1, plan.totalCount)
        assertEquals(1, plan.matchedCount)
        assertEquals(0, plan.skippedCount)
        assertEquals("9002", plan.entriesByOldId["1001"]?.matchedTrack?.id)
        assertEquals("9002", plan.entriesByOldKey[oldUri]?.matchedTrack?.id)
        assertEquals(1, BackupManager.previewLocalMatch(payload, newCatalog).matchedLocalTracks)

        val rebound = BackupManager.rebindToLocalCatalog(payload, newCatalog, plan)
        assertEquals(rebound, BackupManager.rebindToLocalCatalog(payload, newCatalog))
        assertEquals(rebound, BackupManager.rebindToLocalCatalog(payload, listOf(newA, occupantB)))
        assertEquals(listOf("9002", "wy:1"), rebound.playlists.single().tracks.map { it.id })
        assertEquals(online, rebound.playlists.single().tracks[1])
        assertEquals(setOf("9002", "wy:1"), rebound.favoriteIds)
        assertFalse("1001" in rebound.favoriteIds)
        assertEquals(listOf(online), rebound.favoriteOnlineTracks)

        val edit = rebound.songEdits.single()
        assertEquals(SongEdits.keyFor(newA), edit.key)
        assertEquals("content://new/9002", edit.key)
        assertEquals("编辑后的标题", edit.title)
        assertEquals("编辑后的艺人", edit.artist)
        assertEquals("编辑后的专辑", edit.album)
        assertEquals("[00:01.00]晴天", edit.lyrics)
        assertEquals(1_500L, edit.lyricOffsetMs)
        assertEquals(TrackFingerprint("9002", "晴天", "周杰伦", "叶惠美", 269_300L), edit.originalFingerprint)

        // 曲目 B 占据旧 ID 1001 与旧 URI，但零误绑、零误收藏、零误写入编辑
        val reboundTracks = rebound.playlists.flatMap { it.tracks }
        assertTrue(reboundTracks.none { it.id == occupantB.id || it.uri == occupantB.uri || it.title == occupantB.title })
        assertTrue(reboundTracks.none { it.id == "1001" || it.uri == oldUri })
        assertTrue(rebound.favoriteIds.none { it == "1001" })
        assertTrue(rebound.songEdits.none { it.key == oldUri || it.key == "1001" || it.originalFingerprint?.originalId == "1001" })
    }

    private fun samplePayload(
        fpTitle: String = "晴天",
        fpArtist: String = "周杰伦",
        fpAlbum: String = "叶惠美",
        fpDurationMs: Long = 269_000L,
    ): BackupPayload {
        val oldTrack = track("1001", fpTitle, fpArtist, fpAlbum, fpDurationMs, "content://old/1001")
        val fp = TrackFingerprint("1001", fpTitle, fpArtist, fpAlbum, fpDurationMs)
        val online = onlineTrack()
        return BackupPayload(
            schemaVersion = BackupManager.CURRENT_SCHEMA_VERSION,
            playlists = listOf(UserPlaylist("p1", "歌单", listOf(oldTrack, online))),
            favoriteIds = setOf("1001", "wy:1"), favoriteOnlineTracks = listOf(online),
            favoriteLocalFingerprints = listOf(fp),
            songEdits = listOf(
                StoredSongEdit(
                    key = "content://old/1001", title = "改后标题", lyrics = "[00:01]x",
                    lyricOffsetMs = 1_500L, originalFingerprint = fp,
                ),
            ),
        )
    }

    private fun assertRejected(
        payload: BackupPayload,
        catalog: List<Track>,
        expected: BackupMatchSkipReason,
        catalogReady: Boolean = true,
        hasPermission: Boolean = true,
    ): BackupLocalMatchPlan {
        val plan = BackupManager.previewLocalMatchPlan(payload, catalog, catalogReady, hasPermission)
        assertTrue(plan.totalCount > 0)
        assertEquals(plan.totalCount, plan.skippedCount)
        assertEquals(0, plan.matchedCount)
        assertEquals(plan.totalCount, plan.skippedByReason[expected] ?: 0)
        assertTrue(plan.entries.all { it.matchedTrack == null && it.skipReason == expected })
        val preview = BackupManager.previewLocalMatch(payload, catalog, catalogReady, hasPermission)
        assertEquals(plan.toPreview(), preview)
        assertEquals(0, preview.matchedLocalTracks)
        assertEquals(plan.totalCount, preview.skippedCount)
        assertEquals(expected, preview.skippedByReason.keys.singleOrNull())

        val rebound = BackupManager.rebindToLocalCatalog(payload, catalog, plan)
        assertTrue("拒写后不应残留任何本地曲目", rebound.playlists.all { pl -> pl.tracks.none { it.source == TrackSource.Local } })
        assertTrue("拒写后不应残留本地收藏", rebound.favoriteIds.none { BackupLocalMatcher.isLocalEditKey(it) })
        assertTrue(
            "拒写后不应残留本地编辑",
            rebound.songEdits.none { BackupLocalMatcher.isLocalEditKey(it.key) || it.originalFingerprint != null },
        )
        assertEquals(payload.favoriteOnlineTracks, rebound.favoriteOnlineTracks)
        assertEquals(
            payload.playlists.flatMap { pl -> pl.tracks.filter { it.source != TrackSource.Local } },
            rebound.playlists.flatMap { pl -> pl.tracks.filter { it.source != TrackSource.Local } },
        )
        assertEquals(rebound, BackupManager.rebindToLocalCatalog(payload, catalog, BackupManager.previewLocalMatchPlan(payload, catalog, catalogReady, hasPermission)))
        return plan
    }

    @Test
    fun strictSafetyRefusalsRejectUnsafeRebindAndKeepOnlineData() {
        val candidate = track("9002", "晴天", "周杰伦", "叶惠美", 269_300L, "content://new/9002")
        // 曲库未就绪 / 无权限
        assertRejected(samplePayload(), listOf(candidate), BackupMatchSkipReason.CatalogNotReady, catalogReady = false)
        assertRejected(samplePayload(), listOf(candidate), BackupMatchSkipReason.NoPermission, hasPermission = false)
        // 空标题
        assertRejected(samplePayload(fpTitle = "   "), listOf(candidate), BackupMatchSkipReason.EmptyTitle)
        // 仅歌手子串不同（候选艺人包含原艺人名称）
        val substringArtist = track("9002", "晴天", "周杰伦乐队", "叶惠美", 269_300L, "content://new/9002")
        assertRejected(samplePayload(), listOf(substringArtist), BackupMatchSkipReason.DifferentRecording)
        // 同名不同录音：时长差 > 3s 拒绝，正好 3s 仍可匹配
        val farDuration = track("9002", "晴天", "周杰伦", "叶惠美", 273_500L, "content://new/9002")
        assertRejected(samplePayload(), listOf(farDuration), BackupMatchSkipReason.DifferentRecording)
        val boundary = track("9002", "晴天", "周杰伦", "叶惠美", 272_000L, "content://new/9002")
        val boundaryPlan = BackupManager.previewLocalMatchPlan(samplePayload(), listOf(boundary))
        assertEquals(1, boundaryPlan.matchedCount)
        assertEquals("9002", boundaryPlan.entries.single().matchedTrack?.id)
        // 两个候选同最高分：正序与反序均拒绝
        val tieA = track("new-1", "晴天", "周杰伦", "叶惠美", 269_400L, "content://new/1")
        val tieB = track("new-2", "晴天", "周杰伦", "叶惠美", 268_600L, "content://new/2")
        assertRejected(samplePayload(), listOf(tieA, tieB), BackupMatchSkipReason.AmbiguousTie)
        assertRejected(samplePayload(), listOf(tieB, tieA), BackupMatchSkipReason.AmbiguousTie)
        // 缺失指纹：不捏造、不按旧 ID/旧 URI 回落绑定到占用旧键的本机曲目
        val noFpPayload = BackupPayload(
            favoriteIds = setOf("7777"),
            songEdits = listOf(StoredSongEdit(key = "content://old/unknown", title = "孤立编辑")),
        )
        val occupant = track("7777", "完全不同的歌", "其他歌手", "另一专辑", 190_000L, "content://old/unknown")
        val noFpPlan = assertRejected(
            noFpPayload,
            listOf(occupant, candidate),
            BackupMatchSkipReason.MissingFingerprint,
        )
        assertEquals(2, noFpPlan.totalCount)
        assertEquals(2, noFpPlan.skippedByReason[BackupMatchSkipReason.MissingFingerprint])
    }

    @Test
    fun catalogFingerprintDetectsAnyCatalogSnapshotChange() {
        val a = track("1", "晴天", "周杰伦", "叶惠美", 269_000L, "content://media/1")
        val b = track("2", "七里香", "周杰伦", "七里香", 299_000L, "content://media/2")
        val baseline = BackupLocalMatcher.catalogFingerprint(listOf(a, b))
        assertTrue(Regex("^[0-9a-f]{64}$").matches(baseline))
        assertEquals("曲库顺序变化不应改变快照", baseline, BackupLocalMatcher.catalogFingerprint(listOf(b, a)))
        assertEquals(baseline, BackupLocalMatcher.catalogFingerprint(listOf(a, b)))
        val mutations = listOf(
            "title" to a.copy(title = "晴天 (改)"),
            "artist" to a.copy(artist = "其他歌手"),
            "album" to a.copy(album = "其他专辑"),
            "durationMs" to a.copy(durationMs = 269_500L),
            "uri" to a.copy(uri = "content://media/other"),
            "id" to a.copy(id = "3"),
        )
        for ((label, changed) in mutations) {
            assertNotEquals(
                "字段 $label 变化必须改变快照",
                baseline,
                BackupLocalMatcher.catalogFingerprint(listOf(changed, b)),
            )
        }
        assertNotEquals(baseline, BackupLocalMatcher.catalogFingerprint(listOf(a)))
        assertNotEquals(
            baseline,
            BackupLocalMatcher.catalogFingerprint(
                listOf(a, b, track("3", "夜曲", "周杰伦", "萧邦", 226_000L, "content://media/3")),
            ),
        )

        // 预览/提交共用的匹配表绑定快照指纹，提交前对比可检测曲库重扫或变更
        val payload = BackupPayload(
            favoriteIds = setOf("1"),
            favoriteLocalFingerprints = listOf(TrackFingerprint("1", "晴天", "周杰伦", "叶惠美", 269_000L)),
        )
        val plan = BackupManager.previewLocalMatchPlan(payload, listOf(a, b))
        assertEquals(baseline, plan.catalogFingerprint)
        assertEquals(plan.catalogFingerprint, BackupLocalMatcher.catalogFingerprint(listOf(b, a)))
        val rescanFingerprint = BackupLocalMatcher.catalogFingerprint(listOf(a.copy(durationMs = 269_001L), b))
        assertNotEquals(plan.catalogFingerprint, rescanFingerprint)
    }

    @Test
    fun matchesTwoHundredFingerprintsAgainstThousandTracksUnderTwoSeconds() {
        val catalog = ArrayList<Track>(1_000)
        for (i in 0 until 1_000) {
            catalog += track(
                id = "loc-$i",
                title = if (i < 200) "基准曲目 $i" else "干扰曲目 $i",
                artist = "歌手 ${i % 37}",
                album = "专辑 ${i % 11}",
                durationMs = 180_000L + i * 137L,
                uri = "content://new/$i",
            )
        }
        val oldTracks = (0 until 200).map { i ->
            val local = catalog[i]
            track(
                id = "old-$i",
                title = local.title,
                artist = local.artist,
                album = local.album,
                durationMs = local.durationMs + (i % 5) * 202L,
                uri = "content://old/$i",
            )
        }
        val fingerprints = (0 until 200).map { i ->
            val t = oldTracks[i]
            TrackFingerprint(t.id, t.title, t.artist, t.album, t.durationMs)
        }
        val edits = (0 until 200).map { i ->
            StoredSongEdit(
                key = oldTracks[i].uri!!,
                title = "编辑标题 $i",
                lyricOffsetMs = 1_500L,
                originalFingerprint = fingerprints[i],
            )
        }
        val payload = BackupPayload(
            schemaVersion = BackupManager.CURRENT_SCHEMA_VERSION,
            playlists = listOf(UserPlaylist("bench", "基准歌单", oldTracks)),
            favoriteIds = oldTracks.map { it.id }.toSet(),
            favoriteLocalFingerprints = fingerprints,
            songEdits = edits,
        )

        // 预热一次小规模匹配，排除首次类加载抖动
        val warmup = BackupManager.previewLocalMatchPlan(
            payload.copy(
                playlists = emptyList(),
                favoriteIds = emptySet(),
                songEdits = emptyList(),
                favoriteLocalFingerprints = fingerprints.take(1),
            ),
            catalog,
        )
        assertEquals(1, warmup.matchedCount)

        val startNs = System.nanoTime()
        val plan = BackupManager.previewLocalMatchPlan(payload, catalog)
        val rebound = BackupManager.rebindToLocalCatalog(payload, catalog, plan)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        assertTrue("200×1000 匹配耗时 ${elapsedMs}ms 必须 < 2000ms", elapsedMs < 2_000L)
        assertEquals("200 指纹", 200, plan.totalCount)
        assertEquals(200, plan.matchedCount)
        assertEquals(0, plan.skippedCount)

        val reboundTracks = rebound.playlists.single().tracks
        assertEquals(200, reboundTracks.size)
        reboundTracks.forEachIndexed { i, t ->
            assertEquals("loc-$i", t.id)
            assertNotEquals("old-$i", t.id)
        }
        assertEquals((0 until 200).map { "loc-$it" }.toSet(), rebound.favoriteIds)
        assertEquals(200, rebound.songEdits.size)
        rebound.songEdits.forEachIndexed { i, e ->
            assertEquals("content://new/$i", e.key)
            assertEquals("编辑标题 $i", e.title)
            assertEquals("loc-$i", e.originalFingerprint?.originalId)
            assertEquals("基准曲目 $i", e.originalFingerprint?.title)
        }
    }

    @Test
    fun listeningStatsDeduplicatesUnifiedSessionAcrossSaveMergeRestoreAndRestart() {
        val dir = Files.createTempDirectory("qinly-stats-session").toFile()
        try {
            val old35 = ListeningRecord("t1", "晴天", "周杰伦", 1_766_000_000_000L, 35_000L)
            val new80 = old35.copy(listenedMs = 80_000L)

            // saveSession：旧 35s 与新 80s 同会话仅保留 1 次 80s；迟到的小值不回退
            val saveStore = ListeningStatsStore(File(dir, "save.jsonl"))
            assertTrue(saveStore.saveSession(old35, saveStore.generation))
            assertEquals(listOf(old35), saveStore.readAll())
            val epoch = saveStore.generation
            assertTrue(saveStore.saveSession(new80, epoch))
            assertEquals(1, saveStore.readAll().size)
            assertEquals(80_000L, saveStore.readAll().single().listenedMs)
            assertTrue(saveStore.saveSession(old35, epoch))
            assertEquals(1, saveStore.readAll().size)
            assertEquals(80_000L, saveStore.readAll().single().listenedMs)

            // 跨新 store 实例模拟重启续播：旧 35s 落盘后新实例续写 80s
            val restartFile = File(dir, "restart.jsonl")
            val beforeRestart = ListeningStatsStore(restartFile)
            assertTrue(beforeRestart.saveSession(old35, beforeRestart.generation))
            val afterRestart = ListeningStatsStore(restartFile)
            assertTrue(afterRestart.saveSession(new80, afterRestart.generation))
            assertEquals(1, afterRestart.readAll().size)
            assertEquals(80_000L, afterRestart.readAll().single().listenedMs)

            // mergeAll：无论先后与重复均保留 1 次 80s
            val mergeStore = ListeningStatsStore(File(dir, "merge.jsonl"))
            assertTrue(mergeStore.mergeAll(listOf(old35)))
            assertTrue(mergeStore.mergeAll(listOf(new80)))
            assertTrue(mergeStore.mergeAll(listOf(old35, new80)))
            assertEquals(1, mergeStore.readAll().size)
            assertEquals(80_000L, mergeStore.readAll().single().listenedMs)
            assertTrue(mergeStore.replaceAll(listOf(new80)))
            assertTrue(mergeStore.mergeAll(listOf(old35)))
            assertEquals(1, mergeStore.readAll().size)
            assertEquals(80_000L, mergeStore.readAll().single().listenedMs)

            // restore(overwrite=false)：旧 35s 存在时恢复 80s -> 1 次 80s；已有 80s 时恢复旧 35s 不回退
            val restoreStore = ListeningStatsStore(File(dir, "restore.jsonl"))
            assertTrue(restoreStore.append(old35))
            assertTrue(restoreStore.restore(listOf(new80), overwrite = false, expectedRevision = restoreStore.revision.value))
            assertEquals(1, restoreStore.readAll().size)
            assertEquals(80_000L, restoreStore.readAll().single().listenedMs)
            assertTrue(restoreStore.restore(listOf(old35), overwrite = false, expectedRevision = restoreStore.revision.value))
            assertEquals(1, restoreStore.readAll().size)
            assertEquals(80_000L, restoreStore.readAll().single().listenedMs)

            // 直接统一会话去重
            val direct = ListeningStatsStore.mergeBySession(listOf(old35, new80, old35))
            assertEquals(1, direct.size)
            assertEquals(80_000L, direct.single().listenedMs)

            // 异曲同 ID 碰撞与不同开始时间不合并
            val recA = ListeningRecord("same-id", "晴天", "周杰伦", 1_766_000_000_000L, 35_000L)
            val recB = ListeningRecord("same-id", "七里香", "周杰伦", 1_766_000_000_000L, 80_000L)
            val recC = ListeningRecord("same-id", "晴天", "周杰伦", 1_766_000_000_000L + 1L, 80_000L)
            val recD = ListeningRecord("same-id", "晴天", "另一歌手", 1_766_000_000_000L, 80_000L)
            assertEquals(4, ListeningStatsStore.mergeBySession(listOf(recA, recB, recC, recD)).size)
            assertTrue(mergeStore.replaceAll(emptyList()))
            assertTrue(mergeStore.mergeAll(listOf(recA, recB, recC, recD)))
            val distinct = mergeStore.readAll()
            assertEquals(4, distinct.size)
            assertEquals(recA.startedAtMs, distinct.first().startedAtMs)
        } finally {
            dir.deleteRecursively()
        }
    }
}
