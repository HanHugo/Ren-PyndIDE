package com.renpy.mobile.core.extension

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtSystemTest {
    private fun tempDir(name: String): File = Files.createTempDirectory("rpy-ext-$name").toFile()

    private fun makeZip(dir: File, entries: Map<String, ByteArray>): File {
        val zf = File(dir, "pkg_${System.nanoTime()}.zip")
        ZipOutputStream(zf.outputStream()).use { out ->
            for ((k, v) in entries) {
                out.putNextEntry(ZipEntry(k))
                out.write(v)
                out.closeEntry()
            }
        }
        return zf
    }

    private fun str(s: String) = s.toByteArray(Charsets.UTF_8)

    @Test
    fun jsonLiteRoundTripsChineseEscapesAndTypes() {
        val raw = "{\"id\":\"com.ext.a\",\"name\":\"中文\\\"标题\\\"\",\"n\":42,\"ok\":true,\"arr\":[\"x\",\"y\",null]}"
        val obj = JsonLite.parseObject(raw)
        assertEquals("中文\"标题\"", obj["name"])
        val re = JsonLite.parseObject(JsonLite.stringify(obj))
        assertEquals(obj["id"], re["id"])
        assertEquals("中文\"标题\"", re["name"])
        assertEquals(42L, re["n"])
        assertEquals(3, (re["arr"] as List<*>).size)
    }

    @Test(expected = SecurityException::class)
    fun zipSlipEntryRejectedBeforeInstall() {
        val zdir = tempDir("zip")
        val zip = makeZip(zdir, mapOf("../evil.rpy" to str("label evil:\n")))
        ExtPackageReader.readZipEntries(zip)
    }

    @Test
    fun nestedGithubZipWithGameFolderMapsCleanly() {
        val zdir = tempDir("nested")
        val manifest = "{\"id\":\"community.dframe\",\"name\":\"对话外框\",\"version\":\"1.2.0\"}"
        val zip = makeZip(zdir, mapOf(
            "repo-main/README.md" to str("# doc"),
            "repo-main/renpy-ext.json" to str(manifest),
            "repo-main/game/screens/frame.rpy" to str("screen custom_frame():\n    frame:\n        background Solid(\"#000\")\n"),
            "repo-main/game/images/frame.png" to byteArrayOf(1, 2, 3, 4),
        ))
        val pkg = ExtPackageReader.parseZip(zip)
        assertTrue(pkg.hasExplicitManifest)
        assertEquals("community.dframe", pkg.manifest.id)
        assertEquals(listOf("images/frame.png", "screens/frame.rpy"), pkg.gameFiles.map { it.targetRelPath }.sorted())
    }

    @Test
    fun looseRpyWithoutGameDirGoesToIsolatedExtensionSubdir() {
        val zdir = tempDir("loose")
        val zip = makeZip(zdir, mapOf("extra_menu.rpy" to str("screen extra_menu():\n    text \"Hi\"\n")))
        val pkg = ExtPackageReader.parseZip(zip)
        assertEquals(1, pkg.gameFiles.size)
        assertTrue(pkg.gameFiles.first().targetRelPath.startsWith("extensions/"))
    }

    @Test
    fun gbkSingleRpyIsTranscodedToUtf8OnInstall() {
        val sdir = tempDir("gbk").apply { File(this, "game").mkdirs() }
        val src = File(sdir, "cn_script.rpy")
        src.writeBytes("label cn_intro:\n    \"测试中文剧情\"\n".toByteArray(charset("GBK")))
        val pkg = ExtPackageReader.parseSingleRpy(src)
        assertTrue(pkg.gameFiles.first().transcodedToUtf8)
        val store = ExtStore(sdir)
        store.install(pkg, ExtLinter.analyze(pkg, sdir, emptySet()))
        val written = File(sdir, "game/extensions/${pkg.manifest.id}/cn_script.rpy")
        val text = String(written.readBytes(), Charsets.UTF_8)
        assertTrue(text.contains("测试中文剧情"))
    }

    @Test
    fun desktopBinaryBlocksByDefaultAndCanInstallScriptsOnly() {
        val sdir = tempDir("bin").apply { File(this, "game").mkdirs() }
        val zdir = tempDir("binz")
        val zip = makeZip(zdir, mapOf(
            "myext/game/native.py" to str("# pure python fallback\n"),
            "myext/game/win_only.pyd" to byteArrayOf(77, 90, 1),
        ))
        val pkg = ExtPackageReader.parseZip(zip)
        assertEquals(1, pkg.binaryPaths.size)
        val report = ExtLinter.analyze(pkg, sdir, emptySet())
        assertFalse(report.isInstallableByDefault)
        val store = ExtStore(sdir)
        try {
            store.install(pkg, report)
            throw AssertionError("默认不应放行含二进制扩展")
        } catch (_: IllegalStateException) {
        }
        store.install(pkg, report, allowPureScriptsOnly = true)
        assertTrue(File(sdir, "game/native.py").isFile)
        assertFalse(File(sdir, "game/win_only.pyd").exists())
    }

    @Test
    fun duplicateLabelBlocksButSameFileOverwriteDoesNotFalseConflict() {
        val sdir = tempDir("conflict")
        File(sdir, "game").mkdirs()
        File(sdir, "game/script.rpy").writeText("label start:\n    return\n")
        val zdir = tempDir("conflictz")

        // 1) 在不同文件里再定义 label start → 真冲突
        val zipA = makeZip(zdir, mapOf("game/other.rpy" to str("label start:\n    return\n")))
        val pkgA = ExtPackageReader.parseZip(zipA)
        val rA = ExtLinter.analyze(pkgA, sdir, emptySet())
        assertTrue(rA.conflicts.isNotEmpty())

        // 2) 同路径覆盖 game/script.rpy → 旧 label 被替换，不算同名冲突，卸载恢复原文件
        val newScript = str("label start:\n    \"新剧情\"\n    return\n")
        val zipB = makeZip(zdir, mapOf("game/script.rpy" to newScript))
        val pkgB = ExtPackageReader.parseZip(zipB)
        val rB = ExtLinter.analyze(pkgB, sdir, emptySet())
        assertTrue(rB.conflicts.isEmpty())
        assertEquals(1, rB.overwriteExisting.size)

        val store = ExtStore(sdir)
        store.install(pkgB, rB)
        assertTrue(File(sdir, "game/script.rpy").readText().contains("新剧情"))
        assertTrue(store.uninstall(pkgB.manifest.id, forceRemoveModified = false).isEmpty())
        assertFalse(store.isInstalled(pkgB.manifest.id))
        assertEquals("label start:\n    return\n", File(sdir, "game/script.rpy").readText())
    }

    @Test
    fun overwriteBackupRestoredAndModifiedFileGuardWorks() {
        val sdir = tempDir("restore")
        File(sdir, "game").mkdirs()
        val orig = str("define ext_flag = 1\n")
        File(sdir, "game/defs.rpy").writeBytes(orig)
        File(sdir, "game/user_untouched.rpy").writeText("define user_val = 99\n")

        val zdir = tempDir("restorez")
        val zip = makeZip(zdir, mapOf(
            "renpy-ext.json" to str("{\"id\":\"com.ext.demo\",\"name\":\"测试扩展\",\"version\":\"1.0\"}"),
            "game/defs.rpy" to str("define ext_flag = 2\n"),
            "game/new_file.rpy" to str("define ext_new = 3\n"),
        ))
        val pkg = ExtPackageReader.parseZip(zip)
        val store = ExtStore(sdir)
        store.install(pkg, ExtLinter.analyze(pkg, sdir, emptySet()))
        assertTrue(String(File(sdir, "game/defs.rpy").readBytes()).contains("2"))

        // 用户改了扩展安装的另一个文件 → 非强制卸载必须返回提醒且不删任何文件
        File(sdir, "game/new_file.rpy").writeText("define ext_new = 555\n")
        val warnList = store.uninstall("com.ext.demo", forceRemoveModified = false)
        assertEquals(listOf("new_file.rpy"), warnList)
        assertTrue(store.isInstalled("com.ext.demo"))
        assertTrue(File(sdir, "game/new_file.rpy").exists())

        // 用户确认强制卸载 → 扩展文件清理、原 defs.rpy 精确恢复、用户无关文件绝不动
        val warn2 = store.uninstall("com.ext.demo", forceRemoveModified = true)
        assertTrue(warn2.isEmpty())
        assertFalse(store.isInstalled("com.ext.demo"))
        assertTrue(File(sdir, "game/defs.rpy").readBytes().contentEquals(orig))
        assertFalse(File(sdir, "game/new_file.rpy").exists())
        assertEquals("define user_val = 99\n", File(sdir, "game/user_untouched.rpy").readText())
    }

    @Test
    fun disableMovesOutOfGameAndEnableRestoresEvenFromDisabledState() {
        val sdir = tempDir("toggle")
        File(sdir, "game").mkdirs()
        val zdir = tempDir("togglez")
        val zip = makeZip(zdir, mapOf(
            "renpy-ext.json" to str("{\"id\":\"com.ext.toggle\",\"name\":\"开关\",\"version\":\"1.0\"}"),
            "game/my_ext_screen.rpy" to str("screen my_ext_screen():\n    text \"x\"\n"),
        ))
        val pkg = ExtPackageReader.parseZip(zip)
        val store = ExtStore(sdir)
        store.install(pkg, ExtLinter.analyze(pkg, sdir, emptySet()))
        val inGame = File(sdir, "game/my_ext_screen.rpy")
        assertTrue(inGame.exists())

        store.setEnabled("com.ext.toggle", false)
        assertFalse(inGame.exists())
        assertFalse(File(sdir, "game").walkTopDown().any { it.isFile && it.name == "my_ext_screen.rpy" })

        store.setEnabled("com.ext.toggle", true)
        assertTrue(inGame.exists())

        // 停用状态下卸载也应彻底清理
        store.setEnabled("com.ext.toggle", false)
        assertTrue(store.uninstall("com.ext.toggle", true).isEmpty())
        assertFalse(store.isInstalled("com.ext.toggle"))
    }

    @Test
    fun missingRuntimeBlocksAndRiskyCallOnlyWarns() {
        val sdir = tempDir("rt").apply { File(this, "game").mkdirs() }
        val zdir = tempDir("rtz")
        val zip = makeZip(zdir, mapOf(
            "renpy-ext.json" to str("{\"id\":\"com.ext.rt\",\"name\":\"R\",\"version\":\"1\",\"requiresRuntime\":[\"cubism-sdk\"]}"),
            "game/a.rpy" to str("init python:\n    os.system(\"echo hi\")\n"),
        ))
        val pkg = ExtPackageReader.parseZip(zip)
        val report = ExtLinter.analyze(pkg, sdir, runtimeInstalledIds = emptySet())
        assertEquals(listOf("cubism-sdk"), report.runtimeMissing)
        assertTrue(report.findings.any { it.code == "risky_call" && it.severity == ExtSeverity.WARN })
    }

    @Test
    fun chineseSingleScriptNamesGetDeterministicNonCollidingIds() {
        val a = com.renpy.mobile.core.extension.ExtManifest.infer("好感度系统.rpy")
        val b = com.renpy.mobile.core.extension.ExtManifest.infer("立绘增强.rpy")
        val a2 = com.renpy.mobile.core.extension.ExtManifest.infer("好感度系统.rpy")
        assertEquals(a.id, a2.id)
        org.junit.Assert.assertTrue(a.id != b.id)
        org.junit.Assert.assertTrue(a.id.matches(Regex("[A-Za-z0-9_.-]{2,80}")))
        assertEquals("好感度系统", a.name)
    }
}
