# P1 · 边界冻结与迁移清单

> 阶段：方案第 1 周「冻结边界与迁移清单」· 执行日期 2026-11-29
> 基线：`app` 3.22.31（versionCode 128）· `app-rs` 4.0.0-rc1（versionCode 129）
> 上游依据：[PLAN.md](PLAN.md) §3 架构边界 / §5 数据兼容 / §6 写权 · [MIGRATION.md](../../rust/MIGRATION.md)

## 0. 这一阶段解决什么

正式替换卡住的不是页面数量，而是三件还没被写死的事：**文件路径、数据写权、包名**。
P1 只做「把这三件事变成不可绕过的约定 + 把已经写错的路径改掉」，不新增功能、不动 UI。

退出标准：功能矩阵每行都有归属与验收点；Rust 侧零硬编码包名路径；包名 / 签名 / schema
的切换有可执行、可回滚的步骤。

## 1. 五条冻结契约

| 编号 | 契约 | 落地位置 | 违反后果 |
|---|---|---|---|
| **C1 路径** | Rust 不拼包名路径，私有目录一律来自 Kotlin 注入的 `filesDir` | `pronto_core::paths::file()` + JNI `setFilesDir` | 包名切回 `com.diary.app` 后所有导出/偏好/提醒读写旧目录 |
| **C2 写权** | 任一时刻只有一个进程/模块写业务表 | 见 §4.2 阶段表 | Room 校验失败（identity hash 不匹配）或双写覆盖 |
| **C3 桥** | Kotlin→Rust 只走 §3.1 名单；Rust→Kotlin 只走 §3.2 文件协议 | 本节 | 隐式调用点扩散，无法在切换时一次性审计 |
| **C4 包名** | `namespace` 不动（`dev.dioxus.main`、`com.mt.pronto`）；`applicationId` 只在一处切换并单独演练 | §5 | Wry/tao 的 JNI 符号是 `Java_dev_dioxus_main_*`，改 namespace 直接崩；改 applicationId 会丢数据目录 |
| **C5 schema** | Room schema v7 冻结，Rust 只读、不做 DDL | `pronto_core::db` | 破坏 `room_master_table` 的 identity hash，正式版打不开用户库 |

## 2. 功能矩阵

状态图例：✅ 已迁（据 PLAN/MIGRATION 记录）· 🟡 部分/有已知缺口 · ⛔ 未迁 · 🔒 有意保留在 Kotlin。

### 2.1 记忆主体（目标归属：Rust）

| 能力 | Kotlin 现网 | Rust 现状 | 状态 | 验收点 |
|---|---|---|---|---|
| 主页瀑布流 / 分类筛选 / 搜索 | `MemoryHomeScreen.kt` | `home.rs` | 🟡 | 真机滚动 30s 掉帧 <5%，搜索结果与 Kotlin 同集合 |
| 详情页 | `MemoryDetailScreen.kt` | `detail.rs` | ✅ | 标题/正文/图片/标签/提醒分组渲染与原版一致 |
| 新建 / 编辑 | `NewMemorySheet.kt` | `editor.rs` | 🟡 | 中文 IME 输入、光标、粘贴、图片增删 |
| 分组增删改 / 组内计数 | `GroupReminderScreens.kt` | `groups.rs` | ✅ | 删除分组后组内记忆 `groupId` 归 0 |
| 时间线 | `TimelineScreen.kt` | `timeline.rs` | ✅ | 按 `updatedAt` 倒序，与主页一致 |
| 回收站 | `TrashScreen.kt` | `trash.rs` | ✅ | 软删除 `deletedAt` 写入、恢复、彻底清除 |
| 提醒（列表 + 编辑） | `ReminderSettingsSheet.kt` / `ReminderScheduler.kt` | `reminders.rs` + `store.rs` 导出 `reminders.json` | 🟡 | 重复规则 1/2/3/4/≥10 与 Kotlin 一致；重启后 Alarm 重排 |
| 生日 | `BirthdayPickerSheet.kt` | `model.rs` 有 `birthday` 字段 | 🟡 | 日期选择与农历/提醒联动未验 |
| 隐私记忆 / PIN 解锁 | `PrivacyMemoryScreen.kt` | `settings.rs` + `prefs.rs` | ✅ | PIN 校验、隐私条目在列表与搜索里被过滤 |
| 应用锁 | `AppLock.kt` / `AppLockRs.kt` | `settings.rs` 写 `app_lock_pin` | ✅ | 冷启动遮挡层覆盖 WebView，返回不误锁 |

### 2.2 平台件（目标归属：Kotlin，不在 Rust 重造）

| 能力 | Kotlin 现网 | Rust | 状态 | 验收点 |
|---|---|---|---|---|
| 桌面小组件 | `widget/MemoryWidgetProvider.kt` | 无 | 🔒 | 开关机、改数据后刷新 |
| 系统分享入口 | `service/ShareIngestService.kt` | 无 | ⛔ | 分享图片/文本进库，冷热启动都通 |
| 通知监听 | `notification/NotificationMemoryService.kt` | 无 | ⛔ | 权限授予、监听开关、隐私脱敏 |
| 日历同步 | `calendar/CalendarSync.kt` | 无 | ⛔ | `READ/WRITE_CALENDAR` 授权与撤销 |
| 生物识别 | `BiometricHelper.kt` | 无 | ⛔ | 指纹不可用时回落 PIN |
| 图标切换 | `AppIconSwitcher.kt` + 3 个 `activity-alias` | 无 | 🔒 | 切换后桌面图标立即刷新 |
| 超级岛 / 通知样式 | `notification/XiaomiSuperIsland.kt` | 无 | ⛔ | 仅 HyperOS 机型 |
| 后台 AI 分析 | `worker/*`（WorkManager） | 无 | ⛔ | 约束（充电/空闲）与重试 |
| 内存预算 | `fairmemory/*` | 无 | ⛔ | 低内存回调下不闪退 |
| 系统相册选图 | `ImagePickerBridge.kt` | `images.rs` 写请求文件 | ✅ | 取消/多选/超大图都能收敛 |

### 2.3 智能层

| 能力 | Kotlin 现网 | Rust 现状 | 状态 | 验收点 |
|---|---|---|---|---|
| LLM 对话 | `aiframework/llm/*` | `chat.rs` + `pronto_core::llm` | 🟡 | 网络失败回落 mock；**同步调用不得阻塞 UI** |
| 对话历史 | `ChatPersist.kt` / `ConversationHistoryScreen.kt` | `store.rs` 的 `chats` + `chat_history.json` | 🟡 | 由 `Repository` 落库（Phase 2），现在只落文件 |
| MCP 服务端 | `mcp/*`（kotlin-sdk-server） | `pronto_core::mcp` | 🟡 | `tools/list`、`resources/read`、`memory_save` 与 Kotlin 行为对齐 |
| Agent 运行时 / 工具 | `agent/*`、`mcp/AppFunctionsBackend.kt` | 无 | ⛔ | 是否保留为 Kotlin 侧由 Phase 3 决定 |
| 提示词规则引擎 | `rules/PromptRuleEngine.kt` | 无 | ⛔ | 同上 |
| Snap 记忆 | `snap/*` | `model.rs` 有 `Snap` 结构 | 🟡 | 解析/渲染未接 |

### 2.4 数据与设置（过渡期 Kotlin，Phase 2 交接）

| 能力 | Kotlin 现网 | Rust 现状 | 状态 | 验收点 |
|---|---|---|---|---|
| Room 库 + schema | `data/db/*`（v7） | `pronto_core::db`（只读） | 🔒→🟡 | 交接前 Rust 绝不 DDL |
| 仓库接口 | `data/repository/Repositories.kt` | `store.rs` 内存 `Store` | 🟡 | P2 起 UI 只依赖 `Repository` 接口 |
| 设置持久化 | `data/settings/SettingsRepository.kt` | `prefs.rs`（`ui_prefs.json`） | 🟡 | 两份偏好的字段映射表（P2 处理） |
| 备份 | `backup/BackupManager.kt`（SGB1） | `pronto_core::backup` | ✅ | 双向：Rust 加密文件能被 Kotlin 解、反之亦然 |
| 旧 JSON 导入 | `data/local/LegacyJsonImporter.kt` | 无 | ⛔ | 升级用户一次性迁移 |
| 只读导出 Provider | `data/export/MemoriesExportProvider.kt` | `MainActivity.injectRemoteMemories` | 🔒 | 签名校验生效；`/llm` 分支可用 |
| WebDAV 云端备份 | 无（Kotlin 只有本地导出） | `pronto_core::webdav` + `pronto-ui::backup_web` | ✅ | P3-1：手动上传/恢复（SGB1 加密）；自动定时 P4 |

## 3. 桥接契约 v1

### 3.1 Kotlin → Rust（JNI，允许的入口只有这些）

| 符号 | 声明 | 方向/用途 | 失败语义 |
|---|---|---|---|
| `Java_dev_dioxus_main_MainActivity_setFilesDir(String): Boolean` | `app-rs` | **P1 新增**：注入 `filesDir` | `false` = 已注入过或路径非法，不抛 |
| `Java_dev_dioxus_main_MainActivity_loadRemoteJson(String): Boolean` | `app-rs` | Provider 真数据入 Store | `false` = 解析失败，回落磁盘/样例 |
| `Java_dev_dioxus_main_MainActivity_remoteCount(): Int` | `app-rs` | 探针：注入条数 | `-1` = 未注入 |
| `Java_dev_dioxus_main_MainActivity_loadDeepLink(String): Boolean` | `app-rs` | `shiguang://…` 路由 | `false` = 无法识别 |
| `Java_com_mt_pronto_core_NativeBridge_ping/initLogging` | `app` | 加载握手 | 不抛，失败降级 |
| `..._dbSchemaVersion(String): Int` | `app` | `PRAGMA user_version` | `-1` |
| `..._dbCountMemories(String): Int` | `app` | 只读计数 | `-1` |
| `..._dbListMemoriesJson(String, Int): String` | `app` | 只读列表 JSON | `null` |

规则：**新增入口必须同时更新本表 + 两侧签名**；`NativeBridge.kt` 的 `runCatching` 降级是强制的，
不允许把 Rust 异常穿透到 Kotlin 崩溃。

### 3.2 Rust → Kotlin（文件投递，P1 明确为「过渡协议」）

| 文件（位于 `filesDir`） | 写 | 读 | 说明 |
|---|---|---|---|
| `remote_payload.json` | Kotlin | Rust | Provider 导出缓存 |
| `llm_config.json` | Kotlin | Rust | `content://com.diary.app.memories/llm` 导入 |
| `deeplink.txt` | Kotlin | Rust | 深链兜底（主路径走 JNI） |
| `pick_request.txt` | Rust | Kotlin | 请求拉起相册 |
| `picked_images.txt` | Kotlin | Rust | 换行分隔绝对路径，读完即删 |
| `app_lock_pin` / `app_lock_disable` | Rust | Kotlin | 应用锁导入（Kotlin 读完即删） |
| `reminders.json` | Rust | Kotlin | 提醒落 `AlarmManager` |
| `chat_history.json` | Rust | Rust | 会话历史（Phase 2 落库） |
| `ui_prefs.json` | Rust | Rust | 外观偏好 |
| `backup-export.json` / `backup-encrypted.sgbk` | Rust | 用户导出 | 备份产物 |
| `*_probe.txt`、`inject_status.txt` | Rust/Kotlin | 人工 | 调试探针，发布前可关 |

约束：单元件 ≤ 256 KB、UTF-8、路径用换行分隔；写入方应「写临时文件 + rename」保证原子
（现有代码未做，列为 Phase 3 收敛项）。**Phase 3 目标**：把需要回调的项（选图、提醒、锁）
换成 AIDL/接口回调，文件协议只留调试探针。

### 3.3 线程与体积

- JNI 只在 Activity 生命周期内、主线程调用；Rust 侧不假设有 Looper。
- 大 JSON（>256 KB）走文件，JNI 只传短字符串；图片只传路径/URI，禁止 base64 过桥。
- 网络/LLM 不得在 UI 线程执行（当前 `chat.rs` 同步调用，已知缺陷，Phase 4 修）。

## 4. 数据契约

### 4.1 位置

| 数据 | 路径 | 归属 |
|---|---|---|
| Room 库 | `<dataDir>/databases/shiguang.db` | Kotlin（交接后 Rust） |
| 私有文件 | `filesDir`（`paths::file()`） | 由 Kotlin 注入 |
| 导出备份 | `filesDir/backup-export.json`、`backup-encrypted.sgbk` | Rust |

`paths::database_path()` 由 `filesDir` 的父目录推出库路径，供 Phase 2 使用。

### 4.2 写权阶段表

| 阶段 | `memories` / `groups` | `sessions` / `messages` | 文件 |
|---|---|---|---|
| **P1 现在** | Kotlin Room 独占写；Rust 内存 `Store`（进程内） | 同上 | Rust 写自有 JSON |
| **Phase 2 实验** | 单库副本上做 Rust 写测试，不碰用户库 | 同 | 同 |
| **切换后** | Rust 独占写，Kotlin 只读（经桥） | Rust 独占写 | Rust 独占 |

红线：同一份用户库上，不允许「Kotlin Room 写 + Rust rusqlite 写」同时存在。

### 4.3 切换演练步骤（Phase 5 执行，P1 先固化）

1. 旧版 (`app`) 备份 → 导出 SGB1 + 复制 `shiguang.db`。
2. 同签名、同 `applicationId`、`versionCode` 更高的新包覆盖安装。
3. 启动后校验：`PRAGMA user_version`=7、`room_master_table` identity hash 未变、条数一致。
4. 抽样对比 20 条记忆的 22 个字段；跑一次新建/编辑/删除/恢复。
5. 回滚演练（见 §4.4）。
6. 灰度：先内测渠道，观察崩溃率与 ANR 24h 后再全量。

### 4.4 回滚

- 备份：安装新包前强制 SGB1 导出 + 拷库到 `Download/shiguang-rollback/`。
- 回滚包：**用 Kotlin 版代码打出 `versionCode` 更高的包**（例如 130），同签名覆盖安装。
  不允许「卸载再装旧版」——卸载会清数据目录与 Provider 授权。
- 回滚判定线：启动崩溃、库打不开、丢数据、提醒大面积不触发。任一命中立即回滚。

## 5. 包名 / 签名 / 版本

| 项 | `app`（正式） | `app-rs`（开发） | 切换目标 |
|---|---|---|---|
| `namespace` | `com.mt.pronto` | `dev.dioxus.main` | **都不改**（JNI 符号硬约束） |
| `applicationId` | `com.diary.app`（回滚包） | **release `com.diary.app`** / debug `com.diary.app.rs` | ✅ 已切回；debug 用 `applicationIdSuffix '.rs'` 便于并存 |
| 版本 | 129 / 3.22.32（回滚包） | **140 / 4.0.0（接管包）** | ✅ 140 > 129 |
| 签名 | release keystore | debug keystore（本机无 release） | 覆盖安装实测通过（两包同 debug 签名）；上架前换正式 release keystore 并同签两包 |
| ABI | 全量 | 仅 `arm64-v8a` | 由发布范围决定，逐 ABI 验证 |
| Provider authority | `com.diary.app.memories` | `${applicationId}.commands`（写桥）+ `.memories` 只读 | 随 applicationId 自动一致（manifest 已参数化） |
| FileProvider | `${applicationId}.fileprovider` | 无 | 新包沿用 |
| 深链 | `shiguang://…` | 同 | 保留 |

> **2026-12-02 P5 接管实测**：`app-rs` release 以 `com.diary.app` + versionCode 140 覆盖安装到已装 Kotlin 3.22.29/122 的设备（`4d9b219d`）成功，签名冲突为零；接管前设备库为 320 条记忆 / 21 分组 / 463 消息 / 101 snaps（Room v7，`identityHash` 未变）。发布链路改为 `gradle packageAll` 打接管包、`gradle packageLegacy` 打回滚包，`.workbuddy/pack-dist.sh` 统一签名。owner 读库/写库路径需在含 `setOwnerData` 的最新构建上复测（设备复测途中断开）。**回滚仍走同签名高版本覆盖，禁止卸载重装。**

## 6. 本次改动

### 6.1 新增

- `rust/crates/pronto-core/src/paths.rs`：`set_files_dir` / `files_dir` / `is_injected` / `file(name)` /
  `database_path()`；未注入时 Android 回退 `LEGACY_FILES_DIR`（过渡常量，切换前删除）。
- JNI `Java_dev_dioxus_main_MainActivity_setFilesDir`（`pronto-ui/src/lib.rs`）。
- `MainActivity.ensureNative()`：`loadLibrary` + 注入 `filesDir`，失败只记日志。

### 6.2 硬编码路径清理（15 处）

| 文件 | 原路径 | 改为 |
|---|---|---|
| `pronto-core/src/llm.rs` | `…/llm_config.json` | `paths::file("llm_config.json")` |
| `pronto-ui/src/home.rs` | `…/home_probe.txt` | `paths::file("home_probe.txt")` |
| `pronto-ui/src/images.rs` | `pick_request.txt` / `picked_images.txt` | `paths::file(...)` |
| `pronto-ui/src/prefs.rs` | `ui_prefs.json` | `paths::file(...)` |
| `pronto-ui/src/settings.rs` | `app_lock_pin` / `app_lock_disable` | `paths::file(...)` |
| `pronto-ui/src/store.rs` | `remote_payload.json`（2 条候选路径）、`store_probe.txt`（2 处）、`backup-export.json`、`backup-encrypted.sgbk`、`reminders.json`、`chat_history.json` | `paths::file(...)` |

清理后 `grep -r "com.diary.app.rs" rust/` 只剩 `paths.rs` 的过渡常量与其注释。

### 6.3 验证

| 检查 | 结果 |
|---|---|
| `cargo test -p pronto-core` | 29 passed（含 `paths` 4 项） |
| `cargo check -p pronto-ui`（host） | 通过，仅 `unused_mut`/`dead_code` 警告 |
| `cargo check -p pronto-ui --target aarch64-linux-android` | 通过（Android 分支被真正类型检查） |
| `cargo test -p pronto-ui`（host） | **无法执行**：桌面 WebView 在本机缺 mingw `dlltool` 崩溃 `0xC0000005`（PLAN §14 已知问题，非本次改动） |
| `./gradlew :app-rs:compileDebugKotlin --offline` | **BUILD SUCCESSFUL**；`javap` 确认 class 里有 `private final native boolean setFilesDir(java.lang.String)` 与 `ensureNative()` |
| `PKG=pronto-ui bash .workbuddy/build-android.sh` | 通过，产出 `app-rs/src/main/jniLibs/arm64-v8a/libpronto_ui.so`（7.6 MB，release/strip） |
| `llvm-nm -D` 查导出符号 | `Java_dev_dioxus_main_MainActivity_setFilesDir` 在动态符号表内（与 `loadRemoteJson`/`loadDeepLink` 同级） |
| `llvm-readelf -l` | 三个 `LOAD` 段 `Align 0x4000`，满足 Android 15 的 16 KB 页要求 |
| `./gradlew :app-rs:assembleDebug --offline` | **BUILD SUCCESSFUL**，`app-rs-debug.apk` 11.8 MB；解包后 `lib/arm64-v8a/libpronto_ui.so` 同样带 `setFilesDir` 符号 |
| 真机 smoke | **未做**：当前 `adb devices` 无设备在线。恢复联调后应看到 `setFilesDir ok=true dir=/data/user/0/com.diary.app.rs/files` |

### 6.4 构建脚本修复（`.workbuddy/build-android.sh`）

`TEMP`/`TMP` 原先导出为 MSYS 路径 `…/rust/target/cc-tmp`，cargo 传给 rustc 时被当成
`C:\c\Users\…`，交叉编译直接失败：

```
系统找不到指定的路径。 (os error 3) at path "C:\\c\\Users\\...\\rust\\target\\cc-tmp\\cargo-argfile.*"
```

改为 `TEMP="$(cygpath -w "$REPO/rust/target/cc-tmp")"` 后 release 构建通过。
该脚本未纳入 git（`.workbuddy/` 全部 untracked），属本地工具链修复。

## 7. 退出条件（DoD）

- [x] 五条契约写入文档，代码里有对应落点。
- [x] 功能矩阵覆盖 Kotlin 现有 145 个源文件涉及的能力，逐行给状态。
- [x] Rust 侧路径单一来源，grep 无第二处包名路径。
- [x] P1 验证三件套（core 单测 / host check / android check）通过。
- [x] Kotlin 侧编译通过、release `.so` 与 debug APK 均成功打包且带新 JNI 符号。
- [ ] 真机 `setFilesDir ok=true`（无设备在线，下次联调）。
- [ ] 矩阵内每行补「负责人 + 用例编号」（团队分工时填）。

## 8. 未决问题（进 Phase 2 前必须有结论）

1. **写权交接形态**：Rust 直接开 rusqlite，还是 Kotlin Room 继续独占、Rust 经桥读写？
   建议先做「副本库 CRUD + 双向打开」的小实验再定。
2. **偏好双份**：`ui_prefs.json` 与 `SettingsRepository` 谁是主？需要字段映射表。
3. **MCP / Agent 归属**：Kotlin 的 `agent/*`、`rules/*` 迁到 Rust 还是留在壳里。
4. **未迁平台件的取舍**：WebDAV、背景图、生物识别、Snap 是「必须」还是「可砍」。
5. **ABI 范围**：正式包是否只发 `arm64-v8a`（当前 `app-rs` 配置）。
6. **版本控制缺口**：`git ls-files rust` 为 0，`rust/`、`docs/rust/`、`app-rs/src/main/kotlin/`
   目前全是 untracked（未被 `.gitignore` 忽略，只是没提交）。整套 Rust 实现只有工作区一份，
   建议进 Phase 2 前先做一次独立提交或切专用分支，否则改动无法回滚、也无法两人协作。

## 9. 变更记录

| 日期 | 内容 |
|---|---|
| 2026-11-29 | 首版：冻结五条契约、功能矩阵、桥接清单、路径注入改造 |
| 2026-11-29 | 补：Kotlin 编译 / release `.so` / APK 打包验证，构建脚本 TEMP 修复，版本控制缺口入未决问题 |
