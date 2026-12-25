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
import com.qinly.music.data.BackupJson
import com.qinly.music.data.MusicFreePluginEntry
import com.qinly.music.data.MusicFreeStore
import com.qinly.music.data.Track
import com.qinly.music.data.TrackSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 扩展插件初始化探测报告。 */
internal data class MusicFreeInitReport(
    val ok: Boolean,
    val platform: String = "",
    val version: String = "",
    val canSearch: Boolean = false,
    val canGetMedia: Boolean = false,
    val error: String? = null,
)

/**
 * 轻量零依赖的 MusicFree CommonJS 插件原生运行时：
 * - 复用系统隐藏 WebView（`blockNetworkLoads = true`），所有 `fetch` 与 `axios` 请求统一经
 *   [LxHttpBridge] 走 [QinlyHttp] 私网/环回拦截与仅离线硬阻断；
 * - 注入最小完备标准依赖：`fetch`、`axios`、`crypto-js`、`big-integer`、`qs`、`he`、`dayjs`、
 *   基于原生 `DOMParser` 的 `cheerio` 及 `buffer`；
 * - 内存缓存原始 `musicItem` 载荷，供 `getMediaSource(item, quality)` 无损透传插件私有字段。
 */
internal object MusicFreeJsEngine {
    private const val TAG = "MusicFreeJsEngine"
    private const val INIT_TIMEOUT_MS = 10_000L
    private const val CALL_TIMEOUT_MS = 14_000L
    private const val MAX_ITEM_CACHE = 400

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val seq = AtomicInteger(1)
    private val generation = AtomicInteger()
    private val lifecycle = LxRendererLifecycle<WebView>()
    private val rawItemCache = ConcurrentHashMap<String, String>()
    private val mediaHeaderCache = ConcurrentHashMap<String, Map<String, String>>()
    private val allowedMediaHeaders = setOf("referer", "user-agent", "origin")

    internal fun headersForMediaUrl(url: String): Map<String, String> =
        mediaHeaderCache[url].orEmpty()

    private fun isCurrent(page: LxPage) = lifecycle.isCurrent(page, generation.get())
    private fun activeWebView(page: LxPage): WebView? = lifecycle.activeViewFor(page, generation.get())

    internal fun qualityOrder(quality: Quality): List<String> = when (quality) {
        Quality.LOSSLESS -> listOf("super", "high", "standard", "low")
        Quality.HIGH -> listOf("high", "standard", "low")
        Quality.NORMAL -> listOf("standard", "low", "high")
        Quality.LOW -> listOf("low", "standard")
    }

    /** 将插件返回的 search 结果 JSON 解析为青律标准曲目分页（纯 JVM 可测，零 `org.json`）。 */
    @Suppress("UNCHECKED_CAST")
    internal fun parseSearchResponse(pluginId: String, jsonText: String, currentPage: Int): MusicSearchPage? {
        val root = BackupJson.parseObject(jsonText) ?: return null
        val rawData = root["data"] as? List<*> ?: return null
        val isEnd = (root["isEnd"] as? Boolean) ?: (rawData.isEmpty())
        val tracks = ArrayList<Track>(rawData.size)
        for (item in rawData) {
            val map = item as? Map<String, Any?> ?: continue
            val rawId = map["id"]?.toString()?.trim()?.takeIf(String::isNotEmpty) ?: continue
            val title = (map["title"] as? String)?.trim()?.takeIf(String::isNotEmpty) ?: continue
            val artist = (map["artist"] as? String)?.trim().orEmpty()
            val album = (map["album"] as? String)?.trim().orEmpty()
            val durSec = (map["duration"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
            val durMs = if (durSec > 10_000L) durSec else durSec * 1000L
            val durText = if (durMs > 0L) "%d:%02d".format(Locale.ROOT, durMs / 60_000L, (durMs / 1000L) % 60L) else ""
            val artwork = (map["artwork"] as? String)?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            val fullId = MusicFreeStore.trackId(pluginId, rawId) ?: continue
            if (rawItemCache.size > MAX_ITEM_CACHE) rawItemCache.clear()
            rawItemCache[fullId] = BackupJson.stringify(map, pretty = false)
            tracks += Track(
                id = fullId,
                title = title,
                artist = artist,
                album = album,
                duration = durText,
                durationMs = durMs,
                source = TrackSource.Imported,
                artworkUrl = artwork,
                downloadable = true,
            )
        }
        return MusicSearchPage(tracks = tracks, nextPage = if (isEnd || tracks.isEmpty()) null else currentPage + 1)
    }

    /** 解析 `getMediaSource` 返回 JSON（含防盗链白名单头），并经 `QinlyHttp.validateUrl` 拦截私网/非法链接。 */
    @Suppress("UNCHECKED_CAST")
    internal fun parseMediaResponse(jsonText: String): String? {
        val root = BackupJson.parseObject(jsonText) ?: return null
        val url = (root["url"] as? String)?.trim().orEmpty()
        if (url.isEmpty()) return null
        if (QinlyHttp.validateUrl(url, allowHttp = true, allowPrivateHosts = false) != null) return null
        val rawHeaders = root["headers"] as? Map<String, Any?>
        if (!rawHeaders.isNullOrEmpty()) {
            val safe = linkedMapOf<String, String>()
            for ((k, v) in rawHeaders) {
                val cleanName = LxHttpBridge.sanitizeHeaderName(k) ?: continue
                if (cleanName.lowercase(Locale.ROOT) !in allowedMediaHeaders) continue
                val cleanVal = LxHttpBridge.sanitizeHeaderValue(v?.toString().orEmpty()) ?: continue
                safe[cleanName] = cleanVal
            }
            if (safe.isNotEmpty()) {
                if (mediaHeaderCache.size > 128) mediaHeaderCache.clear()
                mediaHeaderCache[url] = safe
            }
        }
        return url
    }

    /** 解析 `getLyric` 返回的原始 LRC 歌词文本（纯 JVM 可测）。 */
    internal fun parseLyricResponse(jsonText: String): String? {
        val root = BackupJson.parseObject(jsonText) ?: return null
        return (root["rawLRC"] as? String)?.trim()?.takeIf(String::isNotEmpty)
            ?: (root["translation"] as? String)?.trim()?.takeIf(String::isNotEmpty)
    }

    /** 解析插件初始化回调 JSON（纯 JVM 可测）。 */
    internal fun parseInitReport(jsonText: String): MusicFreeInitReport {
        val root = BackupJson.parseObject(jsonText) ?: return MusicFreeInitReport(false, error = "invalid_init")
        val ok = (root["ok"] as? Boolean) == true
        val canSearch = (root["canSearch"] as? Boolean) == true
        val canGetMedia = (root["canGetMedia"] as? Boolean) == true
        return MusicFreeInitReport(
            ok = ok && canSearch && canGetMedia,
            platform = (root["platform"] as? String).orEmpty(),
            version = (root["version"] as? String).orEmpty(),
            canSearch = canSearch,
            canGetMedia = canGetMedia,
            error = (root["error"] as? String)?.takeIf(String::isNotBlank),
        )
    }

    suspend fun ensureLoaded(
        context: Context,
        entry: MusicFreePluginEntry,
        rawScript: String,
        forceReload: Boolean = false,
    ): MusicFreeInitReport {
        val page = loadPage(context, entry, rawScript, forceReload)
            ?: return MusicFreeInitReport(false, error = "unavailable")
        val init = page.initialized.await()
        return if (!init.ok || !isCurrent(page)) {
            MusicFreeInitReport(false, error = init.error ?: "init_failed")
        } else {
            MusicFreeInitReport(ok = true, platform = entry.name, version = entry.version, canSearch = true, canGetMedia = true)
        }
    }

    suspend fun search(context: Context, entry: MusicFreePluginEntry, query: String, pageIndex: Int): MusicSearchPage? {
        if (AppPrefs.offlineOnly(context) || query.isBlank()) return null
        val rawScript = withContext(Dispatchers.IO) { MusicFreeStore.readScript(context, entry.id) } ?: return null
        val page = loadPage(context, entry, rawScript) ?: return null
        val init = page.initialized.await()
        if (!isCurrent(page) || !init.ok) return null
        val args = JSONObject().put("query", query).put("page", pageIndex + 1).put("type", "music")
        val res = invoke(page, "search", args) ?: return null
        return parseSearchResponse(entry.id, res, pageIndex)
    }

    suspend fun resolveMediaUrl(
        context: Context,
        entry: MusicFreePluginEntry,
        track: Track,
        quality: Quality,
    ): String? {
        if (AppPrefs.offlineOnly(context)) return null
        val (_, remoteId) = MusicFreeStore.parseTrackId(track.id) ?: return null
        val rawScript = withContext(Dispatchers.IO) { MusicFreeStore.readScript(context, entry.id) } ?: return null
        val page = loadPage(context, entry, rawScript) ?: return null
        val init = page.initialized.await()
        if (!isCurrent(page) || !init.ok) return null
        val itemJson = rawItemCache[track.id] ?: JSONObject()
            .put("id", remoteId)
            .put("title", track.title)
            .put("artist", track.artist)
            .put("album", track.album)
            .put("duration", track.durationMs / 1000L)
            .toString()
        for (tier in qualityOrder(quality)) {
            if (!isCurrent(page)) return null
            val args = JSONObject().put("itemJson", itemJson).put("quality", tier)
            val res = invoke(page, "media", args) ?: continue
            parseMediaResponse(res)?.let { return it }
        }
        return null
    }

    suspend fun getLyric(
        context: Context,
        entry: MusicFreePluginEntry,
        track: Track,
    ): String? {
        if (AppPrefs.offlineOnly(context)) return null
        val (_, remoteId) = MusicFreeStore.parseTrackId(track.id) ?: return null
        val rawScript = withContext(Dispatchers.IO) { MusicFreeStore.readScript(context, entry.id) } ?: return null
        val page = loadPage(context, entry, rawScript) ?: return null
        val init = page.initialized.await()
        if (!isCurrent(page) || !init.ok) return null
        val itemJson = rawItemCache[track.id] ?: JSONObject()
            .put("id", remoteId)
            .put("title", track.title)
            .put("artist", track.artist)
            .put("album", track.album)
            .toString()
        val res = invoke(page, "lyric", JSONObject().put("itemJson", itemJson)) ?: return null
        return parseLyricResponse(res)
    }

    fun release() {
        generation.incrementAndGet()
        mainHandler.post { if (lifecycle.activePage()?.generation != generation.get()) closeOnMain() }
    }

    private suspend fun loadPage(
        context: Context,
        entry: MusicFreePluginEntry,
        rawScript: String,
        forceReload: Boolean = false,
    ): LxPage? {
        val app = context.applicationContext
        val ticket = generation.get()
        if (AppPrefs.offlineOnly(app)) return null
        val hash = withContext(Dispatchers.Default) { hashHex("MD5", rawScript.toByteArray(Charsets.UTF_8)) }
        fun reusable() = lifecycle.activePage()?.takeIf {
            !forceReload && isCurrent(it) && it.id == entry.id && it.hash == hash
        }
        reusable()?.let { return it }
        val html = withContext(Dispatchers.Default) { buildSandboxHtml(rawScript) }
        // 快速切换不同插件时在主线程原子换页，旧页等待立即收口。
        return withContext(Dispatchers.Main.immediate) {
            if (ticket != generation.get() || AppPrefs.offlineOnly(app)) return@withContext null
            reusable()?.let { return@withContext it }
            closeOnMain()
            val page = LxPage(entry.id, hash, ticket) { !AppPrefs.offlineOnly(app) }
            try {
                val view = createWebViewOnMain(app, page)
                view.loadDataWithBaseURL("https://mf.qinly.local/", html, "text/html", "UTF-8", null)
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
                val res = withTimeoutOrNull(INIT_TIMEOUT_MS) { page.initialized.await() }
                if (res?.ok != true) withContext(Dispatchers.Main.immediate) {
                    if (lifecycle.activePage() === page) {
                        page.finish(LxInitReport(false, error = "init_timeout"))
                        if (page.ready == null) closeOnMain()
                    }
                }
            }
            page
        }
    }

    private suspend fun invoke(page: LxPage, op: String, args: JSONObject): String? {
        if (!isCurrent(page) || page.ready == null) return null
        val callId = "mf_${seq.getAndIncrement()}"
        val deferred = CompletableDeferred<String?>()
        val payload = JSONObject().put("callId", callId).put("op", op).put("args", args).toString()
        val js = "window.__mfInvoke && window.__mfInvoke(${JSONObject.quote(payload)});"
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

    private fun closeOnMain() {
        val slot = lifecycle.detachActive() ?: return
        slot.page.close()
        if (slot.markDestroyed()) {
            slot.view.stopLoading()
            slot.view.removeJavascriptInterface("QinlyMfBridge")
            (slot.view.parent as? ViewGroup)?.removeView(slot.view)
            slot.view.destroy()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebViewOnMain(app: Context, page: LxPage): WebView {
        val wv = WebView(app)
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
                        Log.w(TAG, "MF JS error line ${msg.lineNumber()}")
                    }
                    return true
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                webViewClient = RendererClient(slot)
            }
            addJavascriptInterface(Bridge(page), "QinlyMfBridge")
        }
        return wv
    }

    @TargetApi(Build.VERSION_CODES.O)
    private class RendererClient(private val slot: LxRendererSlot<WebView>) : WebViewClient() {
        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
            mainHandler.post {
                lifecycle.onRendererGone(slot, detail?.didCrash() == true) { gone ->
                    runCatching {
                        (gone.view.parent as? ViewGroup)?.removeView(gone.view)
                        gone.view.destroy()
                    }
                }
            }
            return true
        }
    }

    private class Bridge(private val page: LxPage) {
        @JavascriptInterface
        fun onInit(reportJson: String) {
            if (!isCurrent(page)) return
            val rep = parseInitReport(reportJson)
            page.finish(LxInitReport(ok = rep.ok, platforms = listOf("mf"), actions = listOf("search", "musicUrl"), error = rep.error))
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
                val js = "window.__mfHttpDone && window.__mfHttpDone(${JSONObject.quote(reqId)}, ${JSONObject.quote(response)});"
                mainHandler.post { activeWebView(page)?.evaluateJavascript(js, null) }
            }
        }

        @JavascriptInterface
        fun hashBase64(alg: String, dataB64: String): String = runCatching {
            val bytes = Base64.decode(dataB64, Base64.DEFAULT)
            Base64.encodeToString(MessageDigest.getInstance(alg).digest(bytes), Base64.NO_WRAP)
        }.getOrDefault("")

        @JavascriptInterface
        fun hmacBase64(alg: String, dataB64: String, keyB64: String): String = runCatching {
            val mac = Mac.getInstance(alg)
            mac.init(SecretKeySpec(Base64.decode(keyB64, Base64.DEFAULT), alg))
            Base64.encodeToString(mac.doFinal(Base64.decode(dataB64, Base64.DEFAULT)), Base64.NO_WRAP)
        }.getOrDefault("")

        @JavascriptInterface
        fun aesBase64(encrypt: Boolean, mode: String, dataB64: String, keyB64: String, ivB64: String): String = runCatching {
            val ecb = mode.contains("ecb", ignoreCase = true)
            val cipher = Cipher.getInstance(if (ecb) "AES/ECB/PKCS5Padding" else "AES/CBC/PKCS5Padding")
            val op = if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE
            val key = SecretKeySpec(Base64.decode(keyB64, Base64.DEFAULT), "AES")
            if (ecb) cipher.init(op, key) else cipher.init(op, key, IvParameterSpec(Base64.decode(ivB64, Base64.DEFAULT)))
            Base64.encodeToString(cipher.doFinal(Base64.decode(dataB64, Base64.DEFAULT)), Base64.NO_WRAP)
        }.getOrDefault("")
    }

    private fun hashHex(alg: String, data: ByteArray): String =
        MessageDigest.getInstance(alg).digest(data).joinToString("") { "%02x".format(Locale.ROOT, it) }

    /** 构建注入 MusicFree CommonJS 标准依赖与安全网络桥的沙箱 HTML。 */
    private fun buildSandboxHtml(rawScript: String): String {
        val safeScript = JSONObject.quote(rawScript)
        return """
            <!doctype html><html><head><meta charset="utf-8"></head><body><script>
            (function(){
              const _http = {}; let _seq = 1;
              function b64Of(u8){let s='';for(let i=0;i<u8.length;i++)s+=String.fromCharCode(u8[i]);return btoa(s);}
              function fromB64(b){const s=atob(b||'');const u=new Uint8Array(s.length);for(let i=0;i<s.length;i++)u[i]=s.charCodeAt(i);return u;}
              function toU8(x,enc){
                if(x instanceof Uint8Array)return x;
                const s=String(x==null?'':x); const e=(enc||'utf8').toLowerCase();
                if(e==='base64')return fromB64(s);
                if(e==='hex'){const c=s.replace(/[^0-9a-fA-F]/g,'');const u=new Uint8Array(c.length>>1);for(let i=0;i<u.length;i++)u[i]=parseInt(c.substr(i*2,2),16);return u;}
                return new TextEncoder().encode(s);
              }
              function u8Str(u,enc){
                const e=(enc||'utf8').toLowerCase();
                if(e==='base64')return b64Of(u);
                if(e==='hex')return Array.from(u).map(b=>b.toString(16).padStart(2,'0')).join('');
                return new TextDecoder('utf-8').decode(u);
              }
              function bridgeHttp(url,opts){
                return new Promise((resolve,reject)=>{
                  const id='h_'+(_seq++);
                  _http[id]={resolve,reject};
                  try{QinlyMfBridge.httpRequest(id,String(url),JSON.stringify(opts||{}));}
                  catch(e){delete _http[id];reject(e);}
                });
              }
              window.__mfHttpDone=function(id,resJson){
                const cb=_http[id]; delete _http[id]; if(!cb)return;
                try{const r=JSON.parse(resJson); if(r.error)cb.reject(new Error(r.error)); else cb.resolve(r);}catch(e){cb.reject(e);}
              };
              // 覆盖全局 fetch 走安全 Kotlin HTTP 桥，兼容无 require 的自包含插件。
              globalThis.fetch=async function(input,init){
                const url=typeof input==='string'?input:(input&&input.url)||'';
                const opts={method:(init&&init.method)||'GET',headers:(init&&init.headers)||{},body:init&&init.body!=null?String(init.body):undefined,follow_max:init&&init.redirect==='manual'?0:5};
                const r=await bridgeHttp(url,opts);
                const raw=r.raw||'';
                const hdrs={}; for(const k in (r.headers||{}))hdrs[k.toLowerCase()]=r.headers[k];
                return {ok:r.statusCode>=200&&r.statusCode<300,status:r.statusCode,statusText:r.statusMessage||'',
                  headers:{get:k=>hdrs[String(k).toLowerCase()]||null,forEach:fn=>{for(const k in hdrs)fn(hdrs[k],k);}},
                  text:async()=>raw, json:async()=>JSON.parse(raw), arrayBuffer:async()=>toU8(raw,'utf8').buffer};
              };
              const axiosFn=async function(a,b){
                const c=typeof a==='string'?Object.assign({},b,{url:a}):Object.assign({},a);
                let url=c.url||'';
                if(c.baseURL&&!/^https?:\/\//i.test(url))url=c.baseURL.replace(/\/+$/,'')+'/'+url.replace(/^\/+/,'');
                if(c.params&&typeof c.params==='object'){
                  const sp=new URLSearchParams(); for(const k of Object.keys(c.params)){if(c.params[k]!=null)sp.append(k,String(c.params[k]));}
                  const q=sp.toString(); if(q)url+=(url.includes('?')?'&':'?')+q;
                }
                const headers=Object.assign({},c.headers||{});
                let body; const method=(c.method||'GET').toUpperCase();
                if(method!=='GET'&&method!=='HEAD'&&c.data!=null){
                  body=typeof c.data==='string'?c.data:JSON.stringify(c.data);
                  if(!Object.keys(headers).some(k=>k.toLowerCase()==='content-type')&&typeof c.data!=='string')headers['Content-Type']='application/json';
                }
                const r=await bridgeHttp(url,{method,headers,body,follow_max:c.maxRedirects===0?0:5});
                let data=r.raw||'';
                if(c.responseType!=='text'){try{data=JSON.parse(data);}catch(_){}}
                return {status:r.statusCode,statusText:r.statusMessage||'',headers:r.headers||{},data,config:c};
              };
              axiosFn.default=axiosFn; axiosFn.request=axiosFn;
              axiosFn.get=(u,c)=>axiosFn(Object.assign({},c,{method:'GET',url:u}));
              axiosFn.post=(u,d,c)=>axiosFn(Object.assign({},c,{method:'POST',url:u,data:d}));
              axiosFn.head=(u,c)=>axiosFn(Object.assign({},c,{method:'HEAD',url:u}));
              axiosFn.delete=(u,c)=>axiosFn(Object.assign({},c,{method:'DELETE',url:u}));
              axiosFn.create=(def={})=>{const f=(a,b)=>{const c=typeof a==='string'?Object.assign({},b,{url:a}):(a||{});return axiosFn(Object.assign({},def,c,{headers:Object.assign({},def.headers||{},c.headers||{})}));};f.get=(u,c)=>f(Object.assign({},c,{method:'GET',url:u}));f.post=(u,d,c)=>f(Object.assign({},c,{method:'POST',url:u,data:d}));f.request=f;return f;};
              function WA(u8){this._u=u8;}
              WA.prototype.toString=function(enc){if(!enc||enc===encHex)return u8Str(this._u,'hex');if(enc===encB64)return u8Str(this._u,'base64');return u8Str(this._u,'utf8');};
              const toWA=x=>x instanceof WA?x._u:toU8(x,'utf8');
              const encUtf8={parse:s=>new WA(toU8(s,'utf8')),stringify:w=>u8Str(toWA(w),'utf8')};
              const encHex={parse:s=>new WA(toU8(s,'hex')),stringify:w=>u8Str(toWA(w),'hex')};
              const encB64={parse:s=>new WA(toU8(s,'base64')),stringify:w=>u8Str(toWA(w),'base64')};
              const CryptoJS={
                enc:{Utf8:encUtf8,Hex:encHex,Base64:encB64,Latin1:encUtf8},
                mode:{CBC:'cbc',ECB:'ecb'}, pad:{Pkcs7:'pkcs7',NoPadding:'nopadding'},
                lib:{WordArray:{create:a=>new WA(new Uint8Array(a||[]))}},
                MD5:m=>new WA(fromB64(QinlyMfBridge.hashBase64('MD5',b64Of(toWA(m))))),
                SHA1:m=>new WA(fromB64(QinlyMfBridge.hashBase64('SHA-1',b64Of(toWA(m))))),
                SHA256:m=>new WA(fromB64(QinlyMfBridge.hashBase64('SHA-256',b64Of(toWA(m))))),
                HmacMD5:(m,k)=>new WA(fromB64(QinlyMfBridge.hmacBase64('HmacMD5',b64Of(toWA(m)),b64Of(toWA(k))))),
                HmacSHA1:(m,k)=>new WA(fromB64(QinlyMfBridge.hmacBase64('HmacSHA1',b64Of(toWA(m)),b64Of(toWA(k))))),
                HmacSHA256:(m,k)=>new WA(fromB64(QinlyMfBridge.hmacBase64('HmacSHA256',b64Of(toWA(m)),b64Of(toWA(k))))),
                AES:{
                  encrypt:(m,k,cfg={})=>{const o=fromB64(QinlyMfBridge.aesBase64(true,String(cfg.mode||'cbc'),b64Of(toWA(m)),b64Of(toWA(k)),cfg.iv?b64Of(toWA(cfg.iv)):''));return {ciphertext:new WA(o),toString:f=>f?f.stringify(new WA(o)):b64Of(o)};},
                  decrypt:(c,k,cfg={})=>{const raw=typeof c==='string'?fromB64(c):toWA(c.ciphertext||c);return new WA(fromB64(QinlyMfBridge.aesBase64(false,String(cfg.mode||'cbc'),b64Of(raw),b64Of(toWA(k)),cfg.iv?b64Of(toWA(cfg.iv)):'')));},
                },
              }; CryptoJS.default=CryptoJS;
              function modPow(b,e,m){if(m===1n)return 0n;let r=1n;b=((b%m)+m)%m;while(e>0n){if(e&1n)r=(r*b)%m;e>>=1n;b=(b*b)%m;}return r;}
              const wrapBI=v=>({_v:v,modPow:(e,m)=>wrapBI(modPow(v,e._v!=null?e._v:BigInt(e),m._v!=null?m._v:BigInt(m))),toString:(rx=10)=>v.toString(rx)});
              const bigIntFn=(val,rx)=>wrapBI(rx===16?BigInt('0x'+String(val).replace(/^0x/i,'')):BigInt(String(val))); bigIntFn.default=bigIntFn;
              const qsMod={stringify:o=>{const sp=new URLSearchParams();for(const k of Object.keys(o||{})){if(o[k]!=null)sp.append(k,String(o[k]));}return sp.toString();},parse:s=>Object.fromEntries(new URLSearchParams(String(s||'')))};
              const heDec=s=>{const t=document.createElement('textarea');t.innerHTML=String(s||'');return t.value;};
              const heMod={decode:heDec,encode:s=>String(s||''),default:{decode:heDec}};
              const fmtD=(d,p='YYYY-MM-DD')=>{const z=n=>String(n).padStart(2,'0');return p.replace('YYYY',d.getFullYear()).replace('MM',z(d.getMonth()+1)).replace('DD',z(d.getDate())).replace('HH',z(d.getHours())).replace('mm',z(d.getMinutes())).replace('ss',z(d.getSeconds()));};
              const wD=d=>({format:p=>fmtD(d,p),valueOf:()=>d.getTime(),unix:()=>Math.floor(d.getTime()/1000)});
              const dayjsMod=v=>wD(v?new Date(v):new Date()); dayjsMod.unix=s=>wD(new Date(Number(s)*1000)); dayjsMod.default=dayjsMod;
              const cheerioMod={load:html=>{const doc=new DOMParser().parseFromString(String(html||''),'text/html');const wrap=els=>{const a=Array.from(els||[]);return {length:a.length,text:()=>a.map(e=>e.textContent||'').join(''),attr:k=>a[0]?a[0].getAttribute(k)||'':'',find:sel=>wrap(a.flatMap(e=>Array.from(e.querySelectorAll(sel)))),each:fn=>a.forEach((e,i)=>fn(i,e)),map:fn=>({get:()=>a.map((e,i)=>fn(i,e))}),first:()=>wrap(a.slice(0,1)),eq:i=>wrap(a[i]?[a[i]]:[])};};const fn=sel=>typeof sel==='string'?wrap(doc.querySelectorAll(sel)):wrap(sel?[sel]:[]);fn.text=()=>doc.body?doc.body.textContent||'':'';return fn;}};
              globalThis.Buffer={isBuffer:x=>x instanceof Uint8Array,from:(x,e)=>toU8(x,e)};
              globalThis.env={getUserVariables:()=>({})};
              const _require=name=>({axios:axiosFn,'crypto-js':CryptoJS,'big-integer':bigIntFn,qs:qsMod,he:heMod,dayjs:dayjsMod,cheerio:cheerioMod,buffer:{Buffer:globalThis.Buffer}}[name]||(()=>{throw new Error('unsupported:'+name);})());
              let _plugin=null;
              window.__mfInvoke=function(payloadJson){
                let p; try{p=JSON.parse(payloadJson);}catch(e){return;}
                if(!_plugin){QinlyMfBridge.onCallResult(p.callId,false,'');return;}
                Promise.resolve().then(async()=>{
                  if(p.op==='search')return await _plugin.search(p.args.query,p.args.page,p.args.type||'music');
                  if(p.op==='media')return await _plugin.getMediaSource(JSON.parse(p.args.itemJson),p.args.quality);
                  if(p.op==='lyric'&&typeof _plugin.getLyric==='function')return await _plugin.getLyric(JSON.parse(p.args.itemJson));
                  return null;
                }).then(
                  res=>QinlyMfBridge.onCallResult(p.callId,!!res,res?JSON.stringify(res):''),
                  ()=>QinlyMfBridge.onCallResult(p.callId,false,'')
                );
              };
              try{
                const mod={exports:{}};
                const fn=new Function('module','exports','require', $safeScript);
                fn(mod,mod.exports,_require);
                _plugin=mod.exports&&mod.exports.default?mod.exports.default:mod.exports;
                const ok=!!(_plugin&&typeof _plugin.search==='function'&&typeof _plugin.getMediaSource==='function');
                QinlyMfBridge.onInit(JSON.stringify({ok,platform:String((_plugin&&_plugin.platform)||''),version:String((_plugin&&_plugin.version)||''),canSearch:typeof (_plugin&&_plugin.search)==='function',canGetMedia:typeof (_plugin&&_plugin.getMediaSource)==='function'}));
              }catch(e){
                QinlyMfBridge.onInit(JSON.stringify({ok:false,error:String(e&&e.message||e)}));
              }
            })();
            </script></body></html>
        """.trimIndent()
    }
}
