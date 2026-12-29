package com.renpy.mobile.core.snapshot

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Properties
import java.util.UUID
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.AtomicMoveNotSupportedException

/**
 * 本地文件/目录快照器：敏感写/删/移动之前备份原文件或整个目录，支持按快照 ID 精确回滚。
 * 索引使用 java.util.Properties 标准读写（UTF-8），不用正则解析配置字符串。
 *
 * 扩展能力（为 AI 项目全权管理提供可靠兜底）：
 * - 支持备份**目录**（递归备份全部子文件），回滚时先清理目标目录再完整还原；
 * - 支持备份**当时不存在的路径**（新建占位记录）：回滚时若目标在快照时不存在，
 *   则把后来新建的文件/目录一并删除，做到真正的「完全还原」。
 */
class LocalFileSnapshotter(private val rootDir: File) {

    fun snapshot(files: Collection<File>): String? {
        val targets = files.mapNotNull {
            try { it.canonicalFile } catch (_: Throwable) { null }
        }.filter { it.isFile || it.isDirectory || !it.exists() }.distinct()
        if (targets.isEmpty()) return null

        if (!rootDir.exists()) rootDir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val id = "$stamp-${UUID.randomUUID().toString().take(8)}"
        val dir = File(rootDir, id)
        require(dir.mkdirs()) { "无法创建快照目录：$dir" }

        val props = Properties()
        props.setProperty("count", targets.size.toString())
        var blobSeq = 0
        targets.forEachIndexed { i, f ->
            when {
                f.isFile -> {
                    val blob = File(dir, "blob_$blobSeq")
                    blobSeq++
                    copyFileSynced(f, blob)
                    props.setProperty("path.$i", f.absolutePath)
                    props.setProperty("kind.$i", "file")
                    props.setProperty("existed.$i", "true")
                    props.setProperty("blob.$i", blob.name)
                }
                f.isDirectory -> {
                    val treeName = "tree_$blobSeq"
                    blobSeq++
                    val treeDir = File(dir, treeName)
                    require(treeDir.mkdirs()) { "无法创建目录快照：$treeDir" }
                    f.copyRecursively(treeDir, overwrite = true)
                    props.setProperty("path.$i", f.absolutePath)
                    props.setProperty("kind.$i", "dir")
                    props.setProperty("existed.$i", "true")
                    props.setProperty("blob.$i", treeName)
                }
                else -> {
                    // 当时不存在的路径：只登记占位，回滚时删除后来新建的目标
                    props.setProperty("path.$i", f.absolutePath)
                    props.setProperty("kind.$i", "missing")
                    props.setProperty("existed.$i", "false")
                }
            }
        }
        OutputStreamWriter(FileOutputStream(File(dir, "index.properties")), Charsets.UTF_8).use { w ->
            props.store(w, "local snapshot $id")
        }
        return id
    }

    /**
     * 回滚指定快照，返回成功恢复/清除的目标项数量。非法快照 ID 直接拒绝。
     * 恢复顺序：先清除「快照时不存在、后来被新建的路径」，再恢复原本存在的目录与文件。
     */
    fun rollback(id: String): Int {
        require(id.matches(Regex("[A-Za-z0-9_-]+"))) { "非法快照 ID" }
        val dir = File(rootDir, id)
        val idxFile = File(dir, "index.properties")
        if (!idxFile.isFile) return 0

        val props = Properties()
        InputStreamReader(FileInputStream(idxFile), Charsets.UTF_8).use { props.load(it) }
        val count = props.getProperty("count")?.toIntOrNull() ?: 0
        var restored = 0

        val createdTargets = (0 until count)
            .filter { props.getProperty("existed.$it") == "false" }
            .mapNotNull { props.getProperty("path.$it") }
            .sortedByDescending { it.count { ch -> ch == '/' || ch == '\\' } }
        for (p in createdTargets) {
            val target = File(p)
            if (target.exists() && target.deleteRecursively()) restored++
        }

        val existingIndices = (0 until count)
            .filter { props.getProperty("existed.$it") != "false" }
            .sortedBy { props.getProperty("path.$it")?.count { ch -> ch == '/' || ch == '\\' } ?: 0 }

        for (i in existingIndices) {
            val targetPath = props.getProperty("path.$i") ?: continue
            val kind = props.getProperty("kind.$i") ?: "file"
            val blobName = props.getProperty("blob.$i") ?: continue
            val blob = File(dir, blobName)
            val target = File(targetPath)
            if (kind == "dir") {
                if (!blob.isDirectory) continue
                if (target.exists() && !target.deleteRecursively()) continue
                val parent = target.parentFile
                if (parent != null && !parent.exists() && !parent.mkdirs()) continue
                if (blob.copyRecursively(target, overwrite = true)) restored++
            } else {
                if (!blob.isFile) continue
                target.parentFile?.let { if (!it.exists()) it.mkdirs() }
                val tmp = File(target.parentFile ?: dir, ".restore-${UUID.randomUUID().toString().take(8)}.tmp")
                try {
                    blob.inputStream().use { inp -> FileOutputStream(tmp).use { o -> inp.copyTo(o); o.fd.sync() } }
                    try {
                        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    }
                    restored++
                } finally {
                    if (tmp.exists()) tmp.delete()
                }
            }
        }
        return restored
    }

    private fun copyFileSynced(src: File, dst: File) {
        src.inputStream().use { input ->
            FileOutputStream(dst).use { out -> input.copyTo(out); out.fd.sync() }
        }
    }
}
