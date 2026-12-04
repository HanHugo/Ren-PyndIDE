package com.renpy.mobile.plugin

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 插件数据模型（apiVersion 2，全量重做）。
 *
 * 插件是一个目录：
 *   filesDir/plugins/<id>/
 *     manifest.json   —— 元数据（必需）
 *     tool.py         —— ai_tool 类型：def run(arguments, context) -> dict
 *     snippet.txt     —— snippet 类型：可插入的代码片段
 *     prompt.txt      —— prompt 类型：可复用的提示词
 *     theme.json      —— theme 类型：编辑器语法配色 { keyword, string, ... : "#RRGGBB" }
 *
 * 与旧版（apiVersion 1）不兼容：ensureReady() 检测到版本不符会重置 plugins 目录，
 * 再从 assets/plugins 重装内置示例。用户已确认旧数据可重置。
 */
data class PluginManifest(
    val id: String,
    val name: String,
    val type: String,           // ai_tool | snippet | prompt | theme | java | dex
    val version: String,
    val author: String,
    val description: String,
    val enabled: Boolean,
    val minAppVersion: String = "",
    val tool: PluginToolSpec? = null,
    /** host 能力权限列表（如 read_file / build_project / *）。空表示不使用 host 能力。 */
    val permissions: List<String> = emptyList(),
    /** dex 类型专有的界面声明：入口类 + 挂载点 + 契约版本。 */
    val ui: PluginUiSpec? = null,
)

/** DEX 插件的界面声明（manifest 的 ui 对象）。 */
data class PluginUiSpec(
    /** UiPlugin 实现类的全限定名。 */
    val entry: String,
    /** 挂载点：STANDALONE / HOME_CARD（可多个）。 */
    val mounts: List<String>,
    /** 契约版本，须等于 DexPluginLoader.CONTRACT_VERSION。 */
    val apiVersion: Int,
)

data class PluginToolSpec(
    val name: String,
    val description: String,
    val inputSchema: JSONObject,
)

/** 导入/创建结果：用结构化返回替代裸抛异常。 */
sealed class InstallResult {
    data class Success(val plugin: PluginManifest) : InstallResult()
    data class Failure(val message: String) : InstallResult()
}

object PluginManager {

    const val PLUGINS_DIR = "plugins"
    const val MANIFEST = "manifest.json"
    const val TOOL_PY = "tool.py"
    const val SNIPPET_TXT = "snippet.txt"
    const val PROMPT_TXT = "prompt.txt"
    const val THEME_JSON = "theme.json"
    const val MAIN_JAVA = "main.java"
    const val CLASSES_DEX = "classes.dex"
    const val API_VERSION = 2
    private const val API_FILE = ".api_version"
    private const val ASSETS_PLUGINS = "plugins"

    val TYPES = listOf("ai_tool", "snippet", "prompt", "theme", "java", "dex")

    /** 各类型的主内容文件（编辑器默认打开它）。dex 是二进制，不可文本编辑，返回 null。 */
    fun contentFile(type: String): String? = when (type) {
        "ai_tool" -> TOOL_PY
        "snippet" -> SNIPPET_TXT
        "prompt" -> PROMPT_TXT
        "theme" -> THEME_JSON
        "java" -> MAIN_JAVA
        "dex" -> null
        else -> null
    }

    @Volatile
    private var ready = false

    /** 兼容性检查（进程内只做一次）：版本不符则重置 plugins 目录并重装内置示例。 */
    @Synchronized
    fun ensureReady(context: Context) {
        if (ready) return
        val dir = File(context.filesDir, PLUGINS_DIR)
        val marker = File(dir, API_FILE)
        val current = marker.runCatching { readText().trim().toInt() }.getOrNull()
        if (current != API_VERSION) {
            dir.deleteRecursively()
            dir.mkdirs()
            marker.writeText(API_VERSION.toString())
            installBuiltinFromAssets(context)
        }
        ready = true
    }

    fun pluginsDir(context: Context): File =
        File(context.filesDir, PLUGINS_DIR).apply { if (!exists()) mkdirs() }

    private fun pluginDir(context: Context, id: String) = File(pluginsDir(context), id)

    /** 读取所有插件（按名称排序），坏 manifest 跳过而非整体失败。 */
    fun list(context: Context): List<PluginManifest> {
        ensureReady(context)
        return pluginsDir(context).listFiles { f -> f.isDirectory && !f.name.startsWith(".") }
            .orEmpty()
            .mapNotNull { dir -> runCatching { parseManifest(File(dir, MANIFEST)) }.getOrNull() }
            .sortedBy { it.name }
    }

    fun get(context: Context, id: String): PluginManifest? =
        runCatching { parseManifest(File(pluginDir(context, id), MANIFEST)) }.getOrNull()

    private fun parseManifest(file: File): PluginManifest {
        val o = JSONObject(file.readText(Charsets.UTF_8))
        val id = o.optString("id").ifBlank { file.parentFile?.name ?: "" }
        require(id.isNotBlank()) { "plugin id is blank" }
        require(TYPES.contains(o.optString("type"))) { "unsupported plugin type" }
        val tool = o.optJSONObject("tool")?.let { t ->
            PluginToolSpec(
                name = t.optString("name"),
                description = t.optString("description"),
                inputSchema = t.optJSONObject("inputSchema") ?: JSONObject(),
            )
        }
        val ui = o.optJSONObject("ui")?.let { u ->
            PluginUiSpec(
                entry = u.optString("entry"),
                mounts = u.optJSONArray("mounts")?.let { arr ->
                    (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
                } ?: emptyList(),
                apiVersion = u.optInt("apiVersion", 3),
            )
        }
        return PluginManifest(
            id = id,
            name = o.optString("name").ifBlank { id },
            type = o.optString("type"),
            version = o.optString("version").ifBlank { "1.0" },
            author = o.optString("author"),
            description = o.optString("description"),
            enabled = o.optBoolean("enabled", true),
            minAppVersion = o.optString("min_app_version"),
            tool = if (o.has("tool")) tool else null,
            permissions = o.optJSONArray("permissions")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            } ?: emptyList(),
            ui = ui,
        )
    }

    private fun manifestJson(m: PluginManifest): JSONObject {
        val o = JSONObject()
            .put("api_version", API_VERSION)
            .put("id", m.id).put("name", m.name).put("type", m.type)
            .put("version", m.version).put("author", m.author)
            .put("description", m.description).put("enabled", m.enabled)
        if (m.minAppVersion.isNotBlank()) o.put("min_app_version", m.minAppVersion)
        m.tool?.let { t ->
            o.put("tool", JSONObject()
                .put("name", t.name).put("description", t.description)
                .put("inputSchema", t.inputSchema))
        }
        m.ui?.let { u ->
            o.put("ui", JSONObject()
                .put("entry", u.entry)
                .put("mounts", org.json.JSONArray(u.mounts))
                .put("apiVersion", u.apiVersion))
        }
        if (m.permissions.isNotEmpty()) {
            o.put("permissions", org.json.JSONArray(m.permissions))
        }
        return o
    }

    private fun writeManifest(context: Context, id: String, m: PluginManifest) {
        val file = File(pluginDir(context, id), MANIFEST)
        file.writeText(manifestJson(m).toString(2), Charsets.UTF_8)
    }

    fun setEnabled(context: Context, id: String, enabled: Boolean) {
        val m = get(context, id) ?: return
        writeManifest(context, id, m.copy(enabled = enabled))
    }

    /** 更新插件元数据（编辑器保存用）。 */
    fun updateMeta(context: Context, m: PluginManifest) {
        if (get(context, m.id) != null) writeManifest(context, m.id, m)
    }

    fun delete(context: Context, id: String): Boolean =
        pluginDir(context, id).deleteRecursively()

    /** 读取插件内的文本文件。 */
    fun readText(context: Context, id: String, name: String): String? {
        val f = File(pluginDir(context, id), name)
        return if (f.exists()) runCatching { f.readText(Charsets.UTF_8) }.getOrNull() else null
    }

    /** 写入插件内的文本文件（编辑器保存用）。 */
    fun writeText(context: Context, id: String, name: String, text: String): Boolean = runCatching {
        val f = File(pluginDir(context, id), safeName(name))
        f.parentFile?.mkdirs()
        f.writeText(text, Charsets.UTF_8)
        true
    }.getOrDefault(false)

    /** 列出插件目录内的文件相对路径（详情/编辑用）。 */
    fun listFiles(context: Context, id: String): List<String> =
        pluginDir(context, id).walkTopDown().filter { it.isFile }
            .map { it.relativeTo(pluginDir(context, id)).path.replace(File.separatorChar, '/') }
            .sorted()
            .toList()

    /** 在设备上新建插件。id 需唯一且合法。 */
    fun create(context: Context, manifest: PluginManifest, files: Map<String, String>): InstallResult {
        if (manifest.id.isBlank() || !manifest.id.matches(Regex("[A-Za-z0-9_.-]+")))
            return InstallResult.Failure("插件 id 只能含字母、数字、点、下划线和连字符")
        if (!TYPES.contains(manifest.type))
            return InstallResult.Failure("不支持的插件类型：${manifest.type}")
        val dest = pluginDir(context, manifest.id)
        if (dest.exists()) return InstallResult.Failure("已存在相同 id 的插件：${manifest.id}")
        val required = contentFile(manifest.type)
        if (required != null && !files.containsKey(required) && manifest.type != "theme")
            return InstallResult.Failure("缺少主文件：$required")
        // DEX 插件含二进制 classes.dex，无法通过文本编辑器创建，只能 zip 导入
        if (manifest.type == "dex")
            return InstallResult.Failure("DEX 界面插件需通过导入 zip 安装（含编译好的 classes.dex），不支持在设备上新建")
        return runCatching {
            dest.mkdirs()
            writeManifest(context, manifest.id, manifest)
            files.forEach { (name, text) ->
                val safe = safeName(name)
                File(dest, safe).apply { parentFile?.mkdirs() }.writeText(text, Charsets.UTF_8)
            }
            InstallResult.Success(manifest)
        }.getOrElse { InstallResult.Failure(it.message ?: "创建失败") }
    }

    /**
     * 从 zip 导入插件。zip 根目录可为插件目录本身，也可包含一个插件目录。
     * 校验：manifest 合法、类型支持、api_version 兼容、版本不降级。带路径穿越防护。
     */
    fun installFromZip(context: Context, uri: Uri): InstallResult {
        val tmp = File(context.cacheDir, "plugin_import_${System.currentTimeMillis()}")
        tmp.mkdirs()
        try {
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "无法读取所选文件" }
                ZipInputStream(input).use { zis ->
                    var entry: ZipEntry?
                    while (zis.nextEntry.also { entry = it } != null) {
                        val e = entry ?: continue
                        if (e.isDirectory) continue
                        val out = File(tmp, safeName(e.name))
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zis.copyTo(it) }
                        zis.closeEntry()
                    }
                }
            }
            val manifestFile = tmp.walkTopDown().filter { it.name == MANIFEST && it.isFile }.firstOrNull()
                ?: return InstallResult.Failure("缺少 $MANIFEST")
            val srcDir = manifestFile.parentFile ?: return InstallResult.Failure("无效的插件目录")
            // api_version 校验
            val raw = JSONObject(manifestFile.readText(Charsets.UTF_8))
            val api = raw.optInt("api_version", 1)
            if (api != API_VERSION)
                return InstallResult.Failure("插件格式版本不兼容（需要 api_version=$API_VERSION）")
            val m = parseManifest(manifestFile)
            val existing = get(context, m.id)
            if (existing != null && !isNewer(m.version, existing.version))
                return InstallResult.Failure("已安装版本不低于待导入版本（${existing.version} → ${m.version}）")
            val required = contentFile(m.type)
            if (required != null && !File(srcDir, required).exists() && m.type != "theme")
                return InstallResult.Failure("缺少主文件：$required")
            if (m.type == "dex") {
                validateDex(srcDir, m)?.let { return InstallResult.Failure(it) }
            }
            val dest = pluginDir(context, m.id)
            if (dest.exists()) dest.deleteRecursively()
            dest.parentFile?.mkdirs()
            if (!srcDir.renameTo(dest)) return InstallResult.Failure("无法写入插件目录")
            return InstallResult.Success(m)
        } catch (e: Exception) {
            return InstallResult.Failure(e.message ?: "无效的插件包")
        } finally {
            tmp.deleteRecursively()
        }
    }

    /** DEX 插件校验：classes.dex 存在且非空、ui.entry 声明、契约版本匹配。返回错误消息或 null。 */
    fun validateDex(dir: File, m: PluginManifest): String? {
        val dex = File(dir, CLASSES_DEX)
        if (!dex.exists()) return "DEX 插件缺少 $CLASSES_DEX"
        if (dex.length() == 0L) return "$CLASSES_DEX 为空"
        val ui = m.ui ?: return "DEX 插件缺少 ui 声明（entry / mounts / apiVersion）"
        if (ui.entry.isBlank()) return "ui.entry 不能为空"
        if (ui.apiVersion != com.renpy.mobile.plugin.dex.DexPluginLoader.CONTRACT_VERSION)
            return "DEX 契约版本不兼容（需要 ${com.renpy.mobile.plugin.dex.DexPluginLoader.CONTRACT_VERSION}，实际 ${ui.apiVersion}）"
        return null
    }

    /** 版本比较：a 是否严格新于 b（简单点分数字段比较）。 */
    private fun isNewer(a: String, b: String): Boolean {
        val pa = a.split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** 把插件打包为 zip 写出到 uri（系统分享/保存）。 */
    fun exportZip(context: Context, id: String, uri: Uri): Boolean = runCatching {
        val dir = pluginDir(context, id)
        require(dir.exists()) { "插件不存在" }
        context.contentResolver.openOutputStream(uri).use { out ->
            requireNotNull(out) { "无法写入目标文件" }
            ZipOutputStream(out).use { zos ->
                dir.walkTopDown().filter { it.isFile }.forEach { f ->
                    val rel = f.relativeTo(dir).path.replace(File.separatorChar, '/')
                    zos.putNextEntry(ZipEntry(rel))
                    f.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
        }
        true
    }.getOrDefault(false)

    /** 一键安装单个内置示例（空态按钮用）。返回是否找到该示例。 */
    fun installBuiltinExample(context: Context, id: String): Boolean {
        val dest = pluginDir(context, id)
        if (dest.exists()) return false
        val src = "$ASSETS_PLUGINS/$id"
        if (context.assets.list(src).isNullOrEmpty()) return false
        dest.mkdirs()
        copyAssetsDir(context, src, dest)
        return runCatching { parseManifest(File(dest, MANIFEST)); true }.getOrDefault(false)
    }

    /** 列出 assets 里可用的内置示例 id（供空态展示）。 */
    fun builtinExampleIds(context: Context): List<String> =
        (context.assets.list(ASSETS_PLUGINS) ?: emptyArray()).toList()

    /** 首次安装：从 assets/plugins/<id>/ 解压内置示例插件。 */
    private fun installBuiltinFromAssets(context: Context) {
        val names = context.assets.list(ASSETS_PLUGINS) ?: return
        for (name in names) {
            runCatching {
                val src = "$ASSETS_PLUGINS/$name"
                if (context.assets.list(src).isNullOrEmpty()) continue
                val dest = File(pluginsDir(context), name)
                if (dest.exists()) continue
                dest.mkdirs()
                copyAssetsDir(context, src, dest)
            }
        }
    }

    private fun copyAssetsDir(context: Context, assetPath: String, dest: File) {
        val items = context.assets.list(assetPath) ?: return
        for (item in items) {
            val child = "$assetPath/$item"
            val out = File(dest, safeName(item))
            if (context.assets.list(child).isNullOrEmpty()) {
                context.assets.open(child).use { input -> out.outputStream().use { input.copyTo(it) } }
            } else {
                out.mkdirs()
                copyAssetsDir(context, child, out)
            }
        }
    }

    /** 防路径穿越：只取相对路径，拒绝 .. 与绝对路径。 */
    private fun safeName(raw: String): String {
        val normalized = raw.replace('\\', '/').trimStart('/')
        val parts = normalized.split('/').filter { it.isNotBlank() && it != "." && it != ".." }
        require(parts.isNotEmpty()) { "非法路径：$raw" }
        return parts.joinToString("/")
    }

    /** 已启用的 AI 工具插件 schema，供 AiToolBridge.listTools 合并。 */
    fun enabledAiToolSchemas(context: Context): List<Triple<String, String, JSONObject>> =
        list(context).mapNotNull { plugin ->
            if (!plugin.enabled || plugin.type != "ai_tool") return@mapNotNull null
            val spec = plugin.tool ?: return@mapNotNull null
            if (spec.name.isBlank()) return@mapNotNull null
            Triple(spec.name, spec.description, spec.inputSchema)
        }

    /** 已启用的 theme 插件配色（#RRGGBB 映射），供编辑器语法高亮覆盖。 */
    fun enabledThemeColors(context: Context): Map<String, String>? {
        val p = list(context).firstOrNull { it.enabled && it.type == "theme" } ?: return null
        val raw = readText(context, p.id, THEME_JSON) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            o.keys().asSequence().associate { k -> k to o.optString(k) }
                .filter { it.value.matches(Regex("#[0-9A-Fa-f]{6}")) }
        }.getOrNull()
    }

    /** 插件根目录绝对路径，传给 Python 端动态加载工具脚本。 */
    fun pluginsPath(context: Context): String = pluginsDir(context).absolutePath
}
