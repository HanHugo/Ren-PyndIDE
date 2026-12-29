package com.renpy.mobile.core.extension

import com.renpy.mobile.core.kernel.PathGuard
import com.renpy.mobile.core.project.ProjectFileStore
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 扩展台账与可回滚安装器（纯 JVM）：
 * - 台账位于 <project>/.renpyndide/extensions/<ext-id>/manifest-state.json；
 * - 覆盖前逐文件字节备份到台账目录 backups/；
 * - 停用移动到 <project>/.renpyndide/extensions-disabled/<id>/（离开 game/ 树，Ren’Py 不扫描）；
 * - 卸载只处理台账内文件并恢复原文件，绝不按目录通配删除。
 */
class ExtStore(private val projectRoot: File) {
    private val rootCanon: File = projectRoot.canonicalFile
    private val ledgerRoot: File get() = File(rootCanon, ".renpyndide/extensions")
    private val disabledRoot: File get() = File(rootCanon, ".renpyndide/extensions-disabled")

    private fun dirFor(id: String): File {
        require(ExtManifest.ID_REGEX.matches(id)) { "非法扩展 ID" }
        return File(ledgerRoot, id)
    }

    private fun safeGameTarget(gameRelPath: String): File {
        val rel = PathGuard.safeRelativePath(gameRelPath)
        val baseGame = File(rootCanon, "game").canonicalFile
        val target = File(baseGame, rel)
        return PathGuard.requireInside(target, listOf(baseGame))
    }

    private fun disabledTarget(id: String, gameRelPath: String): File {
        require(ExtManifest.ID_REGEX.matches(id)) { "非法扩展 ID" }
        val rel = PathGuard.safeRelativePath(gameRelPath)
        val base = File(disabledRoot.canonicalFile, id)
        val target = File(base, rel)
        return PathGuard.requireInside(target, listOf(base))
    }

    fun isInstalled(id: String): Boolean = File(dirFor(id), "manifest-state.json").isFile

    fun listInstalled(): List<InstalledExtension> {
        val dirs = ledgerRoot.listFiles { f -> f.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { d ->
            val f = File(d, "manifest-state.json")
            runCatching { if (f.isFile) InstalledExtension.fromJson(JsonLite.parseObject(f.readText(Charsets.UTF_8))) else null }.getOrNull()
        }.sortedBy { it.id }
    }

    fun getInstalled(id: String): InstalledExtension? = listInstalled().firstOrNull { it.id == id }

    private fun saveLedger(ext: InstalledExtension) {
        val dir = dirFor(ext.id)
        dir.mkdirs()
        val f = File(dir, "manifest-state.json")
        val w = ProjectFileStore.writeAtomicDirect(f, ext.toJson())
        check(w is com.renpy.mobile.core.project.WriteOutcome.Written) { "写入扩展台账失败：$w" }
    }

    @Synchronized
    fun install(pkg: ParsedExtPackage, report: ExtLintReport, allowPureScriptsOnly: Boolean = false): InstalledExtension {
        val id = pkg.manifest.id
        require(!isInstalled(id)) { "扩展「$id」已安装，请先卸载或操作现有版本" }
        if (report.conflicts.isNotEmpty()) {
            throw IllegalStateException("存在同名脚本定义冲突，已拒绝安装：\n" + report.conflicts.take(5).joinToString("\n"))
        }
        if (report.runtimeMissing.isNotEmpty()) {
            throw IllegalStateException("缺少运行时支持包：${report.runtimeMissing.joinToString()}")
        }
        if (pkg.binaryPaths.isNotEmpty() && !allowPureScriptsOnly) {
            throw IllegalStateException("包含原生二进制文件，安装前需确认仅安装纯脚本部分")
        }
        val filesToWrite: List<MappedExtFile> = pkg.gameFiles
        require(filesToWrite.isNotEmpty()) { "没有可安装的文件" }

        val ledgerDir = dirFor(id)
        val backupDir = File(ledgerDir, "backups").apply { mkdirs() }
        val written = mutableListOf<InstalledEntry>()
        var backIdx = 0

        try {
            for (mf in filesToWrite) {
                val target = safeGameTarget("game/" + mf.targetRelPath)
                target.parentFile?.mkdirs()
                var backupName: String? = null
                if (target.isFile) {
                    backupName = "bak_${backIdx++}_${target.name}"
                    val btarget = File(backupDir, backupName)
                    check(writeBytesAtomic(btarget, target.readBytes())) { "备份原文件失败：${mf.targetRelPath}" }
                }
                val extName = mf.targetRelPath.substringAfterLast('.', "").lowercase()
                val ok = if (extName == "rpy" || extName == "py") {
                    ProjectFileStore.writeAtomicDirect(target, String(mf.bytes, Charsets.UTF_8)) is
                        com.renpy.mobile.core.project.WriteOutcome.Written
                } else {
                    writeBytesAtomic(target, mf.bytes)
                }
                check(ok) { "写入文件失败：${mf.targetRelPath}" }
                written.add(InstalledEntry(mf.targetRelPath, ProjectFileStore.sha256Hex(mf.bytes), backupName))
            }
        } catch (e: Exception) {
            // 安装中途失败立即逆序删除新写文件并逐字节恢复原备份
            rollbackWritten(written, backupDir)
            ledgerDir.deleteRecursively()
            throw e
        }

        val ext = InstalledExtension(
            id = id, name = pkg.manifest.name, version = pkg.manifest.version,
            enabled = true, installedAt = System.currentTimeMillis(), entries = written,
        )
        saveLedger(ext)
        return ext
    }

    private fun rollbackWritten(entries: List<InstalledEntry>, backupDir: File) {
        for (e in entries.asReversed()) {
            runCatching {
                val t = safeGameTarget("game/" + e.gameRelPath)
                if (t.exists()) t.delete()
                if (e.backupFileName != null) {
                    val bak = File(backupDir, e.backupFileName)
                    if (bak.isFile) writeBytesAtomic(t, bak.readBytes())
                }
            }
        }
    }

    private fun writeBytesAtomic(target: File, bytes: ByteArray): Boolean = try {
        val tmp = File(target.parentFile, ".renpy-ext-${System.nanoTime()}.tmp")
        tmp.writeBytes(bytes)
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (_: Exception) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
            true
        }
    } catch (_: Exception) { false }

    private fun rollbackPartial(entries: List<InstalledEntry>) {
        for (e in entries.asReversed()) {
            runCatching {
                val t = safeGameTarget("game/" + e.gameRelPath)
                if (e.backupFileName != null) {
                    // 备份恢复由完整卸载逻辑统一处理；此处先恢复已写入部分的备份文件由外层调用 uninstall 处理
                } else t.delete()
            }
        }
    }

    @Synchronized
    fun setEnabled(id: String, enable: Boolean): InstalledExtension {
        val cur = getInstalled(id) ?: throw IllegalArgumentException("扩展未安装：$id")
        if (cur.enabled == enable) return cur
        if (enable) {
            // 移回 game/，若目标已被用户新建文件占用则拒绝覆盖
            for (e in cur.entries) {
                val dest = safeGameTarget("game/" + e.gameRelPath)
                if (dest.exists()) throw IllegalStateException("无法启用：${e.gameRelPath} 已存在同名文件，请先移走冲突文件")
            }
            for (e in cur.entries) {
                val src = disabledTarget(id, e.gameRelPath)
                if (!src.isFile) continue
                val dest = safeGameTarget("game/" + e.gameRelPath)
                dest.parentFile?.mkdirs()
                moveFile(src, dest)
            }
            pruneEmptyDirs(disabledRoot)
        } else {
            for (e in cur.entries) {
                val src = safeGameTarget("game/" + e.gameRelPath)
                if (!src.isFile) continue
                val dest = disabledTarget(id, e.gameRelPath)
                dest.parentFile?.mkdirs()
                moveFile(src, dest)
            }
            pruneEmptyDirs(File(rootCanon, "game"))
        }
        val updated = cur.copy(enabled = enable)
        saveLedger(updated)
        return updated
    }

    private fun moveFile(src: File, dest: File) {
        try {
            Files.move(src.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            src.copyTo(dest, overwrite = true)
            src.delete()
        }
    }

    private fun pruneEmptyDirs(base: File) {
        if (!base.isDirectory) return
        base.walkBottomUp().forEach { dir ->
            if (dir != base && dir.isDirectory && (dir.list()?.isEmpty() == true)) dir.delete()
        }
    }

    /**
     * 卸载扩展：只删除台账记录且文件未被用户改动的文件；被用户改动的文件需 forceRemoveModified=true 才删；
     * 每个原备份文件都会被精确恢复原位。
     */
    @Synchronized
    fun uninstall(id: String, forceRemoveModified: Boolean = false): List<String> {
        val cur = getInstalled(id) ?: return emptyList()
        val ledgerDir = dirFor(id)
        val modifiedFiles = mutableListOf<String>()
        val deletedOrRestored = mutableListOf<String>()

        for (e in cur.entries) {
            val target = safeGameTarget("game/" + e.gameRelPath)
            // 若当前扩展处于停用状态，文件实际位于 disabled 目录，恢复原文件路径也对应 disabled
            val activeFile = if (target.exists()) target else disabledTarget(id, e.gameRelPath).takeIf { it.exists() }
            val currentHash = activeFile?.let { ProjectFileStore.sha256Hex(it.readBytes()) }
            val modified = activeFile != null && currentHash != e.sha256
            if (modified) modifiedFiles.add(e.gameRelPath)
        }
        if (modifiedFiles.isNotEmpty() && !forceRemoveModified) {
            return modifiedFiles // 返回非空列表表示存在被改动文件，需 UI 确认后再 force 调用
        }

        val backupDir = File(ledgerDir, "backups")
        for (e in cur.entries) {
            val target = safeGameTarget("game/" + e.gameRelPath)
            val active = if (target.exists()) target else disabledTarget(id, e.gameRelPath).takeIf { it.exists() }
            if (active != null && active.isFile) active.delete()
            if (e.backupFileName != null) {
                val bak = File(backupDir, e.backupFileName)
                if (bak.isFile && !target.exists()) {
                    target.parentFile?.mkdirs()
                    writeBytesAtomic(target, bak.readBytes())
                }
            }
            deletedOrRestored.add(e.gameRelPath)
        }
        pruneEmptyDirs(File(rootCanon, "game"))
        ledgerDir.deleteRecursively()
        // 若 disabled 目录下仍有残留则一并清理由台账记录对应的文件父级
        pruneEmptyDirs(File(disabledRoot, id))
        File(disabledRoot, id).let { d -> if (d.exists()) d.deleteRecursively() }
        return emptyList()
    }
}
