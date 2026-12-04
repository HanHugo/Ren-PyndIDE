package com.renpy.mobile.plugin.java

import android.content.Context
import com.renpy.mobile.plugin.HostBridge
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Java 插件宿主 API —— 注入到 BeanShell 命名空间，脚本里可直接当全局函数调用。
 *
 * 设计参考 QFun 的 PluginMethod（Apache 2.0）：把宿主能力用一个普通类的 public 方法暴露，
 * 引擎启动时反射注册为 BeanShell 方法。区别：Ren'PyndIDE 的能力统一走 HostBridge，
 * 权限由 HostBridge 按插件 id 从磁盘 manifest 校验，脚本无法伪造。
 *
 * 每个方法返回 JSONObject / JSONArray / 基础类型，脚本里可直接 .getString("x")。
 * 所有方法内部捕获异常并返回结构化 {ok:false, error}，绝不让脚本崩溃拖垮宿主。
 */
class JavaPluginApi(
    private val context: Context,
    private val pluginId: String,
    private val pluginDir: File,
    private val onMenuChanged: () -> Unit,
) {
    /** 脚本通过 addItem 注册的菜单项：显示名 -> 回调方法名。 */
    val menuItems = linkedMapOf<String, String>()

    // ---- 底层能力（统一走 HostBridge，权限自动校验）----

    fun appInfo(): JSONObject = call("app_info")

    fun sdkStatus(): JSONObject = call("sdk_status")

    fun listProjects(): JSONObject = call("list_projects")

    fun listFiles(path: String): JSONObject = call("list_files", mapOf("path" to path))

    fun readFile(path: String): JSONObject = call("read_file", mapOf("path" to path))

    fun writeFile(path: String, content: String): JSONObject =
        call("write_file", mapOf("path" to path, "content" to content))

    fun buildProject(): JSONObject = call("build_project")

    fun buildApk(appName: String, packageName: String): JSONObject =
        call("build_apk", mapOf("app_name" to appName, "package_name" to packageName))

    fun signingKeys(): JSONObject = call("signing_keys")

    fun installSdk(): JSONObject = call("install_sdk")

    fun termuxCommand(script: String): JSONObject =
        call("termux_command", mapOf("script" to script))

    fun shizukuStatus(): JSONObject = call("shizuku_status")

    fun shizukuCommand(script: String): JSONObject =
        call("shizuku_command", mapOf("script" to script))

    fun callLlm(prompt: String): JSONObject = call("call_llm", mapOf("prompt" to prompt))

    fun showMessage(message: String): JSONObject =
        call("show_message", mapOf("text" to message))

    fun openUrl(url: String): JSONObject = call("open_url", mapOf("url" to url))

    fun shareText(text: String): JSONObject = call("share_text", mapOf("text" to text))

    /** 通用能力调用：脚本可调任意注册能力（仍受权限约束）。 */
    fun hostCall(capability: String, args: JSONObject): JSONObject =
        callRaw(capability, args)

    // ---- 脚本辅助 ----

    /** 写插件私有目录下的日志（追加）。 */
    fun log(message: String, fileName: String) {
        runCatching {
            File(pluginDir, fileName.ifBlank { "log.txt" })
                .appendText(message + "\n", Charsets.UTF_8)
        }
    }

    /** 读插件自己 config 目录里的配置值。 */
    fun getConfig(configName: String, key: String, defaultValue: String): String = runCatching {
        val f = File(File(pluginDir, "config"), "$configName.json")
        if (!f.exists()) return defaultValue
        val obj = JSONObject(f.readText(Charsets.UTF_8))
        obj.optString(key, defaultValue)
    }.getOrDefault(defaultValue)

    /** 写插件自己 config 目录里的配置值。 */
    fun setConfig(configName: String, key: String, value: String) {
        runCatching {
            val dir = File(pluginDir, "config").apply { mkdirs() }
            val f = File(dir, "$configName.json")
            val obj = if (f.exists()) JSONObject(f.readText(Charsets.UTF_8)) else JSONObject()
            obj.put(key, value)
            f.writeText(obj.toString(), Charsets.UTF_8)
        }
    }

    /** 注册一个菜单项：脚本定义同名回调方法即可（3 参或 4 参）。 */
    fun addItem(name: String, callback: String) {
        menuItems[name] = callback
        onMenuChanged()
    }

    /** 插件私有目录绝对路径。 */
    fun pluginPath(): String = pluginDir.absolutePath

    /** 当前插件 id。 */
    fun pluginId(): String = pluginId

    // ---- 内部 ----

    private fun call(capability: String, args: Map<String, Any?> = emptyMap()): JSONObject {
        val o = JSONObject()
        args.forEach { (k, v) -> o.put(k, v) }
        return callRaw(capability, o)
    }

    private fun callRaw(capability: String, args: JSONObject): JSONObject = runCatching {
        val req = JSONObject()
            .put("capability", capability)
            .put("args", args)
            .put("plugin_id", pluginId)
            .put("project_root", HostBridge.currentProjectRoot(context))
        HostBridge.dispatch(context, req)
    }.getOrElse { e ->
        JSONObject().put("ok", false)
            .put("error", "${e.javaClass.simpleName}: ${e.message}")
    }

    companion object {
        /** 供引擎反射注册：只暴露这些 public 方法给脚本，避免把 internal 辅助也注入。 */
        val SCRIPT_METHODS: List<String> = listOf(
            "appInfo", "sdkStatus", "listProjects", "listFiles", "readFile", "writeFile",
            "buildProject", "buildApk", "signingKeys", "installSdk", "termuxCommand",
            "shizukuStatus", "shizukuCommand", "callLlm", "showMessage", "openUrl",
            "shareText", "hostCall", "log", "getConfig", "setConfig", "addItem",
            "pluginPath", "pluginId",
        )
    }
}

/** 保留：供脚本构造 JSON 参数（BeanShell 里可 new JSONArray().put(...)）。 */
typealias JsonArray = JSONArray
