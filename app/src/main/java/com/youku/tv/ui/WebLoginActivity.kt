package com.youku.tv.ui

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import com.youku.tv.R
import com.youku.tv.auth.SessionManager

/** 备用登录入口：WebView 打开官方登录页（扫码接口异常时使用，同样是用户自己在官方页面操作） */
class WebLoginActivity : AppCompatActivity() {

    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_web)
        webView = findViewById(R.id.webView)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            userAgentString =
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/119 Safari/537.36"
        }
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                // 每次页面完成都尝试捕获 Cookie（登录成功跳转后 P_sck 等会写入）
                SessionManager.captureFromWebView("https://www.youku.com/")
                if (SessionManager.isLoggedIn()) finish()
            }
        }
        webView.loadUrl("https://passport.youku.com/userlogin/")
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}
