package com.renpy.mobile.plugin.java

import android.content.Context
import bsh.BshMethod
import bsh.Interpreter
import com.renpy.mobile.plugin.PluginManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.lang.reflect.Modifier

/**
 * Java 插件引擎（基于内嵌的 BeanShell 3.0，Apache 2.0）。
 *
 * 与 QFun 同构的机制：
 *  - 每个插件是一个目录，主文件 main.java（Java 语法脚本）；
 *  - source() 解释执行，脚本里定义的方法存进 Interpreter.nameSpace；
 *  - 反射把 [JavaPluginApi] 的 public 方法注册为全局函数，脚本直接调用；
 *  - 事件回调：宿主调用脚本里定义的同名方法（如 onStart / onMenu）；
 *  - start/stop/reload 实现热重载。
 *
 * 与 QFun 的差异：不 hook 任何宿主 App，也不读别人的私有数据；能力一律走 HostBridge，
 * 权限从磁盘 manifest 校验，脚本无法伪造。错误统一捕获，脚本崩溃不影响 App。
 */
class JavaPluginEngine(
    private val context: Context,
    private val pluginId: String,
    private val scope: CoroutineScope,
    private val onError: (String) -> Unit = {},
) {
    @Volatile
    var isRunning: Boolean = false
        private set

    private var interpreter: Interpreter? = null
    private var api: JavaPluginApi? = null

    /** 脚本通过 addItem 注册的菜单项：显示名 -> 回调方法名。 */
    val menuItems: Map<String, String>
        get() = api?.menuItems ?: emptyMap()

    @Synchronized
    fun start(): Result<Unit> = runCatching {
        if (isRunning) stop()
        val dir = PluginManager.pluginsDir(context).let { File(it, pluginId) }
        val script = File(dir, "main.java")
        if (!script.exists()) error("main.java 不存在")

        // 每次启动都用全新解释器，保证 reload 是干净状态。
        val interp = Interpreter()
        val hostApi = JavaPluginApi(context, pluginId, dir, onMenuChanged = {})
        interp.apply {
            set("pluginId", pluginId)
            set("pluginPath", dir.absolutePath)
            // 反射注入 API：只注册白名单里的 public 方法
            val cls = JavaPluginApi::class.java
            JavaPluginApi.SCRIPT_METHODS.forEach { name ->
                cls.methods.firstOrNull { m -> m.name == name && Modifier.isPublic(m.modifiers) }
                    ?.let { m -> nameSpace.setMethod(BshMethod(m, hostApi)) }
            }
            // 解释执行脚本（定义的方法进入 nameSpace）
            source(script.absolutePath)
        }
        interpreter = interp
        api = hostApi
        isRunning = true
        // 脚本可选定义 void onStart()：触发一次
        invokeIfExists("onStart", emptyArray(), emptyArray())
    }.onFailure { e ->
        isRunning = false
        onError("${e.javaClass.simpleName}: ${e.message}")
    }

    @Synchronized
    fun stop() {
        if (!isRunning) return
        runCatching { invokeIfExists("onStop", emptyArray(), emptyArray()) }
        interpreter?.nameSpace?.clear()
        interpreter = null
        api = null
        isRunning = false
    }

    @Synchronized
    fun reload(): Result<Unit> {
        stop()
        return start()
    }

    /** 触发脚本里定义的菜单回调：按方法名调用，参数类型不匹配时跳过。 */
    fun invokeMenu(callback: String, args: Array<Any?>) {
        val interp = interpreter ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val methods = interp.nameSpace.methods.filter { it.name == callback }
                val target = methods.firstOrNull { it.parameterTypes.size == args.size }
                    ?: methods.firstOrNull()
                target?.invoke(args, interp)
            }.onFailure { e ->
                onError("回调 $callback 失败：${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    /** 若脚本定义了同名方法则调用，否则静默跳过（脚本可自由选择实现哪些回调）。 */
    private fun invokeIfExists(name: String, types: Array<Class<*>>, args: Array<Any?>) {
        val interp = interpreter ?: return
        val ns = interp.nameSpace
        if (ns.methodNames.contains(name)) {
            runCatching {
                ns.getMethod(name, types)?.invoke(args, interp)
            }.onFailure { e ->
                onError("$name 失败：${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }
}
