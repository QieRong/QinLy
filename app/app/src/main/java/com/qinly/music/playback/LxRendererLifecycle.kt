package com.qinly.music.playback

internal const val LX_RENDERER_CRASHED = "renderer crashed"
internal const val LX_RENDERER_RECLAIMED = "renderer reclaimed"

/** 单次 WebView 页面的渲染槽位（纯 Kotlin，便于 JVM 验证回收竞态）。 */
internal class LxRendererSlot<V : Any>(
    val page: LxPage,
    val view: V,
) {
    @Volatile var destroyed: Boolean = false
        private set

    /** 并发保护：同一槽位只允许首次清理执行视图销毁。 */
    @Synchronized
    fun markDestroyed(): Boolean {
        if (destroyed) return false
        destroyed = true
        return true
    }
}

/**
 * 单活动 WebView 槽位的纯 Kotlin 生命周期状态机。
 * 并发规则：只在主线程激活/摘除/清理；渲染进程退出仅处理回调所属槽位，旧回调不会触碰新页。
 */
internal class LxRendererLifecycle<V : Any> {
    private var active: LxRendererSlot<V>? = null

    @Synchronized
    fun activate(page: LxPage, view: V): LxRendererSlot<V> {
        val slot = LxRendererSlot(page, view)
        active = slot
        return slot
    }

    @Synchronized
    fun activeSlot(): LxRendererSlot<V>? = active

    @Synchronized
    fun activePage(): LxPage? = active?.page

    @Synchronized
    fun activeView(): V? = active?.view

    /** 同一槽位原子核对页码身份、代次与在线状态后返回对应视图，旧回调不会拿到新页视图。 */
    @Synchronized
    fun activeViewFor(page: LxPage, ticket: Int): V? {
        val slot = active ?: return null
        return if (slot.page === page && page.isCurrent(slot.page, ticket)) slot.view else null
    }

    @Synchronized
    fun isCurrent(page: LxPage, ticket: Int): Boolean {
        val slot = active ?: return false
        return slot.page === page && page.isCurrent(slot.page, ticket)
    }

    /** 主线程换页或释放时摘除活动引用；无活动页返回 null。 */
    @Synchronized
    fun detachActive(): LxRendererSlot<V>? {
        val slot = active
        active = null
        return slot
    }

    /**
     * 处理 WebView 渲染进程退出（调用方保证主线程）。
     * 只关闭回调对应槽位的页面并销毁其视图；重复回调或旧页晚到只清理自身，绝不清理新页。
     * @return 该槽位当时是否为活动页。
     */
    fun onRendererGone(
        slot: LxRendererSlot<V>,
        didCrash: Boolean,
        destroyView: (LxRendererSlot<V>) -> Unit,
    ): Boolean {
        val wasActive = detachIfActive(slot)
        slot.page.close(if (didCrash) LX_RENDERER_CRASHED else LX_RENDERER_RECLAIMED)
        if (slot.markDestroyed()) destroyView(slot)
        return wasActive
    }

    @Synchronized
    private fun detachIfActive(slot: LxRendererSlot<V>): Boolean {
        val wasActive = active === slot
        if (wasActive) active = null
        return wasActive
    }
}
