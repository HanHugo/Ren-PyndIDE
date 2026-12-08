package com.renpy.mobile.engine

import android.content.Context
import com.renpy.mobile.i18n.t
import java.io.File

/**
 * 真实游戏预览的统一启动入口。
 *
 * 供「编译后预览」按钮与 AI 工具 ide_preview_game 共用，逻辑一致：
 *  1) 校验 arm64 / SDK / 项目 game 目录；
 *  2) 注入 game/debug_console.rpy 钩子（供调试器控制台执行命令，可关闭）；
 *  3) 启动 :game 进程的 PythonSDLActivity，带项目路径 / SDK 路径 / 调试器开关。
 *
 * 注意：调用方必须先完成编译（.rpy → .rpyc），否则注入的钩子不生效。
 */
object PreviewLauncher {

    data class Result(val ok: Boolean, val message: String, val detail: String = "")

    /** 注入 Ren'Py 控制台钩子脚本，返回是否写入成功。 */
    fun injectDebugHook(projectPath: String): Boolean = try {
        val game = File(projectPath, "game")
        if (!game.isDirectory) return false
        val hook = File(game, "debug_console.rpy")
        val script = buildString {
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
            appendLine("                    open(out_file, 'w', encoding='utf-8').write(buf.getvalue())")
            appendLine("        except Exception:")
            appendLine("            pass")
            appendLine("    if '_ndide_debug_poll' not in renpy.config.periodic_callbacks:")
            appendLine("        renpy.config.periodic_callbacks.append(_ndide_debug_poll)")
        }
        hook.writeText(script)
        true
    } catch (e: Exception) {
        false
    }

    /**
     * 启动预览。
     * @param debugEnabled 是否挂载调试器面板 + 注入控制台钩子
     * @param injectHook 是否注入 console 钩子（仅 debugEnabled 时有效）
     */
    fun launch(
        context: Context,
        projectPath: String,
        debugEnabled: Boolean,
        skipCompile: Boolean = false,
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
        if (!File(projectPath, "game").isDirectory)
            return Result(false, t("预览失败：项目无 game 目录"), "$projectPath 不含 game/")

        if (debugEnabled) injectDebugHook(projectPath)

        return try {
            val intent = android.content.Intent(context, Class.forName("org.renpy.android.PythonSDLActivity"))
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            intent.putExtra("project_path", projectPath)
            intent.putExtra("sdk_path", sdkBase.absolutePath)
            intent.putExtra("debug_enabled", debugEnabled)
            // 调试器各子项开关：默认全开，可由调用方通过 extras 覆盖
            intent.putExtra("dbg_logcat", true)
            intent.putExtra("dbg_diag", true)
            intent.putExtra("dbg_perf", true)
            intent.putExtra("dbg_console", debugEnabled)
            intent.putExtra("dbg_control", true)
            intent.putExtra("dbg_screenshot", true)
            context.startActivity(intent)
            Result(true, t("游戏预览已启动"),
                buildString {
                    appendLine("已在新窗口启动真实 Ren'Py 游戏（独立进程 :game）。")
                    appendLine("项目：$projectPath")
                    appendLine("SDK：$sdkBase")
                    if (debugEnabled) appendLine("调试器：已启用（右下角“调试”按钮展开面板）")
                    appendLine("若窗口黑屏或闪退，请展开调试器查看日志，或到 内部存储/Android/data/<包名>/files/preview-logs/ 导出日志文件。")
                })
        } catch (e: Exception) {
            Result(false, t("启动预览失败：{0}", e.message ?: ""), "start preview error: ${e.message}")
        }
    }
}
