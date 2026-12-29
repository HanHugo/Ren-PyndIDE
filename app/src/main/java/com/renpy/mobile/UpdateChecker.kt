package com.renpy.mobile

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.renpy.mobile.core.update.UpdatePolicy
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
        /** 直链命中的具体 APK 资产名（空表示未找到 APK 附件，只能跳发布页）。 */
        val assetName: String = "",
        /** GitHub asset digest 提供的预期 SHA-256（空表示上游未提供，仅做签名校验）。 */
        val expectedSha256: String = "",
        val assetSize: Long = 0L,
        val htmlUrl: String = "",
        val apkAssetCount: Int = 0,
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

            val release = UpdatePolicy.parseRelease(text)
            if (release.tag.isEmpty()) throw IllegalStateException(t("获取更新失败"))

            // 公告：Markdown 正文通常已自带「## 标题」，避免重复拼接；正文为空时才用标题兜底。
            val content = (if (release.body.isNotBlank()) release.body
            else if (release.title.isNotBlank()) "## ${release.title}"
            else "").ifBlank { t("暂无更新公告") }

            // 确定性挑选与当前 ABI 匹配的最佳正式 APK（排除 http 链接，不盲抓第一个）；
            // 找不到 APK 附件时仅提供发布页链接，绝不把 HTML 发布页当 APK 下载。
            val preferred = release.preferred
            UpdateInfo(
                edition = release.tag,
                link = preferred?.url ?: release.htmlUrl,
                content = content,
                msg = release.title,
                assetName = preferred?.name.orEmpty(),
                expectedSha256 = preferred?.sha256.orEmpty(),
                assetSize = preferred?.sizeBytes ?: 0L,
                htmlUrl = release.htmlUrl,
                apkAssetCount = release.assets.size,
            )
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * 比较两个版本号，判断 remote 是否比 local 新。
     * 按 "." 分段逐段数字比较，忽略前导 v 与非数字后缀。
     */
    fun isNewer(remote: String, local: String): Boolean {
        return UpdatePolicy.isNewer(remote, local)
    }
}
