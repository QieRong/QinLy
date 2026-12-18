package com.qinly.music.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class HintTone { Info, Error }

data class HintAction(val label: String, val run: () -> Unit)

/** 一条轻提示。id 用于「只关掉自己」——连点几次时旧提示不会把新提示顶掉。 */
data class Hint(
    val id: Long,
    val message: String,
    val actions: List<HintAction> = emptyList(),
    val tone: HintTone = HintTone.Info,
)

/**
 * 全局轻提示队列（只保留最新一条）。
 *
 * 为什么不用 Toast：Toast 在页面底部弹、盖住迷你条、不能带动作，也不能被撤销；
 * 收藏这种「一次点击要能立刻反悔」的动作必须有撤销按钮，所以用自绘胶囊。
 */
object Hints {

    private val _state = MutableStateFlow<Hint?>(null)
    val state: StateFlow<Hint?> = _state.asStateFlow()

    private var seq = 0L

    fun show(
        message: String,
        actions: List<HintAction> = emptyList(),
        tone: HintTone = HintTone.Info,
    ) {
        _state.value = Hint(++seq, message, actions, tone)
    }

    /** 快速连点、超时或新提示替换时，仅首次成功取走原提示的按钮可执行动作。 */
    fun dismiss(id: Long): Boolean {
        val shown = _state.value ?: return false
        return shown.id == id && _state.compareAndSet(shown, null)
    }

    /** 主题或语言切换时清掉残留，避免一句旧文案停在新界面上。 */
    fun clear() { _state.value = null }
}
