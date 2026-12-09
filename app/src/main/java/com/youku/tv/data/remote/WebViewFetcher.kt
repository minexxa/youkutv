package com.youku.tv.data.remote

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.webkit.WebViewClient
import com.youku.tv.App
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * 隐藏 WebView 渲染抓取：
 * 在 App 内用真实浏览器内核加载优酷页面（页面自身 JS 会执行），渲染完成后
 * 执行 JS 从 DOM/全局变量中提取数据。相比裸 HTTP 抓 HTML：
 *  - 穿透 JS 动态渲染（优酷首页/分类页大量内容由前端生成）
 *  - 真实浏览器指纹，基本不触发风控
 *  - Cookie 由 android.webkit.CookieManager 托管，扫码登录后自动携带
 */
object WebViewFetcher {

    private val main = Handler(Looper.getMainLooper())
    private val mutex = Mutex() // 单 WebView 实例，请求串行
    private var wv: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    private fun obtain(): WebView {
        wv?.let { return it }
        val view = WebView(App.instance)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            blockNetworkImage = true // 不下载图片，只取数据，省流量提速
            userAgentString = Http.UA
        }
        wv = view
        return view
    }

    /** 加载页面 → 等待渲染 → 执行 JS → 返回解码后的字符串（超时/失败返回 null） */
    suspend fun runJs(url: String, js: String, settleMs: Long = 1500L): String? =
        mutex.withLock {
            suspendCancellableCoroutine { cont ->
                main.post {
                    try {
                        val view = obtain()
                        var finished = false
                        fun complete(v: String?) {
                            if (finished) return
                            finished = true
                            main.removeCallbacksAndMessages(null)
                            if (cont.isActive) cont.resume(v)
                        }
                        main.postDelayed({ complete(null) }, 15_000L)
                        view.webViewClient = object : WebViewClient() {
                            override fun onPageFinished(v: WebView, u: String) {
                                main.postDelayed({
                                    view.evaluateJavascript(js) { r ->
                                        complete(if (r == null || r == "null") null else r)
                                    }
                                }, settleMs)
                            }
                        }
                        view.loadUrl(url)
                    } catch (t: Throwable) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        }

    /** 加载页面并返回渲染后的完整 HTML */
    suspend fun fetchHtml(url: String, settleMs: Long = 1500L): String? =
        runJs(url, "document.documentElement.outerHTML", settleMs)?.let { decodeJsString(it) }

    /** evaluateJavascript 返回的是 JSON 字符串字面量（带引号转义），解码为原文 */
    fun decodeJsString(raw: String): String? = runCatching {
        JSONObject("{\"r\":$raw}").getString("r")
    }.getOrNull()
}
