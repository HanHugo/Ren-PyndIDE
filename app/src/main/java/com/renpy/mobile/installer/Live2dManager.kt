package com.renpy.mobile.installer

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.zip.ZipFile

/**
 * Live2D Cubism Core 原生库管理器。
 *
 * 背景：Ren'Py 8.6.1 引擎已内置 Live2D 的 Python/Cython 层（renpy.gl2.live2dmodel），
 * 但原生核心库 libLive2DCubismCore.so 需用户自行从 Live2D 官方下载 Cubism SDK
 * （授权限制，App 不能内置分发）。引擎运行时通过 ctypes.dlopen 加载该库，
 * 缺失时 renpy.has_live2d() 返回 False。
 *
 * 本管理器负责：
 *  1) 从用户选择的 CubismSdkForNative-5-r.x.zip 中提取各 ABI 的 .so
 *  2) 持久化到公共可管理目录 filesDir/live2d/<abi>/
 *  3) 提供状态查询，供 SDK 管理 UI 与 APK 打包链路共用
 *
 * 说明：x86_64 平台 Ren'Py 官方不支持 Live2D（缺对应动态库），因此只保留
 *      arm64-v8a 与 armeabi-v7a 两个 ABI 的 Core 库。
 */
object Live2dManager {

    /** 需要提取并打包的 ABI。 */
    val ABIS = listOf("arm64-v8a", "armeabi-v7a")

    /** Core 库文件名。 */
    const val CORE_SO = "libLive2DCubismCore.so"

    /** 持久化根目录：filesDir/live2d/<abi>/libLive2DCubismCore.so */
    fun live2dRoot(context: Context) = File(context.filesDir, "live2d")

    fun coreSoFile(context: Context, abi: String): File = File(live2dRoot(context), "$abi/$CORE_SO")

    /** 是否已安装（两个 ABI 的 Core 库都存在且非空）。 */
    fun isInstalled(context: Context): Boolean =
        ABIS.all { abi -> coreSoFile(context, abi).let { it.isFile && it.length() > 0 } }

    /** 已安装的具体 ABI 列表（用于 UI 状态展示）。 */
    fun installedAbis(context: Context): List<String> =
        ABIS.filter { abi -> coreSoFile(context, abi).let { it.isFile && it.length() > 0 } }

    /** 安装状态（版本标记 + 各库大小），供缓存指纹使用。 */
    fun fingerprint(context: Context): String {
        if (!isInstalled(context)) return "none"
        return buildString {
            ABIS.forEach { abi ->
                val f = coreSoFile(context, abi)
                append(abi).append(':').append(f.length()).append(';')
            }
        }
    }

    /** 安装结果。 */
    data class ImportResult(
        val success: Boolean,
        val message: String,
        val abis: List<String> = emptyList(),
    )

    /**
     * 从 Cubism SDK zip 导入 Core 库。
     *
     * 在 zip 内递归查找所有名为 libLive2DCubismCore.so 的条目，按路径中出现的
     * ABI 段归类（arm64-v8a / armeabi-v7a），复制到 filesDir/live2d/<abi>/。
     * 这样既兼容官方标准目录结构，也能容忍不同版本的路径差异。
     */
    fun importFromZip(context: Context, zipPath: String): ImportResult = try {
        val zip = ZipFile(zipPath)
        val found = mutableMapOf<String, ByteArray>()
        zip.use { zf ->
            val entries = zf.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                if (e.isDirectory) continue
                val name = e.name.replace('\\', '/')
                if (!name.endsWith(CORE_SO)) continue
                val abi = when {
                    name.contains("arm64-v8a") -> "arm64-v8a"
                    name.contains("armeabi-v7a") -> "armeabi-v7a"
                    else -> continue // 忽略 x86 / x86_64 / 其他平台
                }
                // 取每个 ABI 的第一个即可
                if (found.containsKey(abi)) continue
                zf.getInputStream(e).use { found[abi] = it.readBytes() }
            }
        }
        if (found.isEmpty()) {
            ImportResult(false, "未在压缩包中找到 arm64-v8a / armeabi-v7a 的 $CORE_SO")
        } else {
            val root = live2dRoot(context)
            found.forEach { (abi, bytes) ->
                val dir = File(root, abi).apply { mkdirs() }
                File(dir, CORE_SO).writeBytes(bytes)
            }
            val installed = installedAbis(context)
            ImportResult(true, "已导入 ${installed.joinToString("、")} 的 Live2D Core 库", installed)
        }
    } catch (e: Exception) {
        ImportResult(false, "导入失败：${e.message ?: "未知错误"}")
    }

    /** 从系统文件选择器的 Uri 导入（先复制到缓存临时文件，再走路径导入）。 */
    fun importFromUri(context: Context, uri: Uri): ImportResult = try {
        val tmp = File(context.cacheDir, "cubism-sdk-import.zip")
        context.contentResolver.openInputStream(uri).use { input ->
            if (input == null) return ImportResult(false, "无法读取所选文件")
            tmp.outputStream().use { out -> input.copyTo(out) }
        }
        importFromZip(context, tmp.absolutePath)
    } catch (e: Exception) {
        ImportResult(false, "导入失败：${e.message ?: "未知错误"}")
    }

    /** 卸载（删除全部 Core 库）。 */
    fun uninstall(context: Context) {
        runCatching { live2dRoot(context).deleteRecursively() }
    }
}
