package com.qinly.music.playback

/** 音质档位。与具体实现无关，供下载链路按档请求。 */
enum class Quality { LOW, NORMAL, HIGH, LOSSLESS }

/** 直链提供者。实现方自己决定网络方式，调用方只认这个形状。 */
internal interface MusicLinkProvider {
    suspend fun playUrl(id: String, quality: Quality = Quality.NORMAL): String?
    suspend fun downloadUrl(id: String, quality: Quality = Quality.NORMAL): String? = playUrl(id, quality)
}