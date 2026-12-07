---
feature: memory-detail-page
status: delivered
updated: 2026-11-03
source: refactor/hyper-architecture
---

# 记忆详情页（阅读态）+ 更多菜单

## Report

**What was built** — 点记忆卡片不再直接进入编辑表单，而是先进入截图中的**阅读态详情页**：返回 / 更多两个白圆钮、Hero 标题、时间、`原始输入` 白色卡片，下方按需展示图片与提醒。右上角「更多」菜单包含编辑、分享为图片、深度解析、实时动态、添加到提醒事项、归档 / 恢复、隐私记忆、删除。编辑表单改为从详情页菜单进入；ITGSA 一镜到底（MemoryDetailActivity）与应用内降级（MainActivity）两套宿主共用同一个 `MemoryDetailScreen`。

**图片删除修复** — 编辑表单的图片去重后加载，删除时移除**所有同路径条目**（AI / 分享批量导入可能产生重复，旧逻辑只删一条，看起来删不掉）；详情页图片缩略图右上角直接有删除按钮，点开大图后查看器里也有删除按钮，AI / 分享加入的图片可直接从详情页删除。删除仅更新记忆的图片列表，不动磁盘文件，避免误删其他记忆共用的图片。

**Verification** — `:app:compileDebugKotlin`、`:app:testDebugUnitTest`（8 项）、`:app:assembleDebug`、`:app:assembleRelease` + debug 签名通过；已用 aapt 确认 FileProvider 合并为 `com.diary.app.fileprovider` 且 `res/xml/file_paths.xml` 打包。**未接真机**，观感 / 分享 / 截图待装机确认。

## [S1] Problem

1. 用户希望把「编辑记忆」页改成截图中的阅读式详情页：顶栏只有返回与更多，正文是标题 + 时间 + `原始输入` 卡片，所有操作收进「更多」菜单。
2. 反馈：AI 助手 / 分享流程加入图片后，图片删不掉。

根因（图片）：旧表单对 `images` 不去重，删除用 `images - path`；如果同一路径重复出现（批量导入 / 多次归档），一次只移除一条，界面留下同名图片，看起来「怎么点都删不掉」。

## [S2] Design

### S2.1 页面结构 `MemoryDetailScreen`

- 根 Box：`sgContainerTransform`（从被点卡片展开，复用 HyperOS 容器变换）+ 背景色 `drawRect` 淡入；内容层单独 alpha。
- 顶栏：44dp 白色圆钮（浅色投影 + 发丝线），左返回、右更多。
- 正文（`DetailBody`，`weight(1f)` + verticalScroll）：
  - `Hero` 标题（最多 3 行省略）、`yyyy年M月d日 HH:mm` 时间（`createdAt`）
  - 小节 `原始输入` + 白卡（`DetailSurface`）
  - 有图：`图片` 小节，三列方形缩略图（点击进 `SgImageViewer`）
  - 有提醒：`提醒` 小节，展示完整时间 / 提前量 / 重复
  - 底部 90dp 安全间距
- 页面内观察 `viewModel.observeMemory(id)`：编辑、实时、隐私、提醒、删图后详情自动刷新；记录被删（`null`）→ `onGone` 关闭。

### S2.2 「更多」菜单

| 项 | 行为 |
|---|---|
| 编辑 | 宿主叠出 `NewMemorySheet`（表单提交后 Flow 自动刷新详情） |
| 分享为图片 | 等菜单退场 240ms → `PixelCopy` 截当前窗口 → 写 `cache/shared_images/*.jpg` → `FileProvider` + `ACTION_SEND` 分享 |
| 深度解析 | `SgBottomSheet` + `AiAgent.complete`（文字 + 最近 3 张图），显示加载 / 结果 / 失败原因 |
| 设为 / 取消实时动态 | `setRealtime` 单字段更新 + Toast |
| 添加到提醒事项 | `ReminderSettingsSheet` → `setReminderSchedule`（时刻 + 提前 + 重复）+ 通知权限 |
| 归档 / 恢复记忆 | `setArchived(id, !archived)` 后关闭 |
| 设为 / 取消隐私记忆 | 仅在隐私记忆功能开启时显示；`setPrivacy` + Toast |
| 删除 | `DeleteConfirmDialog` → `deleteMemory`；Flow 变 null → `onGone` |

菜单 / 提醒 / 解析 / 图片查看器打开时，返回键先收起浮层（各层 `BackHandler`），不会直接退出详情页。

### S2.3 宿主接入

- `MemoryDetailActivity`（ITGSA 目标页）：加载实体 → `MemoryDetailScreen`；`onEdit` 叠出表单；编辑时 `BackHandler` 先关表单；退出仍走 `overrideBack` 精准收回卡片。
- `MainActivity` 应用内降级：新增 `detailMemory / detailOriginBounds / detailProgress`，从卡片位置做容器变换；背景缩放与遮罩取 `max(sheetProgress, detailProgress)`，表单叠在详情上时背景保持后退；返回键顺序：表单 → 详情 → 原逻辑。
- 通知 / 超级岛深链改为直接打开详情页。
- 新记忆仍直接打开 `NewMemorySheet`（没有源卡片，从「+」位置居中展开）。

### S2.4 数据层

`MemoryDao.observeById` + `MemoryRepository.observeById` + `MemoryViewModel.observeMemory`；
`setRealtime / setPrivacy / setReminderSchedule` 走单字段 DAO 更新，避免整条覆盖；
`removeImage(id, path)` 读当前实体、过滤该路径后 `saveFull`。

### S2.5 图片删除修复

- 编辑表单：`editing.images.orEmpty().distinct()`；删除用 `filterNot { it == path }`（移除全部同路径）。
- 详情页图片缩略图右上角删除按钮 + `SgImageViewer(onDelete = ...)`：删除后 `removeImage`，Flow 刷新图片列表。
- 磁盘文件保留，避免删除仍被其他记忆引用的共用图片。

## [S3] Out of Scope

- 分享图片的自定义排版（当前截取详情页真实画面）。
- 图片批量管理 / 文件级清理。
- 详情页的富文本 / Markdown 渲染。
- 编辑表单本身的视觉重做（本次只做阅读态详情页 + 图片删除修复）。

## Tasks

- [x] T1: 设计文档 (covers: S2)
- [x] T2: DAO / Repo / ViewModel：单条观察 + 单字段更新 + 删图 (covers: S2.4)
- [x] T3: `MemoryDetailScreen` 页面 / 菜单 / 图片 / 提醒 (covers: S2.1/S2.2)
- [x] T4: `MemoryDetailActivity` 与应用内降级接入详情页 (covers: S2.3)
- [x] T5: 分享为图片（PixelCopy + FileProvider）与深度解析 (covers: S2.2)
- [x] T6: 图片删除修复（表单去重 + 查看器删除） (covers: S2.5)
- [x] T7: 编译 / 单测 / debug + release 打包与 FileProvider 校验 (covers: 全部)

## Journey log

- 2026-11-03：完成详情页、菜单、分享 / 解析、图片删除修复；debug / release 构建通过。待真机确认 ITGSA 返回动画、分享图片清晰度与菜单手感。
