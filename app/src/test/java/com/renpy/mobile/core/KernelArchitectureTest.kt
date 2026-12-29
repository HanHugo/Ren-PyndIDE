package com.renpy.mobile.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 微内核架构红线测试：core/ 下的内核原语绝不能反向依赖 Android 系统、Compose UI、
 * 外层业务 ProjectManager、引擎桥或 AI 模块。保证内核可独立单测、未来可独立拆模块。
 */
class KernelArchitectureTest {
    @Test
    fun coreClassesDoNotDependOnAndroidOrBusinessLayers() {
        val classDirs = System.getProperty("java.class.path")
            .split(File.pathSeparator)
            .map { File(it) }
            .filter { it.isDirectory && File(it, "com/renpy/mobile/core").isDirectory }

        assertTrue("未在测试 classpath 找到编译后的 core 类目录", classDirs.isNotEmpty())
        val forbiddenDescriptors = listOf(
            "Landroid/",
            "androidx/",
            "Lcom/renpy/mobile/ui/",
            "com/renpy/mobile/ui/",
            "com/renpy/mobile/engine/",
            "com/renpy/mobile/ai/",
            "com/renpy/mobile/project/ProjectManager",
        )
        var checked = 0
        val violations = mutableListOf<String>()
        for (dir in classDirs) {
            val coreRoot = File(dir, "com/renpy/mobile/core")
            coreRoot.walkTopDown().filter { it.isFile && it.extension == "class" && !it.name.endsWith("Test.class") && !it.name.endsWith("TestKt.class") }.forEach { cls ->
                checked++
                val raw = String(cls.readBytes(), Charsets.ISO_8859_1)
                for (bad in forbiddenDescriptors) {
                    if (raw.contains(bad)) violations.add("${cls.name} -> $bad")
                }
            }
        }
        assertTrue("实际检查的内核类数量过少（$checked），疑似扫描失效", checked >= 15)
        assertTrue("发现内核层反向依赖业务/平台实现：\n" + violations.joinToString("\n"), violations.isEmpty())
    }
}
