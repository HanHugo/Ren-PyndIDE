package com.renpy.mobile

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import com.renpy.mobile.i18n.t

/**
 * 在线更新检查：从 GitHub Releases 拉取最新版本信息。
 *
 * 数据源为仓库 [HanHugo/Ren-PyndIDE](https://github.com/HanHugo/Ren-PyndIDE) 的最新 Release：
 * - tag_name       → 版本号（如 v0.5.0）
 * - name / body    → 版本标题 / Markdown 更新公告
 * - assets[].browser_download_url → 首个 .apk 的直接下载链接（找不到则用 html_url 发布页）
 *
 * 不再依赖旧的 yuju.99kpk.top 分发接口。GitHub API 要求带 User-Agent，否则 403。
 */
object UpdateChecker {
    private const val API_LATEST = "https://api.github.com/repos/HanHugo/Ren-PyndIDE/releases/latest"
    private const val USER_AGENT = "RenPyndIDE-UpdateChecker/1.0 (Android)"

    data class UpdateInfo(
        val edition: String,
        val link: String,
        val content: String,
        val msg: String,
    )

    /** 请求最新 Release 信息。成功返回 UpdateInfo，失败抛异常。 */
    suspend fun check(): UpdateInfo = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = URL(API_LATEST).openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 15000
            conn.readTimeout = 15000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            // GitHub API 强制要求 User-Agent，缺失会返回 403
            conn.setRequestProperty("User-Agent", USER_AGENT)

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                val sb = StringBuilder()
                var line: String?
                while (reader.readLine().also { line = it } != null) sb.append(line)
                sb.toString()
            }
            if (code !in 200..299) throw IllegalStateException("HTTP $code")

            val json = JSONObject(text)
            val tag = json.optString("tag_name", "").trim()
            if (tag.isEmpty()) throw IllegalStateException(t("获取更新失败"))

            val htmlUrl = json.optString("html_url", "")
            val title = json.optString("name", "")
            val body = json.optString("body", "")

            // 公告：Markdown 正文通常已自带「## 标题」，避免重复拼接；正文为空时才用标题兜底。
            val content = (if (body.isNotBlank()) body
            else if (title.isNotBlank()) "## $title"
            else "").ifBlank { t("暂无更新公告") }

            // 下载链接：优先找第一个 .apk 的直链，找不到则回退到 Release 发布页。
            val link = firstApkAsset(json.optJSONArray("assets")).ifBlank { htmlUrl }

            UpdateInfo(
                edition = tag,
                link = link,
                content = content,
                msg = title,
            )
        } finally {
            conn?.disconnect()
        }
    }

    /** 从 GitHub assets 数组中挑出第一个 .apk 附件的浏览器下载直链。 */
    private fun firstApkAsset(assets: JSONArray?): String {
        if (assets == null) return ""
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "")
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            val url = asset.optString("browser_download_url", "")
            if (url.isNotBlank()) return url
        }
        return ""
    }

    /**
     * 比较两个版本号，判断 remote 是否比 local 新。
     * 按 "." 分段逐段数字比较，忽略前导 v 与非数字后缀。
     */
    fun isNewer(remote: String, local: String): Boolean {
        val r = normalize(remote)
        val l = normalize(local)
        val rs = r.split(".").map { it.toIntOrNull() ?: 0 }
        val ls = l.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(rs.size, ls.size)) {
            val rv = rs.getOrElse(i) { 0 }
            val lv = ls.getOrElse(i) { 0 }
            if (rv > lv) return true
            if (rv < lv) return false
        }
        return false
    }

    private fun normalize(v: String): String =
        v.trim().lowercase().removePrefix("v").takeWhile { it.isDigit() || it == '.' }
            .trim('.').ifEmpty { "0" }
}
