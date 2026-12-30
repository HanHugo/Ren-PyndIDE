package com.renpy.mobile.core

import com.renpy.mobile.core.diagnostic.ApkIconPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ApkIconPlanTest {

    @Test
    fun planMatchesRaptIconMakerFifteenTargets() {
        assertEquals(15, ApkIconPlan.allSourceNames().distinct().size)
        assertEquals(15, ApkIconPlan.allResRelativePaths().distinct().size)
        for (dpi in listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")) {
            assertTrue(ApkIconPlan.allResRelativePaths().contains("mipmap-$dpi/icon_background.png"))
            assertTrue(ApkIconPlan.allResRelativePaths().contains("mipmap-$dpi/icon_foreground.png"))
            assertTrue(ApkIconPlan.allResRelativePaths().contains("mipmap-$dpi/icon.png"))
            assertTrue(ApkIconPlan.allSourceNames().contains("android-icon_background-$dpi.png"))
        }
    }

    @Test
    fun directCopyPopulatesAllTargetsAndDetectsLaterWipes() {
        val tmp = Files.createTempDirectory("apk-icon-plan").toFile()
        try {
            val dist = File(tmp, "dist").apply { mkdirs() }
            val project = File(tmp, "project").apply { mkdirs() }
            ApkIconPlan.allSourceNames().forEachIndexed { idx, name ->
                File(dist, name).writeBytes(ByteArray(32) { (idx % 251).toByte() })
            }
            assertTrue(ApkIconPlan.missingFromDistribution(dist).isEmpty())

            // 模拟 RAPT copy_project 之后才直写工程目录
            ApkIconPlan.copyIntoProjectRes(dist, project)
            assertTrue(ApkIconPlan.missingFromProject(project).isEmpty())

            // 模拟缺失回归场景：删掉 mdpi icon_background.png 必须被自检捕获
            File(project, "app/src/main/res/mipmap-mdpi/icon_background.png").delete()
            assertEquals(listOf("mipmap-mdpi/icon_background.png"), ApkIconPlan.missingFromProject(project))

            // 0 字节目标文件同样视为缺失
            File(project, "app/src/main/res/mipmap-hdpi/icon_foreground.png").writeBytes(ByteArray(0))
            assertEquals(2, ApkIconPlan.missingFromProject(project).size)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun missingDistSourceFailsFastBeforeGradle() {
        val tmp = Files.createTempDirectory("apk-icon-missing").toFile()
        try {
            val dist = File(tmp, "dist").apply { mkdirs() }
            val project = File(tmp, "project").apply { mkdirs() }
            ApkIconPlan.allSourceNames().dropLast(1).forEach { name ->
                File(dist, name).writeBytes(byteArrayOf(1, 2, 3))
            }
            try {
                ApkIconPlan.copyIntoProjectRes(dist, project)
                fail("缺少源图标时必须抛异常，不能带病进入 Gradle")
            } catch (e: IllegalStateException) {
                assertTrue(e.message.orEmpty().contains(ApkIconPlan.allSourceNames().last()))
            }
        } finally {
            tmp.deleteRecursively()
        }
    }
}
