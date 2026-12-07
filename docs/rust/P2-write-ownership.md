# P2 写权实验与决策（Rust × Room 共存期）

> 状态：**决策已定**；Rust 写层已落地并编译验证；真机复测待设备。
> 关联：`docs/rust/PLAN.md` §5（数据兼容）/§6（阶段与写权）、`docs/rust/P1-boundary.md` §1（C2 单一写权）、`rust/MIGRATION.md`。
> 实验脚本：`tools/room-write-probe/probe.py`（SQL 语义层）、`tools/room-write-probe/device-probe.sh`（真机复测）。
> 2026-11-30 补充：并存期提醒的 AlarmManager 唯一所有者是 **app-rs**。Rust UI 写 `reminders.json` 后立即请求 `ReminderSync.sync`；主包 `RustCommandClient` 消费 `memory.setReminder` 时只取消主包旧 Alarm，不再重复 schedule。Room 仍是业务表唯一写者，Alarm 所有权与数据库写权独立。

## §0 结论（先看这里）

1. **并存期（P2–P4）：Kotlin Room 是唯一写者**，Rust 保持只读 + 写命令经桥接回 Kotlin。
   决定性证据是实验 E4：Rust 直写数据库时，Kotlin Room 的 `Flow`/查询**不会**被通知（跨连接失效通知不成立），
   会让正在显示的列表静默过期。
2. **切换后（P5+，正式包名切回 `com.diary.app`、Kotlin UI 退场）：Rust 是唯一写者**。
   Rust 侧写库能力本轮已验证：单事务 20 行 13.64 ms、回滚原子、Room 指纹（`user_version` + `identityHash`）不变、
   `integrity_check = ok`；写层代码 `rust/crates/pronto-core/src/db_write.rs` 已落地。
3. 两个阶段共同的硬约束：**单写者**（E3）、**绝不 DDL**（E6）、`user_version` 必须仍是 7 且 `room_master_table.identityHash` 原样（E1）。
4. **不做双写**：不做「Rust 与 Room 同时写」，也不做「按表分区各写一半」——都会把一致性判断推给人，回归面失控。
5. **2026-12-02 P5 接管已落地**：release 包回到 `com.diary.app` 并覆盖安装成功，owner 模式下 Rust 直接打开 `shiguang.db` 读写。写仓库切到 `pronto-ui/src/writer.rs::DirectRepository`（`Repository` 实现，`submit` 经 `db_write::from_command` → `WriteCommand` 单事务落库，不再写 `commands.jsonl`）；Kotlin 侧的 `MemoriesExportProvider`/`pullCommands` 注入只在 debug `com.diary.app.rs` 壳里保留。启动时由 `MainActivity.setOwnerData()` 一次读库灌入 Rust store，之后库是唯一真相。**写路径本机真机尚未跑通验证（设备中途断开），需补一轮写冒烟后再对外宣称接管完成。**

## §1 为什么先做实验，以及本机限制

写权是 P2 的第一个岔路口：选错会让后续 UI 迁移和真机联调反复返工。PLAN 里原计划「存进副本库 + 双向打开」验证，
本机受限，实际分成两层补齐：

| 层 | 限制 | 本轮做法 |
| --- | --- | --- |
| 设备 | `adb devices` 为空，SDK 里没有 emulator/AVD | 用宿主的 Python 3.12.14 + SQLite 3.53.1 做 SQL 语义层实验（E1–E6） |
| 宿主 C 编译器 | 无 `gcc`/`clang`/`ld`，rusqlite bundled 无法在 host 链接 | Rust 侧拆成「纯逻辑（host 单测）」+「`#[cfg(target_os="android")]` 连库部分」 |
| Android 编译 | 有 NDK r27c | `cargo check -p pronto-ui --target aarch64-linux-android` + 真 `.so` 符号验证 |

**方言风险（已规避）**：minSdk 26（Android 8）上 Room 用的是**系统 SQLite ≈3.18**，而 Rust 侧用 **bundled 3.46**。
两者文件格式互通，但写侧要避开 3.18 之后才有的语法。本轮 SQL 只用最基础的 `INSERT`/`UPDATE`/`DELETE`/`BEGIN IMMEDIATE`，
没用 `UPSERT`（3.24+）、`RETURNING`（3.35+）、`VACUUM INTO`（3.27+，只在 Rust bundled 的探针里用，不写用户库）。

## §2 实验结果（可直接引用）

合成 Room 形态库：`room_master_table`（id=42 + 占位 identityHash）、`PRAGMA user_version = 7`、
`memories` 22 列 + `updatedAt`/`source` 两个索引、`List<String>` 列存 `org.json` 风格 JSON 文本。

| 编号 | 问题 | 做法 | 结果 |
| --- | --- | --- | --- |
| E1 | Rust 口径写库后 Room 还能不能打开 | 单事务插 20 行、软删 1 行、按 `updatedAt DESC` 读回 | 写入 **13.64 ms**；软删后 live=19；排序 `[3,20,19]`；tags 往返 `["人物:张三"]`；`integrity_check = ok`；`user_version` 7→7；identityHash 未变 → **Room 校验通过** |
| E2 | 事务原子性 | 事务内插 20 行后 `ROLLBACK` | 行数 20→20，**原子** |
| E3 | 单写者语义 | A 持 `BEGIN IMMEDIATE`，B 抢写 | `busy_timeout=0`：**4.58 ms** 即 `database is locked`；`busy_timeout=3000`：阻塞 **3328.13 ms** 仍 locked；A 释放后重试 **1.52 ms** 成功 |
| E4 | **跨连接失效通知** | 同一连接装 TEMP 触发器，另一连接写入后读 invalidated 计数 | 同连接写 → 1；**另一连接写 → 仍 1，未通知**。结论：Rust 直写时 Room 的 Flow/查询**不会自动刷新** |
| E5 | 只读连接能否看到新提交 | 只读连接计数 → 另一连接插 1 行 → 再计数 | 20→21，**不重开连接即可见**（WAL 下每条语句都是新快照） |
| E6 | 误动 schema 会怎样 | 做一次 `ALTER TABLE memories ADD COLUMN` | Room 判为 schema 变化，**直接拒绝打开** → 绝不 DDL 这条红线有实测支撑 |

## §3 三条候选路线

| 路线 | 写者 | 失效通知 | 迁移/回归面 | 评价 |
| --- | --- | --- | --- | --- |
| **A. 并存期 Kotlin 写 + Rust 只读**（推荐） | Kotlin Room | 天然有效 | 小：Rust 只新增写命令桥 | 与 E4 兼容；两个 app 并存时 UI 都不会静默过期 |
| B. Rust 写 + Kotlin 读 | Rust | **失效**（E4） | 大：要引入跨端主动失效 | 只适合 Kotlin UI 已退场的阶段 |
| C. 双写 / 按表分区 | 两个 | 部分失效 | 最大：冲突解决、顺序、回滚 | **否决**：一致性责任落到人，无法自动验证 |

## §4 决策

**A（P2–P4 并存期）+ B（P5+ 切换后），按阶段切换，不做双写。**

- E4 ⇒ 并存期不能让 Rust 直写。若坚持，只能靠 `InvalidationTracker` 的受限 API 主动通知，
  而它本身是 Room 的 `@VisibleForTesting`/内部约定，版本升级就可能变；且两个 UI 都要各自处理刷新。
- E3 ⇒ 任何阶段都必须单写者；第二写者即使有 `busy_timeout=3000` 也只是「等 3.3 s 再失败」，不是排队。
  所以写路径要「短事务 + 失败可见」，不做无界重试。
- E6 ⇒ schema 只由 Kotlin 的 Room 迁移（`MIGRATION_1_2 … MIGRATION_6_7`）改；Rust 侧 SQL 全部与列名绑定，不含任何 DDL。
- E1 ⇒ 切换后性能不是问题：20 行 13.6 ms，用户单条操作用不到这个量级。
- E5 ⇒ Rust 只读实现可以很简单（现有 `db.rs` 的 `READ_ONLY + query_only=1` 就够），
  不需要为「看到最新数据」做连接重开或缓存失效。

## §5 桥接契约（并存期的写命令）

Rust UI 的写操作**不碰数据库**，走命令桥回 Kotlin：

```
pronto-ui（Dioxus） → JNI NativeBridge → Kotlin MemoryCommandHandler → Room 事务 → 返回结果
```

最小命令集（P2 只做前五条，提醒第六条留给 P3）：

| 命令 | 参数 | Kotlin 侧动作 |
| --- | --- | --- |
| `CreateMemory` | `requestId`, 22 字段（id 由 Kotlin 分配） | `@Insert`，返回新 id |
| `UpdateMemory` | `requestId`, 完整行 | `@Update` |
| `SoftDelete` | `requestId`, id, at | `deletedAt = at, updatedAt = at` |
| `Restore` | `requestId`, id, at | `deletedAt = null, updatedAt = at` |
| `Purge` | `requestId`, id | `@Delete` |
| `SetReminder` | `requestId`, id, at, leadMin, repeat | 更新后调 `ReminderSync.sync` |

约定：

- **幂等**：`requestId` 由 Rust 侧生成（UUID 或时间戳+计数），Kotlin 侧进程内 LRU 去重，防重试导致重复插入。
- **失败语义**：返回 `{ok, code, error}`；Rust 侧**不自动重试写**（避免重复），由 UI 提示用户。
- **体积**：单条命令走 JSON 字符串（22 字段 ≈ 1–3 KB），远低于 JNI 建议上限；批量导入另开 `BulkImport` 通道。
- **时序**：命令在 UI 线程外执行，结果回到 Dioxus 的 `Signal`；Rust 侧不持有 Room 连接。

### §5.1 已落地的线格式（P2-4）

Rust 侧不再只是「契约」，队列已经实现并可单测（`pronto-core/src/commands.rs`）：

| 项 | 取值 |
| --- | --- |
| 队列文件 | `filesDir/command_queue.json`（pretty JSON 数组，随进程重启仍在） |
| `protocolVersion` | `1`（`MemoryCommand` 缺省即 1，反序列化容忍缺字段） |
| `requestId` | `"{kind}-{now_ms}-{进程内序号}"`，如 `memory.softDelete-1764412345678-3` |
| `kind` | `memory.create` / `memory.update` / `memory.softDelete` / `memory.restore` / `memory.purge` / `memory.setReminder` / `group.create` / `group.rename` / `group.delete`（`kind::is_known` 校验） |
| 去重 | `submit` 按 `requestId` 去重，重复提交返回 `SubmitOutcome::Duplicate` |
| 上限 | `MAX_PENDING = 512`，超出返回 `Rejected("命令队列已满")`，**不丢旧命令** |
| 落盘失败 | 内存队列回滚后返回 `Rejected("写命令队列失败: …")`，UI 必须提示用户（不自动重试） |
| 取出 | `take(limit)` 取出即重新落盘（消费端崩溃也不会重复执行同一条，但会丢已取出未执行的命令——消费端要先执行再取下一批） |

**消费端已闭环（P2-7）**：Kotlin 不再直接读文件，而是走 ContentProvider 的 `peek + ack`
（见 §5.2）——Rust 侧 `take()` 只留给同进程场景，跨进程一律「先执行、再 ack」，避免崩溃丢命令。

### §5.2 跨进程通道（P2-7）

| 角色 | 组件 | 说明 |
| --- | --- | --- |
| 生产（Rust UI） | `app-rs` `CommandBridgeProvider` | authority `com.diary.app.rs.commands`，`exported=true`，`readPermission`/`writePermission` = 自定义 `signature` 级权限 `com.diary.app.rs.permission.BRIDGE`；代码内另做一次同签名比对 |
| 取命令 | `contentResolver.query(authority/pending?limit=64)` | 单行 `MatrixCursor(_id, payload)`，`payload` = `{"protocolVersion":1,"pending":N,"commands":[…]}`；`limit` 上限 128 |
| 回执 | `contentResolver.call(authority, "ack", null, {"requestIds": "[\"id1\",…]"})` | 返回 `Bundle{remaining: Int}`（Rust 侧剩余 pending），`-1` 表示无法确认；成功命令才 ack，失败留队列 |
| 消费（正式版） | `com.mt.pronto.data.bridge.RustCommandClient` | `pullAndApply()`：query → 校验 `protocolVersion==1` → `RoomDatabase.withTransaction` 逐条执行 → ack；`requestId` 记 `SharedPreferences("rust_bridge_applied")` 防重放（重放时跳过但照样 ack） |
| 触发点 | 正式版 `MainActivity.onCreate` | `lifecycleScope.launch(Dispatchers.IO)`，失败静默；app-rs 未安装 / Provider 不可用时只返回 `error="provider-unavailable"` |
| 行数自检（P2-5） | 正式版 `/count` + app-rs 启动比对 | `MemoriesExportProvider` 的 `/count` 返回 `{"memories":N,"groups":M}`；app-rs 冷启动把它与 Rust 解析出的条数比对，写进 `files/inject_status.txt`（`providerCount=… match=…`） |

命令种类与 Room 落库映射：

| kind | 正式版执行 |
| --- | --- |
| `memory.create` | `memoryDao.byId(id)` 为空则 `insert`；id 撞车换 `nextId()` |
| `memory.update` | 存在则 `update`，不存在按 create 处理 |
| `memory.softDelete` | `memoryDao.softDelete(id, at)` |
| `memory.restore` | `memoryDao.restore(id)` |
| `memory.purge` | `memoryDao.delete(id)` |
| `memory.setReminder` | `setReminderSchedule(id, at, leadMin, repeat, now)`，事务外 `ReminderScheduler.schedule/cancel` |
| `group.create` / `group.rename` / `group.delete` | `groupDao.insert`（撞 id 换 `nextId()`）/ 读改写 `update` / 组内记忆 `setGroup(0)` 后 `delete` |

### §5.3 增量数据通道（P2-2）

冷启动不再每次全量导出，改成「有水位就拉增量，增量不可信才回退全量」。

| 项 | 取值 |
| --- | --- |
| 端点 | `content://com.diary.app.memories/export?since=<毫秒>`；不带 `since` 仍是全量（额外带 `serverTime`/`counts`） |
| 方向 | 正式版（Room，读）→ app-rs（Rust，内存镜像）；Provider 仍是只读 |
| 水位文件 | `filesDir/sync_marker.json`，`{"protocolVersion":1,"since":<ms>,"memoryCount":N,"groupCount":M}`；只在 `serverTime > 0` 时写，读到损坏/版本不符就当没有水位 |
| 冷启动流程 | `syncMarkerSince()` > 0 → `?since=` 拉增量 → `loadRemoteDelta` 返回 ≥0 即完成；返回负数或没有水位 → 全量 `loadRemoteJson`（顺手写水位） |
| 落盘归属 | `remote_payload.json` 改由 Rust 写（`persist_bundle`，pretty JSON `{memories,groups}`），Kotlin 不再写这个文件 |

增量响应（`ExportDelta`，camelCase）：

```json
{
  "protocolVersion": 1, "mode": "delta", "serverTime": 1764412345678, "since": 1764400000000,
  "memories": [ ... 只有 updatedAt >= since 的未删除行 ... ],
  "groups": [ ... 整表，分组数据量小 ... ],
  "state": [ [12, 1764412340000, null], [13, 1764409999000, null] ],
  "counts": { "memories": 2, "groups": 1 }
}
```

- `state` 是**所有未删除行**的 `[id, updatedAt, deletedAt]`（5000 条约 100 KB，仍远小于全量正文）。
  软删/恢复都不改 `updatedAt`（见 `Daos.kt` 注释），所以删除类变化只能靠「行在不在 `state` 里」体现，
  不能只按 `updatedAt` 做增量。
- 合并规则（`pronto-core/src/sync.rs::merge_delta`）：upsert 变更行 → 丢弃 `state` 里没有的 id →
  按 `state` 对齐 `deletedAt`（`Some→None` 记 restored）→ 整表替换 groups → 按 `updatedAt` 倒序 →
  校验 `memories.len() == counts.memories`。
- 返回码：`-1` JSON 解析失败；`-2` 增量不可信（协议/形状/条数对不上），**本地副本与水位都不动**，调用方必须回退全量；
  `-3` 内存已合并但落盘失败（下次冷启动会回到旧文件）。`≥ 0` = 合并后条数。
- 编码约定：Provider 用 `Json { encodeDefaults = true }` 编码，`protocolVersion`/`mode`/空 `state` 等默认值字段不会被省略；
  Rust 侧同时容忍缺字段（`mode` 缺省按 `"delta"`），避免两边对默认值理解不一致时整条通道退化成全量。
- 可见集与全量一致：只含 `deletedAt IS NULL` 的行，所以 Rust 侧回收站仍由正式版独占（既有行为，未在 P2-2 改变）。

## §6 本轮已落地

| 文件 | 内容 | 验证 |
| --- | --- | --- |
| `rust/crates/pronto-core/src/db_write.rs`（新） | SQL 常量（INSERT/UPDATE/SOFT_DELETE/RESTORE/PURGE）、`Param`、`insert_params`/`update_params`、`RoomFingerprint::verify_unchanged`、`contains_ddl`、`android::{Writer, probe}` | `cargo test -p pronto-core` **40 passed**（新增 11 项：列顺序、占位符数、SET 列表、无 DDL、JSON 列、NULL 列、布尔/可选值、指纹校验、SQL 字面量转义、DDL 检测） |
| `rust/crates/pronto-ui/src/lib.rs` | JNI `Java_dev_dioxus_main_MainActivity_runDbWriteProbe(dbPath, copyPath)`，失败只记 logcat 返回 null | `cargo check --target aarch64-linux-android` 通过；`llvm-nm` 导出符号在列 |
| `app-rs/.../MainActivity.kt` | `maybeRunDbWriteProbe()`：`--es probeDbPath <路径>` 触发，报告写 `files/db_write_probe.json`；`private external fun runDbWriteProbe` | `:app-rs:compileDebugKotlin` BUILD SUCCESSFUL |
| `tools/room-write-probe/probe.py`（新） | SQL 语义层 6 组实验（合成 Room 库，跑完删临时库） | 输出见 §2 |
| `tools/room-write-probe/device-probe.sh`（新） | 真机复测：拷库 → 推沙箱 → 触发探针 → 取报告 → 判定 | **未验证**（无设备） |
| `app-rs/src/main/jniLibs/arm64-v8a/libpronto_ui.so` | 重新构建，7,674,512 字节（md5 `56edd3e8…`） | `llvm-nm` **33 个 `Java_*` 符号**，含 `setFilesDir`/`runDbWriteProbe`/`NativePaths_setFilesDir`/`CommandBridgeProvider_pendingCommandsJson`/`CommandBridgeProvider_ackCommands`；4 个 LOAD 段 `Align 0x4000`（16 KB 页合规） |
| `app-rs/build/outputs/apk/debug/app-rs-debug.apk` | 11,810,064 字节（md5 `8c7d5bae…`），`:app-rs:assembleDebug` BUILD SUCCESSFUL | APK 内 `lib/arm64-v8a/libpronto_ui.so` 与 `jniLibs` 同一 md5 `56edd3e8…` |
| `app-rs/build/outputs/apk/debug/app-rs-debug.apk`（P2-2 重建） | 11,822,390 字节，`:app-rs:assembleDebug` BUILD SUCCESSFUL | APK 内 `.so` 与 `jniLibs` 同一 md5 `1168f200dfa00ea0b1404c5bbab001ef`；`llvm-nm` **35 个 `Java_*` 符号**（新增 `MainActivity_syncMarkerSince` / `MainActivity_loadRemoteDelta`）；4 个 LOAD 段 `Align 0x4000` |
| `rust/crates/pronto-core/src/commands.rs`（P2-7 增量） | `CommandQueue::ack(&[String]) -> usize`：只删已确认的 `requestId`，返回删除条数；`take()` 文档补「跨进程改用 peek+ack」警告 | 新增单测 `ack_removes_only_confirmed_commands`（2 条命令 ack 1 条 → pending 1；重复 ack 返回 0） |
| `rust/crates/pronto-ui/src/repository.rs`（P2-7 增量） | `trait Repository::ack`、`FileRepository`/`InMemoryRepository` 实现、模块级 `ack()` | `cargo check -p pronto-ui` 通过 |
| `rust/crates/pronto-ui/src/lib.rs`（P2-7 增量） | JNI `NativePaths_setFilesDir`（幂等，返回 `is_injected()`）、`CommandBridgeProvider_pendingCommandsJson(max)`、`CommandBridgeProvider_ackCommands(idsJson)->剩余 pending`；`ensure_logger()` 抽公共初始化 | host / aarch64 双 target check 通过；`.so` 符号已确认 |
| `app-rs/.../NativePaths.kt`（新） | `object NativePaths.ensure(context)`：`loadLibrary("pronto_ui")` + `setFilesDir(filesDir)`，Provider 与 Activity 共用，幂等 | `:app-rs:compileDebugKotlin` 通过 |
| `app-rs/.../CommandBridgeProvider.kt`（新） | authority `com.diary.app.rs.commands`；`query` 返回 `{protocolVersion,pending,commands}` 单行 cursor；`call("ack")` 返回 `remaining`；同签名校验 + 只读 | 编译通过；merged manifest 见 authority 与 `BRIDGE` 权限 |
| `app-rs/src/main/AndroidManifest.xml` | 新增 `signature` 级权限 `com.diary.app.rs.permission.BRIDGE` 与 CommandBridgeProvider 声明（`exported=true`、读写权限） | merged manifest 校验通过 |
| `app/.../data/export/MemoriesExportProvider.kt`（P2-5） | 新增 `/count`（`path` 含 count 或 `selection=="count"`）：返回 `{"memories":N,"groups":M}` | 编译通过 |
| `app/.../data/bridge/RustCommandClient.kt`（新） | 消费端：query → 校验协议 → `withTransaction` 逐条落 Room → `requestId` 记 SharedPreferences 防重放 → `call("ack")`；提醒事务外重排 | `:app:compileDebugKotlin` 通过 |
| `app/.../core/AppContainer.kt` + `MainActivity.kt` | `val rustCommandClient by lazy`；`onCreate` 里 `lifecycleScope.launch(Dispatchers.IO)` 调 `pullAndApply()`，失败静默 | 编译通过 |
| `app/src/main/AndroidManifest.xml` | `<queries>` 加 provider `com.diary.app.rs.commands`、package `com.diary.app.rs`；`<uses-permission>` 声明 Bridge 权限 | merged manifest 校验通过 |
| `rust/crates/pronto-core/src/commands.rs`（新，P2-4） | 写命令线格式：`MemoryCommand`、`kind` 九种、`ReminderPatch`、`CommandQueue`（去重/上限/回滚/落盘）、`next_request_id` | `cargo test -p pronto-core` **50 passed**（新增 10 项：camelCase 序列化、省略空字段、roundtrip、`is_known`、requestId 唯一、去重、重启后仍在、`take` 上限、队满、UTF-8 不转义） |
| `rust/crates/pronto-ui/src/repository.rs`（重写，P2-3） | `Snapshot` / `SnapshotSource{Remote,Disk,Sample}`、`trait Repository{snapshot,submit,pending,peek,take}`、`FileRepository`、`InMemoryRepository`（测试用）、`ACTIVE` 全局仓库 | `cargo check -p pronto-ui`（host 与 android）通过 |
| `rust/crates/pronto-ui/src/store.rs`（改造，P2-3） | 内存只做乐观镜像：`insert/update/soft_delete/restore/purge/set_reminder/insert_group/rename_group/delete_group` 先 `submit` 命令再改内存；`read_snapshot()`/`normalize()`/`refresh_from_repository()`/`refresh_from_snapshot()` | 新增 4 项单测（写路径入队、分组入队、有待执行命令时拒绝刷新、快照注入会归一化） |

| `rust/crates/pronto-core/src/sync.rs`（新，P2-2） | `SyncMarker`（水位读写）、`MemoryDelta`+`Counts`+`StateRow`、`merge_delta`（校验 → upsert → 丢弃消失行 → 对齐删除/恢复 → 整表换 groups → 倒序 → 条数核对）、`MergeReport` | `cargo test -p pronto-core` **61 passed**（新增 10 项：省略默认字段容错、新增/变更 upsert、消失行丢弃、恢复不倒正文、按 state 对齐删除时间、条数不符回退全量、协议/模式校验、groups 整表替换、水位 roundtrip） |
| `rust/crates/pronto-ui/src/store.rs`（P2-2） | `persist_bundle`（Rust 负责写 `remote_payload.json`）、`sync_marker_since`、`commit_full`（全量落盘+写水位+刷新视图）、`apply_delta_json`（合并/回退码/写水位）；新增端到端单测 `apply_delta_json_merges_persists_and_keeps_marker` | `cargo check -p pronto-ui`（host / android）通过；`cargo test -p pronto-ui --no-run` 编译通过（**本机跑不了**：桌面 WebView 缺 dlltool，PLAN §14） |
| `rust/crates/pronto-ui/src/lib.rs`（P2-2） | `loadRemoteJson` 改走 `commit_full` 并接受 `serverTime`；新增 JNI `MainActivity_syncMarkerSince()->jlong`、`MainActivity_loadRemoteDelta(JString)->jint` | 双 target check 通过；`.so` 见下表 |
| `app/src/main/java/com/mt/pronto/data/db/Daos.kt`（P2-2） | `data class MemorySyncState(id, updatedAt, deletedAt)`、`changedSince(since)`、`syncStates()`（都只取未删除行） | `:app:compileDebugKotlin` 通过 |
| `app/.../data/export/MemoriesExportProvider.kt`（P2-2） | 全量响应加 `serverTime`/`counts`；`?since=` 分支返回 `ExportDelta`（`ExportDelta`/`ExportCounts` 两个 `@Serializable`） | 编译通过 |
| `app-rs/.../MainActivity.kt`（P2-2） | 注入拆成 `injectRemoteMemories()` = 先 `injectRemoteDelta()`（无水位/被拒返回 null）→ 回退 `injectRemoteFull()`；新增两个 `external` 声明 | 编译通过（`javap` 见 `injectRemoteDelta`/`injectRemoteFull`/`native long syncMarkerSince()`/`native int loadRemoteDelta(String)`） |

探针的写入**全部发生在副本上**：先 `VACUUM INTO` 拿一致性快照到 `cacheDir/db_write_probe/snapshot.db`，
在副本上跑「清场 → 插 40 行 → 更新 → 软删 → 恢复 → 物理删」，最后核对指纹与 `integrity_check`，再删副本。
用户库一个字节都不变。

## §7 真机复测流程（待设备）

```bash
# 前提：已装正式版（debug 变体）与 app-rs 调试版；已构建带 probe 的 .so
bash tools/room-write-probe/device-probe.sh
```

脚本步骤：停正式版 → `run-as com.diary.app tar` 取 `shiguang.db{,-wal,-shm}` → 推进 app-rs 沙箱
`files/probe/` → `am start --es probeDbPath …` → `run-as com.diary.app.rs cat files/db_write_probe.json` → 判定。

判定标准（全过才算通过）：

- `ok = true`
- `sourceRows == rowsAfterCleanup`（实验行清理干净）
- `fingerprintBefore.identityHash == fingerprintAfter.identityHash` 且都为非空
- `userVersion` 前后都是 7
- `integrityCheck == "ok"`
- `timings` 在合理区间（对比 E1 的 13.64 ms/20 行；真机应与同一量级，慢 5 倍以内可接受）

已知不确定项：`run-as` 只对 debuggable 变体有效；WAL 拷贝必须带 `-wal`（脚本用 tar 保证同源）。

## §8 P2 后续拆解

| 编号 | 工作 | 依赖 | 备注 |
| --- | --- | --- | --- |
| P2-1 | 真机复测写探针并记录基线 | 需要一台设备 | 阻塞中：`adb devices` 为空 |
| P2-2 | 增量数据通道：Provider `/export` 现在每次冷启动全量导出；改成 `since` 增量 | 无 | **已完成**（2026-11-29，见 §5.3 与 §6：水位文件 `sync_marker.json`、`merge_delta` 合并与回退码、冷启动 delta-first；真机未验） |
| P2-3 | `Repository` 接口：`pronto-ui::store` 从「内存 Session + 磁盘重读」改成 trait（快照读 / 命令写） | — | **已完成**（2026-11-29，见 §6） |
| P2-4 | 写命令协议：`requestId`、错误码、批量导入 | — | **已完成**（线格式见 §5.1；批量导入仍缺） |
| P2-5 | 一致性自检：启动时比对 Provider 行数 vs Rust 读到的行数，不一致写 `inject_status.txt` | P2-3 | **已完成**（`/count` 端点 + app-rs `queryProviderCount()`；状态串含 `providerCount`/`match`） |
| P2-6 | 明文库交付通道（切换期）：评估 Provider `/db` 端点（签名校验已具备） | 无 | 只给 P5 演练用，不当常态通道 |
| P2-7 | Kotlin 侧命令消费端：读 `command_queue.json` → Room 事务执行 → 回写结果/删除已执行项 | P2-4 | **已完成**（`CommandBridgeProvider` peek+ack + `RustCommandClient`；见 §5.2） |

## §9 未决问题

1. **并存期的数据新鲜度**：`Store` 原来只在冷启动灌入 Provider 快照。P2-3 已补两块：
   `read_snapshot()`（磁盘 → 内存 → 样例，带 `SnapshotSource`）与 `refresh_from_repository()/refresh_from_snapshot()`
   （有待执行命令时拒绝刷新，避免冲掉乐观写入）；JNI `loadRemoteJson` 现在注入后立刻刷新。
   **仍缺**：`onResume` 重新拉 Provider（现在是冷启动才拉），也不做轮询。
2. **聊天/消息表**（`sessions`/`messages`）的写权未定：现在聊天仍在内存 `Store` 里，没落库。
3. **提醒双源**：`reminders.json` 文件投递 + `memories.reminderAt` 两处；切换期谁是真源要先定。
4. **版本控制**：`rust/`、`docs/rust/`、`app-rs/src/main/kotlin/`、`.workbuddy/` 仍是 untracked（`git ls-files rust` = 0），
   P1 已记为 §8 第 6 条缺口，未修。

## §10 变更记录

| 日期 | 变更 | 验证 |
| --- | --- | --- |
| 2026-11-29 | 本文件建立：E1–E6 实验、A/B/C 对比、决策 A+B、写命令契约 | `probe.py` 两轮、`cargo test -p pronto-core` 40 passed |
| 2026-11-29 | 落地 `db_write.rs` + JNI 探针 + `MainActivity` 触发 + `device-probe.sh` | android check、`.so` 符号、`:app-rs:compileDebugKotlin` |
| 2026-11-29 | 落地 P2-3/P2-4：`repository.rs`（`Repository` trait + 快照注入）、`commands.rs`（命令队列与线格式）、`store.rs` 写路径改为入队、`CORE_VERSION` → `0.2.0` | `cargo test -p pronto-core` 50 passed；`cargo check -p pronto-ui`（host / android）通过 |
| 2026-11-29 | 落地 P2-5/P2-7：app-rs `CommandBridgeProvider`（peek+ack）+ `NativePaths` 统一注入、正式版 `RustCommandClient` 消费端 + `/count` 自检 + 双向 `<queries>`/签名权限 | `cargo test -p pronto-core` **51 passed**；`.so` 7,674,512 B（33 JNI 符号、16 KB 对齐）；APK 11,810,064 B；`:app-rs:compileDebugKotlin` / `:app:compileDebugKotlin` / `:app-rs:assembleDebug` 全 BUILD SUCCESSFUL；merged manifest 双向校验通过 |
| 2026-11-29 | 落地 P2-2：`sync.rs`（水位 + 增量合并）、Provider `?since=` 增量响应 + 全量加 `serverTime`/`counts`、`store::commit_full`/`apply_delta_json`、JNI `syncMarkerSince`/`loadRemoteDelta`、app-rs 冷启动 delta-first | `cargo test -p pronto-core` **61 passed**；`cargo test -p pronto-ui --no-run` 编译通过；`.so` 7,696,288 B / 35 JNI 符号 / 16 KB 对齐（md5 `1168f200…`）；APK 11,822,390 B；`:app:compileDebugKotlin` + `:app-rs:compileDebugKotlin` + `:app-rs:assembleDebug` BUILD SUCCESSFUL |
