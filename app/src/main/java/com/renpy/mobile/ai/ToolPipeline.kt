package com.renpy.mobile.ai

import android.content.Context
import com.renpy.mobile.engine.AiToolBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 工具执行四段流水线（对齐 dsh-go pkg/tools/pipeline.go）：
 *     pre → execute → post → result
 *
 * 每一段是一组中间件；pre 可做权限/审批拦截（Denied 直接短路），
 * post 可做结果改写/截断，result 做最终包装。一个 [ExecContext] 贯穿四段，
 * 携带请求、结果、Denied 标志与自定义 Meta。
 *
 * 这是将来接入审批/限流（dsh-go approval 挂在 pre 段）的接缝；当前默认无中间件，
 * execute 段直接调用 AiToolBridge.call，行为与改造前一致。
 */
class ToolPipeline(
    private val context: Context,
    private val projectPath: String,
    private val pre: List<(ExecContext) -> Unit> = emptyList(),
    private val post: List<(ExecContext) -> Unit> = emptyList(),
    private val result: List<(ExecContext) -> Unit> = emptyList(),
) {
    class ExecContext(
        val name: String,
        val arguments: JSONObject,
        var outcome: AiToolBridge.ToolResult? = null,
        var denied: Boolean = false,
        var denyReason: String? = null,
        val meta: MutableMap<String, Any?> = mutableMapOf(),
    )

    /**
     * 执行一个工具。pre/post 段可把 [ExecContext.denied] 置 true 来短路，
     * 返回统一的「被拒绝」结果（不真正执行工具）。
     */
    suspend fun run(name: String, args: JSONObject): AiToolBridge.ToolResult = withContext(Dispatchers.IO) {
        val ec = ExecContext(name, args)

        for (mw in pre) {
            mw(ec)
            if (ec.denied) return@withContext deniedResult(ec)
        }

        ec.outcome = try {
            AiToolBridge.call(context, projectPath, name, args)
        } catch (e: Exception) {
            AiToolBridge.ToolResult(false, null, null, null, e.message ?: "工具执行异常", name)
        }

        for (mw in post) {
            mw(ec)
            if (ec.denied) return@withContext deniedResult(ec)
        }

        for (mw in result) mw(ec)

        ec.outcome ?: AiToolBridge.ToolResult(false, null, null, null, "工具无结果", name)
    }

    private fun deniedResult(ec: ExecContext) = AiToolBridge.ToolResult(
        ok = false,
        result = null,
        rawResult = null,
        changed = null,
        error = ec.denyReason ?: "工具被拦截（pre-execute）",
        tool = ec.name,
    )
}
