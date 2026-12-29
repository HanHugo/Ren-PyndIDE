# Ren'PyndIDE 微内核架构与扩展体系契约

> 状态：设计基线 v1（2026-12-29，负责人已拍板方向）
> 适用范围：`refactor/microkernel` 分支及后续重构。本文档是模块边界与接口约束的**唯一真源**，与代码冲突时以修正代码回归本契约优先。

---

## 1. 总体原则

1. **内核极小，业务外置**：内核只负责模块注册/生命周期、服务接口查找、类型化事件分发、敏感操作审批闸口（ToolGateway）、结构化诊断日志（DiagnosticBus）。内核不包含具体业务实现（不识编辑器、不识 RAPT、不识 LLM）。
2. **AI 只是挂载在内核上的一个普通模块**：不配 API Key、不启用 AI 时，项目管理、编辑、Ren’Py 扩展安装、预览、打包全部 100% 可用。
3. **扩展服务 Ren’Py，不再服务 Android 插件宿主**：彻底废弃旧代码插件体系（BeanShell Java、DEX、Python `tool.py` AI 工具插件、插件主题/片段）。第三方能安装的只有 **Ren’Py 原生扩展**（`.rpy` / 纯 Python / 资源文件），装入项目 `game/` 空间由 Ren’Py 引擎加载，不获得 Android 应用层特权。
4. **先包级解耦，后拆 Gradle 子模块**：先在 `com.renpy.mobile.core.*` 与 `feature.*` 包边界内跑稳并用自动化依赖测试锁住边界，再物理拆分为 `core-kernel` 等 Gradle 模块。

---

## 2. 进程拓扑（隔离故障，不滥用跨进程 IPC）

| 进程 | 承载内容 | 隔离目的与约束 |
| --- | --- | --- |
| 默认主进程 | IDE UI、微内核 Core、内部模块运行时、AI 会话编排 | 不含第三方脚本解释执行；不把 Python/DEX 插件代码直接 `source` 进主进程 |
| `:game`（沿用现有进程名） | `PythonSDLActivity` + `librenpython.so`（Ren’Py/SDL 游戏预览与调试） | 脚本死循环/原生崩溃不带走编辑器；预览退出必须彻底结束进程并回收，禁止留脏状态 |
| `:compiler`（沿用现有进程名） | 脚本编译（`CompileService`）、RAPT 打包流水线 | 重 CPU/IO 隔离、可取消、超时可控、打包内容白名单过滤 |

- 跨进程通信用显式请求/响应协议（带 `sessionId`、超时与进程存活校验），**禁止依赖跨进程 SharedPreferences 即时同步碰运气**。
- 主进程内的服务调用一律走 Kotlin 强类型接口，不为微内核概念生搬不必要的 Binder IPC。

---

## 3. 内核 Core 的五个组成（包 `com.renpy.mobile.core.kernel`）

### 3.1 `ModuleRegistry` 与 `IdeModule`
内部官方模块（非第三方插件）统一实现：

```kotlin
data class ModuleDescriptor(
    val id: String,                 // 例："project", "editor", "engine", "build", "extension", "ai"
    val version: Int,               // 模块契约版本
    val dependencies: Set<String> = emptySet(),
    val capabilities: Set<String> = emptySet(),
)

interface IdeModule {
    val descriptor: ModuleDescriptor
    fun onLoad(context: KernelContext)
    fun onUnload() {}
}
```

- **模块实现类之间禁止直接 import 具体实现**（`ModuleArchTest` 扫描 class 文件/源码 import 强制校验）。
- UI 与模块之间只传递状态快照（StateFlow）与命令调用，不在 Composable 函数里直接拼 shell 或硬编码改 SDK 文件。

### 3.2 `ServiceHub`（内核能力接口）
模块间只通过接口获取能力，接口下沉到 `core/service`：

- **`IProjectService`**：项目模型、文件读写、目录树、全文搜索、快照与回滚。
  - 所有写盘走「写临时文件 → fsync → 原子 rename」，禁止半截读取磁盘再拼内存写回。
  - 文件内容统一 UTF-8（导入/外部读取时识别 BOM 与 GBK 并显式转换记录）。
  - 发出文件变更事件（标记来源 `USER` / `AI` / `EXTERNAL`），避免 AI 或终端改盘后编辑器拿旧缓存覆盖。
  - **唯一增量索引**：`label` / `screen` / `image` / `define` 变量 / `translate` 翻译表全项目只建一份索引，供编辑器补全、大纲、扩展冲突检测和 AI 工具共用。
- **`IEngineService`**：SDK 组件状态、脚本编译、启动预览会话（结构化 `PreviewConfig`，不定义未实现的假参数）。
- **`IBuildService`**：RAPT 打包流水线（分阶段任务、进度/日志事件流、打包白名单过滤、签名配置引用对象、产物校验）。
- **`IExtensionService`**：扩展索引、体检、安装、冲突查询、启用/停用、卸载、运行时支持包依赖管理。
- **`IAiService`**：对话与模型 Provider 管理，底层工具调用全部委托给上述 Service，不维护第二套平行文件系统。

### 3.3 `EventBus`（类型化事件）
- 强类型 sealed class / data class 事件，例如：
  - `ProjectFileChanged(projectId, relativePath, origin)`
  - `IndexUpdated(projectId)`
  - `PreviewStateChanged(state, exitCode, logFile)`
  - `BuildStageChanged(buildId, stage, percent, message)`
- 模块内部UI订阅自己的 `StateFlow`；跨模块联动订阅 `EventBus`。禁止用全局可变单例字段当通信总线。

### 3.4 `ToolGateway`（唯一权限与审批闸口）
所有跨信任边界的敏感动作（写/删/重命名文件、执行终端命令、修改签名配置、触发打包安装、抓取网页）必须走同一个入口：

1. **策略检查**：路径 canonical 必须在允许根目录内（默认仅当前项目根）；动作属于当前调用方声明能力集。
2. **审批确认**：向用户展示结构化 Diff 或完整命令内容；高危动作默认每次询问，仅「本次会话同类型低风险写」可记忆授权。
3. **执行前保护**：修改已有文件/批量删除前自动打本地快照（可一键回滚）。
4. **超时与审计**：所有外部进程调用强制有效 `timeoutMs`（必须被实现读取生效）；记录调用方、参数摘要、结果码、快照 ID（绝不记录 keystore 密码、API Key 明文）。

### 3.5 `DiagnosticBus`（诊断日志）
- 结构化条目：时间、级别、模块 tag、事件码、消息、耗时、异常堆栈、项目/会话 ID。
- 支持一键导出本地诊断 zip；导出前对 API Key、keystore 口令、token 做正则脱敏。

---

## 4. Shizuku 边界（保留但严格收窄）

Shizuku 在微内核中不是插件特权通道，只属于一个系统级增强能力：**打包后可选的 APK 静默安装**。

- 唯一实现类：`com.renpy.mobile.installer.SilentInstaller`。
- 只提供：状态查询、请求授权、偏好开关（默认关闭）、`installApk(context, path, onError)`。
- 内部 `newRemoteProcess` 声明为 `private`，**不对外暴露任何通用 shell 执行函数**。
- 静默安装使用直接 argv `["pm", "install", "-r", apkPath]`（不经 `sh -c` 拼接路径），同时并发读取 stdout/stderr 防管道阻塞，120 秒超时强制销毁。
- 未开启开关、未安装/未授权 Shizuku、静默安装返回非 Success，全部自动回退系统安装 Intent。
- Manifest 保留官方要求的 `ShizukuProvider` 及其 `INTERACT_ACROSS_USERS_FULL` 保护属性（这是 Shizuku 官方 binder 握手的安全配置），移除一切「读取其他 App 私有目录（MMKV 等）」的代码与文案。

---

## 5. Ren’Py 原生「扩展」体系（`IExtensionService` / `ExtensionService`）

### 5.1 扩展包规范（`renpy-ext.json` + 内容目录）
兼容两类来源：
1. **社区原始 `.rpy`/zip 包**：没有 `renpy-ext.json` 也能导入，IDE 自动扫描生成临时清单并让用户确认。
2. **标准扩展包**（推荐发布到精选市场）：zip 内可带 `renpy-ext.json`：

```json
{
  "formatVersion": 1,
  "id": "community.dialogue_frame",
  "name": "简约对话外框",
  "version": "1.2.0",
  "renpyMinVersion": "8.0.0",
  "category": "ui",
  "entryRoot": "game",
  "requiresRuntime": [],
  "permissionsHint": ["network"]
}
```

### 5.2 安装流水线（六步，全部可回滚）
1. **来源读取**：本地 zip / 本地文件夹 / 单个 `.rpy` / 直链 URL / 精选市场（GitHub `index.json`）。
2. **归位与防逃逸**：
   - 拒绝 zip 路径含 `..`、绝对路径、符号链接条目（zip bomb 大小/条目数上限保护）。
   - 自动探测压缩包真实内容根：优先找内含 `.rpy` 的 `game/` 目录（支持 `xxx-master/game/...` 多套一层的情况），把 `game/` 下内容映射到项目 `<project>/game/`；无 `game/` 目录但含 `.rpy` 时映射到 `game/` 根（或扩展子目录，按体检提示选择）。
   - `.rpy` 编码检测：UTF-8 无 BOM 原样保留；BOM / GBK / GB18030 自动转 UTF-8 并记入安装报告。
3. **静态体检（只分析不执行）**：
   - 提取 `label` / `screen` / `image` / `define` / `default` / `init` 优先级清单。
   - 危险 Python 调用静态提示（`os.system`、`subprocess`、`shutil.rmtree`、外部绝对路径写入等）。
   - **原生二进制拦截**：扫描 `.so` / `.pyd` / `.dll` / `.dylib`；非 Android arm64 ELF（或 Windows/macOS 二进制）直接标红警告「手机 arm64 不可加载」并默认阻止安装（允许用户在知情后仅安装纯 `.rpy` 部分）。
   - 依赖检查：`requiresRuntime` 在运行时支持包列表中是否已具备，缺失则引导一键补齐。
4. **冲突检测**：与 `IProjectService` 索引及已启用扩展索引比对：同名 `screen`/`label`/`define` 冲突、目标文件路径覆盖、安装顺序覆盖优先级；向用户展示中文可读结论后再确认。
5. **落盘与备份**：对每个将被覆盖的原有文件先做字节级备份；写入项目 `game/` 对应位置；写入扩展台账 `<project>/.renpyndide/extensions/<ext-id>/manifest-state.json`（记录每个安装文件路径、SHA-256、备份路径、来源版本、启用状态）。
6. **停用与卸载**：
   - **停用**：将该扩展文件移动到 `<project>/.renpyndide/extensions-disabled/<ext-id>/`（保留相对目录结构），Ren’Py 不扫描即失效；启用时移回。
   - **卸载**：仅删除台账中且当前 SHA-256 未被人为改动的文件（被人改过的先弹窗询问）；删除前从备份恢复原文件；最后清理空目录和台账。绝不按目录粗暴通配删除。

### 5.3 运行时支持包（高级扩展底座）
- 面向需要非纯 Python 能力的扩展（例如特定原生滤镜、Live2D Cubism 支持等），由 **IDE 官方统一编译**为 Android arm64 的 Ren’Py/CPython 可加载组件（Python C 扩展 `.so` 或 Ren’Py Python 包），放入引擎专用搜索目录。
- 第三方扩展只能声明依赖某个运行时包 ID 和最低版本，**不能自带未经官方编译的桌面二进制混进 Android 运行**。
- 运行时包与微内核无 UI 耦合，由 `IEngineService` 管理其安装目录与版本清单。

---

## 6. 交互、引导与 UI 契约（重构目标）

- **主导航**：底部 5 个入口 —— `项目`（文件树/搜索/快照历史）、`编辑`（编辑器/大纲/真工具栏）、`扩展`（Ren’Py 扩展市场与已安装）、`打包`（RAPT 配置与构建任务）、`设置`（SDK、签名、AI 服务商、Shizuku 静默安装、诊断日志）。
- **全局运行入口**：顶栏固定「预览」按钮 + 模式下拉（普通预览 / 调试预览 / 清档预览）；清档必须先弹二次确认。
- **AI 面板**：右侧抽屉或半屏面板，工具审批卡片在会话内直接展示 Diff 与「允许一次 / 拒绝」按钮；不抢主导航。
- **编辑器**：撤销/重做、缩进/反缩进、搜索替换、跳行、语法检查全部真实现（禁再出现 `onClick = onDismiss`）；提供 `label` 补全、跳定义、文件大纲（基于 `IProjectService` 共享索引）；外部改动弹非阻断条提示。
- **引导（SetupWizard）**：首启可浏览和编辑，不强制下载 329 MB。
  - 必装项只有引擎核心 SDK（约 164 MB），提供官方源/国内镜像测速切换、断点续传与本地离线 zip 导入，并允许非破坏性跳过下载先进界面。
  - RAPT（约 72 MB）推迟到首次点「打包 APK」时按需下载。
  - 93 MB 原生调试符号包从默认下载项移除（仅高级开发者手动可选）。
  - 删除插件、Shizuku 私有目录提权、Live2D 强制配置等首启引导步骤；AI Key 推迟到首次使用 AI 时引导并支持「测试连接」。

---

## 7. 迁移里程碑与当前状态

| 里程碑 | 内容 | 状态（2026-12-29） |
| --- | --- | --- |
| M0 | 本地分支 `refactor/microkernel`、Wrapper 与条件本地签名保留、版本号回到 0.6.0/32 待定版 | ✅ 本地完成（不 push） |
| M1 | 切除旧插件体系（`bsh/` 50,777 行、`plugin/`、插件 UI 三件套、`DevDocData`、Python `tool.py` 插件与 `host_request.json` 桥、`dalvik-dx`）；Shizuku 收窄为 `SilentInstaller` 并支持三处安装入口；首启一次性清理旧 `filesDir/plugins` | ✅ 本地提交完成，`assembleDebug` 编译验证通过 |
| M2 | 落地 `core/kernel`（ServiceHub、EventBus、ModuleRegistry 拓扑/回滚、ToolGateway 审批/超时/快照闸口、DiagnosticBus 脱敏导出）与 `LocalFileSnapshotter`、`ProjectFileStore`（原子写/乐观锁/UTF-8+GBK 编码归一），14 项纯 JVM 单测全绿；下一步把现有编辑器/终端/AI 接线到这些内核服务 | ✅ 内核核心层已提交本地，单测与打包全绿；业务模块迁移接线进行中 |
| M3 | 实现 `ExtensionService` 与「扩展」页（导入/市场/体检/冲突/启停/卸载）+ 首批 10~20 个实机验证的纯 `.rpy` 社区扩展清单 | 待开工 |
| M4 | 引擎预览与 RAPT 打包收口进 `IEngineService`/`IBuildService` 并修安全隔离；主导航、编辑器真交互、SetupWizard 按需下载与亮色 UI 重构；AI 全工具走 ToolGateway | 待开工 |

> 所有里程碑在本地验证编译与测试后向负责人汇报；未经明确许可，不 push 远端、不修改 Release、不发布新版本。

### M3 已落地（本地验证通过，未发版）
- 纯 JVM 扩展核心 `core/extension/`：`JsonLite`、`ExtModels`（`renpy-ext.json` / 台账 / 报告）、`ExtPackageReader`（zip-slip 内存免疫、10k 条目/25MB 单文件/100MB 总解压上限、散装脚本落 `game/extensions/<id>/`、`.py`/`.rpy` 统一转码 UTF-8、中文文件名确定性哈希 id）、`ExtLinter`（label/screen 重复冲突排除同路径覆盖、危险 Python 调用静态告警不执行代码、运行时缺失与二进制识别）、`ExtStore`（字节级覆盖备份、失败逆序回滚、启停通过移动到 `.renpyndide/extensions-disabled/` 实现、卸载校验外部改动并按需确认强制、绝不按目录通配乱删）。
- 市场索引 `ExtMarket`：真实拉取用户配置的 GitHub `index.json`（支持 `owner/repo[@branch]` 简写），条目 id 与 http(s) URL 严格校验、下载包 SHA-256 强制核对；不内置任何虚构扩展数据。
- Android 服务 `extension/ExtensionService.kt` 与 M3 Expressive 页面 `ui/ExtensionsScreen.kt`（设计简报 `docs/ui-extensions-m3e-brief.md`，安装 `material-3-expressive` skill 制定）：已安装/精选与导入双视图、SAF `.zip`/`.rpy` 导入、URL 下载安装、安装前体检 `ModalBottomSheet`（冲突/缺运行时禁装、二进制需显式勾选仅装纯脚本、覆盖与静态风险透明展示）、防误删卸载确认。
- 入口：欢迎页「扩展」卡片（替换原先只打开第一个项目的误导性「打开」卡）与编辑器扳手菜单「Ren’Py 扩展」（原 5 个 `onClick=onDismiss` 假菜单项已删除）；`MainActivity` 路由 `Stage.EXTENSIONS`（返回栈保留项目上下文）。M4 将其并入底部 5 目的地主导航。
- 验证：37 个 JVM 单测全绿（0 失败 0 错误）+ `assembleDebug` BUILD SUCCESSFUL（`/var/tmp/renpy-m1-verify`）。


---

## M4 微内核运行时、全局导航与原生扩展安全收口（2026-12-29，`refactor/microkernel` 本地分支）

### 微内核运行时落地
- `core/kernel/IdeKernel.kt` 组装 `ServiceHub` + `DiagnosticBus`（2000 条环形）+ `EventBus`（订阅者异常隔离写诊断）+ `ToolGateway`（支持运行时替换 approver）+ `ModuleRegistry`。内置官方模块 `core.storage`（注册 `ProjectFileStoreFactory`）与 `extension.catalog`（依赖 `core.storage`，注册 `ExtensionStoreFactory`）。
- Android 进程级持有 `com.renpy.mobile.kernel.RenPyKernel`（`Application` 上下文初始化，`MainActivity.onCreate` 调 `init`）。`ExtensionService` 的 `ExtStore` 改由内核 `ServiceHub` 工厂创建；扩展安装/启停/卸载通过内核广播 `ExtensionLifecycleEvent`，编辑器订阅事件后自动刷新项目文件树（卸载扩展移动走的文件即时从树消失）。微内核模块指随 App 编译的官方内部模块，区别于已删除的第三方 Android 代码插件。

### 全局 5 目的地与 AI 抽屉（M3 Expressive）
- 底部 5 目的地：项目 / 编辑 / 扩展 / 打包 / 设置（`IdeGlobalChrome.kt`，`NavigationBar` 标签全显，重选当前项滚回顶，各 tab 状态用 `SaveableStateProvider` 保留，不横滑切主页）。编辑/打包 tab 无当前项目时显示项目选择兜底而非弹回。
- 顶栏全局「预览」走 `EngineBridge.compile` → `PreviewLauncher.launch`；AI 助手从左侧抽屉移入右侧宽屏抽屉（宽 44% 上限 460dp）/ 窄屏半屏抽屉（高 64%），关闭时仅位移动画隐藏不销毁组合，保留对话状态。`Toolbar` 原 5 个假菜单项已删，手册移入真实快捷菜单。

### 首启引导与 i18n 去假
- 首启门禁只要求核心 `sdk`（164MB），`rapt`（打包用）与 `native`（调试符号，全项目零业务引用）改为可稍后在设置 → SDK 管理按需下载；缺 RAPT 打包时报错明确指引下载位置。
- `assets/translations/source_keys.json` 由源码扫描器生成（1093 个真实 `t()`/`tr()` 首参字面量 key）。`Strings.sourceEntryCount()` 返回真实分母，`coverageOf` 只计命中源码 key 的非空条目（排除过期死 key），英文包不再显示假 100%（约 68%）；导出语言模板用 `fullSourceTemplate()`（简中模式下不再导出空 `{}`）。

### 安全与预览收口（`57bb59f`）
- 构建期 debug 模式注入的 `DebugGameProvider` 强制校验调用方 UID 包名（仅 `com.renpy.mobile`），`createDocument`/`renameDocument` 校验 displayName 与 canonical 父目录。
- 发行 distribution 组装过滤预览调试后门文件（`debug_console.rpy/.rpyc`、`debug_cmd.txt`、`debug_out.txt`）与 `__pycache__`；预览启动前保证钩子 `.rpyc` 已编译，`debug=false` 清理残留钩子。
- `ActionType.CHANGE_BUILD_MODE` 非记忆审批；AI 文件工具通过 `AiPathPolicy` 禁读密钥与 `android-build.json`、禁直写配置绕过审批、有界读取防 OOM；`ApkAssets` 使用 `JsonLite` 编解码配置。
- 支持外部「分享/打开」非 Cubism 扩展 zip 或 `.rpy` 直接进入扩展页安装预览流程。

- 补充（`71398eb`）：`EngineBridge.sdkBase` 通过 `SdkLocator` 校验完整 SDK 结构（`renpy.py`+`renpy/`+`lib/python3.12/encodings`）并缓存 30s，避免主线程全量遍历；`WebViewPanel` 禁混合内容与 `file:`/`javascript:`/`data:` 协议（`WebUrlPolicy`）；AI HTML 画图等待字体/图片真实就绪后截图并只输出相对 `game/` 的引用路径。当前 HEAD `71398eb` 全量 `--rerun-tasks` 89/89 任务执行通过，46 个 JVM 单测全绿。

## 10. M4-C 微内核收口：进程监管、预览生命周期、签名私有存储与云保险箱

### 10.1 编辑器与文件一致性
- `EditorScreen` 一次性在 IO 线程读完整文本字节（上限 16MB，超限明确拒绝编辑），`baseHash` 与内容来自同一字节数组；保存直接走 `ProjectFileStore.writeUtf8(file, content, expectedHash)` 乐观锁原子替换（删除旧的「内存前缀+磁盘尾部」拼接）。
- `core/project/FileSyncPolicy`：每 3.5s 检查已打开标签磁盘哈希——干净标签外部改动自动重载（回写前二次复核未变脏），脏标签只记一次警告日志并在保存冲突时弹对话框选择。

### 10.2 编译外部进程树与 ProcessRunner 修复
- `core/kernel/ProcessPidRegistry` 持久化 `"pid starttime"`（解析 `/proc/<pid>/stat` 第 22 字段 starttime 防 PID 复用误杀，忽略 Z/X 僵尸态）；`CompileService.start/cancel` 先调 `cancelExternalTree` 清理旧 `app_process` 树，超时也由 `EngineBridge.compile` 调 `cancelExternalTree` 并响应 `CancellationException`。
- 反射取 PID 必须通过公开接口类 `Process::class.java.getMethod("pid")`（`ProcessImpl` 类 package-private，`p.javaClass.getMethod` 会抛 `IllegalAccessException`）。
- `ProcessRunner.drain` 用纯字节数组切分完整 UTF-8 边界（`carry` 保存不完整尾字节），不再复用固定 8192 CharBuffer，避免 BufferOverflow 退出读线程关闭管道导致子进程 SIGPIPE（exit 141）与中段输出丢失。

### 10.3 `:game` 预览进程与跨进程调试偏好
- `PreviewLauncher.launch` 启动前先清理仍在后台的 `:game` 进程（`ActivityManager.runningAppProcesses` 找本包 `:game` PID 后 kill），保证新预览一定在干净解释器里启动。
- `PythonSDLActivity.onDestroy` 在 `isFinishing()` 时 `killProcess` 结束进程（配置变化不杀）；`PreviewDebugger.restart` 改用 `AlarmManager` 非精确闹钟（350ms，无需精确闹钟权限）把重启 PendingIntent 交给 system_server 后再 `finish()`+自杀，消除先 startActivity 后 killProcess 的重启丢失竞态。
- `DebuggerPrefs` 单写入者模型：仅主进程 `SharedPreferences.commit()` 写，`:game` 读进程通过 `SharedPrefsXmlCodec` 直读磁盘 XML 并按 `(mtime, length)` 缓存（SharedPreferences 跨进程内存快照永不刷新问题彻底消除）。

### 10.4 签名私钥私有存储与端到端加密云保险箱
- `SigningKeys`：主目录改为 App 私有 `filesDir/signing/`（目录 0700、文件 0600），同 UID 内嵌 Termux/Python/keytool 可直接读取；历史 `Documents/RenPyndIDE/signing/` 文件自动非破坏性复制迁入（保留公共原件）。`defaultKeystorePath(context)` 返回私有路径。
- `KeyStorePasswordCipher`：Android Keystore AES-256-GCM 主密钥加密口令（IV||密文+tag Base64）。`ApkAssets.save` 通过 `BuildConfigCodec` 只写 `storePasswordEnc`/`keyPasswordEnc` 到 `android-build.json`（原子替换，零明文口令），旧明文配置读取后下次保存自动迁移为密文。
- `VaultCrypto`（纯 JVM）：PBKDF2-HmacSHA256（200k 迭代）+ AES-256-GCM 端到端加密，外层信封不含文件名/别名/口令明文；错口令 GCM tag 校验抛 `SecurityException`。
- `GitHubVaultApi`（纯 JVM，基址可注入）：OAuth Device Flow 登录 + PAT 校验 + 私有保险箱仓创建/复用（**强校验 `private == true`，公开仓直接抛异常拒传**）+ Contents 文件上传（自动带 sha 更新）/列表/下载。
- `VaultService`：GitHub token 用 Keystore 加密存私有 prefs；`backupLocalKeystores` 打包私有目录全部密钥加密上传至 `vault/renpy-signing-bundle.vault.json`；`restoreKeystores` 非破坏性恢复（同名同字节跳过，同名不同字节改名 `_restoredN` 绝不覆盖本地原文件）。
- 设置页新增「GitHub 与密钥保险箱」入口与 `GitHubVaultDialog`（支持 PAT 立即可用登录 + OAuth Device Flow（填 Client ID 后浏览器授权）+ 加密备份/二次确认恢复）。
- 扩展市场默认官方精选索引：`https://raw.githubusercontent.com/HanHugo/Ren-PyndIDE-extensions/main/index.json`（公开仓 `HanHugo/Ren-PyndIDE-extensions`，只放经审核的真实索引，默认空列表不造假数据；显式清空地址回到纯本地模式）。

### 10.5 RAPT 打包进程监管与并发互斥
- `core/kernel/SupervisedProcessRunner.kt` 统一监管内嵌 Termux `bash` → Python/Gradle 整棵子进程树：`ProcessCancelToken` 异步执行杀树回调（`killRecordedTree` + `destroyForcibly`），默认硬超时 25 分钟，PID + `/proc` starttime 落盘到 `package-build.pid` 支持进程重启后清理孤儿。
- `ActiveBuildRegistry` 提供打包互斥；`ApkBuilder.uiBuildScope`（`SupervisorJob`）脱离 Compose 组合生命周期，切底部 tab 不再误取消或遗弃打包；`CancellationException` 杀树后重抛不再被当成普通业务失败吞掉；`BuildScreen` 提供「取消打包」真实按钮。

### 10.6 编辑器查找/替换/跳行与日志真定位
- 纯 JVM `core/project/EditorSearchEngine.kt`（UTF-16 Char 偏移，与 `TextRange` 一致）：非重叠匹配（上限 2 万）、循环上下一个、连续替换当前并选下一个、字面量全部替换（不解释 `$`/`\`）、CRLF/代理对安全的 1-based 跳行选区。
- `CodeEditor` 顶部查找/替换面板通过 `EditorExternalCommand`（`OPEN_FIND`/`OPEN_GOTO`/`JUMP_TO_LINE`）与外部联动；`Toolbar` 扳手菜单新增「查找 / 替换」「跳转到行」；删除死代码假按钮 `QuickToolsBar`；`LogPanel.onLocate` 通过 `pendingErrorJump` 在目标文件标签加载完成后选中对应错误行。

## 10.7 内核统一任务模型（JobCenter）与引擎官方服务模块

- **JobCenter（`core/kernel/JobCenter.kt`，纯 JVM）**：所有后台长任务的唯一托管中心，注册为 `CoreServices.JobCenterService`。`tryStart(kind, domain, label, timeoutMs, initialStage, block)` 按 `domain` 互斥（同域已有 RUNNING 任务直接返回 `null` / `start` 抛 `JobDomainBusyException`），不同域可并行。
  - 快照 `JobSnapshot`：state（`RUNNING/SUCCEEDED/FAILED/CANCELLED/TIMED_OUT`）、progress/stage/percent、stage 消息、`totalLogCount` 与 300 行环形日志；状态变更广播 `KernelJobChangedEvent` 到 `EventBus`。
  - 取消与超时：`JobContext.cancelToken`（`ProcessCancelToken`）与 `onCancel` 钩子联动 `SupervisedProcessRunner` 异步杀整棵进程树；`finally` 里用 `NonCancellable` 完成终态落盘与 `completion.complete`。`logs(jobId)`、`resultOf(jobId)`、`storeResult` 供 UI 重进页面恢复现场与取回强类型结果（如 `EngineBridge.CompileResult`）。
- **引擎官方模块（`kernel/EngineKernelServices.kt` + `EngineKernelModules.kt`）**：`RenPyKernel.init` 通过 `IdeKernel(extraModules = androidEngineModules(app))` 注入，遵循 `IdeModule` 生命周期（`onLoad` 注册进 `ServiceHub`，`onUnload` 显式注销，模块内只通过 `ServiceHub` 取依赖服务而不调全局单例）：
  - `engine.compile` → `CompileEngineService`（互斥域 `engine.compile`，15 分钟超时，含 NATIVE_CRASH 自动重试一次策略；`EditorScreen` 编译与 `PackageBuildService` 预编译共用同一互斥域，杜绝并发互杀 `CompileService` 进程）。
  - `build.package`（依赖 `engine.compile`）→ `PackageBuildService`（互斥域 `build.package`，30 分钟超时；`BuildScreen` 只调 `startBuild` / `cancelCurrent` 并订阅 `currentJob` 快照，打包任务脱离 Compose 组合生命周期，离开页面继续跑）。
  - `preview.session`（依赖 `engine.compile`）→ `PreviewEngineService`（互斥域 `preview.session`，包装 `PreviewLauncher` 并广播状态事件）。
  - `engine.runtime` → `RuntimeEnvService`（SDK / Termux bootstrap / 打包工具链就绪状态查询）。
- **更新安全链（`core/update` + `VerifiedUpdateInstaller`）**：`UpdatePolicy` 过滤非 https、解析 `digest` SHA-256 并按 ABI/非 debug 优选 APK（无 APK 回退发布页 `htmlUrl`，绝不把 HTML 当 APK）；`UpdateDownloader` 手动跟随 ≤5 次重定向拒绝降级 http、写 `.part` 原子改名、支持协作取消；`VerifiedUpdateInstaller` 在后台校验 SHA-256 + 包名一致 + 签名证书 SHA-256 与当前安装应用有交集（任一失败删除 APK），通过后复用 `SilentInstaller`（可选 Shizuku 静默安装）。下载本身由 `JobCenter` 的 `app_update` 域托管。
