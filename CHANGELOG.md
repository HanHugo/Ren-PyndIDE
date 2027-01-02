# 更新日志 (Changelog)

> 全部版本更新记录。最新在最上方。
> 下载页：https://github.com/HanHugo/Ren-PyndIDE/releases/latest

## v6.1（微内核 + 原生扩展 + 可视化剧情编辑器 + AI 全权重做 + 27MB 瘦身包，versionName 6.1 / versionCode 35）

### 版本与升级须知（先看这里）

- **版本号升级为 `v6.1`**（包内 `versionName = 6.1`，`versionCode = 35`），沿用原正式签名证书，可与旧版直接覆盖安装。

- **本版跨度很大**：自上一公开版 `v0.6.0` 以来共合入 **100+ 个提交**，涵盖微内核架构、原生扩展体系、可视化剧情编辑器、AI 全权重做、调试器与全局 UI 重构等。

- **旧插件体系已替换**：移除 BeanShell / dalvik-dx 动态插件运行时（旧插件不再兼容），改为 **Ren'Py 原生扩展包**（`renpy-ext.json` + `.rpy`/`.py` 脚本）与扩展市场。官方精选索引仓为 `HanHugo/Ren-PyndIDE-extensions`，已上架自研 MD3 组件扩展库（`com.md3.kit` 1.0.0）。

- **Shizuku 用途收窄**：仅用于打包完成后可选的 APK 静默安装，不再用于读取其他应用私有目录。

- **首次使用需联网下载内置组件**：为把安装包从约 128 MB 瘦到约 27 MB，定制版 Termux bootstrap、`android.jar`、build-tools、platform 元数据移出安装包，首次使用时从本仓库 `bundled-runtime-v1` 镜像按需下载（带断点续传和 SHA-256 校验，下载一次后本地缓存复用）。

### 一、安装包瘦身与资源镜像

- 开启 R8 代码压缩与资源压缩，配置 ProGuard 保留规则保护子进程入口类（`CompilerEntry` / `AiToolEntry`）、`main` 方法与 JNI 类；移除不再使用的 BeanShell 和 `dalvik-dx` 依赖。

- Live2D 演示贴图由 8192 降至 4096；4 个大型内置组件移出 assets 改由仓库镜像按需拉取；内置 Termux bootstrap 保留专门修改过的定制终端原字节，未换成官方原版。

- 修复瘦身首包因 R8 删掉入口类导致的**编译秒退（退出码 137）**与 **AI 子进程/MCP 工具大面积失败**，子进程异常退出时把真实输出尾部写进错误结果。

### 二、微内核架构与任务调度底座

- 新增微内核核心 `core/kernel`：`IdeKernel`、`ModuleRegistry`、`ServiceHub`、`EventBus`、`ToolGateway`、`DiagnosticBus`，业务按模块装配（`engine.compile`、`build.package`、`preview.session`、`engine.runtime` 等）。

- 新增统一任务中心 `JobCenter`：编译、打包、预览纳入互斥域、取消、超时与日志环形缓冲，UI 统一订阅任务状态；打包子进程树按 PID + 启动时间校验监管，支持取消按钮与超时终止，防止僵尸进程残留。

- 移除旧插件运行时后重做为原生扩展服务：支持扩展包解析、静态检查、安装/停用/卸载与回滚、中文文件名与 `.py` 纯模块目录识别、市场 SHA-256 索引校验。

- 首启引导重做：精简为仅核心 SDK 引导流程，步骤清晰；RAPT 等打包组件按需安装。

- 核心逻辑纯 JVM 化并补齐单元测试（当前 **168 个 JVM 单元测试全部通过**），新增 GitHub Actions CI 工作流与 `docs/ARCHITECTURE.md` 架构文档。

### 三、可视化节点剧情编辑器（完整落地）

- 全新节点图剧情编辑器：支持舞台/站位放置、Ren'Py `.rpy` 脚本双向导入导出与往返（round-trip）保持格式、剧情标签/角色/分支菜单/Screen 节点与章节删除、剧情段落切换。

- 连线交互重做：上下端口双向拖线、连线磁吸、双击断线、点选端口断开；修复导出覆盖冲突、缩进压平、分支串线、字符串二次转义、`Screen` 未定义崩溃与文件树空白等缺陷。

- **小白简单模式**：与高级模式保持同一套节点画布与交互结构，只简化添加项和编辑抽屉文案；新增首次进入引导、相册导入图片、瀑布流添加面板。

- 性能与稳定性：GPU 世界分层绘制、节点画布捏合缩放与视口稳定性修复、编辑器与可视化懒加载、可视化打开/关闭过渡动画；修复节点拖动/端口误触、坐标单位换算、节点重叠与导入提示刷屏。

- 脚本统一规范保存在 `game/` 目录，支持隐藏存档迁移与导出报错固化清理。

### 四、AI 助手：权限治理、工具与交互重做

- **权限三档与快照回滚**：项目全权（默认）/ 自动修改 / 每次确认三档策略；AI 修改文件统一经过 `ToolGateway` 审批与原子文件写入（expectedHash 防盲盖外部修改）；变更前自动快照，支持回合回滚与快照 v2；安装 APK、改签名密钥强制审批，禁止 AI 读取签名口令。

- **工具调用与执行能力**：中文可折叠工具卡（同一回合连续工具合并为一张卡、摘要文字上下滑动切换）、LCS 差异行卡片、先说后调、工具分组渐进加载、多服务商档案、模型列表/余额查询底部弹窗、流式输出与思考链分离。

- **上下文与多轮协作**：`ask_user` 交互提问卡、steer + queue 中途插话与排队、上下文压缩、持久快照、并发只读子代理；内置 AI 全屏页与编辑器侧边 AI 面板（切换不重建不丢状态）。

- **原生工具完善**：编译工具接入真实退出码校验与 `SystemExit` 捕获；构建日志严格按本次 `runTag` 读取杜绝陈旧日志；网页抓取改后台抓取并强化 WebView 安全策略；新增报错忽略工具 `ide_ignore_compile_error`（另建 `HanHugo/renpyndide-presets` 仓库备用推荐配置）。下线旧 debug 热更新工具与 `build_mode` 参数。

- **对话气泡排版**：去掉气泡下常驻引号/回复图标（改为长按弹出中文操作胶囊：引用/回复/复制/全文/删除）；连续 AI 发言只显示一个头像；浅紫用户气泡、圆角与内边距统一、AI 回复间距收紧。

### 五、预览与调试器

- **预览进程与稳定性**：独立 `:game` 进程运行真实 Ren'Py 引擎；启动新预览前清理并等待旧 `:game` 进程退出，避免进程复用脏解释器或新旧实例互杀；Ren'Py 字节码缓存改为 SDK 指纹标记 + 松散 pyc 策略，不再每次全量重编。

- **AI 预览默认必有调试器**：移除 AI 关闭调试器的参数入口；自动注入并增量编译控制台钩子；调试器挂载后及窗口聚焦时自动保持置顶，修复 Compose 在 SDL Activity 中因缺少 LifecycleOwner 导致的闪退。

- **独立卡片式调试器 UI（非构建条布局）**：

  - 收起为右下角固定的「调试」小胶囊（有报错时红字显示错误数），不再自动变淡缩边“消失”。

  - 展开为右下角圆角浮起卡片窗口，保留左侧游戏画面可视；顶部标题栏带日志统计、一键复制/分享日志、收起按钮；下方胶囊页签切换日志/诊断/性能/控制/控制台，支持缩放淡入过渡。

  - 保留控制台执行 Ren'Py 表达式、性能掉帧诊断、环境诊断、控制操作等功能；调试钩子与临时文件自动从正式打包产物中排除。

### 六、编辑器、文件树与全局界面

- **代码编辑器 v2**：Material 3 Expressive 语法高亮与行号；真实查找/替换（修正大小写匹配）与跳转到行；日志错误点击跳转代码行；行号栏与编辑器视觉融合；外部修改自动同步及冲突处理弹窗（备份覆盖/保留磁盘/重载）；原子写入保存。

- **真实字号捏合缩放**：双指捏合直接缩放代码字号（0.5sp 步进），不再用图层拉伸把整块代码区放大变形。

- **文件树与侧栏**：纯净模式过滤 `.rpyc` 与隐藏元数据目录（一键切换全部文件）；后台定时检测文件变化 + 保存/回前台/切面板立即刷新 + 手动刷新按钮；刷新保留已展开子目录；侧栏标题胶囊卡与底部胶囊分段切换（文件树 / AI 助手）。

- **顶部工具栏与全局动效**：顶栏改为左右两组浮起胶囊（左侧抽屉开关，右侧工具图标组内嵌「▶ 运行 / 停止」主色胶囊按钮）；构建日志悬浮条（`LogPanel`）修复展开重叠与负约束崩溃；全局入场、按压回弹、展开高度与状态切换过渡动画补齐，尊重系统减少动效设置。

### 七、构建、打包、签名与安全

- **构建页重做**：移除 Debug/Release 热更新模式切换及大段提示性文字，改为精简分区表单；底部状态切换平滑过渡；打包日志新增时间戳、各阶段耗时、组件大小、缓存命中、APK 精确体积与 SHA-256 摘要，并显示关键 Gradle 任务进度；失败日志绑定当前构建 `runTag`。

- **打包链路加固**：预生成各密度图标 PNG 直写工程 `res/` 目录，修复 AAPT2 图标资源链接失败；打包配置/内容指纹缓存命中可秒级复用 APK；内置 Java 信任库直接复制避免 `keytool` 导入卡死；Live2D Cubism Core 仅在已导入 Core 库时注入；扩展市场打包自动放行纯 `game/*.py` 模块目录。

- **密钥与账号安全**：签名私钥迁入应用私有目录，密钥口令用 Android Keystore 加密存储；支持 GitHub OAuth 一键登录 / Device Flow；云端金库采用 PBKDF2 + AES-256-GCM 零知识加密（仅存私有仓），支持加密备份与无损恢复；应用内检查更新支持按设备 ABI 挑选 APK 并校验 SHA-256 与签名证书。

- **终端与兼容**：内置终端保留 PTY 与 Termux 工具链兼容（`targetSdk 28` 避免 Android 10+ W^X 限制私有目录 exec）；SDK 路径定位缓存与结构校验。

### 八、开源许可、多语言与文档

- 许可证切换为 **AGPL-3.0**（附完整 `LICENSE`）；完善中英文 README（含快速上手）、`CONTRIBUTING.md` 贡献指南、`docs/BUILD.md` 打包说明、`docs/EXTENSIONS.md` 扩展规范与 `renpy-ext.schema.json`，并提供示例扩展 `examples/hello-extension`。

- 支持 6 种界面语言与自定义翻译包导入，补齐多语言覆盖。

## v0.6.0.8 / refactor/microkernel（微内核架构 + 编辑器 v2 + AI 全权重做 + 首启引导重做 + AGPL-3.0，versionCode 34）

- **开源许可改为 AGPL-3.0**：仓库新增 `LICENSE`（GNU Affero General Public License v3.0 全文），README / README_EN / 本日志同步声明
- **微内核架构**：新增 `core/kernel`（`IdeKernel` / `ModuleRegistry` / `ServiceHub` / `EventBus` / `ToolGateway` / `DiagnosticBus` / `JobCenter`），模块化装配、服务定位、事件总线与统一任务/进度模型；详见 `docs/ARCHITECTURE.md`
- **编辑器 v2**：重做编辑体验（语法高亮、查找替换、行号跳转、布局助手、原子保存与外部修改同步）
- **AI 助手全权重做**：
  - 工具权限三档预设（项目全权（默认）/ 自动修改 / 每次确认），变更前自动快照并可回滚；安装 APK 与改签名密钥始终需审批
  - AI 全屏页、LCS 差异行卡片、回合回滚、快照 v2
  - ask_user 交互卡片、多服务商档案、流式输出与思考链分离、上下文压缩、工具渐进加载
- **首启引导重做**：仅保留核心 SDK 引导流程，界面与步骤精简
- **预览调试器**：独立 `:game` 进程加载 Ren'Py 引擎真机预览（arm64），M3E 悬浮面板/悬浮球、自定义图标与配色；RAPT 进程树监管（取消/超时/互斥）、构建日志按 runTag 绑定
- **静态检查与打包**：预置图标构建前直接写入工程 `res/`；签名私钥迁入应用私有目录并用 Android Keystore 加密口令
- **扩展体系与官方精选索引**：原生扩展包安装/停用/卸载/回滚，官方索引仓 `HanHugo/Ren-PyndIDE-extensions`；新增扩展示例 `examples/hello-extension`，完善 `docs/EXTENSIONS.md` 并新增 `docs/BUILD.md`；扩展市场已上架 **MD3 组件库 `com.md3.kit` 1.0.0**（`packages/com.md3.kit-1.0.0.zip`，SHA-256 `393f4590…5263d4a`）
- **文档完善**：README / README_EN 新增「快速上手」章节；新增贡献指南 `CONTRIBUTING.md`（开发环境、提交规范、AGPL 许可要求）；`docs/EXTENSIONS.md` 补全已收录扩展示例与索引校验说明
- **云金库 / 更新校验 / 多语言 / 终端**：GitHub OAuth + PBKDF2/AES-256-GCM 云金库（仅私有仓）、更新 SHA-256 + 签名证书校验、6 种界面语言与自定义翻译包、内置 Termux 终端与 Shizuku 静默安装
- 新增 29 个纯 JVM 单元测试文件（`:app:testDebugUnitTest`）

## v0.6.0（调试器外观独立页 + 图标自动裁切不套娃，版本号不变）

- **调试器外观拆成独立设置页**：从「外观」页移出，设置页新增「调试器外观」入口，独立成页
- **自定义图标先自动裁切再应用**：选图后居中裁成正方形再落盘（`ImageCropUtil`），悬浮球图标/收起图标都直接显示图片本身（ContentScale.Crop 铺满），不再「圆背景套小圆图 / 方框套小图」的套娃
- **删除悬浮球呼吸特效与周围光环**：去掉 breath 缩放动画与 drawBehind 光环圆，球更干净
- **点击悬浮球可收起面板**：悬浮球点击改为 toggle，开→关、关→开
- **设置页显示已选图标缩略图，点击即换**：悬浮球图标/收起图标/背景图都显示当前缩略图，点图片直接重新选图
- **背景图由用户自己裁剪**：背景图不做强制正方形裁剪，保留用户裁剪后的构图，显示时按比例铺满面板
- 上一版修复全部保留：真跟随 M3E 配色、贴边弹簧动效、面板大小档位、诚实刷新率+掉帧诊断；版本仍 0.6.0 / 32

## v0.6.0（调试器外观假功能全部接通 + 真跟随 M3E 配色 + 真动效 + 诚实性能，版本号不变）

按反馈逐条修复（此前多条是「写了开关但没接线」的假功能）：
- **配色真正跟随软件**：:game 进程读主 App 的 `palette` / `theme_mode`（含 Android 12+ 动态取色），重建同一套 M3E ColorScheme；调试器全部颜色改走 `MaterialTheme.colorScheme.*`，不再写死紫色常量。"跟软件用同一套配色"开关现在真正生效（关闭则用独立品牌靛蓝紫）
- **自定义悬浮球图标真正生效**：`iconPath` 此前读入内存但从未使用，现解码相册图片铺到悬浮球
- **自定义面板背景图真正生效**：`bgPath` 此前从未使用，现解码铺到面板底层；背景透明度 `bgAlpha` 此前写死 0.96，现真正按百分比作用
- **动效补全并跟随 App 设置**：悬浮球贴边/闲置隐藏从瞬移改为弹簧滑动；呼吸幅度加大到看得见；切标签加淡入淡出；读 `motion_level`（减少动效时全部退化无动画）与 `motion_speed`（快/标准/慢调弹簧刚度）
- **面板尺寸重做**：去掉强制正方形，改按「面板大小」档位（偏小/标准/超大），标准档横屏尽量铺开、绝不超屏
- **FPS 不再是假功能**：此前用 Choreographer 统计的是主线程 vsync 回调、恒定贴屏幕刷新率却冒充"游戏 FPS"。现诚实标注"界面刷新/秒（主线程 vsync，非游戏渲染帧率）"，并新增真正会变化的**掉帧/秒**、**最差帧间隔**两项诊断
- 外观页新增"面板大小"设置项；版本仍 0.6.0 / versionCode 32

## v0.6.0（调试面板改正方形 + 收起图标可自定义 + 设置界面改人话，版本号不变）

- **面板改接近正方形**：宽高取同一上限（600dp）的较小值，不再长条，仍绝不超屏、旋转自动重算
- **删除竖栏最底部的退出按钮**；**收起面板做成图标放在竖栏最上方**：默认用 Ren'PyndIDE 的软件图标（@mipmap/ic_launcher），可在设置里从相册自定义，也能一键恢复默认
- **外观设置界面重做（此前看不懂的根因）**：选项此前显示的是枚举技术名（BUG/SOLID/SMALL/COMPACT 等英文），现改为中文 label，并给每一项加一句人话说明（如"调试面板左上角那个图标，点一下就收起面板"），顶部加总说明
- 新增偏好 `dbg_collapse_icon_path`；功能一项不删，闪退修复保留

## v0.6.0（调试器去顶栏 + 字与控件缩小，版本号不变）

按反馈调整调试面板外观（面板尺寸保持大、不缩）：
- **删掉整条顶栏**（标题/运行中徽章/退出/关闭），面板直接从分类栏 + 内容区开始，不再占一条横条
- **关闭 ✕ / 退出预览 ⏻** 移为左竖栏底部的紧凑小图标按钮
- **左竖栏可滚动**（`verticalScroll`），分类项缩到 16sp 图标 + 9sp 文字、宽 56dp
- **字号整体缩小一档**：标题 13sp、日志/诊断/控制台 11sp、FPS 44→32sp、副标题 10sp
- **控件 padding 收紧**：内容区 16→12dp，筛选胶囊/间距/FPS 卡片同比缩小
- 面板尺寸恢复为大（最宽 720dp / 最高 620dp，接近正方形，非长条）；闪退修复保留；功能一项不删

## v0.6.0（修复 Compose 调试器闪退 · 真凶⑨，版本号不变）

真机反馈：一点预览整个进程闪退。抓到 FATAL EXCEPTION：

```
java.lang.IllegalStateException: ViewTreeLifecycleOwner not found from ComposeView
  at WindowRecomposer.createLifecycleAwareWindowRecomposer(WindowRecomposer.android.kt:460)
  at AbstractComposeView.onAttachedToWindow ...
```

根因：调试器 UI 上一版换成 Jetpack Compose，但承载它的 `PythonSDLActivity` 继承 SDL 的 `SDLActivity`、**不是 `ComponentActivity`**，view tree 里没有 `ViewTreeLifecycleOwner` / `SavedStateRegistryOwner` / `ViewModelStoreOwner`。`ComposeView.onAttachedToWindow` 创建 Recomposer 时找不到 LifecycleOwner 直接抛异常。该异常发生在系统 `performTraversals` 的异步帧遍历里，不在 `attach()` 的同步 try-catch 栈内，故此前 catch 不住、直接闪退。

修复：`PreviewDebugger.attach()` 在挂载 `ComposeView` 前手动提供三个 Owner——
- `LifecycleOwner`（`LifecycleRegistry`）+ `SavedStateRegistryOwner`（`SavedStateRegistryController`）+ `ViewModelStoreOwner`
- 通过 `setViewTreeLifecycleOwner / setViewTreeSavedStateRegistryOwner / setViewTreeViewModelStoreOwner` 挂到 ComposeView
- 挂载后把生命周期从 CREATED 推进到 STARTED→RESUMED，激活 Compose 协程与动画

Compose UI、全部功能、外观自定义均不动；版本仍 0.6.0/32。

## v0.6.0（调试器 UI 用 Material 3 Expressive 全面重做，版本号不变）

按用户要求用 UI 设计 skill（Material 3 Expressive + Android UX 规范）彻底重做调试器，解决"UI 丑、尺寸一会横一会竖/被截断/超出屏幕"：

- **换技术栈**：调试器 UI 从纯 Android View 手搓改为 **Jetpack Compose + Material 3 Expressive**（项目已有 material3 1.5.0 依赖），主题、色角色、形状、排版、动效全部走 M3 规范；功能逻辑抽成 Kotlin 宿主 PreviewDebugger.kt
- **尺寸稳定性根治**（原问题是 attach 时 View 未测量 + sensorLandscape 旋转不重建 + 运行时快照）：面板尺寸改由 Composable 依据 `LocalConfiguration.screenWidthDp/HeightDp` 计算，恒定 `min(上限, 屏幕-边距)`，**永远屏幕居中、绝不超屏/截断、不随日志内容变形**；旋转后配置变化自动重组重算。悬浮球 offset 统一用 px（LocalDensity 转换），修掉 dp/px 混用导致的偏移
- **动效**：spring 物理动效（面板入场 MediumBouncy 缩放淡入、退场 NoBouncy）、悬浮球循环呼吸、贴边缓动；面板空白区不消费触摸，事件穿透到游戏
- **视觉**：48 色角色分层（surfaceContainer 层级）、shape 对比（pill 徽章/28dp 面板/圆球悬浮球）、titleLarge emphasized 标题层次、Navigation Rail 分类菜单；默认字号档标准
- **功能一项不删**：实时日志（筛选/复制/清空/分享）、环境诊断、性能（FPS 大字）、截图、重启、清档重启、控制台、退出预览

版本仍 0.6.0/32；签名证书与前版一致可覆盖安装；不推 GitHub。

## v0.6.0（调试器面板居中放大 + 动效重做 + 退出预览，版本号不变）

按真机反馈修掉上一版调试器的四个问题：

- **面板居中 + 放大**：面板从贴右上角改为**屏幕正中**，尺寸按屏幕自适应放大（最宽 900dp / 最高 660dp），横屏预览下尽量铺开；日志/诊断/控制台内容区随之撑大
- **字号整体调大**：默认字号档由「紧凑(0.86)」改为「标准(1.0)」，标题/正文/按钮/日志/菜单各项基础字号同步上调，左菜单加宽至 96dp，间距更舒展
- **动效重做**：修掉悬浮球入场时两次 `animate()` 互相覆盖导致无动画的 bug；面板展开改为 0.72→1 缩放 + 位移 + Overshoot 回弹（440ms）、收起/贴边带缓动、Tab 切换横向淡入滑动、悬浮球持续呼吸脉动——动效幅度与时长明显加大
- **退出预览**：面板顶部与控制页新增「退出预览 · 返回 IDE」按钮，点击结束 `:game` 进程返回主界面

功能一项不删；版本仍 0.6.0/32；签名证书与前版一致可覆盖安装；不推 GitHub。

## v0.6.0（调试器悬浮球 + 左菜单面板 + 外观自定义，版本号不变）

按用户确认的方案重做调试器交互与外观：

- **悬浮球交互**：右上角悬浮球可**拖动**到任意边缘；闲置自动**贴边 + 半透明隐藏**（时长可设）；点击展开面板；拖动与点击按位移阈值区分。展开/收起/贴边全部带弹性动效
- **悬浮面板布局**：改为**左侧 5 分类菜单（日志/诊断/性能/控制/控制台）+ 右侧内容区**，切换带淡入动效；字号、图标、间距、圆角整体收小一档（紧凑 MD3），比上一版更清爽不挡画面
- **「设置 → 外观 → 调试器外观」新增 7 项**：悬浮球图标（内置 4 款 + 相册自定义）、面板背景（纯色/毛玻璃/渐变/自定义图片）、背景不透明度滑条、悬浮球大小、闲置隐藏时间、面板字号、跟随应用配色开关。自定义图片复制到应用私有目录按路径加载；偏好写入共享 SP，`:game` 进程下次启动预览即生效
- **功能一项不删**：实时日志、环境诊断、截图、重启、清档重启、FPS/内存/CPU、Ren'Py 控制台、分享/复制/清空日志全部保留
- 版本仍 0.6.0/32；签名证书与前版一致可覆盖安装；不推 GitHub

## v0.6.0（画面正常后收尾三修 · 版本号不变）

垫片修好后已能正常显示画面，本版修掉剩下的三个问题：

- **修复「游戏脚本报 default a second time」（真凶⑧）**：画面正常后，本来在 PC 上能跑的游戏报 `Exception: store.quick_menu is being given a default a second time.`。对照官方 8.6.1 `renpy/ast.py:2639` 确认：同一个变量被 default 两次时，**只 developer=True 才抛致命异常，developer=False 的正式游戏会静默跳过**——用户游戏在 PC 上正常正是因默认 developer=False，预览进程开了 developer 才暴露此错。修复：在注入 main.py 的钩子里包装 `renpy.import_all`，在加载完成后给 `Default.execute_default` 加一层，执行期间临时把 `config.developer` 当 False，行为与正式游戏完全一致。不改游戏源码、不删任何 API/功能
- **修复「竖屏里套横屏」**：预览 Activity 未锁方向，而游戏画布是 1280×720 横屏，塞进竖屏里很小很别扭。给 `PythonSDLActivity` 加 `android:screenOrientation="sensorLandscape"`，预览始终横屏、画面铺满
- **调试器 UI 重做（功能一项不删）**：从平铺按钮改为 MD3 卡片式分区——底部 sheet + 拖拽条、surfaceContainerLowest 卡片 + 描边、强调色圆点分区标题 + 状态徽章、filled/tonal/text 三级按钮分层、性能区大号 FPS 视觉锚点、日志区固定高度可滚动。保留实时日志/诊断/截图/重启/清档/性能/控制台/分享·复制·清空日志全部功能
- 版本号仍 `0.6.0`/`versionCode 32`；签名证书与前版一致可覆盖安装；DEX 与 Manifest 已验证；不推送 GitHub

## v0.6.0（renpy 顶层包 API 垫片 · 真凶⑦，版本号不变）

- **闪退链再进一步**：清理 .pyc 后抓到的最新日志显示——游戏已真正启动到 `Total time until interface ready: 1.479s`，但脚本层仍报 `AttributeError: module 'renpy' has no attribute 'Displayable'/'music'/'get_side_image'/'execute_default_statement'`，随后错误屏幕渲染再抛错 → 进程退出（表现为"启动约 1 秒后闪退"）
- **决定性证据**：报错措辞始终是 `module 'renpy'`（顶层包）而非 `module 'renpy.exports'`。官方 `minstore.py` 把共享 store 的 `renpy` 绑定为 `renpy.exports`（全部游戏 API 在此）；而用户脚本（AI 生成的 `gallery.rpy` 等）在 `init python` 顶层写了 `import renpy`，把 store 里的 `renpy` 覆盖成了顶层包——后者不含这些 API，于是连 Ren'Py 自带的 `00mixers.rpy`/`00start.rpy`/`00sideimage.rpy` 都相继 AttributeError。上一次"清 .pyc"只修好了初始绑定，防不住脚本运行时的重新污染
- **修复（不改用户脚本、不删功能）**：在注入 main.py 的 Python 钩子中给顶层 `renpy` 包安装 PEP 562 模块级 `__getattr__`，当访问的属性在顶层包不存在时按需转发到 `renpy.exports`。正常绑定（exports）不走这里，被污染（顶层包）时也能正确解析 `renpy.music`/`Displayable` 等全部 API
- 版本号仍 `0.6.0`/`versionCode 32`；DEX 已验证垫片编入；发布页同步；不推送 GitHub

## v0.6.0（renpy.exports 绑定修复 · 真凶⑥，版本号不变）

- **闪退链前进一步**：契约修完后游戏已进入脚本加载阶段（日志出现 `Screen diagonal is 5.48 inches`、`Loading script took 161 ms`），但脚本层报一串 `AttributeError: module 'renpy' has no attribute 'music'/'Displayable'/'load_module'/'list_files'/'execute_default_statement'`
- **决定性证据**：报错措辞是 `module 'renpy'` 而非 `module 'renpy.exports'`。对照官方 8.6.1 源码确认这些 API 只存在于 `renpy.exports` 包（顶层 renpy 无定义）；官方 `minstore.py:55` 用 `globals()["renpy"] = renpy.exports` 把 store.renpy 绑成 exports。现在绑定成了顶层包 → 所有游戏 API 缺失
- **根因**：SDK `renpy/` 目录残留陈旧/版本不匹配的 `.pyc` 字节码（用户反复换 APK 测试，多版本缓存叠加），导致 minstore 加载到旧代码
- **修复**：`preparePython()` 前置递归清除 `<sdkBase>/renpy/` 下所有 `.pyc`/`.pyo`/`__pycache__`（不碰 lib/python3.12 标准库），强制 CPython 从 .py 源码重编译；崩溃钩子 atexit 增加 renpy/exports 状态诊断（`renpy.__name__`/`renpy.exports.music` 等）作兜底
- 附带确认：官方 `librenpython.c` 用 `use_environment=0`，PYTHON* 环境变量本就被忽略，PYTHONOPTIMIZE=2 未生效（非本因）
- DEX 已验证；发布页同步；不推送 GitHub

## v0.6.0（RAPT 契约方法 getDPI 等 · 真凶⑤，版本号不变）

- **崩溃栈再进一步**：补 mActivity 后抓到新错误——`choose_variants()` → `android.get_dpi()`（main.py:210）→ `android/__init__.py:27` → `AttributeError: 'PythonSDLActivity' object has no attribute 'getDPI'`
- **从 Ren'Py 官方 RAPT 源码移植全套契约方法**（DeepWiki/renpy-build 的 PythonSDLActivity.java）：`getDPI()`（DisplayMetrics.densityDpi）、`getAndroidVersion()`、`getDeviceModel()`、`openUrl()`、`vibrate()`、`setWakeLock()`、`hidePresplash()`、`armOnStop()`/`finishOnStop()`，以及 `mStopDone`/`mActivityResult*` 字段。一次补齐，避免 Python -android 模块每调一个方法就 AttributeError 一次
- DEX 已验证方法存在；发布页同步；不推送 GitHub

## v0.6.0（RAPT 契约字段 mActivity · 真凶④，版本号不变）

- **决定性证据**：Python 层崩溃钩子抓到完整 traceback——`choose_variants()` → `import android` → `lib/python3.12/android/__init__.py:15` → `AttributeError: type object 'org.renpy.android.PythonSDLActivity' has no attribute 'mActivity'`。这就是从 debugger4 一路"1 秒闪退"的**真正根因**：Ren'Py 的 android 模块通过 JNI 访问 `PythonSDLActivity.mActivity/mContext` 读取设备信息（ABI/存储/版本）以决定 variant，官方 RAPT 模板必须声明这两个 public static 字段，我们此前只继承了 SDLActivity 的 `mSingleton`
- **真凶④修复**：`PythonSDLActivity` 新增 `public static PythonSDLActivity mActivity` 与 `public static Context mContext`，在 `onCreate` 最早期赋值、`onDestroy` 清空
- 至此闪退链条完全打通：JNI 签名①→main.py②→logcat 限制③→mActivity 契约④，逐一修复

## v0.6.0（Python 层崩溃捕获 · 真凶③，版本号不变）

- **背景**：22:12 真机日志证明两件事——① `game/ 内容：rpyc=6 rpy=6 文件总数=18`，游戏数据齐全，排除脚本缺失；② `退出抓取完成，匹配 0 行`，该 vivo Android 16 设备限制第三方 App 读 logcat（连自身 tag 都读不到），**此前所有 logcat 抓取方案在此设备全部失效**。而 `onDestroy` 在 1.5 秒后被调用（非 native abort），说明是 Python 脚本层异常令 `main()` 提前返回、SDL 主动 finish，Java/native 钩子都抓不到
- **真凶③修复（Python 层崩溃捕获，绕开 logcat）**：生成 main.py 时从其 `from __future__` 之后注入钩子——`sys.excepthook` 抓未捕获异常、`atexit` 记录退出、`stdout/stderr` 重定向到文件（Ren'Py bootstrap 的 `print(file=sys.stderr)` 错误不经 excepthook、SystemExit 也跳过 excepthook），全部写入 `crash-traceback.txt`，并纳入「分享日志」一起发出。另把 logcat 崩溃关键行合并进主日志、onDestroy 同步 dump 全量（兜底）
- **诊断增强**：preparePython 打印 `game/` 目录 rpyc/rpy 数量

## v0.6.0（日志修复 + 亮色调试器 + 分享，版本号不变）

- **日志改用 `logcat -f` 直接落盘**：此前 logcat 经 Java BufferedReader 中转，native/Python 瞬间崩溃时最后几行（含崩溃栈）来不及写盘；改为 logcat 进程用 `-f` 直接写文件，实时落盘，且**不做 --pid 过滤**以抓到 debuggerd 的 tombstone（native 崩溃栈）。另加双目录保底（外部 files + 内部 files），任一不可写仍有副本，日志头部写写入自检结果
- **修复假诊断**：环境变量此前从 `/proc/self/environ` 读，native `setenv()` 不写回该快照，全部显示「未设置」是假的；改为 Java 层 `ENV_CACHE` 记录实际下发给 native 的真实值，诊断面板读它
- **调试器改 MD3 亮色主题**：SURFACE 近白 / onSurface 近黑 / primaryContainer 等 MD3 亮色配色，功能一项不删（实时日志/诊断/截图/FPS 内存 CPU/清档重启/Ren'Py 控制台）
- **新增「分享日志」按钮**：用 FileProvider 把结构化日志 + logcat 原始流 + 内部保底日志一起分享出去，绕开 Android 16 无法访问其他 App `Android/data` 的限制——用户无需找目录，点一下即可导出
- 说明：用户此前发来的 18:23 日志为旧版（JNI 签名修复前）；最新「过一秒后闪退」需新日志定位

## v0.6.0（调试器 MD3 + 全进程日志捕捉，版本号不变）

- **调试器改用 Material Design 3 视觉**：底部弹层 28dp 圆角、拖拽指示条、MD3 深色色调容器配色（surfaceContainer / primaryContainer / onSurface）、20dp 药丸形 tonal/filled 按钮、排版层级（20sp 粗标题 + 14sp 分区 + 等宽日志）。仍为纯 Android View 叠加，不与 SDL 的 setContentView 冲突
- **主进程全局异常 + 日志捕捉**：新增 `AppLogger`，在 `MainActivity.onCreate` 最早期安装 Java 未捕获异常钩子 + logcat 抓取，落盘到 `Android/data/<包名>/files/app-logs/`；此前只有 :game 预览进程有日志，主界面/编译/插件/AI 崩溃无迹可寻
- **日志目录显式打印**：预览与 App 日志启动时都把完整目录/文件路径写入日志与诊断面板
- 说明：本次「过一秒后闪退」为 Ren'Py 脚本启动后的运行阶段崩溃，需新日志定位；main.py 启动脚本修复已生效（脚本确已开始执行）

## v0.6.0（调试器增强构建，版本号不变）

- **闪退真凶②（main.py 启动脚本，关键）**：真机日志抓到 `NameError: name 'renpy' is not defined` —— CPython 把 `ANDROID_PRIVATE/main.py` 当作 `__main__` **源码执行**，而上一版误把它写成一行 `renpy.py` 指针，被当表达式求值直接报错，Ren'Py 脚本从未启动。已改为把 `renpy.py`（顶层入口，末尾 `if __name__ == "__main__": main()`）**完整复制为 main.py**，与 APK 打包流程（`ApkBuilder`）一致，并清理旧 `.pyc` 缓存
- **闪退真凶①（JNI 签名，关键）**：抓到真机日志定位到 `NoSuchMethodError: HIDDeviceManager.HIDDeviceConnected` —— 内置 `librenpython.so` 是 Ren'Py 修改版 SDL3，其 `RegisterNatives` 期望 `HIDDeviceConnected` 带 14 个参数（`...IIIIZI)V`），而 Java 层按官方 SDL 3.4.23 拷贝的是 13 个参数；`System.loadLibrary` 阶段就抛异常，导致 `:game` 进程一启动即崩，此前改 CPython 环境变量全部无效。已按 so 实际签名对齐（声明 + 3 处调用）
- **UI 调整（按反馈）**：预览入口移到**编辑器界面**——点工具栏编译按钮，编译成功后弹出 M3 Expressive 选择卡（预览游戏 / 打包 APK / 稍后再说）；构建页恢复为纯打包界面
- **CPython 启动路径修复**：按 Ren'Py 官方 RAPT 契约重写 `preparePython`——`PYTHONPATH` 补全 `lib/python3.12` 标准库路径（此前漏掉导致 CPython 找不到 encodings 而 abort）、`ANDROID_ARGUMENT`/`ANDROID_PRIVATE` 指向正确目录（`main.py` 最终确认为 renpy.py 完整副本，见上方真凶②）
- **编译后选项改为弹窗**：编译完成后弹出「预览游戏 / 打包 APK」二选一对话框（确认=预览，取消行=打包/取消）；编译前自动注入调试钩子；打包页按钮文案更清晰
- **修复预览进程闪退**：定位到内置 `librenpython.so`（Ren'Py 官方 SDL 3.2.x）与 Java 层模板（SDL 3.4.23）的版本硬校验误判，导致游戏窗口一闪而过；改为信任 native 自报版本，不再因版本字符串不同拒绝启动
- **预览进程异常捕捉 + 日志系统**：新增 logcat 实时抓取（按 PID 过滤，记录 native abort / Python traceback）、Java 全局崩溃钩子、日志落盘到 `Android/data/<包名>/files/preview-logs/`，native 层闪退不再无迹可寻
- **全功能调试器面板**（预览窗口右下角「调试」按钮，可开关）：实时日志（分色/复制/清空）、环境诊断（ABI/so/SDL 版本/路径/环境变量）、截图、`FPS/内存/CPU` 监控、清档重启、Ren'Py 控制台（读 `game/debug_cmd.txt` 执行表达式）
- **预览并入编译流程**：打包页点「编译并预览 / 打包」，编译完成后弹窗二选一——预览走真实引擎独立进程 + 调试器，打包走现有 APK 构建；新增「预览调试器」开关控制是否挂载调试面板
- AI 工具 `ide_preview_game` 增加 `debug` 参数（1=带调试器，默认；0=纯净预览）

## v0.15.0

- **移除 App 内全部 WorkBuddy 相关功能**——删除 WorkBuddy 额度模式、文本指令桥、AI 助手界面替换及设置入口，AI 助手恢复为标准服务商模式（OpenAI / Claude / Gemini），插件系统的 Host 能力桥不再暴露 workbuddy.* 能力
- （UI）：**「关于」页拆分为三个独立界面**——开源许可、频道、贡献各自成为独立页面（顶部返回、大标题栏），取消原来的外层分区卡片 + 内层卡片嵌套，全部单层平铺；入口页只保留应用信息、检查更新与三个入口
- （UI）：贡献页去掉赞助者竖栏，改为单独的横向开发者卡片；应用内标志重绘为**标准大卫之星**（两个实心等边三角形叠加，中心六边形实心，保留星空渐变与入场动画）
- **在线更新改为从 GitHub Releases 拉取**——读取 HanHugo/Ren-PyndIDE 最新 Release 的版本号、Markdown 公告与 APK 直链，不再依赖旧分发接口；同时修复设置页版本号硬编码过时导致的误判
- （AI）：**修复多轮对话「失忆」**——同一会话的历史问答会回灌给模型，支持「继续」「把它改成蓝色」等上下文指代；修复系统提示词里的翻译函数字面量泄漏；认证失败/额度不足/UA 被拒时给出「去配置」入口；修复搜索结果跳转错位

## v0.13.0

- 指令块在流式输出时实时剥离，不会把协议原文显示给你；支持一次多工具、rpy 多行 content、非法指令容错，工具结果回灌给模型形成多轮闭环

## v0.12.0

- **分享 zip 导入插件**——其他 App 把 zip 分享到 Ren'PyndIDE 时自动识别：插件包（含 manifest.json）走插件导入，Cubism 包走 Live2D 导入

## v0.11.1

- 首页快捷卡片统一尺寸；「关于」重构为独立页面并拆分为开源许可 / 频道 / 贡献三大分区——Telegram 频道与 QQ 群（860798476）一键加入，贡献含开发者与赞助者两竖栏，内嵌微信赞赏码与爱发电赞助入口，全部界面展示不用弹窗

## v0.11.0

- 插件系统升格为"真代码"——新增两类插件：**Java 脚本插件**（内置 BeanShell 引擎，手机上直接写 Java 语法 main.java，反射注入宿主 API、事件回调、热重载）与 **DEX 界面插件**（原生 Compose 编写界面编译成 dex 动态加载，高自由度组装界面、调用底层能力）

## v0.10.0

- 加入 Shizuku 支持——设置页可查看授权状态并一键授权，Host 桥新增 shizuku_status / shizuku_command 能力（未安装/未授权优雅降级，不影响内置终端与编译）

## v0.9.2

- 插件可调用底层功能——Host 能力桥让 ai_tool 脚本通过 context["host"].call() 调用 App 原生能力：版本/架构、SDK/引擎/工具链/Termux 状态、项目与文件读写、编译、打包 APK、签名密钥列表、SDK 安装、Termux 命令、AI 调用、消息/分享；权限逐项声明、路径白名单防穿越

## v0.9.1

- 插件界面重做——修复卡片布局重叠，颜色改用主题色角色（适配深色/动态取色），官方筛选芯片、规范化顶栏与操作菜单、卡片错峰入场动效；编辑器表单分组

## v0.6.0

- **真实游戏画面预览（实验版）**——新增独立 `:game` 进程跑真正的 Ren'Py 引擎（`librenpython.so` 内的 `SDL_main` + SDL3 + CPython 3.12），把游戏画面渲染到 Activity 的 SurfaceView，可点击/选择/看动画转场，是 100% 真实游戏画面而非示意图
- （AI）：新增 `ide_preview_game`——写完/改完脚本说「预览游戏/跑起来看看」时，自动编译后在独立进程启动游戏窗口；提示词同步更新
- （native）：引入 SDL3 官方 Java 层（SDLActivity/SDLSurface/SDLControllerManager/HIDDeviceManager 等 11 类），新增 `org.renpy.android.PythonSDLActivity`（override getLibraries/getMainSharedObject，实现 `preparePython()` 设置 ANDROID_PRIVATE/PUBLIC/PYTHONHOME 等环境变量）；Manifest 声明 `:game` 进程隔离图形栈
- （合规）：SDL3 Java 层遵循 SDL 的 zlib 许可证
- （验证）：编译通过、DEX/Manifest/签名静态验证通过；**真机渲染与触摸需实测**，仅 arm64 设备可用——这是首个未能在本环境做运行时验证的版本

## v0.5.9

- **节点式可视化脚本内核**——移植 [NeMoWister RenPy Visual Editor](https://github.com/NeMoWister/RenPy-Visual-Editor)（MIT）的纯逻辑 core，剥离 PyQt6 UI 层，保留 14 个核心模块（models/code_generator/rpy_script_import 等）打进 assets，用内置 CPython 独立进程执行，零联网、零 pip、不依赖 Termux
- （AI）：**新增 3 个原生工具**——ide_visual_gen（场景→节点结构生成 .rpy，自带角色定义/对白/菜单/跳转/背景/立绘/音乐，支持中文节点别名）、ide_visual_parse（.rpy 解析成节点 JSON 含识别率/未识别行/缺失资源）、ide_visual_info（查内核状态与节点类型）；生成结果支持直接写文件或仅返回文本
- （解析）：复合精灵（sprites.rpy）与 layeredimage 解析能力一并接入；生成脚本的俄语注释已英文化
- （合规）：保留 NeMoWister 原始 MIT 许可证文件（assets/nvcore/core/LICENSE.NeMoWister）

## v0.5.8

- **游戏 Debug / Release 双模式**——打包页可切换。Debug 包内置调试目录能力，AI 用 ide_game_debug_write 直接把脚本写进游戏私有 game 文件夹，改 bug 不用重新打包、游戏下次启动即生效；Release 为标准正式包
- （修复）：**AI 思考时思考卡点不动、列表滑不动**——自动滚动不再每 0.5 秒抢手势，手指按住列表时暂停跟随；思考卡整卡可点，正文手势隔离
- （修复）：**已打包却显示「尚未打包」**——打包卡与主动展示卡统一去重，展示卡继承已有 APK 信息，不再抹掉安装按钮
- （修复）：**AI 总改包名**——打包一律读项目已保存配置、不接受包名参数，提示词加「包名铁律」，只有你明确要求才会改
- **长消息自动转 TXT**——发送 ≥500 字时自动存成 TXT 附件发给 AI，正文只留一句引导语

## v0.5.7

- **应用内可交互 WebView 浏览器**——AI 用 ide_webview 打开网址给你看、你能亲自点击/登录/填表/滚动，也能从 AI 面板顶部按钮自己开浏览器输入任意网址；支持前进/后退/刷新/外部打开，聊天里的链接可「应用内打开」
- （修复）：**思考卡点击范围太小、偶尔没反应**——折叠时整卡都能点展开，展开后由加高的标题行负责折叠，正文不再误触
- （修复）：**AI 发不出游戏卡片**——主动要卡片时刷新显示不再被去重吞掉；同时过滤掉回灌给模型的内部字段，AI 不再复述乱码
- （优化）：**AI 提速 + 学会写 screen**——精简系统提示词、加入「先动手后说话/一次到位/少废话」效率铁律，并补充 Ren'Py screen 界面语法要点，AI 不再说「不会写 screen」

## v0.5.6

- **游戏卡片升级 + AI 可主动发**——卡片显示图标、名称、版本号、**包名**；你说「给我游戏卡片/游戏叫什么/包名多少」AI 随时可发，未打包也显示信息
- **AI 可修改游戏配置**——改名称、版本号、包名、图标、加载图；图标可直接用你发的图片，一句「把这张图设为图标」即可
- **AI 写 HTML 生成图片**——AI 直接写 HTML+CSS（渐变/阴影/圆角/排版/表格/SVG），App 用 WebView 渲染成 PNG 存进项目，做背景图/标题图/海报/图标；另有 Canvas 绘图与 Python+Pillow 两种模式
- **AI 音频生成**——音符序列合成 BGM/音效（无需联网），或用开源 espeak-ng/Piper 把文字转语音做角色配音
- **AI 联网浏览器**——可联网搜索资料（拿标题/链接/摘要）、打开具体网址读正文；查 Ren'Py 官方文档、确认最新事实不用再靠记忆

## v0.5.5

- （修复）：**打包不再沿用上一个游戏的图标/加载图**——切换项目时重新读取当前项目的打包配置，未选图标回退默认图标
- （修复）：**AI 未输出完退出界面不再丢内容**——离开项目时自动把已生成的正文/思考落盘，重进可恢复
- **AI 直接发送可安装的游戏卡片**——打包成功后对话里出现游戏卡片（图标/名称/版本/大小），点安装直接装、点分享发给别人；打包前会提示「请耐心等待大约 30 秒」
- **过长消息截断显示**——AI 或你发的超长内容在气泡里显示摘要，点「全文」图标打开完整阅读，可一键复制
- （修复）：**引用/回复不再失灵**——改为常驻按钮，不再依赖会被文字选择吞掉的长按手势；图片、历史消息同样可引用
- **.keystore 密钥库专用查看**——不再当纯文本打开（避免乱码），改为显示格式/大小/SHA-256/别名与证书信息

## v0.5.4

- （修复）：**彻底删除与正文重复的完成卡片**——不再生成任何回显卡片，思考卡一律保留
- （修复）：**思考卡点击无反应**——折叠点击改绑到标题行，不再被展开后的正文滚动/文字选择手势吞掉
- **AI 可读取/重命名你发的图片音频并放入项目**——新增 ide_list_attachments / ide_import_attachment：AI 能拿到你本轮发的素材，重命名后复制进游戏工程（如 game/images、game/audio）
- **提示词与默认技能升级**——AI 更熟练使用终端（ls/find/grep/python3、绝对路径、&& 串联）与各类工具，报错自动换参重试

## v0.5.3

- （修复）：**删掉与正文内容完全重复的完成卡片**——思考卡保留；DONE 卡不再回显正文全文，只在有改动文件时给一句简短提示
- **AI 输出表格可全屏查看、可下载**——表格右上角新增全屏与下载按钮，导出 CSV；全屏页可放大查看任意行列
- **输入框附件显示缩略图**——待发送的图片直接显示缩略图，支持一次选多张；发送后的图片/音频仍可点开原图/播放器
- （修复）：**引用与回复**——引用图片消息会带上「图片：文件名」标记，二次引用保留原引用来源；历史消息引用同样可用
- **AI 获得原生 IDE 工具**——默认即可直接创建/完整改写/删除 rpy 脚本、列目录、编译项目、查看编译/打包日志、打包 APK、执行终端命令，无需再手动加载工具组逐条微改
- **AI 更智能、输出更直观**——系统提示词强化富文本输出规范（加粗结论/列表步骤/表格对比/代码块/引用块），改完脚本会自行编译验证、遇错查日志自修复

## v0.5.2

- （修复）：**修复 AI 正文与思考卡内容完全重复**——去重改为覆盖全部轮次，短文本「完全相同」也判重，并清理跨轮重复的正文气泡
- **附件可预览**——已发送的图片显示缩略图、音频显示播放条，点击打开全屏卡片看原图 / 播放音频；附件落盘保存，重启 App 仍可预览
- **引用与回复**——长按消息新增「回复」按钮，自动带上「回复 你 / AI：…」的来源引用
- **提问支持自定义回答**——AI 让你在多个方案中做选择时，除选项外新增常驻输入框，可直接填写自己的答案

## v0.5.1

- **AI 助手支持上传附件**——输入框新增附件按钮，可选图片 / 音频 / 任意文件（多选）；图片自动压缩降采样，文本文件提取正文、二进制文件按类型标注；OpenAI / Claude / Gemini 三协议分别编码为多模态消息（image_url / input_audio / inline_data），可单独发送附件或配合文字说明
- （修复）：**修复多次对话后 AI 回答粘在一起**——轮次号改为跨会话全局唯一，新建对话不再与上一轮的气泡错位合并
