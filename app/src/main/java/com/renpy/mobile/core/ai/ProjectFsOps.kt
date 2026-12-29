package com.renpy.mobile.core.ai

import com.renpy.mobile.core.diff.LineDiff
import com.renpy.mobile.core.project.AiPathPolicy
import com.renpy.mobile.core.project.ProjectFileStore
import com.renpy.mobile.core.project.WriteOutcome
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.AtomicMoveNotSupportedException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * AI 项目全权文件系统操作集（纯 JVM，不依赖 Android Context）：
 * - 所有路径必须经过 [resolveInside] canonical 解析，严格限制在项目根目录之内（阻断 ../ 与软链接逃逸）；
 * - 项目根目录本身不可被删除、移动或覆盖（保护工程本体不被连根删）；
 * - 配合外层 ToolGateway 的快照，支持目录删除、移动、覆盖后的完整回滚（含删除 AI 新建的文件）。
 */
object ProjectFsOps {

    data class WriteResult(
        val ok: Boolean,
        val summary: String,
        val detail: String,
        val added: Int = 0,
        val removed: Int = 0,
        val diffLines: List<String> = emptyList(),
    )

    /** canonical 路径必须在项目根之内（等于根目录仅对读取/列表开放，由具体操作自行限制）。 */
    fun resolveInside(projectRoot: File, raw: String): File? {
        if (raw.isBlank()) return null
        val base = runCatching { projectRoot.canonicalFile }.getOrNull() ?: return null
        val f = if (File(raw).isAbsolute) File(raw) else File(base, raw)
        val canon = try { f.canonicalFile } catch (_: Exception) { return null }
        val inside = canon.path == base.path || canon.path.startsWith(base.path + File.separator)
        return if (inside) canon else null
    }

    private fun isRoot(base: File, f: File): Boolean = f.path == base.path

    fun relOf(base: File, f: File): String =
        if (isRoot(base, f)) "." else f.relativeTo(base).path.replace('\\', '/')

    fun sha256Of(file: File): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(8192)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    /** 目录与文件一并列出（含空目录、隐藏项与大小），支持深度限制与条目上限防爆。 */
    fun listFiles(root: File, rawPath: String, depth: Int, maxEntries: Int = 600): WriteResult {
        val base = root.canonicalFile
        val dir = resolveInside(base, rawPath.ifBlank { "." })
            ?: return WriteResult(false, "路径越界", "path not allowed: $rawPath")
        if (!dir.isDirectory) return WriteResult(false, "不是目录：${dir.name}", "not a directory: $rawPath")
        val maxDepth = depth.coerceIn(1, 12)
        val sb = StringBuilder()
        var count = 0
        val entries = dir.walkTopDown().maxDepth(maxDepth)
            .filter { it != dir && !it.path.contains("${File.separator}.git${File.separator}objects") }
            .sortedWith(compareBy({ it.relativeTo(dir).path.count { ch -> ch == '/' } }, { it.isFile }, { it.name.lowercase() }))
            .toList()
        for (e in entries) {
            if (count >= maxEntries) {
                sb.appendLine("…（超过上限 $maxEntries 条，已截断，可用 path 指定子目录继续看）")
                break
            }
            val rel = e.relativeTo(base).path.replace('\\', '/')
            if (e.isDirectory) sb.appendLine("[dir]  $rel/")
            else sb.appendLine("       $rel (${formatBytes(e.length())})")
            count++
        }
        if (count == 0) sb.append("(空目录)")
        return WriteResult(true, "共 $count 项（目录+文件）", "root=${relOf(base, dir)}\n" + sb.toString())
    }

    /** 带分页的大文件文本读取：offsetLine 从 1 开始，避免 30k 字符截断导致大脚本后半部分读不到。 */
    fun readText(root: File, rawPath: String, maxChars: Int, offsetLine: Int): WriteResult {
        val base = root.canonicalFile
        val f = resolveInside(base, rawPath)
            ?: return WriteResult(false, "路径越界", "path not allowed: $rawPath")
        if (!f.isFile) return WriteResult(false, "文件不存在：${f.name}", "not a file: $rawPath")
        if (f.name.endsWith(".jks", true) || f.name.endsWith(".keystore", true) || f.name.endsWith(".p12", true)) {
            return WriteResult(false, "二进制密钥文件不能按文本读取", "binary keystore; 可用 ide_file_info / ide_move_file / ide_copy_file / ide_delete_file 管理它")
        }
        val limit = maxChars.coerceIn(200, 200_000)
        val startLine = offsetLine.coerceAtLeast(1)
        return try {
            val (bytes, _) = AiPathPolicy.readBoundedBytes(f, 16 * 1024 * 1024)
            val allText = ProjectFileStore.decode(bytes).text
            val lines = allText.split("\n")
            val startIdx = (startLine - 1).coerceAtMost(lines.size)
            val picked = lines.drop(startIdx).joinToString("\n")
            val cut = picked.length > limit
            val shown = if (cut) picked.take(limit) else picked
            // 计算本次返回覆盖到的行号
            val consumedChars = if (cut) shown.length else picked.length
            var lineCursor = startIdx
            for (i in 0 until consumedChars.coerceAtMost(picked.length)) {
                if (picked[i] == '\n') lineCursor++
            }
            val nextLine = lineCursor + 1
            val endNote = when {
                startIdx >= lines.size && lines.size > 0 -> "（已到文件末尾，共 ${lines.size} 行）"
                cut || nextLine <= lines.size -> "\n…(本段结束；全文共 ${lines.size} 行，继续读请传 offset_line=$nextLine)"
                else -> "\n(文件末尾，共 ${lines.size} 行)"
            }
            WriteResult(true, "已读取 ${f.name}（${lines.size} 行）",
                "lines ${startLine}..${minOf(lines.size, lineCursor)} of ${lines.size}, encoding=utf-8\n$shown$endNote")
        } catch (e: Exception) {
            WriteResult(false, "读取失败：${e.message}", "read error: ${e.message}")
        }
    }

    fun writeText(root: File, rawPath: String, content: String, expectedHash: String? = null, allowAllProjectFiles: Boolean = true): WriteResult {
        val base = root.canonicalFile
        val f = resolveInside(base, rawPath)
            ?: return WriteResult(false, "路径越界", "path not allowed: $rawPath")
        if (isRoot(base, f)) return WriteResult(false, "不能覆盖项目根目录", "cannot overwrite project root")
        if (f.isDirectory) return WriteResult(false, "目标是目录", "target is a directory")
        val rel = relOf(base, f)
        if (allowAllProjectFiles == false && (rel.startsWith(".apk-assets/") || f.name == "android-build.json")) {
            return WriteResult(false, "受保护配置", "protected config: $rel（当前权限档位不允许直写，建议用 ide_set_build_config 或切换权限）")
        }
        return try {
            val oldText = if (f.isFile) runCatching { f.readText(Charsets.UTF_8) }.getOrNull() else null
            when (val w = ProjectFileStore(base).writeUtf8(f, content, expectedHash = expectedHash)) {
                is WriteOutcome.Written -> {
                    val diff = if (oldText != null) LineDiff.compute(oldText, content) else {
                        val adds = content.removeSuffix("\n").let { if (it.isEmpty()) 0 else it.count { c -> c == '\n' } + 1 }
                        LineDiff.Result(emptyList(), adds, 0)
                    }
                    val diffLines = LineDiff.snippet(oldText ?: "", content)
                    WriteResult(true, "已写入 $rel（+${diff.added} −${diff.removed}）",
                        "written $rel (+${diff.added} -${diff.removed}, sha256=${w.newHash.take(16)})",
                        diff.added, diff.removed, diffLines)
                }
                is WriteOutcome.Conflict -> WriteResult(false, "写入冲突：文件已被外部修改", "conflict: read again before overwriting")
                is WriteOutcome.Rejected -> WriteResult(false, "写入失败：${w.reason}", "write rejected: ${w.reason}")
            }
        } catch (e: Exception) {
            WriteResult(false, "写入失败：${e.message}", "write error: ${e.message}")
        }
    }

    fun deletePath(root: File, rawPath: String, recursive: Boolean): WriteResult {
        val base = root.canonicalFile
        val f = resolveInside(base, rawPath)
            ?: return WriteResult(false, "路径越界", "path not allowed: $rawPath")
        if (isRoot(base, f)) return WriteResult(false, "禁止删除项目根目录本身", "refuse to delete project root")
        if (!f.exists()) return WriteResult(false, "目标不存在：${f.name}", "not exists: $rawPath")
        val rel = relOf(base, f)
        return try {
            if (f.isDirectory) {
                val childCount = f.list()?.size ?: 0
                if (childCount > 0 && !recursive) {
                    return WriteResult(false, "目录非空（含 $childCount 项），需加 recursive=true 确认整目录删除", "directory not empty ($childCount items); pass recursive=true")
                }
                if (f.deleteRecursively()) WriteResult(true, "已删除目录 $rel", "deleted directory $rel (可回滚快照恢复)")
                else WriteResult(false, "删除目录部分失败：$rel", "deleteRecursively returned false")
            } else {
                val ok = f.delete()
                WriteResult(ok, if (ok) "已删除 $rel" else "删除失败：$rel", if (ok) "deleted file $rel" else "delete failed")
            }
        } catch (e: Exception) {
            WriteResult(false, "删除失败：${e.message}", "delete error: ${e.message}")
        }
    }

    fun movePath(root: File, srcRaw: String, dstRaw: String, overwrite: Boolean = false): WriteResult {
        val base = root.canonicalFile
        val src = resolveInside(base, srcRaw)
            ?: return WriteResult(false, "源路径越界", "src not allowed: $srcRaw")
        val dst = resolveInside(base, dstRaw)
            ?: return WriteResult(false, "目标路径越界", "dst not allowed: $dstRaw")
        if (isRoot(base, src) || isRoot(base, dst)) return WriteResult(false, "不能移动/覆盖项目根目录本身", "project root cannot be moved or overwritten")
        if (!src.exists()) return WriteResult(false, "源不存在：$srcRaw", "src not exists: $srcRaw")
        // 目录不能移动到它自己的子目录里
        if (src.isDirectory && (dst.path == src.path || dst.path.startsWith(src.path + File.separator))) {
            return WriteResult(false, "不能将目录移动到自己的子目录内", "cannot move directory into itself: $srcRaw -> $dstRaw")
        }
        if (dst.exists()) {
            if (!overwrite) return WriteResult(false, "目标已存在：$dstRaw（可传 overwrite=true 覆盖或先删除）", "destination exists; pass overwrite=true")
            if (dst.isDirectory) dst.deleteRecursively() else dst.delete()
        }
        return try {
            dst.parentFile?.let { if (!it.exists()) it.mkdirs() }
            try {
                Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                // 跨文件系统或目标被占用时回退递归复制后删除源
                if (src.isDirectory) {
                    src.copyRecursively(dst, overwrite = true)
                    src.deleteRecursively()
                } else {
                    Files.copy(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    src.delete()
                }
            }
            if (dst.exists()) WriteResult(true, "已移动/重命名 ${relOf(base, src)} → ${relOf(base, dst)}",
                "moved ${relOf(base, src)} -> ${relOf(base, dst)}")
            else WriteResult(false, "移动后目标不存在", "move verification failed")
        } catch (e: Exception) {
            WriteResult(false, "移动失败：${e.message}", "move error: ${e.message}")
        }
    }

    fun copyPath(root: File, srcRaw: String, dstRaw: String, overwrite: Boolean = false): WriteResult {
        val base = root.canonicalFile
        val src = resolveInside(base, srcRaw)
            ?: return WriteResult(false, "源路径越界", "src not allowed: $srcRaw")
        val dst = resolveInside(base, dstRaw)
            ?: return WriteResult(false, "目标路径越界", "dst not allowed: $dstRaw")
        if (!src.exists()) return WriteResult(false, "源不存在：$srcRaw", "src not exists: $srcRaw")
        if (src.isDirectory && (dst.path == src.path || dst.path.startsWith(src.path + File.separator))) {
            return WriteResult(false, "不能把目录复制到它自己的子目录里（会无限递归）", "cannot copy directory into itself")
        }
        return try {
            if (dst.exists()) {
                if (!overwrite) return WriteResult(false, "目标已存在：$dstRaw（传 overwrite=true 可覆盖）", "destination exists")
                if (dst.isDirectory) dst.deleteRecursively() else dst.delete()
            }
            dst.parentFile?.let { if (!it.exists()) it.mkdirs() }
            if (src.isDirectory) src.copyRecursively(dst, overwrite = true)
            else {
                try { Files.copy(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING) }
                catch (_: AtomicMoveNotSupportedException) { src.copyTo(dst, overwrite = true) }
            }
            WriteResult(true, "已复制 ${relOf(base, src)} → ${relOf(base, dst)}", "copied to ${relOf(base, dst)}")
        } catch (e: Exception) {
            WriteResult(false, "复制失败：${e.message}", "copy error: ${e.message}")
        }
    }

    fun makeDir(root: File, rawPath: String): WriteResult {
        val base = root.canonicalFile
        val dir = resolveInside(base, rawPath)
            ?: return WriteResult(false, "路径越界", "path not allowed: $rawPath")
        return try {
            if (dir.exists() && !dir.isDirectory) WriteResult(false, "同名文件已存在：$rawPath", "file exists at path")
            else if (dir.mkdirs() || dir.isDirectory) WriteResult(true, "目录已就绪：${relOf(base, dir)}", "dir ready: ${relOf(base, dir)}")
            else WriteResult(false, "创建目录失败：$rawPath", "mkdirs failed")
        } catch (e: Exception) {
            WriteResult(false, "创建目录失败：${e.message}", "mkdir error: ${e.message}")
        }
    }

    fun searchFiles(root: File, query: String, subDir: String = "", filePattern: String = "", regex: Boolean = false, maxResults: Int = 200): WriteResult {
        val base = root.canonicalFile
        val dir = resolveInside(base, subDir.ifBlank { "." })
            ?: return WriteResult(false, "路径越界", "subDir not allowed: $subDir")
        if (!dir.isDirectory) return WriteResult(false, "不是目录：$subDir", "not a directory: $subDir")
        if (query.isBlank() && filePattern.isBlank()) return WriteResult(false, "query 与 file_pattern 不能同时为空", "empty query")
        val limit = maxResults.coerceIn(1, 2000)
        val pattern = filePattern.trim()
        val nameMatches: (String) -> Boolean = { name ->
            if (pattern.isEmpty()) true
            else if (pattern.startsWith("*.") && pattern.length > 2) name.endsWith(pattern.substring(1), ignoreCase = true)
            else name.contains(pattern, ignoreCase = true)
        }
        val lineRegex: Regex? = try {
            if (query.isNotBlank() && regex) Regex(query) else if (query.isNotBlank()) null else null
        } catch (e: Exception) {
            return WriteResult(false, "正则表达式无效：${e.message}", "invalid regex: ${e.message}")
        }
        val out = ArrayList<String>()
        var truncated = false
        val files = dir.walkTopDown().maxDepth(12).filter { it.isFile && nameMatches(it.name) }
            .sortedBy { it.path }.toList()
        for (f in files) {
            if (out.size >= limit) { truncated = true; break }
            if (query.isBlank()) {
                out.add(relOf(base, f))
                continue
            }
            if (f.length() > 32L * 1024 * 1024) continue
            val bytes = runCatching {
                f.inputStream().use { ins ->
                    val buf = ByteArray(8192)
                    var off = 0
                    while (off < buf.size) {
                        val n = ins.read(buf, off, buf.size - off)
                        if (n <= 0) break
                        off += n
                    }
                    if (off == buf.size) buf else buf.copyOf(off)
                }
            }.getOrDefault(byteArrayOf())
            if (bytes.contains(0.toByte())) continue // 二进制文件跳过内容搜索
            val text = runCatching { f.readText(Charsets.UTF_8) }.getOrNull() ?: continue
            text.lineSequence().forEachIndexed { idx, line ->
                if (out.size >= limit) { truncated = true; return@forEachIndexed }
                val hit = if (lineRegex != null) lineRegex.containsMatchIn(line)
                    else line.contains(query, ignoreCase = true)
                if (hit) out.add("${relOf(base, f)}:${idx + 1}: ${line.trim().take(160)}")
            }
        }
        val body = if (out.isEmpty()) "(未找到匹配项)" else out.joinToString("\n") + if (truncated) "\n…（达到 $limit 条上限，已截断）" else ""
        return WriteResult(true, "找到 ${out.size}${if (truncated) "+" else ""} 处匹配", body)
    }

    fun fileInfo(root: File, rawPath: String): WriteResult {
        val base = root.canonicalFile
        val f = resolveInside(base, rawPath)
            ?: return WriteResult(false, "路径越界", "path not allowed: $rawPath")
        if (!f.exists()) return WriteResult(true, "不存在：$rawPath", "exists=false path=${relOf(base, f)}")
        val sb = StringBuilder()
        sb.appendLine("path=${relOf(base, f)}")
        sb.appendLine("exists=true")
        sb.appendLine("type=${if (f.isDirectory) "directory" else "file"}")
        sb.appendLine("size_bytes=${f.length()}")
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(f.lastModified()))
        sb.appendLine("modified=$time")
        if (f.isDirectory) {
            val kids = f.listFiles() ?: emptyArray()
            sb.appendLine("children=${kids.size} (dirs=${kids.count { it.isDirectory }}, files=${kids.count { it.isFile }})")
        } else {
            val sha = sha256Of(f)
            sb.appendLine("sha256=${sha?.take(16) ?: "?"}")
            val dim = readImageDimensions(f)
            if (dim != null) sb.appendLine("image_dimensions=${dim.first}x${dim.second}")
            if (f.length() < 5L * 1024 * 1024) {
                runCatching {
                    val txt = f.readText(Charsets.UTF_8)
                    if (!txt.take(4000).contains('\u0000')) sb.appendLine("line_count=${txt.count { it == '\n' } + 1}")
                }
            }
        }
        return WriteResult(true, "${f.name}（${if (f.isDirectory) "目录" else formatBytes(f.length())}）", sb.toString())
    }

    /** 纯 JVM 读取 PNG / JPEG 宽高（不依赖 BitmapFactory），用于 AI 了解素材真实尺寸。 */
    internal fun readImageDimensions(file: File): Pair<Int, Int>? {
        return try {
            file.inputStream().use { ins ->
                val head = ByteArray(32)
                val n = ins.read(head)
                if (n >= 24 && head[0] == 0x89.toByte() && head[1] == 'P'.code.toByte() && head[2] == 'N'.code.toByte()) {
                    val w = ((head[16].toInt() and 0xFF) shl 24) or ((head[17].toInt() and 0xFF) shl 16) or ((head[18].toInt() and 0xFF) shl 8) or (head[19].toInt() and 0xFF)
                    val h = ((head[20].toInt() and 0xFF) shl 24) or ((head[21].toInt() and 0xFF) shl 16) or ((head[22].toInt() and 0xFF) shl 8) or (head[23].toInt() and 0xFF)
                    return if (w > 0 && h > 0) w to h else null
                }
                if (n >= 2 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte()) {
                    // JPEG：逐段扫描 marker 找 SOF0..SOF15（跳过 DHT/DAC/RSTn）
                    while (true) {
                        var b = ins.read()
                        while (b != -1 && b != 0xFF) b = ins.read()
                        var marker = ins.read()
                        while (marker == 0xFF) marker = ins.read()
                        if (b == -1 || marker == -1 || marker == 0xD9 || marker == 0xDA) break
                        if (marker == 0xD8 || (marker in 0xD0..0xD7)) continue
                        val hi = ins.read(); val lo = ins.read()
                        if (hi < 0 || lo < 0) break
                        val segLen = (hi shl 8) or lo
                        if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                            val buf = ByteArray(5)
                            var read = 0
                            while (read < 5) { val r = ins.read(buf, read, 5 - read); if (r < 0) break; read += r }
                            if (read < 5) return null
                            val h = ((buf[1].toInt() and 0xFF) shl 8) or (buf[2].toInt() and 0xFF)
                            val w = ((buf[3].toInt() and 0xFF) shl 8) or (buf[4].toInt() and 0xFF)
                            return if (w > 0 && h > 0) w to h else null
                        } else {
                            var skip: Long = (segLen - 2).toLong()
                            while (skip > 0) { val s = ins.skip(skip); if (s <= 0) break; skip -= s }
                        }
                    }
                }
                null
            }
        } catch (_: Exception) { null }
    }

    private fun formatBytes(size: Long): String = when {
        size >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", size / (1024.0 * 1024.0))
        size >= 1024 -> String.format(Locale.US, "%.1f KB", size / 1024.0)
        else -> "$size B"
    }
}
