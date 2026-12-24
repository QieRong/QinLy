package com.qinly.music.playback

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.util.LruCache
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

/**
 * 本地缺失封面的全球多语种自动联网补图（官方公开 iTunes Search API，全 HTTPS）。
 * 覆盖常见多语种；命中后落盘至 App cacheDir/artwork-cache/，不修改用户原音频文件。
 */
internal object OnlineArtwork {
    private const val CACHE_DIR = "artwork-cache"
    private const val MAX_JSON_CHARS = 512 * 1024
    private const val MAX_IMAGE_BYTES = 1_500_000
    private const val MISS_TTL_MS = 15 * 60 * 1000L

    private val slots = Semaphore(2)
    private val keyLocks = Array(32) { Mutex() }
    private val misses = LruCache<String, Long>(256)
    private val unknownMeta = setOf(
        "未知专辑", "未知艺人", "未知歌手", "未知藝術家", "未知專輯",
        "unknown", "unknown album", "unknown artist", "<unknown>", "various artists",
    )
    // 支持中/英/法/西/德/俄/日等常见多语种合唱连接词
    private val artistSplit = Regex(
        """[&＆、,，/／;；×]|(?i)\s+(?:feat\.?|ft\.?|featuring|with|vs\.?|x|et|y|und|и)\s+""",
    )
    private val trailingBracket = Regex("""\s*([（(\[【])([^（）()\[\]【】]+)([）)\]】])\s*$""")
    private val variantMark = Regex(
        """(?i)(?<![a-z])(?:live|dj|remix|cover|instrumental|karaoke|acoustic|unplugged|demo|remaster(?:ed)?|ver\.?|version|movie\s*ver|tv\s*size|edit)(?![a-z])|现场|演唱会|翻唱|伴奏|混音|纯音乐|电影版""",
    )
    private val nonSpacingMarks = Regex("""\p{Mn}""")
    // 仅匹配越南语独有字母与下点/问钩元音，避免把法语/葡语共有的 â/ê/ô/à/ù 误判为越南商店。
    private val vietnameseHints = Regex(
        """[ăđơưĂĐƠƯạảặắằẳẵấầẩẫậẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỷỹỵẠẢẶẮẰẲẴẤẦẨẪẬẸẺẼẾỀỂỄỆỈỊỌỎỐỒỔỖỘỚỜỞỠỢỤỦỨỪỬỮỰỲỶỸỴ]""",
    )
    private val whitespace = Regex("""\s+""")
    private val cjkRuns = Regex("""[\p{IsHan}\p{IsHiragana}\p{IsKatakana}\p{IsHangul}]+""")
    private val latinRuns = Regex("""[a-z0-9][a-z0-9.\-_']*(?:\s+[a-z0-9.\-_']+)*""")

    /** 可注入繁→简归一函数：运行期由 OpenCC 词库预热绑定，纯 JVM 单测可直接注入真词库校验。 */
    @Volatile
    internal var simplifiedConverter: (String) -> String = { it }
    @Volatile
    private var converterWarmed = false

    internal enum class TrackScript { Chinese, Japanese, Korean, Global }

    internal data class ParsedQuery(
        val title: String,
        val searchTitle: String,
        val artist: String,
        val album: String,
    )

    internal data class ArtworkCandidate(
        val title: String,
        val artist: String,
        val album: String,
        val imageUrl: String,
    )

    /** 综合扫描标题、歌手与专辑的 Unicode 文字体系，避免把含汉字的日语歌误判为中文歌。 */
    internal fun detectScript(title: String, artist: String = "", album: String = ""): TrackScript {
        val sample = "$title $artist $album"
        var hasHan = false
        for (cp in sample.codePoints().toArray()) {
            when (Character.UnicodeScript.of(cp)) {
                Character.UnicodeScript.HIRAGANA,
                Character.UnicodeScript.KATAKANA -> return TrackScript.Japanese
                Character.UnicodeScript.HANGUL -> return TrackScript.Korean
                Character.UnicodeScript.HAN -> hasHan = true
                else -> {}
            }
        }
        return if (hasHan) TrackScript.Chinese else TrackScript.Global
    }

    /** 为全球常见语种选择最贴合的 iTunes 商店代码（未命中时统一回退全球库 us）。 */
    internal fun preferredItunesCountry(title: String, artist: String = "", album: String = ""): String {
        val sample = "$title $artist $album"
        return when (detectScript(title, artist, album)) {
            TrackScript.Japanese -> "jp"
            TrackScript.Korean -> "kr"
            TrackScript.Chinese -> "cn"
            TrackScript.Global -> {
                for (cp in sample.codePoints().toArray()) {
                    when (Character.UnicodeScript.of(cp)) {
                        Character.UnicodeScript.THAI -> return "th"
                        Character.UnicodeScript.CYRILLIC -> return "ru"
                        Character.UnicodeScript.ARABIC -> return "ae"
                        Character.UnicodeScript.DEVANAGARI -> return "in"
                        Character.UnicodeScript.GREEK -> return "gr"
                        Character.UnicodeScript.HEBREW -> return "il"
                        else -> {}
                    }
                }
                if (vietnameseHints.containsMatchIn(sample)) "vn" else "us"
            }
        }
    }

    internal fun cleanMeta(value: String): String =
        value.trim().takeUnless { it.lowercase(Locale.ROOT) in unknownMeta }.orEmpty()

    /**
     * 清洗查询词：拆解无标签音频常见的「歌手-歌名」标题，并为搜索生成剥离中文译名/feat 括号的基名
     *（例如「カタオモイ (单相思)」→「カタオモイ」，但保留「スパークル (movie ver.)」中的版本词）。
     */
    internal fun parseQuery(rawTitle: String, rawArtist: String, rawAlbum: String): ParsedQuery? {
        var title = cleanMeta(rawTitle)
        if (title.isEmpty()) return null
        var artist = cleanMeta(rawArtist)
        val album = cleanMeta(rawAlbum)
        if (artist.isEmpty()) {
            val split = splitArtistTitle(title)
            if (split != null) {
                artist = split.first
                title = split.second
            }
        }
        val searchTitle = stripNonVariantBrackets(title).ifEmpty { title }
        return ParsedQuery(title = title, searchTitle = searchTitle, artist = artist, album = album)
    }

    private fun splitArtistTitle(title: String): Pair<String, String>? {
        val spaced = title.indexOf(" - ")
        val idx = when {
            spaced > 0 -> spaced
            else -> title.indexOf('-').takeIf { it > 1 && it < title.lastIndex - 1 } ?: -1
        }
        if (idx <= 0) return null
        val left = title.substring(0, idx).trim()
        val right = title.substring(if (spaced > 0) idx + 3 else idx + 1).trim()
        if (left.isEmpty() || right.isEmpty()) return null
        // 避免把单曲本身带连字符的词组（如 Wake-Up）误拆，仅当左侧明显像歌手（含逗号/空格或右侧含空格）时拆解
        val looksLikePair = spaced > 0 || left.contains(',') || left.contains('、') || right.contains(' ')
        return if (looksLikePair) left to right else null
    }

    /** 仅剥离末尾不含版本标记的译名/feat 括号，防止把 live/remix/movie ver. 混同原版。 */
    internal fun stripNonVariantBrackets(value: String): String {
        var cur = value.trim()
        repeat(2) {
            val m = trailingBracket.find(cur) ?: return cur
            val inside = m.groupValues[2].trim()
            if (variantMark.containsMatchIn(inside)) return cur
            val stripped = cur.substring(0, m.range.first).trim()
            if (stripped.isEmpty()) return cur
            cur = stripped
        }
        return cur
    }

    internal fun normalize(value: String): String =
        Normalizer.normalize(value.trim(), Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace('’', '\'')
            .replace('‘', '\'')
            .replace('`', '\'')
            .replace('〜', '~')
            .replace('～', '~')
            .replace(whitespace, " ")

    /**
     * 全球多语种比对折叠：先经繁→简归一，再剥离法/西/德/葡/意/越等拉丁变音符并统一 ß/ø/æ/œ/đ/ł/ё，
     * 同时保留日文假名浊音/半浊音（U+3099/U+309A），避免把「が」误等同为「か」。
     */
    internal fun foldForMatch(value: String): String {
        val base = simplifiedConverter(normalize(value))
            .replace("ß", "ss")
            .replace("ø", "o")
            .replace("æ", "ae")
            .replace("œ", "oe")
            .replace("đ", "d")
            .replace("ł", "l")
            .replace("ё", "е")
        val nfd = Normalizer.normalize(base, Normalizer.Form.NFD)
        val out = StringBuilder(nfd.length)
        for (ch in nfd) {
            if (ch == '\u3099' || ch == '\u309A') {
                out.append(ch)
            } else if (!nonSpacingMarks.matches(ch.toString())) {
                out.append(ch)
            }
        }
        return Normalizer.normalize(out.toString(), Normalizer.Form.NFC)
    }

    internal fun baseTitle(value: String): String = foldForMatch(stripNonVariantBrackets(value))

    /**
     * 多语种歌手名拆解：
     * 兼容中英混写与英文艺名+空格+中文艺名（如 `G.E.M. 邓紫棋` / `G.E.M.鄧紫棋`），
     * 仅在同时出现拉丁与 CJK 字符时提取双脚本别名，避免误拆纯英文歌手的姓与名。
     */
    internal fun artistSet(value: String): Set<String> {
        val result = linkedSetOf<String>()
        for (rawPart in value.split(artistSplit)) {
            val folded = foldForMatch(stripNonVariantBrackets(rawPart)).trim()
            if (folded.isEmpty() || folded in unknownMeta) continue
            result.add(folded)
            val compact = folded.replace(" ", "")
            if (compact.length >= 2 && compact != folded && compact !in unknownMeta) {
                result.add(compact)
            }
            val cjkParts = cjkRuns.findAll(folded).map { it.value.trim() }.filter { it.length >= 2 }.toList()
            val latinParts = latinRuns.findAll(folded).map { it.value.trim() }.filter { it.length >= 2 }.toList()
            if (cjkParts.isNotEmpty() && latinParts.isNotEmpty()) {
                cjkParts.forEach { if (it !in unknownMeta) result.add(it) }
                val mergedCjk = cjkParts.joinToString("")
                if (mergedCjk.length >= 2 && mergedCjk !in unknownMeta) result.add(mergedCjk)
                latinParts.forEach { lat ->
                    if (lat !in unknownMeta) result.add(lat)
                    val noDots = lat.replace(".", "").replace(" ", "")
                    if (noDots.length >= 2 && noDots !in unknownMeta) result.add(noDots)
                }
            }
        }
        return result
    }

    /** 提取去前缀主歌手用于主查询未命中时的降级重试（如 `G.E.M. 邓紫棋` → `邓紫棋`）。 */
    internal fun fallbackPrimaryArtist(rawArtist: String): String? {
        val first = rawArtist.split(artistSplit).firstOrNull()?.let(::stripNonVariantBrackets)?.trim().orEmpty()
        if (first.isEmpty()) return null
        val folded = foldForMatch(first)
        val cjk = cjkRuns.findAll(folded).map { it.value }.joinToString("")
        val hasLatin = latinRuns.containsMatchIn(folded)
        val candidate = when {
            cjk.length >= 2 && hasLatin -> cjk
            first != rawArtist.trim() -> first
            else -> return null
        }
        return candidate.takeIf { it.isNotEmpty() && !it.equals(rawArtist.trim(), ignoreCase = true) }
    }

    /** 多语种标题比对：支持变音符折叠、去非版本括号译名及「主标题 - 外文副标题」形式匹配。 */
    internal fun titlesMatch(queryTitle: String, candidateTitle: String): Boolean {
        val qFold = foldForMatch(queryTitle)
        val cFold = foldForMatch(candidateTitle)
        if (qFold.isNotEmpty() && cFold == qFold) return true
        val qBase = baseTitle(queryTitle)
        val cBase = baseTitle(candidateTitle)
        if (qBase.isNotEmpty() && cBase == qBase) return true
        val qMain = qBase.substringBefore(" - ").trim()
        val cMain = cBase.substringBefore(" - ").trim()
        return qMain.isNotEmpty() && cMain == qMain &&
            !variantMark.containsMatchIn(qBase.substringAfter(" - ", "")) &&
            !variantMark.containsMatchIn(cBase.substringAfter(" - ", ""))
    }

    /** 多语种歌手比对：允许合写、顺序差异及带括号外文译名重叠。 */
    internal fun artistsMatch(queryArtists: Set<String>, candidateArtists: Set<String>): Boolean {
        if (queryArtists.isEmpty() || candidateArtists.isEmpty()) return true
        return queryArtists.any { qa ->
            candidateArtists.any { ca -> qa == ca || qa.contains(ca) || ca.contains(qa) }
        }
    }

    /** 将公开缩略图地址统一升级为 HTTPS 高清方图。 */
    internal fun upgradeImageUrl(raw: String): String {
        val https = raw.trim().replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
        return when {
            https.contains("{size}") -> https.replace("{size}", "400")
            https.contains("mzstatic.com") -> https.replace(Regex("/\\d+x\\d+bb\\.(jpg|png)$"), "/600x600bb.$1")
            else -> https
        }
    }

    /** 计算候选匹配分，不匹配返回 -1，用于防止把无关歌曲或现场版封面误配给原曲。 */
    internal fun scoreCandidate(
        queryTitle: String,
        queryArtist: String,
        queryAlbum: String,
        candidate: ArtworkCandidate,
    ): Int {
        val qFold = foldForMatch(queryTitle)
        val cFold = foldForMatch(candidate.title)
        val titleExact = qFold.isNotEmpty() && cFold == qFold
        val baseExact = !titleExact && titlesMatch(queryTitle, candidate.title)
        if (!titleExact && !baseExact) return -1

        val qArtists = artistSet(queryArtist)
        val cArtists = artistSet(candidate.artist)
        if (!artistsMatch(qArtists, cArtists)) return -1

        var score = if (titleExact) 100 else 75
        val qAlb = foldForMatch(cleanMeta(queryAlbum))
        val cAlb = foldForMatch(cleanMeta(candidate.album))
        if (qAlb.isNotEmpty() && cAlb.isNotEmpty() && (cAlb == qAlb || cAlb.contains(qAlb) || qAlb.contains(cAlb))) {
            score += 40
        }
        val queryIsVariant = variantMark.containsMatchIn(queryTitle) || variantMark.containsMatchIn(queryAlbum)
        val candIsVariant = variantMark.containsMatchIn(candidate.title) || variantMark.containsMatchIn(candidate.album)
        if (!queryIsVariant && candIsVariant) score -= 35
        return score
    }

    private fun cacheKey(title: String, artist: String, album: String): String {
        val raw = "${normalize(title)}|${normalize(artist)}|${normalize(album)}"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        return digest.joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    private fun cacheFile(context: Context, key: String): File =
        MatchCache.resolveMatchedArtworkFile(context.filesDir, context.cacheDir, key)

    /** 直接读取已落盘的联网封面字节（供 MP3 写回标签复用，不发网络请求）。 */
    fun readCachedBytes(context: Context, track: Track): ByteArray? {
        val q = parseQuery(track.title, track.artist, track.album) ?: return null
        val file = cacheFile(context, cacheKey(q.title, q.artist, q.album))
        return if (file.isFile && file.length() > 128L) runCatching { file.readBytes() }.getOrNull() else null
    }

    /** 清除指定曲目的封面磁盘缓存与未命中记录（「重新匹配歌曲信息」调用）。 */
    fun forget(context: Context, track: Track) {
        val q = parseQuery(track.title, track.artist, track.album) ?: return
        val key = cacheKey(q.title, q.artist, q.album)
        synchronized(misses) { misses.remove(key) }
        MatchCache.matchedArtworkFile(context.filesDir, key).delete()
        File(File(context.cacheDir, CACHE_DIR), "$key.jpg").delete()
    }

    /** 获取或联网匹配曲目高清封面字节并落盘缓存。快速滚动时同类 key 合并去重并限并发 2。 */
    suspend fun fetchOrLoad(context: Context, track: Track, manual: Boolean = false): ByteArray? = withContext(Dispatchers.IO) {
        if (!converterWarmed) {
            runCatching { LyricDisplay.matchNormalizer(context) }.getOrNull()?.let { normalizer ->
                simplifiedConverter = normalizer
                converterWarmed = true
            }
        }
        val q = parseQuery(track.title, track.artist, track.album) ?: return@withContext null
        val key = cacheKey(q.title, q.artist, q.album)
        val file = cacheFile(context, key)
        if (file.isFile && file.length() > 128L) {
            return@withContext runCatching { file.readBytes() }.getOrNull()
        }
        val now = SystemClock.elapsedRealtime()
        if ((synchronized(misses) { misses.get(key) } ?: 0L) > now) return@withContext null

        val lock = keyLocks[(key.hashCode() and Int.MAX_VALUE) % keyLocks.size]
        lock.withLock {
            if (file.isFile && file.length() > 128L) {
                return@withLock runCatching { file.readBytes() }.getOrNull()
            }
            if ((synchronized(misses) { misses.get(key) } ?: 0L) > SystemClock.elapsedRealtime()) {
                return@withLock null
            }
            var reachedAnyNetwork = false
            val country = preferredItunesCountry(q.title, q.artist, q.album)
            val bytes = slots.withPermit {
                if (AppPrefs.offlineOnly(context)) return@withLock null
                if (!manual && !MatchCache.autoArtwork(context)) return@withLock null
                suspend fun tryProviders(searchQuery: ParsedQuery, scoreAgainst: ParsedQuery): ByteArray? {
                    val url = runCatching {
                        itunesArtworkUrl(searchQuery, scoreAgainst, country) { reachedAnyNetwork = true }
                    }.getOrNull() ?: return null
                    return runCatching { downloadImage(url) }.getOrNull()
                }
                val primaryHit = tryProviders(q, q)
                if (primaryHit != null) {
                    primaryHit
                } else {
                    val fallbackArtist = fallbackPrimaryArtist(q.artist)
                    if (fallbackArtist != null) {
                        tryProviders(q.copy(artist = fallbackArtist), q)
                    } else null
                }
            }
            if (bytes != null) {
                runCatching {
                    val tmp = File(file.parentFile, "$key.tmp")
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(file)) {
                        tmp.copyTo(file, overwrite = true)
                        tmp.delete()
                    }
                }
                bytes
            } else {
                // 仅在网络可达但确实查无匹配封面时写 15 分钟负缓存，断网时不锁死后续重试。
                if (reachedAnyNetwork) {
                    synchronized(misses) { misses.put(key, SystemClock.elapsedRealtime() + MISS_TTL_MS) }
                }
                null
            }
        }
    }

    private fun itunesArtworkUrl(searchQuery: ParsedQuery, scoreAgainst: ParsedQuery, country: String, onNetwork: () -> Unit): String? {
        val term = Uri.encode(if (searchQuery.artist.isEmpty()) searchQuery.searchTitle else "${searchQuery.searchTitle} ${searchQuery.artist}")
        val countries = if (country == "us") listOf("us") else listOf(country, "us")
        for (store in countries) {
            val body = httpGetText(
                "https://itunes.apple.com/search?term=$term&entity=song&limit=5&country=$store",
                onNetwork,
            ) ?: continue
            val results = runCatching { JSONObject(body).optJSONArray("results") }.getOrNull() ?: continue
            val hit = bestUrl(scoreAgainst, List(results.length()) { idx ->
                val item = results.optJSONObject(idx) ?: return@List null
                val raw = item.optString("artworkUrl100").trim()
                if (raw.isEmpty()) return@List null
                ArtworkCandidate(
                    title = item.optString("trackName"),
                    artist = item.optString("artistName"),
                    album = item.optString("collectionName"),
                    imageUrl = upgradeImageUrl(raw),
                )
            }.filterNotNull())
            if (hit != null) return hit
        }
        return null
    }

    private fun bestUrl(q: ParsedQuery, candidates: List<ArtworkCandidate>): String? =
        candidates.mapNotNull { c ->
            val s = scoreCandidate(q.title, q.artist, q.album, c)
            if (s >= 0) c to s else null
        }.maxByOrNull { it.second }?.first?.imageUrl

    private fun httpGetText(
        url: String,
        onNetwork: () -> Unit,
        headers: Map<String, String> = emptyMap(),
    ): String? {
        var currentUrl = url
        val initialHost = runCatching { URL(url).host }.getOrDefault("")
        for (hop in 0..QinlyHttp.MAX_REDIRECT_HOPS) {
            if (QinlyHttp.validateAndResolveUrl(currentUrl, allowHttp = false, allowPrivateHosts = false) != null) {
                return null
            }
            val parsed = URL(currentUrl)
            val hopHeaders = QinlyHttp.headersForHop(initialHost, parsed.host, headers)
            val conn = parsed.openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 4_000
                conn.readTimeout = 5_000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", QinlyHttp.DEFAULT_USER_AGENT)
                hopHeaders.forEach { (k, v) -> conn.setRequestProperty(k, v) }
                val code = conn.responseCode
                onNetwork()
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                    if (loc.isEmpty() || hop >= QinlyHttp.MAX_REDIRECT_HOPS) return null
                    currentUrl = URL(parsed, loc).toExternalForm()
                    continue
                }
                if (code != 200) return null
                return conn.inputStream.bufferedReader().use { reader ->
                    val sb = StringBuilder()
                    val buf = CharArray(4096)
                    while (true) {
                        val n = reader.read(buf)
                        if (n < 0) break
                        if (sb.length + n > MAX_JSON_CHARS) return null
                        sb.append(buf, 0, n)
                    }
                    sb.toString()
                }
            } catch (_: IOException) {
                return null
            } finally {
                conn.disconnect()
            }
        }
        return null
    }

    private fun downloadImage(url: String): ByteArray? {
        var currentUrl = url
        for (hop in 0..QinlyHttp.MAX_REDIRECT_HOPS) {
            if (QinlyHttp.validateAndResolveUrl(currentUrl, allowHttp = false, allowPrivateHosts = false) != null) {
                return null
            }
            val parsed = URL(currentUrl)
            val conn = parsed.openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 4_500
                conn.readTimeout = 7_000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", QinlyHttp.DEFAULT_USER_AGENT)
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                    if (loc.isEmpty() || hop >= QinlyHttp.MAX_REDIRECT_HOPS) return null
                    currentUrl = URL(parsed, loc).toExternalForm()
                    continue
                }
                if (code != 200) return null
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                conn.inputStream.use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (out.size() + n > MAX_IMAGE_BYTES) return null
                        out.write(buf, 0, n)
                    }
                }
                val bytes = out.toByteArray()
                if (bytes.size < 128) return null
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                return if (opts.outWidth <= 0 || opts.outHeight <= 0) null else bytes
            } catch (_: IOException) {
                return null
            } finally {
                conn.disconnect()
            }
        }
        return null
    }
}
