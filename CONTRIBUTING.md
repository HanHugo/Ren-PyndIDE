# 贡献指南

感谢你愿意参与 Ren'PyndIDE。先读一遍本文件，能省掉大多数来回沟通。

## 1. 许可协议（重要）

- 本仓库采用 **GNU Affero General Public License v3.0（AGPL-3.0）**，全文见 [LICENSE](LICENSE)。
- 提交 Pull Request / 补丁即表示你同意把改动以 AGPL-3.0 授权给本项目及其他使用者。
- 如果你分发修改后的 APK，或以网络服务形式提供修改版，必须同时提供对应的完整源代码与许可声明（AGPL-3.0 第 13 条）。
- 不要提交任何来源不明的第三方二进制、字体、图片或反编译产物；需要引入第三方组件时，请同时附上其原始许可文件并在 PR 说明中写明来源与许可。

## 2. 开发环境

详见 [docs/BUILD.md](docs/BUILD.md)。最小要求：

| 项目 | 要求 |
|---|---|
| JDK | 21（≥ 17） |
| Android SDK | `compileSdk = 37`（minor 1），`minSdk = 26`，`targetSdk = 28` |
| NDK | `27.2.12479018` |
| Gradle | 使用仓库自带 Wrapper（`./gradlew`） |

常用命令：

```bash
./gradlew :app:testDebugUnitTest     # 纯 JVM 单元测试
./gradlew :app:assembleDebug         # 编译 Debug APK
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

提交前请确保单测全部通过；涉及界面的改动请附上真机截图或说明。

## 3. 代码约定

- **架构边界**：核心逻辑放 `com.renpy.mobile.core.*`，界面放 `ui/`，进程桥接放 `engine/`；模块之间通过 `ServiceHub` 接口通信，不跨层直接 `import` 具体实现（见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)）。
- **多语言**：用户可见文案统一用 `t("中文原文")` 包裹，勿硬编码中文或英文字符串；修改后可用 `python3 tools/i18n_align.py scan` / `stats` 检查各语言包是否同步（见 [I18N_GUIDE.md](I18N_GUIDE.md)）。
- **文件写入**：项目文件写入统一走 `ProjectFileStore` / `ToolGateway`，保证 UTF-8、原子落盘（临时文件 → fsync → rename）与快照可回滚。
- **敏感信息**：不要把签名密钥、口令、keystore.properties、`android-build.json` 中的明文密码、PAT 等提交进仓库，也不要让 AI 工具读取它们。
- **新增扩展**：扩展是 Ren'Py 原生文件（`.rpy` / 纯 Python / 资源），格式见 [docs/EXTENSIONS.md](docs/EXTENSIONS.md)；上架到 [HanHugo/Ren-PyndIDE-extensions](https://github.com/HanHugo/Ren-PyndIDE-extensions) 时须提供 `sha256` 与 `sizeBytes`。

## 4. 提交与 PR

- 提交信息建议 `type(scope): summary`，例如 `fix(build): ...`、`feat(editor): ...`、`docs: ...`。
- 一个 PR 只做一件事；格式化 / 重排等纯噪声改动单独提交。
- PR 描述里写明：改了什么、为什么改、怎么验证（命令或真机步骤）。
- 不要提交构建产物（`app/build`、`.gradle`、`local.properties`）与临时日志。

## 5. 报告问题

提交 Issue 时请附上：机型与 Android 版本、应用版本（设置 → 关于）、复现步骤、报错日志或截图。涉及构建失败时请附完整构建日志（注意打码密钥与个人信息）。
