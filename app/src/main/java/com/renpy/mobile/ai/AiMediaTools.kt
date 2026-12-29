package com.renpy.mobile.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import android.webkit.WebResourceError
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.renpy.mobile.termux.TermuxBootstrap
import com.renpy.mobile.termux.TermuxSessionManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** 统一复用 AiNativeTools 的结果类型，避免 when 分支类型不一致。 */
private typealias ToolOutcome = AiNativeTools.ToolOutcome

/**
 * AI 创意媒体工具：代码画图（Canvas / Python-Pillow）与音频生成（Kotlin 波形合成 / espeak-ng TTS）。
 *
 * - 画图 pix 模式：纯 Android Canvas，无需任何外部依赖，AI 用结构化指令「以代码作画」，
 *   支持线性/径向渐变背景 + 矩形/圆/椭圆/直线/圆角矩形/文字，导出 PNG。
 * - 画图 code 模式：AI 写 Python+Pillow 源码，经 Termux python3 执行（需设备装 Pillow）。
 * - 音频 synth 模式：纯 Kotlin 合成 PCM（正弦/方波/三角/锯齿 + ADSR 包络 + 音符序列），
 *   写出标准 16-bit WAV，无需联网/依赖，适合 BGM/音效。
 * - 音频 tts 模式：调用 Termux 开源 espeak-ng（轻量、100+ 语言）或 Piper 神经 TTS 生成语音 WAV。
 *
 * 输出路径受项目根白名单约束（复用与 AiNativeTools 一致的根目录规则）。
 */
object AiMediaTools {

    // ── 画图 ──
    suspend fun drawImage(context: Context, projectRoot: String, args: JSONObject): ToolOutcome =
        withContext(Dispatchers.IO) {
            val rawPath = args.optString("path").ifBlank { "game/images/generated.png" }
            val target = resolve(projectRoot, rawPath)
                ?: return@withContext ToolOutcome(false, "路径不在允许范围", "path not allowed: $rawPath")
            val mode = args.optString("mode").ifBlank { "html" }
            try {
                target.parentFile?.mkdirs()
                val result = when (mode) {
                    "html" -> drawViaHtml(context, projectRoot, args, target)
                    "code" -> drawViaPython(context, projectRoot, args, target)
                    else -> drawViaCanvas(projectRoot, args, target)
                }
                result
            } catch (e: Exception) {
                ToolOutcome(false, "画图失败：${e.message}", "draw image error: ${e.message}")
            }
        }

    /**
     * html 模式：AI 写完整 HTML+CSS，用 WebView 离屏渲染成 PNG。
     * WebView 必须在主线程创建/绘制，故切到 Dispatchers.Main；渲染完再切回 IO 写盘。
     * 表现力最强：渐变/阴影/圆角/flex/grid/字体/SVG/表格都能画。
     */
    private suspend fun evalJs(view: WebView, script: String): String? =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            try {
                view.evaluateJavascript(script) { v -> cont.resume(v) }
            } catch (e: Exception) {
                cont.resume(null)
            }
        }

    private suspend fun drawViaHtml(context: Context, projectRoot: String, args: JSONObject, target: File): ToolOutcome {
        val w = args.optInt("width", 1280).coerceIn(16, 4096)
        val h = args.optInt("height", 720).coerceIn(16, 4096)
        var html = args.optString("html")
        if (html.isBlank())
            return ToolOutcome(false, "缺少 HTML", "html mode requires html field")
        // 注入视口元信息，确保按 width 布局；若 AI 未写 viewport 则补一个。
        if (!html.contains("viewport", true)) {
            val meta = "<meta name=\"viewport\" content=\"width=$w, initial-scale=1\">"
            html = if (html.contains("<head>", true))
                html.replace("<head>", "<head>$meta", ignoreCase = true)
            else meta + html
        }
        return withContext(Dispatchers.Main) {
            var webView: WebView? = null
            try {
                webView = WebView(context).apply {
                    layoutParams = FrameLayout.LayoutParams(w, h)
                    setBackgroundColor(Color.TRANSPARENT)
                    settings.apply {
                        javaScriptEnabled = true
                        loadWithOverviewMode = false
                        useWideViewPort = true
                        setSupportZoom(false)
                        builtInZoomControls = false
                        allowFileAccess = false
                        allowContentAccess = false
                        mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    }
                    isVerticalScrollBarEnabled = false
                    isHorizontalScrollBarEnabled = false
                }
                val loaded = CompletableDeferred<Boolean>()
                webView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) { loaded.complete(true) }
                    override fun onReceivedError(view: WebView?, errorCode: Int, description: String?, failingUrl: String?) {
                        loaded.complete(false)
                    }
                }
                // 测量并布局到固定尺寸，保证 draw() 得到完整画面
                val wSpec = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
                val hSpec = View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
                webView.measure(wSpec, hSpec)
                webView.layout(0, 0, w, h)
                webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                val okLoad = withTimeoutOrNull(15000) { loaded.await() } == true
                if (!okLoad)
                    return@withContext ToolOutcome(false, "HTML 渲染超时", "html render timeout")
                // 等字体与图片真正加载完成（最多 3s，超时降级截图），不再盲等固定 180ms 截到半成品
                val jsReady = "(document.readyState === 'complete' && (!document.fonts || document.fonts.status === 'loaded') && Array.prototype.every.call(document.images || [], function(i){return i.complete;})) ? 'ready' : 'wait'"
                withTimeoutOrNull(3000L) {
                    while (true) {
                        val r = withTimeoutOrNull(500L) { evalJs(webView, jsReady) }
                        if (r != null && r.contains("ready")) break
                        delay(100)
                    }
                }
                delay(60)
                webView.measure(wSpec, hSpec)
                webView.layout(0, 0, w, h)
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                webView.draw(canvas)
                // 写盘在 IO
                val saved = withContext(Dispatchers.IO) {
                    val out = FileOutputStream(target)
                    val r = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    out.flush(); out.close(); bitmap.recycle(); r
                }
                if (saved) {
                    val projCanon = File(projectRoot).canonicalFile
                    val gameCanon = File(projectRoot, "game").canonicalFile
                    val tCanon = target.canonicalFile
                    val relToGame = if (tCanon.path.startsWith(gameCanon.path + File.separator))
                        tCanon.relativeTo(gameCanon).path.replace('\\', '/') else null
                    val relToProj = runCatching { tCanon.relativeTo(projCanon).path.replace('\\', '/') }.getOrDefault(target.name)
                    val refInRpy = relToGame ?: relToProj
                    ToolOutcome(true, "已生成图片 ${target.name}",
                        "已用 HTML+CSS（WebView）渲染生成 PNG：项目相对路径 $relToProj（${w}x${h}）。" +
                            "在 .rpy 中请写相对路径：image my_bg = \"$refInRpy\"（Ren'Py 相对 game/ 目录解析）。" +
                            "禁止把 /data/... 私有绝对路径写进 .rpy，否则换设备与打包必丢图。")
                }
                else ToolOutcome(false, "图片保存失败", "bitmap compress failed")
            } catch (e: Exception) {
                ToolOutcome(false, "HTML 渲染失败：${e.message}", "html render error: ${e.message}")
            } finally {
                try { webView?.destroy() } catch (_: Exception) {}
            }
        }
    }

    /** 纯 Kotlin Canvas 绘制：渐变背景 + 结构化图形指令 → PNG。 */
    private fun drawViaCanvas(projectRoot: String, args: JSONObject, target: File): ToolOutcome {
        val w = args.optInt("width", 1280).coerceIn(16, 4096)
        val h = args.optInt("height", 720).coerceIn(16, 4096)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        // 背景：优先渐变，其次纯色，默认深色
        val grad = args.optString("bg_gradient")
        if (grad.contains(",")) {
            val parts = grad.split(",").map { it.trim() }
            if (parts.size >= 2) {
                val c0 = parseColor(parts[0], Color.DKGRAY)
                val c1 = parseColor(parts[1], Color.BLACK)
                val dir = parts.getOrNull(2) ?: "diag"
                val shader: Shader = when (dir) {
                    "h" -> LinearGradient(0f, 0f, w.toFloat(), 0f, c0, c1, Shader.TileMode.CLAMP)
                    "v" -> LinearGradient(0f, 0f, 0f, h.toFloat(), c0, c1, Shader.TileMode.CLAMP)
                    "radial" -> RadialGradient(w / 2f, h / 2f, maxOf(w, h) / 1.6f, c0, c1, Shader.TileMode.CLAMP)
                    else -> LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), c0, c1, Shader.TileMode.CLAMP)
                }
                bgPaint.shader = shader
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)
            }
        } else {
            canvas.drawColor(parseColor(args.optString("background"), Color.DKGRAY))
        }

        // 图形指令
        val opsJson = args.optString("ops")
        var opsCount = 0
        if (opsJson.isNotBlank()) {
            val ops = try { JSONArray(opsJson) } catch (_: Exception) { JSONArray() }
            for (i in 0 until ops.length()) {
                val op = ops.optJSONObject(i) ?: continue
                val type = op.optString("type")
                val color = parseColor(op.optString("color"), Color.WHITE)
                val alpha = op.optInt("alpha", 255).coerceIn(0, 255)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color
                    this.alpha = alpha
                    style = Paint.Style.FILL
                }
                val x = op.optDouble("x", 0.0).toFloat()
                val y = op.optDouble("y", 0.0).toFloat()
                val bw = op.optDouble("w", 0.0).toFloat()
                val bh = op.optDouble("h", 0.0).toFloat()
                when (type) {
                    "rect" -> canvas.drawRect(x, y, x + bw, y + bh, p)
                    "roundrect" -> {
                        val r = op.optDouble("r", 20.0).toFloat()
                        canvas.drawRoundRect(x, y, x + bw, y + bh, r, r, p)
                    }
                    "circle" -> {
                        val cx = op.optDouble("cx", x.toDouble()).toFloat()
                        val cy = op.optDouble("cy", y.toDouble()).toFloat()
                        val r = op.optDouble("r", 50.0).toFloat()
                        canvas.drawCircle(cx, cy, r, p)
                    }
                    "ellipse" -> {
                        val cx = op.optDouble("cx", (x + bw / 2).toDouble()).toFloat()
                        val cy = op.optDouble("cy", (y + bh / 2).toDouble()).toFloat()
                        val rx = bw / 2; val ry = bh / 2
                        val rect = android.graphics.RectF(cx - rx, cy - ry, cx + rx, cy + ry)
                        canvas.drawOval(rect, p)
                    }
                    "line" -> {
                        p.style = Paint.Style.STROKE
                        p.strokeWidth = op.optDouble("stroke", 4.0).toFloat()
                        canvas.drawLine(x, y, op.optDouble("x2", 0.0).toFloat(),
                            op.optDouble("y2", 0.0).toFloat(), p)
                    }
                    "text" -> {
                        val size = op.optDouble("size", 48.0).toFloat()
                        p.textSize = size
                        if (op.optBoolean("bold", false)) p.isFakeBoldText = true
                        p.style = Paint.Style.FILL
                        canvas.drawText(op.optString("text"), x, y + size, p)
                    }
                }
                opsCount++
            }
        }

        val out = FileOutputStream(target)
        val ok = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        out.flush(); out.close(); bitmap.recycle()
        val rel = target.relativeTo(File(projectRoot)).path
        return if (ok) ToolOutcome(true, "已生成图片 ${target.name}",
            "已用 Canvas 生成 PNG：$rel（${w}x${h}，${opsCount} 个图形指令）。在 rpy 中用 image xxx = \"$rel\" 引用。")
        else ToolOutcome(false, "图片保存失败", "bitmap compress failed")
    }

    /** code 模式：把 AI 写的 Python+Pillow 代码写入临时脚本，经 Termux python3 执行。 */
    private fun drawViaPython(context: Context, projectRoot: String, args: JSONObject, target: File): ToolOutcome {
        if (!TermuxBootstrap.isInstalled(context))
            return ToolOutcome(false, "画图失败：Termux 环境未安装（pix 模式无需 Termux）", "termux not installed")
        val code = args.optString("code")
        if (code.isBlank())
            return ToolOutcome(false, "缺少 Python 代码", "code mode requires python code")
        // 让 AI 的代码可用 OUT 变量拿到输出路径：且在脚本末尾兜底把 PIL Image 保存为 target。
        val script = buildString {
            appendLine("import sys")
            appendLine("OUT = ${shellQuote(target.absolutePath)}")
            appendLine("# ---- AI drawing code ----")
            appendLine(code)
            appendLine("# ---- auto-save if result left in `img` ----")
            appendLine("try:")
            appendLine("    img  # noqa")
            appendLine("    if not __import__('os').path.exists(OUT):")
            appendLine("        img.convert('RGB').save(OUT)")
            appendLine("except Exception:")
            appendLine("    pass")
        }
        val scriptFile = File(context.cacheDir, "ai_draw_${System.currentTimeMillis()}.py")
        scriptFile.writeText(script)
        val log = File(context.cacheDir, "ai_draw_${System.currentTimeMillis()}.log")
        if (log.exists()) log.delete()
        val command = "python3 ${shellQuote(scriptFile.absolutePath)} > ${shellQuote(log.absolutePath)} 2>&1"
        val exit = try {
            TermuxSessionManager(context).execBackground(command, log)
        } catch (e: Exception) {
            return ToolOutcome(false, "执行失败：${e.message}", "python exec error: ${e.message}")
        }
        val output = if (log.exists()) log.readText().takeLast(2000) else ""
        val ok = exit == 0 && target.exists()
        return if (ok) ToolOutcome(true, "已生成图片 ${target.name}",
            "Python 绘图成功：${target.relativeTo(File(projectRoot)).path}")
        else ToolOutcome(false, "Python 绘图失败",
            "exit=$exit\n$output\n提示：code 模式需设备 Termux 安装 Pillow（pkg install python && pip install pillow）。" +
                "纯图形/文字/渐变建议改用 pix 模式，无需任何依赖。")
    }

    // ── 音频 ──
    suspend fun generateAudio(context: Context, projectRoot: String, args: JSONObject): ToolOutcome = withContext(Dispatchers.IO) {
        val mode = args.optString("mode").ifBlank { "synth" }
        val path = args.optString("path").ifBlank {
            if (mode == "tts") "game/audio/voice.wav" else "game/audio/generated.wav"
        }
        val target = resolve(projectRoot, path)
            ?: return@withContext ToolOutcome(false, "路径不在允许范围", "path not allowed: $path")
        try {
            target.parentFile?.mkdirs()
            val result = if (mode == "tts") {
                generateViaTts(context, args, target)
            } else {
                val rate = args.optInt("sample_rate", 22050).coerceIn(8000, 48000)
                val notesJson = args.optString("notes")
                val notes = parseNotes(notesJson)
                synthesizeWav(target, notes, rate)
            }
            result
        } catch (e: Exception) {
            ToolOutcome(false, "音频生成失败：${e.message}", "generate audio error: ${e.message}")
        }
    }

    /** 纯 Kotlin 合成 PCM WAV：每个音符 = 波形 × ADSR 包络，叠加后写 16-bit 单声道 WAV。 */
    private fun synthesizeWav(target: File, notes: List<Note>, sampleRate: Int): ToolOutcome {
        if (notes.isEmpty()) return ToolOutcome(false, "没有音符", "no notes")
        val totalSec = notes.sumOf { it.dur.toDouble() }
        val totalSamples = (totalSec * sampleRate).toInt().coerceAtLeast(1).coerceAtMost(sampleRate * 120)
        val pcm = FloatArray(totalSamples)
        var cursor = 0
        for (n in notes) {
            val len = (n.dur * sampleRate).toInt().coerceAtLeast(1)
            val attack = (len * 0.08).toInt().coerceAtLeast(1)
            val release = (len * 0.2).toInt().coerceAtLeast(1)
            for (i in 0 until len) {
                val idx = cursor + i
                if (idx >= pcm.size) break
                val phase = 2.0 * PI * n.freq * i / sampleRate
                val wave = when (n.wave) {
                    "square" -> if (sin(phase) >= 0) 1.0 else -1.0
                    "triangle" -> 2.0 / PI * kotlin.math.asin(sin(phase))
                    "saw" -> 2.0 * ((i.toDouble() / sampleRate * n.freq) % 1.0) - 1.0
                    else -> sin(phase) // sine
                }
                val env = when {
                    i < attack -> i.toFloat() / attack
                    i > len - release -> (len - i).toFloat() / release
                    else -> 1f
                }
                pcm[idx] += (wave * env * n.vol).toFloat()
            }
            cursor += len
        }
        // 归一化防削波
        val peak = pcm.maxOf { abs(it) }.coerceAtLeast(0.01f)
        val scale = if (peak > 1f) 0.98f / peak else 1f
        writeWav(target, pcm, sampleRate, scale)
        return ToolOutcome(true, "已生成音频 ${target.name}",
            "用 Kotlin 合成 WAV：${notes.size} 个音符，${"%.1f".format(totalSec)} 秒，${sampleRate}Hz。" +
                "路径：${target.absolutePath}。在 rpy 中用 audio xxx = \"${target.name}\" 引用。")
    }

    /** 写标准 16-bit PCM WAV（RIFF 头 + 数据）。 */
    private fun writeWav(target: File, pcm: FloatArray, sampleRate: Int, scale: Float) {
        val dataSize = pcm.size * 2
        val raf = RandomAccessFile(target, "rw")
        raf.setLength(0)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + dataSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)          // fmt chunk size
        header.putShort(1.toShort()) // PCM
        header.putShort(1.toShort()) // mono
        header.putInt(sampleRate)
        header.putInt(sampleRate * 2) // byte rate
        header.putShort(2.toShort()) // block align
        header.putShort(16.toShort()) // bits per sample
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize)
        raf.write(header.array())
        val data = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (s in pcm) {
            val v = (s * scale * 32767).toInt().coerceIn(-32768, 32767)
            data.putShort(v.toShort())
        }
        raf.write(data.array())
        raf.close()
    }

    /** TTS：优先 espeak-ng（开源、轻量），失败尝试 piper（神经 TTS），输出到 target。 */
    private fun generateViaTts(context: Context, args: JSONObject, target: File): ToolOutcome {
        if (!TermuxBootstrap.isInstalled(context))
            return ToolOutcome(false, "TTS 失败：Termux 环境未安装", "termux not installed")
        val text = args.optString("text")
        if (text.isBlank())
            return ToolOutcome(false, "缺少要合成的文字", "tts mode requires text")
        val voice = args.optString("voice").ifBlank { "zh" }
        val engine = args.optString("engine").ifBlank { "espeak" }
        // espeak-ng 输出 wav：espeak-ng -v zh -w out.wav "文字"
        val cmd = if (engine == "piper") {
            "command -v piper >/dev/null 2>&1 && printf %s ${shellQuote(text)} | piper --model ${shellQuote(voice)} --output_file ${shellQuote(target.absolutePath)}"
        } else {
            "command -v espeak-ng >/dev/null 2>&1 && espeak-ng -v ${shellQuote(voice)} -w ${shellQuote(target.absolutePath)} ${shellQuote(text)}"
        }
        val log = File(context.cacheDir, "ai_tts_${System.currentTimeMillis()}.log")
        if (log.exists()) log.delete()
        val exit = try {
            TermuxSessionManager(context).execBackground(cmd, log)
        } catch (e: Exception) {
            return ToolOutcome(false, "TTS 执行失败：${e.message}", "tts exec error: ${e.message}")
        }
        val output = if (log.exists()) log.readText().takeLast(1500) else ""
        return if (exit == 0 && target.exists()) {
            ToolOutcome(true, "已生成语音 ${target.name}",
                "TTS 语音已生成：${target.absolutePath}（引擎=$engine，音色=$voice）。")
        } else {
            ToolOutcome(false, "TTS 不可用",
                "exit=$exit\n$output\n提示：请在 Termux 安装开源 TTS：espeak-ng（pkg install espeak-ng，轻量支持中文）" +
                    "或 Piper（神经 TTS，需下载中文语音模型）。若只需音效/BGM，请用 synth 模式，无需任何依赖。")
        }
    }

    // ── 工具函数 ──
    private data class Note(val freq: Double, val dur: Double, val wave: String, val vol: Float)

    private fun parseNotes(json: String): List<Note> {
        if (json.isBlank()) {
            // 默认：一段简单的五声音阶旋律（C D E G A），每音 0.4s
            return listOf(261.63, 293.66, 329.63, 392.00, 440.00, 392.00, 329.63, 293.66).map {
                Note(it, 0.4, "sine", 0.7f)
            }
        }
        val arr = try { JSONArray(json) } catch (_: Exception) { return emptyList() }
        val out = mutableListOf<Note>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val freq = o.optDouble("freq", 440.0)
            if (freq <= 0) continue
            out += Note(
                freq = freq,
                dur = o.optDouble("dur", 0.5).coerceIn(0.01, 10.0),
                wave = o.optString("wave").ifBlank { "sine" },
                vol = o.optDouble("vol", 0.7).toFloat().coerceIn(0f, 1f),
            )
        }
        return out
    }

    private fun parseColor(hex: String, fallback: Int): Int = try {
        val h = hex.trim().removePrefix("#")
        when (h.length) {
            6 -> Color.rgb(
                h.substring(0, 2).toInt(16),
                h.substring(2, 4).toInt(16),
                h.substring(4, 6).toInt(16),
            )
            8 -> Color.argb(
                h.substring(6, 8).toInt(16), h.substring(0, 2).toInt(16),
                h.substring(2, 4).toInt(16), h.substring(4, 6).toInt(16),
            )
            else -> fallback
        }
    } catch (_: Exception) { fallback }

    /** shell 单引号转义。 */
    private fun shellQuote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** 路径白名单：项目根内，阻断 ../ 穿越。 */
    private fun resolve(projectRoot: String, raw: String): File? {
        if (raw.isBlank()) return null
        val f = if (File(raw).isAbsolute) File(raw) else File(projectRoot, raw)
        val canon = f.canonicalPath
        val root = File(projectRoot).canonicalPath
        return if (canon == root || canon.startsWith(root + File.separator)) f else null
    }
}
