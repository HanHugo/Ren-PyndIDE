package com.renpy.mobile.core.project

import java.io.File

/** SDK 根目录定位与结构校验（纯 JVM，可单测）。 */
object SdkLocator {

    fun isValidSdkBase(dir: File?): Boolean {
        if (dir == null || !dir.isDirectory) return false
        return File(dir, "renpy.py").isFile &&
            File(dir, "renpy").isDirectory &&
            File(dir, "lib/python3.12/encodings").isDirectory
    }

    /**
     * 在 sdkRoot 下寻找完整 SDK 根：必须同时具备 lib/python3.12/encodings、renpy.py 与 renpy/ 包，
     * 跳过半截解压或只剩标准库的干扰目录，避免误抓 ancestor 错误的目录。
     */
    fun findSdkRoot(sdkRoot: File): File? {
        if (!sdkRoot.isDirectory) return null
        return sdkRoot.walkTopDown()
            .filter { it.isDirectory && it.name == "python3.12" }
            .firstNotNullOfOrNull { pyDir ->
                if (!File(pyDir, "encodings").isDirectory) null
                else pyDir.parentFile?.parentFile?.takeIf { isValidSdkBase(it) }
            }
    }
}
