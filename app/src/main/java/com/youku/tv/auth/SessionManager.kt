package com.youku.tv.auth

import android.content.Context
import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

/**
 * 登录态管理：
 * - 原生请求侧：SharedPreferences 持久化 Cookie（域名 -> cookie json）
 * - WebView 侧：android.webkit.CookieManager（WebLoginActivity / 兜底播放共用）
 * 登录态完全来自用户扫码/网页登录，App 不接触账号密码。
 */
object SessionManager {

    private const val PREF = "youku_session"
    private lateinit var pref: Context

    fun init(ctx: Context) {
        pref = ctx.applicationContext
        // 让 WebView 侧 Cookie 立即可用
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(null, true)
    }

    // ---------- 原生请求侧 Cookie ----------

    @Synchronized
    fun saveCookies(url: String, cookies: List<Cookie>) {
        val store = JSONObject(pref.getSharedPreferences(PREF, 0)
            .getString("cookies", "{}") ?: "{}")
        val hostKey = url.toHttpUrlOrNull()?.host ?: return
        val arr = org.json.JSONArray()
        cookies.filter { it.domain.contains(hostKey.split(".").takeLast(2).first()) }
            .forEach { c ->
                arr.put(JSONObject().apply {
                    put("name", c.name); put("value", c.value)
                    put("domain", c.domain); put("path", c.path)
                })
            }
        // 追加（按 name 去重）
        val old = store.optJSONArray(hostKey) ?: org.json.JSONArray()
        val map = linkedMapOf<String, JSONObject>()
        for (i in 0 until old.length()) {
            val o = old.getJSONObject(i); map[o.getString("name")] = o
        }
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i); map[o.getString("name")] = o
        }
        val merged = org.json.JSONArray()
        map.values.forEach { merged.put(it) }
        store.put(hostKey, merged)
        pref.getSharedPreferences(PREF, 0).edit().putString("cookies", store.toString()).apply()

        // 同步到 WebView 侧 CookieManager，保证兜底播放也带登录态
        val cm = CookieManager.getInstance()
        cookies.forEach { cm.setCookie("https://$hostKey/", "${it.name}=${it.value}; Path=${it.path}; Domain=${it.domain}") }
        cm.flush()
    }

    @Synchronized
    fun cookieHeaderFor(url: String): String? {
        val host = url.toHttpUrlOrNull()?.host ?: return null
        val store = JSONObject(pref.getSharedPreferences(PREF, 0)
            .getString("cookies", "{}") ?: "{}")
        val sb = StringBuilder()
        for (key in store.keys()) {
            if (host.endsWith(key.removePrefix(".")) || key.contains(host.substringAfterLast(".", ""))) {
                val arr = store.optJSONArray(key) ?: continue
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    if (sb.isNotEmpty()) sb.append("; ")
                    sb.append(o.getString("name")).append("=").append(o.getString("value"))
                }
            }
        }
        return if (sb.isEmpty()) null else sb.toString()
    }

    fun isLoggedIn(): Boolean {
        val header = cookieHeaderFor("https://www.youku.com/") ?: return false
        // 优酷登录态关键 Cookie：P_sck / yktk 等；此处做宽松判断，接口校准后可收紧
        return listOf("P_sck", "yktk", "stoken").any { header.contains("$it=") }
    }

    fun clear() {
        pref.getSharedPreferences(PREF, 0).edit().remove("cookies").apply()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    }

    /** 从 WebView CookieManager 拉取并持久化（网页登录成功后调用） */
    fun captureFromWebView(url: String) {
        val cm = CookieManager.getInstance()
        val raw = cm.getCookie(url) ?: return
        val httpUrl = url.toHttpUrlOrNull() ?: return
        val cookies = Cookie.parseAll(httpUrl, okhttp3.Headers.headersOf("Set-Cookie", raw))
        if (cookies.isNotEmpty()) saveCookies(url, cookies)
    }
}
