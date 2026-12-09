package com.youku.tv.ui

import android.graphics.drawable.Drawable
import android.os.Bundle
import android.widget.ImageView
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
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
class LoginActivity : FragmentActivity() {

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
                // 优先显示接口返回的官方二维码图片；下载失败再用 zxing 生成兜底链接
                if (!qr.imageUrl.isNullOrBlank()) {
                    Glide.with(ivQr).load(qr.imageUrl)
                        .listener(object : RequestListener<Drawable> {
                            override fun onLoadFailed(
                                e: GlideException?, model: Any?,
                                target: Target<Drawable>, isFirstResource: Boolean
                            ): Boolean {
                                ivQr.setImageBitmap(QrLoginHelper.render(qr.content, 640))
                                return false
                            }
                            override fun onResourceReady(
                                resource: Drawable, model: Any?, target: Target<Drawable>,
                                dataSource: DataSource, isFirstResource: Boolean
                            ): Boolean = false
                        }).into(ivQr)
                } else {
                    ivQr.setImageBitmap(QrLoginHelper.render(qr.content, 640))
                }
                pollLoop(qr.lgToken, tvStatus)
            } catch (e: Exception) {
                tvStatus.text = getString(R.string.login_failed) + "：${e.message}"
                delay(4000)
                if (isActive) startLogin(ivQr, tvStatus) // 自动重试一次
            }
        }
    }

    private suspend fun pollLoop(lgToken: String, tvStatus: TextView) {
        while (true) {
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
                    if (SessionManager.isLoggedIn()) {
                        tvStatus.text = "✓ 登录成功，账号已同步"
                        delay(800)
                        finish()
                    } else {
                        tvStatus.text = "扫码成功，但优酷侧登录态未同步：请点此行用网页方式重新登录"
                    }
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
