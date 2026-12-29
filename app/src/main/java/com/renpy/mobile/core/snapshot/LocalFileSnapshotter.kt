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
 * 本地文件快照器：敏感写/删之前备份原文件，支持按快照 ID 精确回滚。
 * 索引使用 java.util.Properties 标准读写（UTF-8），不用正则解析配置字符串。
 */
class LocalFileSnapshotter(private val rootDir: File) {

    fun snapshot(files: Collection<File>): String? {
        val targets = files.mapNotNull {
            try { it.canonicalFile } catch (_: Throwable) { null }
        }.filter { it.isFile }.distinct()
        if (targets.isEmpty()) return null

        if (!rootDir.exists()) rootDir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val id = "$stamp-${UUID.randomUUID().toString().take(8)}"
        val dir = File(rootDir, id)
        require(dir.mkdirs()) { "无法创建快照目录：$dir" }

        val props = Properties()
        props.setProperty("count", targets.size.toString())
        targets.forEachIndexed { i, f ->
            val blob = File(dir, "blob_$i")
            f.inputStream().use { input -> FileOutputStream(blob).use { out -> input.copyTo(out); out.fd.sync() } }
            props.setProperty("path.$i", f.absolutePath)
        }
        OutputStreamWriter(FileOutputStream(File(dir, "index.properties")), Charsets.UTF_8).use { w ->
            props.store(w, "local snapshot $id")
        }
        return id
    }

    /** 回滚指定快照，返回成功恢复的文件数量。非法快照 ID 直接拒绝。 */
    fun rollback(id: String): Int {
        require(id.matches(Regex("[A-Za-z0-9_-]+"))) { "非法快照 ID" }
        val dir = File(rootDir, id)
        val idxFile = File(dir, "index.properties")
        if (!idxFile.isFile) return 0

        val props = Properties()
        InputStreamReader(FileInputStream(idxFile), Charsets.UTF_8).use { props.load(it) }
        val count = props.getProperty("count")?.toIntOrNull() ?: 0
        var restored = 0
        for (i in 0 until count) {
            val targetPath = props.getProperty("path.$i") ?: continue
            val blob = File(dir, "blob_$i")
            if (!blob.isFile) continue
            val target = File(targetPath)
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
        return restored
    }
}
