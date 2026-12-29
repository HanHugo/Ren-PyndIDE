# Ren’Py 扩展页 — Material 3 Expressive 设计简报

> 依据 `material-3-expressive` skill（`albermonte/android-skills`，与 GitHub main 原文件核对一致）撰写。
> 强度等级（Intensity）：**Foundational**（贴合用户「工具型 IDE，不花哨」定位，不做装饰性动效堆砌；全页最多 1 个 hero moment）。

## Context
- Product/context: Ren’PyndIDE「扩展」页（Ren’Py 原生 `.rpy` / Python / 自定义控件扩展的导入、体检预览、安装、启停、卸载；替换已删除的 Android 代码插件）。
- Platform target: Android 手机 Compact 窗口（Compose BOM 2026.11.01 / material3 1.5.0），兼顾平板宽窗口最大阅读宽度。
- Component + variant: `Scaffold` + `TopAppBar`（带返回与文字标题）+ `ToggleButton`（已安装/精选与导入切换）+ `Switch` + `Surface` 列表项 + `ModalBottomSheet`（安装前体检报告确认）+ `AlertDialog`（卸载/强制卸载确认）+ `LoadingIndicator`（M3 Expressive 不确定加载指示器）+ `Button` / `FilledTonalButton` / `OutlinedButton` / `TextButton`。
- Modality and state: 页面非模态；安装预览与卸载确认为模态弹层；每屏仅保留 1 个主按钮（Filled，primary），导入主操作与确认安装不同屏同时出现两个 Filled。

## Token References
- Spec tokens files: `m3-navigation-bar-specs-tokens.md`（后续底部 5 目的地全局导航）、`m3-button-groups-specs-tokens.md`、`m3-buttons-specs-tokens.md`、`m3-dialogs-specs-tokens.md`、`m3-sheets-specs-tokens.md`（本仓库 skill references 目录）。
- Token groups to use:
  - 导航（M4 全局栏）：3–5 个固定目的地、标签 1–2 词、激活实心图标/未激活描边图标、指示器单轴中心展开、重选回顶、保留各 tab 滚动与搜索状态、禁止横滑切主页。
  - Button（M3E）：圆↔方按压缩放与选中形态变化、20dp leading icon、单行 1–3 词标签不截断、同组不混色、Filled 仅用于最终确认动作、Tonal 用于次主操作、Text 用于卡片内低优先动作。
  - ToggleButton：已安装/精选切换组用同一色角色、选中态由默认形状 morph 体现，≥48dp 触达。
  - 颜色：`MaterialTheme.colorScheme` 的 `surface` / `surfaceContainerLow` / `surfaceContainer` / `primary` / `onPrimary` / `primaryContainer` / `onPrimaryContainer` / `secondaryContainer` / `onSecondaryContainer` / `onSurface` / `onSurfaceVariant` / `error` / `errorContainer` / `onErrorContainer`。禁止硬编码色值。
  - 字体：`MaterialTheme.typography` 的 `titleLargeEmphasized` / `titleMediumEmphasized` / `bodyMedium` / `labelLarge` / `labelMedium`。
  - 形状：项目 `IdeShapes` / `RoundedCornerShape(18–28.dp)` 并受 `LocalCornerScale` 控制，选中/按压变化不改变相邻按钮宽度。
  - 动效：`MaterialTheme.motionScheme.defaultEffectsSpec()` / `defaultSpatialSpec()`，经 `currentReduceMotion()`（系统动画缩放为 0 或用户减少动效）自动 snap 降级；面板切换透明度 + 淡入，不叠加无意义回弹。

## Guidance
- Behavior rules (cite overview files):
  - `m3-navigation-bar.md`：扩展页作为当前独立路由页带清晰返回；M4 并入全局 5 目的地「项目/编辑/扩展/打包/设置」时严格满足标签、图标、重选回顶、不横滑切换。
  - `m3-buttons.md`：不要在同一按钮组混用不同颜色样式；Filled 只给每页最重要的一个动作；卡片内次级动作用 TextButton；破坏性「卸载」用 error 色文字按钮 + 二次确认。
  - `m3-button-groups.md`：单选切换按钮若用 ButtonGroup 需 connected 且 2dp 间距；实现上用等宽 `ToggleButton`（默认形状在选中时 round→square morph）避免与 1.5.0 `ButtonGroupScope` 实验接口耦合，两者语义一致。
  - 信任与安全：安装前展示真实体检报告（覆盖文件列表、同名 label/screen 冲突、缺少运行时、二进制组件、敏感 Python API 告警）；冲突/缺运行时默认禁止安装；含二进制时由用户显式勾选「仅安装纯脚本部分」；卸载前校验文件是否被外部改动。

## Accessibility + Performance
- Contrast: 全部使用 colorScheme 语义色对，正文对比度 ≥4.5:1、图标 ≥3:1。
- Touch targets: 所有按钮、Switch 行、图标按钮触达区域 ≥48×48dp；按钮标签不换行不截断（1–3 词）。
- Large font & screens: 200% 字号下按钮文案仍可完整显示或收纳；列表最大宽度限制约 760dp 并居中避免平板上一行拉得过宽。
- Performance & motion: 所有解压、解码、静态扫描、读写、网络下载放 `Dispatchers.IO`；UI 状态在主线程回写；可取消协程离开页面自动取消；reduced motion 下瞬时切换。

## Compose Mapping
- 已在本地 `material3-android-1.5.0.aar` 用 `javap` 核实签名与参数名：
  - `ToggleButton(checked, onCheckedChange, modifier, ...)`（默认形状在选中时 morph）；
  - `LoadingIndicator(modifier = Modifier.size(36.dp))`（参数 `modifier, color, polygons` 均带默认值，需 `@OptIn(ExperimentalMaterial3ExpressiveApi::class)`）；
  - `Button(onClick, modifier, ...)` / `FilledTonalButton` / `OutlinedButton` / `TextButton` 标准 `shape` 参数重载；
  - `Switch(checked, onCheckedChange, ...)` / `ModalBottomSheet` / `AlertDialog` / `TopAppBar`（`ExperimentalMaterial3Api`）。
