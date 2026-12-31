# Ren'PyndIDE

> 运行在 Android 上的 Ren'Py 集成开发环境（IDE）——脚本编辑、编译、真机预览调试、APK 打包、AI 助手与扩展市场，全部在手机上完成。

本项目以 **GNU Affero General Public License v3.0（AGPL-3.0）** 开源，全文见 [LICENSE](LICENSE)。

## 功能概览

### 编辑器
- Ren'Py 语法处理、语法高亮、文本选择菜单、代码模糊显示
- 文件树：私有目录 / 公共目录 / 自定义路径，随时切换，一键切回原路径
- 查找 / 替换 / 跳转到行；编译报错与日志行号可直接定位
- 布局助手：可视化辅助布局
- 原子保存与外部修改自动同步；编译与资源缓存，二次构建更快

### 编译、预览与调试器
- 游戏编译：完整进度反馈，支持中途取消；编译日志捕获与错误诊断
- 独立 `:game` 进程加载 Ren'Py 引擎做真机预览与调试（仅 arm64）
- 预览调试器（Material 3 Expressive 悬浮面板 + 悬浮球）：日志、诊断、控制台、截图 / 分享；位置、大小、图标与配色均可自定义

### APK 打包
- RAPT 一键打包为 Android APK
- SDK 下载、安装与路径配置；Gradle / build-tools / 签名密钥完整管理
- 签名私钥存放于应用私有目录，口令用 Android Keystore（AES-256-GCM）加密保存
- RAPT 打包进程树监管：取消、超时、并发互斥；实时构建日志，一键复制
- 自定义启动图、图标、应用名与版本号（预置图标在构建前直接写入工程 `res/`）

### AI 助手
- 多协议：OpenAI / Claude / Gemini，多服务商档案独立隔离
- 模型列表与余额查询、流式输出、思考链与正文分离
- 内置 Python 运行时，移植 renpy-mcp 80+ 工具；工具按组渐进加载、上下文自动压缩、过滤设备端不可用工具
- 三档工具权限预设：**项目全权**（默认，变更前自动快照、可一键回滚）/ **自动修改** / **每次确认**
- 文件系统工具、LCS 差异卡片、引导 + 排队（steer + queue）、回合回滚
- ask_user 交互卡片，支持多轮对话；思考 / 正文去重、聊天历史搜索、Markdown 渲染、字号调节

### 扩展与精选市场
- 原生 Ren'Py 扩展包：本地 `.zip` / 单个 `.rpy` / 下载链接，安装前静态检查、覆盖前自动备份，可停用、卸载、回滚
- 官方精选索引仓：[HanHugo/Ren-PyndIDE-extensions](https://github.com/HanHugo/Ren-PyndIDE-extensions)，当前已收录 **MD3 组件库 `com.md3.kit`**（纯 Python 自实现的 Material 3 配色 / 图标 / 控件与 screen 组件）
- 开发者文档见 [docs/EXTENSIONS.md](docs/EXTENSIONS.md)，清单 Schema 见 [docs/renpy-ext.schema.json](docs/renpy-ext.schema.json)

### 安全与其他
- 本地签名密钥云保险箱：GitHub OAuth 登录，备份前用 PBKDF2 + AES-256-GCM 加密，且只允许写入私有仓
- 更新检查：确定性 ABI 资产选择、SHA-256 与签名证书校验
- 多语言界面：跟随系统 / 简体中文 / 繁體中文 / English / 日本語 / Русский，切换即时生效；未命中条目回退简体中文；支持导入 / 导出自定义翻译包（详见 [I18N_GUIDE.md](I18N_GUIDE.md)）
- 内置终端（Termux 终端模拟器）

## 快速上手

1. 安装 APK 后首次启动，按引导完成核心 SDK（Ren'Py 引擎 + 构建工具链）下载与安装。
2. 新建项目（选择引擎版本）或导入现有的 Ren'Py 项目文件夹 / `.zip`。
3. 在编辑器里改脚本，点「编译」生成 `.rpyc`；点「预览」用独立 `:game` 进程启动真机预览并唤起调试悬浮球。
4. 在打包页补齐或生成签名密钥，点「打包」产出可安装 APK；成功后可一键安装或分享。
5. 需要 MD3 等扩展时，到「扩展 → 精选与导入」从官方索引安装，再重新编译一次让 `.rpyc` 生效。

> 无签名的 `assembleRelease` 产物无法直接安装；签名配置见 [docs/BUILD.md](docs/BUILD.md)。

## 下载安装

- 最新正式版：[GitHub Releases（latest）](https://github.com/HanHugo/Ren-PyndIDE/releases/latest)
- 直接下载最新 APK：[RenPyndIDE.apk](https://github.com/HanHugo/Ren-PyndIDE/releases/latest/download/RenPyndIDE.apk)
- 系统要求：Android 8.0（API 26）及以上，**arm64-v8a** 设备。
- **签名说明（v0.6.1 起）**：v0.6.1 起固定使用统一的发布签名证书，与此前 WorkBuddy 构建的旧包签名不同。覆盖旧包若提示签名冲突，请先备份项目后卸载旧版再安装；从 v0.6.1 开始后续版本可正常覆盖更新。

## 文档

| 文档 | 内容 |
|---|---|
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | 微内核架构、进程拓扑、内核服务、任务模型（JobCenter）、扩展体系契约 |
| [docs/EXTENSIONS.md](docs/EXTENSIONS.md) | 扩展开发指南：清单字段、目录映射、静态检查、安装 / 卸载、扩展市场 `index.json` 上架流程 |
| [docs/renpy-ext.schema.json](docs/renpy-ext.schema.json) | `renpy-ext.json` 清单 JSON Schema |
| [docs/BUILD.md](docs/BUILD.md) | 本地构建与单元测试指南 |
| [I18N_GUIDE.md](I18N_GUIDE.md) | 多语言与翻译包机制（`t("中文原文")`、翻译包格式） |
| [CHANGELOG.md](CHANGELOG.md) | 版本更新日志 |
| [examples/hello-extension](examples/hello-extension) | 最小可安装扩展示例 |
| [CONTRIBUTING.md](CONTRIBUTING.md) | 贡献指南（开发环境、提交规范、AGPL 许可要求） |

## 更新日志

各版本完整记录见 [CHANGELOG.md](CHANGELOG.md)。当前 `refactor/microkernel` 分支版本号为 `0.6.0.8`（versionCode 34）。

## 许可证

本项目采用 **GNU Affero General Public License v3.0（AGPL-3.0）** 授权，全文见 [LICENSE](LICENSE)（Copyright © 2026 HanHugo）。你可以自由使用、修改、分发本软件；若修改后以分发的 APK 或网络服务形式向他人提供，须按 AGPL-3.0 的要求提供对应的完整源代码与许可声明。

第三方组件（Ren'Py 引擎 / SDK、renpy-mcp、CPython、Termux bootstrap 与终端模拟器、Shizuku、NeMoWister nvcore、Android SDK 构建工具、字体、Live2D 模型「缘」、AndroidX 等）遵循各自的许可，来源与修改说明见 [third-party/README.md](third-party/README.md)，App 内「关于 → 开源许可」有完整清单，许可全文随包放在 `assets/licenses/` 并可在许可页内直接查看。

## English

See [README_EN.md](README_EN.md).