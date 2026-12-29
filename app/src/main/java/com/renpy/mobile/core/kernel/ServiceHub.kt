package com.renpy.mobile.core.kernel

/**
 * 强类型服务键：以类型 T 和名字唯一标识一项服务，避免字符串 key 配错类型强转崩溃。
 */
class ServiceKey<T : Any>(val name: String) {
    override fun toString(): String = "ServiceKey($name)"
}

class ServiceNotAvailableException(message: String) : IllegalStateException(message)

/**
 * 微内核服务注册表。
 * 模块只通过接口类型获取能力，不直接持有或 new 其他模块的实现类。
 */
class ServiceHub {
    private val entries = LinkedHashMap<String, Any>()

    @Synchronized
    fun <T : Any> register(key: ServiceKey<T>, service: T, replace: Boolean = false) {
        val existing = entries[key.name]
        if (existing != null && !replace) {
            throw IllegalStateException("服务重复注册：${key.name}（如需替换请显式指定 replace=true）")
        }
        entries[key.name] = service
    }

    @Synchronized
    fun <T : Any> find(key: ServiceKey<T>): T? {
        val v = entries[key.name] ?: return null
        @Suppress("UNCHECKED_CAST")
        return v as T
    }

    @Synchronized
    fun <T : Any> require(key: ServiceKey<T>): T = find(key)
        ?: throw ServiceNotAvailableException(
            "内核服务 '${key.name}' 尚未注册（请确认提供该服务的模块已启动且依赖顺序正确）"
        )

    @Synchronized
    fun unregister(key: ServiceKey<*>) {
        entries.remove(key.name)
    }

    @Synchronized
    fun registeredNames(): Set<String> = entries.keys.toSet()
}
