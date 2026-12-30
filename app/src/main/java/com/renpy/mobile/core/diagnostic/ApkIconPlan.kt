package com.renpy.mobile.core.diagnostic

import java.io.File

/**
 * RAPT 图标文件命名与目标资源路径的单一事实来源（纯 JVM，不依赖 Android/pygame，可单测）。
 *
 * 对应官方 rapt/buildlib/rapt/iconmaker.py 的 write_dpi/write_icon：
 * - 源文件（相对 distribution 根）：android-{name}-{dpi}.png
 * - 目标文件（相对 RAPT project/）：app/src/main/res/mipmap-{dpi}/{name}.png
 * - name ∈ {icon_background, icon_foreground, icon}，dpi ∈ {mdpi, hdpi, xhdpi, xxhdpi, xxxhdpi}，共 15 个。
 *
 * 这 15 个 PNG 由 App 侧 Bitmap 预生成，Python 驱动脚本在调起 Gradle 前直接写入
 * plat.path("project/app/src/main/res/...")，不依赖 IconMaker 是否运行或 pygame.image 是否可用，
 * 杜绝 mipmap-anydpi-v26/icon.xml 报 icon_background / icon_foreground not found。
 */
object ApkIconPlan {
    val DPI_NAMES: List<String> = listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")
    val BASE_NAMES: List<String> = listOf("icon_background", "icon_foreground", "icon")

    fun distSourceName(baseName: String, dpi: String): String = "android-$baseName-$dpi.png"

    fun resRelativePath(baseName: String, dpi: String): String = "mipmap-$dpi/$baseName.png"

    fun allSourceNames(): List<String> =
        DPI_NAMES.flatMap { dpi -> BASE_NAMES.map { name -> distSourceName(name, dpi) } }

    fun allResRelativePaths(): List<String> =
        DPI_NAMES.flatMap { dpi -> BASE_NAMES.map { name -> resRelativePath(name, dpi) } }

    fun missingFromDistribution(dist: File): List<String> =
        allSourceNames().filter { rel ->
            val f = File(dist, rel)
            !f.isFile || f.length() <= 0L
        }

    fun missingFromProject(projectDir: File): List<String> =
        allResRelativePaths().filter { rel ->
            val f = File(projectDir, "app/src/main/res/$rel")
            !f.isFile || f.length() <= 0L
        }

    /** 把 dist 下预生成的 15 张 PNG 直写到 projectDir/app/src/main/res/mipmap-* 并逐张校验非空。 */
    fun copyIntoProjectRes(dist: File, projectDir: File) {
        val missing = missingFromDistribution(dist)
        if (missing.isNotEmpty()) {
            throw IllegalStateException("distribution 预生成图标缺失：" + missing.joinToString("、"))
        }
        for (dpi in DPI_NAMES) {
            for (name in BASE_NAMES) {
                val src = File(dist, distSourceName(name, dpi))
                val dst = File(projectDir, "app/src/main/res/${resRelativePath(name, dpi)}")
                dst.parentFile?.mkdirs()
                src.copyTo(dst, overwrite = true)
            }
        }
        val stillMissing = missingFromProject(projectDir)
        if (stillMissing.isNotEmpty()) {
            throw IllegalStateException("写入工程后图标资源仍缺失：" + stillMissing.joinToString("、"))
        }
    }
}
