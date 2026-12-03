package com.youku.tv.playback

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import com.youku.tv.auth.SessionManager

/** 兜底播放：WebView 加载优酷官方 H5 播放页（登录态已同步到 WebView Cookie，权限跟随账号） */
class WebPlayerActivity : AppCompatActivity() {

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
            userAgentString = "Mozilla/5.0 (Linux; Android 9; TV) AppleWebKit/537.36 " +
                "Chrome/119 Mobile Safari/537.36"
            cacheMode = WebSettings.LOAD_DEFAULT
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
