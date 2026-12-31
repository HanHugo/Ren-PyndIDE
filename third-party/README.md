# 第三方组件来源与许可

本目录记录 Ren'PyndIDE 中**内嵌或移植的第三方代码**的来源、许可与修改情况，便于审计与遵守各自的许可要求。
App 内「关于 → 开源许可」列出了全部第三方组件，许可全文位于 `app/src/main/assets/licenses/`。

## 1. Termux 终端模拟器（`termux-libs/`）

- **来源**：<https://github.com/termux/termux-app> 的 `terminal-emulator` 与 `terminal-view` 模块，以及其 JNI 代码（`termux.c`）。
- **许可**：GPL-3.0 only（见 `third-party/Termux-license.md`）。其中 `terminal-emulator` 的部分代码源自
  <https://github.com/jackpal/Android-Terminal-Emulator>，该部分为 Apache-2.0（见 `app/src/main/assets/licenses/Apache-2.0.txt`）。
- **修改**：为适配 Ren'PyndIDE 的内置终端与打包环境做了修改——去除对 Termux App 专有组件的依赖，新增
  `engine_bridge.c`、`renpy_modules.h`、`builtin_modules.h` 等与内置 Python（`librenpython.so`）的桥接。
- **对应源码**：即本仓库 `termux-libs/` 目录。按 GPL-3.0 要求，分发本软件时须同时提供该部分源码与许可文本。

## 2. NeMoWister RenPy Visual Editor（`app/src/main/assets/nvcore/`）

- **来源**：<https://github.com/NeMoWister/RenPy-Visual-Editor> 的纯逻辑 core 层（14 个模块）。
- **许可**：MIT。原始许可文件保留在 `app/src/main/assets/nvcore/core/LICENSE.NeMoWister`，
  副本见 `app/src/main/assets/licenses/MIT-NeMoWister.txt`。
- **修改**：剥离 PyQt6 UI 层，仅保留节点模型、代码生成与 `.rpy` 解析等纯 Python 逻辑。

## 3. 字体（OFL-1.1）

| 字体 | 使用位置 | 许可全文 |
|---|---|---|
| Noto Sans SC | `app/src/main/assets/fonts/NotoSansSC.ttf` | `app/src/main/assets/licenses/OFL-1.1-NotoSansSC.txt` |
| JetBrains Mono | `app/src/main/res/font/jetbrainsmono_*.ttf` | `app/src/main/assets/licenses/OFL-1.1-JetBrainsMono.txt` |
| Montserrat | `app/src/main/res/font/montserrat_*.ttf` | `app/src/main/assets/licenses/OFL-1.1-Montserrat.txt` |

## 4. Live2D 模型「缘」（`app/src/main/assets/live2d/yuan/`）

- **作者**：可儿！（哔哩哔哩 UID [481169](https://space.bilibili.com/481169)）
- **来源**：<https://b23.tv/9msZ8Sl>（B 站发布页，作者说明该模型免费可商用）
- **用途**：新建 Ren'Py 工程模板自带的 Live2D 示例立绘；重新分发请保留作者署名。
- **注意**：Live2D Cubism Core 原生库（`libLive2DCubismCore.so`）**不随本 App 分发**，需用户自行从 Live2D 官方获取。

## 5. 其他随包分发的二进制

- Android SDK build-tools（`aapt2`、`d8`、`apksigner`、`zipalign` 等）与 `android.jar`：`app/src/main/assets/android-buildtools-35.tar`、
  `android-api-36.jar`、`android-platform-meta.tar`，Apache-2.0 / Android SDK 许可；build-tools 包内自带 `NOTICE.txt`。
- Termux bootstrap：`app/src/main/assets/termux-bootstrap-aarch64.zip`，GPL-3.0；各包自带版权与许可文件（包内 `share/doc/*/copyright`、`licenses/`）。
- CPython 3.12（`librenpython.so`）：PSF License，见 `app/src/main/assets/licenses/PSF.txt`。
- renpy-mcp 工具集移植：AGPL-3.0，见 `app/src/main/assets/licenses/AGPL-3.0.txt`。

## 6. Gradle 依赖（不随源码入库，随 APK 打包）

- Jetpack Compose / AndroidX（Apache-2.0）
- Shizuku `dev.rikka.shizuku:api|provider`（Apache-2.0）
