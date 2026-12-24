package com.qinly.music

import android.app.Application
import android.content.Context
import com.qinly.music.di.AppContainer

/**
 * 青律应用入口：承载全进程唯一的轻量 [AppContainer]，
 * 让前台 UI（Activity/ViewModel）与后台播放服务（PlaybackService）共享无全局可变单例的核心组件。
 */
class QinlyApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // 在 Activity 和 Service 发起请求前加载同一份离线策略。
        com.qinly.music.data.AppPrefs.offlineOnly(this)
    }

    internal val container: AppContainer by lazy { AppContainer(applicationContext) }
}

internal fun Context.qinlyContainer(): AppContainer {
    val app = applicationContext
    return if (app is QinlyApplication) app.container else AppContainer(app)
}
