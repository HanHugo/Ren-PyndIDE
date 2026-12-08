package com.renpy.mobile.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * AI 对话附件：用户从系统选择器附加的图片 / 音频 / 通用文件。
 *
 * 设计要点：
 * - 附件内容在内存里以 base64（NO_WRAP）保存，发送时按各家协议编码为多模态 content part；
 * - 图片会按需降采样并转 JPEG，避免超大图撑爆请求体与模型上下文；
 * - 二进制大文件设硬上限，超限直接拒绝并给出可读原因，而不是 OOM 或发出几 MB 的 base64。
 */
data class AiAttachment(
    val name: String,
    val mime: String,
    val kind: Kind,
    val base64: String,
    val sizeBytes: Int,
    /** 文本类文件解码出的 UTF-8 正文（最多 200KB）；非文本文件或解码失败为 null。 */
    val textContent: String? = null,
) {
    enum class Kind { IMAGE, AUDIO, FILE }

    /** 二进制内容解码后的原始字节。 */
    fun decodeBytes(): ByteArray = Base64.decode(base64, Base64.NO_WRAP)

    /**
     * 把附件字节保存到应用私有 files 目录，返回可供 [android.graphics.BitmapFactory] /
     * [android.media.MediaPlayer] 使用的本地文件路径。
     * 用 filesDir（非 cacheDir）：消息历史持久化后，重启 App 仍能预览已发送的图片/音频。
     * 文件名由内容的稳定哈希派生：同一附件重复点击复用同一文件，避免反复落盘。
     * 图片附件在 [fromUri] 时已被转成 JPEG，故后缀用 .jpg 便于查看器解码。
     */
    fun cachePath(context: Context): String {
        val ext = when {
            mime.startsWith("image/") -> ".jpg"
            mime.startsWith("audio/") -> audioExt(mime, name)
            else -> "." + (name.substringAfterLast('.', "bin").take(8).ifEmpty { "bin" })
        }
        val safeName = name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(48)
        val dir = File(context.filesDir, "ai_attachments").apply { if (!exists()) mkdirs() }
        val file = File(dir, "aiattach_${base64.length}_${base64.hashCode()}_${safeName}$ext")
        if (!file.exists() || file.length() == 0L) {
            file.writeBytes(decodeBytes())
        }
        return file.absolutePath
    }

    private fun audioExt(mime: String, name: String): String {
        val fromName = name.substringAfterLast('.', "").lowercase()
        if (fromName in setOf("mp3", "wav", "ogg", "m4a", "flac", "aac", "opus")) return ".$fromName"
        return when {
            mime.contains("mpeg") -> ".mp3"
            mime.contains("wav") -> ".wav"
            mime.contains("ogg") -> ".ogg"
            mime.contains("mp4") || mime.contains("m4a") -> ".m4a"
            mime.contains("flac") -> ".flac"
            else -> ".mp3"
        }
    }

    companion object {
        // 图片解码后的最大边长；超过则等比缩小。
        private const val IMAGE_MAX_EDGE = 1568
        // JPEG 压缩质量。
        private const val JPEG_QUALITY = 85
        // 各类附件的 base64 上限（字节）。留足余量但防止请求体失控。
        private const val IMAGE_B64_LIMIT = 4 * 1024 * 1024      // 图片压缩后 ~3MB
        private const val AUDIO_B64_LIMIT = 12 * 1024 * 1024    // 音频 ~9MB
        private const val FILE_B64_LIMIT = 2 * 1024 * 1024      // 通用文件 ~1.5MB
        // 读取原始输入的硬上限，先卡住再解码，防止恶意超大文件。
        private const val RAW_READ_LIMIT = 32 * 1024 * 1024

        /**
         * 由纯文本直接构造一个 TXT 附件（长消息自动转文件用）。
         * 文本内容既写入 textContent（供模型直接读懂），也做 base64 以便持久化为本地文件。
         * 超过 200KB 时截断正文，避免单个附件撑爆请求体。
         */
        fun fromText(name: String, text: String): AiAttachment {
            val bytes = text.toByteArray(Charsets.UTF_8)
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            val body = if (text.length > 200 * 1024) text.take(200 * 1024) else text
            return AiAttachment(name, "text/plain", Kind.FILE, b64, bytes.size, body)
        }

        /** 从 Content URI 读取并编码为附件。失败时抛带可读原因的异常。 */
        fun fromUri(context: Context, uri: Uri): AiAttachment {
            val resolver = context.contentResolver
            val name = queryName(resolver, uri) ?: "attachment"
            val mime = resolver.getType(uri)?.takeIf { it.isNotBlank() } ?: guessMime(name)

            // 先按上限读取原始字节
            val raw = ByteArrayOutputStream()
            resolver.openInputStream(uri).use { input ->
                if (input == null) throw IllegalArgumentException("无法读取所选文件")
                val buf = ByteArray(64 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > RAW_READ_LIMIT) throw IllegalArgumentException("文件过大（上限 32MB）")
                    raw.write(buf, 0, n)
                }
            }
            val bytes = raw.toByteArray()
            if (bytes.isEmpty()) throw IllegalArgumentException("文件为空")

            val kind = when {
                mime.startsWith("image/") -> Kind.IMAGE
                mime.startsWith("audio/") -> Kind.AUDIO
                else -> Kind.FILE
            }

            val payload = when (kind) {
                Kind.IMAGE -> encodeImage(bytes, name)
                Kind.AUDIO -> encodeBytes(bytes, AUDIO_B64_LIMIT, "音频")
                Kind.FILE -> encodeBytes(bytes, FILE_B64_LIMIT, "文件")
            }
            // 文本类文件（.rpy/.py/.txt/.json/.md/.xml 等，或 text/*）：提取 UTF-8 正文发给模型，
            // 让它能真正"读懂"文件内容；二进制文件仍以 base64 保留（部分多模态模型可读）。
            val text = if (kind == Kind.FILE) extractText(bytes, mime, name) else null
            return AiAttachment(name, mime, kind, payload.base64, payload.size, text)
        }

        private data class Encoded(val base64: String, val size: Int)

        /** 文本类文件提取 UTF-8 正文，上限 200KB；二进制或不可解码返回 null。 */
        private fun extractText(bytes: ByteArray, mime: String, name: String): String? {
            val textual = mime.startsWith("text/") ||
                mime.contains("json") || mime.contains("xml") || mime.contains("javascript") ||
                name.endsWith(".rpy", true) || name.endsWith(".py", true) ||
                name.endsWith(".txt", true) || name.endsWith(".md", true) ||
                name.endsWith(".json", true) || name.endsWith(".xml", true) ||
                name.endsWith(".yaml", true) || name.endsWith(".yml", true) ||
                name.endsWith(".toml", true) || name.endsWith(".csv", true) ||
                name.endsWith(".log", true) || name.endsWith(".kt", true) ||
                name.endsWith(".java", true) || name.endsWith(".sh", true)
            if (!textual) return null
            val slice = if (bytes.size > 200 * 1024) bytes.copyOfRange(0, 200 * 1024) else bytes
            val s = String(slice, Charsets.UTF_8)
            // 含大量替换字符（U+FFFD）说明不是文本
            val bad = s.count { it == '\uFFFD' }
            return if (bad > s.length / 20) null else s
        }

        /** 图片：decode → 必要时等比缩小 → JPEG → base64（data URL 由协议层拼接）。 */
        private fun encodeImage(bytes: ByteArray, name: String): Encoded {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) {
                // 非位图（如 SVG/GIF 元数据异常）：按通用文件处理
                return encodeBytes(bytes, FILE_B64_LIMIT, "图片")
            }
            val longest = max(opts.outWidth, opts.outHeight)
            val scale = if (longest > IMAGE_MAX_EDGE) longest.toFloat() / IMAGE_MAX_EDGE else 1f
            val sample = max(1, floorPow2(scale))
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
                ?: return encodeBytes(bytes, FILE_B64_LIMIT, "图片")
            // inSampleSize 是 2 的幂，可能仍偏大，再做一次精确缩放
            val after = max(bmp.width, bmp.height)
            if (after > IMAGE_MAX_EDGE) {
                val r = IMAGE_MAX_EDGE.toFloat() / after
                val nw = max(1, (bmp.width * r).toInt())
                val nh = max(1, (bmp.height * r).toInt())
                val scaled = Bitmap.createScaledBitmap(bmp, nw, nh, true)
                if (scaled !== bmp) bmp.recycle()
                bmp = scaled
            }
            val out = ByteArrayOutputStream()
            // 转成 JPEG（去掉 alpha 以减小体积，白底合成）
            val opaque = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.RGB_565)
            val canvas = android.graphics.Canvas(opaque)
            canvas.drawColor(android.graphics.Color.WHITE)
            canvas.drawBitmap(bmp, 0f, 0f, null)
            bmp.recycle()
            var quality = JPEG_QUALITY
            while (true) {
                out.reset()
                opaque.compress(Bitmap.CompressFormat.JPEG, quality, out)
                val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                if (b64.length <= IMAGE_B64_LIMIT || quality <= 35) {
                    opaque.recycle()
                    if (b64.length > IMAGE_B64_LIMIT) throw IllegalArgumentException("图片过大，压缩后仍超过 3MB")
                    return Encoded(b64, out.size())
                }
                quality -= 10
            }
        }

        private fun encodeBytes(bytes: ByteArray, limit: Int, label: String): Encoded {
            if (bytes.size > limit * 3 / 4) throw IllegalArgumentException("$label 过大（上限 ${limit * 3 / 4 / 1024 / 1024}MB）")
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            if (b64.length > limit) throw IllegalArgumentException("$label 过大")
            return Encoded(b64, bytes.size)
        }

        private fun floorPow2(value: Float): Int {
            var p = 1
            while (p * 2 <= value) p *= 2
            return p
        }

        private fun guessMime(name: String): String = when {
            name.endsWith(".png", true) -> "image/png"
            name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) -> "image/jpeg"
            name.endsWith(".webp", true) -> "image/webp"
            name.endsWith(".gif", true) -> "image/gif"
            name.endsWith(".mp3", true) -> "audio/mpeg"
            name.endsWith(".wav", true) -> "audio/wav"
            name.endsWith(".ogg", true) -> "audio/ogg"
            name.endsWith(".m4a", true) -> "audio/mp4"
            name.endsWith(".flac", true) -> "audio/flac"
            else -> "application/octet-stream"
        }

        private fun queryName(resolver: android.content.ContentResolver, uri: Uri): String? {
            return try {
                resolver.query(uri, null, null, null, null)?.use { c ->
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
                }
            } catch (_: Exception) { null }
                ?: uri.lastPathSegment?.takeIf { it.isNotBlank() }
        }
    }
}

/**
 * 随聊天消息持久化的附件快照：只存本地文件路径与元信息，不存 base64。
 * [AiAttachment.fromUri] 时字节已落盘到 filesDir，历史重载后仍可用路径重建预览。
 */
data class ChatAttachment(
    val name: String,
    val mime: String,
    val kind: AiAttachment.Kind,
    val path: String,
) {
    companion object {
        fun from(att: AiAttachment, context: Context): ChatAttachment =
            ChatAttachment(att.name, att.mime, att.kind, att.cachePath(context))

        fun fromJson(o: org.json.JSONObject): ChatAttachment? = runCatching {
            val kind = when (o.optString("kind")) {
                "IMAGE" -> AiAttachment.Kind.IMAGE
                "AUDIO" -> AiAttachment.Kind.AUDIO
                else -> AiAttachment.Kind.FILE
            }
            ChatAttachment(
                name = o.optString("name"),
                mime = o.optString("mime"),
                kind = kind,
                path = o.optString("path"),
            )
        }.getOrNull()

        fun toJson(a: ChatAttachment): org.json.JSONObject = org.json.JSONObject().apply {
            put("name", a.name)
            put("mime", a.mime)
            put("kind", a.kind.name)
            put("path", a.path)
        }
    }
}
