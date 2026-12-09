package com.youku.tv.data.repo

import android.util.Log
import com.youku.tv.data.model.Episode
import com.youku.tv.data.model.VideoCard
import com.youku.tv.data.model.VideoDetail
import com.youku.tv.data.remote.Http
import com.youku.tv.data.remote.WebViewFetcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * 优酷数据层。
 *
 * 主策略：HTTP 拿 SSR 页面内嵌的 `window.__INITIAL_DATA__`，从中提取卡片（快、稳）。
 * 兜底：SSR 结构变更时，用隐藏 WebView 渲染后的 HTML 再解析一次。
 * 所有解析均捕获 Throwable（部分 TV 系统类库会抛 Error），失败只表现为无数据。
 *
 * 2026-12 适配：
 * - 分类入口从 list.youku.com/category/page（已 302 回首页）改为 /ku/<pathName>
 * - 搜索入口从 search.youku.com/search/video（已失效）改为 /search_video?keyword=
 * - 内嵌 JSON 含非标准 `undefined`，需先归一化，否则 org.json 直接抛错
 * - 卡片字段从 vid/title/img 改为 previewInfo.videoId / img，ID 有 X 前缀
 */
object YoukuRepository {

    private const val TAG = "YoukuTV-DATA"

    /** 电视端常用分类，pathName 取自优酷首页导航的 navList */
    val categories = linkedMapOf(
        "精选" to "https://www.youku.com/ku/webhome",
        "电视剧" to "https://www.youku.com/ku/webtv",
        "电影" to "https://www.youku.com/ku/webmovie",
        "综艺" to "https://www.youku.com/ku/webvariety",
        "动漫" to "https://www.youku.com/ku/webcomic",
        "纪录片" to "https://www.youku.com/ku/webdocumentary",
    )

    // ---------------- 分类列表 ----------------

    suspend fun categoryCards(name: String): List<VideoCard> = withContext(Dispatchers.IO) {
        val url = categories[name] ?: return@withContext emptyList()
        // HTTP 优先：SSR 已包含完整首屏数据；WebView 每页要等 1.5s，仅作结构变更时的兜底
        val cards = fromHttp(url).ifEmpty { fromWebViewHtml(url) }
        Log.i(TAG, "分类[$name] 取得 ${cards.size} 条")
        cards
    }

    // ---------------- 搜索 ----------------

    suspend fun search(keyword: String): List<VideoCard> = withContext(Dispatchers.IO) {
        val url = "https://search.youku.com/search_video?keyword=" +
            URLEncoder.encode(keyword, "UTF-8")
        val cards = fromHttp(url).ifEmpty { fromWebViewHtml(url) }
        Log.i(TAG, "搜索[$keyword] 取得 ${cards.size} 条")
        cards
    }

    // ---------------- 详情 + 分集 ----------------

    suspend fun detail(vid: String, title: String = ""): VideoDetail? = withContext(Dispatchers.IO) {
        val pageUrl = "https://v.youku.com/v_show/id_$vid.html"
        // 1) 裸 HTML 内嵌 JSON
        var result = parseDetailFromHtml(vid, runCatching { Http.getText(pageUrl) }.getOrNull())
        // 2) WebView 渲染兜底
        if (result == null) {
            result = parseDetailFromHtml(vid, WebViewFetcher.fetchHtml(pageUrl))
        }
        // 3) 分集列表：播放页 SSR 只有单集信息，用剧名搜索补齐（优酷搜索页带首尾集）
        if (result != null && result.episodes.isEmpty() && title.isNotBlank()) {
            val episodes = episodesFromSearch(title)
            if (episodes.isNotEmpty()) result = result.copy(episodes = episodes)
        }
        Log.i(TAG, "详情[$vid] ${if (result != null) "OK 分集${result.episodes.size}" else "失败"}")
        result
    }

    /** 从剧名搜索页的 SSR 里提取同名的视频条目作为分集（接口只给首尾几集） */
    private suspend fun episodesFromSearch(title: String): List<Episode> {
        val key = title.replace(Regex("""第\s*\d+\s*集.*$"""), "").trim().take(12)
        if (key.length < 2) return emptyList()
        val url = "https://search.youku.com/search_video?keyword=" + URLEncoder.encode(key, "UTF-8")
        val html = runCatching { Http.getText(url) }.getOrNull() ?: return emptyList()
        val json = extractScriptJson(html, "__INITIAL_DATA__") ?: return emptyList()
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<Episode>()
        root.optJSONArray("originNodes")?.let { collectEpisodes(it, key, out) }
        return out.distinctBy { it.vid }
            .sortedBy { epOrder(it.title) }
            .take(60)
    }

    private fun collectEpisodes(node: Any?, key: String, out: MutableList<Episode>) {
        when (node) {
            is JSONObject -> {
                val t = node.optString("title")
                val v = node.optString("videoId").takeIf { it.isValidVid() }
                if (t.contains(key) && v != null) out.add(Episode(t, v))
                node.keys().forEachRemaining { collectEpisodes(node.opt(it), key, out) }
            }
            is JSONArray -> for (i in 0 until node.length()) collectEpisodes(node.opt(i), key, out)
        }
    }

    private fun epOrder(title: String): Int =
        Regex("""(\d+)""").find(title)?.groupValues?.get(1)?.toIntOrNull() ?: Int.MAX_VALUE

    private fun parseDetailFromHtml(fallbackVid: String, body: String?): VideoDetail? {
        if (body == null) return null
        return try {
            val json = extractScriptJson(body, "__INITIAL_DATA__") ?: return null
            val root = JSONObject(json)
            // 播放页关键信息在 pageMap.extra（2026-12 实测字段路径）
            val extra = root.optJSONObject("pageMap")?.optJSONObject("extra")
            val showName = extra?.optString("showName").takeUnless { it.isNullOrBlank() }
            // 标题优先用剧名（"嫁金钗"），比带集数的 "嫁金钗 21" 更适合做搜索兜底和展示
            val title = showName
                ?: extra?.optString("videoTitle").takeUnless { it.isNullOrBlank() }
                ?: findFirstString(root, "introTitle") ?: "未知标题"
            val poster = extra?.optString("videoImg").takeUnless { it.isNullOrBlank() }
                ?: extra?.optString("showImg").takeUnless { it.isNullOrBlank() }
                ?: extra?.optString("videoImgV").takeUnless { it.isNullOrBlank() }
            val showId = extra?.optString("showId").takeUnless { it.isNullOrBlank() }
            val desc = findFirstString(root, "introTitle")
                ?: findFirstString(root, "description")
                ?: findFirstString(root, "showSubtitle")
                ?: extra?.optString("showSubtitle").takeUnless { it.isNullOrBlank() }
            val score = findFirstString(root, "score")
            val episodes = parseEpisodes(root)
            VideoDetail(title,
                extra?.optString("videoId").takeUnless { it.isNullOrBlank() } ?: fallbackVid,
                showId, normalizeImg(poster), desc, score, episodes)
        } catch (t: Throwable) {
            Log.w(TAG, "详情解析失败: ${t.message}")
            null
        }
    }

    /**
     * 从播放页 SSR 提取完整选集列表。
     *
     * 2026-12 实测：选集在 moduleList[].components[] 中 title=="选集" 的组件里，
     * 每集 vid 存在 item.action_value（JUMP_TO_VIDEO），标题在 item.title。
     * 老实现只找 videos/episodes 数组，实际页面无此结构 → 剧集列表永远为空。
     * 组件尾部会混入"猜你喜欢"（vid 为非法 UTF-8 替换字符），isValidVid 会过滤掉。
     */
    private fun parseEpisodes(root: JSONObject): List<Episode> {
        val list = mutableListOf<Episode>()
        // 1) 首选：选集组件（itemList 中含 JUMP_TO_VIDEO + action_value 的项）
        findArrays(root, "itemList").forEach { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val action = o.optString("action_type")
                if (action.isNotBlank() && action != "JUMP_TO_VIDEO") continue
                val v = o.optString("action_value").ifEmpty { o.optString("videoId") }
                    .ifEmpty { o.optString("vid") }
                if (!v.isValidVid()) continue
                val rawTitle = o.optString("title")
                val t = rawTitle.ifEmpty {
                    o.optString("stageStr").ifEmpty { "第${list.size + 1}集" }
                }
                list.add(Episode(t, v))
            }
        }
        if (list.isNotEmpty()) {
            // 正片优先：只保留"第N集"格式的条目；花絮/看点等无集数的项作为兜底
            val numbered = list.filter { Regex("""第\s*\d+\s*集""").containsMatchIn(it.title) }
            return (if (numbered.isNotEmpty()) numbered else list).distinctBy { it.vid }
        }

        // 2) 兼容旧结构：videos / episodes 数组
        val videos = findArrays(root, "videos").ifEmpty { findArrays(root, "episodes") }
        for (arr in videos) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val v = o.optString("vid").ifEmpty { o.optString("videoId") }
                if (!v.isValidVid()) continue
                val t = o.optString("title").ifEmpty { "第${i + 1}集" }
                list.add(Episode(t, v))
            }
            if (list.isNotEmpty()) break
        }
        return list.distinctBy { it.vid }
    }

    // ---------------- HTTP / WebView 抓取 ----------------

    private fun fromHttp(url: String): List<VideoCard> = try {
        parseCardsFromEmbeddedJson(Http.getText(url))
    } catch (t: Throwable) {
        Log.w(TAG, "HTTP 抓取失败: ${t.message}")
        emptyList()
    }

    private suspend fun fromWebViewHtml(url: String): List<VideoCard> = try {
        val html = WebViewFetcher.fetchHtml(url)
        if (html.isNullOrBlank()) emptyList()
        else parseCardsFromEmbeddedJson(html).ifEmpty { parseCardsFromHtml(html) }
    } catch (t: Throwable) {
        Log.w(TAG, "WebView 兜底失败: ${t.message}")
        emptyList()
    }

    // ---------------- SSR 卡片提取 ----------------

    private fun parseCardsFromEmbeddedJson(html: String): List<VideoCard> {
        for (marker in listOf("__INITIAL_DATA__", "__NUXT__", "pageData")) {
            val json = extractScriptJson(html, marker) ?: continue
            val root = runCatching { JSONObject(json) }.getOrNull() ?: continue
            val out = mutableListOf<VideoCard>()
            // 新首页/分类：moduleList > components > itemList；搜索页：pageComponentList / originNodes
            root.optJSONArray("moduleList")?.let { collectCards(it, out) }
            root.optJSONArray("originNodes")?.let { collectCards(it, out) }
            root.optJSONArray("pageComponentList")?.let { collectCards(it, out) }
            if (out.isEmpty()) collectCards(root, out)
            // 同一 vid 可能在多处出现，优先保留带封面的那条
            val cards = out.sortedByDescending { it.poster != null }
                .distinctBy { it.vid }.take(60)
            if (cards.isNotEmpty()) return cards
        }
        return emptyList()
    }

    /** 递归识别卡片：必须有非空 title 和 X 前缀的 videoId */
    private fun collectCards(node: Any?, out: MutableList<VideoCard>) {
        when (node) {
            is JSONObject -> {
                val title = node.optString("title").takeIf { it.isNotBlank() }
                val videoId = node.optString("videoId").takeIf { it.isValidVid() }
                    ?: node.optJSONObject("previewInfo")?.optString("videoId")?.takeIf { it.isValidVid() }
                if (title != null && videoId != null) {
                    val img = node.optString("img").ifBlank { node.optString("hImg") }
                        .ifBlank { node.optString("thumbUrl") }
                        .ifBlank { node.optJSONObject("posterDTO")?.optString("vThumbUrl").orEmpty() }
                        .ifBlank { node.optString("sourceImg").orEmpty() }
                    val rawShowId = node.optString("action_value")
                        .ifBlank { node.optJSONObject("action")?.optString("value").orEmpty() }
                    val showId = rawShowId.takeIf { it.matches(showIdRegex) }
                    val sub = node.optString("subtitle")
                        .ifBlank { node.optString("feature") }
                        .ifBlank { node.optString("lbTexts") }
                    out.add(VideoCard(title, videoId, showId, normalizeImg(img),
                        sub.takeIf { it.isNotBlank() }))
                }
                node.keys().forEachRemaining { collectCards(node.opt(it), out) }
            }
            is JSONArray -> for (i in 0 until node.length()) collectCards(node.opt(i), out)
        }
    }

    /** 纯正则 HTML 兜底（不依赖第三方 HTML 库：TV 系统预装老版 jsoup 会引发 NoSuchMethodError） */
    private fun parseCardsFromHtml(html: String): List<VideoCard> {
        val out = mutableListOf<VideoCard>()
        val vidHrefRegex = Regex("v_show/id_([A-Za-z0-9=]+)", RegexOption.IGNORE_CASE)
        val aTagRegex = Regex(
            """<a\s[^>]*href=[^>]*v_show/id_[A-Za-z0-9=]+[^>]*>.*?</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val titleAttrRegex = Regex("""title=["']([^"']{1,100})["']""")
        val imgSrcRegex = Regex("""(?:data-src|src)=["']([^"']*(?:ykimg|alicdn)[^"']*)["']""", RegexOption.IGNORE_CASE)
        val tagStripRegex = Regex("<[^>]*>")
        for (m in aTagRegex.findAll(html)) {
            val tag = m.value
            val vid = vidHrefRegex.find(tag)?.groupValues?.get(1) ?: continue
            if (vid.isEmpty()) continue
            val title = titleAttrRegex.find(tag)?.groupValues?.get(1)
                ?: tagStripRegex.replace(tag.substringAfter(">"), "").trim()
            if (title.isEmpty()) continue
            out.add(VideoCard(title, vid, null, normalizeImg(
                imgSrcRegex.find(tag)?.groupValues?.get(1)), null))
        }
        return out.distinctBy { it.vid }.take(60)
    }

    // ---------------- 工具 ----------------

    private fun String.isValidVid(): Boolean = startsWith("X") && length > 4

    private val showIdRegex = Regex("[0-9a-f]{20}")

    private fun normalizeImg(src: String?): String? {
        val s = src?.trim().orEmpty()
        if (s.isEmpty() || s.startsWith("data:")) return null
        return if (s.startsWith("//")) "https:$s" else s
    }

    /** 页面内嵌 JS 对象里的 `undefined` 不是合法 JSON，先归一化为 null */
    private val undefinedRegex = Regex("""(:\s*|\[\s*|,\s*)undefined(?=\s*[,\]}])""")

    /** 从 HTML 提取 `window.NAME = {..}` 的完整 JSON（括号配平） */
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
                    if (depth == 0) {
                        return html.substring(start, i + 1).replace(undefinedRegex, "$1null")
                    }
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
