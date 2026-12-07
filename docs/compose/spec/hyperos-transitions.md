---
feature: hyperos-transitions
status: delivered
updated: 2026-11-01
source: refactor/hyper-architecture
---

# HyperOS 样式过渡动画

## Report

**What was built** — 全部过渡动画（Tab 切换、Activity 转场、底部弹层进出、对话框进出、编辑弹层卡片展开）从 iOS/UIKit 节奏换成 HyperOS 样式：强调减速曲线 `cubic-bezier(0.2, 0, 0, 1)` + 明显弹性过冲（进场 spring damping 0.6 / stiffness 420，退场 0.75 / 550）。`SgMotion` 新增转场令牌层，微交互令牌零变动；`SgDialog` 改 `visible` 驱动进出场（含退场动画与文案锁定）并迁移 6 处调用点；Activity 转场 XML 重写并新增 `sg_emphasized` 插值器；所有转场在「减少动态效果」下退化为 snap。

**Verification** — `gradlew :app:compileDebugKotlin` BUILD SUCCESSFUL（仅 2 条既有 statusBar deprecation 警告，与本特性无关）；`gradlew :app:testDebugUnitTest` PASS。独立评审 1 项 critical（MainActivity 编辑弹层进场缺 reduced 守卫）已修复，聚焦复审确认修复完整、无新缺陷、spec 与实现一致。

## [S1] Problem

应用现有的过渡动画是 iOS / UIKit 节奏（`SgMotion` 明文标注「iOS 风格」：ease-in-out 对称曲线、spring damping 0.85 轻回弹）。用户希望把全部过渡动画换成 HyperOS（澎湃 OS）样式：快出慢停的强调缓动 + 明显可见的弹性过冲，整体更有存在感。微交互（按压缩放、开关滑块、聚焦描边等）保持现状。

## [S2] Design

### 工作区说明（流程覆盖）

默认流程应在 `.worktrees/` 创建 linked worktree；本仓库当前检出 `refactor/hyper-architecture`，且改动所依赖的 `app/src/main/java/com/diary/app/ui/memory/`（整包）等源码处于未跟踪 / 未提交状态，worktree 无法携带，且未经用户授权不提交。故在当前工作区直接实施，分支即 `source`。

### S2.1 运动令牌（两层）

`SgMotion`（`ShiGuangDesign.kt`）新增 HyperOS 转场层；既有微交互令牌（`durationFast`、`easingStandard`、`springDamping`、`springStiffness`、`pressScale`、`pressSpring`）数值与语义不变，供按压 / 开关 / 聚焦等继续使用。

| 令牌 | 值 | 用途 |
|---|---|---|
| `easingEmphasized` | `CubicBezierEasing(0.2f, 0f, 0f, 1f)` | HyperOS 强调减速（快出慢停），所有转场 tween |
| `transitionDamping` | `0.6f` | 进场弹簧阻尼：明显回弹（过冲 ≈ 10% 行程） |
| `transitionStiffness` | `420f` | 进场弹簧刚度 |
| `exitDamping` | `0.75f` | 退场弹簧阻尼：利落收敛、轻微回弹 |
| `exitStiffness` | `550f` | 退场弹簧刚度 |
| `dialogScaleFrom` | `0.85f` | 弹窗进场起始缩放（原 iOS 0.94） |
| `durationEmphasized` | `280` | 转场 tween 默认时长（ms） |

辅助函数：`transitionEnter<T>()`、`transitionExit<T>()` 为弹簧 spec（供 `Animatable.animateTo` 等非 Compose 场景用，reduced-motion 由调用点守卫）；`rememberSgTransitionTween(duration)` 在 reduced-motion 下退化为 `snap`。`rememberSgTween` / `sgTweenFast` / `rememberSgSpring` / `pressSpring` 原样保留。

### S2.2 弹窗 SgDialog（visible 协议 + 进出场）

契约从「条件组合 + 仅入场」改为 **`visible` 驱动的进出场**（`ShiGuangComponents.kt`）：

- 签名增加 `visible: Boolean` 首参；调用方**不再**用 `if` 包裹，始终组合、由 `visible` 控制显隐。
- 进场：scale `dialogScaleFrom(0.85) → 1`（`transitionEnter`）+ alpha `0 → 1`（随同一 progress 驱动，clamp 0..1）。
- 退场（新增）：`visible=false` 时播 scale `1 → 0.92` + alpha 淡出（`transitionExit`），动画期间 Dialog 保持组合，播完才停止渲染。
- `onDismiss` 语义不变：父层把 `visible` 置 false；遮罩 / 返回键触发的 `onDismissRequest` 走同一路径。
- `DeleteConfirmDialog` 透传 `visible`，删除 `if (!visible) return` 早退，文案字段空值兜底。
- 全部 6 处调用点（`GroupReminderScreens` 1、`ReminderSettingsSheet` 2、`ConversationHistoryScreen`、`MemoryHomeScreen`、`PrivacySettingsScreen` 各 1）改为 `visible` 传参；按钮处理器保留原副作用，靠翻转状态触发退场。

### S2.3 底部弹层 SgBottomSheet

`MemoryChrome.kt`：进场 `spring(0.9, 400)` → `transitionEnter`（0.6 / 420，明显回弹）；退场 `spring(0.95, 500)` → `transitionExit`（0.75 / 550）。遮罩 alpha 与 `translationY` 沿用 `progress` 驱动（`alpha` 取值 coerce 到 0..1，防弹簧过冲）。关闭仍先播完退场再回调 `onDismiss`。

### S2.4 编辑弹层卡片展开 + Tab 切换

- `MainActivity` `sheetProgress`：进场 `spring(0.9, 420)` → `transitionEnter`；退场 `spring(0.95, 500)` → `transitionExit`。背景「后退」（scale 1−0.08p、上移 28dp）通道不变。
- `NewMemorySheet` 容器变换随 `p` 过冲自然形成 HyperOS 式「落位回弹」：scale / translation 过冲一致；**形状半径** `(16f * (1f - p))` 在 p>1 时为负，须 `coerceAtLeast(0f)`；alpha 已 clamp。
- Tab 切换（`Crossfade`）→ `AnimatedContent` fade-through：进场 `fadeIn + scaleIn(0.96)`（`durationEmphasized` + `easingEmphasized`），退场 `fadeOut`（`durationFast`，220ms）。

### S2.5 Activity 转场 XML

`res/anim/slide_in_right|slide_out_left|slide_in_left|slide_out_right` 重写为 HyperOS 推入，新增 `res/interpolator/sg_emphasized.xml`（pathInterpolator `M0,0 C0.2,0 0,1 1,1`）：

- 进场：位移 22% → 0 + alpha 0.35 → 1 + scale 0.96 → 1，380ms。
- 退场：位移 0 → −12% + alpha 1 → 0.5，380ms；返回方向镜像（340ms）。

### S2.6 减少动效

所有新增转场在 `rememberReducedMotion()` 为 true 时退化为 `snap` / 即时终值：`rememberSgTransitionTween` 内置退化；`SgDialog`、`SgBottomSheet`、`MainActivity` sheetProgress 的进场与退场两侧均有 reduced 守卫（`snapTo` 就位）。

## [S3] Out of Scope

- 微交互：按压缩放、开关滑块、聚焦描边、建议胶囊轮换（`MemoryChatScreen` Crossfade）、加载指示。
- 整屏浮层（对话页 / 设置族 / 历史）的挂载切换：现状即时显示、无入场动画，本次不新增。
- ITGSA 一镜到底（`SharedViewTransition`，系统 SDK 托管）与 `NewMemorySheet` 内部面板展开（`animateContentSize`）。
- 预测式返回（predictive back）。

## Tasks

- [x] T1: 写设计文档（本文件）— acceptance: S1–S3 与任务清单定稿 (covers: S2)
- [x] T2: `SgMotion` 增加 HyperOS 转场令牌与辅助函数 — acceptance: 转场令牌可被调用点引用；微交互令牌数值零变动 (covers: S2.1)
- [x] T3: `SgDialog` 改 `visible` 驱动进出场并迁移 6 处调用点 — acceptance: 进场 0.85→1 弹跳可见，退场有缩放淡出；所有调用点不再以 `if` 包裹 (covers: S2.2)
- [x] T4: `SgBottomSheet` 进出场弹簧换 HyperOS — acceptance: 进场 spring(0.6, 420)、退场 spring(0.75, 550)，遮罩 alpha clamp (covers: S2.3)
- [x] T5: `MainActivity` Tab 切换与编辑弹层换 HyperOS 转场 — acceptance: Tab fade-through+scaleIn；sheetProgress 用转场弹簧；`NewMemorySheet` 形状半径防负值 (covers: S2.4)
- [x] T6: Activity 转场 XML + `sg_emphasized` 插值器 — acceptance: 4 个 XML 引用新插值器与新位移 / 时长 / 缩放 (covers: S2.5)
- [x] T7: 同步《拾光-UI设计规范》§2.7；`compileDebugKotlin` 通过；独立评审 — acceptance: 编译 PASS，评审三项结论齐全 (covers: S2.6)

## Journey log
