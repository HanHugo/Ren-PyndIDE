package com.renpy.mobile.plugin.dex

import android.content.Context
import dalvik.system.InMemoryDexClassLoader
import java.io.File
import java.nio.ByteBuffer

/**
 * DEX 插件加载器。
 *
 * 用 InMemoryDexClassLoader 从内存加载插件 dex，parent 设为宿主 classloader——
 * 因此插件能引用宿主已有的 UiPlugin/PluginHost 契约类与整套 Compose/Material3 运行时，
 * 插件里写的 @Composable 就是原生 Compose，没有任何自定义 DSL 限制。
 */
object DexPluginLoader {

    /** 契约版本。插件 manifest 的 ui.apiVersion 必须等于此值，否则拒绝加载。 */
    const val CONTRACT_VERSION = 3

    private data class Loaded(val plugin: UiPlugin, val loader: ClassLoader)

    /** 每个插件一个缓存实例，reload 时清除。 */
    private val cache = mutableMapOf<String, Loaded>()

    /**
     * 加载插件 dex 并实例化 UiPlugin。
     * @param dexFile 插件目录下的 classes.dex
     * @param entry 契约实现类的全限定名（manifest.ui.entry）
     */
    fun load(context: Context, pluginId: String, dexFile: File, entry: String): Result<UiPlugin> = runCatching {
        cache[pluginId]?.let { return@runCatching it.plugin }
        if (!dexFile.exists()) error("classes.dex 不存在")
        val bytes = dexFile.readBytes()
        if (bytes.isEmpty()) error("classes.dex 为空")
        val parent = context.classLoader
        val loader = InMemoryDexClassLoader(ByteBuffer.wrap(bytes), parent)
        val cls = loader.loadClass(entry)
        if (!UiPlugin::class.java.isAssignableFrom(cls))
            error("入口类 $entry 未实现 UiPlugin 接口")
        val plugin = cls.getDeclaredConstructor().newInstance() as UiPlugin
        cache[pluginId] = Loaded(plugin, loader)
        plugin
    }.onFailure { e ->
        cache.remove(pluginId)
    }

    /** 热重载：清缓存并重新加载。 */
    fun reload(context: Context, pluginId: String, dexFile: File, entry: String): Result<UiPlugin> {
        cache.remove(pluginId)
        return load(context, pluginId, dexFile, entry)
    }

    fun unload(pluginId: String) {
        cache.remove(pluginId)
    }

    fun isLoaded(pluginId: String): Boolean = cache.containsKey(pluginId)
}
