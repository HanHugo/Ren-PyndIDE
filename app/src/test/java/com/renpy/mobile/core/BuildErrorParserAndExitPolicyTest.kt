package com.renpy.mobile.core

import com.renpy.mobile.core.diagnostic.BuildErrorParser
import com.renpy.mobile.core.diagnostic.CompileExitPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildErrorParserAndExitPolicyTest {

    @Test
    fun gradleWhatWentWrongAndAaptMissingIconResourcesAreExtracted() {
        val log = buildString {
            appendLine("> Task :app:processReleaseResources FAILED")
            appendLine("FAILURE: Build failed with an exception.")
            appendLine()
            appendLine("* What went wrong:")
            appendLine("Execution failed for task ':app:processReleaseResources'.")
            appendLine("> A failure occurred while executing com.android.build.gradle.internal.res.LinkApplicationAndroidResourcesTask\$TaskAction")
            appendLine("   > Android resource linking failed")
            appendLine("     aapt2 E: error: resource mipmap/icon_background (aka com.demo.app:mipmap/icon_background) not found.")
            appendLine("     aapt2 E: error: resource mipmap/icon_foreground (aka com.demo.app:mipmap/icon_foreground) not found.")
            appendLine("     error: failed linking references.")
            appendLine()
            appendLine("* Try:")
            appendLine("> Run with --stacktrace option to get the stack trace.")
            repeat(200) { appendLine("at com.android.build.gradle.internal.X.run(X.kt:$it)") }
            appendLine("BUILD FAILED in 1m 23s")
        }
        val errs = BuildErrorParser.extractBuildErrors(log)
        assertTrue("应提取 What went wrong 与缺失资源行: $errs", errs.any { it.contains("What went wrong:") })
        assertTrue(errs.any { it.contains("resource mipmap/icon_background") })
        assertTrue(errs.any { it.contains("resource mipmap/icon_foreground") })
        assertFalse("不得把后段堆栈帧当错误提取", errs.any { it.startsWith("at com.android") })
    }

    @Test
    fun summaryMarkersRoundTripThroughUiLogLines() {
        val errors = listOf("FAILURE: Build failed with an exception.", "resource mipmap/icon not found")
        val logLines = listOf("前置普通日志", BuildErrorParser.formatSummaryBlock(errors), "后续日志尾部堆栈")
        assertEquals(errors, BuildErrorParser.fromLogLines(logLines))
    }

    @Test
    fun copyLogNeverServesStaleDiskLogFromPreviousRun() {
        val oldDisk = "[build] runTag=OLD123 builder=0.6.0.6\norg.renpy.myfirstgame1: error: resource mipmap/icon_background not found\nrun_build.py line 264"
        val currentUi = "检查并编译最新脚本…\n编译失败，已中止打包\n旧 icon_background 是假象"
        val picked = BuildErrorParser.selectBuildLogForCopy(currentUi, oldDisk)
        assertEquals(currentUi, picked)
        assertFalse("绝不能混入上一次旧 build.log 的图标报错", picked.contains("line 264"))

        // 同一次运行：UI 与磁盘 runTag 一致时采用磁盘全量日志
        val matchedDisk = oldDisk.replace("runTag=OLD123", "runTag=NEW999")
        val matchedUi = "[build] runTag=NEW999 builder=0.6.0.8\n其他 UI 日志"
        assertEquals(matchedDisk, BuildErrorParser.selectBuildLogForCopy(matchedUi, matchedDisk))

        // UI 完全为空时兜底返回磁盘内容
        assertEquals(oldDisk, BuildErrorParser.selectBuildLogForCopy("", oldDisk))
    }

    @Test
    fun realtimeForwardIncludesAaptResourceErrorsAndSkipsRoutineTasks() {
        assertTrue(BuildErrorParser.isBuildErrorLine("org.renpy.myfirstgame1.app-main-27:/mipmap-anydpi-v26/icon.xml:3: error: resource mipmap/icon_background (aka org.renpy.myfirstgame1:mipmap/icon_background) not found."))
        assertTrue(BuildErrorParser.isBuildErrorLine("> Task :app:processReleaseResources FAILED"))
        assertTrue(BuildErrorParser.isBuildErrorLine("FAILURE: Build failed with an exception."))
        assertTrue(BuildErrorParser.isBuildErrorLine("Execution failed for task ':app:processReleaseResources'."))
        assertFalse(BuildErrorParser.isBuildErrorLine("> Task :app:preBuild UP-TO-DATE"))
        assertFalse(BuildErrorParser.isBuildErrorLine("41 actionable tasks: 41 executed"))
    }

    @Test
    fun failureSummaryContainsExitCodeAndRealErrors() {
        val msg = BuildErrorParser.summarizeBuildFailure(1, noApk = true, errors = listOf("aapt: error: resource mipmap/icon_background not found"))
        assertTrue(msg.contains("退出码 1"))
        assertTrue(msg.contains("icon_background"))
        assertFalse(msg.contains("请查看 build.log"))
    }

    @Test
    fun compileExitDoesNotFakeSuccessOnPartialRpycOutput() {
        // 旧 bug 场景：编译报错 sys.exit(1)，但退出前写了部分 rpyc。现在进程死了 status 仍 RUNNING，exitCode=1 → 绝不判 COMPILE_DONE。
        val st1 = CompileExitPolicy.statusAfterProcessExit("RUNNING", "RUNNING", 1)
        assertFalse(CompileExitPolicy.isCompileDone(st1))
        assertTrue(st1.contains("退出码 1"))

        // 即便进程退出码 0 但 Python 包装层未确认完成，也 fail-closed 判未完成
        val st0 = CompileExitPolicy.statusAfterProcessExit("RUNNING", "RUNNING", 0)
        assertFalse(CompileExitPolicy.isCompileDone(st0))

        // Python 包装层已写入真实 SystemExit(1) → 保留 COMPILE_EXIT，不判成功
        val stExit1 = CompileExitPolicy.statusAfterProcessExit("COMPILE_EXIT rc=1", "RUNNING", 1)
        assertFalse(CompileExitPolicy.isCompileDone(stExit1))

        // Python 包装层已写入真实 SystemExit(0) → COMPILE_DONE rc=0，判成功
        val stExit0 = CompileExitPolicy.statusAfterProcessExit("COMPILE_DONE rc=0", "RUNNING", 0)
        assertTrue(CompileExitPolicy.isCompileDone(stExit0))
    }
}
