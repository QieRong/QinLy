package com.qinly.music.playback

import com.qinly.music.data.MusicSourceConfig
import com.qinly.music.data.MusicSourceSelection
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import com.qinly.music.data.isMusicFreePlugin
import com.qinly.music.data.isOpenExtension
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 修订号绑定的下载直链短时缓存（普通类，零全局可变单例，供 [OnlineMusicSources] 持有与纯 JVM 直测）。
 *
 * 并发规则：
 * - 来源权限变化、停用、修改、删除或刷新时调用 [bumpRevision] 递增修订号并清空旧缓存；
 * - 异步取链发起前捕获修订号，写回时若修订号已变则直接拒写，杜绝旧请求回填过期链接。
 */
internal class DownloadLinkCache(
    private val maxEntries: Int = 64,
    private val ttlMs: Long = 90_000L,
) {
    data class Key(
        val sourceId: String,
        val trackId: String,
        val quality: Quality,
        val revision: Long,
        val lxId: String,
        val lxUpdatedAt: Long,
        val allowCrossFallback: Boolean,
        val targetSourceId: String = "",
    )

    private data class Entry(val url: String, val expiresAtMs: Long)

    private val revision = AtomicLong(1L)
    private val entries = ConcurrentHashMap<Key, Entry>()

    fun currentRevision(): Long = revision.get()

    fun bumpRevision(): Long {
        val next = revision.incrementAndGet()
        entries.clear()
        return next
    }

    fun invalidateTrack(trackId: String) {
        revision.incrementAndGet()
        entries.keys.removeIf { it.trackId == trackId }
    }

    fun clear() {
        revision.incrementAndGet()
        entries.clear()
    }

    fun get(key: Key, nowMs: Long = System.currentTimeMillis()): String? {
        if (key.revision != revision.get()) return null
        val cached = entries[key] ?: return null
        if (cached.expiresAtMs <= nowMs) {
            entries.remove(key, cached)
            return null
        }
        return cached.url
    }

    /** 仅当请求发起时捕获的修订号仍等于当前修订号时允许写回，阻止旧异步请求回填脏缓存。 */
    fun put(key: Key, url: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (url.isBlank() || key.revision != revision.get()) return false
        entries[key] = Entry(url, nowMs + ttlMs)
        if (entries.size > maxEntries) {
            entries.entries.removeIf { it.value.expiresAtMs <= nowMs || it.key.revision != revision.get() }
        }
        return true
    }

    fun size(): Int = entries.size
}

/** 校验指定音源配置当前是否已启用且具备下载能力（不含改写曲目自身 downloadable 标记）。 */
internal fun canSourceDownload(sources: MusicSourceSelection, cfg: MusicSourceConfig?): Boolean {
    if (cfg == null) return false
    if (cfg.isOpenExtension || cfg.isMusicFreePlugin) return sources.isBuiltinEnabled(cfg.id)
    if (!cfg.isBuiltin) {
        return cfg.downloadPath != null &&
            cfg.id !in sources.disabledUnlockedBuiltins &&
            sources.configs.any { it.id == cfg.id && it.origin == cfg.origin }
    }
    return OnlineMusicSources.canResolveChannel(sources, cfg)
}

/**
 * 统一判断原曲目是否允许直接向原源发起下载请求（评审 22/25/27）：
 * - 显式禁止下载（`track.downloadable == false`）的曲目一律返回 false，原源请求数必须为 0，严禁改写为允许；
 * - 原曲目所属来源已被停用、删除或无 `downloadPath` 时返回 false。
 */
internal fun canAttemptPrimaryDownload(
    track: Track,
    originCfg: MusicSourceConfig?,
    sources: MusicSourceSelection,
): Boolean {
    if (track.source == TrackSource.Local || !track.downloadable) return false
    if (originCfg == null) return false
    return canSourceDownload(sources, originCfg)
}

/**
 * 校验跨源或指定目标音源匹配到的候选曲目是否允许下载：
 * 候选自身必须 `downloadable == true`、目标来源当前已启用且可下载、且与原曲通过同录音校验。
 */
internal fun canDownloadMatchedCandidate(
    targetTrack: Track,
    candidate: Track,
    candidateCfg: MusicSourceConfig?,
    sources: MusicSourceSelection,
): Boolean {
    if (!canAttemptPrimaryDownload(candidate, candidateCfg, sources)) return false
    if (candidate.id == targetTrack.id) return true
    return OnlineMusicSources.sameRecording(targetTrack, candidate) ||
        OnlineMusicSources.pickBestSameTrack(targetTrack, listOf(candidate)) != null
}

/**
 * 统一菜单/入队/重试前置验权：
 * - 指定 `targetSourceId` 时，目标源必须当前启用且可下载；
 * - 显式指定异源 `downloadFrom` 时，必须通过候选验权与同录音匹配；
 * - 默认路径优先校验原源权限，若原源不可下载则仅在用户明确允许 `allowCrossFallback` 且存在其他可下载源时放行。
 */
internal fun canEnqueueAuthorizedDownload(
    track: Track,
    downloadFrom: Track,
    sources: MusicSourceSelection,
    allowCrossFallback: Boolean,
    targetSourceId: String?,
): Boolean {
    if (track.source == TrackSource.Local) return false
    if (targetSourceId != null) {
        val targetCfg = sources.activeSearchSources.firstOrNull { it.id == targetSourceId }
        if (!canSourceDownload(sources, targetCfg)) return false
        val originCfg = OnlineMusicSources.sourceOfTrack(sources, downloadFrom)
        return if (originCfg?.id == targetCfg?.id) {
            canDownloadMatchedCandidate(track, downloadFrom, targetCfg, sources)
        } else {
            true
        }
    }
    if (downloadFrom.id != track.id) {
        val fromCfg = OnlineMusicSources.sourceOfTrack(sources, downloadFrom)
        return canDownloadMatchedCandidate(track, downloadFrom, fromCfg, sources)
    }
    val originCfg = OnlineMusicSources.sourceOfTrack(sources, track)
    if (canAttemptPrimaryDownload(track, originCfg, sources)) return true
    return allowCrossFallback && sources.activeSearchSources.any { cfg ->
        cfg.id != originCfg?.id && canSourceDownload(sources, cfg)
    }
}
