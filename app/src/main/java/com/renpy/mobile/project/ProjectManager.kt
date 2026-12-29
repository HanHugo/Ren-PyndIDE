package com.renpy.mobile.project

import android.content.Context
import android.net.Uri
import android.os.Environment
import com.renpy.mobile.model.FileNode
import com.renpy.mobile.model.ProjectTemplate
import com.renpy.mobile.model.ProjectTemplates
import com.renpy.mobile.engine.ApkAssets
import com.renpy.mobile.termux.TermuxBootstrap
import org.json.JSONObject
import com.renpy.mobile.core.project.ProjectFileStore
import com.renpy.mobile.core.project.TextSlice
import com.renpy.mobile.core.project.WriteOutcome
import java.io.BufferedReader
import java.io.File
import com.renpy.mobile.i18n.t

/**
 * 项目信息（一个 Ren'Py 项目 = Termux HOME 下的一个真实目录）。
 */
data class ProjectInfo(
    val name: String,
    val path: String,
    val template: String,
    val createdAt: Long,
    /** 最近一次打开的时间戳（未打开过则为 0）。「最近的项目」据此排序。 */
    val lastOpenedAt: Long = 0L,
)

/**
 * 真实文件系统层：项目的创建 / 列举 / 删除、项目树遍历、文件读写。
 *
 * 项目根目录可配置（见 projectsRoot）：默认在 filesDir/home/projects，
 * 也可由用户在设置里切换到公共文档目录或任意自选文件夹。所有项目操作统一走 projectsRoot。
 * 元数据藏在项目的 .renpyndide/project.json，不干扰 Ren'Py 自身结构。
 */
object ProjectManager {

    private const val PROJECTS_DIR = "projects"
    private const val META_DIR = ".renpyndide"
    private const val META_FILE = "project.json"

    // 项目根目录配置（与 MainActivity 的个性化设置共用同一份 prefs）
    private const val PREFS = "renpyndide_prefs"
    private const val KEY_PROJECTS_ROOT = "projects_root_path"

    /** 根目录来源：私有目录 / 公共目录 / 自定义文件夹。 */
    enum class RootKind { PRIVATE, PUBLIC, CUSTOM }

    /** 兼容旧代码/旧元数据的模板名列表；新代码请用 ProjectTemplates。 */
    val TEMPLATE_NAMES: Array<String>
        get() = ProjectTemplates.ALL.map { it.name }.toTypedArray()

    /** 项目名称只允许字母、数字、下划线、连字符，防路径穿越。 */
    fun isValidName(name: String): Boolean =
        name.matches(Regex("[A-Za-z0-9_\\-]{1,40}"))

    /** 默认私有项目根目录（Termux HOME/projects）。 */
    fun privateRoot(context: Context): File =
        File(TermuxBootstrap.homeDir(context), PROJECTS_DIR)

    /** 公共文档目录下的项目根（/storage/emulated/0/Documents/RenPyndIDE/projects）。 */
    fun publicRoot(): File =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "RenPyndIDE/projects")

    /** 当前配置的根目录来源。 */
    fun rootKind(context: Context): RootKind {
        val custom = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PROJECTS_ROOT, null)
        return when {
            custom.isNullOrBlank() -> RootKind.PRIVATE
            custom == publicRoot().absolutePath -> RootKind.PUBLIC
            else -> RootKind.CUSTOM
        }
    }

    /**
     * 当前项目根目录。优先读自定义配置；未配置时用默认私有目录。
     * 目录不存在会尝试创建；创建失败（如权限问题）则回退到私有目录，保证 App 始终可用。
     */
    fun projectsRoot(context: Context): File {
        val custom = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PROJECTS_ROOT, null)
        val target = if (custom.isNullOrBlank()) privateRoot(context) else File(custom)
        return try {
            if (!target.exists() && !target.mkdirs()) privateRoot(context).also { it.mkdirs() }
            else target
        } catch (e: Exception) {
            privateRoot(context).also { it.mkdirs() }
        }
    }

    /** 设置项目根目录。传 null 或空串恢复默认私有目录。 */
    fun setProjectsRoot(context: Context, path: String?) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PROJECTS_ROOT, path?.trim()?.takeIf { it.isNotBlank() }).apply()
    }

    /**
     * 验证一个路径能否作为项目根目录：必须可写（能创建子目录并删除）。
     * 有 MANAGE_EXTERNAL_STORAGE 权限时公共目录也可写。
     */
    fun isWritableDir(path: String): Boolean = try {
        val dir = File(path)
        if (!dir.isDirectory && !dir.mkdirs()) return false
        val probe = File(dir, ".renpyndide_write_test_${System.currentTimeMillis()}")
        val created = probe.createNewFile()
        created && probe.delete()
    } catch (e: Exception) {
        false
    }

    /**
     * 列举全部项目。默认按「最近打开」排序（从未打开过的按创建时间兜底，排在有打开记录的之后），
     * 这样首页「最近的项目」名副其实；需要纯创建顺序时传 [byRecentOpened] = false。
     */
    fun listProjects(context: Context, byRecentOpened: Boolean = true): List<ProjectInfo> {
        val root = projectsRoot(context)
        val all = (root.listFiles { it.isDirectory } ?: emptyArray()).mapNotNull { readMeta(it) }
        return if (byRecentOpened) {
            all.sortedByDescending { if (it.lastOpenedAt > 0) it.lastOpenedAt else it.createdAt }
        } else {
            all.sortedByDescending { it.createdAt }
        }
    }

    /** 记录项目被打开的时间（写入元数据 lastOpenedAt），供「最近的项目」排序。 */
    fun markOpened(context: Context, name: String) {
        val dir = File(projectsRoot(context), name)
        val meta = File(File(dir, META_DIR), META_FILE)
        runCatching {
            val json = if (meta.exists()) JSONObject(meta.readText()) else JSONObject()
            json.put("name", json.optString("name", name))
            json.put("lastOpenedAt", System.currentTimeMillis())
            meta.parentFile?.mkdirs()
            meta.writeText(json.toString())
        }
    }

    fun projectByName(context: Context, name: String): ProjectInfo? {
        if (!isValidName(name)) return null
        val dir = File(projectsRoot(context), name)
        return if (dir.isDirectory) readMeta(dir) else null
    }

    /** 从指定根目录按名称读取项目（用于迁移回滚等不在当前根目录下的场景）。 */
    fun projectInDir(root: File, name: String): ProjectInfo? {
        val dir = File(root, name)
        return if (dir.isDirectory) readMeta(dir) else null
    }

    fun exists(context: Context, name: String): Boolean =
        isValidName(name) && File(projectsRoot(context), name).exists()

    /**
     * 自动顺延到一个未被占用的项目名：base → base1 → base2 → …
     * 名称本身非法时原样返回（交给界面提示用户修正）。
     */
    fun suggestAvailableName(context: Context, base: String): String {
        val b = base.trim()
        if (!isValidName(b)) return b
        if (!exists(context, b)) return b
        var i = 1
        while (i <= 9999) {
            val candidate = "$b$i"
            if (!exists(context, candidate)) return candidate
            i++
        }
        return b
    }

    /**
     * 查包名是否已被现有项目占用（逐个读项目的 android-build.json）。
     * @param excludeName 需排除的项目名（编辑场景排除自身），空表示不排除。
     * @return 占用该包名的项目名；未被占用返回 null。
     */
    fun packageOwner(context: Context, pkg: String, excludeName: String = ""): String? {
        val target = pkg.trim()
        if (target.isBlank()) return null
        return listProjects(context, byRecentOpened = false).firstOrNull { p ->
            (excludeName.isBlank() || p.name != excludeName) &&
                ApkAssets.load(p.path).packageName.equals(target, ignoreCase = true)
        }?.name
    }

    /**
     * 自动顺延到一个未被占用的包名：base → base1 → base2 → …
     * 合法性由调用方保证（validPackage）；冲突时按末段追加数字。
     */
    fun suggestAvailablePackage(context: Context, base: String): String {
        val b = base.trim()
        if (b.isBlank()) return b
        if (packageOwner(context, b) == null) return b
        var i = 1
        while (i <= 9999) {
            val candidate = "$b$i"
            if (packageOwner(context, candidate) == null) return candidate
            i++
        }
        return b
    }

    /**
     * 新建项目：建目录、写初始脚本、预置打包配置、写元数据。
     *
     * @param templateId  模板 id（见 ProjectTemplates）；传旧的下标索引时会自动转换兼容。
     * @param appName     应用名称（写入 android-build.json），空则用项目名。
     * @param packageName 包名，空则不预置。
     * @param iconPath    图标绝对路径（第 2 步已从相册落地到 .apk-assets）。
     * @param splashPath  启动图绝对路径。
     */
    fun createProject(
        context: Context,
        name: String,
        templateId: String,
        appName: String = "",
        packageName: String = "",
        iconPath: String = "",
        splashPath: String = "",
    ): ProjectInfo {
        require(isValidName(name)) { t("项目名称只能包含字母、数字、下划线和连字符（1-40 位）") }
        val dir = File(projectsRoot(context), name)
        require(!dir.exists()) { t("同名项目已存在") }
        // 包名全局唯一：即使绕过界面直接调用，也不能创建两个同包名的项目。
        if (packageName.isNotBlank()) {
            val owner = packageOwner(context, packageName)
            require(owner == null) { t("包名已被项目「{0}」使用，请换一个", owner ?: "") }
        }

        val template = ProjectTemplates.byId(templateId)

        // 保证项目里至少有一个文件夹（game 是 Ren'Py 的标准脚本目录）
        File(dir, "game").mkdirs()

        template.files.forEach { (rel, content) ->
            val f = File(dir, rel)
            f.parentFile?.mkdirs()
            f.writeText(content)
        }

        // 复制模板声明的二进制资源（Live2D 模型、中文字体等）
        template.assetCopies.forEach { (assetPath, destRel) ->
            copyAssetDir(context, assetPath, File(dir, destRel))
        }

        // 把新建页选的图标/启动图（暂存于 cache）落地到项目 .apk-assets/
        val finalIcon = stageAsset(dir, iconPath, "icon")
        val finalSplash = stageAsset(dir, splashPath, "splash")

        // 预置打包配置（应用名/包名/图标/启动图），下次打开打包页自动回显
        ApkAssets.save(dir.absolutePath, ApkAssets.Config(
            appName = appName.ifBlank { name },
            packageName = packageName,
            iconPath = finalIcon,
            splashPath = finalSplash,
        ))

        val metaDir = File(dir, META_DIR).also { it.mkdirs() }
        val json = JSONObject().apply {
            put("name", name)
            put("template", template.id)
            put("createdAt", System.currentTimeMillis())
        }
        File(metaDir, META_FILE).writeText(json.toString())
        return readMeta(dir)!!
    }

    /** 兼容旧调用点：templateIndex 下标转 id。 */
    fun createProject(
        context: Context,
        name: String,
        templateIndex: Int,
        appName: String = "",
        packageName: String = "",
        iconPath: String = "",
        splashPath: String = "",
    ): ProjectInfo {
        val id = ProjectTemplates.ALL.getOrElse(templateIndex) { ProjectTemplates.ALL.first() }.id
        return createProject(context, name, id, appName, packageName, iconPath, splashPath)
    }

    /** 把暂存图片复制进项目 .apk-assets/，返回项目内绝对路径；空路径直接返回空。 */
    private fun stageAsset(projectDir: File, src: String, prefix: String): String {
        if (src.isBlank()) return ""
        val source = File(src)
        if (!source.exists()) return ""
        val dest = File(projectDir, ".apk-assets/$prefix.png")
        dest.parentFile?.mkdirs()
        source.copyTo(dest, overwrite = true)
        return dest.absolutePath
    }

    /** 递归复制 assets 目录到目标（用于内置 Live2D 模型）。 */
    private fun copyAssetDir(context: Context, assetPath: String, dest: File) {
        val items = context.assets.list(assetPath) ?: emptyArray()
        if (items.isEmpty()) {
            context.assets.open(assetPath).use { input ->
                dest.parentFile?.mkdirs()
                dest.outputStream().use { out -> input.copyTo(out) }
            }
            return
        }
        dest.mkdirs()
        for (item in items) {
            val child = if (assetPath.isEmpty()) item else "$assetPath/$item"
            copyAssetDir(context, child, File(dest, item))
        }
    }

    /** 读取项目图标绝对路径：优先用打包配置里的 iconPath，兜底查 .apk-assets/icon.png。 */
    fun iconPathFor(project: ProjectInfo): String? {
        val cfg = ApkAssets.load(project.path)
        if (cfg.iconPath.isNotBlank()) {
            val f = File(cfg.iconPath)
            if (f.exists()) return f.absolutePath
        }
        val fallback = File(project.path, ".apk-assets/icon.png")
        return if (fallback.exists()) fallback.absolutePath else null
    }

    /** 删除项目（递归）。 */
    fun deleteProject(context: Context, name: String): Boolean {
        if (!isValidName(name)) return false
        return File(projectsRoot(context), name).deleteRecursively()
    }

    /**
     * 把项目从当前根目录迁移到 [targetRoot] 下。
     * - 显示进度：复制 [onProgress](0..1)
     * - 保留全部内容（含 .renpyndide 元数据）
     * - 复制校验成功后才删除源目录，避免中途失败导致数据丢失
     * - 若目标目录下已存在同名项目则拒绝
     * - 迁移完成后按新路径读取并返回 ProjectInfo
     */
    fun migrateProject(
        context: Context,
        project: ProjectInfo,
        targetRoot: File,
        onProgress: (Float) -> Unit = {},
    ): ProjectInfo {
        val source = File(project.path)
        require(source.isDirectory) { "源项目目录不存在：${project.path}" }
        val target = File(targetRoot, source.name)
        require(target.absolutePath != source.absolutePath) { t("项目已在此位置") }
        require(!target.exists()) { t("目标位置已存在同名项目") }
        if (!target.exists() && !target.mkdirs()) throw IllegalStateException("无法创建目标目录：${target.absolutePath}")
        require(isWritableDir(targetRoot.absolutePath)) { t("目标目录不可写") }

        val allFiles = source.walkTopDown().toList()
        val dirs = allFiles.filter { it.isDirectory }
        val files = allFiles.filter { it.isFile }
        val totalSteps = dirs.size + files.size + 1
        var done = 0

        // 1) 先建全部目录结构
        dirs.forEach { dir ->
            val rel = dir.relativeTo(source).path
            val dest = if (rel.isEmpty() || rel == ".") target else File(target, rel)
            dest.mkdirs()
            done++; onProgress(done.toFloat() / totalSteps * 0.85f)
        }
        // 2) 逐个复制文件
        files.forEach { file ->
            val dest = File(target, file.relativeTo(source).path)
            dest.parentFile?.mkdirs()
            file.copyTo(dest, overwrite = true)
            done++; onProgress(done.toFloat() / totalSteps * 0.85f)
        }
        // 3) 校验：文件数量一致且大小一致
        val targetFiles = target.walkTopDown().filter { it.isFile }.toList()
        val sizesMatch = files.size == targetFiles.size && files.all { src ->
            val dst = File(target, src.relativeTo(source).path)
            dst.exists() && dst.length() == src.length()
        }
        if (!sizesMatch) {
            target.deleteRecursively()
            throw IllegalStateException(t("复制校验失败，已回滚，源项目未改动"))
        }
        onProgress(0.95f)

        // 4) 校验通过，删除源目录
        source.deleteRecursively()
        done++; onProgress(1f)

        return readMeta(target) ?: ProjectInfo(target.name, target.absolutePath, project.template, project.createdAt)
    }

    fun readFile(path: String): String = readDecodedText(path)

    private fun readDecodedText(path: String): String =
        ProjectFileStore.decode(File(path).readBytes()).text

    /** 统计文件总行数（按解码后字符统计，与精确行切片行号口径完全一致）。 */
    fun countLines(path: String): Int = try {
        ProjectFileStore.sliceLines(readDecodedText(path), 1, 0).totalLines
    } catch (e: Exception) {
        0
    }

    /**
     * 读取行区间 [fromLine, fromLine + maxLines)，原样保留原始换行符（CRLF/LF）与末行无换行状态。
     * 兼容 GBK/GB18030 文件；各分块直接拼接即可还原完整原文。
     */
    fun readLines(path: String, fromLine: Int, maxLines: Int): String {
        return ProjectFileStore.sliceLines(readDecodedText(path), fromLine, maxLines).text
    }

    /** 编辑器分块读取：一次 IO 同时返回精确文本片段、真实总行数、原始编码与原始字节 SHA-256。 */
    fun readEditorSlice(path: String, fromLine: Int, maxLines: Int): TextSlice {
        val bytes = File(path).readBytes()
        val dec = ProjectFileStore.decode(bytes)
        val s = ProjectFileStore.sliceLines(dec.text, fromLine, maxLines)
        return s.copy(sourceHash = ProjectFileStore.sha256Hex(bytes), sourceEncoding = dec.sourceEncoding)
    }

    /** 原子写入 UTF-8（无 BOM）：临时文件 fsync 后原子替换，杜绝写到一半崩溃留下半截文件。 */
    fun writeFile(path: String, content: String) {
        val w = ProjectFileStore.writeAtomicDirect(File(path), content)
        if (w is WriteOutcome.Rejected) throw IllegalStateException(w.reason)
    }

    /** 文件名/目录名合法性：不允许分隔符与路径穿越。 */
    private val NODE_NAME_REGEX = Regex("[^/\\\\\\x00]{1,60}")

    private fun safeNodeName(name: String): String {
        val trimmed = name.trim()
        require(NODE_NAME_REGEX.matches(trimmed)) { "名称不能为空或包含 / \\ 等非法字符（1-60 位）" }
        require(trimmed != "." && trimmed != "..") { t("名称无效") }
        return trimmed
    }

    /** 解析父目录绝对路径，确保它位于项目根之内，防路径穿越。 */
    private fun safeParent(project: ProjectInfo, parentPath: String): File {
        val root = File(project.path).canonicalFile
        val parent = (if (parentPath.isBlank()) root else File(parentPath)).canonicalFile
        require(parent == root || parent.path.startsWith(root.path + File.separator)) {
            t("目标目录不在项目内")
        }
        require(parent.isDirectory) { t("目标目录不存在") }
        return parent
    }

    /** 在指定目录下新建子文件夹，返回新目录绝对路径。 */
    fun createFolder(project: ProjectInfo, parentPath: String, name: String): String {
        val dir = File(safeParent(project, parentPath), safeNodeName(name))
        require(!dir.exists()) { t("同名文件/文件夹已存在") }
        require(dir.mkdirs()) { t("创建文件夹失败") }
        return dir.absolutePath
    }

    /** 在指定目录下新建文件（可带内容），返回新文件绝对路径。 */
    fun createFile(
        project: ProjectInfo,
        parentPath: String,
        name: String,
        content: String = "",
    ): String {
        val f = File(safeParent(project, parentPath), safeNodeName(name))
        require(!f.exists()) { t("同名文件/文件夹已存在") }
        writeFile(f.absolutePath, content)
        return f.absolutePath
    }

    /** 删除文件或空/非空目录（递归）。禁止删除项目根目录。 */
    fun deleteNode(project: ProjectInfo, path: String): Boolean {
        val root = File(project.path).canonicalFile
        val target = File(path).canonicalFile
        require(target != root && target.path.startsWith(root.path + File.separator)) {
            t("不能删除项目根目录")
        }
        return target.deleteRecursively()
    }

    /** 从系统 Uri 导入图片/音频到指定目录，返回新文件绝对路径。 */
    fun importAsset(
        context: Context,
        project: ProjectInfo,
        parentPath: String,
        name: String,
        uri: Uri,
    ): String {
        val f = File(safeParent(project, parentPath), safeNodeName(name))
        require(!f.exists()) { t("同名文件已存在") }
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { t("无法读取所选文件") }
            f.outputStream().use { out -> input.copyTo(out) }
        }
        return f.absolutePath
    }

    /** 遍历项目目录为 UI 树；隐藏 . 开头的元数据目录；目录在前、同类按名排序。 */
    fun projectTree(project: ProjectInfo): List<FileNode> {
        val root = File(project.path)
        fun walk(dir: File): List<FileNode> =
        (dir.listFiles() ?: emptyArray())
            .filter { !it.name.startsWith(".") }
            // .rpyc 是 Ren'Py 编译生成的二进制字节码，不是可编辑源文件；
            // 编译后项目里会生成大量这类文件，显示在树里只会干扰，直接过滤掉。
            .filterNot { it.name.endsWith(".rpyc", ignoreCase = true) }
            .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
                .map { f ->
                    if (f.isDirectory) {
                        FileNode(f.name, true, walk(f), f.absolutePath)
                    } else {
                        FileNode(f.name, false, emptyList(), f.absolutePath)
                    }
                }
        return walk(root)
    }

    private fun readMeta(dir: File): ProjectInfo? {
        if (!dir.isDirectory) return null
        val meta = File(File(dir, META_DIR), META_FILE)
        if (!meta.exists()) {
            return ProjectInfo(dir.name, dir.absolutePath, TEMPLATE_NAMES[0], dir.lastModified())
        }
        return try {
            val json = JSONObject(meta.readText())
            ProjectInfo(
                name = json.optString("name", dir.name),
                path = dir.absolutePath,
                template = ProjectTemplates.displayName(json.optString("template", ProjectTemplates.BLANK)),
                createdAt = json.optLong("createdAt", dir.lastModified()),
                lastOpenedAt = json.optLong("lastOpenedAt", 0L),
            )
        } catch (e: Exception) {
            ProjectInfo(dir.name, dir.absolutePath, TEMPLATE_NAMES[0], dir.lastModified())
        }
    }

}