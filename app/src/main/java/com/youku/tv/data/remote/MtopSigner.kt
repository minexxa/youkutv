package com.youku.tv.data.remote

import com.youku.tv.auth.SessionManager
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest

/**
 * 优酷 mtop H5 签名（2026-12 抓包实测校准）。
 *
 * 关键结论：不需要所谓 appSecret。签名为公开算法：
 *   sign = md5(token + "&" + t + "&" + appKey + "&" + data)
 * 其中 token 来自服务端下发的 Set-Cookie `_m_h5_tk`（取下划线前半段），
 * 首次请求不带 sign 即可触发下发（OkHttp CookieJar 自动保存），随后带上 sign 请求。
 *
 * appKey = 24679788（PC web），与网页抓包一致。
 */
object MtopSigner {
    const val APP_KEY = "24679788"
    private const val ACS = "https://acs.youku.com/h5/"

    /** 从持久化 CookieJar 读取当前 token（_m_h5_tk 下划线前半段） */
    fun token(): String {
        val url = "https://acs.youku.com/".toHttpUrlOrNull() ?: return ""
        return SessionManager.PersistentCookieJar.loadForRequest(url)
            .firstOrNull { it.name == "_m_h5_tk" }
            ?.value?.substringBefore('_') ?: ""
    }

    /** 握手：不带 sign 请求任意 mtop 接口，触发服务端下发 _m_h5_tk */
    fun handshake() {
        if (token().isNotEmpty()) return
        val t = System.currentTimeMillis().toString()
        val data = "{\"req\":\"{}\"}"
        val url = ACS + "mtop.youku.vip.xtop.member.profile.get/1.0/?jsv=2.6.1" +
            "&appKey=$APP_KEY&t=$t&api=mtop.youku.vip.xtop.member.profile.get" +
            "&v=1.0&type=originaljson&dataType=json&data=" +
            java.net.URLEncoder.encode(data, "UTF-8")
        runCatching { Http.getText(url) } // 返回 FAIL 也无妨，目的只是拿 Set-Cookie
    }

    fun sign(data: String, t: String): String {
        val raw = "${token()}&$t&$APP_KEY&$data"
        val md5 = MessageDigest.getInstance("MD5").digest(raw.toByteArray(Charsets.UTF_8))
        val hex = "0123456789abcdef"
        return buildString(32) {
            for (b in md5) {
                val v = b.toInt() and 0xff   // Byte 需先转 Int，Kotlin 无 Byte and Int 中缀函数
                append(hex[v ushr 4])
                append(hex[v and 0x0f])
            }
        }
    }
}
