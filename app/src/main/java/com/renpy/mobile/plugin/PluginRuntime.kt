package com.renpy.mobile.plugin

import android.content.Context
import com.renpy.mobile.plugin.dex.DexPluginLoader
import com.renpy.mobile.plugin.java.JavaPluginEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * 插件运行时：统一管理 Java / DEX 插件引擎实例。
 *
 * - Java 插件：每个 id 一个 [JavaPluginEngine]，start/stop/reload。
 * - DEX 插件：交给 [DexPluginLoader] 缓存实例，界面在挂载点按需渲染。
 * - 应用启动时自动拉起已启用且 autoStart 的插件（此处仅 Java，DEX 无后台逻辑）。
 */
object PluginRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val javaEngines = mutableMapOf<String, JavaPluginEngine>()

    /** 取（或建）Java 引擎实例。 */
    fun javaEngine(context: Context, pluginId: String): JavaPluginEngine =
        javaEngines.getOrPut(pluginId) {
            JavaPluginEngine(context, pluginId, scope, onError = { /* UI 通过运行结果展示 */ })
        }

    /** 启动或重载一个 java 插件。 */
    fun startJava(context: Context, pluginId: String): Result<Unit> {
        val engine = javaEngine(context, pluginId)
        return if (engine.isRunning) engine.reload() else engine.start()
    }

    fun stopJava(pluginId: String) {
        javaEngines[pluginId]?.stop()
    }

    fun reloadJava(context: Context, pluginId: String): Result<Unit> =
        javaEngine(context, pluginId).reload()

    fun isJavaRunning(pluginId: String): Boolean =
        javaEngines[pluginId]?.isRunning == true

    /** 删除插件时清运行时缓存。 */
    fun unload(pluginId: String) {
        javaEngines[pluginId]?.stop()
        javaEngines.remove(pluginId)
        DexPluginLoader.unload(pluginId)
    }

    /** 加载 DEX 插件入口。 */
    fun loadDex(context: Context, m: PluginManifest): Result<com.renpy.mobile.plugin.dex.UiPlugin> {
        val ui = m.ui ?: return Result.failure(IllegalStateException("DEX 插件缺少 ui 声明"))
        val dex = File(PluginManager.pluginsDir(context), m.id).let { File(it, PluginManager.CLASSES_DEX) }
        return DexPluginLoader.load(context, m.id, dex, ui.entry)
    }

    /** 应用启动：拉起所有启用的 java 插件（DEX 只做界面渲染，无后台）。 */
    fun startEnabled(context: Context) {
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            PluginManager.list(context)
                .filter { it.enabled && it.type == "java" }
                .forEach { runCatching { startJava(context, it.id) } }
        }
    }
}
