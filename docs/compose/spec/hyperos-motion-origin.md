---
feature: hyperos-motion-origin
status: delivered
updated: 2026-11-02
source: refactor/hyper-architecture
---

# HyperOS 动效补全：点击处展开 + 整页转场

## Report

**What was built** — 修复编辑弹层「从右下角弹出」的根因（`graphicsLayer` 默认锚点是中心，旧代码却按左上角算平移）；新增统一的点击原点记录（根容器在 `PointerEventPass.Initial` 记录最近一次按下的窗口坐标），编辑弹层 / 对话页「+」/ 底栏「+」/ 深链兜底全部从真实点击处展开；设置、对话、历史等全屏浮层补上 HyperOS 推入 / 返回转场；顶栏「更多」菜单与遮罩补上进出场，并抽成 `SgOverflowMenu` 三处复用。

**Verification** — `:app:compileDebugKotlin` BUILD SUCCESSFUL；`:app:testDebugUnitTest` PASS（新增 `HyperosMotionTest` 8 项：起始缩放、缩放锚点换算、窗口偏移、点击点转锚点矩形）；`:app:assembleDebug` BUILD SUCCESSFUL。**未接真机**（`adb devices` 为空），观感验收待装机。

## [S1] Problem

用户反馈两件事：

1. 「弹出来的动画是从右下角弹出来，不是从点击的地方弹出来」。
2. 希望整体过渡动画适配 HyperOS。

根因不是观感参数，而是**坐标系 bug**。`NewMemorySheet` 用 `graphicsLayer` 的 `translationX/Y` 模拟「以点击元素左上角为锚点」：

```kotlin
scaleX = s; scaleY = s
translationX = origin.center.x * (1f - s)
translationY = origin.center.y * (1f - s)
```

但 Compose `graphicsLayer` 的 `transformOrigin` 默认是 **Center**。设图层中心为 `c`、点击元素中心为 `o`，该变换的不动点是：

```
p = c + o
```

即「屏幕中心 + 点击位置」。卡片在列表中部时，不动点落在屏幕右下；无 `originBounds` 时旧代码把锚点写成 `size`（右下角），不动点更远。于是无论点哪里，弹层都从右下角方向长出来。

此外，设置 / 对话 / 历史等全屏浮层此前是 `if (open)` 瞬间挂载，没有转场；顶栏「更多」菜单也是瞬间出现。

## [S2] Design

### S2.1 点击原点（`ui/HyperosMotion.kt`）

- `SgTapPoint(inWindow, onScreen, atMillis)` + `SgTapOriginState.recent(1200ms)`。
- `Modifier.sgRecordTapOrigin(state)`：根容器在 `PointerEventPass.Initial` 观察按下，**只记录不消费**；因此按钮 `onClick` 翻转状态时原点已就绪。同时记录窗口坐标与屏幕坐标（后者留给 `Dialog` 等独立窗口）。
- `SgTheme` 注入 `LocalSgTapOrigin`；`MainActivity` 在 `SgTheme` 内用 `Box` 包住全部内容并挂记录器，弹层作为其后代都能读到。
- `SgTapPoint.rectAround(56.dp)`：没有显式 bounds 时，用最近点击点造一个 56dp 锚点矩形。

### S2.2 容器变换（`Modifier.sgContainerTransform`）

以 `transitionProgress` 驱动，**全部在 `graphicsLayer` 绘制阶段读取**，不触发逐帧重组：

| 项 | 规则 |
|---|---|
| 锚点 | `transformOrigin = (o.center - rootTopLeft) / layerSize`，显式设置，不再用 translation 模拟 |
| 起始缩放 | `max(元素宽/图层宽, 元素高/图层高)`，钳制 `0.10–0.60`；元素越宽起点越大 |
| 兜底 | `origin = null`（深链 / 通知）→ 居中 `0.92→1`，绝不从角落出现 |
| 圆角 | `25dp × (1-p) / scale`，视觉上始终是 25dp 在收拢 |
| 容器显影 | 图层 alpha 在 18% 进度内到 1（表面先到位） |
| 内容显影 | `NewMemorySheet` 内部 Column 独立 alpha，20%→70% 淡入（文字不被压扁） |

`NewMemorySheet` 不再假设根节点在 `(0,0)`，用 `onGloballyPositioned` 取图层窗口位置，把卡片 / 按钮的窗口坐标换算到局部坐标（分屏、桌面窗口、刘海屏下同样正确）。

调用点：

- 记忆卡片 → `MemoryHomeScreen` 回传卡片 `boundsInWindow`。
- 底栏「+」→ `MemoryBottomBar` 回传 56dp 按钮 bounds。
- 对话页「+」→ `MemoryChatScreen.onNewMemory` 改传按钮 bounds。
- 以上任一为 `null` 时用 `recentTapRect()`；通知 / 超级岛深链显式传 `null`（居中）。

### S2.3 整页转场

`SgAnimatedPage`（2026-11-02 性能版：单一 graphicsLayer，替代原先的
`AnimatedVisibility + fadeIn + slideIn + scaleIn` 三层合成）：

- 进场 300ms：位移 1/6 屏宽 + `scale 0.94→1` + 淡入，`easingEmphasized`。
- 退场 220ms：右移 + `scale→0.94` + 淡出，`easingAccelerate`。
- 覆盖对象：对话页、历史对话、设置中心、AI 设置、隐私、个性化、数据管理、帮助、关于（退出动画播完才移除）。
- 详细性能约束见 `hyperos-120fps.md`。

### S2.4 菜单

`SgOverflowMenu`（`MemoryChrome.kt`）：遮罩 140ms 淡入淡出；菜单以自身右上角为锚点 `scale 0.90→1`（200ms）+ 淡入；关闭 160ms 反向。三处复用：记忆主页、分组页、提醒页。

### S2.5 令牌

`SgMotion` 新增：`easingDecelerate / easingAccelerate`、`durationPage(300) / durationPageExit(220)`、`pageScaleIn(0.94)`、`containerMinStartScale(0.10) / containerMaxStartScale(0.60) / containerCornerRadius(25.dp)`。既有微交互令牌不变；弹簧仍为临界阻尼（2026-11-01 去回弹决议）。2026-11-03 晚把所有弹层圆角统一到 25dp：`SgShape.popup`（对话框 / 菜单 / 聊天检索范围）+ 底部弹层顶角 25dp。

## [S3] Out of Scope

- `SgDialog` 仍从中心缩放（HyperOS 系统对话框行为）；未做独立 Dialog 窗口的点击原点换算。
- 底部弹层（`SgBottomSheet`）保持「从底部滑入」，不做从点击行展开。
- ITGSA 一镜到底（系统接管）与 Activity XML 转场未改。
- 预测式返回。

## Tasks

- [x] T1: 写设计文档 — acceptance: 根因 / 方案 / 验证方式齐全 (covers: S1/S2)
- [x] T2: `HyperosMotion.kt`：点击原点 + 容器变换 + 整页 / 菜单转场辅助 (covers: S2.1/S2.2/S2.3/S2.4)
- [x] T3: `NewMemorySheet` 改用 `sgContainerTransform`，内容分层淡入 (covers: S2.2)
- [x] T4: `MainActivity` / `MemoryChatScreen` / `MemoryBottomBar` 接入真实点击 bounds (covers: S2.2)
- [x] T5: 全屏浮层接入 `AnimatedVisibility` 转场 (covers: S2.3)
- [x] T6: 菜单抽 `SgOverflowMenu` 并接入三处 (covers: S2.4)
- [x] T7: 单测（8 项）+ 编译 + 打包；同步设计规范 §2.7 (covers: 全部)

## Journey log

- 2026-11-02：定位 `transformOrigin` 默认中心导致的锚点偏移；实现容器变换与原点记录；补齐全屏浮层与菜单转场；`assembleDebug` 通过。待真机确认手感。
