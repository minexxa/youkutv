package com.youku.tv.auth

import android.content.Context
import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

/**
 * 登录态管理：
 * - 原生请求侧：SharedPreferences 持久化 Cookie，并作为 OkHttp CookieJar 自动注入
 * - WebView 侧：android.webkit.CookieManager（网页登录 / 兜底播放共用）
 * 登录态完全来自用户扫码/网页登录，App 不接触账号密码。
 */
object SessionManager {

    private const val PREF = "youku_session"
    private lateinit var pref: Context

    fun init(ctx: Context) {
        pref = ctx.applicationContext
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(null, true)
    }

    // ---------- OkHttp CookieJar ----------

    /**
     * 关键：原实现从未给 OkHttpClient 配置 CookieJar，扫码/网页登录返回的
     * Set-Cookie 被全部丢弃，isLoggedIn() 永远是 false。
     */
    object PersistentCookieJar : CookieJar {
        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            if (!::pref.isInitialized) return emptyList()
            val store = JSONObject(pref.getSharedPreferences(PREF, 0)
                .getString("cookies", "{}") ?: "{}")
            val out = mutableListOf<Cookie>()
            for (key in store.keys()) {
                val domain = key.removePrefix(".")
                if (!(url.host == domain || url.host.endsWith(".$domain"))) continue
                val arr = store.optJSONArray(key) ?: continue
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    runCatching {
                        val path = o.optString("path").ifBlank { "/" }
                        if (!url.encodedPath.startsWith(path)) return@runCatching
                        out.add(Cookie.Builder()
                            .name(o.getString("name"))
                            .value(o.getString("value"))
                            .domain(domain)
                            .path(path)
                            .build())
                    }
                }
            }
            return out
        }

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (::pref.isInitialized && cookies.isNotEmpty()) saveCookies(url.toString(), cookies)
        }
    }

    // ---------- Cookie 持久化 ----------

    @Synchronized
    fun saveCookies(url: String, cookies: List<Cookie>) {
        if (!::pref.isInitialized) return
        val store = JSONObject(pref.getSharedPreferences(PREF, 0)
            .getString("cookies", "{}") ?: "{}")
        val hostKey = url.toHttpUrlOrNull()?.host ?: return
        val arr = org.json.JSONArray()
        cookies.forEach { c ->
            arr.put(JSONObject().apply {
                put("name", c.name); put("value", c.value)
                put("domain", c.domain); put("path", c.path)
            })
        }
        // 追加（按 name 去重）
        val old = store.optJSONArray(hostKey) ?: org.json.JSONArray()
        val map = linkedMapOf<String, JSONObject>()
        for (i in 0 until old.length()) {
            val o = old.optJSONObject(i) ?: continue
            map[o.optString("name")] = o
        }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            map[o.optString("name")] = o
        }
        val merged = org.json.JSONArray()
        map.values.forEach { merged.put(it) }
        store.put(hostKey, merged)
        pref.getSharedPreferences(PREF, 0).edit().putString("cookies", store.toString()).apply()

        // 同步到 WebView CookieManager：按 Cookie 自己的 domain 决定作用域
        val cm = CookieManager.getInstance()
        cookies.forEach { c ->
            val schemeHost = "https://" + c.domain.removePrefix(".")
            cm.setCookie(schemeHost, "${c.name}=${c.value}; Path=${c.path}; Domain=${c.domain}")
        }
        cm.flush()
    }

    @Synchronized
    fun cookieHeaderFor(url: String): String? {
        val host = url.toHttpUrlOrNull()?.host ?: return null
        val cookies = PersistentCookieJar.loadForRequest(url.toHttpUrlOrNull() ?: return null)
        if (cookies.isEmpty()) return null
        return cookies.joinToString("; ") { "${it.name}=${it.value}" }
    }

    fun isLoggedIn(): Boolean {
        val header = cookieHeaderFor("https://www.youku.com/") ?: return false
        // 优酷登录态关键 Cookie：P_sck / yktk / stoken 等
        return listOf("P_sck", "yktk", "stoken", "_m_h5_tk").any { header.contains("$it=") }
    }

    fun clear() {
        pref.getSharedPreferences(PREF, 0).edit().remove("cookies").apply()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    }

    /**
     * 从 WebView CookieManager 拉取并持久化。
     * 注意 getCookie() 返回 "a=1; b=2; c=3" 这种多 Cookie 拼接串，
     * 不能当成一个 Set-Cookie 头交给 Cookie.parseAll（原实现只解析出第一个甚至失败）。
     */
    fun captureFromWebView(url: String) {
        val raw = CookieManager.getInstance().getCookie(url) ?: return
        val host = url.toHttpUrlOrNull()?.host ?: return
        val cookies = raw.split(";").mapNotNull { part ->
            val p = part.trim()
            val name = p.substringBefore('=').trim()
            val value = p.substringAfter('=', "").trim()
            if (name.isEmpty() || value.isEmpty()) null else name to value
        }.mapNotNull { (name, value) ->
            runCatching {
                Cookie.Builder().name(name).value(value).domain(host).path("/").build()
            }.getOrNull()
        }
        if (cookies.isNotEmpty()) saveCookies(url, cookies)
    }
}
