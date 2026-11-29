package com.renpy.mobile.model

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.ui.graphics.vector.ImageVector
import com.renpy.mobile.i18n.t

/**
 * 新建项目模板。UI（向导卡片）与文件生成共用同一份定义，杜绝两处维护失配。
 *
 * 注意：[files] 中的字符串是**直接写进 .rpy 文件的字面内容**，必须是纯 Ren'Py 语法。
 * 严禁在其中出现 Kotlin 的 t("...") 翻译调用——引擎里没有 t() 函数，会导致 NameError。
 */
data class ProjectTemplate(
    val id: String,
    val name: String,
    val desc: String,
    val icon: ImageVector,
    val tags: List<String> = emptyList(),
    val requiresLive2d: Boolean = false,
    val files: Map<String, String>,
    /** 需要从 App assets 复制进项目的二进制资源：assets 相对路径 -> 项目内相对路径。 */
    val assetCopies: Map<String, String> = emptyMap(),
)

object ProjectTemplates {

    const val BLANK = "blank"
    const val VISUAL_NOVEL = "vn"
    const val SAMPLE = "sample"
    const val LIVE2D = "live2d"

    /** 空白项目：只含最小可运行脚本，从零开始。 */
    private val BLANK_SCRIPT = """
        # 新的 Ren'Py 项目
        # 从 label start 开始编写你的故事

        label start:
            "你好，世界！"
            return
    """.trimIndent()

    /**
     * 中文字体初始化：直接把所有文字样式的 font 指向内置思源黑体。
     * 精简模板没有 gui.rpy，光写 define gui.text_font 不会作用到实际文字样式，
     * 因此必须用 style.xxx.font 直接赋值，才能彻底避免中文乱码/方框。
     * 注意：此属性必须声明在 OPTIONS 之前（object 按声明顺序初始化）。
     */
    private val FONT_INIT = """
        init python:
            _cn_font = "fonts/NotoSansSC.ttf"
            for _n in ("default", "text", "say_text", "say_dialogue", "say_name",
                       "say_label", "menu_text", "button_text", "prompt_text",
                       "input_text", "label_text", "vtext"):
                try:
                    getattr(style, _n).font = _cn_font
                except Exception:
                    pass
    """.trimIndent()

    /** 所有模板都复制中文字体文件。 */
    private val FONT_COPY = mapOf("fonts/NotoSansSC.ttf" to "game/fonts/NotoSansSC.ttf")

    private val OPTIONS = """
        # 项目配置（精简）
        define config.name = "我的 Ren'Py 游戏"
        define config.screen_width = 1280
        define config.screen_height = 720
    """.trimIndent() + "\n" + FONT_INIT

    /** 视觉小说：纯文本演示，不引用缺失图片资源，开箱即可运行。 */
    private val VISUAL_NOVEL_SCRIPT = """
        # 视觉小说模板
        # 纯对话演示，不需要外部图片资源

        define a = Character("Alice", color="#c8ffc8")
        define m = Character("我")

        label start:
            "今天又是普通的一天……"

            a "嗨！你也在这里吗？"

            menu:
                "打招呼":
                    m "你好，Alice。"
                    a "很高兴认识你！"
                "沉默不语":
                    m "……"

            "故事从这里开始，尽情创作吧。"
            return
    """.trimIndent()

    private val CHARACTERS = """
        # 角色定义
        define a = Character("Alice", color="#c8ffc8")
        define b = Character("Bob", color="#ffc8c8")
        define m = Character("我")
    """.trimIndent()

    /** 示例项目：对话 + 选项 + 跳转 + 变量，完整的纯文本演示。 */
    private val SAMPLE_SCRIPT = """
        # 示例项目 —— Ren'PyndIDE
        # 展示基础对话、角色、选项、变量与跳转

        define a = Character("Alice", color="#c8ffc8")
        define m = Character("我")

        label start:
            "第一章：初遇"

            a "嗨！你也在这上课吗？"

            menu:
                "打招呼":
                    m "你好，Alice。"
                    a "很高兴认识你！"
                    ${'$'} affection = 10
                "沉默不语":
                    m "……"
                    a "你好像有点紧张。"
                    ${'$'} affection = 0

            if affection >= 10:
                a "我觉得我们会成为好朋友。"
            else:
                a "那下次见啦。"

            jump chapter2

        label chapter2:
            "公园里的风轻轻吹过。"
            return
    """.trimIndent()

    private val SAMPLE_README = """
        # 我的 Ren'Py 项目

        用 Ren'PyndIDE 创建。

        - game/script.rpy —— 主脚本，从 label start 开始
        - game/characters.rpy —— 角色定义
        - game/options.rpy —— 项目配置
    """.trimIndent()

    /** Live2D 示例：容错包装 + 互动（动作/表情切换、视线跟随、点击反应），含中文字体。 */
    private val LIVE2D_OPTIONS = """
        # Live2D 需要 GL2 渲染器
        define config.gl2 = True
        define config.name = "Live2D 互动示例 —— 缘"
        # 说明：精简模板没有 gui.rpy，不能用 gui.text_size（gui 未定义会 NameError 崩溃）。
        # 字号改为下面 FONT_INIT 里直接设置 style 的方式。
    """.trimIndent() + "\n" + FONT_INIT

    private val LIVE2D_RPY = """
        # ============================================================
        # Live2D 立绘定义 + 互动逻辑
        # 未安装 Live2D 时降级为占位立绘，保证脚本始终可运行
        # ============================================================

        init python:
            # 容错包装：平台不支持 Live2D 时用占位图
            def YuanLive2D(*args, **kwargs):
                if renpy.has_live2d():
                    return Live2D(*args, **kwargs)
                return Placeholder(text="缘（需 Live2D）")

            # 当前表情：由菜单里 ${'$'} yuan_state["expr"] = "..." 切换。
            # 用模型真实存在的标准参数合成，视觉差异明显，且不依赖 exp3 资源。
            yuan_state = {"expr": "neutral"}

            # 持续动画：表情 + 头摆 + 呼吸 + 眨眼 + 视线跟随。
            # update_function 每帧调用，所有参数每帧重设，切换表情立即生效。
            def yuan_update(l2d, st):
                import math
                import renpy
                try:
                    expr = yuan_state.get("expr", "neutral")

                    # 1) 头部 / 身体摆动
                    head_x = math.sin(st * 0.9) * 12.0
                    head_y = math.sin(st * 0.6 + 1.0) * 5.0
                    head_z = math.sin(st * 0.7 + 2.0) * 4.0
                    l2d.blend_parameter("ParamAngleX", "Overwrite", head_x, 1.0)
                    l2d.blend_parameter("ParamAngleY", "Overwrite", head_y, 1.0)
                    l2d.blend_parameter("ParamAngleZ", "Overwrite", head_z, 1.0)
                    l2d.blend_parameter("ParamBodyAngleX", "Add", head_x * 0.3, 1.0)

                    # 2) 呼吸
                    breath = (math.sin(st * 1.5) + 1.0) * 0.5
                    l2d.blend_parameter("ParamBreath", "Add", breath * 0.5, 1.0)

                    # 3) 表情合成（用 moc3 里确实存在的标准面部参数）
                    #    mouth_form: -1 撇嘴 .. +1 微笑；mouth_open: 张嘴
                    #    eye_squint: 眯眼；eye_base: 眼睛基础开合；cheek: 鼓腮
                    mouth_form = 0.0
                    mouth_open = 0.0
                    eye_squint = 0.0
                    eye_base = 1.0
                    cheek = 0.0
                    if expr == "smile":
                        mouth_form = 1.0
                        eye_squint = 0.5
                    elif expr == "laugh":
                        mouth_form = 1.0
                        mouth_open = 0.85
                        eye_squint = 0.95
                    elif expr == "angry":
                        mouth_form = -1.0
                        eye_squint = 0.8
                    elif expr == "surprise":
                        mouth_open = 1.0
                        mouth_form = -0.3
                    elif expr == "shy":
                        mouth_form = -0.5
                        eye_squint = 0.9
                        cheek = 0.6
                    elif expr == "sad":
                        mouth_form = -0.9
                        eye_squint = 0.3
                        eye_base = 0.6
                    elif expr == "puff":
                        cheek = 1.0
                        mouth_form = -0.3
                    elif expr == "wink":
                        mouth_form = 0.8
                    l2d.blend_parameter("ParamMouthForm", "Overwrite", mouth_form, 1.0)
                    l2d.blend_parameter("ParamMouthOpenY", "Overwrite", mouth_open, 1.0)
                    l2d.blend_parameter("ParamEyeSquint", "Overwrite", eye_squint, 1.0)
                    l2d.blend_parameter("ParamcheekPuff", "Overwrite", cheek, 1.0)

                    # 4) 眨眼（叠在表情的眼睛基础值之上）；wink 时右眼保持闭合
                    blink_phase = st % 3.0
                    eye = eye_base
                    if blink_phase < 0.15:
                        eye = eye_base * (1.0 - blink_phase / 0.15)
                    l2d.blend_parameter("ParamEyeLOpen", "Overwrite", eye, 1.0)
                    ropen = 0.0 if expr == "wink" else eye
                    l2d.blend_parameter("ParamEyeROpen", "Overwrite", ropen, 1.0)

                    # 5) 视线跟随触点
                    mx = renpy.get_mouse_pos()[0] / float(config.screen_width) * 2 - 1
                    my = renpy.get_mouse_pos()[1] / float(config.screen_height) * 2 - 1
                    l2d.blend_parameter("ParamEyeBallX", "Add", max(-1.0, min(1.0, mx)), 1.0)
                    l2d.blend_parameter("ParamEyeBallY", "Add", max(-1.0, min(1.0, my)), 1.0)
                except Exception:
                    pass
                return 0.0

        # 缘的立绘。表情不走 attribute（模型的 exp3 只是 VTube 开关、视觉差异极弱），
        # 改为在 yuan_update 里用标准面部参数实时合成，由 yuan_state["expr"] 控制。
        image yuan = YuanLive2D(
            "Resources/yuan/model.model3.json",
            base=0.6,
            update_function=yuan_update,
            default_fade=0.3,
        )
    """.trimIndent()

    private val LIVE2D_SCRIPT = """
        # Live2D 互动示例 —— 缘
        # 模型内置于 game/Resources/yuan/，导入 Cubism Core 即可看到动态立绘

        define h = Character("缘", color="#ff9ec4")
        define n = Character("我")

        label start:
            # 清空背景（Ren'Py 默认黑色），不依赖外部图片
            scene
            show yuan at center
            with fade

            h "你好呀！我是缘～"
            n "（她好像真的在看我。）"
            "点下面的按钮试试互动。缘的脸会跟着你的手指/鼠标转动哦。"

        label yuan_menu:
            menu:
                "打个招呼":
                    ${'$'} yuan_state["expr"] = "neutral"
                    h "嗨嗨～很高兴见到你！"
                    h "留意看，我在呼吸、眨眼，眼睛还会跟着你动哦。"
                "微笑":
                    ${'$'} yuan_state["expr"] = "smile"
                    h "嘿嘿，笑一个～"
                "开怀大笑":
                    ${'$'} yuan_state["expr"] = "laugh"
                    h "哈哈，今天真开心！"
                "惊讶":
                    ${'$'} yuan_state["expr"] = "surprise"
                    h "诶？！你吓我一跳～"
                "生气":
                    ${'$'} yuan_state["expr"] = "angry"
                    h "哼，人家生气啦。"
                "害羞":
                    ${'$'} yuan_state["expr"] = "shy"
                    h "别、别这么看着我……"
                "委屈":
                    ${'$'} yuan_state["expr"] = "sad"
                    h "呜……你欺负人。"
                "鼓腮":
                    ${'$'} yuan_state["expr"] = "puff"
                    h "呼——憋不住了。"
                "单眼眨眼":
                    ${'$'} yuan_state["expr"] = "wink"
                    h "眨眼卖个萌，怎么样？"
                "恢复默认":
                    ${'$'} yuan_state["expr"] = "neutral"
                    h "这样自然多了吧。"
                "结束互动":
                    jump yuan_end

            jump yuan_menu

        label yuan_end:
            h "下次再来找我玩呀！"
            hide yuan with fade
            "—— 示例结束 ——"
            return
    """.trimIndent()

    private val LIVE2D_README = """
        # Live2D 互动示例 —— 缘

        用 Ren'PyndIDE 创建的 Live2D 互动示例项目。

        ## 运行前置
        1. 在 Ren'PyndIDE 的「SDK 管理器」中导入 Live2D Cubism Core。
        2. 模型已内置在 game/Resources/yuan/，无需额外下载。
        3. 打包 APK 时会自动注入 Cubism Core 原生库。

        ## 互动玩法
        - 菜单提供 8 种表情：微笑 / 大笑 / 惊讶 / 生气 / 害羞 / 委屈 / 鼓腮 / 单眼眨眼。
        - 表情由脚本用模型真实存在的标准面部参数实时合成（不依赖 exp3 文件），切换即时生效、差异明显。
        - 角色会持续呼吸、定时眨眼，头部轻微摆动，视线跟随触点/鼠标。
        - 未安装 Live2D 时降级为占位立绘，脚本仍可运行。

        ## 中文字体
        内置 Noto Sans SC（思源黑体简体子集），遵循 SIL Open Font License 1.1，可自由商用与嵌入。
        字体文件：game/fonts/NotoSansSC.ttf，已在 options.rpy 中配置为默认字体。

        ## 模型署名
        模型「缘」为免费可商用模型，使用时请保留以下来源署名：
        哔哩哔哩：可儿！（UID：481169）

        ## 文件说明
        - game/live2d.rpy —— Live2D 立绘定义、互动与视线跟随（含容错降级）
        - game/script.rpy —— 主脚本与互动菜单
        - game/options.rpy —— GL2、中文字体与显示配置
        - game/Resources/yuan/ —— 模型资源（moc3 / 纹理 / 动作 / 表情 / 物理）
        - game/fonts/NotoSansSC.ttf —— 中文字体
    """.trimIndent()

    val ALL = listOf(
        ProjectTemplate(
            id = BLANK,
            name = t("空白项目"),
            desc = t("从零开始的纯净工程"),
            icon = Icons.Filled.Description,
            tags = listOf(t("入门")),
            files = mapOf(
                "game/script.rpy" to BLANK_SCRIPT,
                "game/options.rpy" to OPTIONS,
            ),
            assetCopies = FONT_COPY,
        ),
        ProjectTemplate(
            id = VISUAL_NOVEL,
            name = t("视觉小说"),
            desc = t("含对话与选项的模板"),
            icon = Icons.Filled.ViewAgenda,
            tags = listOf(t("对话"), t("选项")),
            files = mapOf(
                "game/script.rpy" to VISUAL_NOVEL_SCRIPT,
                "game/characters.rpy" to CHARACTERS,
                "game/options.rpy" to OPTIONS,
            ),
            assetCopies = FONT_COPY,
        ),
        ProjectTemplate(
            id = SAMPLE,
            name = t("示例项目"),
            desc = t("完整演示工程"),
            icon = Icons.Filled.Extension,
            tags = listOf(t("完整")),
            files = mapOf(
                "game/script.rpy" to SAMPLE_SCRIPT,
                "game/characters.rpy" to CHARACTERS,
                "game/options.rpy" to OPTIONS,
                "README.md" to SAMPLE_README,
            ),
            assetCopies = FONT_COPY,
        ),
        ProjectTemplate(
            id = LIVE2D,
            name = t("Live2D 示例"),
            desc = t("会动的角色「缘」"),
            icon = Icons.Filled.Extension,
            tags = listOf(t("Live2D"), t("需 Cubism Core")),
            requiresLive2d = true,
            files = mapOf(
                "game/options.rpy" to LIVE2D_OPTIONS,
                "game/live2d.rpy" to LIVE2D_RPY,
                "game/script.rpy" to LIVE2D_SCRIPT,
                "README.md" to LIVE2D_README,
            ),
            assetCopies = mapOf(
                "live2d/yuan" to "game/Resources/yuan",
                "fonts/NotoSansSC.ttf" to "game/fonts/NotoSansSC.ttf",
            ),
        ),
    )

    fun byId(id: String): ProjectTemplate = ALL.find { it.id == id } ?: ALL.first()

    /** 按显示名（ProjectInfo.template 存的是 displayName）反查模板对象。 */
    fun byDisplayName(name: String): ProjectTemplate =
        ALL.find { it.name == name || it.id == name } ?: ALL.first()

    /** 兼容旧元数据：旧值可能是中文模板名，反查不到时用第一个模板名原样展示。 */
    fun displayName(stored: String): String =
        ALL.find { it.id == stored || it.name == stored }?.name ?: stored
}
