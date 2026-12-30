package com.renpy.mobile.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

/**
 * APK 打包资源与配置。
 *
 * 负责：
 *  - 持久化每个项目的打包配置（应用名/包名/版本/方向 + 自定义图标/启动图路径）到项目根
 *    `android-build.json`，下次打开打包界面自动回显。
 *  - 把用户从相册选的图标处理成 Ren'Py RAPT 需要的资源，写进 distribution 根目录：
 *      * android-icon_foreground.png (432×432, 透明) —— 前景
 *      * android-icon_background.png (432×432, 不透明) —— 背景（前景色的模糊放大）
 *      * android-presplash.jpg —— 启动图（等比居中 + 单色边框填充）
 *    RAPT build() 会据此生成各密度 mipmap 图标与启动图 assets。
 */
object ApkAssets {

    data class Config(
        val appName: String = "",
        val packageName: String = "",
        val version: String = "1.0",
        val orientation: String = "sensorLandscape",
        val iconPath: String = "",
        val splashPath: String = "",
        /** 签名模式：auto / custom。 */
        val signingMode: String = "auto",
        /** 自定义 keystore 绝对路径。 */
        val keystorePath: String = "",
        /** 自定义签名别名。 */
        val keyAlias: String = "android",
        /** keystore 存储口令。 */
        val storePassword: String = "android",
        /** 别名口令。 */
        val keyPassword: String = "android",
        /** 构建模式：debug（内置 DocumentsProvider 暴露私有 game 目录，AI 可直接改脚本免重打包）/ release。 */
        val buildMode: String = "release",
        /** 是否注入已导入的 Live2D Cubism Core 库（默认关闭，未导入 Core 时强制为 false）。 */
        val live2dEnabled: Boolean = false,
    )

    /** 配置文件固定放项目根，避免与 RAPT 的 android.json 混淆。 */
    private fun configFile(projectPath: String) = File(projectPath, "android-build.json")

    /** 资源副本目录（用户选的原图复制进项目，随项目持久化，避免相册原图被删后失效）。 */
    private fun assetsDir(projectPath: String) = File(projectPath, ".apk-assets").apply { mkdirs() }

    fun load(projectPath: String): Config {
        val f = configFile(projectPath)
        if (!f.exists()) return Config()
        return try {
            val obj = com.renpy.mobile.core.extension.JsonLite.parseObject(f.readText(Charsets.UTF_8))
            val passwords = com.renpy.mobile.core.project.BuildConfigCodec.decodePasswords(obj) { enc ->
                KeyStorePasswordCipher.decrypt(enc)
            }
            fun str(key: String): String = (obj[key] as? String).orEmpty()
            Config(
                appName = str("appName"),
                packageName = str("packageName"),
                version = str("version").ifEmpty { "1.0" },
                orientation = str("orientation").ifEmpty { "sensorLandscape" },
                iconPath = str("iconPath"),
                splashPath = str("splashPath"),
                signingMode = str("signingMode").ifEmpty { "auto" },
                keystorePath = str("keystorePath"),
                keyAlias = str("keyAlias").ifEmpty { "android" },
                storePassword = passwords.storePassword.ifEmpty { "android" },
                keyPassword = passwords.keyPassword.ifEmpty { "android" },
                buildMode = if (str("buildMode") == "debug") "debug" else "release",
                live2dEnabled = (obj["live2dEnabled"] as? Boolean) ?: false,
            )
        } catch (e: Exception) {
            Config()
        }
    }

    @Synchronized
    fun save(projectPath: String, config: Config) {
        val json = com.renpy.mobile.core.project.BuildConfigCodec.encodeFields(
            linkedMapOf(
                "appName" to config.appName,
                "packageName" to config.packageName,
                "version" to config.version,
                "orientation" to config.orientation,
                "iconPath" to config.iconPath,
                "splashPath" to config.splashPath,
                "signingMode" to config.signingMode,
                "keystorePath" to config.keystorePath,
                "keyAlias" to config.keyAlias,
                "buildMode" to config.buildMode,
                "live2dEnabled" to config.live2dEnabled,
            ),
            storePassword = config.storePassword,
            keyPassword = config.keyPassword,
            encrypt = { plain -> KeyStorePasswordCipher.encrypt(plain) },
        )
        val target = configFile(projectPath)
        val tmp = File(projectPath, "android-build.json.tmp")
        tmp.writeText(json + "\n", Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(json + "\n", Charsets.UTF_8)
            tmp.delete()
        }
    }

    /** 从相册 Uri 导入图片到项目 .apk-assets/，返回落地的绝对路径。 */
    suspend fun importImage(context: Context, projectPath: String, uri: Uri, prefix: String): String =
        withContext(Dispatchers.IO) {
            val dir = assetsDir(projectPath)
            val ext = "png"
            val dest = File(dir, "${prefix}.$ext")
            context.contentResolver.openInputStream(uri).use { input ->
                FileOutputStream(dest).use { out -> input?.copyTo(out) }
            }
            dest.absolutePath
        }

    /**
     * 把自定义图标与启动图写进 distribution 根目录，供 RAPT 生成资源。
     * 仅当对应路径指向存在的文件时写入；否则不写（RAPT 使用默认图标/启动图）。
     */
    /** RAPT iconmaker 为 5 个 DPI 生成的三类 PNG 基础名，对应输出名 android-{name}-{dpi}.png。 */
    private val ICON_BASE_NAMES = listOf("icon", "icon_background", "icon_foreground")
    private val ICON_DPIS = listOf("mdpi" to 1f, "hdpi" to 1.5f, "xhdpi" to 2f, "xxhdpi" to 3f, "xxxhdpi" to 4f)

    /**
     * 无论用户是否自选图标，都保证 dist 下写齐 iconmaker 直接复制的 15 个
     * android-{name}-{dpi}.png（配合 ApkBuilder 的 update_icons=true，IconMaker.write_icon
     * 100% 命中 shutil.copy，不会回退到设备端缺失的 pygame.image/transform）。
     */
    suspend fun applyToDistribution(config: Config, dist: File, raptDir: File? = null) = withContext(Dispatchers.IO) {
        val iconPath = config.iconPath.trim()
        if (iconPath.isNotEmpty()) {
            val icon = File(iconPath)
            if (!icon.exists()) throw IllegalArgumentException("自定义图标文件不存在：$iconPath")
            generateIcon(icon, dist)
        } else {
            generateDefaultIcon(dist, raptDir)
        }
        val missing = missingIconFiles(dist)
        if (missing.isNotEmpty()) {
            throw IllegalStateException("图标资源生成不完整，缺少：" + missing.joinToString("、"))
        }
        if (!config.splashPath.isNullOrEmpty()) {
            val splash = File(config.splashPath)
            if (splash.exists()) generateSplash(splash, dist)
        }
    }

    fun missingIconFiles(dist: File): List<String> {
        val out = mutableListOf<String>()
        for (name in ICON_BASE_NAMES) {
            for ((dpi, _) in ICON_DPIS) {
                val f = File(dist, "android-$name-$dpi.png")
                if (!f.isFile || f.length() <= 0L) out.add(f.name)
            }
        }
        return out
    }

    /**
     * 未自选图标时用 RAPT 官方 templates/ 下的默认前景/背景/遮罩素材生成全套 15 个 PNG。
     * legacy 图标的几何裁切与 alpha 遮罩乘法与官方 IconMaker.make_icon 一致。
     */
    private fun generateDefaultIcon(dist: File, raptDir: File?) {
        val tplDir = raptDir?.let { File(it, "templates") }
        val bgSrc = tplDir?.let { BitmapFactory.decodeFile(File(it, "android-icon_background.png").absolutePath) }
        val fgSrc = tplDir?.let { BitmapFactory.decodeFile(File(it, "android-icon_foreground.png").absolutePath) }
        val maskSrc = tplDir?.let { BitmapFactory.decodeFile(File(it, "android-icon_mask.png").absolutePath) }

        for ((dpi, scale) in ICON_DPIS) {
            val size108 = (108 * scale).toInt()
            val size48 = (48 * scale).toInt()

            val bg108: Bitmap = if (bgSrc != null) Bitmap.createScaledBitmap(bgSrc, size108, size108, true)
                else Bitmap.createBitmap(size108, size108, Bitmap.Config.ARGB_8888).also {
                    Canvas(it).drawColor(Color.rgb(99, 102, 241))
                }
            savePng(bg108, File(dist, "android-icon_background-$dpi.png"))

            val fg108: Bitmap = if (fgSrc != null) Bitmap.createScaledBitmap(fgSrc, size108, size108, true)
                else Bitmap.createBitmap(size108, size108, Bitmap.Config.ARGB_8888)
            savePng(fg108, File(dist, "android-icon_foreground-$dpi.png"))

            // 与 IconMaker.make_icon 一致：bigsize=1.5*size 合成后裁掉四周 0.25*size 外扩边
            val big = (size48 * 1.5f).toInt()
            val bgBig = Bitmap.createScaledBitmap(bg108, big, big, true)
            val fgBig = Bitmap.createScaledBitmap(fg108, big, big, true)
            val composed = Bitmap.createBitmap(big, big, Bitmap.Config.ARGB_8888)
            val cc = Canvas(composed)
            cc.drawBitmap(bgBig, 0f, 0f, null)
            cc.drawBitmap(fgBig, 0f, 0f, null)
            val offset = (0.25f * size48).toInt().coerceAtMost(big - size48).coerceAtLeast(0)
            val cropped = Bitmap.createBitmap(composed, offset, offset, size48, size48).copy(Bitmap.Config.ARGB_8888, true)
            if (maskSrc != null) {
                val m = Bitmap.createScaledBitmap(maskSrc, size48, size48, true)
                val w = size48; val h = size48
                val px = IntArray(w * h); val mp = IntArray(w * h)
                cropped.getPixels(px, 0, w, 0, 0, w, h)
                m.getPixels(mp, 0, w, 0, 0, w, h)
                for (idx in px.indices) {
                    val p = px[idx]; val mk = mp[idx]
                    val r = Color.red(p) * Color.red(mk) / 255
                    val g = Color.green(p) * Color.green(mk) / 255
                    val b = Color.blue(p) * Color.blue(mk) / 255
                    val a = Color.alpha(p) * Color.alpha(mk) / 255
                    px[idx] = Color.argb(a, r, g, b)
                }
                cropped.setPixels(px, 0, w, 0, 0, w, h)
            }
            savePng(cropped, File(dist, "android-icon-$dpi.png"))
        }
    }

    /**
     * 生成 RAPT iconmaker 可直接复制的各密度 PNG（共 15 个）。
     * iconmaker.write_icon 会优先取 dist 里的 android-{name}-{dpi}.png 直接 shutil.copy，
     * 因此只要文件齐全，就完全不调用 pygame 图像处理（设备端无真 pygame 也能生成图标）。
     *  - icon_background：不透明底（主色 + 柔和铺底），基准 108dp
     *  - icon_foreground：原图等比居中、透明底，基准 108dp
     *  - icon：legacy 静态图标（背景+前景合成后圆形裁剪），基准 48dp
     */
    private fun generateIcon(src: File, dist: File) {
        val original = BitmapFactory.decodeFile(src.absolutePath)
            ?: throw IllegalArgumentException("图标图片无法解码（可能已损坏或格式不支持），请换一张 PNG/JPG 图片：${src.name}")
        val safe = ensureMutable(original)
        val dominant = averageColor(safe)

        // dpi -> scale（与 RAPT iconmaker 一致）
        val dpis = listOf("mdpi" to 1f, "hdpi" to 1.5f, "xhdpi" to 2f, "xxhdpi" to 3f, "xxxhdpi" to 4f)
        for ((dpi, scale) in dpis) {
            val size108 = (108 * scale).toInt()
            val size48 = (48 * scale).toInt()

            // 前景：等比居中透明
            val fg = Bitmap.createBitmap(size108, size108, Bitmap.Config.ARGB_8888)
            val fgCanvas = Canvas(fg)
            val s = min(size108.toFloat() / safe.width, size108.toFloat() / safe.height)
            val w = safe.width * s; val h = safe.height * s
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            fgCanvas.drawBitmap(safe, null, RectF((size108 - w) / 2f, (size108 - h) / 2f, (size108 + w) / 2f, (size108 + h) / 2f), paint)
            savePng(fg, File(dist, "android-icon_foreground-$dpi.png"))

            // 背景：主色不透明 + 放大铺底
            val bg = Bitmap.createBitmap(size108, size108, Bitmap.Config.ARGB_8888)
            val bgCanvas = Canvas(bg)
            bgCanvas.drawColor(dominant)
            val cover = maxOf(size108.toFloat() / safe.width, size108.toFloat() / safe.height) * 1.6f
            val bw = safe.width * cover; val bh = safe.height * cover
            val bmp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { alpha = 90 }
            bgCanvas.drawBitmap(safe, null, RectF((size108 - bw) / 2f, (size108 - bh) / 2f, (size108 + bw) / 2f, (size108 + bh) / 2f), bmp)
            savePng(bg, File(dist, "android-icon_background-$dpi.png"))

            // legacy 静态图标：背景缩到 size48 + 前景叠上，圆形裁剪
            val icon = Bitmap.createBitmap(size48, size48, Bitmap.Config.ARGB_8888)
            val ic = Canvas(icon)
            ic.drawColor(dominant)
            val fs = min(size48.toFloat() / safe.width, size48.toFloat() / safe.height)
            val fw = safe.width * fs; val fh = safe.height * fs
            ic.drawBitmap(safe, null, RectF((size48 - fw) / 2f, (size48 - fh) / 2f, (size48 + fw) / 2f, (size48 + fh) / 2f), paint)
            // 圆形裁剪：用 Xfermode 清掉圆外像素
            val maskBitmap = Bitmap.createBitmap(size48, size48, Bitmap.Config.ARGB_8888)
            val mc = Canvas(maskBitmap)
            val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            mc.drawCircle(size48 / 2f, size48 / 2f, size48 / 2f, maskPaint)
            val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
            }
            ic.drawBitmap(maskBitmap, 0f, 0f, circlePaint)
            savePng(icon, File(dist, "android-icon-$dpi.png"))
        }
    }

    /** 启动图：等比居中，单色边框填充四周，输出 JPG。 */
    private fun generateSplash(src: File, dist: File) {
        val original = BitmapFactory.decodeFile(src.absolutePath) ?: return
        val safe = ensureMutable(original)
        // 以原图尺寸为准，限制最长边 1920 以控制体积
        val maxSide = 1920
        val scale = min(1f, maxSide.toFloat() / maxOf(safe.width, safe.height))
        val outW = (safe.width * scale).toInt().coerceAtLeast(1)
        val outH = (safe.height * scale).toInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.RGB_565)
        val canvas = Canvas(out)
        canvas.drawColor(averageColor(safe))
        val s = min(outW.toFloat() / safe.width, outH.toFloat() / safe.height)
        val w = safe.width * s
        val h = safe.height * s
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(safe, null, RectF((outW - w) / 2f, (outH - h) / 2f, (outW + w) / 2f, (outH + h) / 2f), paint)
        FileOutputStream(File(dist, "android-presplash.jpg")).use { out.compress(Bitmap.CompressFormat.JPEG, 88, it) }
    }

    private fun ensureMutable(b: Bitmap): Bitmap =
        if (b.isMutable) b else b.copy(Bitmap.Config.ARGB_8888, true)

    private fun averageColor(b: Bitmap): Int {
        // 采样中心区域，避免边缘透明影响
        val cx = b.width / 2
        val cy = b.height / 2
        val r = maxOf(1, min(b.width, b.height) / 6)
        var rs = 0L; var gs = 0L; var bs = 0L; var n = 0
        for (y in (cy - r) until (cy + r) step 4) {
            if (y !in 0 until b.height) continue
            for (x in (cx - r) until (cx + r) step 4) {
                if (x !in 0 until b.width) continue
                val c = b.getPixel(x, y)
                rs += Color.red(c); gs += Color.green(c); bs += Color.blue(c); n++
            }
        }
        if (n == 0) return Color.rgb(63, 81, 181)
        return Color.rgb((rs / n).toInt(), (gs / n).toInt(), (bs / n).toInt())
    }

    private fun savePng(b: Bitmap, f: File) {
        FileOutputStream(f).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
