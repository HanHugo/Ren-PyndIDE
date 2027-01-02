package com.renpy.mobile.ai

import com.renpy.mobile.core.ai.ProjectFsOps
import com.renpy.mobile.core.kernel.ActionType
import com.renpy.mobile.core.kernel.CallerKind
import com.renpy.mobile.core.kernel.ToolAction
import com.renpy.mobile.core.kernel.ToolCaller
import com.renpy.mobile.core.kernel.ToolGateway
import com.renpy.mobile.core.kernel.ToolGatewayHub
import com.renpy.mobile.core.project.ProjectFileStore
import com.renpy.mobile.core.project.WriteOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

import android.content.Context
import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import com.renpy.mobile.engine.ApkAssets
import com.renpy.mobile.engine.ApkBuilder
import com.renpy.mobile.engine.CompileService
import com.renpy.mobile.engine.EngineBridge
import com.renpy.mobile.engine.NvCoreBridge
import com.renpy.mobile.model.LogLevel
import com.renpy.mobile.project.ProjectInfo
import com.renpy.mobile.termux.TermuxBootstrap
import com.renpy.mobile.termux.TermuxSessionManager
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import com.renpy.mobile.i18n.t

/**
 * AI 原生 IDE 工具集：编译 / 打包 / 日志 / 终端 / rpy 文件 CRUD。
 *
 * 与 renpy-mcp 的 Python 工具不同，这些工具直接在 App 主进程用 Kotlin 实现，
 * 由 AgentLoop 本地执行（无需起 Python 子进程、无需 load_tool_group），
 * 默认全部注入系统，AI 一上来就能"真正动手"：写完整 rpy 脚本、编译、看日志、
 * 打包 APK、执行终端命令，不再局限于逐条微改工具。
 *
 * 文件类工具带路径白名单：只允许项目根 + App filesDir，阻断 ../ 穿越。
 */
object AiNativeTools {

    // ── 工具名常量 ──
    const val WRITE_FILE = "ide_write_file"
    const val READ_FILE = "ide_read_file"
    const val DELETE_FILE = "ide_delete_file"
    const val LIST_FILES = "ide_list_files"
    const val COMPILE = "ide_compile"
    const val BUILD_APK = "ide_build_apk"
    const val BUILD_LOG = "ide_build_log"
    const val TERMINAL = "ide_terminal"
    const val LIST_ATTACHMENTS = "ide_list_attachments"
    const val IMPORT_ATTACHMENT = "ide_import_attachment"
    const val SET_BUILD_CONFIG = "ide_set_build_config"
    const val GAME_CARD = "ide_game_card"
    const val DRAW_IMAGE = "ide_draw_image"
    const val GENERATE_AUDIO = "ide_generate_audio"
    const val BROWSE = "ide_browse"
    const val WEB_SEARCH = "ide_web_search"
    const val GAME_DEBUG_WRITE = "ide_game_debug_write"
    const val GAME_DEBUG_INFO = "ide_game_debug_info"
    const val VISUAL_INFO = "ide_visual_info"
    const val VISUAL_GEN = "ide_visual_gen"
    const val VISUAL_PARSE = "ide_visual_parse"
    const val PREVIEW_GAME = "ide_preview_game"
    const val MOVE_FILE = "ide_move_file"
    const val COPY_FILE = "ide_copy_file"
    const val MAKE_DIR = "ide_make_dir"
    const val SEARCH_FILES = "ide_search_files"
    const val FILE_INFO = "ide_file_info"
    const val IGNORE_COMPILE_ERROR = "ide_ignore_compile_error"

    val ALL = setOf(
        WRITE_FILE, READ_FILE, DELETE_FILE, LIST_FILES, COMPILE, BUILD_APK, BUILD_LOG, TERMINAL,
        LIST_ATTACHMENTS, IMPORT_ATTACHMENT, SET_BUILD_CONFIG, GAME_CARD, DRAW_IMAGE, GENERATE_AUDIO,
        BROWSE, WEB_SEARCH, GAME_DEBUG_WRITE, GAME_DEBUG_INFO,
        VISUAL_INFO, VISUAL_GEN, VISUAL_PARSE, PREVIEW_GAME,
        MOVE_FILE, COPY_FILE, MAKE_DIR, SEARCH_FILES, FILE_INFO, IGNORE_COMPILE_ERROR,
    )

    fun handles(name: String) = name in ALL

    /** 供 AgentLoop.ensureTools 注入 schema。 */
    fun schemas(): List<JSONObject> = listOf(
        fn(WRITE_FILE, t("创建或完整覆盖写入项目内任意文本文件（.rpy/.py/.txt 等）。用于一次性写完整脚本，不必逐条微改。目录会自动创建。"),
            obj(
                "path" to str(t("相对项目根的路径，如 game/script.rpy；也接受绝对路径（须在项目内）")),
                "content" to str(t("写入的完整文本内容")),
            ), listOf("path", "content")),
        fn(READ_FILE, t("读取项目内任意文本文件内容（支持 UTF-8/GBK 自动识别；大文件用 offset_line 分页读取全文）。"),
            obj(
                "path" to str(t("相对项目根的路径或绝对路径")),
                "max_chars" to num(t("本次最多返回的字符数，默认 30000")),
                "offset_line" to num(t("从第几行开始读（从 1 开始，默认 1）。读到 truncated 提示时按返回的 next 行号继续读")),
            ), listOf("path")),
        fn(DELETE_FILE, t("删除项目内的文件或文件夹。删除非空文件夹必须传 recursive=true；每次删除前自动做快照，可在 AI 面板一键回滚。"),
            obj(
                "path" to str(t("相对项目根的路径或绝对路径")),
                "recursive" to b("删除目录时是否递归删除全部子内容（非空目录必传 true）"),
            ), listOf("path")),
        fn(LIST_FILES, t("列出项目内指定目录下的目录与文件（含空目录与文件大小），用于浏览整个工程结构。"),
            obj(
                "path" to str(t("相对项目根的目录，默认 . 项目根")),
                "depth" to num(t("递归深度，默认 3")),
            ), emptyList()),
        fn(MOVE_FILE, t("移动或重命名项目内的文件或文件夹（如把 script.rpy 拆成 chapter1.rpy，或移动图片到子目录）。"),
            obj(
                "path" to str(t("源路径（相对项目根）")),
                "target_path" to str(t("目标路径（相对项目根，会自动创建父目录）")),
                "overwrite" to b("目标已存在时是否覆盖（默认 false）"),
            ), listOf("path", "target_path")),
        fn(COPY_FILE, t("复制项目内的文件或文件夹到另一位置（支持递归复制整个目录）。"),
            obj(
                "path" to str(t("源路径（相对项目根）")),
                "target_path" to str(t("目标路径（相对项目根）")),
                "overwrite" to b("目标已存在时是否覆盖（默认 false）"),
            ), listOf("path", "target_path")),
        fn(MAKE_DIR, t("在项目内创建目录（支持多级目录一次性创建）。"),
            obj("path" to str(t("要创建的目录相对路径，如 game/images/ch2"))), listOf("path")),
        fn(SEARCH_FILES, t("在项目中按关键词/正则搜索文件内容（返回 相对路径:行号: 内容），或按文件名模式查找文件。"),
            obj(
                "query" to str(t("要搜索的文本（不区分大小写）或正则表达式；只按文件名查找时留空")),
                "sub_dir" to str(t("限定子目录，默认 . 全项目")),
                "file_pattern" to str(t("文件名过滤，如 script 或 *.rpy（以 *. 开头按扩展名匹配）")),
                "regex" to b("query 是否按正则匹配（默认 false）"),
                "max_results" to num(t("最多返回条数，默认 200")),
            ), emptyList()),
        fn(FILE_INFO, t("查看项目内任意文件或目录的元信息（大小、修改时间、sha256、行数、子项数量、图片宽高）。"),
            obj("path" to str(t("路径（相对项目根）"))), listOf("path")),
        fn(COMPILE, t("编译当前 Ren'Py 项目（相当于点编译按钮），返回是否成功、错误等级、消息与编译日志。改完脚本后应调用它验证。"),
            obj(), emptyList()),
        fn(BUILD_APK, t("把当前项目打包成已签名 APK，返回成功与否、APK 路径与打包日志。需先编译成功、SDK 与工具链已安装。调用前先告诉用户「请耐心等待大约 30 秒」，打包较耗时。注意：包名/应用名/版本一律读取项目已保存的构建配置，不能通过本工具修改；如用户明确要改这些，先用 ide_set_build_config。"),
            obj(), emptyList()),
        fn(BUILD_LOG, t("读取最近一次编译/打包的日志输出，用于排查错误。"),
            obj("lines" to num(t("返回最后 N 行，默认 120")), "source" to str(t("compile 或 apk，默认 compile"))),
            emptyList()),
        fn(IGNORE_COMPILE_ERROR, t("管理当前项目需要忽略的编译/引擎报错规则（按不区分大小写子串匹配整个报错块，命中后回溯与重复摘要一起隐藏，并同步从编译日志与读日志结果中过滤）。当确认某类报错是误报或引擎非致命噪音时使用：action=add 添加 pattern，remove 移除，clear 清空，list 查看；也可传 preset=renpy_common 一键添加 Ren'Py 编译期 music/load_module/list_files 属性报错预设。注意：只用于已确认无害的报错，不要拿它掩盖真实代码错误。"),
            obj(
                "pattern" to str(t("要忽略的报错关键字或异常行片段（action=add/remove 时填），例如 module 'renpy' has no attribute 'music' 或 has no attribute 'music'")),
                "action" to str(t("操作：add（默认）/ remove / clear / list")),
                "preset" to str(t("可选预设名：renpy_common（一键加入 Ren'Py 编译期常见属性报错预设）")),
            ), emptyList()),
        fn(TERMINAL, t("在内置 Termux 环境执行一条 shell 命令并返回输出。仅在设备装有 Termux 环境时可用；可用来查看文件、运行脚本等。"),
            obj("script" to str(t("要执行的 shell 脚本/命令")), "timeout_ms" to num(t("超时毫秒，默认 60000"))),
            listOf("script")),
        fn(LIST_ATTACHMENTS, t("列出本轮用户随消息发送的图片/音频/文件附件，返回每个附件的序号(index)、文件名(name)、类型(kind)、MIME、大小。要读取或导入用户发的图/音频时，先调用它拿到 index。"),
            obj(), emptyList()),
        fn(IMPORT_ATTACHMENT, t("把本轮用户发送的某个图片/音频/文件附件读取出来，可重命名后复制进项目目录（如 game/images/hero.png、game/audio/bgm.mp3）。用于把用户发来的素材直接放进游戏工程。"),
            obj(
                "index" to num(t("附件序号，来自 ide_list_attachments，从 0 开始（与 name 二选一）")),
                "name" to str(t("按文件名匹配附件（与 index 二选一）")),
                "target_path" to str(t("项目内目标相对路径，如 game/images/bg.png；目录自动创建")),
            ), listOf("target_path")),
        fn(SET_BUILD_CONFIG, t("修改游戏的构建配置：应用名称、版本号、包名、图标、加载图、构建模式(debug/release)。只传要改的字段，未传的字段保持不变。图标/加载图可传项目内已有的图片路径（如 game/images/icon.png），也可用「本轮用户发的附件」：传 icon_attachment=序号 自动复制为图标。修改后打包即生效。切换构建模式会请求用户弹窗审批，除非用户明确要求，不要擅自改包名或构建模式。"),
            obj(
                "app_name" to str(t("游戏显示名称，如「星夜物语」")),
                "version" to str(t("版本号，如 1.2.0")),
                "package_name" to str(t("包名，如 com.me.story；规则：小写字母/数字/点，至少两段。仅当用户明确要求改时才传")),
                "icon_path" to str(t("图标图片的项目内相对路径，如 game/images/icon.png")),
                "splash_path" to str(t("加载图（启动画面）的项目内相对路径")),
                "icon_attachment" to num(t("用本轮用户发送的第 N 个图片附件作为图标（来自 ide_list_attachments 的 index），自动复制到 .apk-assets/icon.png")),
                "splash_attachment" to num(t("用本轮用户发送的第 N 个图片附件作为加载图")),
                "build_mode" to str(t("构建模式：debug 或 release。debug 会给游戏注入调试目录能力，让 AI 免重打包热修脚本；普通发布用 release。仅当用户明确要求 debug 时才传")),
            ), emptyList()),
        fn(GAME_CARD, t("向用户展示一张游戏卡片（显示图标、游戏名称、版本号、包名，带安装/分享按钮）。当用户问「游戏信息/当前配置/打包了吗」，或你想主动展示游戏成果时用。会读取当前构建配置与已打包的 APK；若尚未打包，卡片仍显示名称/版本/包名但无安装按钮。"),
            obj(), emptyList()),
        fn(DRAW_IMAGE, t("用代码画图并生成 PNG 图片保存到项目（如 game/images/bg.png）。三种模式：html（推荐，AI 写 HTML+CSS 用 WebView 渲染成图，能画出复杂排版/渐变/阴影/文字/表格/SVG，表现力最强）、pix（Kotlin Canvas 画渐变背景+几何图形+文字，无需依赖最稳）、code（写 Python+Pillow 代码经 Termux 执行，需设备装 Pillow）。AI 通过写代码「作画」，做背景图/标题图/海报/立绘底图/UI 预览等。"),
            obj(
                "path" to str(t("输出图片的项目内相对路径，如 game/images/bg.png（默认 game/images/generated.png）")),
                "mode" to str(t("html / pix / code，默认 html")),
                "width" to num(t("像素宽，默认 1280")),
                "height" to num(t("像素高，默认 720")),
                "html" to str(t("完整 HTML 文档（含内联 CSS，可含 SVG），html 模式用。渲染时视口固定为 width×height，body margin 建议设为 0。可自由用渐变/阴影/圆角/flex/grid/字体等做复杂画面")),
                "background" to str(t("背景色，十六进制如 #1A1A2E；渐变用 bg_gradient 字段（pix 模式）")),
                "bg_gradient" to str(t("渐变背景「起始色,结束色,方向」，方向 v/h/diag，如 #0F2027,#203A43,diag（pix 模式）")),
                "ops" to str(t("绘制指令 JSON 数组字符串，pix 模式用。每项是一个对象：{\"type\":\"rect|circle|ellipse|line|text|roundrect\",\"x\":..,\"y\":..,\"w\":..,\"h\":..,\"color\":\"#RRGGBB\",\"alpha\":255,\"text\":\"...\",\"size\":48,\"stroke\":2,\"r\":50}")),
                "code" to str(t("Python 绘图源码，code 模式用。需用 PIL 存到 output 变量指定的路径；可用 Pillow 画任意图")),
            ), listOf("path")),
        fn(GENERATE_AUDIO, t("生成音频文件保存到项目（如 game/audio/bgm.wav）。两种模式：synth 用 Kotlin 合成波形（正弦/方波/三角/锯齿/和弦/音符序列），稳定无需联网，适合 BGM/音效；tts 用开源 espeak-ng/Piper 把文字转语音（需设备 Termux 装了 espeak-ng 或 piper，适合角色配音旁白）。生成后可在 rpy 中用相对路径引用。"),
            obj(
                "path" to str(t("输出音频的项目内相对路径，如 game/audio/bgm.wav（默认 game/audio/generated.wav）")),
                "mode" to str(t("synth 或 tts，默认 synth")),
                "notes" to str(t("synth 模式音符序列 JSON 数组字符串，每项 {\"freq\":440,\"dur\":0.5,\"wave\":\"sine\",\"vol\":0.8}；freq=频率Hz，dur=秒，wave=sine/square/triangle/saw，vol=0~1；留空则生成一段简单示例旋律")),
                "sample_rate" to num(t("采样率，默认 22050")),
                "text" to str(t("tts 模式要合成的文字")),
                "voice" to str(t("tts 音色，如 zh/en；espeak-ng 用 -v 参数，piper 用模型名")),
                "engine" to str(t("tts 引擎 espeak 或 piper，默认 espeak")),
            ), listOf("path")),
        fn(BROWSE, t("联网打开一个网址并读取网页正文（自动去掉脚本/样式/标签，返回标题与正文文本）。用于查文档、查资料、读某个网页内容。需要提供完整 http/https URL。"),
            obj(
                "url" to str(t("要访问的完整网址，如 https://www.renpy.org/doc/html/  ")),
                "max_chars" to num(t("最多返回正文字符数，默认 12000")),
            ), listOf("url")),
        fn(WEB_SEARCH, t("联网搜索关键词，返回结果标题、链接与摘要。用于查最新资料、找文档、确认事实。基于公开搜索页解析，无需 API Key。"),
            obj(
                "query" to str(t("搜索关键词")),
                "limit" to num(t("返回条数，默认 6")),
            ), listOf("query")),
        fn(GAME_DEBUG_INFO, t("查询当前游戏的调试模式状态：是否为 debug 构建、包名、debug provider 的 authority、游戏私有调试目录路径。修改游戏私有脚本前先调用它确认 debug 已开启。"),
            obj(), emptyList()),
        fn(GAME_DEBUG_WRITE, t("【debug 模式专用】直接把一个脚本写进「已安装游戏」的私有调试目录（filesDir/game），无需重新打包 APK——游戏下次启动即加载新脚本。用于不重打包热修 bug：先 ide_game_debug_info 确认 debug 已开启，再用本工具写 .rpy。注意：要用 debug 模式重新打一次包并安装，游戏里才会带这个能力；用户普通打包（release）的游戏不支持。"),
            obj(
                "path" to str(t("相对 game 目录的路径，如 script.rpy 或 patches/fix.rpy；目录自动创建")),
                "content" to str(t("写入的完整脚本文本")),
            ), listOf("path", "content")),
        fn(VISUAL_INFO, t("查询节点式可视化内核（NeMoWister core）是否可用，并列出全部可用节点类型。用它确认 ide_visual_gen 能生成哪些节点。"),
            obj(), emptyList()),
        fn(VISUAL_GEN, t("【节点式生成 .rpy】用「场景→节点」的结构化方式生成 Ren'Py 脚本，比手写更不易出错，自带角色定义、场景、对白、菜单、跳转、背景/立绘/音乐等。基于 NeMoWister 开源内核（MIT）。用户说「用节点/可视化方式写一段剧情/场景」或要快速搭剧情骨架时用。生成后可用 ide_compile 验证。节点 type 可用值见 ide_visual_info（也支持中文别名：对白/旁白/背景/立绘/音乐/音效/标签/跳转/菜单/暂停/返回/注释）。"),
            obj(
                "title" to str(t("游戏/脚本标题，如「星夜物语」")),
                "label" to str(t("起始 label 名，默认 start")),
                "characters" to arr(t("角色数组，每项 {name, variable, color}；variable 是 rpy 里用的变量名")),
                "scenes" to arr(t("场景数组，每项 {name, nodes:[...]}。节点字段：type(必填), text, character_var, bg_var, cg_var, sprite_var, music_var, sound_var, label_name, jump_target, prompt, choices([[文本,跳转],...]), pause_duration, comment_text, transition")),
                "out_path" to str(t("可选：相对项目根的输出路径如 game/story.rpy；传了就直接写文件，不传则只在结果里返回脚本文本")),
            ), listOf("title", "scenes")),
        fn(VISUAL_PARSE, t("【解析 .rpy 为节点】把现有 Ren'Py 脚本解析成「场景→节点」结构化 JSON（含识别率、未识别行、缺失资源提示）。用于理解现有脚本结构、统计节点、找未识别代码。基于 NeMoWister 开源内核（MIT）。"),
            obj(
                "path" to str(t("项目内 .rpy 相对路径，如 game/script.rpy")),
                "text" to str(t("或直接传脚本文本（与 path 二选一）")),
            ), emptyList()),
        fn(PREVIEW_GAME, t("【真实游戏画面预览】用真正的 Ren'Py 引擎在独立进程里跑起当前项目，把游戏画面显示在一个可交互窗口里（能点击、选择、看动画转场，是 100% 真实游戏画面，不是示意图）。写完/改完脚本想「预览游戏效果/跑起来看看/给我看画面」时用。会先自动编译项目（确保脚本生效），然后启动游戏窗口。用户可直接在窗口里操作游戏，关闭窗口即结束预览。窗口右下角有调试器面板（日志/诊断/截图/性能/控制台），出现黑屏或闪退时可展开查看。注意：仅 arm64 设备且已安装 Ren'Py SDK 时可用；首次启动稍慢。"),
            obj(
                "skip_compile" to num(t("可选：1=跳过编译直接用上次编译结果（改了资源或想快速重开时用），默认 0=先编译")),
                "debug" to num(t("可选：1=启用调试器面板（默认 1，含日志/诊断/控制台）；0=关闭调试器纯净预览")),
            ), emptyList()),
    )

    // ── schema 构造小工具 ──
    private fun str(desc: String) = JSONObject().put("type", "string").put("description", desc)
    private fun b(desc: String) = JSONObject().put("type", "boolean").put("description", desc)
    private fun num(desc: String) = JSONObject().put("type", "number").put("description", desc)
    private fun arr(desc: String) = JSONObject().put("type", "array").put("description", desc)
        .put("items", JSONObject().put("type", "object"))
    private fun obj(vararg fields: Pair<String, JSONObject>) = JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject().apply { fields.forEach { (k, v) -> put(k, v) } })
    }
    private fun fn(name: String, desc: String, params: JSONObject, required: List<String>): JSONObject =
        JSONObject().apply {
            put("type", "function")
            put("function", JSONObject().apply {
                put("name", name)
                put("description", desc)
                put("parameters", params.apply {
                    if (required.isNotEmpty()) put("required", JSONArray().apply { required.forEach { put(it) } })
                })
            })
        }

    /** 执行结果：summary 给状态条，detail 作为 tool 消息回灌给模型；added/removed/diffText 供 UI 画紧凑工具行与 Diff。 */
    data class ToolOutcome(
        val ok: Boolean,
        val summary: String,
        val detail: String,
        val changed: String? = null,
        val added: Int = 0,
        val removed: Int = 0,
        val diffText: String = "",
    )

    private fun isFullProject(context: Context): Boolean =
        AiPrefs.getPermissionMode(context) == com.renpy.mobile.core.kernel.AiPermissionMode.FULL_PROJECT

    private fun ProjectFsOps.WriteResult.toOutcome(changed: String? = null): ToolOutcome =
        ToolOutcome(ok, summary, detail, changed, added, removed, diffLines.joinToString("\n"))

    /**
     * 本地执行一个原生工具。运行在 AgentLoop 的 IO 协程里，可直接 suspend 调编译/打包。
     */
    suspend fun execute(
        context: Context,
        projectPath: String,
        tool: String,
        args: JSONObject,
        attachments: List<AiAttachment> = emptyList(),
        gateway: ToolGateway? = null,
    ): ToolOutcome = withContext(Dispatchers.IO) {
        val callerId = args.optString("caller_id", "ai-session")
        when (tool) {
            WRITE_FILE -> writeFileGuarded(gateway, context, projectPath, args)
            READ_FILE -> ProjectFsOps.readText(
                File(projectPath), args.optString("path"),
                args.optInt("max_chars", 30000), args.optInt("offset_line", 1),
            ).toOutcome()
            DELETE_FILE -> deleteFileGuarded(gateway, context, projectPath, args)
            LIST_FILES -> ProjectFsOps.listFiles(
                File(projectPath), args.optString("path").ifBlank { "." }, args.optInt("depth", 3),
            ).toOutcome()
            MOVE_FILE -> moveFileGuarded(gateway, projectPath, args)
            COPY_FILE -> copyFileGuarded(gateway, projectPath, args)
            MAKE_DIR -> makeDirGuarded(gateway, projectPath, args)
            SEARCH_FILES -> ProjectFsOps.searchFiles(
                File(projectPath), args.optString("query"), args.optString("sub_dir"),
                args.optString("file_pattern"), args.optBoolean("regex", false), args.optInt("max_results", 200),
            ).toOutcome()
            FILE_INFO -> ProjectFsOps.fileInfo(File(projectPath), args.optString("path")).toOutcome()
            COMPILE -> compile(context, projectPath)
            BUILD_APK -> buildApkGuarded(gateway, context, projectPath, args)
            BUILD_LOG -> buildLog(context, projectPath, args)
            TERMINAL -> terminalGuarded(gateway, context, projectPath, args)
            LIST_ATTACHMENTS -> listAttachments(attachments)
            IMPORT_ATTACHMENT -> importAttachment(context, projectPath, args, attachments)
            SET_BUILD_CONFIG -> setBuildConfigGuarded(gateway, context, projectPath, args, attachments)
            IGNORE_COMPILE_ERROR -> ignoreCompileError(projectPath, args)
            GAME_CARD -> gameCardInfo(context, projectPath)
            DRAW_IMAGE -> AiMediaTools.drawImage(context, projectPath, args)
            GENERATE_AUDIO -> AiMediaTools.generateAudio(context, projectPath, args)
            BROWSE -> AiBrowserTools.browse(args)
            WEB_SEARCH -> AiBrowserTools.webSearch(args)
            GAME_DEBUG_INFO -> gameDebugInfo(context, projectPath)
            GAME_DEBUG_WRITE -> gameDebugWriteGuarded(gateway, context, projectPath, args)
            VISUAL_INFO -> visualInfo(context)
            VISUAL_GEN -> visualGen(context, projectPath, args)
            VISUAL_PARSE -> visualParse(context, projectPath, args)
            PREVIEW_GAME -> previewGame(context, projectPath, args)
            else -> ToolOutcome(false, "未知原生工具：$tool", "unknown tool: $tool")
        }
    }

    /** 路径白名单：项目根 + App filesDir；阻断 ../ 穿越。 */
    private fun resolve(context: Context, projectRoot: String, raw: String): File? {
        if (raw.isBlank()) return null
        val f = if (File(raw).isAbsolute) File(raw) else File(projectRoot, raw)
        val canon = f.canonicalPath
        val roots = listOfNotNull(
            projectRoot.takeIf { it.isNotBlank() },
            context.filesDir.absolutePath,
        ).map { runCatching { File(it).canonicalPath }.getOrNull() }
        val inside = roots.any { r -> r != null && (canon == r || canon.startsWith(r + File.separator)) }
        return if (inside) f else null
    }

    private class ToolExecFailureException(message: String) : Exception(message)

    private suspend fun runThroughGateway(
        gateway: ToolGateway?,
        projectRoot: String,
        actionType: ActionType,
        targetPath: String?,
        summary: String,
        timeoutMs: Long,
        extraTargetPaths: List<String> = emptyList(),
        block: suspend () -> ToolOutcome,
    ): ToolOutcome {
        if (gateway == null) return block()
        var blockSummary: String? = null
        var captured: ToolOutcome? = null
        val res = gateway.execute(
            caller = ToolCaller(CallerKind.AI, "agent-loop"),
            action = ToolAction(actionType, targetPath, redactSummary(summary)),
            timeoutMs = timeoutMs,
            extraTargetPaths = extraTargetPaths,
        ) {
            val r = block()
            captured = r
            blockSummary = r.summary
            if (!r.ok) throw ToolExecFailureException(r.summary + "\n" + r.detail)
            r.detail
        }
        val c = captured
        return when {
            res.ok && c != null -> c
            res.ok -> ToolOutcome(true, blockSummary ?: res.message.take(80).ifBlank { "执行成功" }, res.message)
            c != null -> c.copy(detail = res.message.ifBlank { c.detail })
            else -> ToolOutcome(false, blockSummary ?: res.message.take(120), res.message)
        }
    }

    private fun redactSummary(raw: String): String =
        com.renpy.mobile.core.kernel.Redactor.redact(raw).take(400)

    private fun resolveInProject(projectRoot: String, raw: String): File? =
        ProjectFsOps.resolveInside(File(projectRoot), raw)

    private suspend fun writeFileGuarded(gateway: ToolGateway?, context: Context, projectRoot: String, args: JSONObject): ToolOutcome {
        val raw = args.optString("path")
        val resolved = resolveInProject(projectRoot, raw)
        val targetPath = resolved?.absolutePath ?: File(projectRoot, raw).path
        val content = args.optString("content")
        val isBuildCfg = targetPath.endsWith("android-build.json")
        val actType = if (isBuildCfg) ActionType.CHANGE_BUILD_MODE else ActionType.WRITE_FILE
        val allowAll = isFullProject(context)
        return runThroughGateway(gateway, projectRoot, actType, targetPath,
            "AI 写入文件 ${resolved?.name ?: raw}（${content.length} 字符）", 60_000L) {
            val r = ProjectFsOps.writeText(File(projectRoot), raw, content,
                expectedHash = args.optString("expected_hash").takeIf { it.isNotBlank() },
                allowAllProjectFiles = allowAll)
            r.toOutcome(changed = resolved?.absolutePath)
        }
    }

    private suspend fun deleteFileGuarded(gateway: ToolGateway?, context: Context, projectRoot: String, args: JSONObject): ToolOutcome {
        val raw = args.optString("path")
        val resolved = resolveInProject(projectRoot, raw)
        val targetPath = resolved?.absolutePath ?: File(projectRoot, raw).path
        val recursive = args.optBoolean("recursive", false)
        return runThroughGateway(gateway, projectRoot, ActionType.DELETE_FILE, targetPath,
            "AI 删除${if (recursive) "目录（递归）" else "文件"} ${resolved?.name ?: raw}", 30_000L) {
            ProjectFsOps.deletePath(File(projectRoot), raw, recursive)
                .toOutcome(changed = resolved?.absolutePath)
        }
    }

    private suspend fun moveFileGuarded(gateway: ToolGateway?, projectRoot: String, args: JSONObject): ToolOutcome {
        val srcRaw = args.optString("path")
        val dstRaw = args.optString("target_path")
        val src = resolveInProject(projectRoot, srcRaw)
        val dst = resolveInProject(projectRoot, dstRaw)
        val targetPath = dst?.absolutePath ?: File(projectRoot, dstRaw).path
        val extras = listOfNotNull(src?.absolutePath)
        val overwrite = args.optBoolean("overwrite", false)
        return runThroughGateway(gateway, projectRoot, ActionType.RENAME_FILE, targetPath,
            "AI 移动/重命名 $srcRaw → $dstRaw", 60_000L, extraTargetPaths = extras) {
            ProjectFsOps.movePath(File(projectRoot), srcRaw, dstRaw, overwrite)
                .toOutcome(changed = dst?.absolutePath)
        }
    }

    private suspend fun copyFileGuarded(gateway: ToolGateway?, projectRoot: String, args: JSONObject): ToolOutcome {
        val srcRaw = args.optString("path")
        val dstRaw = args.optString("target_path")
        val dst = resolveInProject(projectRoot, dstRaw)
        val targetPath = dst?.absolutePath ?: File(projectRoot, dstRaw).path
        val overwrite = args.optBoolean("overwrite", false)
        return runThroughGateway(gateway, projectRoot, ActionType.WRITE_FILE, targetPath,
            "AI 复制 $srcRaw → $dstRaw", 60_000L) {
            ProjectFsOps.copyPath(File(projectRoot), srcRaw, dstRaw, overwrite)
                .toOutcome(changed = dst?.absolutePath)
        }
    }

    private suspend fun makeDirGuarded(gateway: ToolGateway?, projectRoot: String, args: JSONObject): ToolOutcome {
        val raw = args.optString("path")
        val resolved = resolveInProject(projectRoot, raw)
        val targetPath = resolved?.absolutePath ?: File(projectRoot, raw).path
        return runThroughGateway(gateway, projectRoot, ActionType.WRITE_FILE, targetPath,
            "AI 创建目录 $raw", 30_000L) {
            ProjectFsOps.makeDir(File(projectRoot), raw)
                .toOutcome(changed = resolved?.absolutePath)
        }
    }

    private suspend fun compile(context: Context, projectRoot: String): ToolOutcome {
        if (EngineBridge.engineSoPath(context) == null || EngineBridge.sdkBase(context) == null)
            return ToolOutcome(false, "编译失败：SDK/引擎未安装", "SDK or engine not installed")
        val project = ProjectInfo(name = File(projectRoot).name, path = projectRoot, template = "", createdAt = 0L)
        val logs = StringBuilder()
        val result = EngineBridge.compile(context, project,
            onLog = { _, msg -> if (logs.length < 8000) logs.appendLine(msg) },
            onProgress = { _, _, _, _ -> })
        val detail = buildString {
            appendLine("success=${result.success} level=${result.level} rpyc=${result.rpycCount}")
            appendLine(result.message)
            if (logs.isNotBlank()) appendLine("--- 编译日志(尾) ---\n${logs.toString().takeLast(4000)}")
        }
        return ToolOutcome(result.success,
            if (result.success) "编译成功（${result.rpycCount} 个脚本）" else "编译失败：${result.message}",
            detail)
    }

    private suspend fun buildApk(context: Context, projectRoot: String, args: JSONObject): ToolOutcome {
        if (!com.renpy.mobile.installer.BuildToolchainInstaller.isInstalled())
            return ToolOutcome(false, "打包失败：工具链未安装", "build toolchain not installed")
        if (!TermuxBootstrap.isInstalled(context))
            return ToolOutcome(false, "打包失败：Termux 环境未安装", "termux not installed")
        val project = ProjectInfo(name = File(projectRoot).name, path = projectRoot, template = "", createdAt = 0L)
        // 包名/名称/版本一律读取项目已保存的构建配置，绝不采用 AI 传参：
        // 此前 AI 打包时习惯性传 package_name=com.renpy.game，覆盖了用户配置，表现为「总改包名」。
        // 用户确实要改这些字段时，应显式调用 ide_set_build_config（写回配置）后再打包。
        val saved = ApkAssets.load(projectRoot)
        val cfg = ApkBuilder.BuildConfig(
            packageName = saved.packageName.ifBlank { "com.renpy.game" },
            appName = saved.appName.ifBlank { File(projectRoot).name },
            version = saved.version.ifBlank { "1.0" },
            orientation = saved.orientation.ifBlank { "sensorLandscape" },
            iconPath = saved.iconPath,
            splashPath = saved.splashPath,
            signingMode = saved.signingMode.ifBlank { "auto" },
            keystorePath = saved.keystorePath,
            keyAlias = saved.keyAlias.ifBlank { "android" },
            storePassword = saved.storePassword.ifBlank { "android" },
            keyPassword = saved.keyPassword.ifBlank { "android" },
            buildMode = saved.buildMode.ifBlank { "release" },
        )
        val logs = StringBuilder()
        val result = ApkBuilder.build(context, project, cfg,
            onLog = { if (logs.length < 8000) logs.appendLine(it) },
            onProgress = { _, _ -> })
        val detail = buildString {
            appendLine("success=${result.success}")
            appendLine(result.message)
            result.apkPath?.let { appendLine("apk=$it") }
            if (logs.isNotBlank()) appendLine("--- 打包日志(尾) ---\n${logs.toString().takeLast(4000)}")
        }
        return ToolOutcome(result.success,
            if (result.success) "打包成功：${result.apkPath ?: ""}" else "打包失败：${result.message}",
            detail)
    }

    private fun buildLog(context: Context, projectRoot: String, args: JSONObject): ToolOutcome {
        val source = args.optString("source").ifBlank { "compile" }
        val lines = args.optInt("lines", 120)
        val dir = if (source == "apk") com.renpy.mobile.engine.ApkBuilder.workDir(context)
        else CompileService.workDir(context)
        val fileName = if (source == "apk") "build.log" else CompileService.F_LOG
        val file = File(dir, fileName)
        if (!file.exists()) return ToolOutcome(false, "没有找到日志", "no log file: ${file.absolutePath}")
        val raw = file.readText(Charsets.UTF_8).lineSequence().toList()
        val filtered = if (source == "apk") raw
            else com.renpy.mobile.core.diagnostic.CompileErrorFilter.filter(
                raw, com.renpy.mobile.core.diagnostic.CompileErrorIgnoreStore.load(File(projectRoot)),
            ).lines
        val text = filtered.takeLast(lines).joinToString("\n")
        return ToolOutcome(true, "已读取 $fileName", text.ifBlank { "(日志为空)" })
    }

    private fun ignoreCompileError(projectRoot: String, args: JSONObject): ToolOutcome {
        val dir = File(projectRoot)
        val (ok, msg) = com.renpy.mobile.core.diagnostic.CompileErrorIgnoreStore.applyAction(
            dir,
            args.optString("action", "add"),
            args.optString("pattern", ""),
            args.optString("preset", ""),
        )
        val rules = com.renpy.mobile.core.diagnostic.CompileErrorIgnoreStore.load(dir)
        val detail = buildString {
            appendLine(msg)
            appendLine("rules_count=${rules.size}")
            rules.forEachIndexed { i, r -> appendLine("${i + 1}. $r") }
        }
        return ToolOutcome(ok, msg.lineSequence().first().take(100), detail)
    }

    private suspend fun terminalGuarded(gateway: ToolGateway?, context: Context, projectRoot: String, args: JSONObject): ToolOutcome {
        val script = args.optString("script")
        if (script.isBlank()) return ToolOutcome(false, "命令不能为空", "empty script")
        val timeoutMs = args.optLong("timeout_ms", 60_000L).coerceIn(1000L, 300_000L)
        return runThroughGateway(gateway, context.filesDir.path, ActionType.RUN_SHELL, null,
            "AI 执行终端命令：${script.take(240)}", timeoutMs + 5000L) {
            withContext(Dispatchers.IO) { terminalExec(context, projectRoot, script, timeoutMs) }
        }
    }

    private fun terminalExec(context: Context, projectRoot: String, script: String, timeoutMs: Long): ToolOutcome {
        if (!TermuxBootstrap.isInstalled(context))
            return ToolOutcome(false, "终端不可用：Termux 环境未安装", "termux not installed")
        val log = File(context.cacheDir, "ai-native-terminal.log")
        if (log.exists()) log.delete()
        // 默认先 cd 到当前项目根目录再执行，保证相对路径操作落在当前工程内
        val safeRoot = projectRoot.replace("'", "'\\''")
        val wrappedScript = "cd '$safeRoot' || exit 90\n$script\n"
        val code = try {
            TermuxSessionManager(context).execBackground(wrappedScript, log, timeoutMs = timeoutMs)
        } catch (e: Exception) {
            return ToolOutcome(false, "终端执行失败：${e.message}", "terminal error: ${e.message}")
        }
        val output = if (log.exists()) {
            val txt = String(log.readBytes(), Charsets.UTF_8)
            if (txt.length > 8000) txt.takeLast(8000) else txt
        } else ""
        if (code == -124) {
            return ToolOutcome(false, "终端执行超时（${timeoutMs}ms，已终止进程树）", "timed_out=true timeout_ms=$timeoutMs exit=-124\n$output")
        }
        return ToolOutcome(code == 0, "终端退出码 $code", "exit=$code\n$output")
    }

    private suspend fun buildApkGuarded(gateway: ToolGateway?, context: Context, projectRoot: String, args: JSONObject): ToolOutcome {
        return runThroughGateway(gateway, projectRoot, ActionType.BUILD_APK, null,
            "AI 请求打包游戏 APK（使用当前项目已保存的包名与签名配置）", 600_000L) {
            withContext(Dispatchers.IO) { buildApk(context, projectRoot, args) }
        }
    }

    /** 列出本轮用户随消息发送的图片/音频/文件附件，供 AI 按 index 或 name 取用。 */
    private fun listAttachments(attachments: List<AiAttachment>): ToolOutcome {
        if (attachments.isEmpty()) {
            return ToolOutcome(true, "本轮没有附件", "当前这轮用户没有发送任何附件。")
        }
        val sb = StringBuilder("本轮共 ${attachments.size} 个附件：\n")
        attachments.forEachIndexed { i, a ->
            val kindZh = when (a.kind) {
                AiAttachment.Kind.IMAGE -> "图片"
                AiAttachment.Kind.AUDIO -> "音频"
                AiAttachment.Kind.FILE -> "文件"
            }
            sb.appendLine("[$i] name=${a.name} kind=$kindZh mime=${a.mime} size=${a.sizeBytes}B")
        }
        sb.appendLine("用 ide_import_attachment(index 或 name, target_path) 可重命名并复制进项目。")
        return ToolOutcome(true, "本轮 ${attachments.size} 个附件", sb.toString())
    }

    /**
     * 把本轮某个附件按 index/name 取出，写入项目内 target_path（可重命名）。
     * 二进制原样复制（图片/音频不解码成文本），目录自动创建，路径受白名单保护。
     */
    private fun importAttachment(
        context: Context,
        projectRoot: String,
        args: JSONObject,
        attachments: List<AiAttachment>,
    ): ToolOutcome {
        if (attachments.isEmpty())
            return ToolOutcome(false, "本轮没有附件", "当前这轮用户没有发送任何附件。")
        val targetRaw = args.optString("target_path")
        if (targetRaw.isBlank())
            return ToolOutcome(false, "缺少目标路径", "target_path is required")
        // 按 index 或 name 定位附件
        val byIndex = if (args.has("index")) args.optInt("index", -1) else -1
        val byName = args.optString("name")
        val attachment = when {
            byIndex in attachments.indices -> attachments[byIndex]
            byName.isNotBlank() -> attachments.firstOrNull {
                it.name.equals(byName, true) || it.name.contains(byName, true)
            }
            else -> null
        } ?: return ToolOutcome(
            false, "未找到附件",
            "找不到指定附件。可用 index=$byIndex name=$byName；先调用 ide_list_attachments 查看。"
        )

        val target = resolve(context, projectRoot, targetRaw)
            ?: return ToolOutcome(false, "目标路径不在允许范围", "target_path not allowed: $targetRaw")
        return try {
            target.parentFile?.mkdirs()
            target.writeBytes(attachment.decodeBytes())
            val rel = runCatching { target.relativeTo(File(projectRoot)).path }.getOrDefault(target.name)
            ToolOutcome(
                true,
                "已导入 ${attachment.name} → $rel",
                "附件「${attachment.name}」(${attachment.kind}) 已复制为 $rel（${target.length()} 字节）。" +
                    "若这是图片/音频，可在 rpy 中用相对路径引用，例如 image bg = \"$rel\"。",
                rel,
            )
        } catch (e: Exception) {
            ToolOutcome(false, "导入失败：${e.message}", "import attachment error: ${e.message}")
        }
    }

    /**
     * 修改游戏构建配置（名称/版本/包名/图标/加载图）。
     * 只覆盖本轮明确传入的字段；图标/加载图若来自本轮附件，先复制进项目 .apk-assets/ 再引用。
     */
    private suspend fun setBuildConfigGuarded(
        gateway: ToolGateway?,
        context: Context,
        projectRoot: String,
        args: JSONObject,
        attachments: List<AiAttachment>,
    ): ToolOutcome {
        val current = withContext(Dispatchers.IO) { ApkAssets.load(projectRoot).buildMode }
        val requestedMode = args.optString("build_mode").trim().takeIf { it == "debug" || it == "release" }
        val modeChanging = requestedMode != null && requestedMode != current
        val actionType = if (modeChanging) ActionType.CHANGE_BUILD_MODE else ActionType.WRITE_FILE
        val summary = if (modeChanging)
            "AI 请求切换构建模式：$current → $requestedMode（debug 模式会向游戏注入私有目录调试服务）"
        else "AI 请求修改游戏构建配置（名称/版本/包名/图标/加载图等）"
        return runThroughGateway(
            gateway, projectRoot, actionType, File(projectRoot, "android-build.json").absolutePath,
            summary, 60_000L,
        ) {
            setBuildConfig(context, projectRoot, args, attachments)
        }
    }

    private fun setBuildConfig(
        context: Context,
        projectRoot: String,
        args: JSONObject,
        attachments: List<AiAttachment>,
    ): ToolOutcome {
        return try {
            val cfg = ApkAssets.load(projectRoot)
            var appName = cfg.appName
            var version = cfg.version
            var packageName = cfg.packageName
            var iconPath = cfg.iconPath
            var splashPath = cfg.splashPath
            var buildMode = cfg.buildMode
            val changes = mutableListOf<String>()

            if (args.has("app_name") && args.optString("app_name").isNotBlank()) {
                appName = args.optString("app_name").trim(); changes += "名称=$appName"
            }
            if (args.has("version") && args.optString("version").isNotBlank()) {
                version = args.optString("version").trim(); changes += "版本=$version"
            }
            if (args.has("package_name") && args.optString("package_name").isNotBlank()) {
                val pkg = args.optString("package_name").trim()
                if (!Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$").matches(pkg))
                    return ToolOutcome(false, "包名格式不合法", "invalid package name: $pkg（需小写字母/数字/点，至少两段，每段以小写字母开头）")
                packageName = pkg; changes += "包名=$pkg"
            }
            if (args.has("build_mode") && args.optString("build_mode").isNotBlank()) {
                val mode = args.optString("build_mode").trim()
                if (mode != "debug" && mode != "release")
                    return ToolOutcome(false, "构建模式不合法", "invalid build_mode: $mode（只能 debug 或 release）")
                buildMode = mode; changes += "构建模式=$mode"
            }

            // 图标/加载图：优先附件，其次项目内路径
            val assetsDir = File(projectRoot, ".apk-assets").apply { mkdirs() }
            fun fromAttachment(idxKey: String, destName: String): String? {
                if (!args.has(idxKey)) return null
                val idx = args.optInt(idxKey, -1)
                if (idx !in attachments.indices) return null
                val a = attachments[idx]
                val dest = File(assetsDir, destName)
                dest.writeBytes(a.decodeBytes())
                return dest.absolutePath
            }
            fromAttachment("icon_attachment", "icon.png")?.let {
                iconPath = it; changes += "图标=用户图片"
            }
            fromAttachment("splash_attachment", "splash.png")?.let {
                splashPath = it; changes += "加载图=用户图片"
            }
            if (args.has("icon_path") && args.optString("icon_path").isNotBlank()) {
                val raw = args.optString("icon_path")
                val f = if (File(raw).isAbsolute) File(raw) else File(projectRoot, raw)
                if (!f.isFile) return ToolOutcome(false, "图标文件不存在", "icon not found: $raw")
                iconPath = f.absolutePath; changes += "图标=$raw"
            }
            if (args.has("splash_path") && args.optString("splash_path").isNotBlank()) {
                val raw = args.optString("splash_path")
                val f = if (File(raw).isAbsolute) File(raw) else File(projectRoot, raw)
                if (!f.isFile) return ToolOutcome(false, "加载图文件不存在", "splash not found: $raw")
                splashPath = f.absolutePath; changes += "加载图=$raw"
            }

            if (changes.isEmpty())
                return ToolOutcome(false, "没有指定要修改的字段", "no fields to change")

            ApkAssets.save(projectRoot, cfg.copy(
                appName = appName, version = version, packageName = packageName,
                iconPath = iconPath, splashPath = splashPath, buildMode = buildMode,
            ))
            val detail = buildString {
                appendLine("构建配置已更新：${changes.joinToString("、")}")
                appendLine("appName=$appName")
                appendLine("version=$version")
                appendLine("packageName=$packageName")
                appendLine("iconPath=$iconPath")
                appendLine("splashPath=$splashPath")
                appendLine("buildMode=$buildMode")
                appendLine("提示：调用 ide_build_apk 打包即可让新配置生效（不传参数会读取这里的配置）。")
            }
            ToolOutcome(true, "已修改：${changes.joinToString("、")}", detail, projectRoot)
        } catch (e: Exception) {
            ToolOutcome(false, "修改配置失败：${e.message}", "set build config error: ${e.message}")
        }
    }

    /** 读取当前构建配置，供 ide_game_card 生成卡片数据（detail 里的 key=value 由 AgentLoop 解析）。 */
    private fun gameCardInfo(context: Context, projectRoot: String): ToolOutcome {
        val cfg = ApkAssets.load(projectRoot)
        val appName = cfg.appName.ifBlank { File(projectRoot).name }
        val version = cfg.version.ifBlank { "1.0" }
        val packageName = cfg.packageName.ifBlank { "com.renpy.game" }
        val icon = File(projectRoot, ".apk-assets/icon.png").let { if (it.exists()) it.absolutePath else cfg.iconPath }
        // 找已打包 APK（apk-out 目录下最新的一个）
        val apk = File(projectRoot, "apk-out").walkTopDown().filter { it.isFile && it.name.endsWith(".apk", true) }
            .maxByOrNull { it.lastModified() }
        val detail = buildString {
            appendLine("card_appName=$appName")
            appendLine("card_version=$version")
            appendLine("card_packageName=$packageName")
            appendLine("card_iconPath=$icon")
            apk?.let { appendLine("card_apkPath=${it.absolutePath}"); appendLine("card_sizeBytes=${it.length()}") }
        }
        return ToolOutcome(true, "游戏卡片信息已生成", detail)
    }

    /** 查询 debug 模式状态，供 AI 在写私有脚本前确认游戏是否具备该能力。 */
    private fun gameDebugInfo(context: Context, projectRoot: String): ToolOutcome {
        val cfg = ApkAssets.load(projectRoot)
        val debug = cfg.buildMode == "debug"
        val pkg = cfg.packageName.ifBlank { "com.renpy.game" }
        val authority = "$pkg.debuggame"
        val detail = buildString {
            appendLine("debugMode=$debug")
            appendLine("packageName=$pkg")
            appendLine("authority=$authority")
            appendLine("privateDir=/data/data/$pkg/files/game")
            if (debug) {
                appendLine("已开启 debug 构建：可用 ide_game_debug_write 直接写脚本到游戏私有 game 目录，游戏下次启动即生效，无需重打包。")
                appendLine("前提：设备上已安装用 debug 模式打包的同包名游戏；若未安装，先 ide_build_apk 打包并安装。")
            } else {
                appendLine("当前为 release 构建，游戏不含 DebugGameProvider。要启用免重打包热修：先 ide_set_build_config(build_mode=\"debug\")，再 ide_build_apk 打包安装一次。")
            }
        }
        return ToolOutcome(true, if (debug) "debug 模式已开启" else "当前 release 模式", detail)
    }

    /**
     * 通过 SAF 直接写脚本到已安装 debug 游戏的私有 game 目录，免重打包。
     * documentId 为相对 game 目录的路径，ROOT_ID="game"；逐段确保父目录存在后写入。
     */
    private suspend fun gameDebugWriteGuarded(gateway: ToolGateway?, context: Context, projectRoot: String, args: JSONObject): ToolOutcome {
        return runThroughGateway(gateway, projectRoot, ActionType.WRITE_FILE, null,
            "AI 请求热修已安装游戏私有目录脚本：${args.optString("path")}", 30_000L) {
            gameDebugWrite(context, projectRoot, args)
        }
    }

    private fun gameDebugWrite(context: Context, projectRoot: String, args: JSONObject): ToolOutcome {
        val cfg = ApkAssets.load(projectRoot)
        if (cfg.buildMode != "debug")
            return ToolOutcome(false, "当前非 debug 模式",
                "游戏不是 debug 构建，无法写私有目录。先 ide_set_build_config(build_mode=\"debug\") 并重新打包安装。")
        val pkg = cfg.packageName.ifBlank { "com.renpy.game" }
        val authority = "$pkg.debuggame"
        val rel = args.optString("path").trim().trimStart('/')
        if (rel.isBlank() || rel.split('/').any { it == ".." || it.isBlank() })
            return ToolOutcome(false, "路径不合法", "path 不能为空，也不能包含空段或 ..")
        val content = args.optString("content")
        val cr = context.contentResolver

        fun docExists(docId: String): Boolean = try {
            cr.query(DocumentsContract.buildDocumentUri(authority, docId),
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { it.count > 0 } ?: false
        } catch (e: Exception) { false }

        return try {
            val parts = rel.split('/')
            var parentDocId = "game" // Java provider 的 ROOT_ID
            // 逐段确保父目录存在
            for (seg in parts.dropLast(1)) {
                val childDocId = if (parentDocId == "game") seg else "$parentDocId/$seg"
                if (docExists(childDocId)) {
                    parentDocId = childDocId
                } else {
                    val created = DocumentsContract.createDocument(cr,
                        DocumentsContract.buildDocumentUri(authority, parentDocId),
                        DocumentsContract.Document.MIME_TYPE_DIR, seg)
                        ?: return ToolOutcome(false, "创建目录失败", "无法创建目录 $seg；请确认已安装 debug 游戏且 provider 可访问")
                    parentDocId = DocumentsContract.getDocumentId(created)
                }
            }
            val fileName = parts.last()
            val fileDocId = if (parentDocId == "game") fileName else "$parentDocId/$fileName"
            val target = if (docExists(fileDocId))
                DocumentsContract.buildDocumentUri(authority, fileDocId)
            else
                DocumentsContract.createDocument(cr,
                    DocumentsContract.buildDocumentUri(authority, parentDocId), "text/plain", fileName)
                    ?: return ToolOutcome(false, "创建文件失败", "无法创建文件 $fileName")
            cr.openOutputStream(target, "wt")?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
            } ?: return ToolOutcome(false, "打开文件失败",
                "openOutputStream 返回 null：游戏可能未安装 debug 版、包名不一致，或 provider 未授权。")
            ToolOutcome(true, "已写入 $rel",
                "已写入游戏私有目录：$rel（${content.length} 字符）。游戏下次启动会加载新脚本，无需重打包。", projectRoot)
        } catch (e: Exception) {
            ToolOutcome(false, "写入失败：${e.message}",
                "debug write error: ${e.message}。请确认已安装 debug 版游戏、包名一致、且已用 debug 模式打包。")
        }
    }

    // ── 节点式可视化内核（NeMoWister core, MIT）──

    private suspend fun visualInfo(context: Context): ToolOutcome {
        if (!NvCoreBridge.isReady(context))
            return ToolOutcome(false, "可视化内核不可用", "内置引擎或 SDK 标准库未安装，请在设置里安装 Ren'Py SDK 核心。")
        val res = NvCoreBridge.call(context, JSONObject().put("action", "version"))
        if (!res.ok)
            return ToolOutcome(false, "内核查询失败", res.error ?: "unknown error")
        val types = res.result?.optJSONArray("node_types")
        val typeList = buildString {
            if (types != null) for (i in 0 until types.length()) appendLine("  · ${types.optString(i)}")
        }
        return ToolOutcome(true, "可视化内核可用", buildString {
            appendLine(res.result?.optString("kernel") ?: "NeMoWister core")
            appendLine("可用节点类型：")
            append(typeList)
            appendLine("ide_visual_gen 用这些 type 值生成脚本；也支持中文别名（对白/旁白/背景/立绘/音乐/音效/标签/跳转/菜单/暂停/返回/注释）。")
        })
    }

    private suspend fun visualGen(context: Context, projectRoot: String, args: JSONObject): ToolOutcome {
        if (!NvCoreBridge.isReady(context))
            return ToolOutcome(false, "可视化内核不可用", "内置引擎或 SDK 标准库未安装。")
        // out_path 若给了，必须在白名单内，转成绝对路径传给内核
        val outRaw = args.optString("out_path")
        val payload = JSONObject().apply {
            put("action", "generate")
            put("title", args.optString("title"))
            put("label", args.optString("label").ifBlank { "start" })
            args.optJSONArray("characters")?.let { put("characters", it) }
            args.optJSONArray("scenes")?.let { put("scenes", it) }
        }
        var written = ""
        if (outRaw.isNotBlank()) {
            val f = resolve(context, projectRoot, outRaw)
                ?: return ToolOutcome(false, "输出路径不在允许范围", "out_path not allowed: $outRaw")
            payload.put("out_path", f.absolutePath)
            written = outRaw
        }
        val res = NvCoreBridge.call(context, payload)
        if (!res.ok)
            return ToolOutcome(false, "生成失败", res.error ?: "unknown error")
        val script = res.result?.optString("script") ?: ""
        val chars = res.result?.optInt("chars", script.length) ?: script.length
        val scenes = res.result?.optInt("scenes", 0) ?: 0
        val nodes = res.result?.optInt("nodes", 0) ?: 0
        val absWritten = res.result?.optString("written").orEmpty()
        val preview = if (script.length > 1500) script.take(1500) + "\n…（共 $chars 字符）" else script
        return ToolOutcome(
            true,
            if (absWritten.isNotBlank()) "已生成并写入 $written" else "已生成脚本（$chars 字符）",
            buildString {
                appendLine("节点式生成成功：${scenes} 个场景 / ${nodes} 个节点 / $chars 字符。")
                if (absWritten.isNotBlank()) appendLine("已写入文件：$absWritten")
                else appendLine("未指定 out_path，脚本未落盘。用 ide_write_file 保存或再加 out_path 重跑。")
                appendLine("生成脚本：")
                appendLine(preview)
            },
            absWritten.ifBlank { null },
        )
    }

    private suspend fun visualParse(context: Context, projectRoot: String, args: JSONObject): ToolOutcome {
        if (!NvCoreBridge.isReady(context))
            return ToolOutcome(false, "可视化内核不可用", "内置引擎或 SDK 标准库未安装。")
        val payload = JSONObject().apply { put("action", "parse") }
        val pathRaw = args.optString("path")
        if (pathRaw.isNotBlank()) {
            val f = resolve(context, projectRoot, pathRaw)
                ?: return ToolOutcome(false, "路径不在允许范围", "path not allowed: $pathRaw")
            if (!f.isFile) return ToolOutcome(false, "文件不存在", "file not found: $pathRaw")
            payload.put("path", f.absolutePath)
        } else if (args.has("text")) {
            payload.put("text", args.optString("text"))
        } else {
            return ToolOutcome(false, "缺少参数", "需要 path 或 text。")
        }
        val res = NvCoreBridge.call(context, payload)
        if (!res.ok)
            return ToolOutcome(false, "解析失败", res.error ?: "unknown error")
        val r = res.result ?: JSONObject()
        val scenes = r.optJSONArray("scenes")
        val sb = StringBuilder()
        sb.appendLine("解析完成：${r.optInt("total_nodes", 0)} 节点 / ${r.optInt("total_lines", 0)} 行，识别率 ${r.optDouble("recognized_pct", 0.0)}%")
        if (scenes != null) {
            for (i in 0 until minOf(scenes.length(), 12)) {
                val sc = scenes.optJSONObject(i) ?: continue
                val nodes = sc.optJSONArray("nodes")
                sb.appendLine("场景「${sc.optString("name")}」：${nodes?.length() ?: 0} 节点")
                if (nodes != null) for (j in 0 until minOf(nodes.length(), 8)) {
                    val n = nodes.optJSONObject(j) ?: continue
                    sb.appendLine("  · ${n.optString("node_type")} ${n.optString("text").take(30)}")
                }
            }
        }
        val detail = sb.toString()
        return ToolOutcome(true, "解析 ${r.optInt("total_nodes", 0)} 节点（识别率 ${r.optDouble("recognized_pct", 0.0)}%）",
            if (detail.length > 3000) detail.take(3000) + "\n…（已截断）" else detail)
    }

    /**
     * 真实游戏画面预览：用独立进程跑真正的 Ren'Py 引擎，把游戏画面渲染到可交互窗口。
     * 先在 :compiler 进程编译脚本（保证改动生效），再启动 :game 进程的 SDLActivity。
     */
    private suspend fun previewGame(context: Context, projectRoot: String, args: JSONObject): ToolOutcome {
        // 引擎 so 只有 arm64（快速失败，避免无谓编译）
        val abi = android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: ""
        if (!abi.contains("arm64"))
            return ToolOutcome(false, "预览不可用：仅支持 arm64 设备",
                "librenpython.so 只有 arm64-v8a，当前设备主 ABI=$abi。")

        val skip = args.optInt("skip_compile", 0) == 1
        val debug = args.optInt("debug", 1) == 1

        val r = com.renpy.mobile.engine.PreviewLauncher.launch(
            context = context,
            projectPath = projectRoot,
            debugEnabled = debug,
            skipCompile = skip,
        )
        return ToolOutcome(r.ok, r.message, r.detail)
    }

}
