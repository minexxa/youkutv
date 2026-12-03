package com.youku.tv.data.repo

import com.youku.tv.data.model.Episode
import com.youku.tv.data.model.VideoCard
import com.youku.tv.data.model.VideoDetail
import com.youku.tv.data.remote.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * 优酷数据层：抓取网页端数据（非官方接口，注意限频；沙箱/数据中心 IP 会被风控，真机家庭网络正常）。
 *
 * 解析策略（防御式，多路兜底）：
 *  A. 页面内嵌 JSON：__INITIAL_DATA__ / window.__NUXT__ 等
 *  B. 关键节点字段路径变化大，用递归查找代替固定路径
 *
 * ⚠️ TODO(真机校准)：category/page 接口的分页与字段以真机抓包为准。
 */
object YoukuRepository {

    /** 电视端常用分类（优酷 category id） */
    val categories = linkedMapOf(
        "精选" to "https://www.youku.com/",
        "电视剧" to "https://list.youku.com/category/page?params=%7B%22c%22%3A97%2C%22os%22%3A4%2C%22sd%22%3A4%7D",
        "电影" to "https://list.youku.com/category/page?params=%7B%22c%22%3A100%2C%22os%22%3A4%2C%22sd%22%3A4%7D",
        "综艺" to "https://list.youku.com/category/page?params=%7B%22c%22%3A96%2C%22os%22%3A4%2C%22sd%22%3A4%7D",
        "动漫" to "https://list.youku.com/category/page?params=%7B%22c%22%3A101%2C%22os%22%3A4%2C%22sd%22%3A4%7D",
        "纪录片" to "https://list.youku.com/category/page?params=%7B%22c%22%3A103%2C%22os%22%3A4%2C%22sd%22%3A4%7D",
    )

    // ---------------- 分类列表 ----------------

    suspend fun categoryCards(name: String): List<VideoCard> = withContext(Dispatchers.IO) {
        val url = categories[name] ?: return@withContext emptyList()
        try {
            val body = Http.getText(url)
            parseCardsFromEmbeddedJson(body).ifEmpty { parseCardsFromHtml(body) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    // ---------------- 搜索 ----------------

    suspend fun search(keyword: String): List<VideoCard> = withContext(Dispatchers.IO) {
        try {
            val url = "https://search.youku.com/search/video?keywords=" +
                URLEncoder.encode(keyword, "UTF-8")
            val body = Http.getText(url)
            parseCardsFromEmbeddedJson(body).ifEmpty { parseCardsFromHtml(body) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    // ---------------- 详情 + 分集 ----------------

    suspend fun detail(vid: String): VideoDetail? = withContext(Dispatchers.IO) {
        try {
            val body = Http.getText("https://v.youku.com/v_show/id_$vid.html")
            val json = extractScriptJson(body, "__INITIAL_DATA__") ?: return@withContext null
            val root = JSONObject(json)
            // 用递归查找字段，避免固定路径在改版后失效
            val title = findFirstString(root, "title")
            val poster = findFirstString(root, "img") ?: findFirstString(root, "poster")
            val showId = findFirstString(root, "showId")
            val desc = findFirstString(root, "description") ?: findFirstString(root, "subTitle")
            val score = findFirstString(root, "score")
            val episodes = parseEpisodes(root)
            VideoDetail(title ?: "未知标题", vid, showId, poster, desc, score, episodes)
        } catch (e: Exception) {
            null
        }
    }

    private fun parseEpisodes(root: JSONObject): List<Episode> {
        val list = mutableListOf<Episode>()
        // 在 JSON 里寻找形如 { "vid": "XX..", "title": "第01集" } 的节点集合
        val videos = findArrays(root, "videos").ifEmpty { findArrays(root, "episodes") }
        for (arr in videos) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val v = o.optString("vid").ifEmpty { o.optString("videoId") }
                val t = o.optString("title").ifEmpty { "第${i + 1}集" }
                if (v.isNotEmpty()) list.add(Episode(t, v))
            }
            if (list.isNotEmpty()) break
        }
        return list.distinctBy { it.vid }
    }

    // ---------------- 卡片解析 ----------------

    private fun parseCardsFromEmbeddedJson(html: String): List<VideoCard> {
        val out = mutableListOf<VideoCard>()
        for (marker in listOf("__INITIAL_DATA__", "__NUXT__", "pageData")) {
            val json = extractScriptJson(html, marker) ?: continue
            val root = runCatching { JSONObject(json) }.getOrNull() ?: continue
            // 收集所有形似"视频卡片"的节点
            collectCards(root, out)
            if (out.isNotEmpty()) break
        }
        return out.distinctBy { it.vid }.take(60)
    }

    private fun collectCards(node: Any?, out: MutableList<VideoCard>) {
        when (node) {
            is JSONObject -> {
                val vid = node.optString("vid")
                val title = node.optString("title")
                val img = node.optString("img")
                if (vid.startsWith("X") && title.isNotEmpty() && img.isNotEmpty()) {
                    out.add(VideoCard(
                        title = title,
                        vid = vid,
                        showId = node.optString("showId").ifEmpty { null },
                        poster = if (img.startsWith("//")) "https:$img" else img,
                        sub = node.optString("subTitle").ifEmpty { null },
                    ))
                }
                node.keys().forEachRemaining { collectCards(node.opt(it), out) }
            }
            is JSONArray -> for (i in 0 until node.length()) collectCards(node.opt(i), out)
        }
    }

    private fun parseCardsFromHtml(html: String): List<VideoCard> {
        val out = mutableListOf<VideoCard>()
        val doc = org.jsoup.Jsoup.parse(html)
        for (a in doc.select("a[href*=v_show/id_]")) {
            val href = a.attr("href")
            val vid = Regex("""id_([A-Za-z0-9=]+)""").find(href)?.groupValues?.get(1) ?: continue
            val title = a.attr("title").ifEmpty { a.text() }
            if (title.isEmpty()) continue
            val img = a.selectFirst("img")?.attr("src")?.let {
                if (it.startsWith("//")) "https:$it" else it
            }
            out.add(VideoCard(title, vid, null, img, null))
        }
        return out.distinctBy { it.vid }.take(60)
    }

    // ---------------- JSON 工具 ----------------

    /** 从 HTML 提取 `var NAME = {..}` 的完整 JSON（括号配平） */
    private fun extractScriptJson(html: String, marker: String): String? {
        val idx = html.indexOf(marker)
        if (idx < 0) return null
        val start = html.indexOf('{', idx)
        if (start < 0) return null
        var depth = 0; var inStr = false; var esc = false
        for (i in start until html.length) {
            val c = html[i]
            if (esc) { esc = false; continue }
            when {
                c == '\\' && inStr -> esc = true
                c == '"' -> inStr = !inStr
                !inStr && c == '{' -> depth++
                !inStr && c == '}' -> {
                    depth--
                    if (depth == 0) return html.substring(start, i + 1)
                }
            }
        }
        return null
    }

    /** 递归查找第一个命中的字符串字段 */
    private fun findFirstString(node: Any?, key: String): String? = when (node) {
        is JSONObject -> {
            if (node.has(key) && node.opt(key) is String && (node.getString(key)).isNotEmpty())
                node.getString(key)
            else node.keys().asSequence().mapNotNull { findFirstString(node.opt(it), key) }.firstOrNull()
        }
        is JSONArray -> (0 until node.length())
            .asSequence().mapNotNull { findFirstString(node.opt(it), key) }.firstOrNull()
        else -> null
    }

    /** 递归收集名字匹配的数组 */
    private fun findArrays(node: Any?, key: String, out: MutableList<JSONArray> = mutableListOf())
        : List<JSONArray> {
        when (node) {
            is JSONObject -> {
                (node.optJSONArray(key))?.let { out.add(it) }
                node.keys().forEachRemaining { findArrays(node.opt(it), key, out) }
            }
            is JSONArray -> for (i in 0 until node.length()) findArrays(node.opt(i), key, out)
        }
        return out
    }
}
