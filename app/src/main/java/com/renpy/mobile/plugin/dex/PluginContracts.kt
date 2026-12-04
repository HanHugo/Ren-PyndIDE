package com.renpy.mobile.plugin.dex

import android.content.Context
import androidx.compose.runtime.Composable
import org.json.JSONObject

/**
 * DEX 插件契约（apiVersion 3）。
 *
 * 插件作者实现一个 [UiPlugin] 接口，编译成 dex 后由宿主动态加载。接口本身随宿主 app
 * 提供（插件 compileOnly 依赖），因此插件与宿主共享同一份 Compose 运行时与 MaterialTheme，
 * 插件里写的 @Composable 与 app 内原生界面完全一致。
 *
 * 这是"高自由度界面插件"的核心：宿主只给契约和 [PluginHost] 能力入口，
 * 界面长什么样、状态怎么管、用什么动画，全部由插件自己写，宿主不限制。
 */

/** 插件可挂载的扩展点。 */
enum class MountPoint {
    /** 独立面板页：插件拥有整页空间，适合复杂工具。 */
    STANDALONE,
    /** 主页快捷卡片：插在主页的可交互卡片。 */
    HOME_CARD,
}

/**
 * 插件入口：插件 dex 里必须有且仅有一个类实现此接口，并在 manifest 的 ui.entry 里写全限定类名。
 */
interface UiPlugin {
    /** 插件显示名（可与 manifest 的 name 不同）。 */
    val title: String
    /** 该插件声明支持的挂载点。 */
    val mounts: List<MountPoint>
    /** 插件界面。宿主在对应挂载点调用此 Composable。 */
    @Composable
    fun Content(host: PluginHost)
}

/**
 * 宿主提供给插件的能力入口。所有底层能力统一经此调用，权限按插件 id 校验。
 * 插件拿不到 Context、拿不到文件系统的任意访问权——只能走这里的方法。
 */
interface PluginHost {
    /** 插件 id。 */
    val pluginId: String

    /**
     * 调用宿主能力（app_info / sdk_status / build_apk / ...）。
     * 返回 HostBridge 的结构化结果 {ok, result/error}；权限不足时 ok=false。
     * 这是 suspend，插件里用 rememberCoroutineScope + launch 调用。
     */
    suspend fun call(capability: String, args: JSONObject = JSONObject()): JSONObject

    /** 便捷：显示一条 Toast 消息。 */
    fun toast(message: String)

    /** 关闭当前独立面板页（STANDALONE 挂载点下有效）。 */
    fun closePanel()

    /** 插件私有数据目录（可读写自己的文件，不与其他插件共享）。 */
    fun dataDir(context: Context): String
}
