package com.renpy.mobile.ai

import com.renpy.mobile.core.extension.JsonLite

/**
 * 把一次工具调用的 name + JSON 参数格式化成紧凑工具行（借鉴 dsh-Go ToolRow 的 32dp 单行设计）：
 * 例如 `写入 · game/script.rpy  +18 −4`，避免把原始 JSON 参数直接刷屏。
 */
object ToolRowModel {

    data class Info(val verb: String, val target: String)

    fun describe(tool: String, argsJson: String, summary: String = ""): Info {
        val args: Map<String, Any?> = runCatching { JsonLite.parseObject(argsJson) }.getOrDefault(emptyMap())
        fun s(key: String, def: String = ""): String = (args[key] as? String)?.takeIf { it.isNotBlank() } ?: def

        val cleanPath = { raw: String ->
            if (raw.startsWith("/")) {
                // 绝对路径取 game/ 后部分或最后两段便于窄屏展示
                val idx = raw.indexOf("/game/")
                if (idx >= 0) raw.substring(idx + 1) else raw.substringAfterLast("/").ifBlank { raw }
            } else raw
        }

        return when (tool) {
            AiNativeTools.WRITE_FILE -> Info("写入", cleanPath(s("path")))
            AiNativeTools.READ_FILE -> Info("读取", cleanPath(s("path")))
            AiNativeTools.DELETE_FILE -> Info(if ((args["recursive"] as? Boolean) == true) "删目录" else "删除", cleanPath(s("path")))
            AiNativeTools.MOVE_FILE -> Info("移动", "${cleanPath(s("path"))} → ${cleanPath(s("target_path"))}")
            AiNativeTools.COPY_FILE -> Info("复制", "${cleanPath(s("path"))} → ${cleanPath(s("target_path"))}")
            AiNativeTools.MAKE_DIR -> Info("建目录", cleanPath(s("path")))
            AiNativeTools.LIST_FILES -> Info("列目录", cleanPath(s("path", ".")))
            AiNativeTools.SEARCH_FILES -> Info("搜索", s("query").ifBlank { s("file_pattern", "*") })
            AiNativeTools.FILE_INFO -> Info("详情", cleanPath(s("path")))
            AiNativeTools.COMPILE -> Info("编译", summary.ifBlank { "当前项目" })
            AiNativeTools.BUILD_APK -> Info("打包", summary.ifBlank { "游戏 APK" })
            AiNativeTools.BUILD_LOG -> Info("读日志", s("source", "compile"))
            AiNativeTools.TERMINAL -> Info("终端", s("script").replace('\n', ' ').take(80))
            AiNativeTools.IMPORT_ATTACHMENT -> Info("导入素材", s("target_path").ifBlank { s("name", "附件") })
            AiNativeTools.LIST_ATTACHMENTS -> Info("列附件", "本轮附件")
            AiNativeTools.SET_BUILD_CONFIG -> Info("改配置", summary.ifBlank { "构建参数" })
            AiNativeTools.GAME_CARD -> Info("游戏卡", "")
            AiNativeTools.DRAW_IMAGE -> Info("绘图", cleanPath(s("path")))
            AiNativeTools.GENERATE_AUDIO -> Info("音频", cleanPath(s("path")))
            AiNativeTools.PREVIEW_GAME -> Info("预览", summary.ifBlank { "启动游戏" })
            AiNativeTools.GAME_DEBUG_WRITE -> Info("热修", s("path"))
            AiNativeTools.GAME_DEBUG_INFO -> Info("游戏状态", "运行诊断")
            else -> Info(tool.removePrefix("ide_"), s("path").ifBlank { s("file_path").ifBlank { summary.take(60) } })
        }
    }
}
