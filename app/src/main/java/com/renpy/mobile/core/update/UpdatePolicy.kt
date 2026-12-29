package com.renpy.mobile.core.update

import com.renpy.mobile.core.extension.JsonLite
import java.io.File
import java.security.MessageDigest

/**
 * 更新 Release 解析与 SHA-256 校验纯 JVM 策略（不依赖 org.json，可直接单测）。
 *
 * 修复旧 UpdateChecker 痛点：
 * - 旧实现盲抓 assets 里第一个 .apk（上游同一 Release 挂多个不同内容/ABI/签名 APK 时会拿错）；
 * - 现在按 preferredAbis 确定性排序、排除 debug 包优先正式包、拒绝非 https 下载链接，
 *   并解析 GitHub Release asset 的 digest 字段（"sha256:<hex>"）供下载后校验。
 */
object UpdatePolicy {

    data class ApkAsset(
        val name: String,
        val url: String,
        val sha256: String,
        val sizeBytes: Long,
        val abiTag: String,
        val isDebugVariant: Boolean,
    )

    data class ReleaseData(
        val tag: String,
        val htmlUrl: String,
        val title: String,
        val body: String,
        val assets: List<ApkAsset>,
        val preferred: ApkAsset?,
    ) {
        val hasDirectApk: Boolean get() = preferred != null
    }

    fun abiTagOf(fileName: String): String {
        val n = fileName.lowercase()
        return when {
            n.contains("arm64-v8a") || n.contains("arm64") -> "arm64-v8a"
            n.contains("armeabi-v7a") || n.contains("arm32") || n.contains("v7a") -> "armeabi-v7a"
            n.contains("x86_64") || n.contains("x64") -> "x86_64"
            n.contains("universal") || n.contains("all-abi") || n.contains("noabi") -> "universal"
            else -> "unknown"
        }
    }

    fun isDebugAssetName(name: String): Boolean {
        val n = name.lowercase()
        return n.contains("debug") || n.contains("-debug") || n.contains("_debug")
    }

    fun extractSha256Digest(obj: Map<String, Any?>): String {
        val digest = (obj["digest"] as? String).orEmpty().trim().lowercase()
        if (digest.startsWith("sha256:")) {
            val hex = digest.removePrefix("sha256:").trim()
            if (isValidSha256Hex(hex)) return hex
        }
        val bare = (obj["sha256"] as? String).orEmpty().trim().lowercase()
        return if (isValidSha256Hex(bare)) bare else ""
    }

    fun isValidSha256Hex(s: String): Boolean =
        s.length == 64 && s.all { it in '0'..'9' || it in 'a'..'f' }

    @Suppress("UNCHECKED_CAST")
    fun parseRelease(
        jsonText: String,
        preferredAbis: List<String> = listOf("arm64-v8a", "universal"),
    ): ReleaseData {
        val root = JsonLite.parseObject(jsonText)
        val tag = (root["tag_name"] as? String).orEmpty().trim()
        val htmlUrl = (root["html_url"] as? String).orEmpty().trim()
        val title = (root["name"] as? String).orEmpty()
        val body = (root["body"] as? String).orEmpty()

        val rawAssets = (root["assets"] as? List<*>) ?: emptyList<Any?>()
        val parsed = ArrayList<ApkAsset>()
        for (item in rawAssets) {
            val m = item as? Map<String, Any?> ?: continue
            val name = (m["name"] as? String).orEmpty()
            val url = (m["browser_download_url"] as? String).orEmpty().trim()
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            if (!url.startsWith("https://", ignoreCase = true)) continue // 拒绝明文 http 下载链接
            val size = (m["size"] as? Number)?.toLong() ?: 0L
            parsed.add(
                ApkAsset(
                    name = name,
                    url = url,
                    sha256 = extractSha256Digest(m),
                    sizeBytes = size,
                    abiTag = abiTagOf(name),
                    isDebugVariant = isDebugAssetName(name),
                )
            )
        }

        val abiOrder = preferredAbis.map { it.lowercase() }
        val sorted = parsed.sortedWith(
            compareBy<ApkAsset> { asset ->
                val abiIdx = abiOrder.indexOf(asset.abiTag)
                if (abiIdx >= 0) abiIdx else abiOrder.size + 1
            }.thenBy { if (it.abiTag == "universal") 0 else 1 }
                .thenBy { if (it.isDebugVariant) 1 else 0 }
                .thenBy { it.name.length }
                .thenBy { it.name },
        )
        return ReleaseData(
            tag = tag,
            htmlUrl = htmlUrl,
            title = title,
            body = body,
            assets = sorted,
            preferred = sorted.firstOrNull(),
        )
    }

    fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(64 * 1024).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** 常量时间比较 SHA-256，防时序侧信道（本地文件校验同样保持好习惯）。 */
    fun verifySha256(file: File, expectedHex: String): Boolean {
        if (!file.isFile) return false
        val exp = expectedHex.trim().lowercase()
        if (!isValidSha256Hex(exp)) return false
        val actual = sha256Hex(file)
        return MessageDigest.isEqual(
            exp.toByteArray(Charsets.US_ASCII),
            actual.toByteArray(Charsets.US_ASCII),
        )
    }

    /** 按 "." 分段逐段数字比较，忽略前导 v 与非数字后缀。 */
    fun isNewer(remote: String, local: String): Boolean {
        val rs = normalizeVer(remote).split(".").map { it.toIntOrNull() ?: 0 }
        val ls = normalizeVer(local).split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(rs.size, ls.size)) {
            val rv = rs.getOrElse(i) { 0 }
            val lv = ls.getOrElse(i) { 0 }
            if (rv > lv) return true
            if (rv < lv) return false
        }
        return false
    }

    private fun normalizeVer(v: String): String =
        v.trim().lowercase().removePrefix("v").takeWhile { it.isDigit() || it == '.' }
            .trim('.').ifEmpty { "0" }
}
