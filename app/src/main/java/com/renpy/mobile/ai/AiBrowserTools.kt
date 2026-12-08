package com.renpy.mobile.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * AI 浏览器工具：联网抓取网页正文 + 关键词搜索。
 * 纯标准库 HttpURLConnection 实现，无 OkHttp/Jsoup 依赖，与项目现有网络风格一致。
 * HTML 用正则去脚本/样式/标签，转可读纯文本回灌给模型。
 */
object AiBrowserTools {

    private typealias ToolOutcome = AiNativeTools.ToolOutcome

    private const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36"

    /** 抓取网页正文：跟随重定向，解析 <title> 与正文纯文本。 */
    suspend fun browse(args: JSONObject): ToolOutcome = withContext(Dispatchers.IO) {
        val url = args.optString("url").trim()
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true))
            return@withContext ToolOutcome(false, "网址无效", "url must start with http:// or https://")
        val maxChars = args.optInt("max_chars", 12000).coerceIn(500, 60000)
        try {
            val html = fetch(url)
                ?: return@withContext ToolOutcome(false, "抓取失败：无响应", "fetch returned null: $url")
            val title = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.get(1)?.let { cleanText(it) }.takeIf { !it.isNullOrBlank() }
            val body = htmlToText(html)
            val text = buildString {
                if (!title.isNullOrBlank()) { appendLine("标题：$title"); appendLine() }
                append(body)
            }
            val shown = if (text.length > maxChars) text.take(maxChars) + "\n…(已截断，共 ${text.length} 字符)" else text
            ToolOutcome(true, "已读取网页${if (!title.isNullOrBlank()) "「$title」" else ""}",
                "URL: $url\n${shown.ifBlank { "(网页无正文内容，可能是动态渲染页面)" }}")
        } catch (e: Exception) {
            ToolOutcome(false, "抓取失败：${e.message}", "browse error: ${e.message}")
        }
    }

    /** 联网搜索：DuckDuckGo HTML 版解析，失败回退 Bing。 */
    suspend fun webSearch(args: JSONObject): ToolOutcome = withContext(Dispatchers.IO) {
        val query = args.optString("query").trim()
        if (query.isBlank())
            return@withContext ToolOutcome(false, "缺少搜索词", "query is required")
        val limit = args.optInt("limit", 6).coerceIn(1, 15)
        val encoded = URLEncoder.encode(query, "UTF-8")
        var results = parseDuckDuckGo(fetch("https://html.duckduckgo.com/html/?q=$encoded") ?: "", limit)
        var engine = "DuckDuckGo"
        if (results.isEmpty()) {
            results = parseBing(fetch("https://www.bing.com/search?q=$encoded") ?: "", limit)
            engine = "Bing"
        }
        if (results.isEmpty())
            return@withContext ToolOutcome(false, "搜索无结果或网络不可用",
                "搜索「$query」未取到结果。可能网络不可用，或搜索引擎页面结构变化。请检查网络后重试。")
        val sb = StringBuilder("搜索「$query」结果（$engine，${results.size} 条）：\n")
        results.forEachIndexed { i, r ->
            sb.appendLine("${i + 1}. ${r.title}")
            sb.appendLine("   ${r.url}")
            if (r.snippet.isNotBlank()) sb.appendLine("   ${r.snippet}")
        }
        ToolOutcome(true, "搜索到 ${results.size} 条结果", sb.toString())
    }

    // ── HTTP ──
    private fun fetch(urlStr: String, redirectLeft: Int = 3): String? {
        var conn: HttpURLConnection? = null
        try {
            conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 15000
            conn.readTimeout = 20000
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            conn.instanceFollowRedirects = false
            when (conn.responseCode) {
                in 200..299 -> {
                    val enc = conn.contentEncoding ?: "UTF-8"
                    val reader = BufferedReader(InputStreamReader(conn.inputStream, charsetOf(enc)))
                    return reader.use { it.readText() }
                }
                301, 302, 303, 307, 308 -> {
                    if (redirectLeft <= 0) return null
                    val loc = conn.getHeaderField("Location") ?: return null
                    val next = if (loc.startsWith("http", true)) loc else
                        URL(URL(urlStr), loc).toString()
                    return fetch(next, redirectLeft - 1)
                }
                else -> return null
            }
        } catch (e: Exception) {
            throw e
        } finally {
            conn?.disconnect()
        }
    }

    private fun charsetOf(enc: String?): java.nio.charset.Charset = try {
        when {
            enc.isNullOrBlank() -> StandardCharsets.UTF_8
            enc.equals("GB2312", true) || enc.equals("GBK", true) -> java.nio.charset.Charset.forName("GB18030")
            else -> java.nio.charset.Charset.forName(enc)
        }
    } catch (_: Exception) { StandardCharsets.UTF_8 }

    // ── HTML → 文本 ──
    private fun htmlToText(html: String): String {
        var s = html
        // 去掉不可见区块
        s = s.replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
        s = s.replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
        s = s.replace(Regex("<(nav|footer|header|noscript|svg)[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE), " ")
        // 块级标签换行
        s = s.replace(Regex("</?(p|div|br|li|h[1-6]|tr|section|article|pre|blockquote)[^>]*>", RegexOption.IGNORE_CASE), "\n")
        s = s.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        // 去其余标签
        s = s.replace(Regex("<[^>]+>"), " ")
        s = cleanText(s)
        // 折叠多余空行
        return s.lineSequence().map { it.trim() }.filter { it.isNotBlank() }
            .joinToString("\n").replace(Regex("\n{3,}"), "\n\n")
    }

    private fun cleanText(s: String): String = s
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
        .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
        .replace(Regex("&#(\\d+);")) { it.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: " " }
        .replace(Regex("\\s+"), " ").trim()

    private data class SearchResult(val title: String, val url: String, val snippet: String)

    private fun parseDuckDuckGo(html: String, limit: Int): List<SearchResult> {
        val out = mutableListOf<SearchResult>()
        // 结果块：result__a 链接 + result__snippet 摘要
        val blockRegex = Regex("class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>([\\s\\S]*?)</a>", RegexOption.IGNORE_CASE)
        val snippetRegex = Regex("class=\"result__snippet\"[^>]*>([\\s\\S]*?)</a>", RegexOption.IGNORE_CASE)
        val snippets = snippetRegex.findAll(html).map { cleanText(it.groupValues[1]) }.toList()
        for ((i, m) in blockRegex.findAll(html).withIndex()) {
            if (out.size >= limit) break
            var rawUrl = m.groupValues[1]
            // DDG 跳转链接：//duckduckgo.com/l/?uddg=真实URL
            val uddg = Regex("uddg=([^&]+)").find(rawUrl)?.groupValues?.get(1)
            if (uddg != null) rawUrl = URLDecoder.decode(uddg, "UTF-8")
            if (rawUrl.startsWith("//")) rawUrl = "https:$rawUrl"
            val title = cleanText(m.groupValues[2])
            if (title.isBlank() || !rawUrl.startsWith("http")) continue
            val snippet = snippets.getOrNull(i) ?: ""
            out += SearchResult(title, rawUrl, snippet)
        }
        return out
    }

    private fun parseBing(html: String, limit: Int): List<SearchResult> {
        val out = mutableListOf<SearchResult>()
        val blockRegex = Regex("<li class=\"b_algo\"[\\s\\S]*?<h2[^>]*>\\s*<a[^>]*href=\"([^\"]+)\"[^>]*>([\\s\\S]*?)</a>[\\s\\S]*?</li>", RegexOption.IGNORE_CASE)
        for (m in blockRegex.findAll(html)) {
            if (out.size >= limit) break
            val url = m.groupValues[1]
            val title = cleanText(m.groupValues[2])
            val snippet = Regex("<p[^>]*>([\\s\\S]*?)</p>", RegexOption.IGNORE_CASE)
                .find(m.value)?.groupValues?.get(1)?.let { cleanText(it) } ?: ""
            if (title.isBlank() || !url.startsWith("http")) continue
            out += SearchResult(title, url, snippet)
        }
        return out
    }
}
