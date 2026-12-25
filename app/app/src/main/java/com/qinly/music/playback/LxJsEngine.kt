package com.qinly.music.playback

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.LxSourceEntry
import com.qinly.music.data.LxSourceStore
import com.qinly.music.data.PresetResolver
import com.qinly.music.data.Track
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 洛雪 JS 初始化结果（包含脚本通过 EVENT_NAMES.inited 上报的平台、动作与音质）。 */
internal data class LxInitReport(
    val ok: Boolean,
    val platforms: List<String> = emptyList(),
    val qualities: Map<String, List<String>> = emptyMap(),
    val actions: List<String> = emptyList(),
    val error: String? = null,
)

/** 每次新建 WebView 都有自己的等待队列，脚本内部的 HTTP 请求编号会从头开始。 */
internal class LxPage(val id: String, val hash: String, val generation: Int, val online: () -> Boolean) {
    val initialized = CompletableDeferred<LxInitReport>()
    val pendingCalls = ConcurrentHashMap<String, CompletableDeferred<String?>>()
    val activeHttp = ConcurrentHashMap<String, HttpURLConnection>()
    var offlineJob: Job? = null
    @Volatile var ready: LxInitReport? = null
        private set
    @Volatile var closed = false
        private set

    fun isCurrent(page: LxPage?, ticket: Int): Boolean =
        page === this && !closed && generation == ticket && online()

    @Synchronized
    fun finish(report: LxInitReport) {
        if (closed || initialized.isCompleted) return
        ready = report.takeIf { it.ok }
        initialized.complete(report)
    }

    @Synchronized
    fun close(reason: String = "released") {
        closed = true
        ready = null
        offlineJob?.cancel()
        initialized.complete(LxInitReport(false, error = reason))
        pendingCalls.values.forEach { it.complete(null) }
        pendingCalls.clear()
        activeHttp.values.forEach { runCatching { it.disconnect() } }
        activeHttp.clear()
    }
}

/**
 * 零依赖增量的洛雪自定义源（LX Music Custom Source）原生运行时。
 *
 * 使用系统隐藏 WebView 执行用户导入的 ES6+/混淆 JS 脚本，并通过 JavascriptInterface
 * 注入完整 `globalThis.lx` 桥接：
 * - `EVENT_NAMES` / `env` / `version` / `currentScriptInfo`（保留原样 `rawScript` 兼容完整性校验）
 * - `on` / `send`（捕获 `inited` 声明表与 `updateAlert`）
 * - `request`（转发至 Kotlin HttpURLConnection，无 CORS 限制，支持自定义 Header/POST/表单/取消）
 * - `utils.buffer` / `utils.crypto`（md5/aesEncrypt/rsaEncrypt/randomBytes）/ `utils.zlib`
 */
internal object LxJsEngine {
    private const val TAG = "LxJsEngine"
    private const val INIT_TIMEOUT_MS = 8_000L
    private const val CALL_TIMEOUT_MS = 12_000L
    private const val MAX_HTTP_BYTES = 2 * 1024 * 1024

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val seq = AtomicInteger(1)
    private val generation = AtomicInteger()
    private val lifecycle = LxRendererLifecycle<WebView>()

    private fun isCurrent(page: LxPage) = lifecycle.isCurrent(page, generation.get())

    private fun activeWebView(page: LxPage): WebView? = lifecycle.activeViewFor(page, generation.get())

    internal fun initTimeoutMs(id: String): Long = INIT_TIMEOUT_MS

    /** 构造标准兼容脚本 `musicInfo` 键值（纯 JVM 可测）。 */
    internal fun buildMusicInfoFields(platform: String, remoteId: String, track: Track): Map<String, Any> {
        val sec = (track.durationMs / 1000L).coerceAtLeast(0L)
        val interval = if (sec > 0) "%02d:%02d".format(sec / 60, sec % 60) else track.duration
        val fields = linkedMapOf<String, Any>(
            "id" to remoteId,
            "songmid" to remoteId,
            "mid" to remoteId,
            "rid" to remoteId,
            "name" to track.title,
            "singer" to track.artist,
            "albumName" to track.album,
            "interval" to interval,
            "duration" to sec,
            "source" to platform,
        )
        when (platform.lowercase()) {
            "kg" -> fields["hash"] = remoteId
            "mg" -> fields["copyrightId"] = remoteId
            "kw" -> {
                fields["rid"] = remoteId
                fields["songmid"] = remoteId
            }
        }
        return fields
    }

    internal fun buildMusicInfo(platform: String, remoteId: String, track: Track): JSONObject {
        val fields = buildMusicInfoFields(platform, remoteId, track)
        val meta = JSONObject()
            .put("songId", remoteId)
            .put("albumName", track.album)
            .put("picUrl", track.artworkUrl.orEmpty())
        when (platform.lowercase()) {
            "kg" -> meta.put("hash", remoteId)
            "mg" -> meta.put("copyrightId", remoteId)
        }
        val obj = JSONObject()
        fields.forEach { (k, v) -> obj.put(k, v) }
        obj.put("meta", meta)
        return obj
    }

    /** 将青律音质档位映射为洛雪 JS 尝试序列（按所选档位向下自动回退，避免无损缺档导致彻底播不了）。 */
    internal fun lxQualityCandidates(quality: Quality, supported: List<String>): List<String> {
        val preferred = when (quality) {
            Quality.LOSSLESS -> listOf("flac24bit", "flac", "320k", "192k", "128k")
            Quality.HIGH -> listOf("320k", "192k", "128k")
            Quality.NORMAL, Quality.LOW -> listOf("128k")
        }
        if (supported.isEmpty()) return preferred
        val lower = supported.associateBy { it.lowercase() }
        val matched = preferred.mapNotNull { lower[it] }
        return matched.ifEmpty { supported.take(2) }
    }

    /** 从已解析的 sources 映射构造初始化报告（纯 JVM 可测）。 */
    internal fun buildInitReport(
        status: Boolean,
        sources: Map<String, Pair<List<String>, List<String>>>,
        message: String? = null,
    ): LxInitReport {
        val platforms = mutableListOf<String>()
        val qualities = linkedMapOf<String, List<String>>()
        val actions = linkedSetOf<String>()
        sources.forEach { (rawKey, pair) ->
            val key = rawKey.trim().lowercase()
            val (actList, qList) = pair
            if (key.isNotEmpty() && (actList.isEmpty() || "musicUrl" in actList || "musicSearch" in actList)) {
                platforms.add(key)
                if (qList.isNotEmpty()) qualities[key] = qList
                actions.addAll(actList)
            }
        }
        return LxInitReport(
            ok = status && platforms.isNotEmpty(),
            platforms = platforms,
            qualities = qualities,
            actions = actions.toList().ifEmpty { listOf("musicUrl") },
            error = if (!status) message?.ifBlank { "Script init returned false" } ?: "Script init returned false" else null,
        )
    }

    /** 解析脚本 `inited` 事件上报的 JSON 载荷。 */
    internal fun parseInitPayload(jsonText: String): LxInitReport {
        return try {
            val root = JSONObject(jsonText)
            val status = root.optBoolean("status", true)
            val sourcesObj = root.optJSONObject("sources")
            val map = linkedMapOf<String, Pair<List<String>, List<String>>>()
            if (sourcesObj != null) {
                val keys = sourcesObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val item = sourcesObj.optJSONObject(key) ?: continue
                    val actArr = item.optJSONArray("actions")
                    val actList = if (actArr != null) {
                        (0 until actArr.length()).mapNotNull { actArr.optString(it).takeIf(String::isNotBlank) }
                    } else emptyList()
                    val qArr = item.optJSONArray("qualitys")
                    val qList = if (qArr != null) {
                        (0 until qArr.length()).mapNotNull { qArr.optString(it).takeIf(String::isNotBlank) }
                    } else emptyList()
                    map[key] = actList to qList
                }
            }
            buildInitReport(status, map, root.optString("message"))
        } catch (e: Exception) {
            LxInitReport(ok = false, error = e.message)
        }
    }

    /** 同一份脚本共享初始化；调用方取消等待时，下一次请求仍可复用进行中的初始化。 */
    suspend fun ensureLoaded(
        context: Context,
        entry: LxSourceEntry,
        rawScript: String,
        forceReload: Boolean = false,
    ): LxInitReport {
        val page = loadPage(context, entry, rawScript, forceReload)
            ?: return LxInitReport(false, error = "unavailable")
        val report = page.initialized.await()
        return if (!report.ok || isCurrent(page)) report else LxInitReport(false, error = "released")
    }

    private suspend fun loadPage(
        context: Context,
        entry: LxSourceEntry,
        rawScript: String,
        forceReload: Boolean = false,
    ): LxPage? {
        val app = context.applicationContext
        val ticket = generation.get()
        if (AppPrefs.offlineOnly(app)) return null
        val hash = withContext(Dispatchers.Default) { md5Hex(rawScript) }
        fun reusable() = lifecycle.activePage()?.takeIf {
            !forceReload && isCurrent(it) && it.id == entry.id && it.hash == hash
        }
        reusable()?.let { return it }
        val html = withContext(Dispatchers.Default) {
            val info = JSONObject()
                .put("name", entry.name).put("description", entry.description).put("version", entry.version)
                .put("author", entry.author).put("homepage", entry.homepage).put("rawScript", rawScript)
            buildSandboxHtml(info.toString(), rawScript)
        }
        // 快速切源时在主线程原子换页，旧页面即刻结束等待，迟到结果只归原实例。
        return withContext(Dispatchers.Main.immediate) {
            if (ticket != generation.get() || AppPrefs.offlineOnly(app)) return@withContext null
            reusable()?.let { return@withContext it }
            closeOnMain()
            val page = LxPage(entry.id, hash, ticket) { !AppPrefs.offlineOnly(app) }
            try {
                val view = createWebViewOnMain(app, page)
                view.loadDataWithBaseURL("https://lx.qinly.local/", html, "text/html", "UTF-8", null)
            } catch (e: RuntimeException) {
                Log.w(TAG, "WebView unavailable: ${e.javaClass.simpleName}")
                if (lifecycle.activePage() === page) closeOnMain() else page.close("unavailable")
                return@withContext null
            }
            page.offlineJob = ioScope.launch {
                AppPrefs.offlineOnlyFlow(app).first { it }
                withContext(Dispatchers.Main.immediate) { if (lifecycle.activePage() === page) closeOnMain() }
            }
            ioScope.launch {
                val result = withTimeoutOrNull(initTimeoutMs(entry.id)) { page.initialized.await() }
                if (result?.ok != true) withContext(Dispatchers.Main.immediate) {
                    if (lifecycle.activePage() === page) {
                        page.finish(LxInitReport(false, error = "init timeout"))
                        if (page.ready == null) closeOnMain()
                    }
                }
            }
            page
        }
    }

    /** 取链全程绑定初始化时的实例，实际支持的通道和档位以该实例上报为准。 */
    suspend fun resolveMusicUrl(
        context: Context,
        entry: LxSourceEntry,
        platform: String,
        remoteId: String,
        track: Track,
        quality: Quality,
    ): String? {
        if (AppPrefs.offlineOnly(context)) return null
        val rawScript = withContext(Dispatchers.IO) { LxSourceStore.readScript(context, entry.id) } ?: return null
        val page = loadPage(context, entry, rawScript) ?: return null
        val wasWarm = page.ready != null
        val report = page.initialized.await()
        val channel = platform.lowercase()
        if (!isCurrent(page) || !report.ok || channel !in report.platforms || "musicUrl" !in report.actions) return null
        val musicInfo = buildMusicInfo(channel, remoteId, track)
        val candidates = lxQualityCandidates(quality, report.qualities[channel].orEmpty())
        suspend fun tryAllTiers(): String? {
            for (tier in candidates) {
                if (!isCurrent(page)) return null
                val info = JSONObject().put("type", tier).put("musicInfo", musicInfo)
                val url = invokeAction(page, channel, "musicUrl", info)
                    ?.trim()
                    ?.takeIf { candidate ->
                        QinlyHttp.validateUrl(candidate, allowHttp = true, allowPrivateHosts = false) == null
                    }
                if (url != null) return url
            }
            return null
        }
        tryAllTiers()?.let { return it }
        if (!wasWarm && isCurrent(page)) {
            delay(250)
            return tryAllTiers()
        }
        return null
    }

    suspend fun invokeAction(source: String, action: String, info: JSONObject): String? =
        lifecycle.activePage()?.let { invokeAction(it, source, action, info) }

    private suspend fun invokeAction(page: LxPage, source: String, action: String, info: JSONObject): String? {
        if (!isCurrent(page) || page.ready == null) return null
        val callId = "c_${seq.getAndIncrement()}"
        val deferred = CompletableDeferred<String?>()
        val payload = JSONObject()
            .put("callId", callId)
            .put("source", source)
            .put("action", action)
            .put("info", info)
            .toString()
        val js = "window.__qinlyInvoke && window.__qinlyInvoke(${JSONObject.quote(payload)});"
        page.pendingCalls[callId] = deferred
        return try {
            mainHandler.post {
                val view = activeWebView(page)
                if (view == null) deferred.complete(null)
                else if (page.pendingCalls[callId] === deferred) view.evaluateJavascript(js, null)
            }
            withTimeoutOrNull(CALL_TIMEOUT_MS) { deferred.await() }?.takeIf { isCurrent(page) }
        } finally {
            page.pendingCalls.remove(callId)
        }
    }

    fun release() {
        generation.incrementAndGet()
        mainHandler.post { if (lifecycle.activePage()?.generation != generation.get()) closeOnMain() }
    }

    private fun closeOnMain() {
        val slot = lifecycle.detachActive() ?: return
        slot.page.close()
        if (slot.markDestroyed()) {
            val view = slot.view
            view.stopLoading()
            view.removeJavascriptInterface("QinlyBridge")
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebViewOnMain(appContext: Context, page: LxPage): WebView {
        val wv = WebView(appContext)
        val slot = lifecycle.activate(page, wv)
        wv.apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            settings.blockNetworkLoads = true
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                    if (msg.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        Log.w(TAG, "JS error at line ${msg.lineNumber()}")
                    }
                    return true
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                webViewClient = RendererGoneWebViewClient(slot)
            }
            addJavascriptInterface(Bridge(page), "QinlyBridge")
        }
        return wv
    }

    /** 渲染进程崩溃或系统回收时仅清理回调对应实例；子类与调用点受 API 26 守卫。 */
    private fun handleRendererGone(slot: LxRendererSlot<WebView>, didCrash: Boolean) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { handleRendererGone(slot, didCrash) }
            return
        }
        // 并发：主线程串行清理回调所属槽位，旧代回调不会清除新页，等待者由 page.close 立即结束。
        val wasActive = lifecycle.onRendererGone(slot, didCrash) { goneSlot ->
            val view = goneSlot.view
            runCatching {
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
            }.onFailure { e ->
                Log.w(TAG, "WebView destroy failed: ${e.javaClass.simpleName}")
            }
        }
        Log.w(TAG, "WebView renderer gone crash=$didCrash active=$wasActive")
    }

    @TargetApi(Build.VERSION_CODES.O)
    private class RendererGoneWebViewClient(private val slot: LxRendererSlot<WebView>) : WebViewClient() {
        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
            // 并发：按槽位定位失效 WebView 并转主线程销毁，已接管则必须返回 true。
            if (view != null && view !== slot.view) {
                Log.w(TAG, "WebView renderer gone view mismatch")
            }
            handleRendererGone(slot, detail?.didCrash() == true)
            return true
        }
    }

    private class Bridge(private val page: LxPage) {
        @JavascriptInterface
        fun onInit(payloadJson: String) {
            if (isCurrent(page)) page.finish(parseInitPayload(payloadJson))
        }

        @JavascriptInterface
        fun onCallResult(callId: String, ok: Boolean, value: String) {
            val d = page.pendingCalls.remove(callId) ?: return
            d.complete(if (isCurrent(page) && ok && value.isNotBlank()) value else null)
        }

        @JavascriptInterface
        fun httpRequest(reqId: String, url: String, optionsJson: String) {
            if (!isCurrent(page)) return
            ioScope.launch {
                if (!isCurrent(page)) return@launch
                val response = LxHttpBridge.executeHttpJson(page, reqId, url, optionsJson, ::isCurrent)
                val js = "window.__qinlyHttpDone && window.__qinlyHttpDone(${JSONObject.quote(reqId)}, ${JSONObject.quote(response)});"
                mainHandler.post { activeWebView(page)?.evaluateJavascript(js, null) }
            }
        }

        @JavascriptInterface
        fun httpCancel(reqId: String) {
            page.activeHttp.remove(reqId)?.let { runCatching { it.disconnect() } }
        }

        @JavascriptInterface
        fun md5(text: String): String = md5Hex(text)

        @JavascriptInterface
        fun randomBytesBase64(size: Int): String {
            val bytes = ByteArray(size.coerceIn(1, 1024))
            SecureRandom().nextBytes(bytes)
            return Base64.encodeToString(bytes, Base64.NO_WRAP)
        }

        @JavascriptInterface
        fun aesEncryptBase64(dataB64: String, mode: String, keyB64: String, ivB64: String): String {
            return runCatching {
                val data = Base64.decode(dataB64, Base64.DEFAULT)
                val key = Base64.decode(keyB64, Base64.DEFAULT)
                val isEcb = mode.contains("ecb", ignoreCase = true)
                val transform = if (isEcb) "AES/ECB/PKCS5Padding" else "AES/CBC/PKCS5Padding"
                val cipher = Cipher.getInstance(transform)
                val keySpec = SecretKeySpec(key, "AES")
                if (isEcb) cipher.init(Cipher.ENCRYPT_MODE, keySpec)
                else cipher.init(Cipher.ENCRYPT_MODE, keySpec, IvParameterSpec(Base64.decode(ivB64, Base64.DEFAULT)))
                Base64.encodeToString(cipher.doFinal(data), Base64.NO_WRAP)
            }.getOrDefault("")
        }

        @JavascriptInterface
        fun rsaEncryptBase64(dataB64: String, pemKey: String): String {
            return runCatching {
                val cleanKey = pemKey
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replace(Regex("\\s+"), "")
                val pubBytes = Base64.decode(cleanKey, Base64.DEFAULT)
                val pubKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(pubBytes))
                val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, pubKey)
                Base64.encodeToString(cipher.doFinal(Base64.decode(dataB64, Base64.DEFAULT)), Base64.NO_WRAP)
            }.getOrDefault("")
        }

        @JavascriptInterface
        fun zlibInflateBase64(dataB64: String): String = runCatching {
            val input = Base64.decode(dataB64, Base64.DEFAULT)
            val inflater = Inflater()
            inflater.setInput(input)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0) break
                out.write(buf, 0, n)
            }
            inflater.end()
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }.getOrDefault("")

        @JavascriptInterface
        fun zlibDeflateBase64(dataB64: String): String = runCatching {
            val input = Base64.decode(dataB64, Base64.DEFAULT)
            val deflater = Deflater()
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n == 0) break
                out.write(buf, 0, n)
            }
            deflater.end()
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }.getOrDefault("")
    }

    /** 兼容既有测试委托，实际实现已拆至 [LxHttpBridge]。 */
    internal fun sanitizeHeaderName(raw: String): String = LxHttpBridge.sanitizeHeaderName(raw)

    internal fun sanitizeHeaderValue(raw: String): String = LxHttpBridge.sanitizeHeaderValue(raw)

    private fun md5Hex(text: String): String =
        MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /** 构建注入 `globalThis.lx` 运行环境的沙箱 HTML。脚本通过 JSON 字符串安全传入，避免闭合标签逃逸。 */
    private fun buildSandboxHtml(scriptInfoJson: String, rawScript: String): String {
        val safeInfo = JSONObject.quote(scriptInfoJson)
        val safeScript = JSONObject.quote(rawScript)
        return """
            <!doctype html><html><head><meta charset="utf-8"></head><body><script>
            (function(){
              const _handlers = {};
              const _httpCbs = {};
              let _httpSeq = 1;
              const _info = JSON.parse($safeInfo);
              function toBytes(input, enc) {
                if (input instanceof Uint8Array) return input;
                if (Array.isArray(input)) return new Uint8Array(input);
                if (input && input.type === 'Buffer' && Array.isArray(input.data)) return new Uint8Array(input.data);
                const str = String(input == null ? '' : input);
                const e = String(enc || 'utf-8').toLowerCase();
                if (e === 'base64') {
                  const bin = atob(str); const out = new Uint8Array(bin.length);
                  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
                  return out;
                }
                if (e === 'hex') {
                  const clean = str.replace(/[^0-9a-fA-F]/g, '');
                  const out = new Uint8Array(Math.floor(clean.length / 2));
                  for (let i = 0; i < out.length; i++) out[i] = parseInt(clean.substr(i * 2, 2), 16);
                  return out;
                }
                return new TextEncoder().encode(str);
              }
              function bytesToStr(buf, fmt) {
                const bytes = toBytes(buf);
                const f = String(fmt || 'utf-8').toLowerCase();
                if (f === 'hex') return Array.from(bytes).map(b => b.toString(16).padStart(2, '0')).join('');
                if (f === 'base64') {
                  let bin = ''; for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
                  return btoa(bin);
                }
                return new TextDecoder('utf-8').decode(bytes);
              }
              const _bufUtil = {
                from: (input, enc) => toBytes(input, enc),
                bufToString: (buf, fmt) => bytesToStr(buf, fmt),
              };
              if (typeof globalThis.Buffer === 'undefined') {
                globalThis.Buffer = {
                  isBuffer: (x) => x instanceof Uint8Array,
                  from: (input, enc) => toBytes(input, enc),
                };
              }
              const _cryptoUtil = {
                md5: (s) => QinlyBridge.md5(String(s == null ? '' : s)),
                randomBytes: (n) => toBytes(QinlyBridge.randomBytesBase64(Number(n) || 16), 'base64'),
                aesEncrypt: (buf, mode, key, iv) => toBytes(
                  QinlyBridge.aesEncryptBase64(bytesToStr(buf, 'base64'), String(mode || 'aes-128-cbc'), bytesToStr(key, 'base64'), bytesToStr(iv || '', 'base64')),
                  'base64'
                ),
                rsaEncrypt: (buf, key) => toBytes(QinlyBridge.rsaEncryptBase64(bytesToStr(buf, 'base64'), String(key || '')), 'base64'),
              };
              const _zlibUtil = {
                inflate: (buf) => Promise.resolve(toBytes(QinlyBridge.zlibInflateBase64(bytesToStr(buf, 'base64')), 'base64')),
                deflate: (buf) => Promise.resolve(toBytes(QinlyBridge.zlibDeflateBase64(bytesToStr(buf, 'base64')), 'base64')),
              };
              globalThis.lx = {
                EVENT_NAMES: { request: 'request', inited: 'inited', updateAlert: 'updateAlert' },
                env: 'mobile',
                version: '2.0.0',
                currentScriptInfo: _info,
                utils: { buffer: _bufUtil, crypto: _cryptoUtil, zlib: _zlibUtil },
                on: function(ev, fn) { _handlers[ev] = fn; },
                send: function(ev, data) {
                  if (ev === 'inited') {
                    try { QinlyBridge.onInit(JSON.stringify(data || {})); } catch (e) {}
                  }
                  return Promise.resolve();
                },
                request: function(url, options, callback) {
                  let opts = options;
                  let cb = callback;
                  if (typeof opts === 'function') { cb = opts; opts = {}; }
                  const id = 'r_' + (_httpSeq++);
                  _httpCbs[id] = cb;
                  try {
                    QinlyBridge.httpRequest(id, String(url), JSON.stringify(opts || {}));
                  } catch (e) {
                    delete _httpCbs[id];
                    if (typeof cb === 'function') cb(e, null, null);
                  }
                  return function cancel() {
                    delete _httpCbs[id];
                    try { QinlyBridge.httpCancel(id); } catch (_) {}
                  };
                }
              };
              window.__qinlyHttpDone = function(id, resJson) {
                const cb = _httpCbs[id];
                delete _httpCbs[id];
                if (typeof cb !== 'function') return;
                try {
                  const r = JSON.parse(resJson);
                  if (r.error) { cb(new Error(r.error), null, null); return; }
                  let body = r.raw || '';
                  const trimmed = body.trim();
                  if ((trimmed.startsWith('{') && trimmed.endsWith('}')) || (trimmed.startsWith('[') && trimmed.endsWith(']'))) {
                    try { body = JSON.parse(trimmed); } catch (_) {}
                  }
                  const resp = { statusCode: r.statusCode, statusMessage: r.statusMessage, headers: r.headers || {}, body: body, raw: r.raw || '' };
                  cb(null, resp, body);
                } catch (e) { cb(e, null, null); }
              };
              window.__qinlyInvoke = function(payloadJson) {
                let p;
                try { p = JSON.parse(payloadJson); } catch (e) { return; }
                const fn = _handlers['request'];
                if (typeof fn !== 'function') { QinlyBridge.onCallResult(p.callId, false, ''); return; }
                Promise.resolve().then(() => fn({ source: p.source, action: p.action, info: p.info })).then(
                  res => {
                    const out = typeof res === 'string' ? res : (res && typeof res === 'object' ? JSON.stringify(res) : '');
                    QinlyBridge.onCallResult(p.callId, !!out, out);
                  },
                  () => QinlyBridge.onCallResult(p.callId, false, '')
                );
              };
              try {
                const runner = new Function($safeScript);
                runner();
              } catch (e) {
                QinlyBridge.onInit(JSON.stringify({ status: false, message: String(e && e.message || e) }));
              }
            })();
            </script></body></html>
        """.trimIndent()
    }
}
