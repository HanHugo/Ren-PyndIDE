package com.renpy.mobile.model

/**
 * Ren'PyndIDE 开发者文档（离线内置）。
 * 面向在此 IDE 上做二次开发的用户：插件、AI 工具脚本、翻译包、打包发布、
 * 实时预览原理与项目架构。复用 [ManualCategory]/[ManualEntry] 数据结构，
 * 由 ManualScreen 的开发文档模式渲染。内容为速查，细节以源码与官方 Ren'Py 文档为准。
 */
object DevDocData {

    val categories: List<ManualCategory> = listOf(
        ManualCategory(
            id = "plugin",
            title = "插件开发",
            description = "插件是放在应用私有目录下的文件夹，用 manifest.json 描述。全程本地，无需服务器。",
            entries = listOf(
                ManualEntry(
                    "插件目录与导入", "插件根目录在 filesDir/plugins",
                    "filesDir/plugins/<插件id>/manifest.json",
                    "每个插件是一个独立文件夹，至少含 manifest.json。从「插件」页点右上角 + 选择 .zip 导入，解压到 filesDir/plugins/。导入带路径穿越防护（拒绝 ../ 与绝对路径）。启用/禁用只改 manifest.json 的 enabled 字段，即时生效。",
                    "插件页 → 右上角 + → 选择插件 zip\n导入后列表出现该插件 → 打开开关启用\n删除插件会从磁盘移除整个文件夹",
                ),
                ManualEntry(
                    "manifest.json", "插件元数据格式",
                    "{ id, name, type, version, author, description, enabled, tool? }",
                    "id 唯一标识（也是文件夹名）；type 决定插件类型：ai_tool / snippet / prompt / theme；enabled 控制是否启用。ai_tool 类型还必须提供 tool 对象描述工具名、描述与 inputSchema。",
                    "{\n  \"id\": \"hello_tool\",\n  \"name\": \"示例：项目统计\",\n  \"type\": \"ai_tool\",\n  \"version\": \"1.0\",\n  \"author\": \"Ren'PyndIDE\",\n  \"description\": \"统计 .rpy 文件数与行数\",\n  \"enabled\": true,\n  \"tool\": {\n    \"name\": \"plugin_project_stats\",\n    \"description\": \"统计当前项目脚本文件数和总行数\",\n    \"inputSchema\": { \"type\": \"object\", \"properties\": {} }\n  }\n}",
                ),
                ManualEntry(
                    "四类插件", "ai_tool / snippet / prompt / theme",
                    "type = ai_tool | snippet | prompt | theme",
                    "ai_tool：AI 工具脚本，启用后自动注册进助手工具表；snippet：代码片段，一键复制；prompt：提示词模板，一键复制；theme：主题（预留）。snippet 类型把内容放在 snippet.txt，prompt 类型放在 prompt.txt。",
                    "ai_tool  → manifest.json + tool.py\nsnippet  → manifest.json + snippet.txt\nprompt   → manifest.json + prompt.txt\ntheme    → manifest.json（预留）",
                ),
                ManualEntry(
                    "插件页操作", "启用、查看、复制、删除",
                    "插件管理界面",
                    "列表卡片可展开查看详情；右上角开关切换 enabled；snippet / prompt 类型有复制按钮，点击把内容复制到剪贴板；删除会二次确认后移除文件夹。同名工具由插件覆盖内置工具，便于替换默认行为。",
                    "卡片右上角开关：启用 / 禁用\n展开 → 查看详情 / 复制内容\n右上角 +：导入 zip",
                ),
            ),
        ),
        ManualCategory(
            id = "aitool",
            title = "AI 工具脚本",
            description = "AI 工具在内置 CPython 进程里执行，与内置 80+ 工具同机制。用 tool.py 实现。",
            entries = listOf(
                ManualEntry(
                    "tool.py 接口", "工具入口函数 run",
                    "def run(arguments, context) -> dict",
                    "tool.py 必须定义 run(arguments, context)。arguments 是 LLM 传入的参数字典（对应 inputSchema）；context 提供运行环境。返回 dict，会被序列化为 JSON 交给模型。抛异常时该工具调用失败，但不影响其他工具。",
                    "def run(arguments, context):\n    import os\n    root = context.get(\"project_root\", \"\")\n    game = os.path.join(root, \"game\")\n    files = sum(1 for d, _, ns in os.walk(game)\n                for n in ns if n.endswith(\".rpy\"))\n    return {\"ok\": True, \"files\": files}",
                ),
                ManualEntry(
                    "context 字段", "运行时传入的上下文",
                    "context = { project_root, sdk_root, ... }",
                    "project_root 是当前项目根目录；sdk_root 是 SDK 组件目录。工具靠这两个字段定位文件，不要写死绝对路径。插件工具在 app_process 启动的独立 Python 进程里执行，工作目录由引擎注入。",
                    "root = context[\"project_root\"]\nsdk = context.get(\"sdk_root\")\nif not root:\n    return {\"ok\": False, \"error\": \"no project\"}",
                ),
                ManualEntry(
                    "工具参数 inputSchema", "JSON Schema 描述参数",
                    "inputSchema: { type: object, properties: {...} }",
                    "tool.inputSchema 用标准 JSON Schema 描述工具参数，LLM 据此生成调用。无参数工具用空 properties。参数名要清晰，必要时写 description，能显著提高模型调用准确率。",
                    "\"inputSchema\": {\n  \"type\": \"object\",\n  \"properties\": {\n    \"filename\": {\n      \"type\": \"string\",\n      \"description\": \"要读取的 .rpy 文件名\"\n    }\n  },\n  \"required\": [\"filename\"]\n}",
                ),
                ManualEntry(
                    "工具发现流程", "插件工具如何被加载",
                    "扫描 plugins 目录 → 读 manifest → 注册到 registry",
                    "启动工具进程时扫描插件目录，对 enabled 且 type=ai_tool 且 tool.name 非空的插件，读取 inputSchema 注册到工具注册表；调用时按工具名找到插件目录，动态加载 tool.py 执行。禁用或删除后下次启动即不再注册。",
                    "1. 扫描 filesDir/plugins/*/manifest.json\n2. 过滤 enabled && type == ai_tool\n3. 注册 tool.name 到 registry\n4. 调用时 import tool.py → run(arguments, context)",
                ),
                ManualEntry(
                    "工具组", "按需加载的工具分类",
                    "read / edit / scenario / preview / build / advanced",
                    "内置工具按组按需加载，减少上下文占用。组名：read（查询）、edit（编辑）、scenario（剧情）、preview（预览）、build（打包）、advanced（高级）。加载后即可在后续轮次调用组内工具。",
                    "加载工具组的 load_tool_group 工具\n→ 传入组名如 \"read\"\n→ 该组工具加入可用清单",
                ),
            ),
        ),
        ManualCategory(
            id = "translation",
            title = "翻译包开发",
            description = "内置四种语言，也支持导入自定义 JSON 翻译包。key 对应源码 t() 调用的字符串。",
            entries = listOf(
                ManualEntry(
                    "翻译包格式", "JSON entries 结构",
                    "{ \"entries\": { \"中文原文\": \"译文\" } }",
                    "翻译包是 JSON，根对象含 entries，其键是源码里 t(\"...\") 的中文原文，值是译文。覆盖率 = 已翻译 key 数 / 源码 t() key 总数。可从「界面语言 → 自定义翻译包」导入、导出、设为语言。",
                    "{\n  \"entries\": {\n    \"编译\": \"Compile\",\n    \"打包完成\": \"Build finished\",\n    \"项目概览\": \"Project overview\"\n  }\n}",
                ),
                ManualEntry(
                    "占位符保留", "格式化字符串不要翻坏",
                    "{0} / %.0f秒 / %s",
                    "含占位符的文案，译文必须保留占位符原样（数量与类型一致），否则运行时格式化会抛异常。技术标识如 label start、librenpython.so、.rpy 也保持原样。",
                    "\"已用 {0} 秒\" → \"Elapsed {0} s\"\n\"编译耗时 %.0f秒\" → \"Compile time %.0f s\"",
                ),
                ManualEntry(
                    "内置语言", "简中 / 繁中 / 英文 / 日语 / 俄语",
                    "zh-CN / zh-TW / en / ja / ru",
                    "应用内置简体中文（源语言）、繁體中文、English、日本語、Русский，四份译文均已 100% 覆盖源码 key。AUTO 模式跟随系统语言：中文系统按地区选简中/繁中，其他系统优先英文。",
                    "界面语言 → 选择语言\n→ AUTO（跟随系统）或指定语言\n→ 切换即时生效，无需重启",
                ),
                ManualEntry(
                    "自定义包管理", "独立界面导入导出",
                    "翻译包管理页",
                    "「界面语言 → 自定义翻译包」进入：列出内置与自定义包及覆盖率；导入本地 JSON；导出当前包；设为界面语言；查看条目；删除自定义包。用户包放在应用私有目录，随应用卸载清除。",
                    "设置 → 界面语言 → 自定义翻译包\n→ 导入 JSON → 设为语言 → 立即生效",
                ),
            ),
        ),
        ManualCategory(
            id = "build",
            title = "打包与发布",
            description = "编译脚本、用 RAPT 打包 APK、SDK 组件管理与签名。",
            entries = listOf(
                ManualEntry(
                    "SDK 组件", "按需拉取，独立存放",
                    "SDK 管理器",
                    "从 Ren'Py 官方站拉取编译所需 SDK 组件，独立存放于应用私有目录，不占用系统全局环境，也不撑大安装包体。首次打包前先在「SDK 管理器」下载缺失组件。",
                    "欢迎页 → SDK 管理器 → 下载组件\n→ 打包时自动使用私有目录组件",
                ),
                ManualEntry(
                    "编译脚本", "rpy → rpyc",
                    "编译 → 生成 .rpyc",
                    "打包前先把 game/ 下的 .rpy 编译为 .rpyc 加速加载。若日志提示「编译结束但未生成 rpyc」，通常是脚本无改动或编译失败，需查看日志定位语法错误。",
                    "编译完成 → game/*.rpyc 更新\n失败 → 看日志里的 Ren'Py 报错行号",
                ),
                ManualEntry(
                    "RAPT 打包", "生成可安装 APK",
                    "打包 → RAPT → APK",
                    "RAPT 是 Ren'Py 的 Android 打包工具链。配置好 SDK、包名、版本、图标后，IDE 调用本地 Gradle 构建，产物为可签名 APK。targetSdk=28，要求 Android 7.0+ arm64 设备。",
                    "打包页 → 填写包名/版本 → 选择 SDK\n→ 开始打包 → 产物 app-debug.apk",
                ),
                ManualEntry(
                    "签名", "debug 与 release",
                    "debug keystore / release keystore",
                    "debug 包用标准 debug keystore 自动签名，可直接安装；release 包需用自己的 keystore。打包页可管理 keystore 别名与密码。丢失 release keystore 将无法为同一包名更新应用，请妥善备份。",
                    "debug：自动签名，测试用\nrelease：自备 keystore，发布用",
                ),
            ),
        ),
        ManualCategory(
            id = "live2d",
            title = "Live2D 开发",
            description = "导入 Cubism Core 原生库，在游戏中使用 Live2D 立绘。引擎软件层已内置，只需补原生库。",
            entries = listOf(
                ManualEntry(
                    "原理与限制", "引擎已内置，只差原生库",
                    "renpy.gl2.live2dmodel / libLive2DCubismCore.so",
                    "Ren'Py 8.6.1 引擎已内置 Live2D 的 Python/Cython 层，但原生 Cubism Core 库需用户自行导入。引擎运行时通过 ctypes 加载 libLive2DCubismCore.so，缺失时 renpy.has_live2d() 返回 False。Cubism SDK 受授权约束，应用不内置分发。x86_64 平台不受支持，打包仅注入 arm64-v8a 与 armeabi-v7a。",
                    "引擎层：已内置（Python/Cython）\n原生层：需导入 Cubism Core\n支持 ABI：arm64-v8a / armeabi-v7a",
                ),
                ManualEntry(
                    "导入 SDK", "三种方式，任选其一",
                    "CubismSdkForNative-5-r.1.zip",
                    "先获取 SDK：SDK 管理器的 Live2D 卡片和设置页都提供「打开官网」按钮，跳转到 Live2D 官方下载页（需自行同意授权，应用不内置分发）。导入有三种方式：① SDK 管理器「可选组件」点导入、选 zip；② 设置页「环境与组件 → Live2D」点导入；③ 直接在文件管理器里把 SDK 压缩包「分享」到 Ren'PyndIDE，会自动导入安装。IDE 递归查找各 ABI 的 libLive2DCubismCore.so，保存到 filesDir/live2d/<abi>/。",
                    "官网下载 → SDK 管理器/设置页导入，或文件管理器「分享」到 Ren'PyndIDE\n替换 SDK 可更新；卸载会移除已导入的库",
                ),
                ManualEntry(
                    "开启 GL2", "必须启用 GL2 渲染器",
                    "define config.gl2 = True",
                    "Live2D 依赖 GL2 渲染器，必须在 options.rpy 中开启 config.gl2。IDE 不会强制改写用户脚本，请手动添加。导入 Core 库后重新打包，新 APK 会自动包含该库。",
                    "# 在 game/options.rpy 中加入：\ndefine config.gl2 = True",
                ),
                ManualEntry(
                    "脚本用法", "Live2D 图像与容错",
                    "Live2D() / renpy.has_live2d()",
                    "用 Live2D() 声明模型，参数是 model3.json 路径；支持动作（motion）、表情（expression）、焦点（focus）等属性。为兼容未导入 Core 的设备，先用 renpy.has_live2d() 判断，避免直接报错。缩放用 zoom，锚点用 anchor。",
                    "init python:\n    if renpy.has_live2d():\n        image mayu = Live2D(\"Mayu/model3.json\")\n\nlabel start:\n    show mayu\n    \"你好，这是 Live2D 立绘。\"\n    return",
                ),
                ManualEntry(
                    "打包注意", "缓存与页对齐",
                    "缓存指纹 / 16KB 页对齐",
                    "导入、替换或卸载 Cubism SDK 后，缓存指纹变化会触发重新打包，避免复用不含 Core 的旧 APK。Google Play 自 2025-11 起要求 16KB 页对齐，若使用的 Cubism Core 库版本过旧可能不达标，请选用官方 -5-r.1 或更新版本。",
                    "换 SDK 后重新打包 → 自动失效缓存\n64 位设备需库满足 16KB 页对齐",
                ),
            ),
        ),
        ManualCategory(
            id = "preview",
            title = "实时预览",
            description = "保存脚本后自动重载游戏画面。基于官方 reload 接口，不改引擎、不用共享 UID。",
            entries = listOf(
                ManualEntry(
                    "核心原理", "ANDROID_PUBLIC + reload_script",
                    "renpy.reload_script()",
                    "Ren'Py 引擎在有 ANDROID_PUBLIC 环境变量时，会把该目录的 game 子目录加入脚本搜索路径。把项目目录通过 ANDROID_PUBLIC 传给预览进程，游戏即可读到 IDE 正在编辑的脚本；触发重载调用官方 renpy.reload_script()。",
                    "if renpy.android and \"ANDROID_PUBLIC\" in os.environ:\n    searchpath.insert(0, os.environ[\"ANDROID_PUBLIC\"] + \"/game\")",
                ),
                ManualEntry(
                    "触发机制", "watchdog 轮询 trigger",
                    "trigger 文件 + 轮询",
                    "游戏内注入一段 init -999 python  watchdog，轮询一个 trigger 文件；IDE 保存脚本后原子写 trigger，watchdog 检测到变化就调用 reload。after_restart_callbacks 保证 reload 后 watchdog 复活。",
                    "1. IDE 增量编译并原子写 trigger\n2. 游戏内 watchdog 检测到变化\n3. renpy.reload_script()\n4. after_restart 重新装 watchdog",
                ),
                ManualEntry(
                    "为何不用共享 UID", "sharedUserId 已废弃",
                    "sharedUserId / 魔改引擎",
                    "sharedUserId 在 Android 13+ 失效且有签名死锁问题；魔改引擎需维护 fork，成本高。本方案不修改引擎、不做共享 UID，只用官方 reload 与搜索路径机制，稳定性更好。",
                    "避免：sharedUserId、魔改 librenpython.so\n采用：ANDROID_PUBLIC + reload_script",
                ),
                ManualEntry(
                    "局限", "全量重载会重置状态",
                    "reload_script 的边界",
                    "reload 是全量的，会重置当前游戏状态回到初始化后；且轮询有一定延迟。Ren'Py 的 .rpy 在 init 阶段一次性编译，运行期不反复读源文件，因此无法只重载改动的标签。如需保留状态或更低延迟，属于进阶探索方向。",
                    "保存 → 短暂延迟 → 画面重载 → 状态重置\n适合看布局/文本改动，不适合保留进度调试",
                ),
            ),
        ),
        ManualCategory(
            id = "architecture",
            title = "项目架构",
            description = "Kotlin + Jetpack Compose + Material 3 Expressive，native 桥接 CPython 引擎。",
            entries = listOf(
                ManualEntry(
                    "技术栈", "UI 与语言",
                    "Kotlin / Compose / Material 3 Expressive",
                    "界面用 Jetpack Compose + Material 3 Expressive（AnimatedContent、Scaffold、LargeTopAppBar、Snackbar）；主语言 Kotlin。主题、字号、配色、布局均可在设置页切换且即时生效。",
                    "ui/       界面组件\ni18n/     多语言（Strings.t / AppLanguage）\nplugin/   插件管理\nengine/   native 桥接与工具\nai/       AI 配置与 providers",
                ),
                ManualEntry(
                    "native 桥接", "librenpython.so",
                    "nativeRunScript()",
                    "引擎核心是 librenpython.so（内置 CPython + Ren'Py）。IDE 通过 JNI 调用 nativeRunScript() 执行脚本；编辑器、编译、打包均围绕它展开。AI 工具则由 app_process 起独立进程，经文件桥接 request.txt / result.json 通信。",
                    "JNI → librenpython.so → nativeRunScript()\nAI 工具 → app_process 独立进程 → 文件桥接",
                ),
                ManualEntry(
                    "AI 工具链", "renpy-mcp 本地运行",
                    "assets/aimcp/tools_schema.json",
                    "renpy-mcp 移植进内置 CPython，工具清单从 APK 内 assets/aimcp/tools_schema.json 读取，工具定义按组注册（registry）。工具执行走本地文件桥接，不联网。唯一的联网项是大模型服务商的 baseUrl。",
                    "aimcp_entry.py → registry → 80+ tools\ntools_schema.json → 传给 LLM 的 function calling",
                ),
                ManualEntry(
                    "导航结构", "Stage 状态机",
                    "MainActivity → Stage",
                    "MainActivity 用 Stage 枚举管理页面（WELCOME / EDITOR / SETTINGS / AI_PROVIDERS / PLUGINS / MANUAL / DEV_DOCS 等），navigate() 与 goBack() 维护返回栈。设置页与欢迎页是各功能页的入口。",
                    "navigate(Stage.DEV_DOCS)\ngoBack() → 回上一页",
                ),
                ManualEntry(
                    "离线手册", "语法速查",
                    "ManualData / DevDocData",
                    "应用内置两份离线文档：Ren'Py 语法手册（脚本语句、文本标签、字符串插值、基础语法）与本开发文档。都由 ManualScreen 渲染，支持搜索、分类折叠、代码高亮，随包内置、离线可用。",
                    "欢迎页书本图标 → Ren'Py 语法手册\n工具栏「开发文档」→ 本文档",
                ),
            ),
        ),
        ManualCategory(
            id = "aiconfig",
            title = "AI 助手配置",
            description = "多协议 LLM 服务商、工具调用、推理与正文分离。",
            entries = listOf(
                ManualEntry(
                    "服务商与协议", "OpenAI / Claude / Gemini",
                    "baseUrl + API Key + 模型",
                    "在「AI 服务商」页添加服务商，填 baseUrl、API Key、模型名。支持 OpenAI、Claude、Gemini 等兼容协议。baseUrl 是唯一联网项，指向云端大模型，不是你自己的服务器。",
                    "AI 服务商 → 新建 → 选协议\n→ 填 baseUrl / Key / 模型 → 保存",
                ),
                ManualEntry(
                    "工具调用", "function calling",
                    "LLM 输出 tool_calls → 本地执行",
                    "助手把工具 schema 交给 LLM；模型返回 tool_calls 时，IDE 在本地执行对应工具，把结果回填给模型继续推理。工具在本地手机上运行，模型只在云端，两者通过标准 function calling 协作。",
                    "LLM → tool_calls\n→ 本地执行 tool.py / 内置工具\n→ 结果回填 → LLM 继续",
                ),
                ManualEntry(
                    "推理与正文", "reasoning 分离",
                    "reasoning / content",
                    "部分模型会输出推理过程（reasoning）与最终正文（content）。助手把两者分开显示：推理可折叠查看，正文是给用户的回答。SSE 流式输出时逐字更新。",
                    "思考过程（可折叠）\n——\n最终回答正文",
                ),
                ManualEntry(
                    "AI 偏好", "行为与工具组设置",
                    "AI 偏好设置",
                    "在「AI 偏好」页配置默认工具组、是否自动加载工具、上下文长度、是否显示推理等。合理设置可减少 token 消耗并提高工具调用命中率。",
                    "AI 偏好 → 默认工具组 / 上下文 / 推理显示",
                ),
            ),
        ),
    )

    /** 按关键词搜索；空查询返回全部分类。 */
    fun search(query: String): List<ManualCategory> {
        val q = query.trim()
        if (q.isEmpty()) return categories
        val kw = q.lowercase()
        return categories.mapNotNull { cat ->
            val matched = cat.entries.filter { e ->
                e.title.lowercase().contains(kw) ||
                    e.summary.lowercase().contains(kw) ||
                    e.description.lowercase().contains(kw) ||
                    e.syntax.lowercase().contains(kw) ||
                    e.example.lowercase().contains(kw)
            }
            if (matched.isEmpty()) null else cat.copy(entries = matched)
        }
    }
}
