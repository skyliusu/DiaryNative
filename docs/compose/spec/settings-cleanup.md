---
feature: settings-cleanup
status: delivered
updated: 2026-11-04
source: refactor/hyper-architecture
---

# 设置精简：移除通知记忆 / 快捷功能 / 辅助功能

## Report

**What was changed** — 设置中心「偏好配置」只保留 **AI 功能 / 隐私记忆**，移除三项：

- **通知记忆**：删除设置页、导航状态、返回栈、页面入口，并从 `AndroidManifest.xml` 移除 `NotificationMemoryService`（不再监听系统通知、不再自动转记忆）。
- **快捷功能**：删除设置页与入口；`QuickSettingsScreen.kt` 删除；其中「截屏后台分析」依赖的无障碍截屏服务同时停用。
- **辅助功能**：删除设置页与入口；从 manifest 移除 `SnapMemoryService` 的 AccessibilityService 声明（不再出现在系统无障碍列表，不再自动/手动识屏）。

同时清理：

- `MemorySettingsScreen` 的三个 `onOpen*` 参数与对应行；
- `MainActivity` 的三个页面状态、import、back 分支、`SgAnimatedPage` 覆盖层；
- `HelpScreen` 中依赖这三个入口的 FAQ（通知权限、Shizuku 截屏），通知提醒 FAQ 改为系统通知设置；
- `docs/compose/spec/hyperos-motion-origin.md` 的页面覆盖列表。

**Verification** — `:app:compileDebugKotlin`、`:app:testDebugUnitTest`（8 项）、`:app:assembleDebug` / `:app:assembleRelease` + debug 签名通过；未接真机，需确认设置页排版、返回栈、系统通知/无障碍列表中不再出现拾光。

## [S1] 为什么

- 三个入口都依赖敏感或高维护成本的能力（通知使用权 / 无障碍），但使用频率低；
- 设置页被 5 个入口挤满，核心的 AI 与隐私记忆不够突出；
- 通知记忆和自动识屏在后台运行，入口删除后如果保留服务会出现「关不掉的后台行为」，因此一并停用服务声明。

## [S2] 保留 / 不保留

| 项 | 处理 |
|---|---|
| 设置入口 / 页面 / 路由 | 删除 |
| `NotificationMemoryService` 声明 | 删除；类源码保留，便于以后以新形态回归 |
| `SnapMemoryService` 声明 | 删除；类源码保留，既有「识记」数据仍在数据库 |
| 既有识记 / 通知记忆生成的数据 | 保留，不迁移、不清空；数据管理里仍可看到识记计数 |
| 相关 SharedPreferences | 保留键，不再读取；不影响升级 |
| 帮助 FAQ | 删除过时条目，通知提醒改为系统设置 |

## [S3] 回归方式（如果以后要做）

不建议恢复成设置页，优先考虑：

- 分享面板 / 系统分享目标：用户主动分享才归档；
- 桌面快捷方式 / App Shortcuts：新建、搜索、隐私空间；
- 桌面小组件：今日回顾 + 快速记录；
- 截屏能力改成系统分享或手动导入，避免无障碍权限。

## Tasks

- [x] T1: 设置页三行 + 三个 `onOpen*` 参数删除
- [x] T2: MainActivity 状态 / back / 覆盖层 / import 清理
- [x] T3: 删除三个设置页文件
- [x] T4: manifest 停用通知监听 / 无障碍服务
- [x] T5: Help FAQ 更新 + 文档
- [x] T6: 编译 / 测试 / debug + release 打包

## Journey log

- 2026-11-04：按需求移除三个入口并停用后台服务；设置页保留 AI / 隐私记忆。
