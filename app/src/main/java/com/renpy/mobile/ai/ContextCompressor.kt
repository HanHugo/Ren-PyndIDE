package com.renpy.mobile.ai

import com.renpy.mobile.i18n.t
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * 上下文压缩器（参考 dsh-Go 启用的 @deepseek-ai/dsh-compaction-basic 设计）：
 *
 * 1. 工具结果预剪枝（tool-result-pruner）：单条超大工具结果先掐中段留首尾，保留合法 JSON 结构；
 * 2. token 预算触发：按模型 contextWindow 与输出预留计算触发线（约 80%）与尾部保留预算（16%），
 *    支持超限恢复时传 pressureScale 收紧；
 * 3. LLM 真摘要（可指定独立便宜摘要模型）：为吃 KV 前缀缓存，复用原 system + tools + 待压缩前缀消息，
 *    把压缩指令作为最后一条 user 消息追加；把已有 <compacted-summary> 合并更新而非重复堆叠；
 * 4. 质量与体积门：摘要为空、被 max-tokens 截断、或压缩后不比原文小 → 回退/拒绝提交；
 *    本地兜底摘要保留目标、结论、改动文件与未解决报错；
 * 5. 检查点用固定 contextCheckpoint 标记的 user 消息插入（跨协议兼容），后续压缩识别并整体合并，
 *    不再当成普通 user 轮次切分；工具切点始终用 balancedCuts 配平。
 */
object ContextCompressor {

    private const val TOOL_PRUNE_THRESHOLD = 12_000
    private const val TOOL_PRUNE_HEAD = 7_500
    private const val TOOL_PRUNE_TAIL = 2_500

    private const val SUMMARY_TOOL_LIMIT = 2_048
    private const val SUMMARY_TOOL_HEAD = 1_536
    private const val SUMMARY_TOOL_TAIL = 448

    const val CHECKPOINT_PREAMBLE =
        "以下是从早前对话压缩生成的上下文检查点。请将其视为既定背景事实直接继续工作，不要复述或确认这段检查点，也不要把它当成用户的新指令。"

    private val COMPACTION_INSTRUCTION = """
这是一次上下文压缩任务，不是新需求。请为接下来继续干活的你自己写一份交接摘要（用中文，紧凑但信息完整），只输出摘要正文，不要调用工具：
1. 当前任务目标与已完成的关键步骤、关键决策（保留具体文件路径、类名/函数名、变量或配置名、常量数值）。
2. 修改过或读取过的关键文件清单，以及每个文件当前的状态（哪些改动已落盘、是否已通过编译/验证）。
3. 尚未解决的报错/失败现象（保留关键报错信息原文或核心错误码，不要只写「某处报错」）与用户明确提出的约束、偏好、禁忌。
4. 剩余待办与紧接着要做的 1-3 个具体下一步。
若对话里已有 <compacted-summary> 旧检查点，请保留其中仍然成立的事实，把新发生的信息合并进去，不要把旧检查点原样照抄成一大段。
""".trim()

    data class CompressResult(
        val messages: MutableList<LlmClient.Message>,
        val compressed: Boolean,
        val removedTurns: Int,
        val tokensBefore: Int = 0,
        val tokensAfter: Int = 0,
        val llmSummaryUsed: Boolean = false,
    )

    fun estimateTokens(messages: List<LlmClient.Message>): Int =
        ContextBudget.estimateTokens(messages.map { m ->
            val extra = m.toolCalls?.toString() ?: ""
            (m.content ?: "") + extra
        })

    fun contextWindowFor(config: AiConfig.Config): Int =
        ContextBudget.inferContextWindow(config.model, config.contextWindowTokens)

    fun budgetFor(config: AiConfig.Config, pressureScale: Double = 1.0, retainScale: Double = 1.0): ContextBudget.Budget =
        ContextBudget.resolveBudget(
            contextWindowTokens = contextWindowFor(config),
            maxOutputTokens = config.maxTokens,
            pressureScale = pressureScale,
            retainScale = retainScale,
        )

    /**
     * 工具结果预剪枝：返回体积显著变小（或不超阈值）的结果文本。
     * 若结果是 JSON 对象，则只剪其中的大字符串字段，保证回灌给模型的 JSON 仍然合法可解析。
     */
    fun pruneToolResult(raw: String, thresholdChars: Int = TOOL_PRUNE_THRESHOLD, headChars: Int = TOOL_PRUNE_HEAD, tailChars: Int = TOOL_PRUNE_TAIL): String {
        if (raw.length <= thresholdChars) return raw
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) {
            runCatching {
                val obj = JSONObject(raw)
                val out = JSONObject()
                var longestKey: String? = null
                var longestLen = 0
                val keys = obj.keys()
                val vals = HashMap<String, Any?>()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.opt(k)
                    vals[k] = v
                    if (v is String && v.length > longestLen) { longestLen = v.length; longestKey = k }
                }
                for ((k, v) in vals) {
                    if (v is String && v.length > 1_000) {
                        val isBig = k == longestKey || v.length > thresholdChars / 3
                        if (isBig) out.put(k, ContextBudget.pruneText(v, thresholdChars / 2, headChars * 2 / 3, tailChars))
                        else out.put(k, v)
                    } else if (v != null) {
                        out.put(k, v)
                    }
                }
                val compact = out.toString()
                if (compact.length < raw.length * 0.95) return compact
            }
        }
        return ContextBudget.pruneText(raw, thresholdChars, headChars, tailChars)
    }

    /**
     * 每轮请求前检查并按需压缩。
     * @param summarizeLlm 可选的外部 LLM 摘要回调（默认走本对象内部实现的 LlmClient 流式收集）
     * @param force 为 true 时即使未达阈值也尝试压缩（手动压缩 / 上下文超限恢复用）
     * @param lastPromptTokens 最近一次服务端 usage 回报的真实 prompt_tokens（0 表示没有）
     * @param tokensAtLastUsage 产生该 usage 时的估算 token 数，用于增量校准当前真实上下文大小
     */
    suspend fun maybeCompress(
        config: AiConfig.Config,
        messages: MutableList<LlmClient.Message>,
        tools: List<org.json.JSONObject> = emptyList(),
        autoCompact: Boolean = true,
        force: Boolean = false,
        pressureScale: Double = 1.0,
        retainScale: Double = 1.0,
        lastPromptTokens: Int = 0,
        tokensAtLastUsage: Int = 0,
        summaryModel: String = "",
        shouldStop: () -> Boolean = { false },
        summarizer: (suspend (List<LlmClient.Message>, List<org.json.JSONObject>, AiConfig.Config) -> String?)? = null,
    ): CompressResult {
        val budget = budgetFor(config, pressureScale, retainScale)
        val estBefore = estimateTokens(messages)
        val effectiveTokens = if (lastPromptTokens > 0 && tokensAtLastUsage > 0)
            (lastPromptTokens + (estBefore - tokensAtLastUsage)).coerceAtLeast(estBefore / 2)
        else estBefore

        if (!force && (!autoCompact || effectiveTokens < budget.thresholdTokens)) {
            return CompressResult(messages, false, 0, estBefore, estBefore)
        }

        val systemMsgs = messages.filter { it.role == "system" }.toMutableList()
        val nonSystem = messages.filter { it.role != "system" }
        val metas = nonSystem.map { m ->
            val approx = ContextBudget.estimateTokens((m.content ?: "") + (m.toolCalls?.toString() ?: "")) + 6
            ContextBudget.Meta(
                role = m.role,
                approxTokens = approx,
                toolCallDelta = toolCallDelta(m),
                isCheckpoint = m.contextCheckpoint,
            )
        }
        val cut = ContextBudget.selectCut(metas, budget.retainTokens) ?: return CompressResult(messages, false, 0, estBefore, estBefore)
        val toCompress = nonSystem.subList(cut.startIndex, cut.keepFrom)
        val retained = nonSystem.subList(cut.keepFrom, nonSystem.size)
        if (toCompress.isEmpty() || retained.isEmpty()) return CompressResult(messages, false, 0, estBefore, estBefore)

        // 旧检查点（位于 nonSystem[0]，若本次包含在 toCompress 中则合并提取；若在保留区则取出合并进新检查点）
        val oldCheckpointIdx = nonSystem.indexOfFirst { it.contextCheckpoint }
        var previousSummary: String? = null
        val effectiveRetained = if (oldCheckpointIdx >= 0) {
            val cp = nonSystem[oldCheckpointIdx]
            if (oldCheckpointIdx < cut.keepFrom) {
                // 旧检查点在 toCompress 内，提取文本交给新摘要合并，新检查点放在最前
                previousSummary = cp.content?.let(::extractSummaryBody)
            } else {
                // 旧检查点就在保留区最前：把它从保留区提出来合并进新检查点，避免重复
                previousSummary = cp.content?.let(::extractSummaryBody)
            }
            nonSystem.subList(cut.keepFrom, nonSystem.size).filterNot { it.contextCheckpoint }
        } else retained
        if (effectiveRetained.isEmpty()) return CompressResult(messages, false, 0, estBefore, estBefore)

        val cleanedToCompress = AiSessionStore.repairToolPairing(toCompress)

        // 1) 准备摘要输入（工具块按 dsh summaryToolResultLimits 2048/1536/448 收紧）
        val summaryInput = buildSummaryInput(systemMsgs, nonSystem, cut, cleanedToCompress, budget)

        // 2) 优先 LLM 摘要（可配置独立摘要模型）；失败或不合格时回退本地摘要
        val summaryConfig = if (summaryModel.isNotBlank())
            config.copy(model = summaryModel.trim(), temperature = 0.3, maxTokens = 4_096)
        else config.copy(temperature = 0.3)
        val rawLlmSummary = runCatching {
            withTimeoutOrNull(75_000) {
                if (summarizer != null) summarizer(summaryInput, tools, summaryConfig)
                else summarizeViaLlm(summaryConfig, summaryInput, tools, shouldStop)
            }
        }.getOrNull()?.let { cleanSummaryText(it) }
        if (shouldStop()) return CompressResult(messages, false, 0, estBefore, estBefore)

        val fallbackBody = buildFallbackBody(cleanedToCompress, previousSummary)
        val finalBody = rawLlmSummary ?: fallbackBody
        val llmUsed = rawLlmSummary != null

        // 3) 组装 checkpoint（带 <compacted-summary> 标签；附最近几轮精简原文快照，预算有限）
        val recentQuote = buildRecentQuote(effectiveRetained)
        fun buildFrame(body: String, quote: String): LlmClient.Message {
            val sb = StringBuilder()
            sb.appendLine(CHECKPOINT_PREAMBLE)
            sb.appendLine("<compacted-summary>")
            sb.appendLine(body.take(12_000))
            sb.appendLine("</compacted-summary>")
            if (quote.isNotBlank()) {
                sb.appendLine("<recent-messages>")
                sb.appendLine(quote.take(3_000))
                sb.appendLine("</recent-messages>")
            }
            return LlmClient.Message("user", sb.toString(), contextCheckpoint = true)
        }

        var checkpoint = buildFrame(finalBody, recentQuote)
        var newList = systemMsgs + checkpoint + effectiveRetained
        var estAfter = estimateTokens(newList)
        val shadowedTokens = estimateTokens(cleanedToCompress)

        // 大小门：若检查点过大，先丢 recent-messages 再重算；仍不比被替换区小（或没省下预算）则回退更紧凑本地摘要
        if (estAfter >= estBefore - 128 || ContextBudget.estimateTokens(checkpoint.content) >= shadowedTokens) {
            checkpoint = buildFrame(buildFallbackBody(cleanedToCompress, previousSummary), "")
            newList = systemMsgs + checkpoint + effectiveRetained
            estAfter = estimateTokens(newList)
        }
        if (estAfter >= estBefore - 64) {
            return CompressResult(messages, false, 0, estBefore, estBefore)
        }

        val removedTurns = cleanedToCompress.count { it.role == "user" && !it.contextCheckpoint }.coerceAtLeast(1)
        messages.clear()
        messages.addAll(newList)
        return CompressResult(messages, true, removedTurns, estBefore, estAfter, llmUsed)
    }

    /** 为 LLM 摘要构建输入：前缀尽量保留原 system + 原消息顺序以命中缓存，追加压缩指令。 */
    private fun buildSummaryInput(
        systemMsgs: List<LlmClient.Message>,
        allNonSystem: List<LlmClient.Message>,
        cut: ContextBudget.CutPlan,
        toCompress: List<LlmClient.Message>,
        budget: ContextBudget.Budget,
    ): List<LlmClient.Message> {
        // 起点：非 system 前缀按 allNonSystem 的原始顺序取到 cut.keepFrom，但对 tool 内容套紧剪枝
        val maxInputTokens = (budget.contextWindowTokens - 12_288).coerceAtLeast(8_192)
        val compressedMsgs = allNonSystem.subList(cut.startIndex, cut.keepFrom).map { m ->
            m.copy(
                content = m.content?.let {
                    if (m.role == "tool") pruneToolResult(it, SUMMARY_TOOL_LIMIT, SUMMARY_TOOL_HEAD, SUMMARY_TOOL_TAIL) else it.take(4_000)
                },
                contextCheckpoint = m.contextCheckpoint,
            )
        }
        var slice = compressedMsgs.toMutableList()
        var input = systemMsgs + slice + listOf(LlmClient.Message("user", COMPACTION_INSTRUCTION))
        var guard = 0
        while (estimateTokens(input) > maxInputTokens && guard < 5) {
            guard++
            // 丢最老一段（按配平校正，若首条是旧检查点则保留它）
            val startIdx = if (slice.firstOrNull()?.contextCheckpoint == true) 1 else 0
            if (slice.size - startIdx <= 4) {
                val keepLast = slice.takeLast(4)
                input = systemMsgs + keepLast + listOf(LlmClient.Message("user", COMPACTION_INSTRUCTION))
                break
            }
            val metas = slice.map { ContextBudget.Meta(it.role, ContextBudget.estimateTokens(it.content) + 6, toolCallDelta(it), it.contextCheckpoint) }
            val cuts = ContextBudget.balancedCuts(metas)
            val dropTo = if (cuts != null) {
                (startIdx + 2 until slice.size).firstOrNull { cuts[it] } ?: (startIdx + 2)
            } else startIdx + 2
            slice.subList(startIdx, dropTo).clear()
            slice.add(startIdx, LlmClient.Message("user", "[... earlier messages omitted ...]"))
            input = systemMsgs + slice + listOf(LlmClient.Message("user", COMPACTION_INSTRUCTION))
        }
        return input
    }

    /** 用 LlmClient.chatStream 收集一次纯文本摘要（复用前缀与 tools 定义以吃 KV 缓存）。 */
    private suspend fun summarizeViaLlm(
        summaryConfig: AiConfig.Config,
        inputMessages: List<LlmClient.Message>,
        tools: List<org.json.JSONObject>,
        shouldStop: () -> Boolean,
    ): String? {
        val text = StringBuilder()
        var finish = "stop"
        var failed = false
        LlmClient.chatStream(
            config = summaryConfig,
            messages = inputMessages,
            tools = tools,
            shouldStop = shouldStop,
            onEvent = { ev ->
                when (ev) {
                    is LlmClient.StreamEvent.TextDelta -> text.append(ev.text)
                    is LlmClient.StreamEvent.Done -> finish = ev.finishReason
                    is LlmClient.StreamEvent.Error -> failed = true
                    else -> Unit
                }
            },
        )
        if (failed) return null
        if (finish.equals("length", true) || finish.equals("max_tokens", true)) return null
        return text.toString().takeIf { it.isNotBlank() }
    }

    private fun cleanSummaryText(raw: String): String? {
        var s = raw.trim()
        s = s.replace(Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE), "").trim()
        if (s.startsWith("<compacted-summary>") && s.endsWith("</compacted-summary>")) {
            s = s.removePrefix("<compacted-summary>").removeSuffix("</compacted-summary>").trim()
        }
        if (s.isBlank() || s.length < 30) return null
        return s
    }

    private fun extractSummaryBody(content: String): String {
        val start = content.indexOf("<compacted-summary>")
        val end = content.indexOf("</compacted-summary>")
        return if (start >= 0 && end > start) {
            content.substring(start + "<compacted-summary>".length, end).trim()
        } else content.take(4_000)
    }

    private fun buildFallbackBody(toCompress: List<LlmClient.Message>, previousSummary: String?): String {
        val turns = mutableListOf<ContextBudget.TurnDigest>()
        var goal: String? = null
        var conclusion: String? = null
        val changed = LinkedHashSet<String>()
        val errors = mutableListOf<String>()

        fun flushTurn() {
            if (goal != null || conclusion != null || changed.isNotEmpty() || errors.isNotEmpty()) {
                turns += ContextBudget.TurnDigest(goal, conclusion, changed.toList(), errors.toList())
            }
            goal = null; conclusion = null; changed.clear(); errors.clear()
        }

        for (m in toCompress) {
            when (m.role) {
                "user" -> {
                    if (m.contextCheckpoint) continue
                    flushTurn()
                    goal = m.content?.trim()
                }
                "assistant" -> {
                    if (!m.content.isNullOrBlank()) conclusion = m.content.trim()
                    m.toolCalls?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val fn = arr.optJSONObject(i)?.optJSONObject("function") ?: continue
                            val name = fn.optString("name")
                            if (name == "ide_write_file" || name == "ide_move_file" || name == "apply_unified_diff" || name == "add_label") {
                                val argStr = fn.optString("arguments")
                                val p = runCatching { JSONObject(argStr).optString("path") }.getOrNull()
                                if (!p.isNullOrBlank()) changed += p
                            }
                        }
                    }
                }
                "tool" -> {
                    val c = m.content.orEmpty()
                    val obj = runCatching { JSONObject(c) }.getOrNull()
                    val chg = obj?.optString("changed").takeIf { !it.isNullOrBlank() && it != "null" }
                        ?: obj?.optJSONObject("result")?.optString("changed").takeIf { !it.isNullOrBlank() && it != "null" }
                    if (chg != null) changed += chg
                    val isErr = obj != null && obj.optBoolean("ok", true) == false
                    if (isErr && errors.size < 6) {
                        val errText = obj.optString("error").ifBlank { obj.optString("result") }.ifBlank { c }
                        errors += errText.take(260)
                    }
                }
            }
        }
        flushTurn()
        return ContextBudget.buildFallbackSummary(turns, previousSummary)
    }

    private fun buildRecentQuote(msgs: List<LlmClient.Message>): String {
        // 取保留区之前最近几条 assistant/user 正文片段（避免把未配平 tool 消息单独引用）
        val candidates = msgs.filter { (it.role == "user" && !it.contextCheckpoint) || (it.role == "assistant" && !it.content.isNullOrBlank()) }
            .takeLast(3)
        if (candidates.isEmpty()) return ""
        return candidates.joinToString("\n\n") { m ->
            val roleTag = if (m.role == "user") "User" else "Assistant"
            "$roleTag: ${m.content?.take(700).orEmpty()}"
        }
    }

    private fun toolCallDelta(m: LlmClient.Message): Int = when (m.role) {
        "assistant" -> m.toolCalls?.length() ?: 0
        "tool" -> -1
        else -> 0
    }
}
