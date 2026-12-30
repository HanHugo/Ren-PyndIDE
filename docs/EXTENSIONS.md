# RenPyndIDE 扩展开发指南

本文档面向给 Ren'PyndIDE 编写扩展的作者。所有字段、目录映射规则、限制与校验逻辑均对照当前实现代码（`core/extension/ExtModels.kt`、`ExtPackageReader.kt`、`ExtLinter.kt`、`ExtStore.kt`、`ExtMarket.kt` 与 `extension/ExtensionService.kt`）整理，与 App 行为一致。

---

## 1. 扩展是什么

RenPyndIDE 扩展本质是**原生 Ren'Py `.rpy` 脚本与资源文件包**，不需要学习私有插件 API。你把 Ren'Py 原生支持的 `label`、`screen`（CDD / Python Screen 等）、`python` 初始化代码、翻译文件或图片音频资源放进包里，安装时由 IDE 写入当前游戏项目的 `game/` 目录，之后通过引擎原生编译生成 `.rpyc` 生效。

扩展不需要也不支持桌面原生二进制库（Android arm64 手机无法加载 Windows/macOS 的 `.dll`/`.dylib` 或未适配的 `.so`）。

---

## 2. 支持的导入方式

在「扩展」页可以导入：

1. **本地 `.zip` 压缩包**（或系统「分享压缩包到 RenPyndIDE」）；
2. **本地单个 `.rpy` 文件**（无需清单，自动生成临时清单）；
3. **下载链接**：支持直接指向 `.zip` 的 URL，也支持直接指向 `.rpy` 文本的 URL（按响应内容是否为 `PK` zip 头识别，纯文本非 zip 且大小 ≤ 25MB 的按单个 `.rpy` 处理）；
4. **扩展市场条目**：读取市场 `index.json` 中的 `downloadUrl` 下载 zip，并强制校验 `sha256`。

体积与数量硬限制（超限直接拒绝导入）：

| 项目 | 上限 |
|---|---|
| 压缩包文件条目数 | 10,000 个（只计非目录条目） |
| 单个文件解压后大小 | 25 MB（`25 * 1024 * 1024` 字节） |
| 所有文件解压后总大小 | 100 MB（防 zip bomb） |
| 单个 `.rpy` 导入文件 | 25 MB |

安全与清洗规则：
- 拒绝绝对路径（以 `/` 开头）、Windows 盘符路径（`C:` 等）、包含 `..` 路径段或 NUL 字符的条目；反斜杠自动归一为正斜杠，路径在内存中规范化，天然防 zip-slip。
- 自动忽略隐藏文件/目录（任意路径段以 `.` 开头，`.` 本身除外）与 `__MACOSX/` 垃圾路径，以及大小为 0 的空脚本文件。
- `.rpy` 与 `.py` 文件自动检测编码（GBK/BOM 等）并转为 **UTF-8 无 BOM** 写入，日志会提示转码了几个文件。

---

## 3. 清单文件 `renpy-ext.json`

清单是放在扩展包根目录（或对应 `game/` 同级目录）的 JSON 对象。文件名固定 **`renpy-ext.json`**。

- **有清单**：使用你的字段，且 `id` 必须通过合法性校验。
- **无清单**：扩展也能安装（社区散装脚本兼容模式）——zip 以压缩包文件名为来源自动生成临时清单；单个 `.rpy` 也以文件名为来源生成。

### 字段表（`ExtModels.ExtManifest`）

| 字段 | 类型 | 默认值 | 说明 |
|---|---|---|---|
| `id` | string | 必填（自动模式自动生成） | 唯一标识，必须匹配正则 `^[A-Za-z0-9_.-]{2,80}$`（2~80 位字母、数字、`.`、`_`、`-`）。用于隔离目录名和台账目录名，**不要含中文或空格** |
| `name` | string | `id` | 显示名称；显式填空字符串也回退为 `id` |
| `version` | string | `"1.0.0"` | 版本号字符串；留空回退 `"1.0.0"` |
| `author` | string | `""` | 作者名 |
| `description` | string | `""` | 一句话说明 |
| `formatVersion` | int | `1` | 扩展包格式版本，当前为 `1` |
| `renpyMinVersion` | string | `""` | 建议的最低 Ren'Py 版本（如 `"8.6.1"`），作为说明信息 |
| `category` | string | `"other"` | 分类标签（如 `"script"`、`"ui"`、`"translation"`、`"audio"`、`"other"`） |
| `entryRoot` | string | `"game"` | 声明入口根目录（默认 `game`）。注意：**实际落盘路径映射由包内是否存在含 `.rpy`/`.py` 的 `game/` 目录决定**，见下一节 |
| `requiresRuntime` | string[] | `[]` | 依赖的「运行时支持包」ID 列表。若项目当前未安装其中某个 ID，静态检查产生 `runtime_missing` 错误，默认阻止安装 |
| `permissionsHint` | string[] | `[]` | 给安装者看的用途/权限说明文字，仅作展示，不授予额外系统权限 |

自动生成的散装清单规则：
- 文件名（去掉扩展名）清洗掉非 `[A-Za-z0-9_.-]` 字符，长度 ≥ 2 且含字母数字时用 `com.ext.<清洗名>`；
- 纯中文文件名清洗后不足合法 id 时，用文件名 SHA-256 前 4 字节生成稳定 id（`com.ext.s<8位hex>`），同一文件重复导入幂等，不同中文名互不碰撞。

配套的机器可校验 Schema 文件位于仓库：`docs/renpy-ext.schema.json`。

---

## 4. 目录结构与安装落盘路径（重点）

很多「扩展装完不生效」或「覆盖了原游戏文件」都出在这里。`ExtPackageReader.mapEntries` 有两种分支：

### 分支 A：包内包含 `game/` 目录（推荐正规包使用）

解析器会寻找**最外层包含至少一个 `.rpy` 或 `.py` 文件的 `game/` 目录**。如果有多层（例如 GitHub 下载的 zip 常多套一层 `xxx-master/`），只要有 `xxx-master/game/...`，前缀 `xxx-master/game/` 会被识别；同级有多个候选 `game/` 时按包含的脚本数量最多、路径更短者胜出。

之后把该 `game/` 前缀下的**相对路径原样写入项目 `<root>/game/` 下**（跳过 `renpy-ext.json`、隐藏文件和垃圾路径）。

示例 zip 结构：

```text
my-ext.zip
└── my-ext-1.0/                  ← 外层多套一层也能识别
    ├── renpy-ext.json           ← 注意：放在 game/ 外不会被当脚本复制
    └── game/
        ├── my_label.rpy         → 项目/game/my_label.rpy
        └── tl/zh_CN/extra.rpy   → 项目/game/tl/zh_CN/extra.rpy
```

特点：**保留你设计好的子目录与相对路径**（例如汉化包需要 `tl/zh_CN/...`）。代价：目标文件直接落在项目 `game/` 对应位置，如果与项目已有文件同名，会触发覆盖告警与自动备份（见第 6 节），同名的 `label`/`screen` 还会被静态检查判冲突。

### 分支 B：包内**没有**含 `.rpy`/`.py` 的 `game/` 目录（推荐普通小扩展使用，自动隔离）

解析器以 `renpy-ext.json` 所在目录为包根（没有清单时以压缩包根为包根），把其中的支持文件统一写入：

```text
<项目>/game/extensions/<manifest.id>/<包内相对路径>
```

例如：

```text
hello.zip
├── renpy-ext.json               （id = com.example.hello）
└── hello_extension.rpy          → 项目/game/extensions/com.example.hello/hello_extension.rpy
```

这个分支只收 `ASSET_EXTS` 中的文件类型：`.rpy`、`.py`、`.png`、`.jpg`、`.jpeg`、`.webp`、`.ogg`、`.oga`、`.wav`、`.mp3`、`.opus`、`.ttf`、`.otf`；其他扩展名在该分支会被忽略。

### 单个 `.rpy` 导入

直接落盘为 `<项目>/game/extensions/<id>/<文件名>.rpy`（独立子目录隔离）。

> 两个分支若最终映射不到任何有效文件（且没有二进制文件），都会报 `包内未找到任何可安装的 .rpy / 资源文件`。

---

## 5. 安装前静态检查（`ExtLinter`）

安装前 IDE 会扫描扩展文件与项目现有脚本，生成 `ExtLintReport`：

- **`label` / `screen` 同名冲突（阻断默认安装）**：扩展里定义的 `label` 或 `screen` 若与项目已有同名，记入 `conflicts`，默认不可安装。因此扩展自定义 label/screen 名称**务必带扩展专属前缀**（如 `ext_mywidget_main`），避免撞原游戏或其他扩展。
- **`binary`（ERROR 级）**：包内出现 `.so`、`.pyd`、`.dll`、`.dylib` 时标为二进制。默认不可安装；安装时可选择「仅安装纯脚本部分」（跳过这些二进制）：
  - 分支 A（有 `game/`）中非 `BINARY_EXTS` 的文件都会进 `gameFiles`（如 `.json`、`.txt` 资源也会保留）；
  - 分支 B（无 `game/`）仅 `ASSET_EXTS` 白名单后缀进入 `gameFiles`。
- **`runtime_missing`（ERROR 级）**：`requiresRuntime` 中声明的运行时包 ID 未在当前项目可用运行时列表里。需先由官方运行时包管理器安装对应运行时，或移除该声明。
- **`overwrite`（WARN 级）**：扩展目标路径与项目现有文件重合时会提示将覆盖几个文件，**安装前会自动逐字节备份**。
- **`risky_call`（WARN 级）**：对非注释行做风险 API 正则匹配（最多提示 20 条），给安装者展示脚本里存在的敏感调用位置（文件与行号）。这是提醒信息，本身不阻断安装。
- **`encoding`（INFO 级）**：自动把 GBK / 带 BOM 的脚本转码成 UTF-8 时提示数量。

---

## 6. 安装台账、启用/停用、卸载与回滚（`ExtStore`）

安装不是「把文件拷进去就不管了」，而是有完整台账：

- **台账位置**：`<项目>/.renpyndide/extensions/<扩展id>/manifest-state.json`，记录 `id`、安装来源、每个文件的相对路径、SHA-256 和对应备份文件名。
- **覆盖前自动备份**：任何即将覆盖项目已有文件的内容，先原样复制到台账目录的 `backups/bak_N_<文件名>`。写入过程原子落盘，若中途异常，已写入的文件会被回滚清理，并删除本次台账目录。
- **停用（`setEnabled(id, false)`）**：把扩展已安装文件从项目 `game/` 移到 `<项目>/.renpyndide/extensions-disabled/<id>/` 下（彻底移出 `game/` 目录树，Ren'Py 启动时不会扫描或编译它）；重新启用时按原相对路径移回 `game/`。
- **卸载（`uninstall`）**：删除扩展新增的文件，并把 `backups/` 里备份的原文件恢复回去；若某个文件在扩展安装后又被用户手动修改过，默认不会盲删，支持由用户确认是否强制移除。

> 使用建议：安装/停用/卸载扩展后，在编辑器里**重新执行一次「编译」**刷新 `.rpyc`，再点预览，避免残留旧 `.rpyc` 干扰验证。

---

## 7. 扩展市场与上架 `index.json`（`ExtMarket`）

默认市场索引地址：

```text
https://raw.githubusercontent.com/HanHugo/Ren-PyndIDE-extensions/main/index.json
```

（用户也可在扩展市场设置里填写自定义索引 URL。）

### `index.json` 格式

```json
{
  "name": "Ren'Py 社区精选",
  "version": 1,
  "extensions": [
    {
      "id": "com.example.hello",
      "name": "示例扩展",
      "version": "1.0.0",
      "author": "YourName",
      "description": "最小扩展示例",
      "category": "script",
      "downloadUrl": "https://github.com/your/repo/releases/download/v1.0.0/hello-extension.zip",
      "sha256": "替换为zip文件的64位十六进制SHA256",
      "sizeBytes": 1234
    }
  ]
}
```

解析与校验规则：
- 根节点必须是 JSON 对象，且包含 `extensions` 数组。
- 每个条目的 `id` 必须匹配 `[A-Za-z0-9_.-]{2,80}`，`downloadUrl` 必须以 `http://` 或 `https://` 开头。
- `id` 不可重复（先出现者生效，后续重复项忽略）；`name` 为空时回退为 `id`；`version`、`author`、`description`、`category` 缺省按空字符串处理。
- `downloadUrl` 的下载目标必须是 `.zip`（市场安装路径走 `ExtPackageReader.parseZip`），单包上限 120 MB。文件下载后计算实际 SHA-256，与条目里的 `sha256`（自动转小写比对）不一致会直接拒绝安装；`sha256` 本身必须是 64 位十六进制字符串。
- 上架动作：把压缩包上传到稳定的直链（索引仓 `packages/` 目录的 raw 链接，或 GitHub Release 附件），计算 `sha256`（Linux/macOS 可用 `sha256sum hello.zip` 或 `shasum -a 256 hello.zip`），把条目加入 `index.json` 的 `extensions` 数组并提交。

### 官方精选索引仓目录约定

官方索引仓：[HanHugo/Ren-PyndIDE-extensions](https://github.com/HanHugo/Ren-PyndIDE-extensions)（默认分支 `main`）。建议结构：

```text
Ren-PyndIDE-extensions/
├── index.json                          # 应用读取的市场索引
└── packages/
    └── <id>-<version>.zip              # 上架包本体，downloadUrl 指向其 raw 链接
```

上架步骤（以已上架的 `packages/com.md3.kit-1.0.0.zip` 为例）：

```bash
# 1) 计算校验值与大小
sha256sum md3-renpyndide-1.0.0.zip      # 393f4590c4dc2ee9b824e2a55240931f4342b348b21067a2db4c0ae9f5263d4a
stat -c %s md3-renpyndide-1.0.0.zip     # 3634933
# 2) 把 zip 放进索引仓 packages/，并更新 index.json 的 extensions 条目
# 3) 提交并推送 main，App 扩展市场刷新即可看到
```

### 当前已收录扩展

| id | 名称 | 版本 | 分类 | 下载直链 | 大小 / SHA-256 |
|---|---|---|---|---|---|
| `com.md3.kit` | MD3 (Material Design 3) 自实现组件库 | 1.0.0 | `ui` | `https://raw.githubusercontent.com/HanHugo/Ren-PyndIDE-extensions/main/packages/com.md3.kit-1.0.0.zip` | 3,634,933 字节 / `393f4590c4dc2ee9b824e2a55240931f4342b348b21067a2db4c0ae9f5263d4a` |

- `com.md3.kit` 的说明：纯 Python 自实现 CAM16/HCT 配色、扫描线光栅器、SVG 图标光栅器、自绘 Displayable 与 `md3_` screen 组件库；含中文字体资源，`entryRoot = "game"`。
- `com.md3.kit` 同时是一个较完整的示例包：包含 Python 模块（`game/md3/*.py`）、脚本入口（`game/md3_*.rpy`）与字体资源（`game/md3/assets/fonts/*.ttf`），可作为带资源目录扩展的参考结构。
- 对应 `index.json` 条目中的 `sha256` 与 `sizeBytes` 必须与上表一致，否则市场安装会在下载校验阶段拒绝安装。

---

## 8. 最小可运行示例与调试流程

仓库内置了一个能直接导入的最小示例：`examples/hello-extension/`（含 `renpy-ext.json`、`hello_extension.rpy` 和打包说明 `README.md`）。

作者日常调试推荐循环：

1. **本地开发脚本**：直接在扩展包里写一个独立命名的 `label` 或小 `screen`，文件名和 label 名都加唯一前缀。
2. **打包**：按本文第 4 节检查好目录结构（确认 `renpy-ext.json` 在包根、`id` 合法、zip 内文件层级正确），压成 zip。
3. **导入预检**：在 App「扩展」页选择导入，查看静态检查结果（是否提示覆盖、同名冲突、二进制或风险 API 告警）。
4. **安装与编译**：安装后回到编辑器点「编译」，确认 `.rpyc` 成功生成且无脚本语法报错。
5. **预览触发**：临时加 `jump <你的label>` 或调用你的 `screen` 测试效果；验证完成后撤掉临时跳转。
6. **出问题回滚**：在扩展页「停用」或「卸载」即可让项目恢复原状。

常见报错速查：

| 报错文案片段 | 原因与处理 |
|---|---|
| `扩展 id 不合法` | `id` 含中文/空格/斜杠或长度不在 2~80，改成 `com.yourname.extname` 形式 |
| `压缩包包含非法越界路径` | zip 内有 `../`、绝对路径或盘符条目，重新用干净目录打包 |
| `包内未找到任何可安装的 .rpy / 资源文件` | 包内没有 `.rpy`/`.py` 或支持资源后缀，或全被忽略为隐藏文件/空文件 |
| `同名 label/screen ... 冲突` | 与项目已有标签/屏幕重名，给扩展 label/screen 加唯一前缀改名 |
| `缺少运行时支持包` | `requiresRuntime` 声明了未安装的运行时 id，核对拼写或先安装对应运行时 |
| `校验 sha256 失败` | 市场条目里的 `sha256` 与下载文件实际值不符（文件被更新但索引未同步） |
