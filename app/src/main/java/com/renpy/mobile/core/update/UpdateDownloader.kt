package com.renpy.mobile.core.update

import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 纯 JVM APK 下载器：
 * - 手动跟随最多 5 次重定向，拒绝任何 https → http 降级跳转（防中间人劫持）；
 * - 先写 .part 临时文件，下载完整（长度匹配、未超 maxBytes、未取消）后原子改名；
 * - 支持协作式取消，取消/失败立即删除 .part，绝不留下半截 APK 被误装。
 */
object UpdateDownloader {

    data class Outcome(
        val ok: Boolean,
        val cancelled: Boolean,
        val message: String,
        val bytesWritten: Long,
    )

    fun isAllowedInitialUrl(url: String, allowLoopbackHttpForTest: Boolean): Boolean {
        val u = runCatching { URL(url) }.getOrNull() ?: return false
        return when (u.protocol.lowercase()) {
            "https" -> true
            "http" -> allowLoopbackHttpForTest && (u.host == "127.0.0.1" || u.host == "localhost")
            else -> false
        }
    }

    fun isRedirectTargetAllowed(fromUrl: String, redirectUrl: String): Boolean {
        val from = runCatching { URL(fromUrl) }.getOrNull() ?: return false
        val to = runCatching { URL(from, redirectUrl) }.getOrNull() ?: return false
        if (to.protocol.equals("https", ignoreCase = true)) return true
        // 仅允许测试场景下本机 loopback http→http 重定向，其余一律禁止 http 目标
        return from.protocol.equals("http", ignoreCase = true) &&
            from.host in setOf("127.0.0.1", "localhost") &&
            to.protocol.equals("http", ignoreCase = true) &&
            to.host in setOf("127.0.0.1", "localhost")
    }

    fun download(
        url: String,
        destFile: File,
        maxBytes: Long = 800L * 1024 * 1024,
        timeoutMs: Int = 20_000,
        allowLoopbackHttpForTest: Boolean = false,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ): Outcome {
        if (!isAllowedInitialUrl(url, allowLoopbackHttpForTest)) {
            return Outcome(false, false, "下载链接非安全 https 协议，已拒绝", 0L)
        }
        destFile.parentFile?.mkdirs()
        val tmp = File(destFile.parentFile, destFile.name + ".part")
        var currentUrl = url
        var conn: HttpURLConnection? = null
        try {
            var redirects = 0
            while (true) {
                val c = URL(currentUrl).openConnection() as HttpURLConnection
                conn = c
                c.instanceFollowRedirects = false
                c.connectTimeout = timeoutMs
                c.readTimeout = timeoutMs
                c.requestMethod = "GET"
                c.setRequestProperty("User-Agent", "RenPyndIDE-Updater/2.0")
                val code = c.responseCode
                if (code in intArrayOf(301, 302, 303, 307, 308)) {
                    val loc = c.getHeaderField("Location").orEmpty()
                    c.disconnect()
                    conn = null
                    if (loc.isBlank() || !isRedirectTargetAllowed(currentUrl, loc)) {
                        return Outcome(false, false, "下载重定向目标不安全（拒绝降级到 http），已取消", 0L)
                    }
                    currentUrl = URL(URL(currentUrl), loc).toExternalForm()
                    redirects++
                    if (redirects > 5) return Outcome(false, false, "下载重定向次数过多", 0L)
                    continue
                }
                if (code !in 200..299) {
                    c.disconnect()
                    conn = null
                    return Outcome(false, false, "下载失败：HTTP $code", 0L)
                }

                val total = c.contentLengthLong
                if (total > maxBytes) {
                    return Outcome(false, false, "更新包大小超过安全上限", 0L)
                }
                var written = 0L
                tmp.delete()
                c.inputStream.use { input ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            if (isCancelled() || Thread.currentThread().isInterrupted) {
                                out.close()
                                tmp.delete()
                                return Outcome(false, true, "已取消下载", written)
                            }
                            val n = input.read(buf)
                            if (n < 0) break
                            written += n
                            if (written > maxBytes) {
                                throw IllegalStateException("下载内容超过大小上限，已中止")
                            }
                            out.write(buf, 0, n)
                            onProgress(written, total)
                        }
                        out.fd.sync()
                    }
                }
                if (total > 0 && written != total) {
                    tmp.delete()
                    return Outcome(false, false, "下载不完整（$written / $total 字节）", written)
                }
                destFile.delete()
                if (!tmp.renameTo(destFile)) {
                    tmp.copyTo(destFile, overwrite = true)
                    tmp.delete()
                }
                return Outcome(true, false, "下载完成", written)
            }
        } catch (e: Throwable) {
            tmp.delete()
            if (isCancelled()) return Outcome(false, true, "已取消下载", 0L)
            return Outcome(false, false, e.message ?: "下载异常", 0L)
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }
}
