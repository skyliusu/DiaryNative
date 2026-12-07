---
feature: memory-waterfall
status: delivered
updated: 2026-11-02
source: refactor/hyper-architecture
---

# 记忆列表 / 瀑布流布局切换

## Report

**What was built** — 记忆主页新增「列表 / 瀑布流」布局选项：顶栏一键切换 + 个性化设置里的持久化开关，两处写同一个 `waterfall_layout` 偏好，首页通过 `AgentPrefs.observeWaterfallLayout` 实时同步。瀑布流使用 `LazyVerticalStaggeredGrid`（手机 2 列 / ≥600dp 3 列），卡片改为紧凑样式（12dp 内边距、`M/d` 时间、首图 1.1:1 封面 + 多图 `+N`、正文最多 8 行），选中/全选/搜索/分组筛选/归档在一镜到底等路径全部复用。

**Verification** — `:app:compileDebugKotlin`、`:app:testDebugUnitTest`（8 项）、`:app:assembleDebug`、`:app:assembleRelease` + debug 签名通过。**未接真机**（`adb devices` 为空），瀑布流观感待装机确认。

## [S1] Problem

用户希望记忆不再固定单列列表，可以切换成瀑布流（两列错落）浏览；需要一个明确、可发现的选项，并且重启后保持选择。

## [S2] Design

### S2.1 偏好

`AgentPrefs`：

```kotlin
fun waterfallLayout(context): Boolean            // 默认 false = 列表
fun setWaterfallLayout(context, value)
fun observeWaterfallLayout(context): Flow<Boolean>
```

用 Boolean 而不是字符串，避免非法值；观察流复用已有的 `observeBoolean`。

### S2.2 入口

1. **首页顶栏**：动作顺序固定为「搜索 / 布局切换 / 更多 / 隐私」。列表模式显示 `GridView` 图标（切到瀑布流），瀑布流模式显示 `ViewAgenda` 图标（切回列表）；点击直接写偏好，Flow 触发本页重组。
2. **个性化 → 记忆布局**：`SettingsSwitchRow("瀑布流", "两列错落展示；关闭则单列列表")`，与顶栏共享同一偏好。

顶栏多一个动作后，`MemoryPageScaffold` 标题加 `weight(1f)` + 单行省略，避免「已归档记忆 + 4 个动作」在窄屏把图标挤出屏幕。

### S2.3 瀑布流渲染

- `LazyVerticalStaggeredGrid(columns = Fixed(if (isWideScreen()) 3 else 2))`
- 左右 16dp、列间距 10dp、行间距 10dp、底部 120dp（避开悬浮底栏）
- `staggeredGridItems(display, key = { it.id })`，key 与列表一致，选中状态、搜索、分组筛选、归档全部复用 `display`

### S2.4 紧凑卡片

`MemoryCard(compact = true)`：

| 项 | 列表 | 瀑布流 |
|---|---|---|
| 内边距 | 16dp | 12dp |
| 时间 | `M月d日 HH:mm` | `M/d` |
| 实时 | 「实时」胶囊 | 5dp 橙色圆点（防挤掉时间） |
| 正文 | 最多 6 行 | 最多 8 行（自然高度差形成瀑布） |
| 图片 | 最多 3 张横排 1.4:1 | 首图全宽 1.1:1 封面；多图右下角 `+N`；无图不占位 |

卡片位置（`boundsInWindow`）改为卡片内部状态，只在 `onClick` 时读取，供一镜到底 / 容器变换使用；不参与组合，不影响滚动。

### S2.5 兼容

- 默认列表，老用户升级后观感不变；
- 选择模式（多选 / 全选 / 归档 / 删除）在两种布局下行为一致；
- 深色 / 浅色、宽屏、减少动效均不受影响。

## [S3] Out of Scope

- 布局切换的转场动画（当前即时切换，避免额外全屏图层）。
- 分组页 / 提醒页的瀑布流（本次只针对记忆主页）。
- 瀑布流卡片长按菜单 / 拖拽排序。

## Tasks

- [x] T1: 设计文档 (covers: S2)
- [x] T2: `AgentPrefs` 偏好 + 观察流 (covers: S2.1)
- [x] T3: 顶栏布局切换 + 个性化开关 (covers: S2.2)
- [x] T4: 瀑布流网格 + 紧凑卡片 (covers: S2.3/S2.4)
- [x] T5: 标题让位修复 + 编译 / 测试 / 打包 (covers: S2.5)

## Journey log

- 2026-11-02：实现列表 / 瀑布流切换；`assembleDebug` / `assembleRelease` 通过。待真机确认两列观感与封面比例。
