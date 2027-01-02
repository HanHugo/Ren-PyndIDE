package com.renpy.mobile.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * 会话级 LLM 上下文持久化（存 filesDir 独立 JSON 文件，不走 SharedPreferences 防大字符串 ANR/超限）。
 * 保存压缩后/工具配平的消息列表、已加载工具组、待办清单与最近错误，下一轮 AgentLoop 直接恢复，
 * 不再每次从 UI 的 30 条气泡重新拼装导致压缩成果丢失。
 *
 * 注意：不在快照里重复存附件 base64（避免文件膨胀到数 MB 且每轮重复上传图片耗 token）；
 * 老快照重载时工具配对结构完整保留。
 */
object AiSessionStore {

    data class TodoItem(val content: String, val status: String)

    data class Snapshot(
        val sessionId: String,
        val messages: List<LlmClient.Message>,
        val loadedGroups: List<String> = listOf(ToolGroups.GROUP_CORE),
        val todos: List<TodoItem> = emptyList(),
        val lastError: String? = null,
        val turnOffset: Int = 0,
        val updatedAt: Long = System.currentTimeMillis(),
    )

    private const val MAX_STORE_BYTES = 1_500_000

    private fun dir(context: Context): File =
        File(context.filesDir, "ai_llm_ctx").apply { mkdirs() }

    private fun fileFor(context: Context, sessionId: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(sessionId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(dir(context), "$hash.json")
    }

    fun has(context: Context, sessionId: String): Boolean = fileFor(context, sessionId).isFile

    fun load(context: Context, sessionId: String): Snapshot? {
        val f = fileFor(context, sessionId)
        if (!f.isFile) return null
        return runCatching {
            val o = JSONObject(f.readText(Charsets.UTF_8))
            val msgs = mutableListOf<LlmClient.Message>()
            val arr = o.optJSONArray("messages") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                val tc = m.optJSONArray("toolCalls")
                val msg = LlmClient.Message(
                    role = m.optString("role", "user"),
                    content = if (m.isNull("content")) null else m.optString("content"),
                    toolCalls = tc,
                    toolCallId = m.optString("toolCallId").takeIf { it.isNotBlank() },
                    name = m.optString("name").takeIf { it.isNotBlank() },
                    contextCheckpoint = m.optBoolean("checkpoint", false),
                )
                // 修复历史里可能残存的尾部未配平调用（如上次中途取消）：跳过孤立 tool 结果
                msgs += msg
            }
            val loadedGroups = mutableListOf<String>().apply {
                val ga = o.optJSONArray("loadedGroups")
                if (ga != null) for (i in 0 until ga.length()) add(ga.optString(i))
                if (!contains(ToolGroups.GROUP_CORE)) add(0, ToolGroups.GROUP_CORE)
            }
            val todos = mutableListOf<TodoItem>()
            val ta = o.optJSONArray("todos")
            if (ta != null) {
                for (i in 0 until ta.length()) {
                    val t = ta.optJSONObject(i) ?: continue
                    todos += TodoItem(t.optString("content"), t.optString("status", "pending"))
                }
            }
            Snapshot(
                sessionId = sessionId,
                messages = repairToolPairing(msgs),
                loadedGroups = loadedGroups.distinct(),
                todos = todos,
                lastError = o.optString("lastError").takeIf { it.isNotBlank() && it != "null" },
                turnOffset = o.optInt("turnOffset", 0),
                updatedAt = o.optLong("updatedAt", System.currentTimeMillis()),
            )
        }.getOrNull()
    }

    fun save(context: Context, snapshot: Snapshot) {
        runCatching {
            val json = serialize(snapshot, MAX_STORE_BYTES)
            val f = fileFor(context, snapshot.sessionId)
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(json, Charsets.UTF_8)
            if (!tmp.renameTo(f)) {
                tmp.copyTo(f, overwrite = true)
                tmp.delete()
            }
        }
    }

    fun clear(context: Context, sessionId: String) {
        runCatching { fileFor(context, sessionId).delete() }
    }

    private fun serialize(snapshot: Snapshot, maxBytes: Int): String {
        fun build(msgs: List<LlmClient.Message>): String {
            val ma = JSONArray()
            for (m in msgs) {
                ma.put(JSONObject().apply {
                    put("role", m.role)
                    put("content", m.content ?: JSONObject.NULL)
                    if (m.toolCalls != null) put("toolCalls", m.toolCalls)
                    if (m.toolCallId != null) put("toolCallId", m.toolCallId)
                    if (m.name != null) put("name", m.name)
                    if (m.contextCheckpoint) put("checkpoint", true)
                })
            }
            return JSONObject().apply {
                put("sessionId", snapshot.sessionId)
                put("messages", ma)
                put("loadedGroups", JSONArray(snapshot.loadedGroups))
                put("todos", JSONArray().apply {
                    for (t in snapshot.todos) {
                        put(JSONObject().put("content", t.content).put("status", t.status))
                    }
                })
                if (!snapshot.lastError.isNullOrBlank()) put("lastError", snapshot.lastError)
                put("turnOffset", snapshot.turnOffset)
                put("updatedAt", snapshot.updatedAt)
            }.toString()
        }
        val msgs = snapshot.messages.toMutableList()
        var json = build(msgs)
        // 极端超长兜底：成对丢弃最老非 system 段（保持工具配平），直到文件不超限
        var guard = 0
        while (json.toByteArray(Charsets.UTF_8).size > maxBytes && guard < 200) {
            guard++
            val firstNonSystem = msgs.indexOfFirst { it.role != "system" }
            if (firstNonSystem < 0 || msgs.size - firstNonSystem < 6) break
            val toDrop = (firstNonSystem + 2).coerceAtMost(msgs.size - 4)
            val dropped = msgs.subList(firstNonSystem, toDrop).toList()
            // 若切掉了 assistant tool_calls 的一部分导致后续孤立 tool，一并清理
            msgs.removeAll { m -> dropped.any { it === m } }
            val cleaned = repairToolPairing(msgs.toList()).toMutableList()
            msgs.clear(); msgs.addAll(cleaned)
            json = build(msgs)
        }
        return json
    }

    /**
     * 清洗不配平历史：移除前面没有对应 assistant tool_calls 的孤立 tool 消息；
     * 尾部若剩未闭合的 assistant tool_calls，为其补一条「已取消」tool 结果，保证 API 不报 400。
     */
    internal fun repairToolPairing(input: List<LlmClient.Message>): List<LlmClient.Message> {
        val out = mutableListOf<LlmClient.Message>()
        val openIds = ArrayDeque<String>()
        for (m in input) {
            when (m.role) {
                "assistant" -> {
                    if (openIds.isNotEmpty()) {
                        for (id in openIds) {
                            out += LlmClient.Message("tool", "{\"ok\":false,\"result\":\"interrupted\"}", toolCallId = id)
                        }
                        openIds.clear()
                    }
                    out += m
                    m.toolCalls?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val id = arr.optJSONObject(i)?.optString("id").orEmpty()
                            if (id.isNotEmpty()) openIds.add(id)
                        }
                    }
                }
                "tool" -> {
                    val id = m.toolCallId.orEmpty()
                    if (id.isNotEmpty() && openIds.contains(id)) {
                        out += m
                        openIds.remove(id)
                    }
                    // 否则丢弃孤立 tool 消息
                }
                else -> {
                    if (openIds.isNotEmpty()) {
                        for (id in openIds) {
                            out += LlmClient.Message("tool", "{\"ok\":false,\"result\":\"interrupted\"}", toolCallId = id)
                        }
                        openIds.clear()
                    }
                    out += m
                }
            }
        }
        if (openIds.isNotEmpty()) {
            for (id in openIds) {
                out += LlmClient.Message("tool", "{\"ok\":false,\"result\":\"interrupted\"}", toolCallId = id)
            }
        }
        return out
    }
}
