# Ren'PyndIDE 功能扩展方案

> 版本：v0.4 规划草案 · 2026-11-28
> 目标：补齐 Live2D 支持，并梳理其他尚未覆盖的能力，给出可执行的实施路径。

---

## 一、现状盘点（已具备 vs 缺失）

### 1.1 已具备能力
| 模块 | 状态 |
|---|---|
| 脚本编辑 / 语法高亮 / 布局助手 | ✅ |
| 原生编译 + 完整进度 / 缓存 | ✅ |
| RAPT 一键 APK 打包（SDK / Gradle / 签名全流程） | ✅ |
| 自定义签名（公共目录 keystore、自制/导入/导出） | ✅ |
| AI 助手（OpenAI/Claude/Gemini + 80+ MCP 工具） | ✅ |
| 多语言（简中/繁中/英/日/俄 100% + 自定义翻译包） | ✅ |
| 插件系统（AI 工具 / 代码片段 / prompt / 主题） | ✅ |
| 离线开发文档 | ✅ |
| 实时预览 PoC | 🟡 代码 + 本地验证完成，**真机未验证** |

### 1.2 核心缺口
1. **Live2D（最高优先级）**：引擎已内置 Live2D 的 Python/Cython 层，但**缺原生 `libLive2DCubismCore.so`**，当前打包出的游戏无法使用 Live2D。
2. **实时预览落地**：PoC 已完成但停在真机验证，未接入正式 UI。
3. **其他增强**：视频播放、手柄/触屏、IAP 等平台特性（详见第五节）。

---

## 二、Live2D 支持方案（重点）

### 2.1 关键调研结论（来自实际 APK 逆向 + 官方文档）

对当前打包链路产出的 `MyFirstGame` APK（引擎 Ren'Py 8.6.1，Python 3.12）逆向发现：

- ✅ **引擎已内置 Live2D 全部软件层**：`librenpython.so` 中含 `renpy.gl2.live2dmodel.Live2DModel`、`PyInit_renpy_gl2_live2dmodel`、`csmGetVersion` 等符号；`private.mp3` 归档内含 `renpy/gl2/live2d.py`、`live2dmotion.py`、`live2dphysics.py`、`live2dpose.py` 等完整 Python 模块。
- ❌ **缺原生 Cubism Core 库**：APK 内 `lib/<abi>/` 只有 `librenpython.so`，**没有任何 `libLive2DCubismCore.so`**。引擎通过 `ctypes.dlopen("Live2DCubismCore")` 动态加载核心库，缺失时 `renpy.has_live2d()` 返回 False，Live2D 无法初始化。

**结论：这不是要移植 Live2D 引擎，只差把原生的 Cubism Core 动态库补进 SDK 和打包链路。** 这大幅降低了工作量。

### 2.2 官方约束（必须遵守）
- Ren'Py 支持 **Cubism 3/4/5** 三种格式；需 `CubismSdkForNative-5-r.1.zip`（对应 Cubism 5）。
- 必须开启 GL2：`define config.gl2 = True`。
- **x86_64 Android 不支持 Live2D**（缺对应动态库），模拟器/ChromeOS 会有问题 → IDE 需在 UI 上提示。
- **授权**：Cubism SDK 商业项目年收入超阈值需购买许可证；SDK 压缩包不能随 IDE 分发，必须由**用户自行下载导入**。
- 16KB 页对齐：Google Play 2025-11 起强制，Cubism Core 库需匹配（上游有 16K 对齐补丁方案，见 `universal-renpy-build`）。

### 2.3 实施路径

**阶段 A — SDK 导入入口（IDE UI）**
1. 在 SDK 管理界面新增「安装 Live2D Cubism SDK」入口：
   - 让用户选择本地 `CubismSdkForNative-5-r.1.zip`（用系统文件选择器，意识到 81MB 大小）。
   - 校验 zip 完整性 + 版本标记（`-5-r.X`）。
2. 解压核心库到 SDK 目录的标准位置（对齐 Ren'Py 启动器约定）：
   ```
   <sdk>/lib/<abi>/libLive2DCubismCore.so   （abi = arm64-v8a / armeabi-v7a / x86_64）
   ```
   从 SDK 包内 `Core/dll/android/`（或对应目录）提取 `.so`。

**阶段 B — 打包链路注入**
1. `ApkBuilder.assembleDistribution()` 之后，检测 SDK 目录是否存在 `libLive2DCubismCore.so`。
2. 若存在，在生成 RAPT 工程时把这些 `.so` 作为 jniLibs 注入（两条路，选其一）：
   - **推荐**：注入到 `dist` 的 Ren'Py 运行时目录，由 RAPT `build.py` 的 `copy_libs` 流程自然收进 APK 的 `lib/<abi>/`。需验证 RAPT 是否会复制 `dist/lib` 下的第三方 `.so`。
   - **备选**：在驱动脚本里，Gradle 工程生成后（`copy_project()`），手动把 `.so` 复制到 `project/app/src/main/jniLibs/<abi>/`，再让 Gradle 打包。
3. 处理 `config.gl2`：Live2D 开启后由用户脚本里写 `define config.gl2 = True`，IDE 可在检测到 Live2D 时给出提示/一键插入，但**不强制改写用户脚本**。
4. 页对齐验证：打包后对 `libLive2DCubismCore.so` 做 16KB 对齐检查（复用之前对 `librenpython.so` 的 ELF 校验逻辑），不满足则告警。

**阶段 C — 缓存与开关**
1. `ApkCache.fingerprint` 纳入 Live2D SDK 的存在性与哈希：安装/卸载 SDK 后强制重打（否则增量缓存会复用没有 Core 库的旧 APK）。
2. BuildConfig 增加 `live2dEnabled` 开关（自动=检测 SDK 存在则启用 / 强制关闭），UI 给出说明。

**阶段 D — 内置示例与文档**
1. 提供一份 Live2D 最小示例项目（model3.json + `.moc3` + 贴图 + `Live2D()` image 声明），供用户测试。
2. 离线开发文档新增「Live2D 开发指南」条目（安装、开启 GL2、has_live2d() 容错写法、动作/表情属性、缩放 base/height）。

### 2.4 技术风险与对策
| 风险 | 对策 |
|---|---|
| RAPT 不复制第三方 `.so` | 备选方案直接写 `jniLibs`，已在路径 B 给出 |
| Cubism Core 版本与引擎 API 不匹配 | 固定要求 `-5-r.1`（官方文档推荐），导入时校验 |
| 16KB 页对齐不达标 | 打包后 ELF 校验告警；上游有补丁方案可参考 |
| 用户无 SDK 包 / 授权问题 | UI 明确引导自行下载；不内置、不分发 SDK |
| x86_64 不支持 | UI 提示，打包时可跳过该 ABI 的 Core 库（引擎本身仍有 x86_64 so） |

---

## 三、实时预览落地方案

PoC（`live_preview_poc/`）已完成：核心洞察是用环境变量 `ANDROID_PUBLIC=<项目根>` 让游戏优先加载 IDE 项目脚本，配合 `renpy.reload_script()` 热重载。当前缺口是**真机验证 + 产品化接入**：

1. 打一个预览包（独立包名），部署 watchdog 注入脚本到项目 `game/`。
2. 真机验证 `after_restart` 钩子在 reload 后能否让 watchdog 复活（PoC 中唯一未 100% 把握点）；若失败，退路是把 watchdog 做成 persistent config 变量 + 每帧 displayable 检查。
3. 接入正式 UI：编辑器新增「实时预览」按钮，自动生成预览包、拉起游戏、保存后触发 reload。
4. 已知取舍：预览为独立 App（切过去看），画面嵌入 IDE 侧栏属于 L2/L3 目标。

---

## 四、优先级排序

| 优先级 | 事项 | 理由 | 工作量 |
|---|---|---|---|
| P0 | Live2D Core 库导入 + 打包注入 | 引擎已就绪，只差原生库，投入产出比最高 | 中 |
| P0 | Live2D 缓存指纹 + UI 开关 + 文档 | 避免缓存导致旧包不含 Core | 小 |
| P1 | 实时预览真机验证 + UI 接入 | PoC 已就绪，补齐最后一公里 | 中 |
| P2 | 视频播放增强 | 取决于实际用户反馈 | 中 |
| P2 | 手柄/触屏映射 | 平台增强，非通用刚需 | 中 |
| P3 | IAP / 广告等商店特性 | 需 Google Play 结算接入，复杂度高 | 大 |

---

## 五、其他潜在支持（备选，待需求确认）

- **视频播放**：Ren'Py 支持 WebM/VP9 等，Android 端解码能力依赖设备；当前打包链路未做针对性验证，可作为专项测试项。
- **手柄 / 游戏手柄映射**：Ren'Py 有 joystick 支持，移动端可补充映射配置界面。
- **IAP / 广告**：RAPT 支持 Google Play 结算，但需商店签名与结算接入，属高风险大工程，建议作为远期独立项目。
- **字体子集化**：内置中文字体（WenQuanYiMicroHei 1.3MB）+ 自定义字体，可考虑按需子集化减小包体。
- **存档云同步**：Ren'Py 存档机制可对接云盘，需用户账号体系，暂不纳入。

---

## 六、验收标准

1. 用户导入 `CubismSdkForNative-5-r.1.zip` 后，SDK 管理界面显示「Live2D 已安装」。
2. 打出的 APK 内 `lib/<abi>/libLive2DCubismCore.so` 存在且 16KB 对齐。
3. 用 Live2D 示例项目打包运行，`renpy.has_live2d()` 返回 True，模型正常显示与播放动作。
4. 卸载/更换 SDK 后重新打包，缓存失效并重新生成含正确 Core 库的 APK。
5. 实时预览真机验证通过，编辑器可一键拉起热重载预览。
6. 离线文档新增 Live2D 与实时预览章节。
