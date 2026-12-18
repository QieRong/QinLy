package com.qinly.music.playback

import android.util.Log
import com.qinly.music.data.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.coroutineContext

/**
 * 候选池熔断器：按候选节点独立统计连续失败次数，
 * 连续失败达到阈值（默认 2 次）即跳过该候选指定冷却时长（默认 60s），到期自动恢复试探。
 */
internal class CandidatePoolCircuitBreaker(
    private val candidates: List<String>,
    private val failureThreshold: Int = DEFAULT_FAILURE_THRESHOLD,
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onLog: (String) -> Unit = {},
) {
    private data class EntryState(
        var consecutiveFailures: Int = 0,
        var openUntilMs: Long = 0L,
    )

    private val lock = Any()
    private val states = mutableMapOf<String, EntryState>()

    /** 快速连续请求时通过同一把锁原子读写状态，防止并发误重置或漏熔断。 */
    fun isSkipped(candidate: String): Boolean = synchronized(lock) {
        val state = states[candidate] ?: return false
        if (state.openUntilMs <= 0L) return false
        val now = clock()
        if (now < state.openUntilMs) {
            true
        } else {
            // 冷却到期，恢复可用状态允许重新试探。
            state.openUntilMs = 0L
            state.consecutiveFailures = 0
            onLog("circuit recovered: $candidate")
            false
        }
    }

    fun recordSuccess(candidate: String) = synchronized(lock) {
        val state = states.getOrPut(candidate) { EntryState() }
        state.consecutiveFailures = 0
        state.openUntilMs = 0L
    }

    /** 记录一次失败；若触发熔断则返回 true。 */
    fun recordFailure(candidate: String): Boolean = synchronized(lock) {
        val state = states.getOrPut(candidate) { EntryState() }
        state.consecutiveFailures += 1
        if (state.consecutiveFailures >= failureThreshold) {
            state.openUntilMs = clock() + cooldownMs
            state.consecutiveFailures = 0
            onLog("circuit opened (${cooldownMs}ms): $candidate")
            true
        } else {
            false
        }
    }

    suspend fun resolve(attempt: suspend (candidate: String) -> String?): String? {
        for (candidate in candidates) {
            coroutineContext.ensureActive()
            if (isSkipped(candidate)) continue
            val result = try {
                attempt(candidate)
            } catch (e: CancellationException) {
                // 主动取消不视为节点故障，保持原计数与熔断状态。
                throw e
            } catch (e: Exception) {
                onLog("candidate failed ($candidate): ${e.javaClass.simpleName}: ${e.message}")
                null
            }
            if (result != null) {
                recordSuccess(candidate)
                return result
            }
            recordFailure(candidate)
        }
        return null
    }

    fun reset() = synchronized(lock) {
        states.clear()
    }

    companion object {
        const val DEFAULT_FAILURE_THRESHOLD = 2
        const val DEFAULT_COOLDOWN_MS = 60_000L
    }
}

/**
 * 音悦中转兜底：把酷我 rid 交给第三方中转换直链。
 *
 * 只在 KuwoSource 拿不到直链时调用，主链路与缓存策略都不动。
 * 采用「候选池 + 熔断」：单节点连续 2 次失败熔断 60 秒自动跳过，到期恢复试探；
 * 全部节点不可用或熔断时立刻返回 null，交给上层失败态。
 */
internal object YinyueSource : MusicLinkProvider {

    private const val TAG = "YinyueSource"

    /**
     * 中转兜底总开关（默认关闭）。
     * 候选节点全死时，熔断器只能跳过第二次之后的请求；总开关关闭可避免冷启动首曲
     * 连续撞击三条候选超时（2.5s × 3 = 7.5s）。替换可用节点后置 true 即可启用。
     */
    @Volatile
    internal var ENABLED: Boolean = false

    /** 播放路径要快：单档 2.5s，三档全超时也在 8s 内收口。 */
    private const val PLAY_TIMEOUT_MS = 2500
    /** 下载路径可以慢：单档 6s，留给大文件和弱网。 */
    private const val DOWNLOAD_TIMEOUT_MS = 6000
    private const val UA = "okhttp/4.12.0"

    /**
     * 自有中转候选池（公开仓库已脱敏置空，保持三条以内控制首次失败耗时）。
     * 需启用自建受控 HTTPS 中转时，在此填入端点基址并将 ENABLED 置为 true。
     */
    internal val CHAIN: List<String> = emptyList()

    private val kuwoPool = CandidatePoolCircuitBreaker(
        candidates = CHAIN,
        onLog = ::logWarn,
    )

    private val kugouPool = CandidatePoolCircuitBreaker(
        candidates = emptyList(),
        onLog = ::logWarn,
    )

    /** 档位到中转参数的映射：LOW → &br=128，NORMAL → 无附加参数（服务端默认），HIGH → &br=320，LOSSLESS → &br=320&flac=1。 */
    internal fun suffix(quality: Quality): String = when (quality) {
        Quality.LOW -> "&br=128"
        Quality.NORMAL -> ""
        Quality.HIGH -> "&br=320"
        Quality.LOSSLESS -> "&br=320&flac=1"
    }

    override suspend fun playUrl(id: String, quality: Quality): String? =
        resolveKuwoUrl(id, quality, PLAY_TIMEOUT_MS)

    override suspend fun downloadUrl(id: String, quality: Quality): String? =
        resolveKuwoUrl(id, quality, DOWNLOAD_TIMEOUT_MS)

    private suspend fun resolveKuwoUrl(id: String, quality: Quality, timeoutMs: Int): String? {
        if (!ENABLED) return null
        return withContext(Dispatchers.IO) {
            try {
                val rid = id.removePrefix("kuwo:").takeIf { it.isNotEmpty() } ?: return@withContext null
                val encoded = URLEncoder.encode(rid, "UTF-8") + suffix(quality)
                kuwoPool.resolve { base ->
                    ensureActive()
                    get(base + encoded, timeoutMs)?.let(::extractUrl)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logError("playUrl", e)
                null
            }
        }
    }

    suspend fun fromTrack(track: Track, quality: Quality = Quality.NORMAL): String? =
        playUrl(track.id, quality)

    suspend fun kugouUrl(hash: String): String? {
        if (!ENABLED) return null
        return withContext(Dispatchers.IO) {
            try {
                val encoded = URLEncoder.encode(hash, "UTF-8")
                kugouPool.resolve { base ->
                    ensureActive()
                    get(base + encoded, DOWNLOAD_TIMEOUT_MS)?.let(::extractUrl)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logError("kugouUrl", e)
                null
            }
        }
    }

    private fun extractUrl(body: String): String? {
        val text = body.trim()
        if (text.startsWith("http") && !text.contains(' ')) return text
        return try {
            val json = JSONObject(text)
            val candidates = listOf(
                json.optString("url"),
                json.optString("data"),
                json.optJSONObject("data")?.optString("url").orEmpty(),
            )
            candidates.firstOrNull { it.startsWith("http") }
                ?: Regex("https?://[^\\s\"']+").find(text)?.value
        } catch (e: Exception) {
            logError("extractUrl", e)
            Regex("https?://[^\\s\"']+").find(text)?.value
        }
    }

    private fun get(url: String, timeoutMs: Int = DOWNLOAD_TIMEOUT_MS): String? {
        var conn: HttpURLConnection? = null
        return try {
            val request = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", UA)
            }
            conn = request
            if (request.responseCode == 200) {
                request.inputStream.bufferedReader().use { it.readText() }
            } else {
                request.errorStream?.close()
                null
            }
        } catch (e: Exception) {
            logError("get", e)
            null
        } finally {
            conn?.disconnect()
        }
    }

    /** 异常日志：真机走 Logcat，纯 JVM 单测无 android.util.Log 实现时回落标准错误避免抛错。 */
    private fun logError(stage: String, e: Throwable) {
        val msg = "$stage failed: ${e.javaClass.simpleName}: ${e.message}"
        runCatching { Log.w(TAG, msg, e) }.onFailure { System.err.println("$TAG: $msg") }
    }

    private fun logWarn(msg: String) {
        runCatching { Log.w(TAG, msg) }.onFailure { System.err.println("$TAG: $msg") }
    }
}
