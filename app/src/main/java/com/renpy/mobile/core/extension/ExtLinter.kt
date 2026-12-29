package com.renpy.mobile.core.extension

import java.io.File

object ExtLinter {
    private val labelRegex = Regex("^\\s*label\\s+([A-Za-z_][\\w.]*)\\s*:")
    private val screenRegex = Regex("^\\s*screen\\s+([A-Za-z_][\\w]*)\\s*\\(")
    private val defineRegex = Regex("^(?:define|default)\\s+([A-Za-z_]\\w*)\\s*=")
    private val imageRegex = Regex("^\\s*image\\s+([A-Za-z_]\\w*)")

    private val dangerRules = listOf(
        Regex("os\\.system\\s*\\(") to "调用 os.system 执行外部 shell 命令",
        Regex("subprocess\\.") to "调用 subprocess 启动外部进程",
        Regex("shutil\\.rmtree\\s*\\(") to "调用 shutil.rmtree 递归删除目录",
        Regex("ctypes\\b") to "加载 ctypes 原生库",
        Regex("jnius\\b") to "调用 jnius 访问 Android 原生接口",
        Regex("os\\.(?:remove|unlink|mkdir|makedirs|rmdir)\\s*\\(") to "调用 os 文件系统写入/删除接口",
        Regex("urllib\\.request|http\\.client|requests\\.") to "访问外部网络请求接口",
    )

    fun extractSymbols(text: String, file: String): List<ExtSymbol> {
        val out = mutableListOf<ExtSymbol>()
        text.lineSequence().forEachIndexed { idx, line ->
            val ln = idx + 1
            labelRegex.find(line)?.let { m -> out.add(ExtSymbol("label", m.groupValues[1], file, ln)) }
            screenRegex.find(line)?.let { m -> out.add(ExtSymbol("screen", m.groupValues[1], file, ln)) }
            defineRegex.find(line)?.let { m -> out.add(ExtSymbol("define", m.groupValues[1], file, ln)) }
            imageRegex.find(line)?.let { m -> out.add(ExtSymbol("image", m.groupValues[1], file, ln)) }
        }
        return out
    }

    /** 扫描项目 game/ 下所有 .rpy 的 label/screen 符号（排除已被当前扩展停用移出的目录）。 */
    fun scanProjectSymbols(projectRoot: File, excludeRelPaths: Set<String> = emptySet()): List<ExtSymbol> {
        val gameDir = File(projectRoot, "game")
        if (!gameDir.isDirectory) return emptyList()
        val out = mutableListOf<ExtSymbol>()
        gameDir.walkTopDown().filter { it.isFile && it.name.endsWith(".rpy", true) }.forEach { f ->
            val rel = f.canonicalFile.relativeTo(projectRoot.canonicalFile).invariantSeparatorsPath
            if (rel.removePrefix("game/") in excludeRelPaths) return@forEach
            val text = runCatching { String(f.readBytes(), Charsets.UTF_8) }.getOrDefault("")
            out.addAll(extractSymbols(text, rel))
        }
        return out
    }

    fun analyze(
        pkg: ParsedExtPackage,
        projectRoot: File,
        runtimeInstalledIds: Set<String>,
    ): ExtLintReport {
        val symbols = mutableListOf<ExtSymbol>()
        val findings = mutableListOf<ExtFinding>()
        val transcount = pkg.gameFiles.count { it.transcodedToUtf8 }
        if (transcount > 0) {
            findings.add(ExtFinding(ExtSeverity.INFO, "encoding", "已自动将 $transcount 个 GBK/BOM 脚本转为 UTF-8"))
        }

        for (f in pkg.gameFiles) {
            val lower = f.targetRelPath.lowercase()
            if (lower.endsWith(".rpy") || lower.endsWith(".py")) {
                val text = String(f.bytes, Charsets.UTF_8)
                symbols.addAll(extractSymbols(text, "game/" + f.targetRelPath))
                text.lineSequence().forEachIndexed { idx, line ->
                    if (findings.count { it.code == "risky_call" } < 20) {
                        val trimmed = line.trimStart()
                        if (trimmed.startsWith("#")) return@forEachIndexed
                        for ((re, label) in dangerRules) {
                            if (re.containsMatchIn(line)) {
                                findings.add(ExtFinding(ExtSeverity.WARN, "risky_call", "静态风险提示：$label", "game/" + f.targetRelPath, idx + 1))
                            }
                        }
                    }
                }
            }
        }

        val overwriteSet = pkg.gameFiles.map { it.targetRelPath }.toSet()
        val existing = scanProjectSymbols(projectRoot, excludeRelPaths = overwriteSet)
        val labelKeys = existing.filter { it.kind == "label" || it.kind == "screen" }.map { "${it.kind}:${it.name}" to it }.toMap()
        val conflicts = mutableListOf<String>()
        for (s in symbols.filter { it.kind == "label" || it.kind == "screen" }) {
            val ex = labelKeys["${s.kind}:${s.name}"]
            if (ex != null) {
                conflicts.add("同名 ${s.kind}「${s.name}」已存在于 ${ex.file}:${ex.line}，与新包 ${s.file}:${s.line} 冲突（Ren’Py 会拒绝编译）")
            }
        }

        val projectGame = File(projectRoot, "game")
        val overwrites = pkg.gameFiles.map { File(projectGame, it.targetRelPath) }.filter { it.isFile }
            .map { it.relativeTo(projectRoot).invariantSeparatorsPath }
        if (overwrites.isNotEmpty()) {
            findings.add(ExtFinding(ExtSeverity.WARN, "overwrite", "将覆盖项目内 ${overwrites.size} 个同名文件，安装前会自动字节备份、卸载时恢复"))
        }

        val runtimeMissing = pkg.manifest.requiresRuntime.filter { it !in runtimeInstalledIds }
        for (miss in runtimeMissing) {
            findings.add(ExtFinding(ExtSeverity.ERROR, "runtime_missing", "缺少运行时支持包「$miss」，需先由官方运行时包管理器安装"))
        }
        for (b in pkg.binaryPaths) {
            findings.add(ExtFinding(ExtSeverity.ERROR, "binary", "包含桌面/非 arm64 原生二进制「$b」，手机 Android 无法加载（可选择仅安装纯脚本部分）", b))
        }

        return ExtLintReport(
            manifest = pkg.manifest,
            symbols = symbols,
            findings = findings,
            conflicts = conflicts.distinct(),
            runtimeMissing = runtimeMissing,
            binaries = pkg.binaryPaths,
            overwriteExisting = overwrites,
        )
    }
}
