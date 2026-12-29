package com.renpy.mobile.extension

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import com.renpy.mobile.core.extension.ExtLintReport
import com.renpy.mobile.core.extension.ExtLinter
import com.renpy.mobile.core.extension.ExtMarket
import com.renpy.mobile.core.extension.ExtPackageReader
import com.renpy.mobile.core.extension.ExtStore
import com.renpy.mobile.core.extension.InstalledExtension
import com.renpy.mobile.core.extension.MarketEntry
import com.renpy.mobile.core.extension.MarketIndex
import com.renpy.mobile.core.extension.ParsedExtPackage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/** 安装预览快照：内存里持有解析与体检结果，确认后才落盘。 */
data class PendingInstall(
    val pkg: ParsedExtPackage,
    val report: ExtLintReport,
    val sourceLabel: String,
)

sealed class UninstallResult {
    data object Done : UninstallResult()
    data class ModifiedFiles(val paths: List<String>) : UninstallResult()
}

/**
 * Android 服务层：把 SAF Uri 导入、URL/市场下载、SHA-256 校验与纯 JVM 的 ExtStore 串起来。
 * 所有耗时操作在 Dispatchers.IO 执行；不做任何网络伪造或内置假市场数据。
 */
class ExtensionService(
    context: Context,
    private val projectDir: File,
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val store: ExtStore = com.renpy.mobile.kernel.RenPyKernel.init(appContext)
        .services.require(com.renpy.mobile.core.kernel.CoreServices.ExtStoreFactory).storeFor(projectDir)

    /** 默认使用官方精选索引仓；用户显式清空地址（存 ""）则回到纯本地导入。 */
    fun getMarketIndexUrl(): String = prefs.getString(KEY_MARKET_URL, DEFAULT_MARKET_INDEX_URL) ?: DEFAULT_MARKET_INDEX_URL
    fun setMarketIndexUrl(url: String) {
        prefs.edit().putString(KEY_MARKET_URL, url.trim()).apply()
    }

    suspend fun listInstalled(): List<InstalledExtension> = withContext(Dispatchers.IO) {
        store.listInstalled()
    }

    /** 内置运行时清单：目前扫描 App 内 runtime-packages 已登记目录；未安装即如实返回空集。 */
    fun installedRuntimeIds(): Set<String> {
        val dir = File(appContext.filesDir, "runtime-packages")
        return dir.listFiles { f -> f.isDirectory }?.map { it.name }?.toSet() ?: emptySet()
    }

    suspend fun setEnabled(id: String, enable: Boolean) = withContext(Dispatchers.IO) {
        store.setEnabled(id, enable)
        com.renpy.mobile.kernel.RenPyKernel.publishExtensionChange(projectDir.canonicalPath, id, if (enable) "enabled" else "disabled")
    }

    suspend fun uninstall(id: String, force: Boolean): UninstallResult = withContext(Dispatchers.IO) {
        val modified = store.uninstall(id, forceRemoveModified = force)
        if (modified.isEmpty()) {
            com.renpy.mobile.kernel.RenPyKernel.publishExtensionChange(projectDir.canonicalPath, id, "uninstalled")
            UninstallResult.Done
        } else UninstallResult.ModifiedFiles(modified)
    }

    suspend fun inspectUri(uri: Uri): PendingInstall = withContext(Dispatchers.IO) {
        val displayName = queryDisplayName(appContext.contentResolver, uri) ?: "extension"
        val lower = displayName.lowercase()
        val ext = when {
            lower.endsWith(".rpy") -> ".rpy"
            lower.endsWith(".zip") -> ".zip"
            else -> ".bin"
        }
        val workDir = File(appContext.cacheDir, "extimp_${System.currentTimeMillis()}").apply { mkdirs() }
        val safeBase = if (ext == ".rpy") {
            val cleaned = displayName.map { c ->
                if (c.isLetterOrDigit() || c == '.' || c == '_' || c == '-') c else '_'
            }.joinToString("").trim('.').ifBlank { "script.rpy" }
            if (cleaned.endsWith(".rpy", true)) cleaned else "$cleaned.rpy"
        } else "package$ext"
        val tmp = File(workDir, safeBase)
        try {
            appContext.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmp).use { out -> input.copyTo(out) }
            } ?: throw IllegalArgumentException("无法读取所选文件")
            coroutineContext.ensureActive()
            val pkg = when (ext) {
                ".rpy" -> ExtPackageReader.parseSingleRpy(tmp)
                ".zip" -> ExtPackageReader.parseZip(tmp)
                else -> {
                    val head = ByteArray(4)
                    val n = tmp.inputStream().use { it.read(head) }
                    if (n >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) {
                        ExtPackageReader.parseZip(tmp)
                    } else {
                        throw IllegalArgumentException("仅支持导入 Ren’Py 扩展 .zip 或 .rpy 文件（收到：$displayName）")
                    }
                }
            }
            val report = ExtLinter.analyze(pkg, projectDir, installedRuntimeIds())
            PendingInstall(pkg, report, "本地文件：$displayName")
        } finally {
            tmp.delete()
            workDir.delete()
        }
    }

    suspend fun inspectUrl(url: String, sourceLabel: String = url): PendingInstall = withContext(Dispatchers.IO) {
        val normalized = url.trim()
        require(normalized.startsWith("https://") || normalized.startsWith("http://")) {
            "请输入以 http:// 或 https:// 开头的下载地址"
        }
        val tmp = File.createTempFile("renpy_ext_dl_", ".bin", appContext.cacheDir)
        try {
            downloadToFile(normalized, tmp, ZIP_DOWNLOAD_MAX, allowShaHeader = false)
            coroutineContext.ensureActive()
            val pkg = parseDownloadedFile(tmp, normalized)
            val report = ExtLinter.analyze(pkg, projectDir, installedRuntimeIds())
            PendingInstall(pkg, report, sourceLabel)
        } finally {
            tmp.delete()
        }
    }

    suspend fun inspectMarketEntry(entry: MarketEntry): PendingInstall = withContext(Dispatchers.IO) {
        val tmp = File.createTempFile("renpy_ext_mkt_", ".zip", appContext.cacheDir)
        try {
            downloadToFile(entry.downloadUrl, tmp, ZIP_DOWNLOAD_MAX, allowShaHeader = false)
            ExtMarket.verifySha256(tmp, entry.sha256)
            coroutineContext.ensureActive()
            val pkg = ExtPackageReader.parseZip(tmp)
            val report = ExtLinter.analyze(pkg, projectDir, installedRuntimeIds())
            PendingInstall(pkg, report, "精选索引：${entry.name}")
        } finally {
            tmp.delete()
        }
    }

    suspend fun fetchMarketIndex(rawInput: String): Pair<String, MarketIndex> = withContext(Dispatchers.IO) {
        val indexUrl = ExtMarket.normalizeIndexUrl(rawInput)
        val conn = openHttp(indexUrl, readTimeout = 15_000)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("获取索引失败：HTTP $code（$indexUrl）")
            }
            val text = conn.inputStream.use { stream ->
                val bytes = stream.readNBytes(2 * 1024 * 1024 + 1)
                if (bytes.size > 2 * 1024 * 1024) throw IllegalArgumentException("index.json 超过 2MB 上限")
                bytes.toString(Charsets.UTF_8)
            }
            indexUrl to ExtMarket.parseIndex(text)
        } finally {
            conn.disconnect()
        }
    }

    suspend fun install(pending: PendingInstall, allowPureScriptsOnly: Boolean): List<String> =
        withContext(Dispatchers.IO) {
            // 落盘前基于最新磁盘状态重新体检，避免预览期间用户改动文件
            val freshReport = ExtLinter.analyze(pending.pkg, projectDir, installedRuntimeIds())
            store.install(pending.pkg, freshReport, allowPureScriptsOnly)
            com.renpy.mobile.kernel.RenPyKernel.publishExtensionChange(projectDir.canonicalPath, pending.pkg.manifest.id, "installed")
            pending.pkg.gameFiles.map { it.targetRelPath }
        }

    private fun parseDownloadedFile(file: File, source: String): ParsedExtPackage {
        val head = ByteArray(4)
        val n = file.inputStream().use { it.read(head) }
        val isZip = n >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()
        if (isZip) return ExtPackageReader.parseZip(file)
        if (source.lowercase().substringBefore('?').endsWith(".rpy") || looksLikeText(head, n)) {
            if (file.length() > SINGLE_RPY_MAX) throw IllegalArgumentException("单文件脚本超过 25MB 上限")
            val rawBase = File(URL(source).path).name.takeIf { it.endsWith(".rpy", true) } ?: (file.nameWithoutExtension + ".rpy")
            val cleanBase = rawBase.replace('/', '_').replace("..", "_")
            val subDir = File(file.parentFile, "rpy_${file.nameWithoutExtension}").apply { mkdirs() }
            val named = File(subDir, cleanBase)
            file.renameTo(named)
            return try {
                ExtPackageReader.parseSingleRpy(named)
            } finally {
                named.delete()
                subDir.delete()
            }
        }
        throw IllegalArgumentException("下载内容既不是 .zip 包也不是 .rpy 脚本")
    }

    private fun looksLikeText(head: ByteArray, n: Int): Boolean {
        for (i in 0 until n) if (head[i] == 0.toByte()) return false
        return true
    }

    private fun downloadToFile(url: String, dest: File, maxBytes: Long, allowShaHeader: Boolean) {
        val conn = openHttp(url, readTimeout = 30_000)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("下载失败：HTTP $code（$url）")
            conn.inputStream.use { input ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        val r = input.read(buf)
                        if (r < 0) break
                        total += r
                        if (total > maxBytes) throw IllegalArgumentException("下载文件超过 120MB 安全上限")
                        out.write(buf, 0, r)
                    }
                    out.fd.sync()
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun openHttp(url: String, readTimeout: Int): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = readTimeout
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "RenPyndIDE/0.6 (+Ren'Py Extension)")
        conn.connect()
        return conn
    }

    private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? {
        if (uri.scheme != "content") return uri.lastPathSegment
        var cursor: Cursor? = null
        return try {
            cursor = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            if (cursor != null && cursor.moveToFirst()) cursor.getString(0) else uri.lastPathSegment
        } catch (_: Exception) {
            uri.lastPathSegment
        } finally {
            cursor?.close()
        }
    }

    companion object {
        private const val PREFS_NAME = "renpy_extension_prefs"
        private const val KEY_MARKET_URL = "market_index_url"
        const val DEFAULT_MARKET_INDEX_URL = "https://raw.githubusercontent.com/HanHugo/Ren-PyndIDE-extensions/main/index.json"
        private const val ZIP_DOWNLOAD_MAX = 120L * 1024L * 1024L
        private const val SINGLE_RPY_MAX = 25 * 1024 * 1024
    }
}
