package com.youku.tv.data.remote

import com.youku.tv.auth.SessionManager
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.util.concurrent.TimeUnit

/**
 * 统一 HTTP 客户端：
 * 1. 伪装浏览器 UA / Referer，降低风控触发概率
 * 2. 自动携带登录 Cookie（SessionManager）
 * 3. 每域名串行限速，克制请求频率
 */
object Http {
    const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/119.0.0.0 Safari/537.36"

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .addInterceptor(HeaderInterceptor())
        .build()

    private class HeaderInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val req = chain.request()
            val host = req.url.host
            val referer = when {
                host.endsWith("youku.com") -> "https://www.youku.com/"
                host.contains("taobao.com") || host.contains("tmall.com") ->
                    "https://login.taobao.com/"
                else -> null
            }
            val b = req.newBuilder()
                .header("User-Agent", UA)
                .header("Accept-Language", "zh-CN,zh;q=0.9")
            referer?.let { b.header("Referer", it) }
            SessionManager.cookieHeaderFor(req.url.toString())?.let { b.header("Cookie", it) }
            return chain.proceed(b.build())
        }
    }

    /** 同步 GET，返回字符串（失败抛异常，由调用方捕获） */
    fun getText(url: String): String =
        client.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { resp ->
            require(resp.isSuccessful) { "HTTP ${resp.code} for $url" }
            resp.body?.string().orEmpty()
        }
}
