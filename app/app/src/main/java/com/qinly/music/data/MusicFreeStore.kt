package com.qinly.music.data

import android.content.Context
import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

/** 已导入或已安装的扩展 JS 插件（MusicFree CommonJS 协议）元数据。 */
internal data class MusicFreePluginEntry(
    val id: String,
    val name: String,
    val version: String = "",
    val author: String = "",
    val sourceUrl: String? = null,
    val collectionUrl: String? = null,
    val sha256: String? = null,
    val updatedAt: Long = 0L,
) {
    val displayCode: String
        get() = PresetMusicFreePlugin.find(id)?.code
            ?: MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8))
                .take(3).joinToString("") { "%02X".format(Locale.ROOT, it) }

    val displayHost: String
        get() = sourceUrl?.let { raw ->
            runCatching { URI(MusicFreeStore.encodeRemoteUrl(raw)).host.orEmpty() }.getOrDefault("")
        }.orEmpty()

    /** 生成标准可搜索音源视图，与搜索页、下载通道及 10 名额模型无缝共用。 */
    fun toSourceConfig(): MusicSourceConfig {
        val host = displayHost.ifBlank { "plugin.qinly.local" }
        return MusicSourceConfig(
            id = id,
            name = name,
            origin = "https://$host",
            searchPath = "/mf-search",
            playPath = "/mf-play",
            downloadPath = "/mf-download",
            recordingPath = null,
            sourceUrl = sourceUrl,
        )
    }

    fun toMap(): Map<String, Any?> = linkedMapOf(
        "id" to id,
        "name" to name,
        "version" to version,
        "author" to author,
        "sourceUrl" to sourceUrl,
        "collectionUrl" to collectionUrl,
        "sha256" to sha256,
        "updatedAt" to updatedAt,
    )

    companion object {
        fun fromMap(map: Map<String, Any?>): MusicFreePluginEntry? {
            val id = (map["id"] as? String)?.trim()?.takeIf { it.startsWith("mf:") && it.length > 3 } ?: return null
            val name = (map["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return MusicFreePluginEntry(
                id = id,
                name = name.take(64),
                version = (map["version"] as? String)?.trim().orEmpty().take(32),
                author = (map["author"] as? String)?.trim().orEmpty().take(64),
                sourceUrl = (map["sourceUrl"] as? String)?.trim()?.takeIf(String::isNotEmpty),
                collectionUrl = (map["collectionUrl"] as? String)?.trim()?.takeIf(String::isNotEmpty),
                sha256 = (map["sha256"] as? String)?.trim()?.takeIf(String::isNotEmpty),
                updatedAt = (map["updatedAt"] as? Number)?.toLong() ?: 0L,
            )
        }
    }
}

internal val MusicSourceConfig.isMusicFreePlugin: Boolean
    get() = id.startsWith("mf:")

/** 合集订阅 JSON 中的单条插件声明（合集容器本身不占用 10 个独立启用名额）。 */
internal data class MusicFreeCollectionItem(
    val name: String,
    val url: String,
    val version: String = "",
)

/**
 * 预置扩展插件扩展点。
 * 公开版本不内置任何第三方扩展插件远程入口与摘要，所有兼容 CommonJS 插件与合集清单均由用户自行导入。
 */
internal enum class PresetMusicFreePlugin(
    val code: String,
    val url: String,
    val digest: String,
) {
    ;

    val id: String = MusicFreeStore.stableId(url, code)

    val entry: MusicFreePluginEntry = MusicFreePluginEntry(
        id = id,
        name = code,
        sourceUrl = url,
        sha256 = digest,
    )

    fun accepts(bytes: ByteArray): Boolean = MusicFreeStore.sha256Hex(bytes) == digest

    companion object {
        fun find(id: String): PresetMusicFreePlugin? = entries.firstOrNull { it.id == id }
    }
}

/** 仅返回用户自行导入的扩展插件列表（公开版本无内置预置项）。 */
internal val MusicSourceSelection.visibleMusicFreePlugins: List<MusicFreePluginEntry>
    get() = mfPlugins.filter { PresetMusicFreePlugin.find(it.id) == null }

/**
 * 扩展插件存储与协议解析工具（纯 Kotlin，零 `org.json` 依赖，支持 100% 纯 JVM 回归测试）。
 */
internal object MusicFreeStore {
    const val MAX_PLUGIN_BYTES = 1024 * 1024 // 1 MiB，完整兼容自包含混淆插件脚本
    const val MAX_COLLECTION_BYTES = 512 * 1024
    const val MAX_COLLECTION_ITEMS = 200
    private const val DIR_NAME = "mf-plugins"
    private const val KEY_LIST = "mf_plugins_v1"

    private val platformRe = Regex("""\bplatform\s*:\s*['"]([^'"]{1,48})['"]""")
    private val versionRe = Regex("""\bversion\s*:\s*['"]([^'"]{1,24})['"]""")
    private val authorRe = Regex("""\bauthor\s*:\s*['"]([^'"]{1,48})['"]""")

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(Locale.ROOT, it) }

    /**
     * 对包含中文或空格的远程 URL 路径做 UTF-8 百分号安全编码（幂等，已编码 `%XX` 保持不变），
     * 防止 `java.net.URI` 对非 ASCII/空格字符抛 `URISyntaxException`。
     */
    fun encodeRemoteUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val sb = StringBuilder(trimmed.length + 16)
        var i = 0
        while (i < trimmed.length) {
            val ch = trimmed[i]
            when {
                ch == '%' && i + 2 < trimmed.length &&
                    trimmed[i + 1].isHexDigit() && trimmed[i + 2].isHexDigit() -> {
                    sb.append(ch).append(trimmed[i + 1]).append(trimmed[i + 2])
                    i += 3
                }
                ch == ' ' -> {
                    sb.append("%20")
                    i++
                }
                ch.code in 0x21..0x7E && ch !in "<>\"{}|\\^`[]" -> {
                    sb.append(ch)
                    i++
                }
                else -> {
                    val cp = Character.codePointAt(trimmed, i)
                    val charCount = Character.charCount(cp)
                    val bytes = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8)
                    for (b in bytes) sb.append('%').append("%02X".format(Locale.ROOT, b.toInt() and 0xFF))
                    i += charCount
                }
            }
        }
        return sb.toString()
    }

    private fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    fun stableId(sourceUrl: String?, fallbackName: String): String {
        val normalizedUrl = sourceUrl?.trim()?.takeIf { it.isNotEmpty() }?.let(::encodeRemoteUrl)
        val basis = normalizedUrl?.lowercase(Locale.ROOT) ?: "file:${fallbackName.trim().lowercase(Locale.ROOT)}"
        val hex = MessageDigest.getInstance("SHA-256").digest(basis.toByteArray(Charsets.UTF_8))
            .take(8).joinToString("") { "%02x".format(Locale.ROOT, it) }
        return "mf:$hex"
    }

    fun trackId(pluginId: String, remoteId: String): String? {
        val cleanPlugin = pluginId.trim().takeIf { it.startsWith("mf:") } ?: return null
        val encoded = URLEncoder.encode(remoteId, "UTF-8")
        return if (remoteId.isNotBlank() && encoded.length in 1..180) "$cleanPlugin:$encoded" else null
    }

    fun parseTrackId(trackId: String): Pair<String, String>? {
        if (!trackId.startsWith("mf:")) return null
        val secondColon = trackId.indexOf(':', startIndex = 3)
        if (secondColon <= 3 || secondColon >= trackId.lastIndex) return null
        val pluginId = trackId.substring(0, secondColon)
        val encoded = trackId.substring(secondColon + 1)
        val remote = runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrNull()?.takeIf(String::isNotBlank)
            ?: return null
        return pluginId to remote
    }

    /**
     * 解析 MusicFree 插件合集 JSON（`{"plugins": [{"name", "url", "version"}]}`）：
     * - 自动按规范化 URL 去重，支持含中文/空格路径的合法 URL；
     * - 丢弃空链接、非 HTTP(S) 链接与越界字段，合集容器本身不占任何启用名额。
     */
    @Suppress("UNCHECKED_CAST")
    fun parseCollectionJson(rawJson: String): List<MusicFreeCollectionItem>? {
        val root = BackupJson.parseObject(rawJson.removePrefix("\uFEFF")) ?: return null
        val list = root["plugins"] as? List<*> ?: return null
        val seenUrls = LinkedHashSet<String>()
        val items = ArrayList<MusicFreeCollectionItem>()
        for (rawItem in list) {
            if (items.size >= MAX_COLLECTION_ITEMS) break
            val m = rawItem as? Map<String, Any?> ?: continue
            val rawUrl = (m["url"] as? String)?.trim().orEmpty()
            if (rawUrl.isEmpty()) continue
            val encodedUrl = encodeRemoteUrl(rawUrl)
            if (MusicSourceConfig.httpOrHttpsUri(encodedUrl) == null) continue
            val dedupeKey = encodedUrl.lowercase(Locale.ROOT)
            if (!seenUrls.add(dedupeKey)) continue
            val rawName = (m["name"] as? String)?.trim().orEmpty().take(64)
            val version = (m["version"] as? String)?.trim().orEmpty().take(32)
            val name = rawName.ifBlank {
                encodedUrl.substringAfterLast('/').substringBefore('?').removeSuffix(".js").ifBlank { "Plugin" }
            }
            items += MusicFreeCollectionItem(name = name, url = encodedUrl, version = version)
        }
        return items.takeIf { it.isNotEmpty() }
    }

    /** 识别 MusicFree CommonJS 插件脚本（排除 JSON 与洛雪脚本，兼容混淆与自包含打包脚本）。 */
    fun looksLikeMusicFreeScript(rawScript: String): Boolean {
        if (rawScript.isBlank() || rawScript.length > MAX_PLUGIN_BYTES || '\u0000' in rawScript) return false
        val trimmed = rawScript.removePrefix("\uFEFF").trimStart()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) return false
        if (LxSourceStore.looksLikeLxScript(rawScript)) return false
        val hasCommonJs = "module.exports" in rawScript || "exports." in rawScript || "Object.defineProperty(exports" in rawScript
        val hasApi = "getMediaSource" in rawScript || ("search" in rawScript && "platform" in rawScript)
        return hasCommonJs && hasApi
    }

    /** 从插件脚本文本保守提取元信息（无明文头时回落至传入名称）。 */
    fun parseScriptMeta(rawScript: String, fallbackName: String): Triple<String, String, String> {
        val name = platformRe.find(rawScript)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackName
        val version = versionRe.find(rawScript)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val author = authorRe.find(rawScript)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        return Triple(name.take(64), version.take(32), author.take(64))
    }

    fun scriptFile(context: Context, id: String): File {
        val dir = File(context.applicationContext.filesDir, DIR_NAME).apply { mkdirs() }
        val safe = id.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return File(dir, "$safe.js")
    }

    fun readScript(context: Context, id: String): String? {
        val file = scriptFile(context, id)
        return if (file.isFile) runCatching { file.readText(Charsets.UTF_8) }.getOrNull() else null
    }

    fun writeScript(context: Context, id: String, rawScript: String): Boolean = runCatching {
        val file = scriptFile(context, id)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(rawScript, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(rawScript, Charsets.UTF_8)
            tmp.delete()
        }
        true
    }.getOrDefault(false)

    fun deleteScript(context: Context, id: String) {
        runCatching { scriptFile(context, id).delete() }
    }

    fun encodeEntries(entries: List<MusicFreePluginEntry>): String =
        BackupJson.stringify(entries.map(MusicFreePluginEntry::toMap), pretty = false)

    @Suppress("UNCHECKED_CAST")
    fun decodeEntries(rawJson: String?): List<MusicFreePluginEntry> {
        if (rawJson.isNullOrBlank()) return emptyList()
        val arr = BackupJson.parseArray(rawJson) ?: return emptyList()
        return arr.mapNotNull { (it as? Map<String, Any?>)?.let(MusicFreePluginEntry::fromMap) }
    }

    fun loadEntries(context: Context): List<MusicFreePluginEntry> =
        decodeEntries(AppPrefs.prefs(context).getString(KEY_LIST, "[]"))

    fun saveEntries(context: Context, entries: List<MusicFreePluginEntry>) {
        AppPrefs.prefs(context).edit().putString(KEY_LIST, encodeEntries(entries)).apply()
    }
}
