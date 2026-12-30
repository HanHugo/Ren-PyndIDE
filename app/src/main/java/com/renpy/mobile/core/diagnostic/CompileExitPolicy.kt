package com.renpy.mobile.core.diagnostic

/**
 * 编译子进程退出后的状态裁决（纯 JVM，可单测）。
 *
 * 修复旧版「只要本次新写出哪怕 1 个 rpyc，就把 RUNNING 硬改成 COMPILE_DONE rc=0」的假成功逻辑：
 * Python 侧 compile_boot_ide.py 会先捕获 SystemExit 并把真实退出码写入 status.txt 再退出；
 * 若进程死了而 status.txt 仍是 RUNNING，说明是非正常退出（崩溃/被信号终止等），一律判失败。
 */
object CompileExitPolicy {

    /**
     * @param latestStatus 宽限等待后从 status.txt 重新读到的最新状态
     * @param runningMarker 进行中标记（通常为 "RUNNING"）
     * @param processExitCode 外部进程真实退出码（读不到时传 null）
     */
    fun statusAfterProcessExit(
        latestStatus: String,
        runningMarker: String,
        processExitCode: Int?,
    ): String {
        // Python 包装脚本或 native 已写入权威结束状态，直接采用
        if (latestStatus.isNotBlank() && latestStatus != runningMarker) return latestStatus
        if (processExitCode != null && processExitCode != 0) {
            return "PROC_EXIT: 编译进程异常退出（退出码 $processExitCode），编译未完成"
        }
        // 即使进程退出码恰好为 0，只要 Python 包装层/native 没确认 COMPILE_DONE，也不按部分产出猜成功
        return "PROC_EXIT: 编译进程提前退出（退出码 ${processExitCode ?: "未知"}），未收到正常完成状态"
    }

    fun isCompileDone(status: String): Boolean = status.startsWith("COMPILE_DONE")
}
