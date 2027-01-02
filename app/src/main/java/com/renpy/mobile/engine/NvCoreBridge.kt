package com.renpy.mobile.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import com.renpy.mobile.i18n.t

/**
 * NeMoWister 节点式内核桥（MIT）。
 *
 * 把 assets/nvcore/ 里的纯 Python core 解压到 filesDir/nvcore/，用内置 CPython
 * （librenpython.so，app_process 独立进程）执行 core/nv_entry.py，通过
 * AIMCP_RESULT 行拿结果。零联网、零 pip、不依赖 Termux。
 *
 * 与 AiToolBridge 协议一致但更轻：纯计算，无 host 桥，60s 上限足够。
 */
object NvCoreBridge {

    const val DIR = "engine-nvcore"
    const val F_REQUEST = "request.txt"
    const val F_ARGS = "args.json"
    const val F_RESULT = "result.json"
    const val F_CRASH = "crash.log"
    const val F_STATUS = "status.txt"
    const val F_PROCLOG = "process.log"
    const val STATUS_RUNNING = "RUNNING"

    data class NvResult(val ok: Boolean, val result: JSONObject?, val error: String?, val changed: String?)

    @Volatile
    private var toolProcess: Process? = null
    private val lock = Any()

    fun workDir(context: Context) = File(context.cacheDir, DIR).apply { mkdirs() }

    /** 已解压的工具包根目录（filesDir/nvcore，内含 core/）。 */
    fun toolHome(context: Context): File = File(context.filesDir, "nvcore")

    private fun ensureExtracted(context: Context): File {
        val home = toolHome(context)
        val versionFile = File(home, ".version")
        val version = "1"
        if (versionFile.exists() && versionFile.readText().trim() == version &&
            File(home, "core/nv_entry.py").exists()
        ) return home
        synchronized(this) {
            if (versionFile.exists() && versionFile.readText().trim() == version &&
                File(home, "core/nv_entry.py").exists()
            ) return home
            home.deleteRecursively()
            home.mkdirs()
            copyAssets(context, "nvcore", home)
            versionFile.writeText(version)
        }
        return home
    }

    private fun copyAssets(context: Context, assetPath: String, dest: File) {
        val items = context.assets.list(assetPath) ?: emptyArray()
        if (items.isEmpty()) {
            context.assets.open(assetPath).use { input ->
                FileOutputStream(dest).use { out -> input.copyTo(out) }
            }
            return
        }
        dest.mkdirs()
        for (item in items) {
            val child = if (assetPath.isEmpty()) item else "$assetPath/$item"
            copyAssets(context, child, File(dest, item))
        }
    }

    /** 内核是否可用（内置引擎 + SDK 标准库已装）。 */
    fun isReady(context: Context): Boolean =
        EngineBridge.engineSoPath(context) != null && EngineBridge.buildSysPath(context) != null

    /**
     * 执行一次内核 action。args 至少含 "action"。
     */
    suspend fun call(context: Context, args: JSONObject): NvResult = withContext(Dispatchers.IO) {
        runCatching { runScript(context, args) }
            .getOrElse { NvResult(false, null, "${it.javaClass.simpleName}: ${it.message}", null) }
    }

    private fun runScript(context: Context, args: JSONObject): NvResult = synchronized(lock) {
        val d = workDir(context)
        listOf(F_REQUEST, F_RESULT, F_CRASH, F_STATUS, F_PROCLOG).forEach { File(d, it).delete() }

        val soPath = EngineBridge.engineSoPath(context)
            ?: return NvResult(false, null, t("内置引擎未安装（仅 arm64）"), null)
        val sysPath = EngineBridge.buildSysPath(context)
            ?: return NvResult(false, null, t("未找到 SDK 标准库"), null)
        val home = ensureExtracted(context)
        val scriptPath = File(home, "core/nv_entry.py").absolutePath
        if (!File(scriptPath).exists())
            return NvResult(false, null, t("NeMoWister 内核入口缺失"), null)

        val argsPath = File(d, F_ARGS).absolutePath
        File(argsPath).writeText(args.toString())
        val outPath = File(d, F_RESULT).absolutePath
        val crashPath = File(d, F_CRASH).absolutePath

        File(d, F_REQUEST).writeText(
            listOf(soPath, sysPath, scriptPath, argsPath, outPath, crashPath).joinToString("\n")
        )
        File(d, F_STATUS).writeText(STATUS_RUNNING)

        if (!tryStartExternalProcess(context, d))
            return NvResult(false, null, t("NeMoWister 内核进程启动失败"), null)

        var deadline = System.currentTimeMillis() + 60_000L
        var status = STATUS_RUNNING
        var exitGrace = -1
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(120)
            status = runCatching {
                if (File(d, F_STATUS).exists()) File(d, F_STATUS).readText().trim() else ""
            }.getOrDefault("")

            val crash = File(d, F_CRASH)
            if (crash.exists() && crash.length() > 0) {
                val stack = runCatching { crash.readText().take(400) }.getOrDefault("")
                toolProcess?.destroy(); toolProcess = null
                return NvResult(false, null, t("native 崩溃：{0}", stack), null)
            }
            if (status.isNotEmpty() && status != STATUS_RUNNING) break
            if (!isProcessAlive()) {
                if (exitGrace < 0) exitGrace = 0
                if (exitGrace >= 3) {
                    if (File(d, F_RESULT).exists() && File(d, F_RESULT).length() > 0)
                        status = "SCRIPT_DONE rc=0"
                    else
                        status = "PROC_EXIT: 进程退出但未产出结果"
                    break
                }
                exitGrace++
            }
        }

        toolProcess?.destroy(); toolProcess = null
        if (status == STATUS_RUNNING)
            return NvResult(false, null, t("NeMoWister 内核执行超时（60s）"), null)
        if (!status.startsWith("SCRIPT_DONE")) {
            val plogTail = runCatching {
                val pf = File(d, F_PROCLOG)
                if (pf.exists()) pf.readText().lines()
                    .filter { it.isNotBlank() && !it.startsWith("AITOOL_PROC_STARTED") }
                    .takeLast(12).joinToString("\n").take(600)
                else ""
            }.getOrDefault("")
            val detail = if (plogTail.isNotBlank()) "$status\n$plogTail" else status
            return NvResult(false, null, t("内核执行失败：{0}", detail), null)
        }

        val out = File(d, F_RESULT)
        if (!out.exists()) return NvResult(false, null, t("无结果输出"), null)
        val line = out.readLines().firstOrNull { it.startsWith("AIMCP_RESULT:") }
            ?: return NvResult(false, null, out.readText().take(600), null)
        return try {
            val json = JSONObject(line.removePrefix("AIMCP_RESULT:"))
            NvResult(
                ok = json.optBoolean("ok", false),
                result = json.optJSONObject("result"),
                error = json.optString("error").takeIf { it.isNotEmpty() },
                changed = json.optString("changed").takeIf { it.isNotEmpty() },
            )
        } catch (e: Exception) {
            NvResult(false, null, "结果解析失败：${e.message}", null)
        }
    }

    private fun tryStartExternalProcess(context: Context, d: File): Boolean = try {
        val apk = context.applicationInfo.sourceDir
        val libDir = context.applicationInfo.nativeLibraryDir
        val cmd = listOf(
            "/system/bin/app_process",
            "-Djava.class.path=$apk",
            "-Djava.library.path=$libDir",
            context.applicationInfo.dataDir,
            AiToolEntry::class.java.name,
            d.absolutePath,
        )
        val pb = ProcessBuilder(cmd)
            .redirectErrorStream(true)
            .redirectOutput(File(d, F_PROCLOG))
        pb.environment()["CLASSPATH"] = apk
        toolProcess = pb.start()
        true
    } catch (t: Throwable) {
        runCatching { File(d, F_PROCLOG).writeText("APP_PROC_START_FAIL: ${t.javaClass.simpleName}: ${t.message}\n") }
        false
    }

    private fun isProcessAlive(): Boolean {
        val p = toolProcess ?: return false
        return try {
            p.exitValue(); false
        } catch (_: IllegalThreadStateException) {
            true
        }
    }

    fun cancel() {
        toolProcess?.destroy(); toolProcess = null
    }
}
