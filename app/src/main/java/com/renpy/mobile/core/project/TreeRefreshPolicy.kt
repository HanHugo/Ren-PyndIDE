package com.renpy.mobile.core.project

import com.renpy.mobile.model.FileNode
import java.io.File

/** 文件树刷新辅助：用纯 JVM 结构+元数据签名判断磁盘树是否变化，避免无变化时反复重组 UI。 */
object TreeRefreshPolicy {
    fun signature(nodes: List<FileNode>): Long {
        var acc = 1125899906842597L
        fun walk(list: List<FileNode>) {
            for (n in list.sortedBy { it.name.lowercase() }) {
                val f = if (n.path.isNotEmpty()) File(n.path) else null
                acc = acc * 31 + n.name.hashCode()
                acc = acc * 31 + (if (n.isDirectory) 1 else 0)
                acc = acc * 31 + n.children.size
                acc = acc * 31 + (if (f != null) f.lastModified() else 0L).hashCode()
                acc = acc * 31 + (if (f != null && !n.isDirectory) f.length() else 0L).hashCode()
                walk(n.children)
            }
        }
        walk(nodes)
        return acc
    }
}
