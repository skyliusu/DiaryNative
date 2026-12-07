# Kotlin → Rust 屏幕映射（进行中）

> 真源：`docs/rust/PLAN.md`。Kotlin 版在 P5 验收前仍是唯一可发版。
> **app-rs 当前版本：versionCode 129 · versionName 4.0.0-rc1**，图标与主包一致。

| Kotlin | Rust | 阶段 | 状态 |
| --- | --- | --- | --- |
| `MemoryHomeScreen` + 筛选/卡片 | `home.rs` | P1 | ✅ 列表/筛选/搜索/空态/瀑布流 |
| `MemoryDetailScreen` | `detail.rs` | P2 | ✅ 阅读/编辑/删除/图片查看（真图 data URL，P3-4）/提醒入口 |
| `NewMemorySheet` 主表单 | `editor.rs` | P2 | ✅ 标题/正文/分类/分组/图片选图 |
| `TimelineScreen` | `timeline.rs` | P3 | ✅ 按月分组 |
| `TrashScreen` | `trash.rs` | P3 | ✅ 恢复/彻底删除 |
| `GroupsScreen` + 组详情 | `groups.rs` | P3 | ✅ CRUD |
| `MemoryChatScreen` | `chat.rs` + `pronto-core/llm.rs` | P3/P5 | ✅ UI + **真 LLM**（配置回落 mock）+ **消息带图**；历史对话已改独立路由页（列表/详情/继续/删除） |
| `SettingsPages` | `settings.rs` | P3 | ✅ 全入口导航 |
| `PersonalizationScreen` | `settings.rs` + `prefs.rs` | P3 | ✅ 主题色/深浅色/瀑布流/背景图（相册选图 → 1440px 内联 data URL） |
| `BackupToolScreen` | `settings.rs` + `pronto-core/backup.rs` + `webdav.rs` | P3 | ✅ 明文/加密 SGB1（Kotlin v2 兼容）+ SAF 导入导出/分享 + WebDAV + WorkManager 自动周期 + 仅充电/范围/含图片 + 内嵌图片/会话/识记命令桥恢复 |
| `PrivacySettingsScreen` | `settings.rs` + `prefs` | P3 | ✅ PIN/诱饵 PIN/生物识别/自动上锁/FLAG_SECURE；PIN 与诱饵 PIN 均为 PBKDF2 加盐哈希 |
| 图片选图 | `images.rs` + `ImagePickerBridge` | P5 | ✅ 编辑器/聊天草稿图 + 消息渲染 |
| `RemindersScreen` | `reminders.rs` | P4 | ✅ 列表/清除 |
| `ReminderSettingsSheet` | `detail.rs` ReminderSheet | P4 | ✅ 时间/提前/重复 |
| Alarm + Boot 重排 | `ReminderSync` + `BootReceiver` + `pronto-core/reminder.rs` | P4 | ✅ 规则库/立即同步/取消对账/触发重校验/完成动作/时间与时区重排；72h 真机 ⏳ |
| 深链 | `deeplink.rs` + intent-filter | P4 | ✅ 严格 scheme/正 id/队列/磁盘兜底/隐私守卫/通知与小组件动作 |
- 深链：`deeplink.rs` 用进程级 INBOX + 代数，App 每 300ms 轮询落地路由（运行中跳转已修，JNI 跨线程写信号不可行）。
| 应用锁 | `AppLockRs` + 设置页 | P4 | ✅ PBKDF2 PIN/生物识别/PIN 兜底/超时重锁/FLAG_SECURE |
| MCP | `pronto-core/mcp.rs` + `McpServerService` | P4 | ✅ Streamable HTTP JSON/SSE/会话/202/Origin/Content-Type/Bearer/自测/官方 SDK 探针回归/前台壳 `START_STICKY` 自动恢复监听；`memory_save` 经命令桥入队并主动唤醒主包消费 |
| 图标 | `AppIconSwitcherRs` + activity-alias | P3 | ✅ 默认/玻璃/单色切换 |
| 通知记忆 | `NotificationMemoryService` + `notification_memory.rs` | P3 | ✅ 开关/应用与关键词过滤/去重/JNI 命令桥/系统授权状态与一键跳转/独立空间隔离与列表；真机权限矩阵 ⏳ |
| 版本 | 4.0.0 (140) | — | ✅ 接管包：`com.diary.app` 覆盖安装，数据原地接管 |
| 写权 | `pronto-ui/src/writer.rs::DirectRepository` | P5 | ✅ owner 模式 Rust 唯一写者（直写 Room 库，`db_write` 15 条 SQL）；写路径真机冒烟 ⏳ |
| 平台：小组件/通知/生物识别 | Kotlin 壳 | P4 | ✅ 2×2 小组件、通知动作、生物识别已接入 app-rs |
| 真 LLM / 图片选图 / 加密备份 | — | P5 | ✅ 见上表；LLM 已异步化（P3-2）、WebDAV 手动+**自动备份**（P3-1/P0-2） |

## 数据

- Provider 方案 C 真数据 + 会话 Store 写；样例 B 兜底
- UI 偏好：`files/ui_prefs.json`（主题色/瀑布流/深色）
- UI 规格与逐屏对齐状态：`docs/rust/UI-PARITY.md`（令牌对应 / 逐屏落点 / 已知差异）
- 私有目录：由 Kotlin 注入 `filesDir`（`pronto_core::paths`），Rust 不再拼包名路径；
  包名/写权/schema 契约见 `docs/rust/P1-boundary.md`
- 数据通道：冷启动有水位走 `?since=` 增量（水位 `files/sync_marker.json`，`remote_payload.json`
- 卡片缩略图：主包 `MemoriesExportProvider` 的 `/thumbs` 导出 base64 → app-rs `injectThumbs()` 写 `files/thumbs.json` → `pronto_core::image::remote_thumb` 优先命中（跨包私有目录图片不再是空白）。
  由 Rust 写），增量不可信自动回退全量；写命令走 `CommandBridgeProvider` peek+ack
- 跨包数据（缩略图/导出/命令）：走正式版 `MemoriesExportProvider` 与 app-rs `CommandBridgeProvider`；主包 stopped 时查询返回 null，主页会提示先打开一次主包。
