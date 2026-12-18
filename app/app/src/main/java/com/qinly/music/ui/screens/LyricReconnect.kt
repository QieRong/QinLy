package com.qinly.music.ui.screens

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.qinly.music.playback.MatchCache

/** 只监听播放页仍需要的网络恢复。初次注册已在线时不再触发第二次查询。 */
@Composable
internal fun rememberLyricReconnect(needed: Boolean): Int {
    val context = LocalContext.current
    val signal = remember { mutableIntStateOf(0) }
    DisposableEffect(context, needed) {
        val service = context.getSystemService(ConnectivityManager::class.java)
        if (!needed || service == null || !MatchCache.autoLyrics(context)) return@DisposableEffect onDispose {}
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var offline = service.activeNetwork == null
            override fun onLost(network: Network) { offline = true }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val ready = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (ready && offline) signal.intValue++
                offline = !ready
            }
        }
        try {
            service.registerDefaultNetworkCallback(callback)
            onDispose { service.unregisterNetworkCallback(callback) }
        } catch (_: RuntimeException) {
            // 无法注册时仍可在下次打开播放页或手动重查时重试。
            onDispose {}
        }
    }
    return signal.intValue
}
