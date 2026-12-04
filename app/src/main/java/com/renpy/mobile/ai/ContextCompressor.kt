package com.renpy.mobile.ai

import com.renpy.mobile.i18n.t

/**
 * 对话上下文压缩器（零联网、纯本地抽取式摘要）。
 *
 * 背景：Agent 多轮执行工具后，messages 里堆积大量 tool 结果与助手文本，
 * 轻易超出模型上下文窗口，导致截断/丢上下文/费用飙升。本类在每轮开始前
 * 估算体积，超过阈值时把「较早的完整轮次」压成一条抽取式摘要消息，
 * 保留系统提示、用户目标、改动文件与最近若干条消息。
 *
 * 关键约束（对齐 dsh-go pkg/compaction/pairing.go）：
 * OpenAI/Claude 要求 assistant(tool_calls) 与其后的 tool 消息成对出现。
 * 压缩切点必须落在「工具调用/结果配平」处——即进行中的调用数为 0，
 * 否则历史会出现「有调用没结果」的非法形态，API 直接 400、模型卡住。
 * 因此不能只看轮次边界，必须用 balancedCuts 校正切点。
 */
object ContextCompressor {

    /** 触发压缩的体积阈值（按字符粗估，中文约 1.5 字/token，留出安全余量）。 */
    private const val COMPRESS_CHARS = 18_000
    /** 压缩后至少保留的最近消息条数。 */
    private const val RECENT_KEEP = 8
    /** 配平校正后无论如何要保留的最少消息数，防止切点后移把尾部压光。 */
    private const val MIN_KEEP = 2

    data class CompressResult(
        val messages: MutableList<LlmClient.Message>,
        val compressed: Boolean,
        val removedTurns: Int,
    )

    /**
     * 在发起新一轮 LLM 请求前调用。若体积超阈值则压缩。
     * @param messages 当前完整消息列表（会被就地修改）
     */
    fun maybeCompress(messages: MutableList<LlmClient.Message>): CompressResult {
        val total = messages.sumOf { (it.content?.length ?: 0) + (it.toolCalls?.toString()?.length ?: 0) }
        if (total <= COMPRESS_CHARS || messages.size <= RECENT_KEEP + 2) {
            return CompressResult(messages, false, 0)
        }

        val systemMsgs = messages.filter { it.role == "system" }
        val rest = messages.filter { it.role != "system" }.toMutableList()
        if (rest.size <= RECENT_KEEP + 2) return CompressResult(messages, false, 0)

        // 先按「user 起始」切轮次，算出期望的保留起点（消息级下标）。
        val turns = splitTurns(rest)
        if (turns.size <= 2) return CompressResult(messages, false, 0)
        var keptCount = 0
        var keepFromTurn = turns.lastIndex
        for (i in turns.lastIndex downTo 0) {
            keptCount += turns[i].size
            keepFromTurn = i
            if (keptCount >= RECENT_KEEP) break
        }
        val rawCut = turns.subList(0, keepFromTurn).sumOf { it.size }
        if (rawCut <= 0) return CompressResult(messages, false, 0)

        // 关键：把切点校正到工具括号配平处。
        // 若原始切点落在 assistant(tool_calls) 与其 tool 结果之间，
        // 就向后找第一个配平切点，保证压缩后的历史仍然合法。
        val cuts = balancedCuts(rest)
            ?: return CompressResult(messages, false, 0) // 历史本身不配平，保守跳过压缩
        val safeCut = (rawCut until cuts.size).firstOrNull { cuts[it] }
            ?: return CompressResult(messages, false, 0)
        // 配平后移可能把尾部压得过短，此时放弃压缩，宁可让下一轮再判断。
        if (rest.size - safeCut < MIN_KEEP) return CompressResult(messages, false, 0)

        val toCompress = rest.subList(0, safeCut)
        val summary = buildSummary(toCompress)

        val result = mutableListOf<LlmClient.Message>()
        result += systemMsgs
        // 摘要作为一条 user 消息插入（跨协议兼容：不作为 system，避免多 system 冲突）
        result += LlmClient.Message("user", summary)
        result += rest.subList(safeCut, rest.size)

        messages.clear()
        messages += result
        return CompressResult(messages, true, toCompress.count { it.role == "user" })
    }

    /**
     * 单条消息对「进行中工具调用数」的改变量：
     * - assistant 且带 tool_calls → +调用数
     * - tool 结果 → -1
     * - 其余 → 0
     */
    private fun toolCallDelta(m: LlmClient.Message): Int = when (m.role) {
        "assistant" -> m.toolCalls?.length() ?: 0
        "tool" -> -1
        else -> 0
    }

    /**
     * N 条消息有 N+1 个切点；cuts[i] == true 表示「第 i 条消息之后」配平
     * （进行中的工具调用数为 0）。返回 null 表示历史里出现了孤立的 tool 结果
     * （tool 数超过此前声明的调用数），整体无法配平。
     */
    private fun balancedCuts(msgs: List<LlmClient.Message>): BooleanArray? {
        val cuts = BooleanArray(msgs.size + 1)
        var inProgress = 0
        cuts[0] = true
        for (i in msgs.indices) {
            inProgress += toolCallDelta(msgs[i])
            if (inProgress < 0) return null
            cuts[i + 1] = inProgress == 0
        }
        return cuts
    }

    /** 按 user 消息切成轮次（用于摘要展示与保留起点判定）。 */
    private fun splitTurns(msgs: List<LlmClient.Message>): List<List<LlmClient.Message>> {
        val turns = mutableListOf<List<LlmClient.Message>>()
        var current = mutableListOf<LlmClient.Message>()
        for (m in msgs) {
            if (m.role == "user" && current.isNotEmpty()) {
                turns += current
                current = mutableListOf()
            }
            current += m
        }
        if (current.isNotEmpty()) turns += current
        return turns
    }

    /** 抽取式摘要：保留每轮用户目标、助手结论、改动文件，丢弃冗长 tool 原文。 */
    private fun buildSummary(msgs: List<LlmClient.Message>): String {
        val sb = StringBuilder()
        sb.appendLine(t("[对话历史摘要 · 以下内容因上下文长度被压缩]"))
        sb.appendLine(t("以下是此前对话的关键信息，请据此继续当前任务，不要重复询问已明确的需求。"))
        sb.appendLine()
        for ((idx, turn) in splitTurns(msgs).withIndex()) {
            val goal = turn.firstOrNull { it.role == "user" }?.content?.trim()
            if (!goal.isNullOrBlank()) {
                sb.appendLine("${idx + 1}. 用户目标：${goal.take(160).replace('\n', ' ')}")
            }
            // 助手结论：取该轮最后一条非空 assistant 文本
            val conclusion = turn.lastOrNull { it.role == "assistant" && !it.content.isNullOrBlank() }?.content?.trim()
            if (!conclusion.isNullOrBlank()) {
                sb.appendLine("   结论：${conclusion.take(200).replace('\n', ' ')}")
            }
            // 工具改动文件（从 tool 消息里提取 changed 字段线索）
            val changed = turn.filter { it.role == "tool" }
                .mapNotNull { extractChanged(it.content) }
                .distinct()
            if (changed.isNotEmpty()) {
                sb.appendLine("   改动文件：${changed.take(20).joinToString(", ")}")
            }
        }
        sb.appendLine()
        sb.appendLine(t("[摘要结束]"))
        return sb.toString()
    }

    private fun extractChanged(content: String?): String? {
        if (content.isNullOrBlank()) return null
        return try {
            val o = org.json.JSONObject(content)
            o.optString("changed").takeIf { it.isNotBlank() }
                ?: o.optJSONObject("result")?.optString("changed")?.takeIf { it.isNotBlank() }
        } catch (_: Exception) { null }
    }
}
