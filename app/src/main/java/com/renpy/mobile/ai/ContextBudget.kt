package com.renpy.mobile.ai

/**
 * 上下文预算与裁剪核心算法（纯 Kotlin，无 Android / org.json 依赖，可直接跑 JVM 单测）。
 * 参考 dsh-Go 启用的 @deepseek-ai/dsh-compaction-basic / tool-result-pruner 思路：
 * - 阈值与保留尾部都按 token 预算计算，而不是固定字符数 / 固定条数；
 * - 工具结果先掐中段保留首尾（Unicode 码点安全），再考虑整段 LLM 摘要压缩；
 * - 切点必须落在工具调用/结果配平处，且不切断检查点与其后续轮次。
 */
object ContextBudget {

    const val DEFAULT_CONTEXT_WINDOW = 65_536
    const val MIN_RETAIN_TOKENS = 512
    const val MIN_THRESHOLD_TOKENS = 2_048

    /**
     * 推断模型上下文窗口：显式配置优先，其次解析模型名里的 8k/32k/128k 等标记，再按已知家族兜底。
     */
    fun inferContextWindow(model: String, explicit: Int = 0): Int {
        if (explicit > 0) return explicit.coerceIn(4_096, 10_000_000)
        val m = model.lowercase()
        val kMatch = Regex("""(?<![a-z0-9])(\d{1,4})k(?![a-z0-9])""").find(m)
        if (kMatch != null) {
            val v = kMatch.groupValues[1].toIntOrNull()
            if (v != null && v in 4..2000) return v * 1024
        }
        return when {
            m.contains("gemini") -> 1_000_000
            m.contains("claude") -> 200_000
            m.contains("gpt-4o") || m.contains("gpt-4.1") || m.contains("gpt-5") ||
                m.contains("o3") || m.contains("o4-mini") -> 128_000
            m.contains("deepseek") -> 65_536
            m.contains("qwen") -> 131_072
            m.contains("kimi") || m.contains("moonshot") -> 131_072
            m.contains("glm") -> 128_000
            else -> DEFAULT_CONTEXT_WINDOW
        }
    }

    data class Budget(
        val contextWindowTokens: Int,
        val reservedCompletionTokens: Int,
        val thresholdTokens: Int,
        val retainTokens: Int,
    )

    /**
     * 阈值 = min(窗口×0.80, 窗口−输出预留−2048) × pressureScale（上下文超限重试时可传入更小 scale 压得更狠）。
     * 保留尾部默认占消息预算 16%（对齐 dsh RETAIN_RATIO），且必须明显小于触发阈值。
     */
    fun resolveBudget(
        contextWindowTokens: Int,
        maxOutputTokens: Int,
        pressureScale: Double = 1.0,
        retainScale: Double = 1.0,
    ): Budget {
        val cw = contextWindowTokens.coerceIn(8_192, 10_000_000)
        val completion = minOf(if (maxOutputTokens > 0) maxOutputTokens else 8_192, cw / 4)
        val baseThreshold = minOf((cw * 0.80).toInt(), cw - completion - 2_048)
        val threshold = (baseThreshold * pressureScale).toInt().coerceAtLeast(MIN_THRESHOLD_TOKENS)
        val baseRetain = ((cw - completion) * 0.16).toInt().coerceAtLeast(MIN_RETAIN_TOKENS)
        val retain = ((baseRetain * retainScale).toInt())
            .coerceIn(MIN_RETAIN_TOKENS, (threshold * 0.45).toInt().coerceAtLeast(MIN_RETAIN_TOKENS))
        return Budget(cw, completion, threshold, retain)
    }

    /** 粗略 token 估算：ASCII 约 4 字符 1 token，非 ASCII（中文等）约 0.75 token/字。 */
    fun estimateTokens(text: String?): Int {
        if (text.isNullOrEmpty()) return 0
        var ascii = 0
        var nonAscii = 0
        for (c in text) {
            if (c.code < 128) ascii++ else nonAscii++
        }
        return ((ascii / 4.0) + (nonAscii * 0.75)).toInt()
    }

    fun estimateTokens(items: List<String?>): Int = items.sumOf { estimateTokens(it) + 6 }

    /**
     * Unicode 代理对安全的头尾裁剪（按字符预算裁切，边界不切开 surrogate pair）。
     * 超过 [thresholdChars] 且首尾预算小于全文时才裁剪，输出形如 head\n...[omitted N chars in middle]...\ntail。
     */
    fun pruneText(text: String, thresholdChars: Int, headChars: Int, tailChars: Int): String {
        if (thresholdChars <= 0 || text.length <= thresholdChars) return text
        if (headChars + tailChars + 64 >= text.length) return text
        var headEnd = headChars.coerceIn(0, text.length)
        while (headEnd > 0 && Character.isHighSurrogate(text[headEnd - 1])) headEnd--
        var tailStart = (text.length - tailChars).coerceIn(headEnd, text.length)
        while (tailStart < text.length && Character.isLowSurrogate(text[tailStart])) tailStart++
        val omitted = (tailStart - headEnd).coerceAtLeast(0)
        return buildString(text.length - omitted + 48) {
            append(text, 0, headEnd)
            append("\n...[omitted ").append(omitted).append(" chars in middle]...\n")
            append(text, tailStart, text.length)
        }
    }

    /** 配平与保留起点计算用的消息元数据（避免纯算法层依赖 org.json）。 */
    data class Meta(
        val role: String,
        val approxTokens: Int,
        val toolCallDelta: Int = 0,
        val isCheckpoint: Boolean = false,
    )

    data class CutPlan(
        /** 在传入列表中被压缩区间的结束下标（不含）；保留区间从 keepFrom 开始。 */
        val keepFrom: Int,
        /** 被压缩的元数据条数（从 [startIndex, keepFrom)）。 */
        val compressCount: Int,
        /** 起始下标（0 或已有检查点之后，检查点本身永不参与二次切分）。 */
        val startIndex: Int,
    )

    fun balancedCuts(metas: List<Meta>): BooleanArray? {
        val cuts = BooleanArray(metas.size + 1)
        var inProgress = 0
        cuts[0] = true
        for (i in metas.indices) {
            inProgress += metas[i].toolCallDelta
            if (inProgress < 0) return null
            cuts[i + 1] = inProgress == 0
        }
        return cuts
    }

    /**
     * 按尾部 token 预算选保留区，再把切点校正到工具配平处。
     * 若列表首条（非 system 后）已是压缩检查点（isCheckpoint），它不被当普通 user 轮次切走。
     * 返回 null 表示无需压缩或配平后切不出有效区间。
     */
    fun selectCut(metas: List<Meta>, retainTokens: Int, minKeep: Int = 2): CutPlan? {
        val minStart = if (metas.firstOrNull()?.isCheckpoint == true) 1 else 0
        if (metas.size - minStart <= minKeep + 1) return null

        // 从最新往旧装尾部预算
        var tailTokens = 0
        var rawKeepFrom = metas.size
        for (i in metas.lastIndex downTo 0) {
            tailTokens += metas[i].approxTokens
            rawKeepFrom = i
            if (tailTokens >= retainTokens && (metas.size - i) >= minKeep) break
        }
        if (rawKeepFrom <= minStart || metas.size - rawKeepFrom < minKeep) return null

        val cuts = balancedCuts(metas) ?: return null
        val safeKeepFrom = (rawKeepFrom until metas.size - minKeep + 1).firstOrNull { cuts[it] }
            ?: return null
        if (safeKeepFrom <= minStart) return null
        return CutPlan(keepFrom = safeKeepFrom, compressCount = safeKeepFrom - minStart, startIndex = minStart)
    }

    /** 纯 Kotlin 本地兜底摘要条目（LLM 摘要不可用或失败时使用）。 */
    data class TurnDigest(
        val goal: String?,
        val conclusion: String?,
        val changedFiles: List<String>,
        val errors: List<String>,
    )

    fun buildFallbackSummary(turns: List<TurnDigest>, previousSummary: String?, maxChars: Int = 6_000): String {
        val sb = StringBuilder()
        if (!previousSummary.isNullOrBlank()) {
            val cleanPrev = previousSummary
                .replace("<compacted-summary>", "")
                .replace("</compacted-summary>", "")
                .trim()
            if (cleanPrev.isNotBlank()) {
                sb.appendLine("[早期上下文要点（仍有效的结论继续沿用）]")
                sb.appendLine(cleanPrev.take(2_200))
                sb.appendLine()
            }
        }
        sb.appendLine("[后续执行记录]")
        turns.forEachIndexed { idx, turn ->
            val goal = turn.goal?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("以下是") }
            if (goal != null) sb.appendLine("${idx + 1}. 目标：${goal.take(220).replace('\n', ' ')}")
            turn.conclusion?.trim()?.takeIf { it.isNotEmpty() }?.let {
                sb.appendLine("   结论：${it.take(360).replace('\n', ' ')}")
            }
            if (turn.changedFiles.isNotEmpty()) {
                sb.appendLine("   改动文件：${turn.changedFiles.distinct().take(30).joinToString(", ")}")
            }
            turn.errors.take(3).forEach { e ->
                val clean = e.trim().replace('\n', ' ').take(240)
                if (clean.isNotEmpty()) sb.appendLine("   待处理报错：$clean")
            }
        }
        val out = sb.toString().trim()
        return if (out.length > maxChars) pruneText(out, maxChars + 1, maxChars - 400, 300) else out
    }
}
