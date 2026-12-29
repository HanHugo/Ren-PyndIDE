package com.renpy.mobile.core.project

import java.io.File

/**
 * AI 文件工具访问策略（纯 JVM，可单测）：
 * - 签名密钥、keystore.properties、含明文签名口令的 android-build.json 禁止 AI 读取；
 * - 上述敏感配置与 .apk-assets / .renpyndide 目录禁止 AI 通过 write/delete 直接改写或删除
 *   （构建配置必须走 ide_set_build_config，从而不能绕过 debug 模式切换的网关审批）；
 * - 有界读取字节数，杜绝超大文件一次性 readBytes() 撑爆内存。
 */
object AiPathPolicy {

    private val SECRET_EXACT_NAMES = setOf(
        "android-build.json",
        "keystore.properties",
        "signing.properties",
    )

    private val KEY_SUFFIXES = listOf(".jks", ".keystore", ".p12", ".pfx")

    private fun norm(relPath: String): String = relPath.replace('\\', '/').trimStart('/')

    fun isSecretFile(relPath: String): Boolean {
        val parts = norm(relPath).split('/').filter { it.isNotEmpty() }
        val name = (parts.lastOrNull() ?: return false).lowercase()
        if (name in SECRET_EXACT_NAMES) return true
        return KEY_SUFFIXES.any { name.endsWith(it) }
    }

    fun isBlockedForWrite(relPath: String): Boolean {
        if (isSecretFile(relPath)) return true
        val parts = norm(relPath).split('/').filter { it.isNotEmpty() }
        return parts.dropLast(1).any { it == ".apk-assets" || it == ".renpyndide" }
    }

    /** 最多读取 [maxBytes] 字节；返回 Pair(字节数组, 是否被截断)。 */
    fun readBoundedBytes(file: File, maxBytes: Int): Pair<ByteArray, Boolean> {
        require(maxBytes > 0)
        file.inputStream().use { input ->
            val buf = ByteArray(maxBytes.coerceAtMost(8192))
            val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 8192))
            var remaining = maxBytes
            while (remaining > 0) {
                val n = input.read(buf, 0, minOf(buf.size, remaining))
                if (n < 0) break
                out.write(buf, 0, n)
                remaining -= n
            }
            if (input.read() != -1) {
                return Pair(out.toByteArray(), true)
            }
            return Pair(out.toByteArray(), false)
        }
    }
}
