package com.renpy.mobile.ai

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * 子代理运行时（对齐 dsh-go pkg/subagent 的接缝设计，并修正其未完成之处）。
 *
 * dsh-go 的核心可借鉴点：
 * - Provider 接口 + Runtime 注册表，后端可插拔（in-process / 独立进程 / ACP）。
 * - Handle 一次性完成信号（done channel），Drain 等待，DisposeOwner 级联释放。
 * - ForkLineage{parent, session} 显式记录父子家谱，做因果归因。
 * - depth.go 三件套：ChildDepth / ResolveDepth(取 max 防越权) / CanDelegate。
 *
 * 与 dsh-go 的差异（Kotlin 侧一次做对）：
 * - 进程内 runner 用协程异步执行（dsh-go 是同步且丢弃 output），Handle 携带 output/error。
 * - Dispose 时从注册表移除条目（dsh-go 不注销，导致 ActiveCount 虚高）。
 * - 深度限制真正接入 Spawn（dsh-go 的 depth 只是孤立工具函数）。
 */
object Subagent {

    /** 父子会话家谱。parent 为 null 表示顶层代理。 */
    data class ForkLineage(
        val parent: String? = null,
        val session: String,
    )

    data class SpawnRequest(
        val parent: String? = null,
        val input: String,
        val depth: Int = 0,
        val maxRounds: Int = 0,
    )

    /**
     * 子代理执行结果。dsh-go 的 SpawnResult 定义了却没接线、Handle 也丢弃 output，
     * 这里让结果真正通过 Handle 回传。
     */
    data class Outcome(
        val output: String = "",
        val error: String? = null,
    )

    /** 后端接缝：进程内协程 / 独立进程（复用 AiToolBridge 的 app_process）可各自实现。 */
    interface Provider {
        val name: String
        suspend fun spawn(req: SpawnRequest): Handle
    }

    /**
     * 子代理句柄。完成信号用 [CompletableDeferred]，Drain = await + 取消传播；
     * [dispose] 用 Mutex 保证幂等（一次性 complete）。
     */
    class Handle(
        val provider: String,
        val lineage: ForkLineage,
        val depth: Int,
    ) {
        private val done = CompletableDeferred<Outcome>()
        private val disposeMutex = Mutex()
        @Volatile
        var disposed: Boolean = false
            private set
        @Volatile
        var outcome: Outcome? = null
            private set

        /** 后端执行完后调用，发布结果并解除所有 Drain 等待。 */
        fun complete(result: Outcome) {
            outcome = result
            done.complete(result)
        }

        /** 等待完成；若被取消，抛 CancellationException（由调用方 coroutine 传播）。 */
        suspend fun drain(): Outcome = done.await()

        /** 释放即视为结束；幂等。dispose 后 drain 立即拿到当前结果（可能为空）。 */
        suspend fun dispose() = disposeMutex.withLock {
            if (!disposed) {
                disposed = true
                if (!done.isCompleted) done.complete(outcome ?: Outcome())
            }
        }
    }

    /** 未知后端异常（对齐 dsh-go ErrUnknownProvider）。 */
    class UnknownProviderException(name: String) : IllegalArgumentException("未知子代理后端：$name")

    /**
     * 运行时注册表。
     * - providers：按 name 注册可插拔后端。
     * - handles：按 session id 登记活跃句柄，供 DisposeOwner 级联释放。
     */
    class Runtime {
        private val providers = ConcurrentHashMap<String, Provider>()
        private val handles = ConcurrentHashMap<String, Handle>()

        fun registerProvider(provider: Provider) {
            providers[provider.name] = provider
        }

        fun provider(name: String): Provider? = providers[name]

        /** 派生一个子代理；深度超过限制时拒绝（canDelegate 校验）。 */
        suspend fun spawn(backend: String, req: SpawnRequest): Handle {
            val p = providers[backend] ?: throw UnknownProviderException(backend)
            if (!canDelegate(req.depth, MAX_DEPTH)) {
                throw IllegalStateException("子代理深度 ${req.depth} 超过上限 $MAX_DEPTH")
            }
            val h = p.spawn(req)
            handles[h.lineage.session] = h
            return h
        }

        /** 父代理销毁时，级联释放其所有直接子句柄（并注销）。 */
        suspend fun disposeOwner(parentSession: String) {
            val children = handles.values.filter { it.lineage.parent == parentSession }
            for (h in children) {
                h.dispose()
                handles.remove(h.lineage.session)
            }
        }

        fun activeCount(): Int = handles.size

        companion object {
            /** 默认最大派生深度；负数表示不限制。 */
            const val MAX_DEPTH = 3
        }
    }

    /**
     * 进程内协程后端（对齐 dsh-go InProcessProvider，但改成真正异步 + 回传结果）。
     * runner 由上层注入——例如包一个独立 AgentLoop 执行子任务：
     *   InProcessProvider { req -> /* 跑一个子 AgentLoop，把结论作为 output 返回 */ }
     */
    class InProcessProvider(
        override val name: String = "in-process",
        private val runner: suspend (SpawnRequest) -> Outcome,
    ) : Provider {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        override suspend fun spawn(req: SpawnRequest): Handle {
            val sid = "inproc-${System.currentTimeMillis()}-${(0..9999).random()}"
            val h = Handle(name, ForkLineage(req.parent, sid), req.depth)
            scope.launch {
                try {
                    h.complete(runner(req))
                } catch (e: Exception) {
                    h.complete(Outcome(error = e.message ?: "子代理执行异常"))
                }
            }
            return h
        }
    }

    // ------------------------------------------------------------------
    // 深度三件套（对齐 dsh-go pkg/subagent/depth.go，逐行语义翻译）
    // ------------------------------------------------------------------

    /** 顶层深度为 0，每派生一层 +1。 */
    fun childDepth(parentDepth: Int): Int {
        require(parentDepth >= 0) { "depth 必须是非负整数" }
        return parentDepth + 1
    }

    /**
     * 取 header 与 runtime 中的较大值——运行期只能加深不能降低，
     * 否则从持久化头恢复出来的子代理会被当成顶层代理，获得过多委托预算。
     */
    fun resolveDepth(headerDepth: Int, runtimeDepth: Int): Int {
        require(headerDepth >= 0 && runtimeDepth >= 0) { "depth 必须是非负整数" }
        return maxOf(headerDepth, runtimeDepth)
    }

    /** maxDepth < 0 表示不限制。 */
    fun canDelegate(depth: Int, maxDepth: Int): Boolean {
        if (depth < 0) return false
        if (maxDepth < 0) return true
        return depth < maxDepth
    }
}
