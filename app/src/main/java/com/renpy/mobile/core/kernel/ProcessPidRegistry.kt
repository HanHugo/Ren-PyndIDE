package com.renpy.mobile.core.kernel

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 可持久化的子进程树登记与按身份安全杀树（纯 JVM，不依赖 android.*，可单测）：
 * - 登记时写入 "pid starttime" 到 pid 文件（starttime 取自 /proc/<pid>/stat 第 22 字段）；
 * - 校验活性时同时核对 starttime 一致、且进程状态不是 Z（zombie 视为已死，避免未回收僵尸误判存活）；
 *   → 主进程重启后即使 pid 文件还在，也绝不会因 PID 被系统回收重用而误杀无关进程；
 * - 杀树时通过 /proc/<pid>/task/<pid>/children 自底向上收集后代并发 SIGKILL，最后杀根进程。
 */
object ProcessPidRegistry {

    /** 解析 Linux /proc/<pid>/stat 的启动时间（field 22，单位 clock tick）。comm 字段可含空格与括号。 */
    fun parseStat(statText: String): Pair<Char, Long>? {
        val closeParen = statText.lastIndexOf(')')
        if (closeParen < 0 || closeParen + 2 >= statText.length) return null
        val after = statText.substring(closeParen + 1).trim()
        val tokens = after.split(' ', '\t', '\n', '\r').filter { it.isNotEmpty() }
        if (tokens.size <= 19) return null
        val state = tokens[0].firstOrNull() ?: return null
        val starttime = tokens[19].toLongOrNull() ?: return null
        return Pair(state, starttime)
    }

    fun processStat(pid: Int, procRoot: File = File("/proc")): Pair<Char, Long>? {
        return runCatching { parseStat(File(procRoot, "$pid/stat").readText()) }.getOrNull()
    }

    /** 取 java.lang.Process 的真实 PID（优先公开 pid()，兜底反射字段）。 */
    fun pidOf(p: Process): Int {
        runCatching {
            val v = (Process::class.java.getMethod("pid").invoke(p) as Number).toInt()
            if (v > 0) return v
        }
        for (fieldName in listOf("pid", "processId")) {
            runCatching {
                val f = p.javaClass.getDeclaredField(fieldName)
                f.isAccessible = true
                val v = (f.get(p) as Number).toInt()
                if (v > 0) return v
            }
        }
        return -1
    }

    fun record(pidFile: File, pid: Int, procRoot: File = File("/proc")): Boolean {
        if (pid <= 0) return false
        val stat = processStat(pid, procRoot) ?: return false
        pidFile.parentFile?.mkdirs()
        val tmp = File(pidFile.parentFile, "${pidFile.name}.${System.nanoTime()}.tmp")
        tmp.writeText("$pid ${stat.second}\n")
        if (!tmp.renameTo(pidFile)) {
            pidFile.writeText("$pid ${stat.second}\n")
            tmp.delete()
        }
        return true
    }

    private fun readEntry(pidFile: File): Pair<Int, Long>? = runCatching {
        if (!pidFile.isFile) return null
        val parts = pidFile.readText().trim().split(Regex("\\s+"))
        val pid = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val st = parts.getOrNull(1)?.toLongOrNull() ?: return null
        if (pid <= 0) null else Pair(pid, st)
    }.getOrNull()

    /** 记录的进程当前是否真实存活（排除 PID 复用与僵尸态）。 */
    fun isRecordedAlive(pidFile: File, procRoot: File = File("/proc")): Boolean {
        val (pid, st) = readEntry(pidFile) ?: return false
        val now = processStat(pid, procRoot) ?: return false
        return now.first != 'Z' && now.first != 'X' && now.second == st
    }

    /**
     * 终止登记的整棵子进程树（仅当 starttime 匹配才动手，防误杀）。
     * 返回本次发送 SIGKILL 的进程个数。
     */
    fun killRecordedTree(pidFile: File, procRoot: File = File("/proc")): Int {
        val entry = readEntry(pidFile)
        if (entry == null) {
            pidFile.delete()
            return 0
        }
        val (rootPid, st) = entry
        val statNow = processStat(rootPid, procRoot)
        if (statNow == null || statNow.first == 'Z' || statNow.first == 'X' || statNow.second != st) {
            pidFile.delete()
            return 0
        }
        // 再复核一次收集到的后代属于同一棵进程树（collectDescendants 基于当前 PID）
        val descendants = ProcessRunner.collectDescendants(rootPid)
        var killed = 0
        for (cpid in descendants.asReversed()) {
            if (cpid == rootPid) continue
            if (sendKill9(cpid)) killed++
        }
        if (sendKill9(rootPid)) killed++
        // 等待根进程退出或被回收（最多 1.5s），再补杀可能后 fork 出的后代
        val deadline = System.currentTimeMillis() + 1500L
        while (System.currentTimeMillis() < deadline) {
            val s = processStat(rootPid, procRoot) ?: break
            if (s.first == 'Z' || s.first == 'X') break
            Thread.sleep(40L)
        }
        for (cpid in ProcessRunner.collectDescendants(rootPid).asReversed()) {
            if (cpid != rootPid) sendKill9(cpid)
        }
        pidFile.delete()
        return killed
    }

    private fun sendKill9(pid: Int): Boolean {
        val exe = when {
            File("/system/bin/kill").canExecute() -> "/system/bin/kill"
            File("/bin/kill").canExecute() -> "/bin/kill"
            else -> "kill"
        }
        return try {
            val p = ProcessBuilder(exe, "-9", pid.toString()).redirectErrorStream(true).start()
            p.waitFor(800, TimeUnit.MILLISECONDS)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** 供测试或诊断判断某 PID 是否已不存在或为僵尸态。 */
    fun isGoneOrZombie(pid: Int, procRoot: File = File("/proc")): Boolean {
        val s = processStat(pid, procRoot) ?: return true
        return s.first == 'Z' || s.first == 'X'
    }
}
