package com.renpy.mobile.core.runtime

import java.io.File
import java.util.Properties

/**
 * Ren'Py 引擎字节码缓存清理策略（纯 JVM，可单测）。
 *
 * 背景：旧实现每次预览都在 `:game` 进程里递归删除共享 SDK `renpy/` 下全部 .pyc/.pyo/__pycache__，
 * 导致每次预览 CPython 都要重新编译几百个引擎源码文件（手机端明显拖慢启动），
 * 而陈旧 pyc 导致 `store.renpy` 绑定错误本质上只在「首次安装/升级/重解包 SDK」时发生。
 *
 * 新策略：用关键引擎源文件的 (length, lastModified) 指纹盖章。
 * - 无印章或指纹不一致（SDK 首次使用/更新/被替换）：执行一次全量清理并写印章；
 * - 发现与 .py 同名并存的裸 .pyc/.pyo（非 __pycache__ 标准路径）：立即清理一次；
 * - 其余情况：一个文件都不删，直接复用 CPython 已校验过的 __pycache__。
 */
object BytecodeCachePolicy {
    private const val STAMP_FILE = ".renpyndide-pyc-stamp.properties"
    private const val STAMP_VERSION = "1"

    private val FINGERPRINT_SOURCES = listOf(
        "renpy/__init__.py",
        "renpy/minstore.py",
        "renpy/exports/__init__.py",
        "renpy.py",
    )

    data class CleanResult(
        val cleaned: Boolean,
        val removedFiles: Int,
        val reason: String,
    )

    fun fingerprint(sdkBase: File): String = buildString {
        append(STAMP_VERSION)
        for (rel in FINGERPRINT_SOURCES) {
            val f = File(sdkBase, rel)
            append('|').append(rel)
            append(':').append(if (f.isFile) f.length() else -1L)
            append(':').append(if (f.isFile) f.lastModified() else 0L)
        }
    }

    fun hasLoosePyc(renpyDir: File): Boolean {
        if (!renpyDir.isDirectory) return false
        val files = renpyDir.listFiles() ?: return false
        for (f in files) {
            if (f.isDirectory) {
                if (f.name == "__pycache__") continue
                if (hasLoosePyc(f)) return true
            } else if ((f.name.endsWith(".pyc") || f.name.endsWith(".pyo"))) {
                return true
            }
        }
        return false
    }

    fun cleanRenpyIfNeeded(sdkBase: File, renpyDir: File = File(sdkBase, "renpy")): CleanResult {
        val current = fingerprint(sdkBase)
        val stamp = File(sdkBase, STAMP_FILE)
        val props = Properties()
        if (stamp.isFile) {
            runCatching { stamp.inputStream().use { props.load(it) } }
        }
        val lastFp = props.getProperty("fingerprint") ?: ""
        val loose = hasLoosePyc(renpyDir)

        if (lastFp == current && !loose) {
            return CleanResult(cleaned = false, removedFiles = 0, reason = "缓存指纹未变，复用引擎字节码")
        }
        val removed = cleanPycTree(renpyDir)
        // 删除印章后重写：只有写成功才保证下次不会重复清
        runCatching {
            stamp.writeText("fingerprint=$current\nlastCleanMs=${System.currentTimeMillis()}\n", Charsets.UTF_8)
        }
        val reason = when {
            lastFp.isEmpty() -> "首次记录引擎缓存指纹，执行一次清理"
            lastFp != current -> "引擎 SDK 版本/时间戳已变化，清理陈旧字节码"
            else -> "检测到非标准路径裸 .pyc/.pyo，清理一次"
        }
        return CleanResult(cleaned = true, removedFiles = removed, reason = reason)
    }

    fun cleanPycTree(dir: File): Int {
        if (!dir.isDirectory) return 0
        var removed = 0
        for (f in dir.listFiles() ?: emptyArray()) {
            if (f.isDirectory) {
                if (f.name == "__pycache__") {
                    removed += deleteTree(f)
                } else {
                    removed += cleanPycTree(f)
                }
            } else if (f.name.endsWith(".pyc") || f.name.endsWith(".pyo")) {
                if (f.delete()) removed++
            }
        }
        return removed
    }

    /** 删除目录树，但返回值只统计删除的字节码文件数（不把空目录算成文件）。 */
    private fun deleteTree(f: File): Int {
        var count = 0
        if (f.isDirectory) {
            for (c in f.listFiles() ?: emptyArray()) count += deleteTree(c)
            f.delete()
        } else if (f.name.endsWith(".pyc") || f.name.endsWith(".pyo")) {
            if (f.delete()) count++
        }
        return count
    }
}
