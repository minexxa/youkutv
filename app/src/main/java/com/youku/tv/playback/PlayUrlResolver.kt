package com.youku.tv.playback

import com.youku.tv.data.remote.Http
import com.youku.tv.data.remote.MtopSigner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * 播放地址解析（2026-12 抓包实测校准）。
 *
 * 协议链路（已本地复现签名，接口返回 SUCCESS）：
 *   POST mtop.youku.play.ups.appinfo.get/1.1
 *   data = { steal_params:{...ckey...}, biz_params:{vid,showid,...}, ad_params:{...} }
 *   ckey 取自播放页 SSR 的 __PAGE_CONF__.defaultCkey
 *
 * ⚠️ 验证边界：本机（数据中心 IP）请求成功但被优酷风控拦截（-6004 账号/IP 限制），
 * 未拿到实际 m3u8，故 [Stream] 字段路径基于协议结构推断，未在真机家庭网络端到端验证。
 * 真机若返回 stream 则原生 ExoPlayer 播放；解析失败自动降级 WebView 官方播放页。
 */
object PlayUrlResolver {

    data class Stream(val url: String, val quality: String, val height: Int)

    suspend fun resolve(vid: String): Stream? = withContext(Dispatchers.IO) {
        try {
            // 1) 拿播放页 SSR 里的 ckey / showId（ckey 是 play 接口的必要加密参数）
            val html = Http.getText("https://v.youku.com/v_show/id_$vid.html")
            val conf = extractJsonObject(html, "__PAGE_CONF__")
            val ckey = conf?.optString("defaultCkey").takeUnless { it.isNullOrBlank() }.orEmpty()
            val showId = conf?.optString("showId").takeUnless { it.isNullOrBlank() }.orEmpty()

            // 2) mtop 握手拿 token + 签名
            MtopSigner.handshake()
            val steal = JSONObject().apply {
                put("ccode", "0502")
                put("version", "9.25.1")
                put("ckey", ckey)
                put("client_ts", System.currentTimeMillis() / 1000)
            }
            val biz = JSONObject().apply {
                put("vid", vid)
                put("h265", 1)
                if (showId.isNotEmpty()) put("current_showid", showId)
                put("preferClarity", 5)
                put("master_m3u8", 1)
                put("pn", "com.youku.pcweb")
                put("playMode", "normal")
                put("enc_ver", 2)
            }
            val data = JSONObject().apply {
                put("steal_params", steal.toString())
                put("biz_params", biz.toString())
                put("ad_params", "{\"needad\":1}")
            }.toString()

            val t = System.currentTimeMillis().toString()
            val sign = MtopSigner.sign(data, t)
            val url = "https://un-acs.youku.com/h5/mtop.youku.play.ups.appinfo.get/1.1/" +
                "?jsv=2.6.1&appKey=${MtopSigner.APP_KEY}&t=$t&sign=$sign" +
                "&api=mtop.youku.play.ups.appinfo.get&v=1.1&type=originaljson" +
                "&dataType=json&data=" + URLEncoder.encode(data, "UTF-8")

            val body = Http.getText(url)
            val json = JSONObject(body)
            val ret = json.optJSONArray("ret")?.optString(0).orEmpty()
            if (!ret.contains("SUCCESS")) return@withContext null

            val dataObj = json.optJSONObject("data")?.optJSONObject("data")
                ?: return@withContext null
            // -6004 等风控时 data.video 缺失 → 返回 null → PlaybackActivity 降级 WebView
            pickBestStream(dataObj)
        } catch (e: Exception) {
            null
        }
    }

    /** 递归找 m3u8 地址，取清晰度最高的一路 */
    private fun pickBestStream(node: Any?): Stream? {
        var best: Stream? = null
        fun walk(n: Any?) {
            when (n) {
                is JSONObject -> {
                    val m3u8 = listOf("m3u8_url", "m3u8", "playurl", "url")
                        .asSequence().map { n.opt(it) }
                        .map { v -> when (v) {
                            is String -> v
                            is JSONObject -> v.optString("value")
                            else -> ""
                        } }
                        .firstOrNull { it.startsWith("http") && it.contains("m3u8") }
                    if (m3u8 != null) {
                        val h = n.optInt("height", 0)
                        val q = n.optString("defs", n.optString("quality", "高清"))
                        if (best == null || h > best!!.height) best = Stream(m3u8, q, h)
                    }
                    n.keys().forEachRemaining { walk(n.opt(it)) }
                }
                is JSONArray -> for (i in 0 until n.length()) walk(n.opt(i))
            }
        }
        walk(node)
        return best
    }

    /** 从 HTML 提取 `window.NAME ={..}` 的 JSON（括号配平） */
    private fun extractJsonObject(html: String, marker: String): JSONObject? {
        val idx = html.indexOf(marker)
        if (idx < 0) return null
        val start = html.indexOf('{', idx)
        if (start < 0) return null
        var depth = 0; var inStr = false; var esc = false
        for (i in start until html.length) {
            val c = html[i]
            if (esc) { esc = false; continue }
            if (c == '\\' && inStr) { esc = true; continue }
            when {
                c == '"' -> inStr = !inStr
                !inStr && c == '{' -> depth++
                !inStr && c == '}' -> {
                    depth--
                    if (depth == 0) return runCatching { JSONObject(html.substring(start, i + 1)) }.getOrNull()
                }
            }
        }
        return null
    }
}
