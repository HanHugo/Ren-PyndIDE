package com.renpy.mobile.core.visual

import java.io.File
import java.util.Locale

/** 从相册选图复制进 game/images/ 的结果。 */
data class GalleryImportResult(
    val imageName: String,
    /** 相对 game/ 的路径，如 images/sunset_beach.png。 */
    val relativeGamePath: String,
    val fileName: String,
    val reusedExistingFile: Boolean,
)

/**
 * 相册图片导入工程：把图片字节写入 `<game>/images/`，同名不同内容自动加序号防覆盖、
 * 内容完全相同则复用已有文件；按 Ren'Py 自动图片约定把文件名转 image 名（下划线转空格），
 * 同时由状态层登记显式 `image` 定义，保证 Ren'Py 与舞台摆位都能稳定找到。
 */
object GalleryImageImport {

    fun importBytes(
        gameDir: File,
        bytes: ByteArray,
        originalFileName: String,
        imageTypeHint: VisualNodeType = VisualNodeType.SCENE,
    ): GalleryImportResult {
        require(bytes.isNotEmpty()) { "相册图片内容为空" }
        val ext = originalFileName.substringAfterLast('.', "")
            .lowercase(Locale.ROOT)
            .let { if (it in setOf("png", "jpg", "jpeg", "webp")) it else "png" }

        val rawStem = originalFileName.substringAfterLast('/').substringAfterLast('\\')
            .substringBeforeLast('.')
        var stem = rawStem.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
        if (stem.isEmpty() || !stem.first().isLetter()) {
            val prefix = if (imageTypeHint == VisualNodeType.SCENE) "bg" else "pic"
            stem = if (stem.isEmpty()) "${prefix}_img" else "${prefix}_$stem"
        }

        val imagesDir = File(gameDir, "images")
        imagesDir.mkdirs()

        var file = File(imagesDir, "$stem.$ext")
        var suffix = 2
        while (file.exists() && !file.readBytes().contentEquals(bytes)) {
            file = File(imagesDir, "${stem}_$suffix.$ext")
            suffix++
        }
        val reused = file.exists() && file.readBytes().contentEquals(bytes)
        if (!reused) {
            file.writeBytes(bytes)
        }

        val fileName = file.name
        val imageName = StageImageResolver.imageNameOf("images/$fileName")
        return GalleryImportResult(
            imageName = imageName,
            relativeGamePath = "images/$fileName",
            fileName = fileName,
            reusedExistingFile = reused,
        )
    }
}
