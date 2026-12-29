package com.renpy.mobile.core.extension

import java.io.File
import java.security.MessageDigest

data class MarketEntry(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val category: String,
    val downloadUrl: String,
    val sha256: String,
    val sizeBytes: Long,
)

data class MarketIndex(
    val name: String,
    val entries: List<MarketEntry>,
)

/**
 * 扩展精选索引 index.json 解析与校验（纯 JVM，不伪造任何内置条目）。
 *
 * index.json 契约：
 * {
 *   "name": "Ren'Py 社区精选",
 *   "version": 1,
 *   "extensions": [
 *     {"id":"com.xxx.ui","name":"...","version":"1.0","author":"...","description":"...",
 *      "category":"ui","downloadUrl":"https://.../ext.zip","sha256":"...","sizeBytes":1234}
 *   ]
 * }
 */
object ExtMarket {
    fun parseIndex(jsonText: String): MarketIndex {
        val root = try {
            JsonLite.parse(jsonText) as? Map<String, Any?> ?: throw IllegalArgumentException("index.json 根节点必须是对象")
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            throw IllegalArgumentException("index.json 不是合法 JSON：${e.message}", e)
        }
        val rawList = root["extensions"] as? List<*> ?: throw IllegalArgumentException("index.json 缺少 extensions 数组")
        val seen = HashSet<String>()
        val entries = ArrayList<MarketEntry>()
        for (item in rawList) {
            val m = item as? Map<String, Any?> ?: continue
            val id = (m["id"] as? String ?: continue).trim()
            val downloadUrl = (m["downloadUrl"] as? String ?: continue).trim()
            if (!id.matches(Regex("[A-Za-z0-9_.-]{2,80}"))) continue
            if (!(downloadUrl.startsWith("https://") || downloadUrl.startsWith("http://"))) continue
            if (!seen.add(id)) continue
            val name = (m["name"] as? String)?.takeIf { it.isNotBlank() } ?: id
            entries.add(
                MarketEntry(
                    id = id,
                    name = name,
                    version = (m["version"] as? String) ?: "",
                    author = (m["author"] as? String) ?: "",
                    description = (m["description"] as? String) ?: "",
                    category = (m["category"] as? String) ?: "general",
                    downloadUrl = downloadUrl,
                    sha256 = (m["sha256"] as? String)?.trim()?.lowercase().orEmpty(),
                    sizeBytes = when (val s = m["sizeBytes"]) {
                        is Number -> s.toLong()
                        is String -> s.toLongOrNull() ?: 0L
                        else -> 0L
                    },
                )
            )
        }
        return MarketIndex(name = (root["name"] as? String).orEmpty(), entries = entries)
    }

    /**
     * 把用户输入规整为 index.json URL：
     * - `owner/repo` → `https://raw.githubusercontent.com/owner/repo/main/index.json`
     * - `owner/repo@branch` → 指定分支
     * - `https://.../` 目录结尾 → 追加 `index.json`
     * - 已完整指向某文件的 URL 原样返回
     */
    fun normalizeIndexUrl(input: String): String {
        val s = input.trim()
        require(s.isNotEmpty()) { "索引地址不能为空" }
        if (s.startsWith("http://") || s.startsWith("https://")) {
            return if (s.endsWith("/")) s + "index.json" else s
        }
        val parts = s.split('@')
        val repoPath = parts[0].trim('/')
        val branch = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: "main"
        val ownerRepo = repoPath.split('/')
        require(ownerRepo.size == 2 && ownerRepo.all { it.matches(Regex("[A-Za-z0-9_.-]+")) }) {
            "请输入 owner/repo、GitHub index.json 链接或完整索引 URL"
        }
        val suffix = if (repoPath.endsWith(".json")) "" else "/index.json"
        if (repoPath.endsWith(".json")) {
            return "https://raw.githubusercontent.com/$repoPath/$branch"
        }
        return "https://raw.githubusercontent.com/$repoPath/$branch$suffix"
    }

    fun verifySha256(file: File, expectedHex: String) {
        val expected = expectedHex.trim().lowercase()
        if (expected.isEmpty()) return
        require(expected.matches(Regex("[0-9a-f]{64}"))) { "索引中的 sha256 格式不正确" }
        val actual = sha256Hex(file.readBytes())
        if (!actual.equals(expected, ignoreCase = true)) {
            throw SecurityException("下载文件 SHA-256 与索引声明不符（期望 $expected，实际 $actual），已拒绝安装")
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(64)
        for (b in digest) sb.append("%02x".format(b.toInt() and 0xff))
        return sb.toString()
    }
}
