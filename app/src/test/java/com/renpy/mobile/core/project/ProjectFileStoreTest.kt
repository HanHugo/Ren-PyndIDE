package com.renpy.mobile.core.project

import com.renpy.mobile.core.kernel.DiagnosticBus
import com.renpy.mobile.core.kernel.PathBoundaryException
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Test

class ProjectFileStoreTest {

    private fun tempRoot(): File = Files.createTempDirectory("pfs-test-").toFile()

    @Test
    fun atomicWriteAndOptimisticConflictPreventsClobber() {
        val root = tempRoot()
        try {
            val store = ProjectFileStore(root)
            val f = File(root, "game/script.rpy")
            val w1 = store.writeUtf8(f, "label start:\n    \"你好\"")
            assertTrue(w1 is WriteOutcome.Written)
            val hashAtOpen = (w1 as WriteOutcome.Written).newHash
            val readBack = store.read(f)
            assertEquals("label start:\n    \"你好\"", readBack.text)
            assertEquals("utf-8", readBack.sourceEncoding)

            // 模拟外部（终端/其他进程）改了磁盘
            f.writeText("外部修改内容")
            val w2 = store.writeUtf8(f, "旧缓存内容", expectedHash = hashAtOpen)
            assertTrue("外部改盘冲突必须返回 Conflict 而不是覆盖", w2 is WriteOutcome.Conflict)
            assertEquals("外部修改内容", f.readText())

            // 用户确认用编辑器内容覆盖后（不带旧 hash）成功原子写入
            val w3 = store.writeUtf8(f, "用户确认后的内容", expectedHash = (w2 as WriteOutcome.Conflict).currentDiskHash)
            assertTrue(w3 is WriteOutcome.Written)
            assertEquals("用户确认后的内容", store.read(f).text)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun gbkAndBomFilesDecodedCleanlyAndRewrittenAsUtf8() {
        val root = tempRoot()
        try {
            val gbk = File(root, "game/chinese.rpy")
            gbk.parentFile!!.mkdirs()
            gbk.writeBytes("label 开场:\n    e \"欢迎来到复仇世界\"\n".toByteArray(Charset.forName("GBK")))
            val store = ProjectFileStore(root)
            val decoded = store.read(gbk)
            assertEquals("gb18030", decoded.sourceEncoding)
            assertTrue(decoded.text.contains("复仇世界"))

            // 写回自动转为标准 UTF-8 无 BOM
            val out = store.writeUtf8(gbk, decoded.text)
            assertTrue(out is WriteOutcome.Written)
            val bytes = gbk.readBytes()
            assertFalse("写回不得残留 UTF-8 BOM", bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte())
            assertEquals("utf-8", store.read(gbk).sourceEncoding)

            val bomBytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "hello".toByteArray(Charsets.UTF_8)
            val bomFile = File(root, "game/bom.rpy").apply { writeBytes(bomBytes) }
            val bomDec = store.read(bomFile)
            assertTrue(bomDec.hadBom)
            assertEquals("hello", bomDec.text)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun pathTraversalRejected() {
        val root = tempRoot()
        val parentSecret = File(root.parentFile, "secret-outside-${System.nanoTime()}.txt")
        try {
            parentSecret.writeText("top secret")
            val store = ProjectFileStore(root)
            assertThrows(PathBoundaryException::class.java) { store.read(parentSecret) }
            val out = store.writeUtf8(parentSecret, "overwrite")
            assertTrue(out is WriteOutcome.Rejected)
            assertEquals("top secret", parentSecret.readText())
        } finally {
            root.deleteRecursively()
            parentSecret.delete()
        }
    }

    @Test
    fun diagnosticBusRedactsSecretsAndExportsZip() {
        val root = tempRoot()
        try {
            val diag = DiagnosticBus(capacity = 5)
            diag.info("Test", "配置 storePassword=mySecretPass123 token=abcdef1234567890 ghp_ABCDEFGHIJKLMNOPQRSTUVWXYZ123456 sk-ABCDEFGHIJKLMNOP123456")
            for (i in 1..10) diag.info("Test", "filler $i")
            assertEquals("环形缓冲容量截断生效", 5, diag.entries().size)

            diag.info("Test", "关键凭据 storePassword=mySecretPass123 ghp_ABCDEFGHIJKLMNOPQRSTUVWXYZ123456 sk-ABCDEFGHIJKLMNOP123456")
            val lastMsg = diag.entries().last().message
            assertFalse(lastMsg.contains("mySecretPass123"))
            assertFalse(lastMsg.contains("ghp_ABC"))
            assertFalse(lastMsg.contains("sk-ABC"))

            val zip = diag.exportZip(File(root, "diag"), mapOf("build.log" to "password=superSecretValue456"))
            assertTrue(zip.isFile && zip.length() > 0)
            ZipFile(zip).use { zf ->
                val logText = zf.getInputStream(zf.getEntry("diagnostics.log")).bufferedReader().use { it.readText() }
                val extraText = zf.getInputStream(zf.getEntry("extra/build.log")).bufferedReader().use { it.readText() }
                assertFalse(logText.contains("mySecretPass123"))
                assertFalse(extraText.contains("superSecretValue456"))
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
