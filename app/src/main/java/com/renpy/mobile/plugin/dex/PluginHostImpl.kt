package com.renpy.mobile.plugin.dex

import android.content.Context
import android.widget.Toast
import com.renpy.mobile.plugin.HostBridge
import com.renpy.mobile.plugin.PluginManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * [PluginHost] 的宿主实现。DEX 插件只拿到这个接口，不拿到 Context 或任意文件访问权；
 * 所有能力经 HostBridge 统一校验权限，文件类能力走路径白名单。
 */
class PluginHostImpl(
    private val context: Context,
    override val pluginId: String,
    private val onClosePanel: () -> Unit = {},
) : PluginHost {

    override suspend fun call(capability: String, args: JSONObject): JSONObject =
        withContext(Dispatchers.IO) {
            runCatching {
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
        }

    override fun toast(message: String) {
        Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
    }

    override fun closePanel() = onClosePanel()

    override fun dataDir(context: Context): String =
        File(PluginManager.pluginsDir(context), pluginId).absolutePath
}
