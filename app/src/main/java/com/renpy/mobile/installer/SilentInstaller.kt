package com.renpy.mobile.installer

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.content.FileProvider
import rikka.shizuku.Shizuku
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 打包产物的安装与可选 Shizuku 静默安装。
 *
 * 边界说明：
 * - 本类是 Shizuku 在本应用中的唯一使用点，仅服务于「安装刚打出来的 APK」；
 * - 不提供通用 shell 执行接口，不读取其它 App 私有目录，不开放给第三方脚本；
 * - 未开启偏好、Shizuku 不可用/未授权、或静默安装失败时，一律自动回退系统安装器，保证装得上。
 */
object SilentInstaller {

    data class Status(
        val available: Boolean,
        val authorized: Boolean,
        val version: Int,
        val message: String,
    )

    private const val PREFS = "silent_install_prefs"
    private const val KEY_PREFER = "prefer_shizuku_silent"

    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "silent-installer").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    fun isPreferred(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PREFER, false)

    fun setPreferred(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_PREFER, value).apply()
    }

    fun status(): Status {
        val avail = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
        if (!avail) {
            return Status(false, false, -1, "Shizuku 未运行：如需免弹窗静默安装，可先启动 Shizuku")
        }
        val auth = try { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED } catch (_: Throwable) { false }
        val ver = try { Shizuku.getVersion() } catch (_: Throwable) { -1 }
        val msg = if (auth) {
            "Shizuku 已授权：打包后可一键静默安装"
        } else {
            "Shizuku 已就绪但未授权：点击授权后可开启静默安装"
        }
        return Status(true, auth, ver, msg)
    }

    fun requestPermission(requestCode: Int) {
        try { if (status().available) Shizuku.requestPermission(requestCode) } catch (_: Throwable) {}
    }

    private val listeners = mutableListOf<(Int, Int) -> Unit>()
    val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        listeners.toList().forEach { runCatching { it(requestCode, grantResult) } }
    }

    fun addPermissionListener(listener: (Int, Int) -> Unit) {
        if (listeners.isEmpty()) runCatching { Shizuku.addRequestPermissionResultListener(permissionListener) }
        listeners += listener
    }

    fun removePermissionListener(listener: (Int, Int) -> Unit) {
        listeners -= listener
        if (listeners.isEmpty()) runCatching { Shizuku.removeRequestPermissionResultListener(permissionListener) }
    }

    /**
     * 统一安装入口：优先按用户偏好走 Shizuku 静默安装，任何失败都自动回退系统安装器。
     */
    fun installApk(context: Context, path: String, onError: (String) -> Unit) {
        val appCtx = context.applicationContext
        if (isPreferred(appCtx) && status().authorized) {
            Thread {
                val (ok, detail) = runSilentInstall(File(path))
                mainHandler.post {
                    if (ok) {
                        Toast.makeText(appCtx, "已静默安装完成", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(appCtx, "静默安装未完成（$detail），已打开系统安装器", Toast.LENGTH_LONG).show()
                        launchSystemInstaller(appCtx, path, onError)
                    }
                }
            }.start()
        } else {
            launchSystemInstaller(context, path, onError)
        }
    }

    private fun launchSystemInstaller(context: Context, path: String, onError: (String) -> Unit) {
        try {
            val uri: Uri = FileProvider.getUriForFile(context, "${'$'}{context.packageName}.fileprovider", File(path))
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            onError("安装失败：${'$'}{e.message}")
        }
    }

    /** 直接以 argv 调 pm install -r，不经 sh -c 解析路径，同时读 stdout/stderr 防管道阻塞。 */
    private fun runSilentInstall(apk: File): Pair<Boolean, String> {
        if (!apk.isFile) return false to "APK 文件不存在"
        var process: Process? = null
        return try {
            val p = newRemoteProcess(arrayOf("pm", "install", "-r", apk.absolutePath)) ?: return false to "无法启动 Shizuku 安装进程"
            process = p
            val stdoutF = executor.submit<String> {
                runCatching { p.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() } }.getOrDefault("")
            }
            val stderrF = executor.submit<String> {
                runCatching { p.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() } }.getOrDefault("")
            }
            val exit = executor.submit<Int> { p.waitFor() }.get(120, TimeUnit.SECONDS)
            val out = runCatching { stdoutF.get(5, TimeUnit.SECONDS) }.getOrDefault("")
            val err = runCatching { stderrF.get(5, TimeUnit.SECONDS) }.getOrDefault("")
            val combined = (out + "\n" + err).trim()
            if (exit == 0 && combined.contains("Success")) {
                true to "Success"
            } else {
                val brief = combined.lineSequence().lastOrNull { it.isNotBlank() }?.take(80) ?: "退出码 $exit"
                false to brief
            }
        } catch (e: Throwable) {
            false to (e.message ?: e.javaClass.simpleName)
        } finally {
            try { process?.destroy() } catch (_: Throwable) {}
        }
    }

    private fun newRemoteProcess(args: Array<String>): Process? = try {
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        )
        m.isAccessible = true
        m.invoke(null, args, null, null) as? Process
    } catch (_: Throwable) {
        null
    }
}
