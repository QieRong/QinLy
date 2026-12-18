package com.qinly.music.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** 仅在本机记录真实开始播放的歌曲，暂停恢复和重复播放不重复入列。 */
internal object RecentTracks {
    private const val KEY = "recent_plays"
    private const val LIMIT = 50
    private val state = MutableStateFlow<List<Track>>(emptyList())
    private var loaded = false
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    @Synchronized
    private fun load(context: Context): List<Track> {
        if (!loaded) {
            state.value = AppPrefs.decodeTracks(AppPrefs.prefs(context).getString(KEY, null)).take(LIMIT)
            loaded = true
        }
        return state.value
    }

    internal fun prepend(old: List<Track>, song: Track) =
        listOf(song) + old.asSequence().filterNot { it.id == song.id }.take(LIMIT - 1).toList()

    suspend fun snapshot(context: Context) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        load(context)
    }

    fun record(context: Context, track: Track) {
        val app = context.applicationContext
        // 快速切歌也按触发顺序在后台读取、去重并提交，避免旧快照覆盖新顺序。
        writer.launch {
            val old = load(app)
            if (old.firstOrNull() == track) return@launch
            val updated = prepend(old, track)
            state.value = updated
            AppPrefs.prefs(app).edit().putString(KEY, AppPrefs.encodeTracks(updated)).apply()
        }
    }
}
