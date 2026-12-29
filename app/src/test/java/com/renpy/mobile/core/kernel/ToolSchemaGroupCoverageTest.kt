package com.renpy.mobile.core.kernel

import com.renpy.mobile.core.extension.JsonLite
import java.io.File
import org.junit.Assert.*
import org.junit.Test

/**
 * 防止再次出现 schema 里有工具、GROUPS 却不收（孤儿遗漏）或 GROUPS 引用已删工具（幽灵工具）的问题。
 * 纯文本解析 Kotlin 声明，避免加载依赖 Android 的 ToolGroups/Strings。
 */
class ToolSchemaGroupCoverageTest {

    @Test
    fun everySchemaToolIsGroupedOrExplicitlyUnsupported() {
        val candidates = listOf(
            File("src/main"),
            File("app/src/main"),
        )
        val mainDir = candidates.firstOrNull { File(it, "assets/aimcp/tools_schema.json").isFile }
            ?: error("cannot locate src/main from ${File(".").absolutePath}")
        val arr = JsonLite.parse(File(mainDir, "assets/aimcp/tools_schema.json").readText()) as List<*>
        val schemaNames = mutableSetOf<String>()
        for (item in arr) {
            @Suppress("UNCHECKED_CAST")
            val obj = item as Map<String, Any?>
            @Suppress("UNCHECKED_CAST")
            val fn = (obj["function"] as? Map<String, Any?>) ?: obj
            schemaNames.add(fn["name"] as String)
        }

        val tgSrc = File(mainDir, "java/com/renpy/mobile/ai/ToolGroups.kt").readText()
        val grpBlock = Regex("val GROUPS: LinkedHashMap<String, List<String>> = linkedMapOf\\((.*?)\\n    \\)\\.mapValues", RegexOption.DOT_MATCHES_ALL)
            .find(tgSrc)!!.groupValues[1]
        val grouped = mutableSetOf<String>()
        Regex("listOf\\((.*?)\\)", RegexOption.DOT_MATCHES_ALL).findAll(grpBlock).forEach { m ->
            Regex("\"([A-Za-z0-9_]+)\"").findAll(m.groupValues[1]).forEach { grouped.add(it.groupValues[1]) }
        }
        val unsBlock = Regex("DEVICE_UNSUPPORTED: Set<String> = setOf\\((.*?)\\)", RegexOption.DOT_MATCHES_ALL)
            .find(tgSrc)!!.groupValues[1]
        val unsupported = Regex("\"([a-zA-Z0-9_]+)\"").findAll(unsBlock).map { it.groupValues[1] }.toSet()

        assertEquals("GROUPS 不允许包含 schema 中不存在的幽灵工具", emptySet<String>(), grouped - schemaNames)
        assertEquals("schema 中每个工具必须归属某组或显式列入设备黑名单", emptySet<String>(), schemaNames - grouped - unsupported)
        assertEquals("GROUP_CORE 引用应完整解析出 4 组工具列表", 4, Regex("listOf\\(").findAll(grpBlock).count())
    }
}
