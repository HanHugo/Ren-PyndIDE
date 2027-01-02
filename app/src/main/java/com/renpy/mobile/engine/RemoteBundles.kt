package com.renpy.mobile.engine

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 计算任意文件 SHA-256（纯 JVM，可单测）。 */
fun sha256HexOf(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    FileInputStream(file).use { input ->
        val buf = ByteArray(256 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            md.update(buf, 0, n)
        }
    }
    return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

data class RemoteBundleSpec(
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val urls: List<String>,
)

/**
 * 原本打进 APK assets 的 4 个大体积离线组件，现托管在仓库专用镜像 Release（tag: bundled-runtime-v1）。
 * 用户设备按需下载一次，缓存在内部存储 filesDir/bundled_assets/，按字节数 + SHA-256 强校验并写完成标记，
 * 后续启动/打包直接命中缓存，不再重复下载，也不会使用半截损坏文件。
 */
object RemoteBundles {
    private const val TAG = "RemoteBundles"
    private const val BASE = "https://github.com/HanHugo/Ren-PyndIDE/releases/download/bundled-runtime-v1/"
    private const val MAX_ATTEMPTS = 25
    private val mutex = Mutex()

    val TERMUX_BOOTSTRAP = RemoteBundleSpec(
        fileName = "termux-bootstrap-aarch64.zip",
        sizeBytes = 33148806L,
        sha256 = "388acf91cc247e7062d80cd8aa791fe72f360515fb78dc54ff45742120facae7",
        urls = listOf(BASE + "termux-bootstrap-aarch64.zip"),
    )
    val ANDROID_JAR = RemoteBundleSpec(
        fileName = "android-api-36.jar",
        sizeBytes = 27768026L,
        sha256 = "d9eb9da824d9e247a352f570f01e1169e725b2954bca9e283a71786c59b59f9a",
        urls = listOf(BASE + "android-api-36.jar"),
    )
    val BUILD_TOOLS_TAR = RemoteBundleSpec(
        fileName = "android-buildtools-35.tar",
        sizeBytes = 13473704L,
        sha256 = "30908a306b479983c51c8db37fae41836fde701c475bd525e86ddcce08de77f7",
        urls = listOf(BASE + "android-buildtools-35.tar"),
    )
    val PLATFORM_META_TAR = RemoteBundleSpec(
        fileName = "android-platform-meta.tar",
        sizeBytes = 9466040L,
        sha256 = "f8c525412449d5c70eb1b02a1e0d018ac932f6703da810d97e147c1cd9db1588",
        urls = listOf(BASE + "android-platform-meta.tar"),
    )

    private fun cacheDir(context: Context) = File(context.filesDir, "bundled_assets")
    private fun targetFile(context: Context, spec: RemoteBundleSpec) = File(cacheDir(context), spec.fileName)
    private fun partFile(context: Context, spec: RemoteBundleSpec) = File(cacheDir(context), spec.fileName + ".part")
    private fun markerFile(context: Context, spec: RemoteBundleSpec) = File(cacheDir(context), spec.fileName + ".verified")

    /** 轻量缓存命中检查（只读标记文件和大小，不重算哈希），用于 UI 决定是否打印“开始下载”。 */
    fun isCached(context: Context, spec: RemoteBundleSpec): Boolean {
        val f = targetFile(context, spec)
        val m = markerFile(context, spec)
        return f.exists() && f.length() == spec.sizeBytes && m.exists() &&
            runCatching { m.readText().trim() == spec.sha256 }.getOrDefault(false)
    }

    fun invalidate(context: Context, spec: RemoteBundleSpec) {
        targetFile(context, spec).delete()
        markerFile(context, spec).delete()
        partFile(context, spec).delete()
    }

    /** 确保本地存在经过哈希校验的组件文件；未命中则带断点续传下载并校验。 */
    suspend fun ensureAvailable(
        context: Context,
        spec: RemoteBundleSpec,
        onProgress: ((downloaded: Long, total: Long, speedBps: Long) -> Unit)? = null,
    ): File = mutex.withLock {
        withContext(Dispatchers.IO) {
            cacheDir(context).mkdirs()
            val target = targetFile(context, spec)
            val part = partFile(context, spec)
            val marker = markerFile(context, spec)

            if (isCached(context, spec)) {
                onProgress?.invoke(spec.sizeBytes, spec.sizeBytes, 0L)
                return@withContext target
            }
            // 已下载完整但缺标记文件：直接校验哈希复用，不重下
            if (target.exists() && target.length() == spec.sizeBytes && sha256HexOf(target) == spec.sha256) {
                marker.writeText(spec.sha256)
                onProgress?.invoke(spec.sizeBytes, spec.sizeBytes, 0L)
                return@withContext target
            }

            var lastError = "未知错误"
            for (urlStr in spec.urls) {
                var attempts = 0
                while (attempts < MAX_ATTEMPTS) {
                    attempts++
                    try {
                        downloadOnce(urlStr, part, spec.sizeBytes) { cur ->
                            onProgress?.invoke(cur, spec.sizeBytes, 0L)
                        }
                        if (part.length() != spec.sizeBytes) {
                            lastError = "大小不符 ${part.length()}/${spec.sizeBytes}"
                            part.delete()
                            continue
                        }
                        val actualHash = sha256HexOf(part)
                        if (actualHash != spec.sha256) {
                            lastError = "SHA-256 不匹配 ($actualHash)"
                            part.delete()
                            continue
                        }
                        java.nio.file.Files.move(
                            part.toPath(), target.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        )
                        marker.writeText(spec.sha256)
                        onProgress?.invoke(spec.sizeBytes, spec.sizeBytes, 0L)
                        return@withContext target
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        lastError = e.message ?: e.javaClass.simpleName
                        Log.w(TAG, "下载 ${spec.fileName} 第 $attempts 次失败: $lastError")
                    }
                }
            }
            throw IOException("组件 ${spec.fileName} 下载失败: $lastError")
        }
    }

    /** 单次 HTTP 请求写入 .part（支持 Range 206 续传；服务器返回 200 时自动从头覆写）。 */
    private fun downloadOnce(urlStr: String, part: File, expectedSize: Long, onBytes: (Long) -> Unit) {
        var resume = if (part.exists()) part.length() else 0L
        if (resume > expectedSize) { part.delete(); resume = 0L }
        if (resume >= expectedSize) return
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 30_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (RenPyndIDE)")
            if (resume > 0) conn.setRequestProperty("Range", "bytes=$resume-")
            conn.connect()
            val code = conn.responseCode
            if (code == 416) { part.delete(); throw IOException("HTTP 416 range 越界，已重置") }
            if (code !in 200..299) throw IOException("HTTP $code")
            val partial = code == 206
            val raf = java.io.RandomAccessFile(part, "rw")
            try {
                if (partial && resume > 0) raf.seek(resume) else { raf.setLength(0); resume = 0L }
                val buf = ByteArray(64 * 1024)
                var written = resume
                var lastReport = System.currentTimeMillis()
                conn.inputStream.use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        raf.write(buf, 0, n)
                        written += n
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 150L) {
                            onBytes(written)
                            lastReport = now
                        }
                    }
                }
                raf.fd.sync()
                onBytes(part.length())
                if (part.length() < expectedSize) {
                    throw IOException("连接提前结束 $written/$expectedSize（将断点续传）")
                }
            } finally {
                raf.close()
            }
        } finally {
            conn.disconnect()
        }
    }
}
