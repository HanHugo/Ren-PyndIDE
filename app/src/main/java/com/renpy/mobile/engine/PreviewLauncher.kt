package com.renpy.mobile.engine

import android.content.Context
import com.renpy.mobile.core.project.BuildArtifactFilter
import com.renpy.mobile.i18n.t
import com.renpy.mobile.project.ProjectInfo
import java.io.File

/**
 * 真实游戏预览的统一启动入口。
 *
 * 供编辑器/全局预览按钮与 AI 工具 ide_preview_game 共用，保证单一事实源：
 *  1) 校验 arm64 / SDK / 项目 game 目录；
 *  2) debugEnabled=true：在编译「之前」注入 game/debug_console.rpy（若内容有变化），
 *     并确保该钩子有对应 .rpyc（钩子新写入或编译缓存过期时增量编译一次）；
 *     debugEnabled=false：清理残留的 debug_console.rpy/.rpyc 与命令/输出 txt，
 *     彻底关掉控制台后门并以纯净模式启动；
 *  3) 启动 :game 进程的 PythonSDLActivity，带项目路径 / SDK 路径 / 调试器开关。
 */
object PreviewLauncher {

    data class Result(val ok: Boolean, val message: String, val detail: String = "")

    private const val HOOK_RPY = "debug_console.rpy"
    private const val HOOK_RPYC = "debug_console.rpyc"

    private fun debugHookScript(): String = buildString {
        appendLine("# Ren'PyndIDE 调试器控制台钩子（自动生成，可安全删除）")
        appendLine("init python:")
        appendLine("    import renpy, os")
        appendLine("    def _ndide_debug_poll():")
        appendLine("        try:")
        appendLine("            cmd_file = os.path.join(renpy.config.gamedir, 'debug_cmd.txt')")
        appendLine("            out_file = os.path.join(renpy.config.gamedir, 'debug_out.txt')")
        appendLine("            if os.path.exists(cmd_file):")
        appendLine("                expr = open(cmd_file, 'r', encoding='utf-8').read().strip()")
        appendLine("                os.remove(cmd_file)")
        appendLine("                if expr:")
        appendLine("                    import io, traceback")
        appendLine("                    buf = io.StringIO()")
        appendLine("                    try:")
        appendLine("                        result = eval(expr, {'renpy': renpy})")
        appendLine("                        buf.write(repr(result))")
        appendLine("                    except Exception:")
        appendLine("                        try:")
        appendLine("                            exec(expr, {'renpy': renpy})")
        appendLine("                            buf.write('OK')")
        appendLine("                        except Exception:")
        appendLine("                            buf.write(traceback.format_exc())")
        appendLine("                    tmp_out = out_file + '.tmp'")
        appendLine("                    open(tmp_out, 'w', encoding='utf-8').write(buf.getvalue())")
        appendLine("                    os.replace(tmp_out, out_file)")
        appendLine("        except Exception:")
        appendLine("            pass")
        appendLine("    if '_ndide_debug_poll' not in renpy.config.periodic_callbacks:")
        appendLine("        renpy.config.periodic_callbacks.append(_ndide_debug_poll)")
    }

    /** 注入钩子（内容一致时不重写，避免每次预览无谓触发重编译）；返回是否写入了新内容。 */
    fun injectDebugHook(projectPath: String): Boolean = try {
        val game = File(projectPath, "game")
        if (!game.isDirectory) return false
        val hook = File(game, HOOK_RPY)
        val script = debugHookScript()
        if (!hook.exists() || hook.readText(Charsets.UTF_8) != script) {
            hook.writeText(script, Charsets.UTF_8)
            true
        } else {
            false
        }
    } catch (e: Exception) {
        false
    }

    /** 清理预览调试钩子及其 .rpyc / 临时 txt，返回是否移除了文件。 */
    fun cleanDebugArtifacts(projectPath: String): Boolean {
        val game = File(projectPath, "game")
        var removed = false
        for (name in listOf(HOOK_RPY, HOOK_RPYC, "debug_cmd.txt", "debug_out.txt")) {
            val f = File(game, name)
            if (f.exists() && f.delete()) removed = true
        }
        return removed
    }

    /**
     * 启动预览。
     * @param debugEnabled 是否挂载调试器面板 + 注入并编译控制台钩子；false 时清理残留后门纯净启动
     * @param skipCompile 是否跳过完整项目编译（调用方已编译过时传 true）。
     *                    即使为 true，只要调试钩子 .rpy 新写入或 .rpyc 缺失/过期，仍会自动增量编译钩子，
     *                    保证注入的 debug_console.rpy 不会因缺少 .rpyc 而失效。
     */
    suspend fun launch(
        context: Context,
        projectPath: String,
        debugEnabled: Boolean,
        skipCompile: Boolean = true,
    ): Result {
        val abi = android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: ""
        if (!abi.contains("arm64"))
            return Result(false, t("预览不可用：仅支持 arm64 设备"),
                "librenpython.so 只有 arm64-v8a，当前主 ABI=$abi。")
        val sdkBase = EngineBridge.sdkBase(context)
            ?: return Result(false, t("预览失败：SDK 未安装"),
                "请先在设置里安装 Ren'Py SDK 核心（含 renpy.py / renpy/ / lib/）。")
        if (!File(sdkBase, "renpy.py").isFile)
            return Result(false, t("预览失败：SDK 结构不完整"), "缺少 renpy.py：${sdkBase.absolutePath}")
        val gameDir = File(projectPath, "game")
        if (!gameDir.isDirectory)
            return Result(false, t("预览失败：项目无 game 目录"), "$projectPath 不含 game/")

        // 先终止并等待旧 :game 进程真正退出，再注入钩子/编译/启动新窗口，
        // 避免旧进程尚未死透时 AMS 把新 Intent 发给旧实例或随后 onDestroy 杀掉新进程。
        stopRunningGameProcess(context)

        var hookCompiledNote = ""
        if (debugEnabled) {
            val hookWritten = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                injectDebugHook(projectPath)
            }
            val hook = File(gameDir, HOOK_RPY)
            val rpyc = File(gameDir, HOOK_RPYC)
            val hookNeedsCompile = hookWritten || !rpyc.isFile || rpyc.lastModified() < hook.lastModified()
            if (!skipCompile || hookNeedsCompile) {
                val cr = EngineBridge.compile(
                    context = context,
                    project = ProjectInfo(
                        name = File(projectPath).name,
                        path = projectPath,
                        template = "",
                        createdAt = 0L,
                    ),
                    onLog = { _, _ -> },
                    onProgress = { _, _, _, _ -> },
                )
                if (!cr.success) {
                    return Result(
                        false,
                        t("预览失败：编译未通过"),
                        "${cr.message}\n请先在编辑器修复脚本编译错误后再预览。",
                    )
                }
                if (skipCompile && hookNeedsCompile) hookCompiledNote = "（已增量补编译调试控制台钩子）"
            }
        } else {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                cleanDebugArtifacts(projectPath)
            }
        }

        return try {
            val intent = android.content.Intent(context, Class.forName("org.renpy.android.PythonSDLActivity"))
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
            intent.putExtra("project_path", projectPath)
            intent.putExtra("sdk_path", sdkBase.absolutePath)
            intent.putExtra("debug_enabled", debugEnabled)
            intent.putExtra("dbg_logcat", debugEnabled)
            intent.putExtra("dbg_diag", debugEnabled)
            intent.putExtra("dbg_perf", debugEnabled)
            intent.putExtra("dbg_console", debugEnabled)
            intent.putExtra("dbg_control", debugEnabled)
            intent.putExtra("dbg_screenshot", debugEnabled)
            context.startActivity(intent)
            Result(true, t("游戏预览已启动"),
                buildString {
                    appendLine("已在新窗口启动真实 Ren'Py 游戏（独立进程 :game）。")
                    appendLine("项目：$projectPath")
                    appendLine("SDK：$sdkBase")
                    if (debugEnabled) {
                        appendLine("调试器：已启用（底部胶囊条，点击或上滑展开日志与控制台）$hookCompiledNote")
                    } else {
                        appendLine("调试器：已关闭（纯净预览，残留调试钩子已清理）")
                    }
                    appendLine("若窗口黑屏或闪退，请展开调试器查看日志，或到 内部存储/Android/data/<包名>/files/preview-logs/ 导出日志文件。")
                })
        } catch (e: Exception) {
            Result(false, t("启动预览失败：{0}", e.message ?: ""), "start preview error: ${e.message}")
        }
    }

    /** 启动新预览前清理旧 :game 进程并等待其退出（最多 2 秒），确保全新 Python/SDL 与干净调试器实例。 */
    private suspend fun stopRunningGameProcess(context: Context) {
        runCatching {
            val am = context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager ?: return
            val selfPid = android.os.Process.myPid()
            val target = context.packageName + ":game"
            val procs = am.runningAppProcesses.orEmpty()
            for (p in procs) {
                if (p.processName == target && p.pid != selfPid) {
                    runCatching { android.os.Process.killProcess(p.pid) }
                }
            }
            val deadline = System.currentTimeMillis() + 2000L
            while (System.currentTimeMillis() < deadline) {
                val alive = am.runningAppProcesses.orEmpty().any { it.processName == target && it.pid != selfPid }
                if (!alive) break
                kotlinx.coroutines.delay(60L)
            }
        }
    }

    /** 供打包侧引用的调试临时文件名检查（与发行过滤规则一致）。 */
    fun isDebugTransientFileName(name: String): Boolean = BuildArtifactFilter.isDebugTransientName(name)
}
