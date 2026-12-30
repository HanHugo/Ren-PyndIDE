# 本地构建与测试指南

本文说明如何在开发机上构建 Ren'PyndIDE 的 `:app` 模块并运行单元测试。日常最常用的是 **debug 变体 + JVM 单元测试**；发布 APK 需要签名配置。

## 1. 环境要求

| 项目 | 要求 |
|---|---|
| JDK | 17 及以上（推荐 21；工程 source/target 为 Java 17） |
| Android SDK | `compileSdk = 37`（minor 1），`targetSdk = 28`，`minSdk = 26` |
| NDK | `27.2.12479018`（`app/build.gradle.kts` 中声明） |
| Build-Tools | 与 SDK 37 配套的 36.x 版本 |
| Gradle | 使用仓库自带 Wrapper（Gradle 9.9.2），无需手工安装 |
| AGP / Kotlin | Android Gradle Plugin 9.5.1；Kotlin Compose 编译器插件 2.4.21 |

工程模块（`settings.gradle.kts`）：

- `:app` — IDE 主体（`com.renpy.mobile`）
- `:termux-libs:terminal-emulator`、`:termux-libs:terminal-view` — 内置终端组件

## 2. 快速验证（推荐）

```bash
export ANDROID_HOME=/path/to/android-sdk   # 或写入 local.properties：sdk.dir=...
export JAVA_HOME=/path/to/jdk-21

# 1) JVM 单元测试（app/src/test 下 29 个测试文件）
./gradlew :app:testDebugUnitTest

# 2) 编译 Debug APK（输出 app/build/outputs/apk/debug/）
./gradlew :app:assembleDebug
```

也可以一条命令同时跑：

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

> 首次构建需要联网拉取 Gradle 依赖；网络受限时可配置镜像或在 CI 缓存 `~/.gradle`。构建目录 `app/build`、`.gradle` 等已在 `.gitignore` 中排除。

## 3. 发布构建与签名

签名配置从以下两处之一读取（优先级从高到低）：

1. 环境变量 `RENPY_KEYSTORE_PROPERTIES` 指向的 properties 文件；
2. 仓库根目录的 `keystore.properties`（已在 `.gitignore` 中忽略，**不要提交**）。

`keystore.properties` 字段：

```properties
storeFile=/absolute/path/to/renpy-release.jks   # 相对路径则相对 properties 文件所在目录或仓库根
storePassword=******
keyAlias=******
keyPassword=******
```

读取到配置后，`debug` 与 `release` 变体都会使用名为 `unified` 的签名配置（统一签名，保证 debug 与发布包可互相覆盖安装）：

```bash
export RENPY_KEYSTORE_PROPERTIES=/path/to/keystore.properties
./gradlew :app:assembleRelease
# 输出：app/build/outputs/apk/release/app-release.apk
```

未提供签名配置时 `assembleRelease` 产出未签名的 release 包（无法直接安装），请先补齐 `keystore.properties`。

## 4. 目录结构速览

```
app/src/main/java/com/renpy/mobile/
├── core/            # 微内核与基础服务（kernel、project、ai、security、update…）
├── engine/          # Ren'Py 运行与编译相关桥接
├── extension/       # 扩展体系：清单解析、静态检查、安装/回滚、市场索引（ExtensionService）
├── ui/              # Compose 界面（编辑器、AI 会话、设置、关于/开源许可等）
└── ...
app/src/main/assets/translations/   # 内置翻译包（en / zh-TW / ja / ru）
app/src/test/                       # 纯 JVM 单元测试（29 个文件）
docs/                               # 架构、扩展、构建文档与清单 Schema
examples/hello-extension/           # 最小扩展示例
termux-libs/                        # 内置终端（terminal-emulator / terminal-view）
tools/                              # 开发辅助脚本（如 i18n_align.py）
```

## 5. 常见问题

- **JDK 版本不匹配**：AGP 9 要求 JDK 17+，若报 `Unsupported class file major version` 或插件不兼容，请把 `JAVA_HOME` 指向 JDK 21。
- **找不到 SDK / NDK**：检查 `ANDROID_HOME` 或 `local.properties` 的 `sdk.dir`，并确认 SDK Manager 已安装 `platforms;android-37`（含 minor 1）、`ndk;27.2.12479018`、对应 build-tools。
- **签名冲突（INSTALL_FAILED_UPDATE_INCOMPATIBLE）**：统一签名证书与更早的 WorkBuddy 构建不同，卸载旧版后再安装即可。
- **修改翻译相关代码后**：可用 `python3 tools/i18n_align.py scan` / `stats` 检查各语言包与源码 `t("...")` key 的同步情况；缺失条目不致命，运行时回退简体中文。详见 [I18N_GUIDE.md](../I18N_GUIDE.md)。