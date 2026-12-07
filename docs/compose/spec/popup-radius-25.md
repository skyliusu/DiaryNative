---
feature: popup-radius-25
status: delivered
updated: 2026-11-03
source: refactor/hyper-architecture
---

# 弹层转场统一 25px 圆角

## Report

**What was built** — 所有“弹出来”的层统一为 **25dp** 圆角（Android 的密度无关像素；1x 下视觉即 25px）：

| 弹层 | 位置 | 改动 |
|---|---|---|
| 对话框 `SgDialog` | `ShiGuangComponents.kt` | `SgShape.xLarge` → `SgShape.popup` |
| 右上「更多」菜单 `SgOverflowMenu` | `MemoryChrome.kt` | `SgShape.large` → `SgShape.popup` |
| 底部弹层 `SgBottomSheet` | `MemoryChrome.kt` | 顶角 24dp → 25dp |
| 聊天「检索范围」 | `MemoryChatScreen.kt` | `SgShape.xLarge` → `SgShape.popup` |
| 记忆详情 / 新建记忆的容器变换 | `MemoryDetailScreen.kt`、`NewMemorySheet.kt`、`SgMotion` | `containerCornerRadius` 24dp → 25dp |
| ITGSA 一镜到底详情 | `MemoryHomeScreen` | 起始半径 20dp → 25dp |

新增令牌：`SgShape.popup = SuperellipseShape(25.dp)`。

**Verification** — 编译 / 8 项单测 / debug + release 打包通过；未接真机，实际 25dp 观感待装机确认。

## [S1] 设计

- 25dp 是**弹层专属**圆角；卡片仍是 20dp、输入框 16dp、胶囊全圆角，避免全局变圆。
- 对话框 / 菜单 / 聊天检索范围用 `SgShape.popup`（超椭圆，和 HyperOS 观感一致）；底部弹层只圆上两角，用 `RoundedCornerShape(topStart = 25.dp, topEnd = 25.dp)`。
- 容器变换的圆角参与 `graphicsLayer` 绘制：`25dp × (1-p) / scale`，展开过程中视觉半径恒为 25dp，最终收拢到 0，避免全屏页边缘出现硬切。
- 对话框 / 菜单的缩放、锚点、临界阻尼不变，只改圆角值，不引入任何新动画层。

## [S2] 注意

- **“25px”按 25dp 实现**：Android 布局单位是 dp；如果强行用物理 px，在高密度屏上只有 ~8dp，会明显偏小。
- 输入条（聊天 28dp 超椭圆）不是弹层，保持原样。
- `SgShape.xLarge`（28dp）仍保留给大卡片容器，未全局替换。

## Tasks

- [x] T1: 新增 `SgShape.popup` + 容器半径 25dp
- [x] T2: 对话框 / 菜单 / 底部弹层 / 检索范围 / 一镜到底统一 25dp
- [x] T3: 编译 / 测试 / debug + release 打包

## Journey log

- 2026-11-03：统一切到 25dp；构建通过。
