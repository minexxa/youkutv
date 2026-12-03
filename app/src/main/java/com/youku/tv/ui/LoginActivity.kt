package com.youku.tv.ui

import android.graphics.Bitmap
import android.os.Bundle
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.youku.tv.R
import com.youku.tv.auth.QrLoginHelper
import com.youku.tv.auth.SessionManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 扫码登录页（纯原生，无账密输入）：
 * 屏幕显示二维码 → 手机优酷App扫码确认 → 轮询状态 → 登录态落库。
 * 登录成功后播放清晰度/内容权限完全跟随账号本身。
 */
class LoginActivity : AppCompatActivity() {

    private var pollJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)
        val ivQr = findViewById<ImageView>(R.id.ivQr)
        val tvStatus = findViewById<TextView>(R.id.tvStatus)
        // 备用：点击状态文字可切换到网页登录（扫码接口异常时）
        tvStatus.setOnClickListener {
            startActivity(android.content.Intent(this, WebLoginActivity::class.java))
        }
        startLogin(ivQr, tvStatus)
    }

    private fun startLogin(ivQr: ImageView, tvStatus: TextView) {
        tvStatus.text = getString(R.string.login_waiting)
        pollJob?.cancel()
        pollJob = lifecycleScope.launch {
            try {
                val qr = QrLoginHelper.generate()
                ivQr.setImageBitmap(QrLoginHelper.render(qr.content, 640))
                pollLoop(qr.lgToken, tvStatus)
            } catch (e: Exception) {
                tvStatus.text = getString(R.string.login_failed) + "：${e.message}"
                delay(4000)
                if (isActive) startLogin(ivQr, tvStatus) // 自动重试一次
            }
        }
    }

    private suspend fun pollLoop(lgToken: String, tvStatus: TextView) {
        while (isActive) {
            val r = QrLoginHelper.poll(lgToken)
            when (r.state) {
                QrLoginHelper.STATE_WAITING -> tvStatus.text = getString(R.string.login_waiting)
                QrLoginHelper.STATE_SCANNED -> tvStatus.text = getString(R.string.login_scanned)
                QrLoginHelper.STATE_EXPIRED -> {
                    tvStatus.text = getString(R.string.login_expired)
                    startLogin(findViewById(R.id.ivQr), tvStatus)
                    return
                }
                QrLoginHelper.STATE_SUCCESS -> {
                    tvStatus.text = getString(R.string.login_success)
                    SessionManager.isLoggedIn() // 触发一次 Cookie 读取确认
                    finish()
                    return
                }
                else -> tvStatus.text = r.message
            }
            delay(2000)
        }
    }

    override fun onDestroy() {
        pollJob?.cancel()
        super.onDestroy()
    }
}
