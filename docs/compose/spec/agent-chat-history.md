---
feature: agent-chat-history
status: delivered
updated: 2026-10-18
branch: feat/agent-chat-history
commits: ebdf388..5bcf051
---

# Agent 对话历史完整保存

## Report

**What was built** — AI 助手对话始终写入独立会话历史（`chat_sessions` / `chat_messages`，DB v6），不再依赖日记开关。设置项「自动保存对话为日记」只控制是否额外提炼日记；手动保存仍强制生成日记并回填 `diary_id`。新增 `ChatHistoryActivity`：按会话浏览完整消息、删除会话（不删日记）、跳转关联日记。退出时 BackHandler / ON_STOP / onDispose 连发由单飞锁 + 原子进度计数防重；进入历史前同步 flush，避免列表看不到刚聊内容。

**Verification** — `compileDebugKotlin` PASS；`compileDebugUnitTestKotlin assembleDebug` PASS；`testDebugUnitTest --tests ChatPersistTest --tests ChatDiaryExtractorTest` PASS（10 tests, 0 failures）；复审 `fb329ca..5bcf051` 四项 PASS。

**Journey log**
- 离开页时 BackHandler + ON_STOP + onDispose 会连发三次保存：只靠 Compose state 在 post 后回写会 TOCTOU 重复插入；须在 worker 写完原子进度后再解锁。
- `db.insert` 失败返回 -1 而非抛错；`diary_id` 回填必须 `> 0`，否则会覆盖已有关联并错误推进进度。
- 历史列表 `remember { dbQuery() }` 不会自动失效：打开前同步 flush + ON_RESUME 重载 + 以 `updatedAt` 作 cache key。
- 会话创建失败时不要写 `session_id=-1` 孤儿消息，也不要推进 history 进度。

## [S1] Problem

App 内 AI 助手的对话目前只在退出时被「提炼成日记」，原始对话全文不会独立留存。用户希望完整对话记录始终保存下来，可在应用内回看；是否额外写成日记由设置开关控制，而不是「开关关掉就连对话也没了」。

## [S2] Design

### 存储

新增独立对话历史，不与日记共用正文字段：

- `chat_sessions`：`id`、`title`、`created_at`、`updated_at`、`diary_id`（可空，指向提炼出的日记；代码中无日记时用 -1）
- `chat_messages`：`id`、`session_id`、`role`（`user` | `assistant`）、`content`、`sort_order`

`DatabaseHelper` 版本升到 6，升级时 `CREATE TABLE IF NOT EXISTS` 上述两表。

标题规则：取会话内第一条非空用户消息前 20 字（截断不加省略号）；若无用户消息则用「AI对话 yyyy-MM-dd HH:mm」。

### 保存时机

助手页每次会话（打开到离开的这一段聊天）对应一条 `chat_sessions`：

1. **始终**把尚未入库的完整对话消息写入会话历史（不依赖日记开关）。
2. 同一次助手停留内多次触发保存时，**更新同一 session** 并追加新消息，不新建会话；单飞锁 + 原子进度计数保证退出连发不重复插入。
3. 离开助手页（返回、ON_STOP、onDispose）时触发保存；打开对话历史前会同步 flush 历史（不含日记）。

### 日记提炼（开关仅控这里）

- 设置项「自动保存对话为日记」继续默认开启；**只**控制是否额外调用 `ChatDiaryExtractor` 写日记。
- 开关开：对尚未写入日记的消息做 AI 提炼（失败则原文整理），插入日记，并把 `chat_sessions.diary_id` 指到该日记（仅当 `insertDiary > 0`）。
- 开关关：只写对话历史，不创建日记。
- 手动「保存对话」按钮：写入对话历史后，**额外**强制提炼一篇日记（不受开关限制），并回填 `diary_id`。
- 日记阶段失败不回滚历史进度；`diaryCount` 仅在日记插入成功后推进。

### UI

- AI 助手顶栏增加「对话历史」入口，打开 `ChatHistoryActivity`。
- 列表：标题、日期、消息数、是否已生成日记；ON_RESUME 刷新。
- 详情：按顺序展示 user/assistant 气泡；可删除该会话（不删已生成的日记）。
- 会话详情提供「查看日记」跳转（`diary_id > 0` 时）。

### 错误行为

- 落库失败时手动保存路径 Toast 提示；自动路径静默失败并保留未保存标记，下次离开重试。
- `diary_id` 仅在日记插入成功后回填。

## [S3] Out of Scope

- 外部 Agent / MCP 提交的对话导入
- 云同步对话历史
- 编辑已存消息、跨设备合并
- 导出对话历史为独立文件（日记导出逻辑不变）

## Tasks

- [x] T1: 增加 chat_sessions / chat_messages 表与 CRUD — acceptance: DatabaseHelper v6 可插入、按时间列出、删除会话及消息；现有日记 API 不回归 (covers: S2)
- [x] T2: 助手页始终持久化完整对话 — acceptance: 退出助手后即使日记开关关闭，历史中仍有完整会话与消息 (covers: S2)
- [x] T3: 日记提炼仅由开关控制并回填 diary_id — acceptance: 开关开则生成日记并关联；开关关则无新日记；手动保存仍强制生成 (covers: S2)
- [x] T4: 对话历史列表与详情页 — acceptance: 从助手顶栏可进入，查看消息、删除会话、跳转关联日记 (covers: S2)
- [x] T5: 设置文案与单测 — acceptance: 开关副标题标明只影响日记；ChatSession 持久化相关纯逻辑单测通过 (covers: S2)
