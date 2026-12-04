package com.renpy.mobile.shizuku

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Shizuku 能力封装：在用户设备装有 Shizuku 且已授权时，以 adb(shell uid 2000)
 * 或 root(uid 0) 身份执行 shell，从而读取其他 App 的私有目录（如 MMKV）。
 *
 * 设计原则（与项目红线一致）：
 * - 未安装 / 未授权 / binder 死亡时，所有能力优雅降级，返回结构化状态，绝不崩溃、不伪造成功；
 * - 不替换也不依赖内置 Termux，两者独立共存；
 * - 权限请求由 UI 层调用 [requestPermission]，结果通过 [addPermissionListener] 回调。
 */
object ShizukuManager {

    data class ExecResult(
        val ok: Boolean,
        val output: String,
        val exitCode: Int,
        val error: String? = null,
    )

    data class Status(
        val available: Boolean,      // binder 是否可用（装了 Shizuku 且服务在跑）
        val authorized: Boolean,     // 本 App 是否已获授权
        val uid: Int,                // 2000=shell / 0=root / -1=未知
        val version: Int,            // Shizuku binder 版本
        val isRoot: Boolean,
        val message: String,
    )

    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "shizuku-exec").apply { isDaemon = true }
    }

    /** binder 是否可用。任何异常都视为不可用。 */
    fun isAvailable(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    /** 是否已获得授权。 */
    fun isAuthorized(): Boolean = try {
        isAvailable() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    /** 当前 Shizuku 身份 uid（2000=shell, 0=root）。 */
    fun uid(): Int = try {
        if (isAvailable()) Shizuku.getUid() else -1
    } catch (_: Throwable) {
        -1
    }

    fun status(): Status {
        if (!isAvailable()) {
            return Status(false, false, -1, -1, false,
                "Shizuku 不可用：设备未安装 Shizuku，或 Shizuku 服务未启动")
        }
        val uid = uid()
        val authorized = isAuthorized()
        val version = try { Shizuku.getVersion() } catch (_: Throwable) { -1 }
        val message = when {
            !authorized -> "Shizuku 已就绪，但 Ren'PyndIDE 尚未获得授权"
            uid == 0 -> "已授权（root 身份）：可读取其他 App 私有目录"
            uid == 2000 -> "已授权（shell 身份）：可读取公共目录；读取其他 App 私有目录需 root 模式的 Shizuku"
            else -> "已授权（uid=$uid）"
        }
        return Status(true, authorized, uid, version, uid == 0, message)
    }

    /**
     * 以 Shizuku 授权身份执行 shell 命令。
     * stderr 合并进 stdout（shell 层 2>&1），避免双流读取死锁。
     */
    fun exec(script: String, timeoutMs: Long = 60_000L): ExecResult {
        val st = status()
        if (!st.available) return ExecResult(false, "", -1, st.message)
        if (!st.authorized) return ExecResult(false, "", -1, "Shizuku 未授权，请先在设置页授权")
        return try {
            // Shizuku 13.x 把 newProcess 标记为 @hide（编译期 private，运行时存在）。
            // 官方命令行工具同样通过反射访问；这是在不引入隐藏 API stub 的前提下
            // 以授权身份执行 shell 的通行做法。
            val process = newRemoteProcess(
                arrayOf("sh", "-c", "($script) 2>&1"),
                null,
                null,
            ) ?: return ExecResult(false, "", -1, "无法创建 Shizuku 远程进程（newProcess 不可用）")
            val output = try {
                process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (e: Throwable) {
                return ExecResult(false, "", -1, "读取输出失败：${e.message}")
            }
            val future = executor.submit<Int> { process.waitFor() }
            val exit = try {
                future.get(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: Throwable) {
                process.destroy()
                return ExecResult(false, output, -1, "命令超时（${timeoutMs}ms）")
            }
            try { process.destroy() } catch (_: Throwable) {}
            ExecResult(exit == 0, output, exit, if (exit == 0) null else "命令退出码 $exit")
        } catch (e: Throwable) {
            ExecResult(false, "", -1, "Shizuku 执行失败：${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /**
     * 反射调用 Shizuku 的隐藏方法 newProcess(String[], String[], String)。
     * 返回 Process（ShizukuRemoteProcess），失败返回 null。
     */
    private fun newRemoteProcess(args: Array<String>, env: Array<String>?, dir: String?): Process? = try {
        val m = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        )
        m.isAccessible = true
        m.invoke(null, args, env, dir) as? Process
    } catch (e: Throwable) {
        null
    }

    /** 请求授权。结果通过 [addPermissionListener] 注册的回调返回。 */
    fun requestPermission(requestCode: Int) {
        try {
            if (isAvailable()) Shizuku.requestPermission(requestCode)
        } catch (_: Throwable) {}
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
}
