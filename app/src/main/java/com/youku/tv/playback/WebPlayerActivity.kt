package com.youku.tv.playback

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.fragment.app.FragmentActivity
import com.youku.tv.auth.SessionManager
import com.youku.tv.data.remote.Http

/** 兜底播放：WebView 加载优酷官方 H5 播放页（登录态已同步到 WebView Cookie，权限跟随账号） */
class WebPlayerActivity : FragmentActivity() {

    companion object {
        const val EXTRA_VID = "vid"
        fun start(ctx: Context, vid: String, title: String?) {
            ctx.startActivity(Intent(ctx, WebPlayerActivity::class.java).putExtra(EXTRA_VID, vid))
        }
    }

    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val vid = intent.getStringExtra(EXTRA_VID) ?: ""
        webView = WebView(this)
        setContentView(webView)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            // 关键：移动端 UA 会让 v.youku.com 302 到 m.youku.com，
            // 移动 H5 在 TV WebView 上经常白屏。统一用 PC UA 加载 PC 播放页。
            userAgentString = Http.UA
            useWideViewPort = true
            loadWithOverviewMode = true
            javaScriptCanOpenWindowsAutomatically = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                // 登录态可能变化，抓一次最新 Cookie
                SessionManager.captureFromWebView("https://www.youku.com/")
            }
        }
        webView.webChromeClient = WebChromeClient()
        webView.loadUrl("https://v.youku.com/v_show/id_$vid.html")
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}
