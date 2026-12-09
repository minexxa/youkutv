package com.youku.tv.playback

import com.youku.tv.data.remote.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 播放地址解析（双通道策略）：
 *  通道1（原生）：请求优酷网页播放接口，解析 HLS(m3u8) 地址，交给 ExoPlayer 播放。
 *    - 携带登录 Cookie，清晰度/内容权限完全跟随账号本身（不破解 VIP）
 *  通道2（兜底）：原生解析失败 → 调用方降级 WebView 打开官方 H5 播放页
 *
 * ⚠️ TODO(真机校准)：play.youku.com/get.json 为网页端历史接口，现版本协议（m5/walawala
 * 签名）需真机抓包后在此处实现 sign 计算。当前实现为"尽力解析 + 优雅降级"。
 */
object PlayUrlResolver {

    data class Stream(val url: String, val quality: String, val height: Int)

    suspend fun resolve(vid: String): Stream? = withContext(Dispatchers.IO) {
        try {
            val url = "https://play.youku.com/play/get.json?vid=$vid&ct=12&autoplay=false"
            val body = Http.getText(url)
            val json = JSONObject(body)
            val data = json.optJSONObject("data") ?: return@withContext null
            val streams = data.optJSONArray("stream") ?: return@withContext null
            var best: Stream? = null
            for (i in 0 until streams.length()) {
                val s = streams.optJSONObject(i) ?: continue
                val m3u8 = s.optJSONObject("m3u8_url")?.optString("value").orEmpty()
                if (m3u8.isEmpty()) continue
                val height = s.optInt("height", 0)
                val quality = s.optString("defs", "未知")
                if (best == null || height > best.height) {
                    best = Stream(m3u8, quality, height)
                }
            }
            best
        } catch (e: Exception) {
            null
        }
    }
}
