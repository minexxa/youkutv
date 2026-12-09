package com.youku.tv.auth

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.youku.tv.data.remote.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 优酷/淘宝统一账号「扫码登录」流程（原生界面，无需 WebView，无账密输入）。
 *
 * 流程：
 *  1. generate   拿到 lgToken + 二维码内容
 *  2. 用户手机优酷App扫码并确认
 *  3. 轮询 check  10000=等待 / 10001=已扫未确认 / 10004=过期 / 10006=成功（回跳 url 含临时 token）
 *  4. 访问回跳 url 换取正式登录 Cookie，并请求优酷侧同步接口落库
 *
 * ⚠️ TODO(真机校准)：以下端点为淘宝/优酷网页端公开扫码流程，需用真机抓包核对
 * 参数与域名（如 qrlogin.taobao.com vs passport.youku.com 的差异），一次校准即可。
 */
object QrLoginHelper {

    const val STATE_WAITING = 0
    const val STATE_SCANNED = 1
    const val STATE_EXPIRED = 2
    const val STATE_SUCCESS = 3
    const val STATE_ERROR = -1

    /** imageUrl 是接口返回的二维码图片；content 是 zxing 兜底用的扫码链接 */
    data class QrCode(val lgToken: String, val content: String, val imageUrl: String? = null)
    data class PollResult(val state: Int, val message: String)

    /** 生成二维码 */
    suspend fun generate(): QrCode = withContext(Dispatchers.IO) {
        val text = Http.getText(
            "https://qrlogin.taobao.com/qrcodelogin/generateQRCode4Login.do?" +
                "from=youkutv&style=iosapp&defaulturl=https%3A%2F%2Fwww.youku.com"
        )
        val json = JSONObject(stripJsonp(text))
        val token = json.getString("lgToken")
        // 实测接口返回的是 url（二维码图片，//img.alicdn.com/...png），不是 qrCodeURL。
        // 直接用官方二维码图片最可靠，自己拼链接扫出来未必能登录。
        val imageUrl = json.optString("url").takeIf { it.isNotBlank() }?.let {
            if (it.startsWith("//")) "https:$it" else it
        }
        val content = json.optString("qrCodeURL").ifEmpty {
            "https://login.m.taobao.com/qrcodeCheck.htm?lgToken=$token"
        }
        QrCode(token, content, imageUrl)
    }

    /** 轮询扫码状态 */
    suspend fun poll(lgToken: String): PollResult = withContext(Dispatchers.IO) {
        try {
            val text = Http.getText(
                "https://qrlogin.taobao.com/qrcodelogin/qrcodeLoginCheck.do" +
                    "?lgToken=$lgToken&defaulturl=https%3A%2F%2Fwww.youku.com"
            )
            val json = JSONObject(stripJsonp(text))
            when (json.optString("code")) {
                "10000" -> PollResult(STATE_WAITING, "等待扫码")
                "10001" -> PollResult(STATE_SCANNED, "已扫码，待确认")
                "10004" -> PollResult(STATE_EXPIRED, "二维码过期")
                "10006" -> {
                    // 登录成功：访问回跳地址建立会话，OkHttp CookieJar 由 Http 层统一接管
                    val jump = json.optString("url")
                    if (jump.isNotEmpty()) Http.getText(jump)
                    // 同步登录态到优酷域
                    runCatching { Http.getText("https://passport.youku.com/user/cookieSync") }
                    PollResult(STATE_SUCCESS, "登录成功")
                }
                else -> PollResult(STATE_ERROR, json.optString("message", "未知状态"))
            }
        } catch (e: Exception) {
            PollResult(STATE_ERROR, e.message ?: "网络错误")
        }
    }

    /** 把内容渲染成二维码 Bitmap */
    fun render(content: String, size: Int): android.graphics.Bitmap {
        val hints = mapOf(EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.MARGIN to 1)
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints)
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.RGB_565)
        for (x in 0 until size) for (y in 0 until size) {
            bmp.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }
        return bmp
    }

    private fun stripJsonp(s: String): String {
        val start = s.indexOf('{')
        val end = s.lastIndexOf('}')
        return if (start >= 0 && end > start) s.substring(start, end + 1) else s
    }
}
