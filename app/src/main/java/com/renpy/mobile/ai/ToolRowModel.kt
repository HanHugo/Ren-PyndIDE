package com.renpy.mobile.ai

import com.renpy.mobile.core.extension.JsonLite

/**
 * 把一次工具调用的 name + JSON 参数格式化成紧凑中文工具行。
 * 工具卡默认只显示 [chineseTitle] + [Info.target]，展开后才看原始参数与结果。
 */
object ToolRowModel {

    data class Info(val verb: String, val target: String)

    private val fullTitles: Map<String, String> = buildMap {
        put("ide_write_file", "写入文件")
        put("ide_read_file", "读取文件")
        put("ide_delete_file", "删除文件")
        put("ide_list_files", "查看目录")
        put("ide_compile", "编译项目")
        put("ide_build_apk", "打包安装包")
        put("ide_build_log", "查看编译日志")
        put("ide_terminal", "运行终端命令")
        put("ide_list_attachments", "查看附件列表")
        put("ide_import_attachment", "导入素材文件")
        put("ide_set_build_config", "修改打包配置")
        put("ide_game_card", "展示游戏卡片")
        put("ide_draw_image", "绘制图片")
        put("ide_generate_audio", "生成音频")
        put("ide_browse", "读取网页内容")
        put("ide_web_search", "联网搜索资料")
        put("ide_game_debug_write", "热修游戏脚本")
        put("ide_game_debug_info", "查看游戏调试状态")
        put("ide_visual_info", "查看可视化节点说明")
        put("ide_visual_gen", "生成可视化剧情")
        put("ide_visual_parse", "解析剧情结构")
        put("ide_preview_game", "预览游戏画面")
        put("ide_move_file", "移动或重命名文件")
        put("ide_copy_file", "复制文件")
        put("ide_make_dir", "新建文件夹")
        put("ide_search_files", "搜索项目文件")
        put("ide_file_info", "查看文件信息")
        put("ide_ignore_compile_error", "设置报错忽略")
        put("ask_user", "向你确认选择")
        put("todo_write", "更新任务清单")
        put("subagent", "派生子任务分析")
        put("list_tool_groups", "查看可用工具分组")
        put("load_tool_group", "加载工具分组")
        put("get_project_overview", "读取项目概览")
        put("list_labels", "列出所有剧情标签")
        put("read_label", "读取剧情段落代码")
        put("read_label_tree", "查看剧情段落结构")
        put("list_characters", "列出角色定义")
        put("read_character", "读取角色设定")
        put("list_variables", "列出游戏变量")
        put("list_screens", "列出所有界面")
        put("read_screen", "读取界面代码")
        put("list_images", "列出游戏图片")
        put("list_audio", "列出音频素材")
        put("find_references", "查找代码引用位置")
        put("read_raw_file", "读取原始文件")
        put("get_lint_report", "运行官方语法检查")
        put("read_canvas_positions", "读取节点画布位置")
        put("find_invalid_jumps", "检查失效跳转")
        put("find_undefined_characters", "检查未定义角色")
        put("find_unused_characters", "检查未使用角色")
        put("find_missing_assets", "检查缺失素材")
        put("find_undefined_screens", "检查未定义界面")
        put("find_unreachable_labels", "检查不可达剧情")
        put("read_ignored_diagnostics", "读取已忽略诊断")
        put("refresh_project", "刷新项目索引")
        put("get_choice_graph", "读取剧情选项关系图")
        put("get_translation_coverage", "查看翻译完成度")
        put("find_stale_translations", "查找过期翻译")
        put("get_recent_edits", "查看最近改动记录")
        put("get_media_invariants", "检查媒体引用规则")
        put("get_scaffold_status", "检查脚手架状态")
        put("launch_preview", "启动引擎预览")
        put("stop_preview", "停止引擎预览")
        put("get_preview_status", "查看预览状态")
        put("warp_to", "跳转到指定剧情预览")
        put("set_drafting_mode", "切换草稿模式")
        put("generate_translation_scaffolding", "生成翻译模板")
        put("build_distribution", "构建发行包")
        put("add_label", "新建剧情标签")
        put("add_say", "添加角色对白")
        put("add_jump", "添加剧情跳转")
        put("add_call", "添加剧情调用")
        put("add_menu", "添加选项菜单")
        put("update_menu_choice", "修改菜单选项")
        put("add_condition_branch", "添加条件分支")
        put("set_variable_default", "设置变量默认值")
        put("rename_label", "重命名剧情标签")
        put("add_audio_play", "添加音乐播放")
        put("add_image_alias", "添加图片别名")
        put("add_character", "定义新角色")
        put("update_character", "修改角色设定")
        put("add_layered_image", "添加分层立绘")
        put("add_transform", "添加画面变换")
        put("add_screen", "新建游戏界面")
        put("update_options_field", "修改游戏选项配置")
        put("set_canvas_positions", "保存画布节点位置")
        put("set_ignored_diagnostics", "保存忽略诊断规则")
        put("add_menu_branch", "添加菜单分支")
        put("redirect_jump", "修改跳转目标")
        put("delete_label", "删除剧情标签")
        put("add_pause", "添加停顿")
        put("add_setvar", "添加变量赋值")
        put("add_show", "添加显示立绘")
        put("add_with_effect", "添加转场效果")
        put("add_flash", "添加闪白效果")
        put("new_project", "创建新项目")
        put("set_start_target", "设置开局入口")
        put("create_scene", "创建完整场景")
        put("create_choice_node", "创建选项剧情节点")
        put("create_route", "创建剧情路线骨架")
        put("add_dialogue_block", "批量添加对白")
        put("swap_background", "替换场景背景")
        put("add_character_to_scene", "添加立绘到场景")
        put("set_scene_music", "设置场景音乐")
        put("add_inventory_item_scaffold", "生成物品变量模板")
        put("add_minigame_screen_scaffold", "生成小游戏界面模板")
        put("add_screen_layout", "生成界面布局")
        put("add_stage", "生成舞台立绘布局")
        put("add_imagemap", "生成图片地图界面")
        put("repair_scaffold", "修复脚手架问题")
        put("apply_unified_diff", "应用代码差异补丁")
        put("exec_python_in_init", "执行初始化脚本")
    }

    /** 卡片上显示的中文工具名：永不把 snake_case 英文代号直接露给用户。 */
    fun chineseTitle(tool: String): String {
        val clean = tool.removePrefix("mcp__")
        fullTitles[clean]?.let { return it }
        fullTitles[tool]?.let { return it }
        return when {
            tool.startsWith("ide_") -> when {
                tool.contains("read") || tool.contains("list") -> "读取项目内容"
                tool.contains("write") || tool.contains("edit") || tool.contains("set") -> "修改项目文件"
                tool.contains("delete") || tool.contains("remove") -> "删除项目内容"
                else -> "执行项目操作"
            }
            tool.startsWith("mcp") -> "调用扩展工具"
            else -> "处理项目任务"
        }
    }

    fun describe(tool: String, argsJson: String, summary: String = ""): Info {
        val args: Map<String, Any?> = runCatching { JsonLite.parseObject(argsJson) }.getOrDefault(emptyMap())
        fun s(key: String, def: String = ""): String = (args[key] as? String)?.takeIf { it.isNotBlank() } ?: def

        val cleanPath = { raw: String ->
            if (raw.startsWith("/")) {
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
            AiNativeTools.IGNORE_COMPILE_ERROR -> Info("忽略报错", s("pattern").ifBlank { s("preset").ifBlank { s("action", "add") } })
            AiNativeTools.TERMINAL -> Info("终端", s("script").ifBlank { s("command") }.replace('\n', ' ').take(80))
            AiNativeTools.IMPORT_ATTACHMENT -> Info("导入素材", s("target_path").ifBlank { s("name", "附件") })
            AiNativeTools.LIST_ATTACHMENTS -> Info("列附件", "本轮附件")
            AiNativeTools.SET_BUILD_CONFIG -> Info("改配置", summary.ifBlank { "构建参数" })
            AiNativeTools.GAME_CARD -> Info("游戏卡", "")
            AiNativeTools.DRAW_IMAGE -> Info("绘图", cleanPath(s("path")))
            AiNativeTools.GENERATE_AUDIO -> Info("音频", cleanPath(s("path")))
            AiNativeTools.PREVIEW_GAME -> Info("预览", summary.ifBlank { "启动游戏" })
            AiNativeTools.GAME_DEBUG_WRITE -> Info("热修", s("path"))
            AiNativeTools.GAME_DEBUG_INFO -> Info("游戏状态", "运行诊断")
            AiNativeTools.BROWSE -> Info("网页", s("url"))
            AiNativeTools.WEB_SEARCH -> Info("搜索", s("query"))
            AiNativeTools.VISUAL_INFO -> Info("节点说明", "")
            AiNativeTools.VISUAL_GEN -> Info("生成剧情", s("scene").ifBlank { s("title").ifBlank { summary.take(40) } })
            AiNativeTools.VISUAL_PARSE -> Info("解析脚本", cleanPath(s("path")))
            "todo_write" -> Info("任务清单", summary)
            "subagent" -> Info("子任务", s("task").ifBlank { s("prompt") }.take(48))
            "load_tool_group" -> Info("工具组", s("group"))
            "list_tool_groups" -> Info("工具组", "")
            else -> {
                val target = s("label").ifBlank { s("path") }.ifBlank { s("file_path") }.ifBlank { s("name") }
                    .ifBlank { s("screen_name") }.ifBlank { s("url") }.ifBlank { s("query") }
                    .ifBlank { s("target") }.ifBlank { s("target_label") }
                Info(chineseTitle(tool), cleanPath(target).take(60))
            }
        }
    }

    /**
     * 当模型没写正文就直接调工具时，生成一句简短自然的开场白（仅面向用户的主代理使用）。
     * [avoid] 为上一轮用过的引导句，避免连续几轮说同一句机械话。
     */
    fun leadInText(tools: List<String>, avoid: String? = null): String {
        val names = tools.map { it.trim() }.filter { it.isNotEmpty() && it != "ask_user" }
        val first = names.firstOrNull().orEmpty()
        val allWrite = names.isNotEmpty() && names.all {
            it == "ide_write_file" || it.startsWith("add_") || it.startsWith("update_") || it.startsWith("set_")
        }
        val allRead = names.isNotEmpty() && names.all {
            it in setOf("ide_read_file", "ide_list_files", "ide_search_files", "ide_file_info") ||
                it.startsWith("read_") || it.startsWith("list_") || it.startsWith("find_") || it.startsWith("get_")
        }
        val candidates = when {
            first == "ide_search_files" || first.startsWith("find_") -> listOf("我先在项目里搜一下相关位置。", "我先查找一下要改的文件和内容。")
            first == "ide_compile" || first == "get_lint_report" -> listOf("我先跑一次编译检查有没有报错。", "我先验证一下当前项目能不能正常编译。")
            first == "ide_build_log" -> listOf("我先查看一下构建报错日志。", "我来看看日志里报的具体错误。")
            first == "ide_terminal" -> listOf("我先运行一下终端命令处理素材和文件。", "我先用终端命令检查一下项目环境。")
            first == "ide_build_apk" -> listOf("我现在开始打包安装包，请稍等片刻。", "我来打包游戏 APK，打包过程大约需要半分钟。")
            first == "ide_preview_game" || first == "launch_preview" -> listOf("我先启动游戏预览看看实际运行效果。", "我现在把游戏跑起来看一下画面。")
            first == "ide_draw_image" || first == "ide_generate_audio" -> listOf("我先来生成需要的素材文件。", "我这就开始制作图片和音频素材。")
            first == "ide_web_search" || first == "ide_browse" -> listOf("我先上网查一下相关资料确认一下。", "我去查一下官方文档里的准确写法。")
            first == "todo_write" -> listOf("我先把接下来要做的事情列成清单。", "我先整理一下这次的修改步骤。")
            first == "subagent" -> listOf("我先派一个子任务去并行摸清相关代码。", "我让子代理先帮我把相关文件梳理一遍。")
            first == "load_tool_group" -> listOf("我先加载需要的工具分组再继续。", "我先把接下来要用的工具准备好。")
            allWrite -> listOf("我来把修改写进项目脚本里。", "我现在开始写入这些改动。")
            allRead -> listOf("我先读一下相关的脚本文件看看。", "我先查看一下项目里现有的代码结构。", "我先看看相关文件的内容。")
            else -> listOf("我先来处理这一步需要的操作。", "我先检查一下当前进度再继续处理。")
        }
        return candidates.firstOrNull { it != avoid } ?: candidates.last()
    }
}
