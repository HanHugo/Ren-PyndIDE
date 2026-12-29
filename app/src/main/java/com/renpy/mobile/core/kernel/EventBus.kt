package com.renpy.mobile.core.kernel

import java.util.concurrent.CopyOnWriteArrayList

/** 微内核跨模块事件基接口（纯 JVM 类型，无 Android 依赖）。 */
interface KernelEvent

data class ProjectFileChangedEvent(
    val projectRoot: String,
    val relativePath: String,
    val origin: String, // "USER" / "AI" / "EXTERNAL"
) : KernelEvent

data class IndexUpdatedEvent(val projectRoot: String) : KernelEvent

data class PreviewStateChangedEvent(
    val state: String,
    val exitCode: Int? = null,
    val logPath: String? = null,
) : KernelEvent

data class BuildStageChangedEvent(
    val buildId: String,
    val stage: String,
    val percent: Int,
    val message: String,
) : KernelEvent

/**
 * 类型化事件总线：线程安全，订阅者抛异常不会连坐其它订阅者。
 * 返回 [Subscription] 供模块在 onUnload 时取消订阅，防止内存泄漏。
 */
class EventBus(private val onSubscriberError: (Throwable) -> Unit = {}) {

    class Subscription internal constructor(private val cancelAction: () -> Unit) {
        private var active = true
        fun cancel() {
            if (active) {
                active = false
                cancelAction()
            }
        }
    }

    private class Entry(val type: Class<*>?, val listener: (Any) -> Unit)

    private val listeners = CopyOnWriteArrayList<Entry>()

    fun subscribe(eventType: Class<*>?, listener: (Any) -> Unit): Subscription {
        val entry = Entry(eventType, listener)
        listeners.add(entry)
        return Subscription { listeners.remove(entry) }
    }

    inline fun <reified T : Any> subscribe(crossinline listener: (T) -> Unit): Subscription =
        subscribe(T::class.java) { listener(it as T) }

    fun post(event: Any) {
        for (entry in listeners) {
            val t = entry.type
            if (t == null || t.isInstance(event)) {
                try {
                    entry.listener(event)
                } catch (e: Throwable) {
                    try { onSubscriberError(e) } catch (_: Throwable) {}
                }
            }
        }
    }

    fun clear() = listeners.clear()
}
