package com.qinly.music.ui.screens

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.MusicSourceConfig
import com.qinly.music.data.Track
import com.qinly.music.i18n.ActionText
import com.qinly.music.i18n.AppLanguage
import com.qinly.music.i18n.downloadCenter
import com.qinly.music.playback.Downloader
import com.qinly.music.playback.MusicSearchPage
import com.qinly.music.playback.Quality
import com.qinly.music.ui.HintAction
import com.qinly.music.ui.HintTone
import com.qinly.music.ui.Hints
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException

/** 只保留本次关键词各音源的页面，配置更新后旧结果和下载能力一起失效。 */
internal class SourceSearchPages {
    private var keyword = ""
    private var lastActiveLxId: String? = null
    private val pages = mutableStateMapOf<MusicSourceConfig?, MusicSearchPage>()
    private val positions = mutableMapOf<MusicSourceConfig?, Pair<Int, Int>>()

    fun prepare(query: String, configs: List<MusicSourceConfig>, activeLxId: String? = null) {
        if (query != keyword || activeLxId != lastActiveLxId) {
            pages.clear()
            positions.clear()
            keyword = query
            lastActiveLxId = activeLxId
        }
        pages.keys.filterNotNull().filterNot(configs::contains).forEach {
            pages.remove(it)
            positions.remove(it)
        }
    }

    fun page(source: MusicSourceConfig?, query: String) = pages[source]?.takeIf { keyword == query }

    fun store(source: MusicSourceConfig?, query: String, page: MusicSearchPage) {
        if (query == keyword) pages[source] = page
    }

    fun savePosition(source: MusicSourceConfig?, query: String, index: Int, offset: Int) {
        if (page(source, query) != null) positions[source] = index to offset
    }

    fun position(source: MusicSourceConfig?, query: String) = positions[source]?.takeIf { keyword == query }
}

internal class SearchSession : ViewModel() {

    data class DownloadRequest(
        val tracks: List<Track>,
        val chosen: Track? = null,
        val quality: Quality = Downloader.DEFAULT_QUALITY,
        val retry: Boolean = false,
        val requestedCount: Int = tracks.size,
        val allowCrossFallback: Boolean = false,
        val targetSourceId: String? = null,
    ) {
        internal fun acceptedCount(submit: (Track) -> Boolean): Int =
            tracks.distinctBy(Track::id).count(submit)

        fun enqueue(context: Context, onOpenDownloads: (() -> Unit)? = null) {
            // 授权返回及行内重试共用实际受理数。传输完成或失败另由 Downloader.events 通知。
            val accepted = acceptedCount { track ->
                if (retry && Downloader.hasRetryRequest(track.id)) {
                    Downloader.retry(context, track.id)
                } else {
                    Downloader.enqueue(
                        context = context,
                        track = track,
                        downloadFrom = if (tracks.size == 1) (chosen ?: track) else track,
                        quality = quality,
                        allowCrossFallback = allowCrossFallback,
                        targetSourceId = targetSourceId,
                    )
                }
            }
            val actions = ActionText.forContext(context)
            if (accepted == 0) {
                Hints.show(actions.downloadNotQueued, tone = HintTone.Error)
                return
            }
            val strings = AppLanguage.stringsFor(AppPrefs.lang(context))
            val detail = when {
                accepted < requestedCount -> "$accepted/$requestedCount"
                accepted == 1 -> tracks.first().title
                else -> strings.songCount(accepted)
            }
            val hintActions = if (onOpenDownloads != null) {
                listOf(HintAction(strings.downloadCenter.viewDownloads, onOpenDownloads))
            } else {
                emptyList()
            }
            Hints.show("${actions.downloadQueued} · $detail", actions = hintActions)
        }
    }

    val results = SourceSearchPages()
    val discover = DiscoverSession()
    var awaitingWritePermission: DownloadRequest? = null
    var recent by mutableStateOf(emptyList<String>())
        private set
    private val historyLock = Mutex()
    private var loaded = false

    fun loadHistory(context: Context) {
        if (!loaded) updateHistory(context) { it }
    }

    fun record(context: Context, query: String) = updateHistory(context) { prepend(it, query) }

    fun clearHistory(context: Context) = updateHistory(context) { emptyList() }

    private fun updateHistory(context: Context, change: (List<String>) -> List<String>) {
        val app = context.applicationContext
        // 快速换词或清空时按提交顺序写入，旧查询不能在清空后再次出现。
        viewModelScope.launch {
            historyLock.withLock {
                val previous = if (loaded) recent else withContext(Dispatchers.IO) {
                    val stored = AppPrefs.prefs(app).getString(HISTORY_KEY, null)
                    try {
                        val array = JSONArray(stored ?: "[]")
                        (0 until minOf(array.length(), LIMIT)).mapNotNull { i ->
                            (array.opt(i) as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_LENGTH }
                        }.distinct()
                    } catch (_: JSONException) {
                        emptyList()
                    }
                }
                val updated = change(previous)
                if (updated != previous) withContext(Dispatchers.IO) {
                    val edit = AppPrefs.prefs(app).edit()
                    if (updated.isEmpty()) edit.remove(HISTORY_KEY)
                    else edit.putString(HISTORY_KEY, JSONArray(updated).toString())
                    edit.apply()
                }
                recent = updated
                loaded = true
            }
        }
    }

    companion object {
        private const val HISTORY_KEY = "recent_search_queries"
        internal const val LIMIT = 10
        private const val MAX_LENGTH = 128

        internal fun prepend(previous: List<String>, raw: String): List<String> {
            val query = raw.trim()
            if (query.isEmpty() || query.length > MAX_LENGTH) return previous
            return (listOf(query) + previous.filterNot { it.equals(query, ignoreCase = true) }).take(LIMIT)
        }
    }
}
