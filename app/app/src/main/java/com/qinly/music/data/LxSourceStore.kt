package com.qinly.music.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** 已导入的洛雪自定义源（LX Music Custom Source JS）元数据。 */
internal data class LxSourceEntry(
    val id: String,
    val name: String,
    val description: String = "",
    val version: String = "",
    val author: String = "",
    val homepage: String = "",
    val sourceUrl: String? = null,
    /** 脚本声明支持的平台代号集合，例如 kw / wy / tx / kg / mg / qs。 */
    val platforms: List<String> = emptyList(),
    /** 各平台声明支持的音质，如 kw -> [128k, 320k, flac]。 */
    val qualities: Map<String, List<String>> = emptyMap(),
    val actions: List<String> = listOf("musicUrl"),
    val updatedAt: Long = 0L,
) {
    val displayCode: String
        get() = MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
            .take(3).joinToString("") { "%02X".format(it) }

    fun supportsPlatform(platform: String): Boolean =
        platforms.any { it.equals(platform, ignoreCase = true) }

    fun supportsAction(action: String): Boolean =
        actions.any { it.equals(action, ignoreCase = true) }

    fun qualitiesFor(platform: String): List<String> =
        qualities.entries.firstOrNull { it.key.equals(platform, ignoreCase = true) }?.value.orEmpty()

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("description", description)
        .put("version", version)
        .put("author", author)
        .put("homepage", homepage)
        .put("sourceUrl", sourceUrl ?: JSONObject.NULL)
        .put("platforms", JSONArray(platforms))
        .put("actions", JSONArray(actions))
        .put("updatedAt", updatedAt)
        .put("qualities", JSONObject().apply {
            qualities.forEach { (k, v) -> put(k, JSONArray(v)) }
        })

    companion object {
        fun fromJson(obj: JSONObject): LxSourceEntry? {
            val id = obj.optString("id").trim().takeIf { it.isNotBlank() } ?: return null
            val name = obj.optString("name").trim().takeIf { it.isNotBlank() } ?: return null
            val platforms = obj.optJSONArray("platforms")?.toStringList().orEmpty()
            val actions = obj.optJSONArray("actions")?.toStringList().orEmpty().ifEmpty { listOf("musicUrl") }
            val qualities = linkedMapOf<String, List<String>>()
            obj.optJSONObject("qualities")?.let { qObj ->
                val keys = qObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val list = qObj.optJSONArray(k)?.toStringList().orEmpty()
                    if (list.isNotEmpty()) qualities[k] = list
                }
            }
            return LxSourceEntry(
                id = id,
                name = name,
                description = obj.optString("description"),
                version = obj.optString("version"),
                author = obj.optString("author"),
                homepage = obj.optString("homepage"),
                sourceUrl = if (obj.isNull("sourceUrl")) null else obj.optString("sourceUrl").takeIf { it.isNotBlank() },
                platforms = platforms,
                qualities = qualities,
                actions = actions,
                updatedAt = obj.optLong("updatedAt", 0L),
            )
        }

        private fun JSONArray.toStringList(): List<String> =
            (0 until length()).mapNotNull { optString(it).trim().takeIf(String::isNotEmpty) }
    }
}

/** 从洛雪 JS 顶部注释解析出的基础头信息（纯 JVM 可测）。 */
internal data class LxScriptHeader(
    val name: String,
    val description: String = "",
    val version: String = "",
    val author: String = "",
    val homepage: String = "",
)

/**
 * 洛雪自定义 JS 音源持久化存储：
 * - 原始 JS 文本逐字节保存于 `filesDir/lx-sources/<id>.js`，保证依赖 `currentScriptInfo.rawScript` 做 MD5 校验的脚本原样运行；
 * - 元数据列表存在统一偏好中；文件上限 512 KiB 兼容大型聚合脚本。
 */
internal object LxSourceStore {
    const val MAX_SCRIPT_BYTES = 512 * 1024
    private const val DIR_NAME = "lx-sources"
    private const val KEY_LIST = "lx_custom_sources_v1"
    private const val KEY_ACTIVE = "lx_active_source_id_v1"
    internal val STANDARD_PLATFORMS = listOf("kw", "wy", "tx", "kg", "mg")

    private val headerTag = Regex("""^\s*\*?\s*@([A-Za-z]+)\s+(.+?)\s*$""")

    /** 宽松识别外部兼容 JS 音源脚本：支持明文与混淆脚本。 */
    fun looksLikeLxScript(rawScript: String): Boolean {
        if (rawScript.isBlank() || rawScript.length > MAX_SCRIPT_BYTES || '\u0000' in rawScript) return false
        val trimmed = rawScript.removePrefix("\uFEFF").trimStart()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) return false
        if (LxScriptInspector.inspect(rawScript) != null) return true
        val head = rawScript.take(4096)
        val hasMeta = "@name" in head
        val hasLxRef = "globalThis.lx" in rawScript ||
            "globalThis['lx']" in rawScript ||
            "globalThis[\"lx\"]" in rawScript ||
            "globalThis['\\x6c\\x78']" in rawScript ||
            "window.lx" in rawScript ||
            "EVENT_NAMES" in rawScript
        return hasMeta && hasLxRef
    }

    /** 解析脚本顶部 `@name / @version / @description / @author / @homepage` 注释头。 */
    fun parseHeader(rawScript: String, fallbackName: String = "LX Source"): LxScriptHeader {
        val cleaned = rawScript.removePrefix("\uFEFF")
        val commentEnd = cleaned.indexOf("*/")
        val headerBlock = if (commentEnd in 1..4096) cleaned.substring(0, commentEnd) else cleaned.take(2048)
        val map = mutableMapOf<String, String>()
        headerBlock.lineSequence().forEach { line ->
            val m = headerTag.find(line) ?: return@forEach
            val key = m.groupValues[1].lowercase()
            val value = m.groupValues[2].trim()
            if (value.isNotEmpty() && key !in map) map[key] = value
        }
        return LxScriptHeader(
            name = (map["name"] ?: fallbackName).take(64),
            description = map["description"].orEmpty().take(200),
            version = map["version"].orEmpty().take(32),
            author = map["author"].orEmpty().take(64),
            homepage = map["homepage"].orEmpty().take(200),
        )
    }

    /** 生成稳定源 ID：同一链接或同名脚本再次导入时原位更新，不产生重复条目。 */
    fun stableId(sourceUrl: String?, headerName: String): String {
        val basis = sourceUrl?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            ?: "file:${headerName.trim().lowercase()}"
        val hex = MessageDigest.getInstance("SHA-256").digest(basis.toByteArray(Charsets.UTF_8))
            .take(8).joinToString("") { "%02x".format(it) }
        return "lx:$hex"
    }

    /** 若初始化未能联网返回动态平台表，按脚本特征保守推断平台，避免离线导入变成空壳。 */
    fun inferFallbackPlatforms(rawScript: String): List<String> {
        val found = STANDARD_PLATFORMS.filter { code ->
            Regex("""['"]$code['"]\s*:|\b$code\s*:""").containsMatchIn(rawScript)
        }
        return found.ifEmpty { STANDARD_PLATFORMS }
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

    fun writeScript(context: Context, id: String, rawScript: String): Boolean {
        return runCatching {
            val file = scriptFile(context, id)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(rawScript, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(rawScript, Charsets.UTF_8)
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }

    fun deleteScript(context: Context, id: String) {
        runCatching { scriptFile(context, id).delete() }
    }

    fun loadEntries(context: Context): Pair<List<LxSourceEntry>, String?> {
        val prefs = AppPrefs.prefs(context)
        val raw = prefs.getString(KEY_LIST, "[]") ?: "[]"
        val list = try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(LxSourceEntry::fromJson) }
        } catch (_: JSONException) {
            emptyList()
        }
        val active = prefs.getString(KEY_ACTIVE, null)?.takeIf { id -> list.any { it.id == id } }
        return list to active
    }

    fun saveEntries(context: Context, entries: List<LxSourceEntry>, activeId: String?) {
        val arr = JSONArray()
        entries.forEach { arr.put(it.toJson()) }
        AppPrefs.prefs(context).edit()
            .putString(KEY_LIST, arr.toString())
            .putString(KEY_ACTIVE, activeId)
            .apply()
    }
}
