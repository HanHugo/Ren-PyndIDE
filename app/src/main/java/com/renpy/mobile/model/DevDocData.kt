package com.renpy.mobile.model

/**
 * 插件开发手册（离线内置，全量重做）。
 * 面向在设备上开发插件的用户：manifest 格式、六类插件、新建/编辑、导入导出、
 * AI 工具脚本、Java 脚本插件、DEX 界面插件、主题配色、内置示例与排错。
 * 复用 [ManualCategory]/[ManualEntry] 数据结构，由 ManualScreen 的开发文档模式渲染。
 *
 * 对应 PluginManager apiVersion 2 的实际实现，示例可直接照抄。
 */
object DevDocData {

    val categories: List<ManualCategory> = listOf(
        ManualCategory(
            id = "plugin_basics",
            title = "插件基础",
            description = "插件是应用私有目录下的一个文件夹，用 manifest.json 描述。全程本地运行，无需服务器。",
            entries = listOf(
                ManualEntry(
                    "插件目录结构", "filesDir/plugins/<插件id>/",
                    "manifest.json + 类型主文件",
                    "每个插件是一个独立文件夹，根目录在 filesDir/plugins/<id>/，至少含 manifest.json。四类插件各有主文件：ai_tool→tool.py，snippet→snippet.txt，prompt→prompt.txt，theme→theme.json。apiVersion 必须是 2，旧格式（1）会在启动时被重置并重装内置示例。",
                    "filesDir/plugins/my_plugin/\n  manifest.json\n  snippet.txt   ← snippet 类型\n  tool.py       ← ai_tool 类型\n  prompt.txt    ← prompt 类型\n  theme.json    ← theme 类型",
                ),
                ManualEntry(
                    "manifest.json", "插件元数据（必需）",
                    "{ api_version, id, name, type, version, ... }",
                    "api_version=2 必须写；id 唯一且只含字母数字点下划线连字符；type 为 ai_tool/snippet/prompt/theme 之一；version 用于导入时比较（拒绝降级）；enabled 控制启用；min_app_version 可选。ai_tool 还要提供 tool 对象（name/description/inputSchema）。",
                    "{\n  \"api_version\": 2,\n  \"id\": \"hello_snippet\",\n  \"name\": \"示例：常用片段\",\n  \"type\": \"snippet\",\n  \"version\": \"1.0\",\n  \"author\": \"Ren'PyndIDE\",\n  \"description\": \"一段可插入的代码片段\",\n  \"enabled\": true\n}",
                ),
                ManualEntry(
                    "四类插件", "ai_tool / snippet / prompt / theme",
                    "type = ai_tool | snippet | prompt | theme",
                    "ai_tool：AI 工具脚本，启用后注册进助手工具表；snippet：代码片段，可在插件页点「插入编辑器」直接插到光标处；prompt：提示词模板，可一键复制；theme：编辑器语法配色，启用后覆盖内置高亮色（可多个同时存在，取第一个启用的）。",
                    "ai_tool  → manifest.json + tool.py\nsnippet  → manifest.json + snippet.txt\nprompt   → manifest.json + prompt.txt\ntheme    → manifest.json + theme.json",
                ),
                ManualEntry(
                    "在设备上新建/编辑", "插件页右上角铅笔图标",
                    "不写 zip，直接可视化创建",
                    "插件页右上角「新建」可填 id/名称/类型/版本/作者/描述，并在下方编辑主文件内容；已装插件点卡片的操作栏「编辑」可改元数据和内容。保存即写回磁盘；ai_tool 需另填工具名与描述。theme 类型保存后语法配色即时生效。",
                    "插件页 → 右上角 ✎ 新建 → 选类型 → 填表单\n→ 编辑主文件内容 → 顶栏 ✓ 保存\n已装插件 → 卡片操作栏 ✎ 编辑 → 修改 → 保存",
                ),
            ),
        ),
        ManualCategory(
            id = "plugin_io",
            title = "导入导出与示例",
            description = "从 zip 导入、导出备份、一键安装内置示例，全程离线。",
            entries = listOf(
                ManualEntry(
                    "导入 zip", "插件页右上角 +",
                    "zip 内需含 manifest.json",
                    "选择 .zip 导入，zip 根目录可为插件目录本身或包含一层插件目录。校验：api_version=2、类型合法、版本不降级、带路径穿越防护（拒绝 ../ 与绝对路径）。导入失败会给出具体原因，不会写入半成品。",
                    "1. 插件页 → 右上角 + → 选 .zip\n2. 解压到临时目录 → 校验 manifest\n3. 校验通过 → 覆盖/安装到 filesDir/plugins/<id>\n4. AI 工具与主题即时刷新",
                ),
                ManualEntry(
                    "导出备份", "卡片操作栏分享图标",
                    "打包整个插件目录为 zip",
                    "点卡片操作栏的导出按钮，选择保存位置，系统会把该插件目录完整打包为 .zip。可用于备份或在其它设备导入。导出不改动原插件。",
                    "插件卡片 → 分享图标 → 选择保存位置\n→ 生成 <插件id>.zip",
                ),
                ManualEntry(
                    "内置示例", "空态一键安装",
                    "assets/plugins/ 内置 4 个示例",
                    "首次启动或插件格式重置时自动解压内置示例；插件列表为空时空态区也列出示例，点「+」即可安装。示例涵盖 ai_tool / snippet / prompt / theme 四类，可直接改造成自己的插件。",
                    "插件页 → 空态「内置示例」→ 点 + 安装\n→ 卡片操作栏 ✎ 编辑 → 照着改",
                ),
                ManualEntry(
                    "启用/禁用与删除", "状态即时生效",
                    "开关写回 manifest 的 enabled",
                    "卡片右上角开关切换 enabled，AI 工具 schema 与主题配色即时刷新；删除需二次确认，会从磁盘移除整个插件目录，不可恢复。禁用后插件工具下次不再注册。",
                    "卡片开关 → 禁用后助手不再看到该工具\n删除 → 二次确认 → 移除文件夹",
                ),
            ),
        ),
        ManualCategory(
            id = "ai_tool_script",
            title = "AI 工具脚本",
            description = "用 tool.py 给 AI 助手添加自定义工具，在内置 CPython 独立进程里执行。",
            entries = listOf(
                ManualEntry(
                    "tool.py 接口", "工具入口函数 run",
                    "def run(arguments, context) -> dict",
                    "tool.py 必须定义 run(arguments, context)。arguments 是 LLM 按 inputSchema 传入的参数字典；context 提供运行环境。返回 dict 会序列化为 JSON 交给模型。返回值里可带 plugin 字段标记来源；抛异常时该工具调用失败但不影响其它工具。",
                    "def run(arguments, context):\n    import os\n    root = context.get(\"project_root\", \"\")\n    game = os.path.join(root, \"game\")\n    files = sum(1 for d, _, ns in os.walk(game)\n                for n in ns if n.endswith(\".rpy\"))\n    return {\"ok\": True, \"files\": files, \"plugin\": \"my_tool\"}",
                ),
                ManualEntry(
                    "context 字段", "运行时上下文",
                    "context = { project_root, sdk_root }",
                    "project_root 是当前项目根目录，sdk_root 是 SDK 组件目录。不要写死绝对路径。工具在 app_process 启动的独立 Python 进程里执行，工作目录由引擎注入。环境未就绪时对应字段可能为空，需自行判空。",
                    "root = context[\"project_root\"]\nsdk = context.get(\"sdk_root\")\nif not root:\n    return {\"ok\": False, \"error\": \"no project\"}",
                ),
                ManualEntry(
                    "inputSchema", "JSON Schema 描述参数",
                    "tool.inputSchema",
                    "manifest 的 tool.inputSchema 用标准 JSON Schema 描述参数，LLM 据此生成调用。无参数用空 properties。参数名和 description 写清楚能显著提高调用准确率。新建 ai_tool 时可先填工具名/描述，复杂 schema 请在 zip 的 manifest.json 里直接编辑。",
                    "\"tool\": {\n  \"name\": \"plugin_read_script\",\n  \"description\": \"读取指定 .rpy 文件\",\n  \"inputSchema\": {\n    \"type\": \"object\",\n    \"properties\": {\n      \"filename\": {\"type\": \"string\", \"description\": \"文件名\"}\n    },\n    \"required\": [\"filename\"]\n  }\n}",
                ),
                ManualEntry(
                    "加载与覆盖", "同名工具由插件覆盖内置",
                    "registry 动态注册",
                    "工具进程启动时扫描插件目录，对 enabled 且 type=ai_tool 且 tool.name 非空的插件注册 tool.name；调用时动态加载 tool.py 的 run。插件工具与内置工具同名时覆盖内置，便于替换默认行为。加载失败的插件会被跳过并把原因写进 process.log。",
                    "1. 扫描 plugins/*/manifest.json\n2. 过滤 enabled && type == ai_tool\n3. 注册 tool.name 到 registry\n4. 调用 → import tool.py → run()",
                ),
            ),
        ),
        ManualCategory(
            id = "theme_plugin",
            title = "主题配色插件",
            description = "用 theme.json 自定义编辑器语法高亮颜色，保存/启用后即时生效。",
            entries = listOf(
                ManualEntry(
                    "theme.json 格式", "键对应语法角色",
                    "#RRGGBB 颜色值",
                    "theme.json 是一个 JSON 对象，键为语法角色，值为 #RRGGBB 颜色。支持 keyword/string/comment/number/function/variable/plain/gutter/currentLine；缺省字段回退到内置深色配色。位于 filesDir/plugins/<id>/theme.json。",
                    "{\n  \"keyword\": \"#C792EA\",\n  \"string\": \"#C3E88D\",\n  \"comment\": \"#6B8096\",\n  \"number\": \"#F78C6C\",\n  \"function\": \"#82AAFF\",\n  \"variable\": \"#FFCB6B\",\n  \"plain\": \"#E6E1EB\"\n}",
                ),
                ManualEntry(
                    "生效范围", "语法着色角色映射",
                    "keyword→语句关键字 等",
                    "keyword 用于语句关键字，function 用于函数/属性/标签名，number 用于数字与字面量，string 用于字符串，comment 用于注释，variable 用于变量插值。编辑器正文、行号与高亮实时采用覆盖后的配色。多个主题插件同时启用时取排序第一个。",
                    "插件页 → 启用 theme 插件 → 打开编辑器\n→ 关键字/字符串/注释颜色即时变化\n→ 关闭开关 → 恢复内置配色",
                ),
            ),
        ),
        ManualCategory(
            id = "java_plugin",
            title = "Java 脚本插件",
            description = "手机上直接写 Java 语法脚本（main.java），内置 BeanShell 引擎解释执行，无需电脑编译。",
            entries = listOf(
                ManualEntry(
                    "新建与运行", "插件页 + 新建 → Java 脚本",
                    "main.java",
                    "type=java 的插件主文件是 main.java。用 Java 语法编写函数，引擎解释执行。在插件页点『运行』，脚本里 log() 的输出会显示在结果弹窗并写入插件目录 log.txt。脚本崩溃不影响 App。",
                    "插件页 → + 新建 → 类型选「Java 脚本」\n→ 编辑 main.java → 保存 → 点「运行」\n→ 结果弹窗显示 log() 输出",
                ),
                ManualEntry(
                    "宿主 API", "全局方法，脚本直接调用",
                    "sdkStatus()/appInfo()/log()/toast()/addItem() 等",
                    "宿主在启动时把 JavaPluginApi 的 public 方法注册为脚本全局函数。可直接调用：appInfo()/sdkStatus()/listProjects()/listFiles(path)/readFile(path)/writeFile(path,content)/buildProject()/buildApk(name,pkg)/signingKeys()/installSdk()/termuxCommand(script)/shizukuStatus()/shizukuCommand(script)/callLlm(prompt)/showMessage(msg)/openUrl(url)/shareText(text)/hostCall(cap,args)。文件与构建类需在编辑器勾选对应权限。",
                    "void onStart() {\n  log(\"SDK: \" + sdkStatus());\n  addItem(\"检测环境\", \"onCheck\");\n}\nvoid onCheck() { toast(\"检测完成\"); }",
                ),
                ManualEntry(
                    "事件回调", "脚本定义同名函数即被回调",
                    "onStart()/onStop()/菜单回调",
                    "脚本可选定义 void onStart()（启动/重载时触发）、void onStop()（停止时触发）。通过 addItem(name, callback) 注册菜单项后，定义同名 callback 函数即可响应点击。未定义的回调会被静默跳过，完全自由。",
                    "void onStart() { addItem(\"点我\", \"onClick\"); }\nvoid onClick() { log(\"被点了\"); }\nvoid onStop() { log(\"结束\"); }",
                ),
                ManualEntry(
                    "打印与注意", "用 log() 而非 println()",
                    "内置引擎裁剪了标准命令集",
                    "本引擎为适配 Android 裁剪了 BeanShell 标准命令集，println() 不可用。请用 log(msg) 或 log(msg, fileName) 写日志。脚本是 Java 语法但非完整 Java 编译：支持函数、变量、循环、条件、字符串拼接、JSON 返回值。",
                    "log(\"普通日志\");\nlog(\"写到别的文件\", \"custom.txt\");\nString s = sdkStatus();",
                ),
            ),
        ),
        ManualCategory(
            id = "dex_plugin",
            title = "DEX 界面插件",
            description = "高自由度界面插件：插件作者用原生 Compose 写界面，编译成 classes.dex 动态加载，宿主不限制布局与逻辑。",
            entries = listOf(
                ManualEntry(
                    "是什么", "插件即真代码",
                    "UiPlugin 接口 + classes.dex",
                    "DEX 插件是一个实现了宿主 UiPlugin 接口的 Kotlin 类，用 @Composable 编写完整界面，编译成 classes.dex 后随 zip 导入。它在宿主进程内运行，与 App 共享同一份 Compose/Material3 运行时——插件界面就是原生 Compose，能自由使用任意组件、状态、动画。宿主只提供外壳和 PluginHost 能力入口，不限制写法。",
                    "filesDir/plugins/<id>/\n  manifest.json\n  classes.dex   ← 编译好的插件\n插件页点「打开界面」→ 全屏面板渲染插件界面",
                ),
                ManualEntry(
                    "契约接口", "UiPlugin / PluginHost",
                    "title / mounts / Content(host)",
                    "插件实现 interface UiPlugin：val title（标题）、val mounts（挂载点列表，如 STANDALONE/HOME_CARD）、@Composable fun Content(host: PluginHost)。PluginHost 提供 suspend call(capability, args) 调底层能力（如 host.call(\"sdk_status\")）、toast(msg)、closePanel()、dataDir()。编译插件时 compileOnly 依赖契约，运行时由宿主提供。",
                    "class MyPlugin : UiPlugin {\n  override val title = \"我的面板\"\n  override val mounts = listOf(MountPoint.STANDALONE)\n  @Composable override fun Content(host: PluginHost) {\n    var s by remember { mutableStateOf(\"未检测\") }\n    Button(onClick = { scope.launch { s = host.call(\"sdk_status\").toString() } }) { Text(s) }\n  }\n}",
                ),
                ManualEntry(
                    "manifest 声明", "ui 对象",
                    "entry / mounts / apiVersion",
                    "DEX 类型 manifest 需含 ui 对象：entry 是 UiPlugin 实现类全限定名，mounts 是挂载点数组，apiVersion 必须为 3（契约版本）。import 时校验 classes.dex 存在非空、entry 非空、apiVersion 匹配。DEX 插件无法在设备上新建，只能通过 zip 导入。",
                    "{\n  \"api_version\": 2,\n  \"type\": \"dex\",\n  \"permissions\": [],\n  \"ui\": {\n    \"entry\": \"com.example.MyPlugin\",\n    \"mounts\": [\"STANDALONE\"],\n    \"apiVersion\": 3\n  }\n}",
                ),
                ManualEntry(
                    "安全与限制", "信任你导入的插件",
                    "原生代码 / 版本一致 / 权限校验",
                    "DEX 插件是原生代码，能力等同于宿主——只导入你自己编写或信任的插件。插件与宿主的 Compose 版本必须一致（用同版本依赖编译），否则界面渲染可能失败。所有底层能力经 PluginHost.call 调用，权限按插件 id 从 manifest 校验，插件拿不到任意文件访问权。契约版本不匹配会拒绝加载并提示。",
                    "只导入可信来源的 dex 插件\n版本不匹配 → 提示「契约版本不兼容」\n加载失败 → 面板页显示错误原因，App 不崩溃",
                ),
            ),
        ),
        ManualCategory(
            id = "plugin_troubleshoot",
            title = "排错",
            description = "常见失败原因与排查方法。",
            entries = listOf(
                ManualEntry(
                    "导入失败", "看具体提示",
                    "api_version / 版本 / 路径穿越",
                    "导入失败会显示具体原因：格式版本不兼容需把 api_version 改成 2；版本降级需提高 version；缺少主文件需补上对应类型文件；路径非法说明 zip 内有 ../ 或绝对路径。坏 manifest 会被跳过，不影响已装插件。",
                    "提示「格式版本不兼容」→ manifest 写 api_version: 2\n提示「版本不低于」→ 提高 version\n提示「缺少主文件」→ 补 tool.py/snippet.txt 等",
                ),
                ManualEntry(
                    "工具不生效", "启用 / schema / 进程日志",
                    "检查 enabled、tool.name、process.log",
                    "AI 工具没被助手调用：确认插件已启用、type=ai_tool、tool.name 非空；改动后触发过刷新；tool.py 定义了可调用的 run。插件加载失败原因（PLUGIN_LOAD_FAIL）会写进工具进程的 process.log，可据此定位语法错误或导入异常。",
                    "1. 确认开关已打开\n2. 确认 type=ai_tool 且 tool.name 非空\n3. 确认 tool.py 有 run(arguments, context)\n4. 查 process.log 的 PLUGIN_LOAD_FAIL 行",
                ),
                ManualEntry(
                    "主题不生效", "看启用状态与键名",
                    "只取第一个启用的 theme",
                    "主题配色不变化：确认插件已启用、type=theme、theme.json 键值是合法 #RRGGBB；若有多个主题插件同时启用，只有排序第一个生效，请禁用其它主题插件。保存后应即时刷新编辑器配色。",
                    "1. 确认 theme 插件已启用\n2. 确认颜色值是 #RRGGBB 六位\n3. 禁用其它 theme 插件只留一个",
                ),
            ),
        ),
    )

    fun search(query: String): List<ManualCategory> {
        val q = query.trim()
        if (q.isEmpty()) return categories
        val kw = q.lowercase()
        return categories.mapNotNull { cat ->
            val matched = cat.entries.filter { e ->
                e.title.contains(q, ignoreCase = true) ||
                e.summary.contains(q, ignoreCase = true) ||
                e.syntax.contains(q, ignoreCase = true) ||
                e.description.contains(q, ignoreCase = true) ||
                e.example.contains(q, ignoreCase = true) ||
                kw in cat.title.lowercase() || kw in cat.description.lowercase()
            }
            if (matched.isEmpty()) null else cat.copy(entries = matched)
        }
    }
}
