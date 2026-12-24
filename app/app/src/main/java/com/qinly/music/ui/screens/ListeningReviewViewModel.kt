package com.qinly.music.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.qinly.music.data.ListeningRange
import com.qinly.music.data.ListeningStatsAggregator
import com.qinly.music.data.ListeningStatsStore
import com.qinly.music.data.ListeningSummary
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.TimeZone

internal data class ListeningReviewUiState(
    val loading: Boolean = true,
    val range: ListeningRange = ListeningRange.Month,
    val summary: ListeningSummary = ListeningSummary(),
    val clearing: Boolean = false,
)

/**
 * 听歌回顾页原生 ViewModel（经 `AppContainer.viewModelFactory` 注入，支持纯 JVM 协程调度器测试）。
 */
internal class ListeningReviewViewModel(
    private val store: ListeningStatsStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val timeZone: TimeZone = TimeZone.getDefault(),
) : ViewModel() {

    private val _uiState = MutableStateFlow(ListeningReviewUiState())
    val uiState: StateFlow<ListeningReviewUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            store.revision.collect {
                reload(_uiState.value.range)
            }
        }
    }

    fun selectRange(range: ListeningRange) {
        if (_uiState.value.range == range && !_uiState.value.loading) return
        _uiState.update { it.copy(range = range, loading = true) }
        viewModelScope.launch { reload(range) }
    }

    fun clearAll(onDone: (Boolean) -> Unit = {}) {
        if (_uiState.value.clearing) return
        _uiState.update { it.copy(clearing = true) }
        viewModelScope.launch {
            val ok = withContext(ioDispatcher) { store.clear() }
            _uiState.update { it.copy(clearing = false) }
            if (ok) reload(_uiState.value.range)
            onDone(ok)
        }
    }

    private suspend fun reload(targetRange: ListeningRange) {
        val summary = withContext(ioDispatcher) {
            val records = store.readAll()
            ListeningStatsAggregator.aggregate(
                records = records,
                range = targetRange,
                nowMs = clockMs(),
                timeZone = timeZone,
            )
        }
        // 快速连点切换区间时只落盘当前选中区间的结果，丢弃过时计算。
        _uiState.update { cur ->
            if (cur.range != targetRange) cur
            else cur.copy(loading = false, summary = summary)
        }
    }
}
