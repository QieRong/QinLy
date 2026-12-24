package com.qinly.music.di

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.qinly.music.data.ListeningStatsStore
import com.qinly.music.playback.ListeningSessionTracker
import com.qinly.music.ui.screens.ListeningReviewViewModel

/**
 * 轻量手工依赖容器（零第三方 DI 框架，由 `QinlyApplication` 持有，供 Activity 与 Service 共用）。
 */
internal class AppContainer(appContext: Context) {
    private val context = appContext.applicationContext

    val listeningStatsStore: ListeningStatsStore by lazy {
        ListeningStatsStore(context)
    }

    val listeningSessionTracker: ListeningSessionTracker by lazy {
        ListeningSessionTracker(store = listeningStatsStore)
    }

    val viewModelFactory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
            modelClass.isAssignableFrom(ListeningReviewViewModel::class.java) ->
                ListeningReviewViewModel(store = listeningStatsStore) as T
            else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
