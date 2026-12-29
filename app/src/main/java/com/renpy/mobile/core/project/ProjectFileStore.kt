package com.renpy.mobile.core.project

import com.renpy.mobile.core.kernel.PathGuard
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

data class DecodedText(
    val text: String,
    val sourceEncoding: String,
    val hadBom: Boolean,
)

sealed class WriteOutcome {
    data class Written(val newHash: String, val bytes: Int) : WriteOutcome()
    data class Conflict(val currentDiskHash: String?) : WriteOutcome()
    data class Rejected(val reason: String) : WriteOutcome()
}

/**
 * 项目文件原子读写与编码归一（纯 JVM 实现，Android 与单元测试共用）。
 * - 所有写盘必须过 canonical 根目录检查；
 * - 读时严格识别 UTF-8 / UTF-8 BOM / UTF-16 BOM / GB18030（国内汉化 .rpy 常见编码）；
 * - 写盘使用「同目录临时文件 + fsync + ATOMIC_MOVE」，杜绝半截文件；
 * - 支持 expectedHash 乐观并发锁：编辑器打开后若磁盘被 AI/终端改过，返回 Conflict 而不是盲拼覆盖。
 */
class ProjectFileStore(private val projectRoot: File) {

    init {
        if (!projectRoot.exists()) projectRoot.mkdirs()
        require(projectRoot.isDirectory) { "项目根不是目录：$projectRoot" }
    }

    private val rootCanonical: File = projectRoot.canonicalFile

    fun relativePath(file: File): String =
        rootCanonical.toPath().relativize(file.canonicalFile.toPath()).toString().replace('\\', '/')

    fun fileOf(relativePath: String): File =
        PathGuard.requireInside(File(rootCanonical, PathGuard.safeRelativePath(relativePath)), listOf(rootCanonical))

    fun read(file: File): DecodedText {
        val target = PathGuard.requireInside(file, listOf(rootCanonical))
        require(target.isFile) { "文件不存在：${target.path}" }
        return decode(target.readBytes())
    }

    fun hashOf(file: File): String? {
        val target = PathGuard.requireInside(file, listOf(rootCanonical))
        return if (target.isFile) sha256Hex(target.readBytes()) else null
    }

    /**
     * 精确行切片：按原始换行符（\n 或 \r\n 或 \r）切分，保留原始行尾，不额外注入 '\n'。
     * 保证 slice(from, n) + slice(from+n, m) == 原解码文本对应子串，分块拼接零失真。
     * @param fromLine 1-based 起始行；小于 1 时按 1 处理
     * @param maxLines 最大返回行数
     */
    fun readSlice(file: File, fromLine: Int, maxLines: Int): TextSlice {
        val target = PathGuard.requireInside(file, listOf(rootCanonical))
        require(target.isFile) { "文件不存在：${target.path}" }
        val bytes = target.readBytes()
        val decoded = decode(bytes)
        val slice = sliceLines(decoded.text, fromLine, maxLines)
        return slice.copy(sourceHash = sha256Hex(bytes), sourceEncoding = decoded.sourceEncoding)
    }

    /**
     * 原子写入 UTF-8（无 BOM）。expectedHash 非空时，若磁盘当前哈希与打开时不一致则返回 Conflict 拒绝覆盖。
     */
    @Synchronized
    fun writeUtf8(file: File, text: String, expectedHash: String? = null): WriteOutcome =
        atomicWriteUtf8Internal(file, text, expectedHash, rootCanonical)

    companion object {
        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }

        fun decode(bytes: ByteArray): DecodedText {
            if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
                return DecodedText(decodeStrict(bytes, 3, bytes.size - 3, "UTF-8", false), "utf-8", true)
            }
            if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
                return DecodedText(decodeStrict(bytes, 2, bytes.size - 2, "UTF-16LE", true), "utf-16le", true)
            }
            if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
                return DecodedText(decodeStrict(bytes, 2, bytes.size - 2, "UTF-16BE", true), "utf-16be", true)
            }
            try {
                return DecodedText(decodeStrict(bytes, 0, bytes.size, "UTF-8", true), "utf-8", false)
            } catch (_: CharacterCodingException) {
                // 非严格 UTF-8：尝试 GB18030（兼容 GBK 中文剧本/注释文件）
            }
            return try {
                DecodedText(decodeStrict(bytes, 0, bytes.size, "GB18030", true), "gb18030", false)
            } catch (_: CharacterCodingException) {
                DecodedText(String(bytes, Charsets.UTF_8), "utf-8-lossy", false)
            }
        }

        private fun decodeStrict(bytes: ByteArray, offset: Int, length: Int, charset: String, report: Boolean): String {
            val decoder = java.nio.charset.Charset.forName(charset).newDecoder().apply {
                onMalformedInput(if (report) CodingErrorAction.REPORT else CodingErrorAction.REPLACE)
                onUnmappableCharacter(if (report) CodingErrorAction.REPORT else CodingErrorAction.REPLACE)
            }
            return decoder.decode(ByteBuffer.wrap(bytes, offset, length)).toString()
        }

        /**
         * 纯内存精确行切片（与 [readSlice] 完全一致的行边界语义）：
         * 最后一行若带换行符则该换行符属于本行；文件以换行符结尾时不存在多余的「空第 N+1 行」。
         * 满足 slice(1, n).text + slice(n + 1, max).text == text，分块保存绝不拼错行或丢字符。
         */
        fun sliceLines(text: String, fromLine: Int, maxLines: Int): TextSlice {
            val startLine = fromLine.coerceAtLeast(1)
            val countLimit = maxLines.coerceAtLeast(0)
            var lineNo = 0
            var total = 0
            var pos = 0
            val out = StringBuilder()
            var kept = 0
            val len = text.length
            while (pos < len) {
                var endContent = pos
                while (endContent < len && text[endContent] != '\n' && text[endContent] != '\r') endContent++
                var nextPos = endContent
                if (nextPos < len) {
                    if (text[nextPos] == '\r' && nextPos + 1 < len && text[nextPos + 1] == '\n') nextPos += 2
                    else nextPos += 1
                }
                lineNo++
                total++
                if (lineNo >= startLine && kept < countLimit) {
                    out.append(text, pos, nextPos)
                    kept++
                }
                pos = nextPos
            }
            return TextSlice(
                text = out.toString(),
                totalLines = total,
                fromLine = startLine,
                lineCount = kept,
                sourceHash = "",
                sourceEncoding = "text",
            )
        }

        /** 无需已知项目根的直写场景（如 ProjectManager 内部工具）使用的原子 UTF-8 写。 */
        fun writeAtomicDirect(file: File, text: String): WriteOutcome =
            atomicWriteUtf8Internal(file, text, expectedHash = null, enforceRoot = null)

        private fun atomicWriteUtf8Internal(
            file: File,
            text: String,
            expectedHash: String?,
            enforceRoot: File?,
        ): WriteOutcome {
            val target = try {
                if (enforceRoot != null) PathGuard.requireInside(file, listOf(enforceRoot)) else file.canonicalFile
            } catch (e: Exception) {
                return WriteOutcome.Rejected(e.message ?: "路径越界")
            }
            if (expectedHash != null) {
                val current = if (target.isFile) sha256Hex(target.readBytes()) else null
                if (current != expectedHash) return WriteOutcome.Conflict(current)
            }
            val bytes = text.toByteArray(Charsets.UTF_8)
            target.parentFile?.let { if (!it.exists()) it.mkdirs() }
            val tmp = try {
                Files.createTempFile(target.parentFile.toPath(), ".renpy-save-", ".tmp").toFile()
            } catch (e: Exception) {
                return WriteOutcome.Rejected("无法创建临时写入文件：${e.message}")
            }
            return try {
                FileOutputStream(tmp).use { out ->
                    out.write(bytes)
                    out.fd.sync()
                }
                try {
                    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                WriteOutcome.Written(sha256Hex(bytes), bytes.size)
            } catch (e: Exception) {
                WriteOutcome.Rejected("原子写入失败：${e.message ?: e.javaClass.simpleName}")
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        }
    }
}

data class TextSlice(
    val text: String,
    val totalLines: Int,
    val fromLine: Int,
    val lineCount: Int,
    val sourceHash: String,
    val sourceEncoding: String,
)
