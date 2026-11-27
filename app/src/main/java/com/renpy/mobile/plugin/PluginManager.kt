package com.renpy.mobile.plugin

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/**
 * 插件数据模型。
 *
 * 插件是一个目录：
 *   filesDir/plugins/<id>/
 *     manifest.json   —— 元数据（必需）
 *     tool.py         —— ai_tool 类型：def run(arguments, context) -> dict
 *     snippet.txt     —— snippet 类型：可插入的代码片段
 *     prompt.txt      —— prompt 类型：可复用的提示词
 *     theme.json      —— theme 类型：编辑器配色（预留）
 */
data class PluginManifest(
    val id: String,
    val name: String,
    val type: String,           // ai_tool | snippet | prompt | theme
    val version: String,
    val author: String,
    val description: String,
    val enabled: Boolean,
    val tool: PluginToolSpec?,  // 仅 ai_tool 使用
)

data class PluginToolSpec(
    val name: String,
    val description: String,
    val inputSchema: JSONObject,
)

/**
 * 本地插件管理器：全程设备端，不依赖任何服务器。
 * - 插件以 zip 导入，解压到 filesDir/plugins/<id>/
 * - 启用/禁用写回 manifest.json 的 enabled 字段
 * - AI 工具插件的 schema 由 AiToolBridge 合并进工具清单，执行时由 Python 端动态加载
 */
object PluginManager {

    const val PLUGINS_DIR = "plugins"
    const val MANIFEST = "manifest.json"
    const val TOOL_PY = "tool.py"
    const val SNIPPET_TXT = "snippet.txt"
    const val PROMPT_TXT = "prompt.txt"
    const val THEME_JSON = "theme.json"

    val TYPES = listOf("ai_tool", "snippet", "prompt", "theme")

    fun pluginsDir(context: Context): File =
        File(context.filesDir, PLUGINS_DIR).apply { if (!exists()) mkdirs() }

    private fun pluginDir(context: Context, id: String) = File(pluginsDir(context), id)

    /** 读取所有插件（按名称排序），坏 manifest 跳过而非整体失败。 */
    fun list(context: Context): List<PluginManifest> =
        pluginsDir(context).listFiles { f -> f.isDirectory }
            .orEmpty()
            .mapNotNull { dir -> runCatching { parseManifest(File(dir, MANIFEST)) }.getOrNull() }
            .sortedBy { it.name }

    fun get(context: Context, id: String): PluginManifest? =
        runCatching { parseManifest(File(pluginDir(context, id), MANIFEST)) }.getOrNull()

    private fun parseManifest(file: File): PluginManifest {
        val o = JSONObject(file.readText(Charsets.UTF_8))
        val id = o.optString("id").ifBlank { file.parentFile?.name ?: "" }
        require(id.isNotBlank()) { "plugin id is blank" }
        val tool = o.optJSONObject("tool")?.let { t ->
            PluginToolSpec(
                name = t.optString("name"),
                description = t.optString("description"),
                inputSchema = t.optJSONObject("inputSchema") ?: JSONObject(),
            )
        }
        return PluginManifest(
            id = id,
            name = o.optString("name").ifBlank { id },
            type = o.optString("type").ifBlank { "snippet" },
            version = o.optString("version").ifBlank { "1.0" },
            author = o.optString("author"),
            description = o.optString("description"),
            enabled = o.optBoolean("enabled", true),
            tool = if (o.has("tool")) tool else null,
        )
    }

    /** 写回 manifest（保留未知字段，仅覆盖已知字段）。 */
    private fun writeManifest(context: Context, id: String, m: PluginManifest) {
        val file = File(pluginDir(context, id), MANIFEST)
        val o = if (file.exists()) runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrNull() ?: JSONObject()
                else JSONObject()
        o.put("id", m.id).put("name", m.name).put("type", m.type)
            .put("version", m.version).put("author", m.author)
            .put("description", m.description).put("enabled", m.enabled)
        m.tool?.let { t ->
            o.put("tool", JSONObject().put("name", t.name).put("description", t.description)
                .put("inputSchema", t.inputSchema))
        }
        file.writeText(o.toString(2), Charsets.UTF_8)
    }

    fun setEnabled(context: Context, id: String, enabled: Boolean) {
        val m = get(context, id) ?: return
        writeManifest(context, id, m.copy(enabled = enabled))
    }

    fun delete(context: Context, id: String): Boolean =
        pluginDir(context, id).deleteRecursively()

    /** 读取插件内的文本文件（snippet.txt / prompt.txt 等）。 */
    fun readText(context: Context, id: String, name: String): String? {
        val f = File(pluginDir(context, id), name)
        return if (f.exists()) runCatching { f.readText(Charsets.UTF_8) }.getOrNull() else null
    }

    /**
     * 从 zip 导入插件。zip 根目录可为插件目录本身，也可包含一个插件目录。
     * 校验：必须含 manifest.json 且有合法 id/name。带路径穿越防护。
     * @return 导入后的插件元数据
     */
    fun installFromZip(context: Context, uri: Uri): PluginManifest {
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
                        val safe = safeName(e.name)
                        val out = File(tmp, safe)
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zis.copyTo(it) }
                        zis.closeEntry()
                    }
                }
            }
            // 找到 manifest.json 所在目录
            val manifest = tmp.walkTopDown().filter { it.name == MANIFEST && it.isFile }.firstOrNull()
                ?: throw IllegalArgumentException("缺少 $MANIFEST")
            val srcDir = manifest.parentFile ?: throw IllegalArgumentException("无效的插件目录")
            val m = parseManifest(manifest)
            require(TYPES.contains(m.type)) { "不支持的插件类型：${m.type}" }
            val dest = pluginDir(context, m.id)
            if (dest.exists()) dest.deleteRecursively()
            dest.parentFile?.mkdirs()
            require(srcDir.renameTo(dest)) { "无法写入插件目录" }
            return m
        } finally {
            tmp.deleteRecursively()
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

    /** 插件根目录绝对路径，传给 Python 端动态加载工具脚本。 */
    fun pluginsPath(context: Context): String = pluginsDir(context).absolutePath
}
