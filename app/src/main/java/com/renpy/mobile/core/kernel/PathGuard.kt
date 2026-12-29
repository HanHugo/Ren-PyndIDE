package com.renpy.mobile.core.kernel

import java.io.File

class PathBoundaryException(message: String) : IllegalArgumentException(message)

/**
 * 唯一路径边界守卫：用 canonicalFile（解析 .. 与符号链接后的真实路径）做根目录归属判断。
 * ToolGateway 与 ProjectFileStore 共用同一套逻辑，不允许各处自己写 startsWith 字符串判断。
 */
object PathGuard {

    fun canonicalRoot(root: File): File = root.canonicalFile

    fun isInside(target: File, allowedRoots: Collection<File>): Boolean {
        val roots = allowedRoots.mapNotNull {
            try { it.canonicalFile.toPath() } catch (_: Throwable) { null }
        }
        val path = try { target.canonicalFile.toPath() } catch (_: Throwable) { return false }
        return roots.any { root -> path.startsWith(root) }
    }

    /** 返回解析后的真实目标 File；越界时抛 PathBoundaryException。 */
    fun requireInside(target: File, allowedRoots: Collection<File>): File {
        val canonical = try { target.canonicalFile } catch (e: Exception) {
            throw PathBoundaryException("无法解析路径：${target.path}")
        }
        if (!isInside(canonical, allowedRoots)) {
            throw PathBoundaryException("路径越界（不在允许的项目根目录内）：${target.path}")
        }
        return canonical
    }

    /** 规范化相对路径：拒绝绝对路径、盘符与 .. 跳出。 */
    fun safeRelativePath(raw: String): String {
        val normalized = raw.replace('\\', '/').trim()
        require(normalized.isNotEmpty() && !normalized.startsWith('/')) { "不允许绝对路径：$raw" }
        require(!Regex("^[A-Za-z]:").containsMatchIn(normalized)) { "不允许盘符路径：$raw" }
        val parts = normalized.split('/').filter { it.isNotEmpty() && it != "." }
        require(parts.isNotEmpty() && parts.none { it == ".." }) { "路径含非法上级引用：$raw" }
        return parts.joinToString("/")
    }
}
