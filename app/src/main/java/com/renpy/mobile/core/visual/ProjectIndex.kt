package com.renpy.mobile.core.visual

import com.renpy.mobile.core.extension.ExtLinter
import com.renpy.mobile.core.project.ProjectFileStore
import java.io.File

/**
 * 全项目符号索引（纯 JVM）：供节点图补全、跳转校验、舞台资产选择共用。
 * 符号提取复用 [ExtLinter.extractSymbols]，另补 Character 定义与图片/音频资产清单。
 */
data class ProjectSymbol(val kind: String, val name: String, val file: String, val line: Int)

data class ProjectIndexData(
    val labels: List<ProjectSymbol> = emptyList(),
    val screens: List<ProjectSymbol> = emptyList(),
    val defines: List<ProjectSymbol> = emptyList(),
    val images: List<ProjectSymbol> = emptyList(),
    val characters: List<ProjectSymbol> = emptyList(),
    /** game/ 下相对路径，如 images/bg_room.png。 */
    val imageAssets: List<String> = emptyList(),
    val audioAssets: List<String> = emptyList(),
) {
    fun hasLabel(name: String): Boolean = labels.any { it.name == name }
    fun labelNames(): List<String> = labels.map { it.name }.distinct().sorted()
}

object ProjectIndex {
    private val characterRegex =
        Regex("""^\s*(?:define\s+)?([A-Za-z_]\w*)\s*=\s*Character\s*\(""")
    private val imageSymbolRegex =
        Regex("""^\s*image\s+([A-Za-z_]\w*(?:\s+[A-Za-z_]\w*)*)\s*(?:=|:)""")
    private val screenSymbolRegex =
        Regex("""^\s*screen\s+([A-Za-z_]\w*)\s*(?:\(|:)""")
    private val imageExts = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
    private val audioExts = setOf("ogg", "mp3", "wav", "opus", "flac", "m4a")

    fun build(projectRoot: File): ProjectIndexData {
        val gameDir = File(projectRoot, "game")
        if (!gameDir.isDirectory) return ProjectIndexData()
        val symbols = mutableListOf<ProjectSymbol>()
        val imageAssets = mutableListOf<String>()
        val audioAssets = mutableListOf<String>()
        gameDir.walkTopDown().filter { it.isFile }.forEach { f ->
            val relInGame = f.relativeTo(gameDir).invariantSeparatorsPath
            // 排除可视化编辑器导出镜像 ve_generated/、缓存 cache/ 与隐藏目录，防止已删除/已备份的源脚本 label 继续残留
            if (relInGame.startsWith("ve_generated/") || relInGame.startsWith("cache/") ||
                relInGame.split('/').any { it.startsWith('.') }
            ) return@forEach
            val rel = f.relativeTo(projectRoot).invariantSeparatorsPath
            val ext = f.extension.lowercase()
            when {
                ext == "rpy" -> {
                    val text = runCatching { ProjectFileStore.decode(f.readBytes()).text }.getOrDefault("")
                    symbols += ExtLinter.extractSymbols(text, rel)
                        .filter { it.kind == "label" || it.kind == "define" }
                        .map { ProjectSymbol(it.kind, it.name, it.file, it.line) }
                    text.lineSequence().forEachIndexed { idx, line ->
                        characterRegex.find(line)?.let { m ->
                            symbols += ProjectSymbol("character", m.groupValues[1], rel, idx + 1)
                        }
                        imageSymbolRegex.find(line)?.let { m ->
                            symbols += ProjectSymbol("image", m.groupValues[1], rel, idx + 1)
                        }
                        screenSymbolRegex.find(line)?.let { m ->
                            symbols += ProjectSymbol("screen", m.groupValues[1], rel, idx + 1)
                        }
                    }
                }
                ext in imageExts -> imageAssets += rel.removePrefix("game/")
                ext in audioExts -> audioAssets += rel.removePrefix("game/")
            }
        }
        fun ofKind(kind: String) = symbols.filter { it.kind == kind }
            .distinctBy { it.name to it.file to it.line }
            .sortedWith(compareBy({ it.name }, { it.file }, { it.line }))
        return ProjectIndexData(
            labels = ofKind("label"),
            screens = ofKind("screen"),
            defines = ofKind("define"),
            images = ofKind("image"),
            characters = ofKind("character"),
            imageAssets = imageAssets.sorted(),
            audioAssets = audioAssets.sorted(),
        )
    }
}
