package com.renpy.mobile.core.kernel

/**
 * 内部功能模块描述符（随 App 编译交付的官方模块，不是第三方代码插件）。
 */
data class ModuleDescriptor(
    val id: String,
    val version: Int = 1,
    val dependencies: Set<String> = emptySet(),
    val capabilities: Set<String> = emptySet(),
)

interface IdeModule {
    val descriptor: ModuleDescriptor
    fun onLoad(ctx: ModuleContext)
    fun onUnload() {}
}

data class ModuleContext(
    val services: ServiceHub,
    val events: EventBus,
    val gateway: ToolGateway,
    val diagnostics: DiagnosticBus,
)

/**
 * 微内核模块注册与生命周期管理。
 * - 启动顺序按依赖关系做拓扑排序；缺失依赖或循环依赖明确报错；
 * - 启动中途失败时自动逆序卸载已启动模块（回滚），不留半启动状态；
 * - 停止时严格按依赖逆序卸载。
 */
class ModuleRegistry(private val ctx: ModuleContext) {

    private val modules = LinkedHashMap<String, IdeModule>()
    private val loadedOrder = mutableListOf<IdeModule>()
    @Volatile var started: Boolean = false
        private set

    @Synchronized
    fun register(module: IdeModule) {
        val id = module.descriptor.id.trim()
        require(id.isNotEmpty()) { "模块 id 不能为空" }
        require(!modules.containsKey(id)) { "模块重复注册：$id" }
        modules[id] = module
    }

    fun loadedIds(): List<String> = synchronized(loadedOrder) { loadedOrder.map { it.descriptor.id } }

    @Synchronized
    fun start() {
        check(!started) { "ModuleRegistry 已经启动，请勿重复 start" }
        val order = resolveTopologicalOrder()
        val justLoaded = mutableListOf<IdeModule>()
        try {
            for (m in order) {
                m.onLoad(ctx)
                justLoaded.add(m)
            }
        } catch (e: Throwable) {
            // 回滚本次已加载的模块，保持内核干净
            for (m in justLoaded.asReversed()) {
                try { m.onUnload() } catch (_: Throwable) {}
            }
            ctx.diagnostics.error("Kernel", "模块启动失败，已回滚已加载模块", e)
            throw IllegalStateException("模块启动失败并已回滚：${e.message}", e)
        }
        synchronized(loadedOrder) {
            loadedOrder.clear()
            loadedOrder.addAll(justLoaded)
        }
        started = true
        ctx.diagnostics.info("Kernel", "内核模块全部启动：${order.joinToString { it.descriptor.id }}")
    }

    @Synchronized
    fun stop() {
        if (!started) return
        val toStop = synchronized(loadedOrder) {
            val copy = loadedOrder.toList()
            loadedOrder.clear()
            copy
        }
        for (m in toStop.asReversed()) {
            try {
                m.onUnload()
            } catch (e: Throwable) {
                ctx.diagnostics.warn("Kernel", "模块卸载异常：${m.descriptor.id}", e.message)
            }
        }
        started = false
    }

    private fun resolveTopologicalOrder(): List<IdeModule> {
        val state = HashMap<String, Int>() // 1=访问中 2=已完成
        val result = ArrayList<IdeModule>()
        val path = ArrayList<String>()

        fun visit(id: String) {
            when (state[id]) {
                2 -> return
                1 -> throw IllegalStateException("模块循环依赖：${(path + id).joinToString(" -> ")}")
            }
            val m = modules[id] ?: throw IllegalStateException("未找到模块：$id")
            state[id] = 1
            path.add(id)
            for (dep in m.descriptor.dependencies.sorted()) {
                if (!modules.containsKey(dep)) {
                    throw IllegalStateException("模块 '$id' 依赖未注册的模块 '$dep'")
                }
                visit(dep)
            }
            path.removeAt(path.lastIndex)
            state[id] = 2
            result.add(m)
        }

        for (id in modules.keys.toList().sorted()) visit(id)
        return result
    }
}
