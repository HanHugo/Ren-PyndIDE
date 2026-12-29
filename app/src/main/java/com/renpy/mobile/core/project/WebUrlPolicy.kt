package com.renpy.mobile.core.project

/** WebView 地址白名单策略（纯 JVM，可单测）：只允许 http/https/about，拒绝 file:/javascript:/data: 等。 */
object WebUrlPolicy {

    private val BLOCKED_PREFIXES = listOf(
        "file:", "javascript:", "data:", "content:", "intent:", "vbscript:", "jar:", "ftp:",
    )

    fun isBlockedNavigation(url: String): Boolean {
        val u = url.trim().lowercase()
        return BLOCKED_PREFIXES.any { u.startsWith(it) }
    }

    fun normalize(input: String): String? {
        val raw = input.trim()
        if (raw.isBlank() || isBlockedNavigation(raw)) return null
        if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) return raw
        if (raw.startsWith("about:", true)) return "about:blank"
        if (raw.startsWith("//")) return "https:$raw"
        // 其他显式 scheme://（如 customapp://）不交给内嵌 WebView 加载
        if (Regex("^[A-Za-z][A-Za-z0-9+.-]*://").containsMatchIn(raw)) return null
        return "https://$raw"
    }
}
