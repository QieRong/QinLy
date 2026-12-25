package com.qinly.music.data

import com.qinly.music.i18n.AppLanguage
import com.qinly.music.i18n.EnStrings
import com.qinly.music.i18n.EsStrings
import com.qinly.music.i18n.JaStrings
import com.qinly.music.i18n.KoStrings
import com.qinly.music.i18n.ZhHantStrings
import com.qinly.music.i18n.ZhStrings
import com.qinly.music.i18n.downloadCenter
import com.qinly.music.i18n.listeningStats
import com.qinly.music.i18n.localManage
import com.qinly.music.i18n.wbUi
import com.qinly.music.playback.EqPreset
import com.qinly.music.playback.EqualizerSettings
import com.qinly.music.playback.OnlineMusicSources
import com.qinly.music.playback.Quality
import com.qinly.music.playback.ReplayGainMode
import com.qinly.music.playback.ReplayGainSettings
import com.qinly.music.ui.components.StreamQualityLabels
import com.qinly.music.ui.components.VersionHistoryData
import com.qinly.music.ui.screens.USER_AGREEMENT_VERSION
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupManagerTest {

    @Test
    fun backupJsonRoundTripsChecksumAndDetectsTamperAndFutureVersion() {
        val localTrack = Track("10", "稻香", "周杰伦", "魔杰座", "3:43", uri = "content://media/10", durationMs = 223_000L)
        val onlineTrack = Track("wy:186016", "晴天", "周杰伦", "叶惠美", "4:29", source = TrackSource.Imported, durationMs = 269_000L)
        val payload = BackupPayload(
            schemaVersion = BackupManager.CURRENT_SCHEMA_VERSION,
            appVersion = "0.5.0",
            exportedAtMs = 1_766_026_000_000L,
            playlists = listOf(UserPlaylist("pl-1", "跑步歌单", listOf(localTrack, onlineTrack))),
            favoriteIds = setOf("10", "wy:186016"),
            favoriteOnlineTracks = listOf(onlineTrack),
            favoriteLocalFingerprints = listOf(TrackFingerprint("10", "稻香", "周杰伦", "魔杰座", 223_000L)),
            songEdits = listOf(StoredSongEdit("content://media/10", title = "稻香", lyrics = "[00:01.00]还记得", lyricOffsetMs = 1_500L)),
            settings = BackupSettings(
                offlineOnly = true,
                tempCacheLimitMb = 200,
                minLocalDurationSec = 60,
                replayGain = ReplayGainSettings(ReplayGainMode.Album, preampDb = 1.5f, preventClipping = true),
                equalizer = EqualizerSettings(enabled = true, preset = EqPreset.Rock),
            ),
        )

        val encoded = BackupManager.encode(payload, pretty = true)
        val parsed = BackupManager.decode(encoded)
        assertTrue(parsed is BackupParseResult.Valid)
        val restored = (parsed as BackupParseResult.Valid).payload
        assertEquals(1, restored.playlists.size)
        assertEquals("跑步歌单", restored.playlists.first().title)
        assertEquals(2, restored.favoriteIds.size)
        assertEquals(1_500L, restored.songEdits.first().lyricOffsetMs)
        assertTrue(restored.settings.offlineOnly)
        assertEquals(200, restored.settings.tempCacheLimitMb)
        assertEquals(60, restored.settings.minLocalDurationSec)
        assertEquals(ReplayGainMode.Album, restored.settings.replayGain.mode)

        // 篡改 JSON 内容触发校验和失败
        val tampered = encoded.replace("跑步歌单", "被篡改歌单")
        assertEquals(BackupParseResult.ChecksumMismatch, BackupManager.decode(tampered))

        // 损坏文本触发格式无效
        assertEquals(BackupParseResult.InvalidFormat, BackupManager.decode("{broken json"))

        // 未来 schemaVersion 返回 UnsupportedVersion
        val future = encoded.replace("\"schemaVersion\": ${BackupManager.CURRENT_SCHEMA_VERSION}", "\"schemaVersion\": 99")
        assertEquals(BackupParseResult.UnsupportedVersion(99), BackupManager.decode(future))
    }

    @Test
    fun rebindsCrossDeviceLocalTracksByFingerprintAndMergesPlaylists() {
        val oldLocal = Track("old-id-1", "稻香", "周杰伦", "魔杰座", "3:43", uri = "content://old/1", durationMs = 223_000L)
        val newLocal = Track("new-id-99", "稻香", "周杰伦", "魔杰座", "3:43", uri = "content://new/99", durationMs = 223_800L)
        val payload = BackupPayload(
            playlists = listOf(UserPlaylist("p1", "我的最爱", listOf(oldLocal))),
            favoriteIds = setOf("old-id-1"),
            favoriteLocalFingerprints = listOf(TrackFingerprint("old-id-1", "稻香", "周杰伦", "魔杰座", 223_000L)),
        )
        val preview = BackupManager.previewLocalMatch(payload, listOf(newLocal))
        assertEquals(1, preview.matchedLocalTracks)
        assertEquals(1, preview.totalLocalTracks)

        val rebound = BackupManager.rebindToLocalCatalog(payload, listOf(newLocal))
        assertEquals("new-id-99", rebound.playlists.first().tracks.first().id)
        assertTrue("new-id-99" in rebound.favoriteIds)

        // 同名歌单合并去重
        val extra = Track("new-id-100", "夜曲", "周杰伦", "萧邦", "3:46", durationMs = 226_000L)
        val merged = UserPlaylists.mergePlaylists(
            current = listOf(UserPlaylist("local-p1", "我的最爱", listOf(newLocal))),
            incoming = listOf(UserPlaylist("bak-p1", "我的最爱", listOf(newLocal, extra))),
            overwrite = false,
        )
        assertEquals(1, merged.size)
        assertEquals(listOf("new-id-99", "new-id-100"), merged.first().tracks.map { it.id })
    }

    @Test
    fun allSixLocalesProvideWorkbenchBackupAndLocalStringsWithoutBrandNames() {
        val locales = listOf(ZhStrings, ZhHantStrings, EnStrings, JaStrings, KoStrings, EsStrings)
        val forbiddenBrands = listOf("网易云", "酷我", "酷狗", "QQ音乐", "咪咕", "Spotify", "Apple Music", "NetEase", "Kuwo", "Kugou")
        for (locale in locales) {
            val wb = locale.wbUi
            val lm = locale.localManage
            val dc = locale.downloadCenter
            val ls = locale.listeningStats
            val texts = listOf(
                wb.lyricWorkbenchTitle, wb.lyricSourceManual, wb.lyricSourceOnline,
                wb.offlineModeTitle, wb.offlineModeBanner, wb.cacheSavedProtectedHint,
                wb.cacheTempClearConfirmBody, wb.backupTitle, wb.backupExportAction,
                wb.backupRestoreAction, wb.backupStrategyMergeTitle, wb.backupStrategyOverwriteTitle,
                wb.backupRollbackFailed, wb.backupTooLarge, wb.backupOverwriteStats,
                lm.linkedFoldersTitle, lm.linkedFoldersLimitHint, lm.rescanLibrary,
                lm.durationFilter30s, lm.durationFilter60s,
                dc.removeRecordTitle, dc.removeRecordOnlyHint, dc.alsoDeleteLocalFile,
                dc.clearCompletedTitle, dc.clearCompletedConfirmBody, dc.recordRemoved,
                dc.recordAndFileDeleted, dc.completedCleared,
                ls.toolsSection, ls.reviewTitle, ls.reviewSubtitle, ls.rangeMonth,
                ls.range90Days, ls.rangeAll, ls.totalPlaysLabel, ls.totalTimeLabel,
                ls.activeHoursTitle, ls.topTracksTitle, ls.topArtistsTitle, ls.privacyFooter,
                ls.emptyTitle, ls.emptyHint, ls.clearAction, ls.clearConfirmTitle,
                ls.clearConfirmBody, ls.clearDone, ls.clearFailed,
                ls.backupStatsCount(12),
            )
            texts.forEach { text ->
                assertTrue("Expected non-blank localized text", text.isNotBlank())
                forbiddenBrands.forEach { brand ->
                    assertTrue(
                        "UI string leaked commercial brand '$brand': $text",
                        !text.contains(brand, ignoreCase = true),
                    )
                }
            }
        }
    }

    @Test
    fun versionHistoryAndAgreementVersionAreConsistentAndBrandFree() {
        assertEquals(5, USER_AGREEMENT_VERSION)
        val forbiddenBrands = listOf("网易云", "酷我", "酷狗", "QQ音乐", "咪咕", "Spotify", "Apple Music", "NetEase", "Kuwo", "Kugou")
        val langs = listOf(
            AppLanguage.ZhHans.code,
            AppLanguage.ZhHant.code,
            AppLanguage.En.code,
            AppLanguage.Ja.code,
            AppLanguage.Ko.code,
            AppLanguage.Es.code,
        )
        val latestHighlights = mutableSetOf<String>()
        langs.forEach { lang ->
            val title = VersionHistoryData.titleFor(lang)
            assertTrue("Expected non-blank version history title for $lang", title.isNotBlank())
            val notes = VersionHistoryData.notesFor(lang)
            assertTrue("Expected non-empty version history for $lang", notes.isNotEmpty())
            assertEquals("v0.7.0.3", notes.first().version)
            assertTrue(notes.any { it.version == "v0.7.0.2" })
            assertTrue(notes.any { it.version == "v0.7.0.1" })
            assertTrue(notes.any { it.version == "v0.6.1.0" })
            assertTrue(notes.any { it.version == "v0.6.0.0" })
            assertTrue(notes.any { it.version == "v0.5.1.0" })
            assertTrue(notes.all { Regex("""^v\d+\.\d+\.\d+\.\d+$""").matches(it.version) })
            assertTrue("Missing localized release notes for $lang", latestHighlights.add(notes.first().highlights.first()))
            assertTrue(VersionHistoryData.itemCountLabel(lang, 3).isNotBlank())
            assertTrue(StreamQualityLabels.titleFor(lang).isNotBlank())
            listOf(Quality.NORMAL, Quality.HIGH, Quality.LOSSLESS).forEach { q ->
                val shortText = StreamQualityLabels.shortLabelFor(lang, q)
                val subText = StreamQualityLabels.subtitleFor(lang, q)
                assertTrue(shortText.isNotBlank() && subText.isNotBlank())
                forbiddenBrands.forEach { brand ->
                    assertTrue(!shortText.contains(brand, ignoreCase = true))
                    assertTrue(!subText.contains(brand, ignoreCase = true))
                }
            }
            notes.forEach { note ->
                assertTrue(note.highlights.isNotEmpty())
                note.highlights.forEach { line ->
                    forbiddenBrands.forEach { brand ->
                        assertTrue(
                            "Version history leaked commercial brand '$brand': $line",
                            !line.contains(brand, ignoreCase = true),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun qualityCapabilitiesAndRelaxedSameTrackFallbackBehaveDeterministically() {
        val lxLossless = LxSourceEntry(
            id = "lx:lossless", name = "HiRes", platforms = listOf("kw", "tx"),
            qualities = mapOf("kw" to listOf("128k", "320k", "flac"), "tx" to listOf("128k")),
        )
        val sel = MusicSourceSelection(
            enabledBuiltins = setOf(MusicSourceSelection.KUWO.id, MusicSourceSelection.KUGOU.id),
            lxSources = listOf(lxLossless),
            activeLxSourceId = lxLossless.id,
        )
        assertEquals(
            listOf(Quality.NORMAL, Quality.HIGH, Quality.LOSSLESS),
            OnlineMusicSources.supportedQualitiesFor(sel, MusicSourceSelection.KUWO),
        )
        assertEquals(
            listOf(Quality.NORMAL),
            OnlineMusicSources.supportedQualitiesFor(sel, MusicSourceSelection.QQ),
        )
        assertEquals(
            listOf(Quality.NORMAL),
            OnlineMusicSources.supportedQualitiesFor(sel, MusicSourceSelection.KUGOU),
        )
        // 空壳通道 F 未被激活脚本支持且无原生免登直链，不应参与跨源回落浪费配额
        assertTrue(!OnlineMusicSources.canResolveChannel(sel, MusicSourceSelection.MIGU))
        assertTrue(OnlineMusicSources.canResolveChannel(sel, MusicSourceSelection.QQ))
        assertTrue(OnlineMusicSources.canResolveChannel(sel, MusicSourceSelection.KUGOU))

        val kwTrack = Track("kuwo:501646", "奢香夫人", "凤凰传奇", "最炫民族风", "4:19", durationMs = 259_000L, source = TrackSource.Kuwo)
        // 默认中档 HIGH；选最高可用 LOSSLESS 时提升至源支持的最高档位
        assertEquals(Quality.HIGH, OnlineMusicSources.resolvePlaybackQuality(sel, kwTrack, Quality.HIGH))
        assertEquals(Quality.LOSSLESS, OnlineMusicSources.resolvePlaybackQuality(sel, kwTrack, Quality.LOSSLESS))
        assertEquals(Quality.NORMAL, OnlineMusicSources.resolvePlaybackQuality(sel, kwTrack, Quality.NORMAL))

        // 同源宽松完整版回落：排除 30s 短试听与 Live 版本，命中 243s 完整同名版
        val candidates = listOf(
            Track("kuwo:1", "奢香夫人 (Live)", "凤凰传奇", "", "4:18", durationMs = 258_000L, source = TrackSource.Kuwo),
            Track("kuwo:2", "奢香夫人", "凤凰传奇", "", "0:30", durationMs = 30_000L, source = TrackSource.Kuwo),
            Track("kuwo:488304465", "奢香夫人", "凤凰传奇", "", "4:03", durationMs = 243_000L, source = TrackSource.Kuwo),
        )
        val ranked = OnlineMusicSources.rankSameTrackCandidates(
            target = kwTrack,
            candidates = candidates.filter { it.durationMs >= 60_000L },
            maxDurationDiffMs = 25_000L,
            requireExactTitleWhenRelaxed = true,
        )
        assertEquals(listOf("kuwo:488304465"), ranked.map { it.id })
    }

    @Test
    fun rollbackSnapshotPreservesArtworkUriWhileExportStripsIt() {
        val original = listOf(
            StoredSongEdit(
                key = "content://media/10",
                title = "稻香",
                artworkUri = "file:///data/user/0/com.qinly.music/files/covers/custom.jpg",
                lyricOffsetMs = 500L,
            ),
        )
        val exported = BackupManager.sanitizeEditsForSnapshot(original, includeLocalArtworkUris = false)
        val rollback = BackupManager.sanitizeEditsForSnapshot(original, includeLocalArtworkUris = true)
        assertEquals(null, exported.single().artworkUri)
        assertEquals(original.single().artworkUri, rollback.single().artworkUri)
    }

    @Test
    fun rebindRejectsCrossDeviceIdCollisionWithDifferentTrackAndMatchesRealFingerprint() {
        val backedUp = Track("1001", "晴天", "周杰伦", "叶惠美", "4:29", uri = "content://old/1001", durationMs = 269_000L)
        val collidedOnNewPhone = Track("1001", "完全不同的歌", "其他歌手", "另一专辑", "3:10", uri = "content://new/1001", durationMs = 190_000L)
        val realMatchOnNewPhone = Track("8888", "晴天", "周杰伦", "叶惠美", "4:29", uri = "content://new/8888", durationMs = 269_400L)
        val payload = BackupPayload(
            playlists = listOf(UserPlaylist("p1", "歌单", listOf(backedUp))),
            favoriteIds = setOf("1001"),
            favoriteLocalFingerprints = listOf(TrackFingerprint("1001", "晴天", "周杰伦", "叶惠美", 269_000L)),
        )
        val rebound = BackupManager.rebindToLocalCatalog(payload, listOf(collidedOnNewPhone, realMatchOnNewPhone))
        assertEquals("8888", rebound.playlists.single().tracks.single().id)
        assertEquals(setOf("8888"), rebound.favoriteIds)
    }

    @Test
    fun readUtf8LimitedRejectsOversizedStreamWithoutConsumingEntirePayload() {
        val exact = "abcdefgh".toByteArray(Charsets.UTF_8)
        assertEquals("abcdefgh", BackupManager.readUtf8Limited(exact.inputStream(), maxBytes = 8))

        var bytesRead = 0
        val hugeStream = object : java.io.InputStream() {
            override fun read(): Int = if (bytesRead++ < 1_000_000) 'a'.code else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (bytesRead >= 1_000_000) return -1
                val n = minOf(len, 1_000_000 - bytesRead)
                java.util.Arrays.fill(b, off, off + n, 'a'.code.toByte())
                bytesRead += n
                return n
            }
        }
        assertEquals(null, BackupManager.readUtf8Limited(hugeStream, maxBytes = 10_000))
        assertTrue("超过上限后应立刻终止读取，避免 OOM", bytesRead < 32_768)
    }

    @Test
    fun backupStreamsAllListeningRecordsAndStaysBackwardCompatible() {
        val records = listOf(
            ListeningRecord("t1", "稻香", "周杰伦", 1_766_000_000_000L, 180_000L),
            ListeningRecord("t2", "晴天", "周杰伦", 1_766_000_300_000L, 210_000L),
        )
        val payload = BackupPayload(
            appVersion = "0.7.0.1",
            exportedAtMs = 1_766_100_000_000L,
            listeningRecords = records,
        )
        val encoded = BackupManager.encode(payload, pretty = false)
        val parsed = BackupManager.decode(encoded)
        assertTrue(parsed is BackupParseResult.Valid)
        assertEquals(records, (parsed as BackupParseResult.Valid).payload.listeningRecords)

        // 超过原有 8000 条上限也应完整往返，不静默截断。
        val huge = (1..8_050).map { i ->
            ListeningRecord("id-$i", "Song $i", "Artist", 1_700_000_000_000L + i * 60_000L, 45_000L)
        }
        val bytes = java.io.ByteArrayOutputStream()
        BackupManager.writeLimited(payload.copy(listeningRecords = huge)) { bytes }
        val streamed = BackupManager.decode(bytes.toString("UTF-8")) as BackupParseResult.Valid
        assertEquals(huge, streamed.payload.listeningRecords)
        var opened = false
        val failure = runCatching {
            BackupManager.writeLimited(payload, 100) { opened = true; bytes }
        }.exceptionOrNull()
        assertTrue(failure is BackupTooLarge && !opened)

        // 旧版备份缺少 listeningRecords 字段时应无损解码为空列表
        val legacyBody = linkedMapOf<String, Any?>(
            "playlists" to emptyList<Any>(),
            "favorites" to linkedMapOf("ids" to emptyList<Any>()),
            "songEdits" to emptyList<Any>(),
            "settings" to linkedMapOf("lang" to "zh"),
        )
        val legacyChecksum = BackupManager.sha256Hex(BackupJson.stringify(legacyBody, pretty = false))
        val legacyJson = BackupJson.stringify(
            linkedMapOf(
                "schemaVersion" to 1,
                "app" to "Qinly",
                "appVersion" to "0.6.1",
                "exportedAt" to 1_766_000_000_000L,
                "checksumSha256" to legacyChecksum,
                "body" to legacyBody,
            ),
            pretty = false,
        )
        val legacyParsed = BackupManager.decode(legacyJson)
        assertTrue(legacyParsed is BackupParseResult.Valid)
        val legacy = (legacyParsed as BackupParseResult.Valid).payload
        assertTrue(legacy.listeningRecords.isEmpty() && !legacy.hasListeningRecords)
        val dir = java.nio.file.Files.createTempDirectory("history-restore").toFile()
        try {
            val store = ListeningStatsStore(java.io.File(dir, "records"))
            assertTrue(store.append(records.first()))
            assertTrue(BackupManager.restoreListening(store, legacy, true, store.revision.value))
            assertEquals(records.take(1), store.readAll())
            val empty = payload.copy(listeningRecords = emptyList())
            val before = store.revision.value
            assertTrue(store.append(records.last()))
            assertTrue(!BackupManager.restoreListening(store, empty, true, before))
            assertEquals(records, store.readAll())
            assertTrue(BackupManager.restoreListening(store, empty, true, store.revision.value))
            assertTrue(store.readAll().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rollbackContinuesAfterFailureAndReportsPartialRecovery() = kotlinx.coroutines.runBlocking {
        var completed = false
        val outcome = BackupManager.restoreTransaction(
            { error("write") }, { error("rollback") }, { completed = true },
        )
        assertTrue(!outcome.ok && outcome.rollbackFailed && completed)
        val restored = BackupManager.restoreTransaction({ error("write") }, {})
        assertTrue(!restored.ok && !restored.rollbackFailed)
    }

    @Test
    fun rejectsInvalidHistoryAndOversizedRestoreWithoutReplacingLocalData() {
        val nested = "[".repeat(100) + "0" + "]".repeat(100)
        assertTrue(BackupJson.parseObject("{\"body\":" + nested + "}") == null)
        val body = mapOf("listeningRecords" to listOf(listOf("missing-fields")))
        val json = BackupJson.stringify(
            mapOf(
                "schemaVersion" to 1, "app" to "Qinly", "body" to body,
                "checksumSha256" to BackupManager.sha256Hex(BackupJson.stringify(body)),
            ),
        )
        assertTrue(BackupManager.decode(json) is BackupParseResult.InvalidFormat)
        val dir = java.nio.file.Files.createTempDirectory("bounded-restore").toFile()
        try {
            val store = ListeningStatsStore(java.io.File(dir, "records"), maxFileBytes = 128)
            val previous = ListeningRecord("1", "A", "B", 1L, 35_000L)
            assertTrue(store.append(previous))
            val payload = BackupPayload(listeningRecords = listOf(previous.copy(title = "x".repeat(129))))
            assertTrue(!BackupManager.restoreListening(store, payload, true, store.revision.value))
            assertEquals(listOf(previous), store.snapshot())
        } finally {
            dir.deleteRecursively()
        }
    }
}
