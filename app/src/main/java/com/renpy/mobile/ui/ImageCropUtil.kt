package com.renpy.mobile.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

/**
 * 调试器自定义图片工具。
 *
 * 图标类（悬浮球图标、收起图标）：选图后「自动居中裁成正方形」再落盘，
 * 这样调试器里画出来永远是干净的正方形内容，不会再出现「方框里套圆、
 * 圆里套方框」的套娃观感。调用方拿到的是裁剪后的正方形 PNG 路径。
 *
 * 背景图：不做自动裁剪（用户自己在相册里裁好想要的构图），原样落盘，
 * 显示时按 ContentScale.Crop 铺满面板。
 */
object ImageCropUtil {

    /**
     * 读取相册图片，居中裁成正方形并压缩落盘，返回绝对路径；失败返回 null。
     * [square] 为 true 做正方形裁剪；false 则原样保存（背景图）。
     */
    fun savePicked(
        ctx: Context,
        uri: Uri,
        name: String,
        square: Boolean,
        maxSide: Int = 512,
    ): String? {
        return try {
            val dir = File(ctx.filesDir, "debugger_assets")
            if (!dir.exists()) dir.mkdirs()
            val out = File(dir, name)

            val src = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                ?: return null
            val bitmap = if (square) centerSquare(src, maxSide) else downscale(src, maxSide * 2)
            if (bitmap !== src) src.recycle()

            FileOutputStream(out).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                fos.flush()
            }
            bitmap.recycle()
            out.absolutePath
        } catch (e: Throwable) {
            null
        }
    }

    /** 居中裁成正方形，最长边限制在 [maxSide]。 */
    private fun centerSquare(src: Bitmap, maxSide: Int): Bitmap {
        val side = min(src.width, src.height)
        val left = (src.width - side) / 2
        val top = (src.height - side) / 2
        val cropped = Bitmap.createBitmap(src, left, top, side, side)
        return if (side > maxSide) {
            val scale = maxSide.toFloat() / side
            val scaled = Bitmap.createScaledBitmap(cropped, maxSide, maxSide, true)
            cropped.recycle()
            scaled
        } else cropped
    }

    /** 背景图：保持原始比例，仅限制最长边避免超大图 OOM。 */
    private fun downscale(src: Bitmap, maxSide: Int): Bitmap {
        val longest = maxOf(src.width, src.height)
        return if (longest > maxSide) {
            val scale = maxSide.toFloat() / longest
            val w = (src.width * scale).toInt().coerceAtLeast(1)
            val h = (src.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(src, w, h, true)
        } else src
    }
}
