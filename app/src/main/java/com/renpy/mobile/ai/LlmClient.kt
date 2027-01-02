package com.renpy.mobile.ai

import com.renpy.mobile.ai.AiConfig.ApiFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import com.renpy.mobile.i18n.t

/**
 * 大模型客户端：纯标准库实现（HttpURLConnection + SSE），不引入 OkHttp。
 *
 * 支持三种协议：
 * - [ApiFormat.OPENAI]：Chat Completions，DeepSeek / 中转站 / Kimi / 通义 / OpenAI
 * - [ApiFormat.ANTHROPIC]：Messages API（x-api-key + anthropic-version）
 * - [ApiFormat.GOOGLE]：Gemini generateContent（x-goog-api-key）
 *
 * 关键修复：
 * 1. 中转站 403 client_not_allowed —— 按 User-Agent 白名单放行，补自定义 UA 头；
 * 2. DeepSeek 日志刷 "null" —— 严格过滤 null/"null"/空 content，并兼容非流式响应；
 * 3. URL 归一化 —— 用户粘贴 .../v1/responses 或 .../chat/completions 都能纠正到 .../v1。
 */
object LlmClient {

    /** 当前正在读取的连接，停止生成时主动 disconnect 以打断阻塞中的 readLine。 */
    @Volatile
    private var activeConn: HttpURLConnection? = null

    /** 立即打断当前流式请求（连接会被断开，readLine 抛异常退出）。 */
    fun cancelCurrent() {
        activeConn?.disconnect()
    }

    data class Message(
        val role: String,
        val content: String?,
        val toolCalls: JSONArray? = null,
        val toolCallId: String? = null,
        val name: String? = null,
        /** 多模态附件（图片/音频/文件），仅 user 消息携带；各协议构造函数分别编码。 */
        val attachments: List<AiAttachment> = emptyList(),
        /** 是否为压缩检查点消息（后续压缩时整体合并，不当作普通用户新轮次切分）。 */
        val contextCheckpoint: Boolean = false,
    )

    data class ToolCall(val index: Int, val id: String, val name: String, val arguments: String)

    data class ModelInfo(val id: String, val ownedBy: String? = null)

    data class BalanceInfo(val ok: Boolean, val display: String, val raw: String = "")

    sealed interface StreamEvent {
        data class TextDelta(val text: String) : StreamEvent
        /** 模型的思考/推理过程（deepseek-reasoner reasoning_content、Claude thinking 等）。 */
        data class ReasoningDelta(val text: String) : StreamEvent
        data class ToolCalls(val calls: List<ToolCall>) : StreamEvent
        data class Done(val finishReason: String) : StreamEvent
        data class Error(val message: String, val kind: LlmFailureKind = LlmFailureKind.UNKNOWN) : StreamEvent
        /** 一次重试即将发生（供 UI 展示状态），attempt 从 1 开始。 */
        data class Retry(val attempt: Int, val maxAttempts: Int, val kind: LlmFailureKind, val backoffMs: Long) : StreamEvent
        /** 服务端返回的真实 token 用量（若上游下发 usage），供上下文水位校准。 */
        data class Usage(val promptTokens: Int, val completionTokens: Int) : StreamEvent
    }

    /**
     * 稳定失败分类（对齐 dsh-go pkg/llm 的 LlmFailureKind）。
     * 按状态码 + 文本特征分类，路由决策依据 Kind 而非散落的字符串匹配；
     * 只有 [retryable] 为 true 的类别才会进入重试中间件。
     */
    enum class LlmFailureKind(val retryable: Boolean) {
        OVERLOAD(true),          // 服务端过载 / 5xx / 超时
        RATE_LIMIT(true),        // 429 限流
        RESPONSE_REFUSAL(false), // 403 拒绝 / UA 白名单
        CONTEXT_OVERFLOW(false), // 上下文超长
        QUOTA(false),            // 余额 / 额度不足
        EMPTY_RESPONSE(false),   // 空响应
        INVALID_CREDENTIAL(false), // 401 / 无效 Key
        NETWORK(true),           // 网络抖动 / 连接中断（可重试）
        UNKNOWN(false),          // 未知，保守不重试
    }

    /** 重试策略：仅 overload / rate-limit 重试，指数退避 + 抖动（对齐 dsh-go RetryConfig）。 */
    data class RetryConfig(
        val maxAttempts: Int = 3,
        val baseBackoffMs: Long = 500L,
        val maxBackoffMs: Long = 8_000L,
        val jitter: Double = 0.2,
    )

    /**
     * 精确额度不足特征：不用裸 "insufficient" / "credit" / "quota"，避免把
     * "insufficient permissions"（403 权限不足）误判成欠费。
     */
    internal fun isQuotaText(lower: String): Boolean = listOf(
        "insufficient_quota", "insufficient balance", "insufficient account balance",
        "insufficient credit", "balance is insufficient", "not enough balance",
        "out of credits", "out of balance", "exceeded your current quota",
        "billing hard limit", "billing_hard_limit", "hard limit reached", "remaining quota",
        "余额不足", "余额已不足", "账户余额不足", "额度不足", "欠费",
    ).any { lower.contains(it) }

    /**
     * 精确上下文超长特征：不用裸 "token" / "maximum" / "context"，
     * 避免 "max_tokens must be integer"、"context param invalid" 被误判为上下文爆窗。
     */
    internal fun isContextOverflowText(lower: String): Boolean = listOf(
        "context_length_exceeded", "context_window_exceeded", "context length exceeded",
        "context window exceeded", "maximum context length", "maximum context window",
        "context length limit", "exceed context length", "exceeds context length",
        "exceeds the context window", "prompt is too long", "prompt too long",
        "request entity too large", "too many tokens", "token limit exceeded",
        "reduce the length of the messages", "reduce your prompt",
        "maximum number of tokens", "token count exceeds", "exceeds the maximum number of tokens",
        "input is too long", "input too long", "input exceeds", "上下文超长", "上下文长度",
        "超出上下文", "超过上下文", "上下文已满", "token 数超过", "令牌数超过",
    ).any { lower.contains(it) }

    fun classifyFailure(code: Int, body: String): LlmFailureKind {
        val lower = body.lowercase()
        val isQuota = isQuotaText(lower)
        val isContext = isContextOverflowText(lower)
        return when {
            code == 401 -> LlmFailureKind.INVALID_CREDENTIAL
            code == 413 -> LlmFailureKind.CONTEXT_OVERFLOW
            code == 429 -> if (isQuota) LlmFailureKind.QUOTA else LlmFailureKind.RATE_LIMIT
            code in 500..599 -> LlmFailureKind.OVERLOAD
            code == 408 -> LlmFailureKind.OVERLOAD
            code == 400 || code == 422 -> when {
                isContext -> LlmFailureKind.CONTEXT_OVERFLOW
                isQuota -> LlmFailureKind.QUOTA
                else -> LlmFailureKind.RESPONSE_REFUSAL
            }
            code == 403 -> LlmFailureKind.RESPONSE_REFUSAL
            isContext -> LlmFailureKind.CONTEXT_OVERFLOW
            isQuota -> LlmFailureKind.QUOTA
            else -> LlmFailureKind.UNKNOWN
        }
    }

    /** 流内错误体（HTTP 200 但 body/SSE 携带 error）分类：很多中转站把上下文超限放在 SSE error 里返回。 */
    internal fun classifyStreamError(body: String): LlmFailureKind {
        val lower = body.lowercase()
        return when {
            isContextOverflowText(lower) -> LlmFailureKind.CONTEXT_OVERFLOW
            isQuotaText(lower) -> LlmFailureKind.QUOTA
            lower.contains("rate limit") || lower.contains("too many requests") || lower.contains("过载") || lower.contains("繁忙") -> LlmFailureKind.RATE_LIMIT
            lower.contains("unauthorized") || lower.contains("invalid api key") || lower.contains("incorrect api key") -> LlmFailureKind.INVALID_CREDENTIAL
            else -> LlmFailureKind.UNKNOWN
        }
    }

    /** 指数退避 + 抖动：base * 2^(attempt-1)，封顶 max，再乘 (1 ± jitter)。 */
    private fun backoffMs(attempt: Int, cfg: RetryConfig): Long {
        val exponential = cfg.baseBackoffMs * (1L shl (attempt - 1))
        val capped = minOf(exponential, cfg.maxBackoffMs)
        val factor = 1.0 + (Random.nextDouble() * 2 - 1) * cfg.jitter
        return (capped * factor).toLong().coerceAtLeast(0L)
    }

    // ------------------------------------------------------------------
    // 聊天主入口
    // ------------------------------------------------------------------

    suspend fun chatStream(
        config: AiConfig.Config,
        messages: List<Message>,
        tools: List<JSONObject>,
        onEvent: (StreamEvent) -> Unit,
        /** 取消令牌：返回 true 时立即中断网络读取与解析，用于「停止生成」。 */
        shouldStop: () -> Boolean = { false },
    ): Unit = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val endpoint = resolveEndpoint(config)
            val body = when (config.format) {
                ApiFormat.OPENAI -> openAiBody(config, messages, tools)
                ApiFormat.ANTHROPIC -> anthropicBody(config, messages, tools)
                ApiFormat.GOOGLE -> googleBody(config, messages, tools)
            }

            // —— 连接建立阶段：带稳定分类的指数退避重试（对齐 dsh-go RetryMiddleware）——
            // 只在「尚未流出任何文本」时重试，避免流式输出中途重试导致正文重复。
            val retryCfg = RetryConfig()
            var attempt = 0
            var code = -1
            var lastErrBody = ""
            var lastKind = LlmFailureKind.UNKNOWN
            var established = false
            while (!established && attempt < retryCfg.maxAttempts && !shouldStop()) {
                attempt++
                conn?.disconnect()
                conn = null
                activeConn = null
                try {
                    conn = openConnection(endpoint, config)
                    activeConn = conn
                    applyHeaders(conn, config)
                    conn.outputStream.use {
                        it.write(body.toString().toByteArray(StandardCharsets.UTF_8))
                    }
                    code = conn.responseCode
                    if (code in 200..299) {
                        established = true
                        break
                    }
                    lastErrBody = readError(conn)
                    lastKind = classifyFailure(code, lastErrBody)
                } catch (e: Exception) {
                    if (shouldStop()) break
                    lastKind = LlmFailureKind.NETWORK
                    lastErrBody = e.message ?: ""
                    code = -1
                }
                // 可重试类别且还有次数 → 退避后重连；退避等待可被 shouldStop 分段打断。
                if (!established && lastKind.retryable && attempt < retryCfg.maxAttempts && !shouldStop()) {
                    val backoff = backoffMs(attempt, retryCfg)
                    onEvent(StreamEvent.Retry(attempt, retryCfg.maxAttempts, lastKind, backoff))
                    var waited = 0L
                    while (waited < backoff && !shouldStop()) {
                        val step = minOf(100L, backoff - waited)
                        delay(step)
                        waited += step
                    }
                }
            }
            if (shouldStop()) { onEvent(StreamEvent.Error(t("已停止生成"))); return@withContext }
            if (!established) {
                val msg = if (code in 100..599) describeHttpError(code, lastErrBody)
                          else lastErrBody.take(300).ifBlank { t("网络请求失败") }
                onEvent(StreamEvent.Error(msg, lastKind))
                return@withContext
            }
            val readyConn: HttpURLConnection = conn ?: run {
                onEvent(StreamEvent.Error(t("网络请求失败")))
                return@withContext
            }

            // 先按 SSE 逐行解析；若整段响应没有 data: 行，视为非流式 JSON 兜底解析。
            val parser = StreamParser(config.format, onEvent)
            var sawDataLine = false
            val rawBuffer = StringBuilder()
            BufferedReader(
                InputStreamReader(readyConn.inputStream, StandardCharsets.UTF_8)
            ).use { reader ->
                var line: String? = null
                while (!shouldStop() && reader.readLine().also { line = it } != null) {
                    val ln = line ?: break
                    rawBuffer.append(ln).append('\n')
                    val payload = sseData(ln) ?: continue
                    if (payload == "[DONE]") continue
                    sawDataLine = true
                    val chunk = runCatching { JSONObject(payload) }.getOrNull() ?: continue
                    parser.accept(chunk)
                    if (shouldStop()) break
                }
            }
            // 用户主动停止：不触发 finish()（避免误发射工具调用/正常 Done），直接收尾。
            if (shouldStop()) {
                onEvent(StreamEvent.Error(t("已停止生成")))
                return@withContext
            }

            if (!sawDataLine) {
                // 非流式：整段响应是一个 JSON 对象
                val whole = runCatching { JSONObject(rawBuffer.toString().trim()) }.getOrNull()
                if (whole != null) {
                    if (whole.has("error")) {
                        val msg = whole.optJSONObject("error")?.optString("message", whole.toString()) ?: whole.toString()
                        onEvent(StreamEvent.Error(t("接口返回错误：") + msg, classifyStreamError(msg)))
                        return@withContext
                    }
                    parser.acceptWhole(whole)
                } else if (rawBuffer.isNotBlank()) {
                    onEvent(StreamEvent.Error(t("无法解析响应：") + rawBuffer.toString().take(200)))
                    return@withContext
                }
            }

            parser.finish()
        } catch (e: Exception) {
            if (shouldStop()) onEvent(StreamEvent.Error(t("已停止生成")))
            else onEvent(StreamEvent.Error(e.message?.take(300) ?: t("网络请求失败")))
        } finally {
            activeConn = null
            conn?.disconnect()
        }
    }

    // ------------------------------------------------------------------
    // 模型列表
    // ------------------------------------------------------------------

    /**
     * 干净的 GET 连接：不启用 doOutput（HttpURLConnection 上 GET + doOutput=true 会抛 ProtocolException
     * 或被改成 POST）、不写 Content-Type，超时收紧到 10s/15s（聊天用的 120s 读超时会把探测拖成几分钟）。
     * 参考 dsh-go 余额查询：仅带 Authorization 与 Accept: application/json 的轻量请求。
     */
    private fun openGetConnection(url: String, config: AiConfig.Config): HttpURLConnection {
        return (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            useCaches = false
            connectTimeout = 10_000
            readTimeout = 15_000
            requestMethod = "GET"
            doInput = true
            doOutput = false
            setRequestProperty("Accept", "application/json")
            val ua = config.userAgent.trim().ifBlank { "RenPyndIDE/1.0" }
            setRequestProperty("User-Agent", ua)
            val key = config.apiKey.trim()
            when (config.format) {
                ApiFormat.OPENAI -> if (key.isNotEmpty()) setRequestProperty("Authorization", "Bearer $key")
                ApiFormat.ANTHROPIC -> {
                    if (key.isNotEmpty()) setRequestProperty("x-api-key", key)
                    setRequestProperty("anthropic-version", "2023-06-01")
                }
                ApiFormat.GOOGLE -> if (key.isNotEmpty()) setRequestProperty("x-goog-api-key", key)
            }
        }
    }

    /** 清理用户粘贴的地址：剥掉完整对话/消息端点后缀与末尾斜杠，保留 base 与协议前缀（如 /v1）。 */
    private fun cleanBaseUrl(raw: String): String? {
        var s = raw.trim().trimEnd('/')
        if (s.isEmpty()) return null
        val suffixes = listOf(
            "/chat/completions", "/responses", "/messages", "/completions",
            "/embeddings", "/models", ":streamGenerateContent", ":generateContent",
        )
        var changed = true
        while (changed) {
            changed = false
            for (suf in suffixes) {
                if (s.endsWith(suf, ignoreCase = true)) {
                    s = s.dropLast(suf.length).trimEnd('/')
                    changed = true
                }
            }
        }
        if (!s.startsWith("http://") && !s.startsWith("https://")) return null
        return s
    }

    /** 模型列表候选地址（按优先级去重）。兼容带/不带 /v1、带 /anthropic 后缀与 Gemini 根域名。 */
    internal fun modelsCandidates(baseUrl: String, format: ApiFormat): List<String> {
        val clean = cleanBaseUrl(baseUrl) ?: return emptyList()
        val origin = originOf(clean)
        if (origin.isBlank()) return emptyList()
        val out = LinkedHashSet<String>()
        fun add(u: String) = out.add(u.trimEnd('/'))
        when (format) {
            ApiFormat.GOOGLE -> {
                var b = clean
                if (!b.contains("/v1beta") && !b.contains("/v1/") && !b.endsWith("/v1")) b = "$b/v1beta"
                add(if (b.endsWith("/models")) b else "$b/models")
            }
            ApiFormat.ANTHROPIC -> {
                add(if (clean.endsWith("/models")) clean else "$clean/models")
                val root = if (clean.endsWith("/anthropic")) clean.removeSuffix("/anthropic") else clean
                if (root != clean) {
                    add("$root/v1/models")
                    add("$root/models")
                } else {
                    add("$origin/v1/models")
                    add("$origin/models")
                }
            }
            ApiFormat.OPENAI -> {
                add(if (clean.endsWith("/models")) clean else "$clean/models")
                val root = if (clean.endsWith("/anthropic")) clean.removeSuffix("/anthropic") else clean
                if (root != clean) {
                    add("$root/v1/models")
                    add("$root/models")
                }
                if (!clean.endsWith("/v1")) add("$origin/v1/models") else add("$origin/models")
            }
        }
        return out.toList().take(4)
    }

    /** 解析常见模型列表 JSON：OpenAI {data:[...]}、{models:[...]}、裸数组、字符串项或含 name 的对象。 */
    private fun parseModelItems(text: String): List<ModelInfo> {
        val trimmed = text.trim()
        val arr: JSONArray = when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            else -> {
                val root = JSONObject(trimmed)
                val direct = listOf("data", "models", "list", "result").firstNotNullOfOrNull { k ->
                    root.optJSONArray(k)
                }
                val nested = root.optJSONObject("data")?.optJSONArray("models")
                direct ?: nested ?: throw java.io.IOException("响应中没有模型数组字段")
            }
        }
        val seen = LinkedHashSet<String>()
        for (i in 0 until arr.length()) {
            val item = arr.opt(i)
            val rawId: String
            when (item) {
                is String -> rawId = item
                is JSONObject -> rawId = item.optString("id").ifBlank { item.optString("name") }
                else -> continue
            }
            val id = rawId.removePrefix("models/").trim()
            if (id.isNotEmpty()) seen.add(id)
        }
        return seen.map { ModelInfo(it) }
    }

    suspend fun listModels(config: AiConfig.Config): Result<List<ModelInfo>> = withContext(Dispatchers.IO) {
        val candidates = modelsCandidates(config.baseUrl, config.format)
        if (candidates.isEmpty()) return@withContext Result.failure(java.io.IOException("API 地址无效，请填写以 http/https 开头的地址"))
        var lastError = "未获取到模型"
        for (url in candidates) {
            var conn: HttpURLConnection? = null
            try {
                conn = openGetConnection(url, config)
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() } ?: ""
                if (code in 200..299) {
                    val models = runCatching { parseModelItems(text) }.getOrElse {
                        lastError = "返回不是有效模型 JSON（$url）"
                        continue
                    }
                    if (models.isNotEmpty()) return@withContext Result.success(models)
                    lastError = "接口成功但模型列表为空（$url）"
                } else {
                    val detail = text.take(160).replace('\n', ' ')
                    lastError = "HTTP $code${if (detail.isNotBlank()) "：$detail" else ""}（$url）"
                }
            } catch (e: Exception) {
                lastError = "${e.javaClass.simpleName}: ${e.message ?: "网络连接失败"}"
            } finally {
                conn?.disconnect()
            }
        }
        Result.failure(java.io.IOException(lastError))
    }

    /**
     * 余额候选端点（参考 dsh-go 与常见平台规则）：DeepSeek 走根域 /user/balance，
     * Moonshot/Kimi 走 /v1/users/me/balance，OpenRouter 走 /api/v1/credits，硅基流动走 /v1/user/info，
     * 其余 OpenAI 中转/NewAPI 常见路径兜底；不拼接在 /anthropic 协议子路径下。
     */
    internal fun balanceCandidates(baseUrl: String): List<String> {
        val clean = cleanBaseUrl(baseUrl) ?: return emptyList()
        val origin = originOf(clean)
        if (origin.isBlank()) return emptyList()
        val host = runCatching { java.net.URI(origin).host.orEmpty().lowercase() }.getOrDefault("")
        val rootClean = if (clean.endsWith("/anthropic")) clean.removeSuffix("/anthropic") else clean
        val out = LinkedHashSet<String>()
        when {
            host.contains("deepseek") -> out.add("$origin/user/balance")
            host.contains("moonshot") || host.contains("kimi") -> {
                out.add("$origin/v1/users/me/balance")
                out.add("$origin/v1/balance")
            }
            host.contains("openrouter") -> {
                out.add("$origin/api/v1/credits")
                out.add("$origin/api/v1/auth/key")
            }
            host.contains("siliconflow") -> out.add("$origin/v1/user/info")
        }
        out.add("$origin/user/balance")
        if (rootClean.endsWith("/v1")) out.add("$rootClean/users/me/balance")
        out.add("$origin/v1/users/me/balance")
        out.add("$origin/api/v1/credits")
        out.add("$origin/api/user/self")
        out.add("$origin/v1/dashboard/billing/subscription")
        out.add("$origin/v1/dashboard/billing/credit_grants")
        out.add("$origin/v1/user/info")
        return out.toList().take(9)
    }

    private fun numText(o: JSONObject, key: String): String? {
        if (!o.has(key) || o.isNull(key)) return null
        return o.optString(key).takeIf { it.isNotBlank() && it != "null" }
    }

    /** 优先识别已知精确余额结构（DeepSeek balance_infos、OpenRouter credits、OpenAI credit_grants），再退回通用字段扫描。 */
    private fun parseBalanceDisplay(root: JSONObject): String? {
        val infos = root.optJSONArray("balance_infos")
        if (infos != null && infos.length() > 0) {
            var chosen = infos.optJSONObject(0)
            for (i in 0 until infos.length()) {
                val it = infos.optJSONObject(i)
                if (it != null && it.optString("currency").equals("CNY", true)) { chosen = it; break }
            }
            if (chosen != null) {
                val cur = when (chosen.optString("currency").uppercase()) {
                    "CNY" -> "¥"; "USD" -> "$"; else -> chosen.optString("currency") + " "
                }
                val total = numText(chosen, "total_balance") ?: "0"
                val granted = numText(chosen, "granted_balance")
                val topped = numText(chosen, "topped_up_balance")
                val extra = mutableListOf<String>()
                if (topped != null) extra.add("充值 $cur$topped")
                if (granted != null) extra.add("赠送 $cur$granted")
                val unavailable = !chosen.optBoolean("is_available", true)
                return "总余额 $cur$total" + (if (extra.isNotEmpty()) "（${extra.joinToString("，")}）" else "") +
                    (if (unavailable) "（账户当前不可用）" else "")
            }
        }
        val dataObj = root.optJSONObject("data")
        for (o in listOfNotNull(root, dataObj)) {
            val credits = numText(o, "total_credits")
            if (credits != null) {
                val total = credits.toDoubleOrNull() ?: 0.0
                val used = o.optString("total_usage").toDoubleOrNull() ?: 0.0
                return "剩余额度 $%.2f（总额 $%.2f，已用 $%.2f）".format(total - used, total, used)
            }
            val avail = numText(o, "total_available")
            if (avail != null && (o.has("total_granted") || o.has("total_used"))) {
                return "可用额度 $%.2f（已用 $%.2f）".format(avail.toDoubleOrNull() ?: 0.0, o.optString("total_used").toDoubleOrNull() ?: 0.0)
            }
            val limitRem = numText(o, "limit_remaining")
            if (limitRem != null) return "剩余额度 $limitRem"
        }
        val fields = findBalanceFields(root)
        if (fields.isEmpty()) return null
        return fields.entries.take(5).joinToString("  ·  ") { (k, v) -> "$k：$v" }
    }

    private fun probeBalanceOnce(url: String, config: AiConfig.Config): Pair<BalanceInfo, Int> {
        var conn: HttpURLConnection? = null
        return try {
            conn = openGetConnection(url, config)
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() } ?: ""
            if (code in 200..299) {
                val parsed = runCatching { parseBalanceDisplay(JSONObject(text)) }.getOrNull()
                if (parsed != null) Pair(BalanceInfo(true, parsed, text.take(600)), code)
                else Pair(BalanceInfo(false, "端点可达但未识别余额字段：${text.take(160)}"), code)
            } else {
                Pair(BalanceInfo(false, "HTTP $code", text.take(300)), code)
            }
        } catch (e: Exception) {
            Pair(BalanceInfo(false, "${e.javaClass.simpleName}: ${e.message ?: "请求失败"}"), -1)
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun fetchBalance(config: AiConfig.Config): BalanceInfo = withContext(Dispatchers.IO) {
        val candidates = balanceCandidates(config.baseUrl)
        if (candidates.isEmpty()) return@withContext BalanceInfo(false, "API 地址无效，请先填写接口地址")
        var lastFail: BalanceInfo? = null
        var sawSuccessEndpointWithoutFields = false
        var sawNonAuthHttp = false
        // 每批 3 个并发请求，任一批拿到有效余额立即返回，避免 9 个端点串行干等几分钟
        val resultHolder: BalanceInfo? = kotlinx.coroutines.coroutineScope {
            for (batch in candidates.chunked(3)) {
                val deferred = batch.map { u -> async { Pair(u, probeBalanceOnce(u, config)) } }
                val results = deferred.map { it.await() }
                for ((_, pair) in results) {
                    val (info, code) = pair
                    if (info.ok) return@coroutineScope info
                    lastFail = info
                    if (code in 200..299) sawSuccessEndpointWithoutFields = true
                    if (code != 401 && code != 403 && code != -1) sawNonAuthHttp = true
                }
                val allAuthFailed = results.all { (_, p) -> p.second == 401 || p.second == 403 }
                if (allAuthFailed && !sawNonAuthHttp) break
            }
            null
        }
        if (resultHolder != null) return@withContext resultHolder
        if (!sawNonAuthHttp && lastFail != null) {
            return@withContext BalanceInfo(false, "接口拒绝访问或密钥无权限（401/403），请确认 Key 填写正确且账户支持查询余额")
        }
        if (sawSuccessEndpointWithoutFields) {
            return@withContext BalanceInfo(false, "该服务未开放标准余额查询接口或返回格式无法识别，已尝试常见端点", lastFail?.raw ?: "")
        }
        BalanceInfo(false, "未找到可用余额接口（已并发探测 ${candidates.size} 个常见地址，最后错误：${lastFail?.display ?: "无响应"}）")
    }

    // ------------------------------------------------------------------
    // 请求构造
    // ------------------------------------------------------------------

    /** OpenAI 风格 content parts：文本 + 多模态附件。 */
    private fun openAiParts(m: Message): JSONArray {
        val parts = JSONArray()
        m.content?.takeIf { it.isNotBlank() }?.let {
            parts.put(JSONObject().put("type", "text").put("text", it))
        }
        for (a in m.attachments) {
            when (a.kind) {
                AiAttachment.Kind.IMAGE -> parts.put(JSONObject()
                    .put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:${a.mime};base64,${a.base64}")))
                AiAttachment.Kind.AUDIO -> {
                    // 音频用标准 input_audio part；多数中转站不支持，失败由重试/错误分类兜底。
                    val fmt = audioFormat(a.mime, a.name)
                    parts.put(JSONObject().put("type", "input_audio")
                        .put("input_audio", JSONObject().put("data", a.base64).put("format", fmt)))
                }
                AiAttachment.Kind.FILE -> {
                    val body = a.textContent
                    if (!body.isNullOrBlank()) {
                        parts.put(JSONObject().put("type", "text")
                            .put("text", "[文件 ${a.name} 内容]\n$body\n[文件结束]"))
                    } else {
                        // 二进制文件：多数模型读不了裸 base64，明确告知名称与体积，避免浪费 token。
                        parts.put(JSONObject().put("type", "text")
                            .put("text", "[附件文件 ${a.name}（${a.mime}，${a.sizeBytes / 1024}KB，二进制内容已省略）]"))
                    }
                }
            }
        }
        return parts
    }

    /** 由 MIME 或扩展名推断 OpenAI input_audio 的 format。 */
    private fun audioFormat(mime: String, name: String): String = when {
        mime.contains("mpeg") || mime.contains("mp3") || name.endsWith(".mp3", true) -> "mp3"
        mime.contains("wav") || name.endsWith(".wav", true) -> "wav"
        mime.contains("ogg") || name.endsWith(".ogg", true) -> "ogg"
        mime.contains("flac") || name.endsWith(".flac", true) -> "flac"
        mime.contains("mp4") || mime.contains("m4a") || name.endsWith(".m4a", true) -> "m4a"
        else -> "wav"
    }

    private fun openAiBody(config: AiConfig.Config, messages: List<Message>, tools: List<JSONObject>): JSONObject {
        val msgArr = JSONArray()
        for (m in messages) {
            val o = JSONObject().put("role", m.role)
            if (m.attachments.isEmpty()) {
                if (m.content != null) o.put("content", m.content)
            } else {
                // OpenAI 多模态：content 为 part 数组（文本 + 图片 data URL / 音频 / 文件正文）。
                o.put("content", openAiParts(m))
            }
            if (m.toolCalls != null) o.put("tool_calls", m.toolCalls)
            if (m.toolCallId != null) o.put("tool_call_id", m.toolCallId)
            if (m.name != null) o.put("name", m.name)
            msgArr.put(o)
        }
        return JSONObject().apply {
            put("model", config.model)
            put("messages", msgArr)
            put("stream", true)
            if (tools.isNotEmpty()) put("tools", JSONArray().apply { tools.forEach { put(it) } })
            put("temperature", config.temperature)
            if (config.maxTokens > 0) put("max_tokens", config.maxTokens)
            // 思考强度：仅当用户显式选择档位（非 OFF）时下发 reasoning_effort。
            // OpenAI o 系列原生支持；DeepSeek / 多数中转站会忽略该字段，不影响普通模型。
            config.reasoningEffort.openAiValue?.let { put("reasoning_effort", it) }
        }
    }

    /** Anthropic 风格 content blocks：文本 + image/base64 + 文件正文。 */
    private fun anthropicParts(m: Message): JSONArray {
        val parts = JSONArray()
        m.content?.takeIf { it.isNotBlank() }?.let {
            parts.put(JSONObject().put("type", "text").put("text", it))
        }
        for (a in m.attachments) {
            when (a.kind) {
                AiAttachment.Kind.IMAGE -> parts.put(JSONObject()
                    .put("type", "image")
                    .put("source", JSONObject()
                        .put("type", "base64")
                        .put("media_type", if (a.mime.startsWith("image/")) a.mime else "image/jpeg")
                        .put("data", a.base64)))
                AiAttachment.Kind.AUDIO -> {
                    // Claude 音频输入支持有限，降级为文本说明，避免 400 破坏整轮对话。
                    parts.put(JSONObject().put("type", "text")
                        .put("text", "[音频附件 ${a.name}（${a.mime}），当前模型不支持直接解析音频]"))
                }
                AiAttachment.Kind.FILE -> {
                    val body = a.textContent
                    if (!body.isNullOrBlank()) {
                        parts.put(JSONObject().put("type", "text")
                            .put("text", "[文件 ${a.name} 内容]\n$body\n[文件结束]"))
                    } else {
                        parts.put(JSONObject().put("type", "text")
                            .put("text", "[附件文件 ${a.name}（${a.mime}，${a.sizeBytes / 1024}KB，二进制内容已省略）]"))
                    }
                }
            }
        }
        return parts
    }

    private fun anthropicBody(config: AiConfig.Config, messages: List<Message>, tools: List<JSONObject>): JSONObject {
        val system = StringBuilder()
        val msgArr = JSONArray()
        // Anthropic 要求 user/assistant 角色交替：并发工具结果的多个 tool 消息或连续 user 消息必须合并成一个 user content 块数组
        fun appendBlocks(role: String, blocks: JSONArray) {
            if (blocks.length() == 0) return
            val last = if (msgArr.length() > 0) msgArr.optJSONObject(msgArr.length() - 1) else null
            if (last != null && last.optString("role") == role) {
                val existing = last.optJSONArray("content") ?: JSONArray().apply {
                    when (val c = last.opt("content")) {
                        is String -> if (c.isNotEmpty()) put(JSONObject().put("type", "text").put("text", c))
                        is JSONArray -> for (i in 0 until c.length()) put(c.get(i))
                    }
                }
                for (i in 0 until blocks.length()) existing.put(blocks.get(i))
                last.put("content", existing)
            } else {
                msgArr.put(JSONObject().put("role", role).put("content", blocks))
            }
        }
        for (m in messages) {
            when (m.role) {
                "system" -> system.append(m.content ?: "").append('\n')
                "tool" -> {
                    val block = JSONObject()
                        .put("type", "tool_result")
                        .put("tool_use_id", m.toolCallId ?: "")
                        .put("content", m.content ?: "")
                    appendBlocks("user", JSONArray().put(block))
                }
                "assistant" -> {
                    val contentArr = JSONArray()
                    m.content?.takeIf { it.isNotEmpty() }?.let {
                        contentArr.put(JSONObject().put("type", "text").put("text", it))
                    }
                    m.toolCalls?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val tc = arr.getJSONObject(i)
                            val fn = tc.optJSONObject("function") ?: continue
                            contentArr.put(JSONObject()
                                .put("type", "tool_use")
                                .put("id", str(tc, "id") ?: "tool_$i")
                                .put("name", str(fn, "name") ?: "")
                                .put("input", runCatching { JSONObject(str(fn, "arguments") ?: "{}") }.getOrDefault(JSONObject())))
                        }
                    }
                    appendBlocks("assistant", contentArr)
                }
                "user" -> {
                    if (m.attachments.isEmpty()) {
                        if (!m.content.isNullOrEmpty()) {
                            appendBlocks("user", JSONArray().put(JSONObject().put("type", "text").put("text", m.content)))
                        }
                    } else {
                        appendBlocks("user", anthropicParts(m))
                    }
                }
                else -> appendBlocks("user", JSONArray().put(JSONObject().put("type", "text").put("text", m.content ?: "")))
            }
        }
        return JSONObject().apply {
            put("model", config.model)
            // Claude 扩展思考：budget_tokens 必须 < max_tokens，且 >= 1024。
            // 按思考强度动态抬高 max_tokens，避免开启思考后预算超限报错。
            val effort = config.reasoningEffort
            val budget = effort.budgetTokens
            val maxTokens = if (budget > 0) maxOf(if (config.maxTokens > 0) config.maxTokens else 8192, budget + 4096)
                            else (if (config.maxTokens > 0) config.maxTokens else 8192)
            put("max_tokens", maxTokens)
            put("stream", true)
            if (budget > 0) {
                put("thinking", JSONObject().put("type", "enabled").put("budget_tokens", budget))
            }
            if (system.isNotBlank()) put("system", system.toString().trim())
            put("messages", msgArr)
            if (tools.isNotEmpty()) {
                val t = JSONArray()
                for (tool in tools) {
                    val fn = tool.optJSONObject("function") ?: continue
                    t.put(JSONObject()
                        .put("name", str(fn, "name") ?: "")
                        .put("description", str(fn, "description") ?: "")
                        .put("input_schema", fn.opt("parameters") ?: JSONObject()))
                }
                put("tools", t)
            }
        }
    }

    /** Gemini 风格 parts：文本 + inline_data（图片/音频）+ 文件正文。 */
    private fun googleParts(m: Message): JSONArray {
        val parts = JSONArray()
        m.content?.takeIf { it.isNotBlank() }?.let { parts.put(JSONObject().put("text", it)) }
        for (a in m.attachments) {
            when (a.kind) {
                AiAttachment.Kind.IMAGE, AiAttachment.Kind.AUDIO -> parts.put(JSONObject()
                    .put("inline_data", JSONObject()
                        .put("mime_type", a.mime)
                        .put("data", a.base64)))
                AiAttachment.Kind.FILE -> {
                    val body = a.textContent
                    if (!body.isNullOrBlank()) {
                        parts.put(JSONObject().put("text", "[文件 ${a.name} 内容]\n$body\n[文件结束]"))
                    } else {
                        parts.put(JSONObject().put("text",
                            "[附件文件 ${a.name}（${a.mime}，${a.sizeBytes / 1024}KB，二进制内容已省略）]"))
                    }
                }
            }
        }
        return parts
    }

    private fun googleBody(config: AiConfig.Config, messages: List<Message>, tools: List<JSONObject>): JSONObject {
        val system = StringBuilder()
        val contents = JSONArray()
        for (m in messages) {
            when (m.role) {
                "system" -> system.append(m.content ?: "").append('\n')
                "tool" -> {
                    val resp = JSONObject().put("functionResponse", JSONObject()
                        .put("name", m.name ?: "tool")
                        .put("response", JSONObject().put("result", m.content ?: "")))
                    contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(resp)))
                }
                "assistant" -> {
                    val parts = JSONArray()
                    m.content?.takeIf { it.isNotEmpty() }?.let { parts.put(JSONObject().put("text", it)) }
                    m.toolCalls?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val fn = arr.getJSONObject(i).optJSONObject("function") ?: continue
                            parts.put(JSONObject().put("functionCall", JSONObject()
                                .put("name", str(fn, "name") ?: "")
                                .put("args", runCatching { JSONObject(str(fn, "arguments") ?: "{}") }.getOrDefault(JSONObject()))))
                        }
                    }
                    if (parts.length() > 0) contents.put(JSONObject().put("role", "model").put("parts", parts))
                }
                "user" -> {
                    if (m.attachments.isEmpty()) {
                        contents.put(JSONObject().put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", m.content ?: ""))))
                    } else {
                        contents.put(JSONObject().put("role", "user").put("parts", googleParts(m)))
                    }
                }
                else -> contents.put(JSONObject().put("role", "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", m.content ?: ""))))
            }
        }
        return JSONObject().apply {
            put("contents", contents)
            if (system.isNotBlank()) {
                put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system.toString().trim()))))
            }
            if (tools.isNotEmpty()) {
                val decls = JSONArray()
                for (tool in tools) {
                    val fn = tool.optJSONObject("function") ?: continue
                    decls.put(JSONObject()
                        .put("name", str(fn, "name") ?: "")
                        .put("description", str(fn, "description") ?: "")
                        .put("parameters", fn.opt("parameters") ?: JSONObject()))
                }
                put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)))
            }
            val genConfig = JSONObject().put("temperature", config.temperature)
            if (config.maxTokens > 0) genConfig.put("maxOutputTokens", config.maxTokens)
            // Gemini 2.5 系列用 thinkingConfig.thinkingBudget 控制思考预算。
            // OFF（默认）档不下发该字段，保持模型原有行为、兼容旧配置；选档后才下发预算。
            // 若需彻底关闭 Gemini 思考，属 2.5 特有行为，未来可另加开关。
            val effort = config.reasoningEffort
            if (effort != AiConfig.ReasoningEffort.OFF) {
                genConfig.put("thinkingConfig", JSONObject().put("thinkingBudget", effort.budgetTokens))
            }
            put("generationConfig", genConfig)
        }
    }

    // ------------------------------------------------------------------
    // 流解析
    // ------------------------------------------------------------------

    private class StreamParser(
        private val format: ApiFormat,
        private val onEvent: (StreamEvent) -> Unit,
    ) {
        private val tcAccum = mutableMapOf<Int, MutableToolCall>()
        private var finishReason = "stop"
        private var lastInputTokens = 0
        private var lastOutputTokens = 0
        /** 本轮已输出的正文，用于拦截"流式吐完又补一整段完整文本"导致的重复。 */
        private val emitted = StringBuilder()

        /**
         * 发射正文片段，带去重。
         * 某些兼容接口（/responses、部分中转站）会在逐字流结束后，再发一个
         * 含完整 message.content 的 chunk；若直接追加，整段话就出现两遍。
         * 规则：长度≥16 且已完整出现在历史里 → 判为重放，丢弃。
         * 逐字流式的小片段（1-10 字）不会命中，正常内容不受影响。
         */
        private fun emitText(t: String) {
            if (t.length >= 16 && emitted.contains(t)) return
            // 整段重放的另一种形态：新片段包含已输出全文且更长（补齐式）
            if (t.length >= 24 && emitted.length >= 16 && t.startsWith(emitted.toString())) {
                // 只追加新增的尾部，而不是整段重放
                val tail = t.substring(emitted.length)
                if (tail.isNotBlank()) {
                    emitted.append(tail)
                    onEvent(StreamEvent.TextDelta(tail))
                }
                return
            }
            emitted.append(t)
            onEvent(StreamEvent.TextDelta(t))
        }

        fun accept(chunk: JSONObject) {
            // 接口错误对象（部分中转站用 200 + error 体）
            if (chunk.has("error")) {
                val msg = chunk.optJSONObject("error")?.optString("message", chunk.toString()) ?: chunk.toString()
                onEvent(StreamEvent.Error(t("接口错误：{0}", msg), classifyStreamError(msg)))
                return
            }
            // 先统一提取 usage：OpenAI 最后一个 usage chunk 的 choices 常为空数组，不能放进 acceptOpenAi 被跳过
            extractUsage(chunk)
            when (format) {
                ApiFormat.OPENAI -> acceptOpenAi(chunk)
                ApiFormat.ANTHROPIC -> acceptAnthropic(chunk)
                ApiFormat.GOOGLE -> acceptGoogle(chunk)
            }
        }

        private fun emitUsageIfNew(input: Int, output: Int) {
            if (input > 0 && (input != lastInputTokens || output != lastOutputTokens)) {
                lastInputTokens = input
                lastOutputTokens = output
                onEvent(StreamEvent.Usage(input, output))
            } else if (input == 0 && output > 0 && output != lastOutputTokens) {
                lastOutputTokens = output
                onEvent(StreamEvent.Usage(lastInputTokens, output))
            }
        }

        private fun extractUsage(chunk: JSONObject) {
            when (format) {
                ApiFormat.OPENAI -> {
                    val u = chunk.optJSONObject("usage") ?: return
                    val p = u.optInt("prompt_tokens", u.optInt("promptTokens", 0))
                    val c = u.optInt("completion_tokens", u.optInt("completionTokens", 0))
                    emitUsageIfNew(p, c)
                }
                ApiFormat.ANTHROPIC -> {
                    val u = chunk.optJSONObject("usage")
                        ?: chunk.optJSONObject("message")?.optJSONObject("usage") ?: return
                    val p = u.optInt("input_tokens", 0).let { if (it > 0) it else lastInputTokens }
                    val c = u.optInt("output_tokens", 0)
                    emitUsageIfNew(p, c)
                }
                ApiFormat.GOOGLE -> {
                    val u = chunk.optJSONObject("usageMetadata") ?: return
                    val p = u.optInt("promptTokenCount", lastInputTokens)
                    val c = u.optInt("candidatesTokenCount", lastOutputTokens)
                    emitUsageIfNew(p, c)
                }
            }
        }

        fun acceptWhole(root: JSONObject) = accept(root)

        private fun acceptOpenAi(chunk: JSONObject) {
            val choices = chunk.optJSONArray("choices") ?: return
            if (choices.length() == 0) return
            val c0 = choices.optJSONObject(0) ?: return
            val delta = c0.optJSONObject("delta") ?: c0.optJSONObject("message") ?: JSONObject()
            cleanText(delta.opt("content"))?.let { emitText(it) }
            // 推理/思考过程：deepseek-reasoner 用 reasoning_content，
            // 部分中转站用 reasoning / reasoning_content。
            val reasoning = cleanText(delta.opt("reasoning_content"))
                ?: cleanText(delta.opt("reasoning"))
            reasoning?.let { onEvent(StreamEvent.ReasoningDelta(it)) }
            delta.optJSONArray("tool_calls")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val tc = arr.optJSONObject(i) ?: continue
                    val idx = tc.optInt("index", i)
                    val acc = tcAccum.getOrPut(idx) { MutableToolCall(idx) }
                    str(tc, "id")?.let { acc.id = it }
                    tc.optJSONObject("function")?.let { fn ->
                        str(fn, "name")?.let { acc.name += it }
                        str(fn, "arguments")?.let { acc.arguments += it }
                    }
                }
            }
            str(c0, "finish_reason")?.let { finishReason = it }
        }

        private fun acceptAnthropic(chunk: JSONObject) {
            when (str(chunk, "type")) {
                "content_block_start" -> {
                    val cb = chunk.optJSONObject("content_block") ?: return
                    if (str(cb, "type") == "tool_use") {
                        val idx = chunk.optInt("index", 0)
                        val acc = tcAccum.getOrPut(idx) { MutableToolCall(idx) }
                        str(cb, "id")?.let { acc.id = it }
                        str(cb, "name")?.let { acc.name = it }
                    }
                }
                "content_block_delta" -> {
                    val d = chunk.optJSONObject("delta") ?: return
                    when (str(d, "type")) {
                        "text_delta" -> cleanText(d.opt("text"))?.let { emitText(it) }
                        "thinking_delta", "signature_delta" ->
                            cleanText(d.opt("thinking"))?.let { onEvent(StreamEvent.ReasoningDelta(it)) }
                        "input_json_delta" -> {
                            val idx = chunk.optInt("index", 0)
                            val acc = tcAccum.getOrPut(idx) { MutableToolCall(idx) }
                            str(d, "partial_json")?.let { acc.arguments += it }
                        }
                    }
                }
                "message_delta" -> {
                    chunk.optJSONObject("delta")?.let { str(it, "stop_reason")?.let { r -> finishReason = r } }
                }
                "message_start", "message_stop", "content_block_stop" -> Unit
                else -> {
                    // 非流式兜底：content 数组
                    chunk.optJSONArray("content")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val b = arr.optJSONObject(i) ?: continue
                            when (str(b, "type")) {
                                "text" -> cleanText(b.opt("text"))?.let { emitText(it) }
                                "thinking" -> cleanText(b.opt("thinking"))?.let { onEvent(StreamEvent.ReasoningDelta(it)) }
                                "tool_use" -> {
                                    val acc = tcAccum.getOrPut(i) { MutableToolCall(i) }
                                    str(b, "id")?.let { acc.id = it }
                                    str(b, "name")?.let { acc.name = it }
                                    b.opt("input")?.let { acc.arguments = it.toString() }
                                }
                            }
                        }
                    }
                    str(chunk, "stop_reason")?.let { finishReason = it }
                }
            }
        }

        private fun acceptGoogle(chunk: JSONObject) {
            val candidates = chunk.optJSONArray("candidates") ?: return
            if (candidates.length() == 0) return
            val c0 = candidates.optJSONObject(0) ?: return
            str(c0, "finishReason")?.let { finishReason = it }
            val parts = c0.optJSONObject("content")?.optJSONArray("parts") ?: return
            var idx = tcAccum.size
            for (i in 0 until parts.length()) {
                val p = parts.optJSONObject(i) ?: continue
                // Gemini 2.5 系列把思考放在 thought=true 的 part 里，不能进正文
                if (p.optBoolean("thought", false)) {
                    cleanText(p.opt("text"))?.let { onEvent(StreamEvent.ReasoningDelta(it)) }
                } else {
                    cleanText(p.opt("text"))?.let { emitText(it) }
                }
                p.optJSONObject("functionCall")?.let { fc ->
                    val acc = tcAccum.getOrPut(idx++) { MutableToolCall(idx - 1) }
                    str(fc, "name")?.let { acc.name = it }
                    fc.opt("args")?.let { acc.arguments = it.toString() }
                }
            }
        }

        fun finish() {
            if (tcAccum.isNotEmpty()) {
                onEvent(StreamEvent.ToolCalls(
                    tcAccum.values.sortedBy { it.index }.map { ToolCall(it.index, it.id, it.name, it.arguments) }
                ))
            }
            onEvent(StreamEvent.Done(finishReason))
        }
    }

    private class MutableToolCall(val index: Int) {
        var id: String = ""
        var name: String = ""
        var arguments: String = ""
    }

    // ------------------------------------------------------------------
    // 工具方法
    // ------------------------------------------------------------------

    /** 模型输出里常见的特殊结束符 / 控制 token，需从展示文本里剔除。 */
    private val SPECIAL_TOKENS = listOf(
        "<｜end▁of▁sentence｜>", "<|end▁of▁sentence|>", "<|endoftext|>",
        "<|im_end|>", "<|im_start|>", "<|eot_id|>", "<|end|>",
        "</s>", "<s>", "<pad>", "<unk>", "<mask>",
        "end of text", "[END]", "<END_OF_TEXT>",
    )

    /** 去掉 null / "null" / 空白 / 特殊 token，避免刷屏与乱码。 */
    private fun cleanText(value: Any?): String? {
        if (value == null || value === JSONObject.NULL) return null
        var s = value.toString()
        if (s.isEmpty() || s.equals("null", ignoreCase = true) || s == "none") return null
        for (tok in SPECIAL_TOKENS) {
            s = s.replace(tok, "", ignoreCase = false)
        }
        // 去掉独立的 <think> / </think> / <reasoning> 包裹标签（保留其中文本）
        s = s.replace(Regex("</?think>"), "").replace(Regex("</?reasoning>"), "")
        return s.ifEmpty { null }
    }

    private fun str(o: JSONObject, key: String): String? = cleanText(o.opt(key))

    private fun sseData(line: String): String? {
        if (!line.startsWith("data:")) return null
        return line.removePrefix("data:").trim().ifEmpty { null }
    }

    private fun openConnection(url: String, config: AiConfig.Config): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 30_000
            readTimeout = 120_000
        }

    private fun applyHeaders(conn: HttpURLConnection, config: AiConfig.Config, forChat: Boolean = true) {
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        conn.setRequestProperty("User-Agent", config.userAgent)
        conn.setRequestProperty("Accept", if (forChat) "text/event-stream" else "application/json")
        when (config.format) {
            ApiFormat.OPENAI -> conn.setRequestProperty("Authorization", "Bearer ${config.apiKey}")
            ApiFormat.ANTHROPIC -> {
                conn.setRequestProperty("x-api-key", config.apiKey)
                conn.setRequestProperty("anthropic-version", "2023-06-01")
            }
            ApiFormat.GOOGLE -> conn.setRequestProperty("x-goog-api-key", config.apiKey)
        }
    }

    /**
     * 解析最终聊天端点 —— 尊重用户输入的地址。
     * - 若用户填的是完整端点（已含 /chat/completions、/responses、/messages、
     *   :generateContent 等路径），原样使用，不再偷偷剥掉再拼 /chat/completions。
     * - 只填了 base（如 https://api.deepseek.com/v1）时，才按协议补默认端点。
     */
    fun resolveEndpoint(config: AiConfig.Config): String {
        val raw = config.baseUrl.trim().trimEnd('/')
        val fullMarkers = listOf(
            "/chat/completions", "/responses", "/messages",
            ":streamGenerateContent", ":generateContent", "/streamGenerateContent",
        )
        // 用户填了完整端点 → 原样返回（保留其大小写与查询串）
        if (fullMarkers.any { raw.contains(it, ignoreCase = true) }) return raw
        // 仅填 base → 按协议补默认端点
        val base = normalizeBase(raw, config.format)
        return endpointFor(config.format, base, config.model)
    }

    /** 供 UI 预览"最终请求地址"，与真实请求完全一致。 */
    fun previewEndpoint(config: AiConfig.Config): String = resolveEndpoint(config)

    private fun normalizeBase(raw: String, format: ApiFormat): String {
        var s = raw.trim().trimEnd('/')
        val suffixes = listOf(
            "/chat/completions", "/responses", "/messages",
            ":streamGenerateContent", ":generateContent", "/streamGenerateContent",
            "/models",
        )
        var changed = true
        while (changed) {
            changed = false
            for (suf in suffixes) {
                if (s.endsWith(suf, ignoreCase = true)) {
                    s = s.removeSuffix(suf).removeSuffix(suf.replaceFirstChar { it.uppercase() }).trimEnd('/')
                    changed = true
                }
            }
        }
        // Google 需要 v1beta 结尾，其他保持 v1
        if (format == ApiFormat.GOOGLE && !s.contains("/v1beta")) {
            if (s.endsWith("/v1")) s = s.removeSuffix("/v1") + "/v1beta"
        }
        return s
    }

    private fun endpointFor(format: ApiFormat, base: String, model: String): String = when (format) {
        ApiFormat.OPENAI -> "$base/chat/completions"
        ApiFormat.ANTHROPIC -> "$base/messages"
        ApiFormat.GOOGLE -> "$base/models/$model:streamGenerateContent?alt=sse"
    }

    private fun originOf(url: String): String {
        val noScheme = url.substringAfter("://", url)
        val slash = noScheme.indexOf('/')
        val hostPart = if (slash >= 0) noScheme.substring(0, slash) else noScheme
        val scheme = if (url.contains("://")) url.substringBefore("://") + "://" else "https://"
        return scheme + hostPart
    }

    private fun readError(conn: HttpURLConnection): String = try {
        conn.errorStream?.bufferedReader(StandardCharsets.UTF_8)?.readText()?.take(500) ?: ""
    } catch (_: Exception) { "" }

    private fun describeHttpError(code: Int, body: String): String {
        val msg = runCatching {
            val o = JSONObject(body)
            cleanText(o.optJSONObject("error")?.opt("message"))
                ?: cleanText(o.opt("message"))
                ?: cleanText(o.opt("detail"))
        }.getOrNull()
        val lower = msg?.lowercase() ?: ""
        val hint = when {
            // 余额 / 分组额度不足：UA 已通过白名单，是账户侧问题。
            isQuotaText(lower) ->
                "\n（这是中转站账户/分组余额不足，不是客户端问题。请到服务商后台为该分组充值，或改用有余额的模型/分组。）"
            // 白名单拦截：UA 不被认可。
            lower.contains("client") || lower.contains("编程客户端") ||
            lower.contains("not allowed") || lower.contains("ua") ->
                "\n（UA 未被白名单接受：请在服务商配置页打开「编程客户端标识」开关，逐个切换标识后测试。）"
            else -> ""
        }
        return when {
            code == 403 && msg != null -> "HTTP 403：${msg.take(280)}$hint"
            msg != null -> "HTTP $code：$msg"
            body.isNotBlank() -> "HTTP $code：$body${if (code == 403) hint else ""}"
            else -> "HTTP $code"
        }
    }

    private val BALANCE_KEYS = listOf(
        "total_balance", "balance", "remaining_balance", "available_balance",
        "credit", "quota", "remaining_quota", "total_quota", "hard_limit_usd",
        "total", "amount", "money", "balance_infos",
    )

    private fun findBalanceFields(obj: JSONObject): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        fun walk(o: JSONObject, depth: Int) {
            if (depth > 4) return
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = o.opt(k) ?: continue
                if (k.contains("balance", true) || k.contains("quota", true) ||
                    k.contains("credit", true) || k.contains("money", true) ||
                    k.contains("remaining", true) || k == "total" || k == "amount"
                ) {
                    val display = when (v) {
                        is JSONObject, is JSONArray -> v.toString().take(160)
                        else -> v.toString().take(160)
                    }
                    if (display.isNotBlank() && display != "null") out[k] = display
                }
                if (v is JSONObject) walk(v, depth + 1)
                if (v is JSONArray) {
                    for (i in 0 until v.length()) if (v.opt(i) is JSONObject) walk(v.getJSONObject(i), depth + 1)
                }
            }
        }
        walk(obj, 0)
        return out
    }

    private fun findNumbers(obj: JSONObject): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.opt(k) ?: continue
            if (v is Number && BALANCE_KEYS.any { k.contains(it, true) }) out[k] = v.toString()
        }
        return out
    }
}
