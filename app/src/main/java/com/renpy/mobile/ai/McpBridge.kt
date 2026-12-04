package com.renpy.mobile.ai

import android.content.Context
import com.renpy.mobile.engine.AiToolBridge
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * MCP 客户端 / 工具桥抽象（对齐 dsh-go pkg/mcp）。
 *
 * dsh-go 的 MCP 是「纯客户端 → 工具桥」：Transport 接口 + Client + Bridge，
 * 把 MCP 工具用闭包包成统一的 tools.Tool，与本地工具同权、共用流水线。
 *
 * 本项目当前的传输层是自研的「独立 CPython 进程 + 文件握手」（AiToolBridge），
 * 这里把它封装为 [FileHandshakeTransport]。未来若接标准 MCP server（stdio/SSE），
 * 只需替换 Transport 实现，上层 Client/Bridge/流水线全部不动。
 */

/** JSON-RPC 风格的请求/响应冷数据类（dsh-go pkg/mcp Request/Response）。 */
data class McpRequest(val id: ULong, val method: String, val params: JSONObject = JSONObject())
data class McpResponse(val id: ULong, val result: JSONObject? = null, val error: String? = null)

/** MCP 传输接缝：一次请求/响应往返。 */
interface McpTransport {
    suspend fun roundTrip(req: McpRequest): McpResponse
}

/**
 * 用现有 AiToolBridge 的文件握手实现 Transport。
 * - tools/call → AiToolBridge.call
 * - tools/list → AiToolBridge.listTools
 * - initialize → 轻量握手确认
 */
class FileHandshakeTransport(
    private val contextGetter: () -> Context,
    private val projectPathGetter: () -> String,
) : McpTransport {
    override suspend fun roundTrip(req: McpRequest): McpResponse = when (req.method) {
        "tools/call" -> {
            val name = req.params.optString("name")
            val args = req.params.optJSONObject("arguments") ?: JSONObject()
            val r = AiToolBridge.call(contextGetter(), projectPathGetter(), name, args)
            val res = JSONObject().apply {
                put("ok", r.ok)
                if (r.result != null) put("result", r.result)
                if (r.rawResult != null) put("raw", r.rawResult)
                if (r.error != null) put("error", r.error)
                if (r.changed != null) put("changed", r.changed)
            }
            McpResponse(req.id, result = res, error = if (!r.ok) r.error else null)
        }
        "tools/list" -> {
            val tools = AiToolBridge.listTools(contextGetter())
            val arr = JSONArray()
            for (t in tools) arr.put(JSONObject().apply {
                put("name", t.name)
                put("description", t.description)
                put("inputSchema", t.inputSchema)
            })
            McpResponse(req.id, result = JSONObject().apply { put("tools", arr) })
        }
        "initialize" -> McpResponse(req.id, result = JSONObject().apply { put("protocolVersion", "2025-06-18") })
        else -> McpResponse(req.id, error = "未知方法：${req.method}")
    }
}

/** 统一工具视图：MCP 工具与本地工具同权，交给同一条流水线执行。 */
data class Tool(
    val name: String,
    val description: String,
    val schema: JSONObject,
    val execute: suspend (JSONObject) -> AiToolBridge.ToolResult,
)

/** MCP 客户端：请求 id 原子自增（改进 dsh-go 固定 1/2/3 的缺陷）。 */
class McpClient(private val transport: McpTransport) {
    @Volatile
    private var nextId = 1UL
    private fun newId(): ULong = nextId++

    suspend fun initialize(): McpResponse = transport.roundTrip(McpRequest(newId(), "initialize"))

    suspend fun listTools(): List<JSONObject> {
        val resp = transport.roundTrip(McpRequest(newId(), "tools/list"))
        val arr = resp.result?.optJSONArray("tools") ?: JSONArray()
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    suspend fun callTool(name: String, arguments: JSONObject): McpResponse =
        transport.roundTrip(McpRequest(newId(), "tools/call", JSONObject().apply {
            put("name", name)
            put("arguments", arguments)
        }))
}

/** 把 MCP schema 桥接为统一 Tool；含 fail-closed schema 校验。 */
class McpBridge(private val client: McpClient) {

    /**
     * JSON Schema 子集映射（fail-closed）：遇到 anyOf/oneOf/allOf/not/$ref 直接拒绝，
     * 不静默忽略——避免模型侧与执行侧对参数语义理解不一致。
     */
    fun mapSchema(raw: JSONObject): JSONObject {
        val unsupported = setOf("anyOf", "oneOf", "allOf", "not", "\$ref", "ref")
        fun walk(o: JSONObject, path: String) {
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                require(k !in unsupported) { "不支持的 schema 关键字 $k @ $path" }
                when (val v = o.opt(k)) {
                    is JSONObject -> walk(v, "$path.$k")
                    is JSONArray -> for (i in 0 until v.length()) {
                        if (v.opt(i) is JSONObject) walk(v.getJSONObject(i), "$path.$k[$i]")
                    }
                }
            }
        }
        walk(raw, "root")
        return raw
    }

    fun toTool(schema: JSONObject): Tool? {
        val name = schema.optString("name")
        if (name.isBlank()) return null
        val desc = schema.optString("description")
        val inputSchema = mapSchema(schema.optJSONObject("inputSchema") ?: JSONObject())
        // 闭包捕获 client + name：执行时桥接到 MCP tools/call（dsh-go Bridge.ToTool 模式）。
        return Tool(name, desc, inputSchema, execute = { args ->
            val resp = client.callTool(name, args)
            val res = resp.result
            AiToolBridge.ToolResult(
                ok = resp.error == null && res?.optBoolean("ok", true) != false,
                result = res?.optJSONObject("result"),
                rawResult = res?.optString("raw")?.takeIf { it.isNotBlank() },
                changed = res?.optString("changed")?.takeIf { it.isNotBlank() },
                error = resp.error ?: res?.optString("error")?.takeIf { it.isNotBlank() },
                tool = name,
            )
        })
    }

    fun toTools(schemas: List<JSONObject>): List<Tool> = schemas.mapNotNull { toTool(it) }
}

/** 公共工具名：mcp__server__raw 规范化 + sha256 后缀防塌缩（对齐 dsh-go publicname.go）。 */
object ToolNaming {
    private const val MAX = 64
    private val INVALID = Regex("[^A-Za-z0-9_-]")

    fun publicName(server: String, raw: String): String {
        val joined = "mcp__${server}__${raw}"
        val normalized = INVALID.replace(joined, "_")
        if (normalized == joined && normalized.length <= MAX) return normalized
        val digest = MessageDigest.getInstance("SHA-256").digest("$server\u0000$raw".toByteArray(Charsets.UTF_8))
        val hash = digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }.take(12)
        val keep = minOf(normalized.length, MAX - hash.length - 1)
        return normalized.take(keep) + "_" + hash
    }
}
