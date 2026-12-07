---
feature: recycle-timeline-widget
status: delivered
updated: 2026-11-04
source: refactor/hyper-architecture
---

# 回收站 / 时间轴 / 桌面小组件与快捷方式

## Report

**What was built**

1. **回收站**：删除改为软删除，保留 30 天；回收站页面支持恢复、彻底删除（含图片），删除后首页出现 5 秒「撤销」条；隐私记忆在回收站默认锁定，需 PIN / 生物识别后展示；进程启动自动清理过期条目。
2. **时间轴**：新页面包含「年度回顾」「那年今日」「全部记忆」三部分；年度统计（记忆 / 图片 / 记录天数 / 最常分类 / 最活跃月份），按月分组，点击进入详情。
3. **桌面小组件 + 长按图标快捷方式**：2×2 小组件（记录此刻 / 新建记忆 / 时间轴）；静态 App Shortcuts（新建记忆 / 时间轴 / 搜索 / 隐私记忆），由 `MainActivity` 统一消费 action。

**Verification** — `:app:compileDebugKotlin`、`:app:testDebugUnitTest`（8 项）、`:app:assembleDebug` / `:app:assembleRelease` + debug 签名通过；Manifest 已确认包含 shortcuts meta-data 与 widget receiver，且不再包含通知监听 / 无障碍服务。未接真机：迁移、回收站/隐私遮罩、小组件宿主、快捷方式实际入口待装机确认。

## [S1] 回收站

### S1.1 数据层

- `MemoryEntity` 新增 `deletedAt: Long?`（null = 正常）。
- Room **4→5**：`ALTER TABLE memories ADD COLUMN deletedAt INTEGER`，与实体 nullable 无默认值对齐。
- `MemoryDao`：
  - 所有正常查询（active / archived / reminders / allActive / all / search / byId / observeById / 图片/链接查重 / count / oldest / countInGroup）加 `deletedAt IS NULL`；
  - 新增 `observeTrash`、`trashOlderThan`、`softDelete`、`restore`；
  - `deleteArchived` 只处理未进回收站的归档。
- `MemoryRepository` 增加 `observeTrash / softDelete / restore / trashOlderThan`。
- 彻底删除走 `AgentStore.deleteMemory`：DB 行 + images / thumbs 文件一起清。

### S1.2 撤销与恢复

- `TrashUndoBus` 是**进程级单例**（`StateFlow` + 5 秒计时），保证 ITGSA 详情 Activity 里的删除也能让主页看到撤销条。
- `MemoryViewModel.deleteMemories` 软删除 + 取消提醒 + `TrashUndoBus.offer`；`restoreMemories` 恢复 + 重新排提醒 + 清撤销。
- 主页底部（悬浮底栏上方）显示「已移入回收站（N 条）· 撤销」。
- 详情删除确认文案改为「删除后会移入回收站，30 天内可恢复」。

### S1.3 回收站页面

- 入口：记忆页右上「更多 → 回收站」。
- `TrashScreen`：返回 + 标题「回收站」+「保留 30 天」；列表卡片显示内容 / 首图 / 删除时间 / 剩余天数；恢复 / 彻底删除（二次确认）。
- **隐私**：隐私开启且未验证时，隐私条目不出现在列表，只显示「N 条隐私记忆已隐藏 · 验证查看」；PIN / 生物识别通过后展示，可「重新锁定」。
- 返回 / 系统返回退出；`BackHandler` 优先关闭 PIN 弹层。

### S1.4 自动清理

- `MemoryViewModel` 初始化时清理 `deletedAt < now - 30 天` 的条目（含图片文件）。
- 回收站页面不提供「清空全部」，避免误删；逐条彻底删除。

## [S2] 时间轴

- 入口：记忆页右上「更多 → 时间轴」。
- 数据：`activeMemories` 过滤 privacy（隐私内容留在独立空间），按 `createdAt` 倒序；Room 已排除软删除。
- 顶部：
  - **年度回顾**：当前年（无数据时取最近有数据的一年），统计记忆数 / 图片数 / 记录天数 / 最常记录分类 / 最活跃月份。
  - **那年今日**：同月同日、年份早于今年的最多 3 条，横向卡片。
- 正文：按 `YearMonth` 分组，左侧日期列 + 右侧记忆卡片，点击进详情（带 bounds 容器变换）。
- 空态：「暂无时间轴」。
- 隐私 / 归档不进入时间轴。

## [S3] 小组件与快捷方式

### S3.1 桌面小组件

- `MemoryWidgetProvider` + `res/xml/memory_widget_info.xml` + `res/layout/widget_memory.xml`。
- 2×2，min 110dp；浅/深色资源 `widget_*` colors。
- 内容：拾光 / 记录此刻 / 新建记忆 / 时间轴；整块也可点击新建。
- 不查数据库，`onUpdate` 只构建 RemoteViews，避免 widget 宿主卡顿。
- RemoteViews 只使用 LinearLayout / TextView，间距用空 TextView，避免不支持的 View。

### S3.2 App Shortcuts

- `res/xml/shortcuts.xml` + 四个矢量图标：新建记忆 / 时间轴 / 搜索 / 隐私记忆。
- Manifest MainActivity 挂 `android.app.shortcuts` meta-data。
- action：
  - `com.diary.app.action.NEW_MEMORY`
  - `TIMELINE`
  - `SEARCH`
  - `PRIVACY`
  - （预留 `TRASH`）
- `MainActivity`：
  - `pendingAction`（Compose State）+ `captureShortcutAction`（onCreate / onNewIntent）；
  - `MainShell` 的 `LaunchedEffect` 消费；`singleTask` 已存在；
  - 新建记忆直接开 sheet；时间轴/回收站开页面；搜索/隐私通过 `searchRequest / privacyRequest` 自增传给 `MemoryHomeScreen`；
  - 隐私未配置时打开隐私设置页。

## [S4] 边界

- 删除图片记忆：软删除期间图片保留，彻底删除 / 过期清理时一起删。
- 隐私记忆删除：回收站锁定；验证后可恢复 / 彻底删除。
- 归档隐私记忆：只在隐私空间出现；普通归档页仍排除。
- 时间轴不含隐私/归档/回收站。
- 小组件点击在锁屏/应用锁后由 `pendingAction` 接手，解锁后执行。
- 旧数据升级：v4→v5 只加一列，不改写已有行。

## Tasks

- [x] T1: Room 4→5 + deletedAt + DAO/Repository 软删除
- [x] T2: TrashUndoBus + 5 秒撤销 + TrashScreen（隐私锁定）
- [x] T3: TimelineScreen（年度回顾 / 那年今日 / 月分组）
- [x] T4: 2×2 widget + shortcuts XML/图标 + MainActivity action
- [x] T5: 入口/返回栈/Help + 编译 / 测试 / debug 打包

## Journey log

- 2026-11-04：三个功能一起落地；debug 构建通过，待真机验收。
