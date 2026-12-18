package com.qinly.music.playback

/** 随机轮次保留完整顺序，上一首只回看本轮已播放的曲目。 */
internal class ShuffleRound {
    private var order = emptyList<String>()
    private var cursor = -1
    private var nextRound: List<String>? = null

    val playbackOrder: List<String> get() = order

    /** 队列编辑均以新列表替换顺序。撤销可直接复用旧轮次，连同跨轮预告一起还原。 */
    data class Snapshot(val order: List<String>, val cursor: Int, val nextRound: List<String>?)

    fun snapshot(): Snapshot = Snapshot(order, cursor, nextRound)

    fun restore(snapshot: Snapshot) {
        order = snapshot.order
        cursor = snapshot.cursor
        nextRound = snapshot.nextRound
    }

    fun reset(ids: List<String>, current: String?) {
        order = listOfNotNull(current) + ids.filter { it != current }.shuffled()
        cursor = if (current == null) -1 else 0
        nextRound = null
    }

    fun resume(ids: List<String>, current: String?) {
        if (order.isEmpty()) reset(ids, current)
        else if (current != null) select(current)
    }

    fun select(id: String) {
        val index = order.indexOf(id)
        if (index == cursor) return
        val updated = order.toMutableList()
        if (index >= 0) updated.removeAt(index)
        if (index in 0 until cursor) cursor--
        cursor++
        updated.add(cursor, id)
        order = updated
        if (nextRound?.firstOrNull() == order.last()) nextRound = null
    }

    fun append(id: String) {
        if (order.isEmpty()) return
        order = order + id
        nextRound = null
    }

    fun queueNext(id: String) {
        remove(id)
        order = order.toMutableList().apply { add(cursor + 1, id) }
        nextRound = null
    }

    fun movePending(id: String, step: Int): Boolean {
        val from = order.indexOf(id)
        val to = from + step
        if (from <= cursor || to <= cursor || to !in order.indices || from == to) return false
        order = order.toMutableList().apply { add(to, removeAt(from)) }
        if (nextRound?.firstOrNull() == order.last()) nextRound = null
        return true
    }

    fun remove(id: String) {
        val index = order.indexOf(id)
        if (index < 0) return
        order = order.toMutableList().apply { removeAt(index) }
        if (index <= cursor) cursor--
        nextRound = nextRound?.filterNot { it == id }?.takeUnless { it.firstOrNull() == order.lastOrNull() }
    }

    fun previous(): String? = order.getOrNull(cursor - 1)?.also { cursor-- }

    fun peekNext(): String? {
        if (order.size < 2) return null
        return order.getOrNull(cursor + 1) ?: upcomingRound().first()
    }

    fun next(): String? {
        val next = peekNext() ?: return null
        if (cursor == order.lastIndex) {
            order = upcomingRound()
            nextRound = null
            cursor = -1
        }
        cursor++
        return next
    }

    private fun upcomingRound(): List<String> =
        nextRound ?: order.shuffled().let { shuffled ->
            val last = order.last()
            if (shuffled.first() == last) {
                shuffled.toMutableList().apply {
                    val swap = (1..lastIndex).random()
                    this[0] = this[swap]
                    this[swap] = last
                }
            } else shuffled
        }.also { nextRound = it }
}
