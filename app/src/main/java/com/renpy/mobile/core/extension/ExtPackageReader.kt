package com.renpy.mobile.core.extension

import com.renpy.mobile.core.project.ProjectFileStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

object ExtPackageReader {
    const val MAX_ENTRIES = 10_000
    const val MAX_SINGLE_ENTRY_BYTES = 25L * 1024L * 1024L
    const val MAX_TOTAL_BYTES = 100L * 1024L * 1024L

    private val BINARY_EXTS = setOf("so", "pyd", "dll", "dylib")
    private val ASSET_EXTS = setOf("rpy", "py", "png", "jpg", "jpeg", "webp", "ogg", "oga", "wav", "mp3", "opus", "ttf", "otf")

    fun isBinaryName(path: String): Boolean =
        path.substringAfterLast('.', "").lowercase() in BINARY_EXTS

    private fun isSafeRelEntry(rawName: String): Boolean {
        val name = rawName.replace('\\', '/')
        if (name.startsWith('/') || name.contains('\u0000')) return false
        if (Regex("^[A-Za-z]:").containsMatchIn(name)) return false
        val segs = name.split('/').filter { it.isNotEmpty() }
        if (segs.isEmpty()) return false
        return segs.none { it == ".." }
    }

    /** 读取 zip 为「规范化相对路径 → 原始字节」内存映射；不落盘，天然免疫 zip-slip 与符号链接逃逸。 */
    fun readZipEntries(zipFile: File): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        var totalBytes = 0L
        var entryCount = 0
        ZipInputStream(zipFile.inputStream().buffered()).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                val rawName = entry.name.replace('\\', '/')
                val isDir = entry.isDirectory || rawName.endsWith('/')
                if (!isDir) {
                    if (!isSafeRelEntry(rawName)) {
                        throw SecurityException("压缩包包含非法越界路径，已拒绝导入：$rawName")
                    }
                    val norm = rawName.split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/")
                    entryCount++
                    if (entryCount > MAX_ENTRIES) throw IllegalArgumentException("压缩包文件条目超过上限 $MAX_ENTRIES")
                    val buf = ByteArrayOutputStream()
                    val tmp = ByteArray(8192)
                    var single = 0L
                    while (true) {
                        val n = zin.read(tmp)
                        if (n < 0) break
                        single += n
                        totalBytes += n
                        if (single > MAX_SINGLE_ENTRY_BYTES) throw IllegalArgumentException("单个文件过大（超 25MB）：$norm")
                        if (totalBytes > MAX_TOTAL_BYTES) throw IllegalArgumentException("压缩包解压后总大小超过 100MB 上限（疑似 zip bomb）")
                        buf.write(tmp, 0, n)
                    }
                    out[norm] = buf.toByteArray()
                }
                zin.closeEntry()
                entry = zin.nextEntry
            }
        }
        if (out.isEmpty()) throw IllegalArgumentException("压缩包为空")
        return out
    }

    private fun isJunkPath(rel: String): Boolean {
        val parts = rel.split('/')
        return parts.any { it.startsWith(".") && it != "." } || rel.startsWith("__MACOSX/")
    }

    /** 从 zip 解析扩展包（自动识别 renpy-ext.json、剥掉 xxx-master/ 外壳、映射 game/ 或隔离子目录）。 */
    fun parseZip(zipFile: File): ParsedExtPackage {
        val raw = readZipEntries(zipFile)
        val entries = LinkedHashMap<String, ByteArray>()
        raw.entries.forEach { (k, v) ->
            val clean = k.removePrefix("./")
            if (!isJunkPath(clean)) entries[clean] = v
        }
        val manifestEntryKey = entries.keys.firstOrNull { it == "renpy-ext.json" }
            ?: entries.keys.filter { it.count { ch -> ch == '/' } == 1 && it.endsWith("/renpy-ext.json") }.minOrNull()

        val manifest: ExtManifest
        val explicit: Boolean
        if (manifestEntryKey != null) {
            manifest = try {
                ExtManifest.fromJson(JsonLite.parseObject(String(entries[manifestEntryKey]!!, Charsets.UTF_8)))
            } catch (e: Exception) {
                throw IllegalArgumentException("renpy-ext.json 解析失败：${e.message}")
            }
            explicit = true
        } else {
            manifest = ExtManifest.infer(zipFile.nameWithoutExtension)
            explicit = false
        }
        return mapEntries(entries, manifest, explicit, zipFile.name)
    }

    fun parseFolder(folder: File): ParsedExtPackage {
        require(folder.isDirectory) { "文件夹不存在：${folder.path}" }
        val base = folder.canonicalFile
        val entries = LinkedHashMap<String, ByteArray>()
        folder.walkTopDown().filter { it.isFile }.sortedBy { it.path }.forEach { f ->
            val canon = f.canonicalFile
            if (canon.path.startsWith(base.path + File.separator)) {
                val rel = canon.relativeTo(base).invariantSeparatorsPath
                if (!isJunkPath(rel)) {
                    if (entries.size >= MAX_ENTRIES) throw IllegalArgumentException("文件数超过上限")
                    entries[rel] = f.readBytes()
                }
            }
        }
        val manifestFile = File(folder, "renpy-ext.json")
        val manifest: ExtManifest
        val explicit: Boolean
        if (manifestFile.isFile) {
            manifest = ExtManifest.fromJson(JsonLite.parseObject(String(manifestFile.readBytes(), Charsets.UTF_8)))
            explicit = true
        } else {
            manifest = ExtManifest.infer(folder.name)
            explicit = false
        }
        return mapEntries(entries, manifest, explicit, folder.name)
    }

    fun parseSingleRpy(file: File, preferredId: String? = null): ParsedExtPackage {
        require(file.isFile && file.name.endsWith(".rpy", true)) { "仅支持 .rpy 文件" }
        val manifest = if (!preferredId.isNullOrBlank() && ExtManifest.ID_REGEX.matches(preferredId)) {
            ExtManifest(id = preferredId, name = file.nameWithoutExtension, version = "1.0.0")
        } else ExtManifest.infer(file.name)
        val dec = ProjectFileStore.decode(file.readBytes())
        val bytes = dec.text.toByteArray(Charsets.UTF_8)
        val mapped = MappedExtFile(
            targetRelPath = "extensions/${manifest.id}/${file.name}",
            bytes = bytes,
            transcodedToUtf8 = dec.hadBom || dec.sourceEncoding != "utf-8",
        )
        return ParsedExtPackage(manifest, listOf(mapped), emptyList(), false, file.name)
    }

    private fun mapEntries(
        entries: Map<String, ByteArray>,
        manifest: ExtManifest,
        explicit: Boolean,
        sourceLabel: String,
    ): ParsedExtPackage {
        // 1) 寻找含 .rpy 的 game/ 目录前缀（兼容 xxx-master/game/... 多套一层）
        val gamePrefixes = mutableMapOf<String, Int>()
        for (key in entries.keys) {
            val segs = key.split('/')
            for (i in segs.indices) {
                if (segs[i] == "game" && i < segs.lastIndex) {
                    val prefix = segs.subList(0, i + 1).joinToString("/") + "/"
                    if (entries.keys.count { k -> k.startsWith(prefix) && (k.endsWith(".rpy", true) || k.endsWith(".py", true)) } > 0) {
                        gamePrefixes[prefix] = (gamePrefixes[prefix] ?: 0) + 1
                    }
                    break // 只认最外层含 .rpy 的 game 目录
                }
            }
        }

        val gameFiles = mutableListOf<MappedExtFile>()
        val binaries = mutableListOf<String>()
        val prefixForManifestDir = entries.keys.firstOrNull { it.endsWith("renpy-ext.json") }?.let { k ->
            val slash = k.indexOf('/')
            if (slash >= 0) k.substring(0, slash + 1) else ""
        } ?: ""

        if (gamePrefixes.isNotEmpty()) {
            val gamePrefix = gamePrefixes.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.length }).first().key
            entries.keys.sorted().forEach { key ->
                if (!key.startsWith(gamePrefix)) return@forEach
                val rel = key.substring(gamePrefix.length)
                if (rel.isEmpty() || rel == "renpy-ext.json" || isJunkPath(rel)) return@forEach
                if (isBinaryName(rel)) {
                    binaries.add(key)
                    return@forEach
                }
                gameFiles.add(transcodeIfScript(rel, entries[key]!!))
            }
        } else {
            // 无 game/ 目录：映射到隔离子目录 game/extensions/<id>/，绝不污染项目根
            entries.keys.sorted().forEach { key ->
                if (prefixForManifestDir.isNotEmpty() && !key.startsWith(prefixForManifestDir)) return@forEach
                val relRaw = if (prefixForManifestDir.isNotEmpty()) key.removePrefix(prefixForManifestDir) else key
                val rel = relRaw.removePrefix("./")
                if (rel.isEmpty() || rel == "renpy-ext.json" || isJunkPath(rel)) return@forEach
                if (isBinaryName(rel)) {
                    binaries.add(key)
                    return@forEach
                }
                val ext = rel.substringAfterLast('.', "").lowercase()
                if (ext in ASSET_EXTS) {
                    gameFiles.add(transcodeIfScript("extensions/${manifest.id}/$rel", entries[key]!!))
                }
            }
        }
        // 过滤掉大小为 0 的空脚本文件以免误判空包
        if (gameFiles.isEmpty() && binaries.isEmpty()) {
            throw IllegalArgumentException("包内未找到任何可安装的 .rpy / 资源文件")
        }
        return ParsedExtPackage(manifest, gameFiles.sortedBy { it.targetRelPath }, binaries.distinct().sorted(), explicit, sourceLabel)
    }

    private fun transcodeIfScript(relPath: String, raw: ByteArray): MappedExtFile {
        val lower = relPath.lowercase()
        if (lower.endsWith(".rpy") || lower.endsWith(".py")) {
            val dec = ProjectFileStore.decode(raw)
            val needs = dec.hadBom || dec.sourceEncoding != "utf-8"
            return MappedExtFile(relPath, dec.text.toByteArray(Charsets.UTF_8), needs)
        }
        return MappedExtFile(relPath, raw, false)
    }
}
