package com.renpy.mobile.plugin

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.renpy.mobile.ai.AiConfig
import com.renpy.mobile.ai.LlmClient
import com.renpy.mobile.engine.ApkBuilder
import com.renpy.mobile.engine.EngineBridge
import com.renpy.mobile.installer.SdkDownloadService
import com.renpy.mobile.engine.SigningKeys
import com.renpy.mobile.installer.BuildToolchainInstaller
import com.renpy.mobile.project.ProjectInfo
import com.renpy.mobile.project.ProjectManager
import com.renpy.mobile.termux.TermuxBootstrap
import com.renpy.mobile.termux.TermuxSessionManager
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Host 能力桥：让 ai_tool 插件的 tool.py 能调用 App 的底层原生能力。
 *
 * 背景：插件脚本跑在独立子进程（app_process + 内置 CPython），没有 Android Context，
 * 只能靠文件协议与主进程通信。本类注册一组"能力"(capability)，由插件通过
 * `context["host"].call(name, **kwargs)` 请求，主进程在 AiToolBridge 的轮询循环里
 * 检测请求、执行能力、写回结果，形成心跳桥接——不新开进程、不破坏现有隔离模型。
 *
 * 安全：
 * - 每个能力映射到一个权限；插件 manifest 的 permissions 必须包含该权限或 "*"。
 *   app_info / sdk_status 为公开能力（无需声明）。
 * - 权限从磁盘上的真实 manifest 读取，不信任脚本自报，避免伪造。
 * - 文件类能力走路径白名单（项目根 / filesDir / cacheDir / 公共文档目录），
 *   用 canonicalPath 前缀比对，阻断 ../ 穿越。
 *
 * 说明：run_project 在设备端无对应实现（运行/预览工具组已下线），如实返回说明，
 * 不伪造能力；install_sdk 为异步触发（下载服务在后台），返回已启动状态。
 */
object HostBridge {

    /**
     * 当前打开的项目根目录，由 MainActivity 在打开/切换项目时更新。
     * 供宿主内直接执行的插件（Java/DEX）作为文件与编译类能力的默认项目路径；
     * Python 工具插件仍通过 args 显式携带 project_root，不受此影响。
     */
    @Volatile
    var currentProjectRoot: String = ""

    /** 取当前项目根：优先内存态，退化到公共文档目录下的旧值由调用方自行处理。 */
    fun currentProjectRoot(context: android.content.Context): String = currentProjectRoot

    // 能力 → 所需权限（null = 公开能力，任何插件可调用）
    private val CAPABILITY_PERMISSION: Map<String, String?> = mapOf(
        "app_info" to null,
        "sdk_status" to null,
        "list_projects" to "project.read",
        "list_files" to "file.read",
        "read_file" to "file.read",
        "write_file" to "file.write",
        "build_project" to "project.build",
        "build_apk" to "project.build",
        "run_project" to "project.build",
        "show_message" to "ui",
        "open_url" to "ui",
        "share_text" to "ui",
        "signing_keys" to "signing.read",
        "install_sdk" to "sdk.install",
        "termux_command" to "termux.exec",
        "shizuku_status" to "shizuku.use",
        "shizuku_command" to "shizuku.use",
        "call_llm" to "ai.call",
    )

    /** 供插件页展示的能力清单（名称 → 所需权限，"public" 表示公开）。 */
    fun capabilityListing(): List<Pair<String, String>> =
        CAPABILITY_PERMISSION.toList().sortedBy { it.first }
            .map { (name, perm) -> name to (perm ?: "public") }

    /** 供插件编辑器勾选的权限清单。 */
    val ALL_PERMISSIONS = listOf(
        "project.read", "file.read", "file.write", "project.build", "ui",
        "signing.read", "sdk.install", "termux.exec", "shizuku.use", "ai.call", "*",
    )

    private fun ok(value: JSONObject) = JSONObject().put("ok", true).put("result", value)
    private fun fail(msg: String) = JSONObject().put("ok", false).put("error", msg)

    /**
     * 执行一次能力。request 顶层字段：capability, args, plugin_id, project_root。
     * 运行在调用方线程（AiToolBridge 的 IO 轮询线程）；suspend 能力用 runBlocking 驱动。
     */
    fun dispatch(context: Context, request: JSONObject): JSONObject {
        val capability = request.optString("capability")
        val args = request.optJSONObject("args") ?: JSONObject()
        val pluginId = request.optString("plugin_id")
        val projectRoot = request.optString("project_root")

        if (!CAPABILITY_PERMISSION.containsKey(capability))
            return fail("未知能力：$capability")
        val required = CAPABILITY_PERMISSION[capability] // null = 公开能力
        // 权限从磁盘真实 manifest 读取，不信脚本自报
        val granted = PluginManager.get(context, pluginId)?.permissions.orEmpty()
        if (required != null && "*" !in granted && required !in granted) {
            return fail("权限不足：需要 [$required]，插件未声明")
        }

        return try {
            when (capability) {
                "app_info" -> appInfo(context)
                "sdk_status" -> sdkStatus(context)
                "list_projects" -> listProjects(context)
                "list_files" -> listFiles(context, projectRoot, args)
                "read_file" -> readFile(context, projectRoot, args)
                "write_file" -> writeFile(context, projectRoot, args)
                "build_project" -> buildProject(context, projectRoot, args)
                "build_apk" -> buildApk(context, projectRoot, args)
                "run_project" -> ok(JSONObject()
                    .put("supported", false)
                    .put("message", "设备端不提供独立运行/预览进程（相关工具已下线）。可调用 build_apk 打包安装，或用 termux_command 启动自己的预览。"))
                "show_message" -> showMessage(context, args)
                "open_url" -> openUrl(context, args)
                "share_text" -> shareText(context, args)
                "signing_keys" -> signingKeys(context)
                "install_sdk" -> installSdk(context)
                "termux_command" -> termuxCommand(context, args)
                "shizuku_status" -> shizukuStatus()
                "shizuku_command" -> shizukuCommand(args)
                "call_llm" -> callLlm(context, args)
                else -> fail("未知能力：$capability")
            }
        } catch (e: Throwable) {
            fail("${e.javaClass.simpleName}: ${e.message}")
        }
    }

    // ------------------------------------------------------------------
    // 公开能力
    // ------------------------------------------------------------------
    private fun appInfo(context: Context): JSONObject {
        val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
        return ok(JSONObject()
            .put("version", pkg.versionName ?: "")
            .put("versionCode", if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P)
                pkg.longVersionCode else @Suppress("DEPRECATION") pkg.versionCode.toLong())
            .put("package", context.packageName)
            .put("abi", android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown")
            .put("api", android.os.Build.VERSION.SDK_INT))
    }

    private fun sdkStatus(context: Context) = ok(JSONObject()
        .put("sdkInstalled", EngineBridge.sdkBase(context) != null)
        .put("engineInstalled", EngineBridge.engineSoPath(context) != null)
        .put("toolchainInstalled", BuildToolchainInstaller.isInstalled())
        .put("termuxInstalled", TermuxBootstrap.isInstalled(context))
        .put("sdkPath", EngineBridge.sdkBase(context)?.absolutePath ?: ""))

    // ------------------------------------------------------------------
    // 项目 / 文件（路径白名单）
    // ------------------------------------------------------------------
    private fun listProjects(context: Context): JSONObject {
        val arr = JSONArray()
        ProjectManager.listProjects(context).forEach { p ->
            arr.put(JSONObject().put("name", p.name).put("path", p.path)
                .put("lastOpenedAt", p.lastOpenedAt))
        }
        return ok(JSONObject().put("projects", arr))
    }

    private fun allowedFile(context: Context, projectRoot: String, raw: String): File? {
        if (raw.isBlank()) return null
        val f = if (File(raw).isAbsolute) File(raw) else File(projectRoot, raw)
        val canon = f.canonicalPath
        val roots = listOfNotNull(
            projectRoot.takeIf { it.isNotBlank() },
            context.filesDir.absolutePath,
            context.cacheDir.absolutePath,
            SigningKeys.dir().absolutePath,
        ).map { runCatching { File(it).canonicalPath }.getOrNull() }
        val inside = roots.any { r -> r != null && (canon == r || canon.startsWith(r + File.separator)) }
        return if (inside) f else null
    }

    private fun listFiles(context: Context, projectRoot: String, args: JSONObject): JSONObject {
        val dir = allowedFile(context, projectRoot, args.optString("path", "."))
            ?: return fail("路径不在允许范围内")
        if (!dir.isDirectory) return fail("不是目录：${dir.name}")
        val arr = JSONArray()
        dir.walkTopDown().maxDepth(args.optInt("depth", 2))
            .filter { it.isFile }.forEach { arr.put(it.relativeTo(dir).path.replace(File.separatorChar, '/')) }
        return ok(JSONObject().put("path", dir.absolutePath).put("files", arr))
    }

    private fun readFile(context: Context, projectRoot: String, args: JSONObject): JSONObject {
        val f = allowedFile(context, projectRoot, args.optString("path"))
            ?: return fail("路径不在允许范围内")
        if (!f.isFile) return fail("文件不存在：${f.name}")
        val max = args.optInt("max_chars", 20000)
        val text = f.readText(Charsets.UTF_8)
        return ok(JSONObject().put("path", f.absolutePath)
            .put("content", if (text.length > max) text.take(max) + "\n…(已截断)" else text)
            .put("truncated", text.length > max))
    }

    private fun writeFile(context: Context, projectRoot: String, args: JSONObject): JSONObject {
        val f = allowedFile(context, projectRoot, args.optString("path"))
            ?: return fail("路径不在允许范围内")
        if (f.name == "manifest.json" || f.name == ".api_version")
            return fail("不允许改写插件元数据文件")
        f.parentFile?.mkdirs()
        f.writeText(args.optString("content"), Charsets.UTF_8)
        return ok(JSONObject().put("path", f.absolutePath).put("written", true))
    }

    // ------------------------------------------------------------------
    // 编译 / 打包（suspend → runBlocking，本方法已运行在 IO 线程）
    // ------------------------------------------------------------------
    private fun buildProject(context: Context, projectRoot: String, args: JSONObject): JSONObject {
        val root = args.optString("project").takeIf { it.isNotBlank() } ?: projectRoot
        if (root.isBlank()) return fail("没有打开的项目")
        val project = ProjectInfo(
            name = File(root).name, path = root, template = "", createdAt = 0L,
        )
        val logs = StringBuilder()
        val result = runBlocking {
            EngineBridge.compile(context, project,
                onLog = { _, msg -> if (logs.length < 4000) logs.appendLine(msg) },
                onProgress = { _, _, _, _ -> })
        }
        return ok(JSONObject()
            .put("success", result.success)
            .put("message", result.message)
            .put("rpycCount", result.rpycCount)
            .put("log", logs.toString()))
    }

    private fun buildApk(context: Context, projectRoot: String, args: JSONObject): JSONObject {
        val root = args.optString("project").takeIf { it.isNotBlank() } ?: projectRoot
        if (root.isBlank()) return fail("没有打开的项目")
        val project = ProjectInfo(
            name = File(root).name, path = root, template = "", createdAt = 0L,
        )
        val cfg = ApkBuilder.BuildConfig(
            packageName = args.optString("package_name").ifBlank { "com.renpy.game" },
            appName = args.optString("app_name").ifBlank { File(root).name },
            version = args.optString("version").ifBlank { "1.0" },
            signingMode = args.optString("signing_mode").ifBlank { "auto" },
            keystorePath = args.optString("keystore_path"),
            keyAlias = args.optString("key_alias").ifBlank { "android" },
            storePassword = args.optString("store_password").ifBlank { "android" },
            keyPassword = args.optString("key_password").ifBlank { "android" },
        )
        val logs = StringBuilder()
        val result = runBlocking {
            ApkBuilder.build(context, project, cfg,
                onLog = { if (logs.length < 4000) logs.appendLine(it) },
                onProgress = { _, _ -> })
        }
        return ok(JSONObject()
            .put("success", result.success)
            .put("message", result.message)
            .put("apkPath", result.apkPath ?: JSONObject.NULL)
            .put("log", logs.toString()))
    }

    // ------------------------------------------------------------------
    // 系统交互
    // ------------------------------------------------------------------
    private fun showMessage(context: Context, args: JSONObject): JSONObject {
        val text = args.optString("text")
        if (text.isBlank()) return fail("text 不能为空")
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
        }
        return ok(JSONObject().put("shown", true))
    }

    private fun openUrl(context: Context, args: JSONObject): JSONObject {
        val url = args.optString("url")
        if (url.isBlank()) return fail("url 不能为空")
        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return ok(JSONObject().put("opened", url))
    }

    private fun shareText(context: Context, args: JSONObject): JSONObject {
        val text = args.optString("text")
        if (text.isBlank()) return fail("text 不能为空")
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return ok(JSONObject().put("shared", true))
    }

    // ------------------------------------------------------------------
    // 签名 / SDK / Termux / AI
    // ------------------------------------------------------------------
    private fun signingKeys(context: Context): JSONObject {
        val arr = JSONArray()
        SigningKeys.list().forEach { arr.put(it.name) }
        return ok(JSONObject().put("keys", arr).put("dir", SigningKeys.dir().absolutePath))
    }

    private fun installSdk(context: Context): JSONObject {
        SdkDownloadService.start(context)
        return ok(JSONObject()
            .put("started", true)
            .put("message", "SDK 下载服务已在后台启动，进度见 SDK 管理器"))
    }

    private fun termuxCommand(context: Context, args: JSONObject): JSONObject {
        if (!TermuxBootstrap.isInstalled(context)) return fail("Termux 环境未安装")
        val script = args.optString("script")
        if (script.isBlank()) return fail("script 不能为空")
        val log = File(context.cacheDir, "host-termux.log")
        val code = runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            TermuxSessionManager(context).execBackground(script, log)
        }
        val output = if (log.exists()) {
            val t = log.readText(Charsets.UTF_8)
            if (t.length > 8000) t.takeLast(8000) else t
        } else ""
        return ok(JSONObject().put("exitCode", code).put("output", output))
    }

    private fun shizukuStatus(): JSONObject {
        val s = com.renpy.mobile.shizuku.ShizukuManager.status()
        return ok(JSONObject()
            .put("available", s.available)
            .put("authorized", s.authorized)
            .put("uid", s.uid)
            .put("isRoot", s.isRoot)
            .put("version", s.version)
            .put("message", s.message))
    }

    private fun shizukuCommand(args: JSONObject): JSONObject {
        val script = args.optString("script")
        if (script.isBlank()) return fail("script 不能为空")
        val timeoutMs = args.optLong("timeoutMs", 60_000L).coerceIn(1_000L, 15 * 60_000L)
        val r = com.renpy.mobile.shizuku.ShizukuManager.exec(script, timeoutMs)
        return ok(JSONObject()
            .put("ok", r.ok)
            .put("exitCode", r.exitCode)
            .put("output", r.output)
            .put("error", r.error ?: JSONObject.NULL))
    }

    private fun callLlm(context: Context, args: JSONObject): JSONObject {
        val prompt = args.optString("prompt")
        if (prompt.isBlank()) return fail("prompt 不能为空")
        val cfg = AiConfig.load(context)
        if (!cfg.enabled || cfg.apiKey.isBlank() || cfg.baseUrl.isBlank())
            return fail("未配置可用的 AI 服务商")
        val messages = listOf(LlmClient.Message(role = "user", content = prompt))
        val sb = StringBuilder()
        runBlocking {
            LlmClient.chatStream(cfg, messages, emptyList(), onEvent = { ev ->
                if (ev is LlmClient.StreamEvent.TextDelta && sb.length < 20000) sb.append(ev.text)
            })
        }
        return ok(JSONObject().put("text", sb.toString()))
    }

}
