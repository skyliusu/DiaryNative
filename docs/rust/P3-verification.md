# P3 验收自查：设置 / 个性化 / 关于 / AI / 备份 / 回收站 / 时间线 / 隐私空间

- 日期：2026-11-29
- 对照：Kotlin 正式版 3.22.31（`app/`，145 个 .kt）↔ Rust 版 4.0.0-rc1（`rust/`，`pronto-ui` + `pronto-core` 共 11,126 行）
- 方法：两侧各做一次只读审计，逐个控件/行为对齐；状态口径
  - ✅ 真的能用（点了有行为、写到该写的地方）
  - 🟡 部分对齐（有入口但行为不全、或只有文案/提示）
  - ⛔ 未实现（Kotlin 有、Rust 没有）
- 只统计 P3 八块：设置、个性化、关于、AI 与 MCP、备份、回收站、时间线、隐私空间（提醒/深链/MCP 传输层等 P4 项不计入）

## 0. 结论

| 领域 | 行数 | ✅ | 🟡 | ⛔ |
| --- | --- | --- | --- | --- |
| 设置（十行入口 + 缺的六块设置） | 20 | 11 | 0 | 9 |
| 个性化 | 13 | 6 | 0 | 7 |
| 关于 | 4 | 3 | 0 | 1 |
| AI 与 MCP | 12 | 3 | 3 | 6 |
| 备份与恢复 | 10 | 7 | 1 | 2 |
| 回收站 | 7 | 5 | 1 | 1 |
| 时间线 | 7 | 5 | 0 | 2 |
| 隐私空间 | 10 | 5 | 0 | 5 |
| **合计** | **83** | **45** | **5** | **33** |

按「能用/部分能用/没有」算：**✔ 54%（45/83）**，加上部分对齐 **60%（50/83）**。

> 本表为 P0 三项（§9）落地后的统计；P1 批次（§7）后是 ✅42 / 🟡4 / ⛔37，首版审计是 ✅35 / 🟡6 / ⛔42。
**结论（首版审计）：P3 的「全量对齐」验收口径当时不成立**——设置类入口 10 行全部真跳转，但每个二级页内部普遍只有「主链路」实现，辅助开关与平台件大面积缺失；缺口集中在通知记忆、底栏/快捷功能/分组排序这类偏好、AI 总开关与 MCP 鉴权、系统文件选择器、缩略图与年度回顾。

## 1. 逐项矩阵

### 1.1 设置

| ID | Kotlin 功能 | Rust 状态 | 说明 |
| --- | --- | --- | --- |
| S1 | 个性化入口 | ✅ | settings.rs 第 1 行 |
| S2 | AI 与 MCP 入口 | ✅ | 第 2 行 |
| S3 | 备份与恢复入口 | ✅ | 第 3 行（副标题已改为「加密导出 / 本机恢复 / WebDAV」） |
| S4 | 隐私记忆入口 | ✅ | 第 4 行 |
| S5 | 应用锁入口 | ✅ | 第 5 行 |
| S6 | 提醒事项入口 | ✅ | 第 6 行 |
| S7 | 数据与存储页 | ✅ | Rust 独有页（数据源/条数/写权说明） |
| S8 | 关于入口 | ✅ | 第 8 行（副标题已从「开源许可」改为「版本号与平台件说明」） |
| S9 | 回收站入口 | ✅ | 第 9 行 |
| S10 | 时间轴入口 | ✅ | 第 10 行 |
| S11 | 恢复默认设置（含确认框） | ✅ | P1 批次：设置页底部新增该行 + 确认弹层，`prefs::reset_appearance()`（刻意不动隐私 PIN） |
| S12 | 通知记忆（开关 / 独立空间 / 关键词） | ⛔ | 依赖 Kotlin 通知监听服务，Rust 侧无页无入口 |
| S13 | 分组排序（上移/下移、持久化） | ⛔ | Rust 分组页无排序控件 |
| S14 | 自定义底栏（显示提醒 + 页签排序 + 预览） | ⛔ | Rust 底栏固定 6 个页签 |
| S15 | 快捷功能四开关（新建/时间轴/搜索/隐私） | ⛔ | 无 |
| S16 | 自定义应用图标 | ⛔ | Kotlin 用 activity-alias，必须 Kotlin 壳做 |
| S17 | 更新设置（检查更新 / 更新提醒 / Beta） | ⛔ | Rust 无更新通道 |
| S18 | 更新日志（40+ 条硬编码） | ⛔ | 无 |
| S19 | 用户协议 / 隐私政策正文 | ⛔ | 无 |
| S20 | 帮助与反馈 | ⛔ | 无 |

### 1.2 个性化

| ID | Kotlin 功能 | Rust 状态 | 说明 |
| --- | --- | --- | --- |
| P1 | 六套主题色 | ✅ | 6 个色点，写 `ui_prefs.json`，`accent_css` 立即生效 |
| P2 | 浅色 / 深色 | ✅ | `dark_mode` 布尔 |
| P3 | 主题模式「跟随系统」 | ✅ | P1 批次：外观区改三态按钮，`Prefs.theme_mode` + `global_css()` 按模式注入 light/dark 变量；System 交 `prefers-color-scheme` |
| P4 | 瀑布流开关 | ✅ | 首页单/双列切换 |
| P5 | 自定义背景图（相册） | ✅ | 相册 → 1440px 降采样 → data URL（P3-3） |
| P6 | 恢复默认背景 | ✅ | 清空偏好 |
| P7 | 顶栏模糊开关 | ⛔ | 无（玻璃效果写死） |
| P8 | 背景模糊开关 | ⛔ | 无 |
| P9 | 预测性返回手势动画 | ⛔ | 无（Kotlin 侧本来就只剩这一个动效开关） |
| P10 | 显示分割线开关 | ⛔ | 无 |
| P11 | 材质三段（玻璃 / 磨砂 / 纯色） | ⛔ | 无 |
| P12 | 记忆背景「柔和纹理」场景卡 | ⛔ | 只有自定义照片 + 渐变，没有内置纹理集 |
| P13 | 底栏预览 + 页签显隐 | ⛔ | 无 |

### 1.3 关于

| ID | Kotlin 功能 | Rust 状态 | 说明 |
| --- | --- | --- | --- |
| A1 | 版本号展示 | ✅ | 静态四行文案，versionCode 129 |
| A2 | 检查更新（Toast「已是最新」） | ✅ | P1 批次：版本区块加按钮，点击显示「已是最新版本 4.0.0-rc1」 |
| A3 | 更新日志 | ✅ | P1 批次：关于页加三条静态（P3/P2/P1）+ 开源许可段 |
| A4 | 开源许可清单 | ⛔ | 无（入口副标题原本承诺「开源许可」，已改掉避免误导） |

### 1.4 AI 与 MCP

| ID | Kotlin 功能 | Rust 状态 | 说明 |
| --- | --- | --- | --- |
| I1 | LLM 地址 / Key / 模型 + 保存 | ✅ | 写 `llm_config.json`，聊天页真用 |
| I2 | 启用 AI 总开关 | ⛔ | 无；没配置就自动回落 mock |
| I3 | 自动重试 / 节省模式 | ⛔ | 无 |
| I4 | Agent 模式开关 | ⛔ | 无 |
| I5 | MCP 启停 | ✅ | 真起 `127.0.0.1:8711` 监听 + 4 个 tool |
| I6 | MCP 端口可配 | 🟡 | 固定 8711 |
| I7 | MCP Token 鉴权 | ✅ | P0-3：`start(port, token)` 无 token 拒启；除 `GET /health` 外都要 `Authorization: Bearer`，401 带 `WWW-Authenticate`；设置页可查看/重生成，token 存 `mcp_token.txt` |
| I8 | 局域网访问开关 | ⛔ | 无（恒 127.0.0.1） |
| I9 | 复制接入信息 | ⛔ | 无剪贴板动作 |
| I10 | 自测 / 重启 / 重生成 Token / 恢复默认 | 🟡 | 重生成 Token 已有（P0-3）；自测与恢复默认仍无 |
| I11 | Streamable HTTP / SSE 完整协议 | ⛔ | `mcp.rs` 自述骨架，裸 TCP 极简实现 |
| I12 | `memory_save` 落库 | 🟡 | P0-3 起不再假成功：明确返回 `isError:true` + 只读说明；真正写入等 P5 的 Rust 写入器 |

### 1.5 备份与恢复

| ID | Kotlin 功能 | Rust 状态 | 说明 |
| --- | --- | --- | --- |
| B1 | 加密导出 `.sgbk` | ✅ | PBKDF2 + AES-GCM，格式与 Kotlin SGB1 兼容 |
| B2 | 从本机备份恢复 | ✅ | 读私有目录 `backup-encrypted.sgbk` |
| B3 | 明文 JSON 导出 | ✅ | 写 `backup-export.json` |
| B4 | 系统文件选择器导入/导出 | ⛔ | Rust 固定私有目录，不弹 `OpenDocument/CreateDocument` |
| B5 | 纯文本导入 / 导出分享 | ⛔ | 无 |
| B6 | WebDAV 配置保存 | ✅ | 写 `webdav_config.json`，失败有中文映射 |
| B7 | 上传备份到云端 | ✅ | PUT；404/409 → MKCOL 重试 |
| B8 | 从云端恢复 | ✅ | GET → 解密 → `commit_full` |
| B9 | 自动备份（开关/频率/仅充电/范围/含图片） | ✅ | P0-2：开关 + 间隔（12/24/72h，clamp 1–336）+ 到期检查（启动/回前台触发，后台线程）+ 本机密钥加密上传（`backup_key.bin`）；「仅充电/范围/含图片」未做，全量导出 |
| B10 | 同步网络请求 | 🟡 | 上传/下载仍同步阻塞 UI（Kotlin 侧也是后台协程，Rust 是 P4 项） |

### 1.6 回收站

| ID | Kotlin 功能 | Rust 状态 | 说明 |
| --- | --- | --- | --- |
| T1 | 列表 + 剩 N 天 | ✅ | `deleted_at + 30d` 计算，≤3 天标红 |
| T2 | 恢复 | ✅ | `store.restore(id)` |
| T3 | 彻底删除 + 二次确认 | ✅ | 弹层「删除后无法恢复」 |
| T4 | 30 天自动清理 | ✅ | **本次补**：启动时 `purge_expired_trash()`（此前只有展示没有真清理） |
| T5 | 隐私记忆隐藏 + 解锁入口 | 🟡 | **本次补**：未解锁时过滤隐私条目并提示「N 条隐私记忆已隐藏」；但回收站内没有解锁按钮，要去隐私记忆页解锁 |
| T6 | 64dp 缩略图 | ✅ | P1 批次：`images::memory_thumb` + `.thumb-banner`（整宽横幅），回收站卡片已接 |
| T7 | 空态 | ✅ | 「回收站是空的」 |

### 1.7 时间线

| ID | Kotlin 功能 | Rust 状态 | 说明 |
| --- | --- | --- | --- |
| L1 | 按月分组 | ✅ | `BTreeMap` 逆序 |
| L2 | 点击进详情 | ✅ | `Route::Detail(id)` |
| L3 | 年度回顾卡（条数/图片数/记录天数/top2 分类/最活跃月） | ⛔ | 无 |
| L4 | 那年今日（同月同日、最多 3 条） | ✅ | P1 批次：时间线顶部「那年今日」区块，同月同日、年份更早、最多 3 条 |
| L5 | 行内缩略图 + 日期列布局 | ✅ | P1 批次：时间线行内加缩略图（`memory_thumb`），日期列布局沿用原样式 |
| L6 | 长按删除 | ⛔ | 只有点击进详情 |
| L7 | 本地时区处理 | ✅ | P1 批次：`timefmt::set_tz_offset_minutes`（默认 +8，钳制 -12..+14），Kotlin `NativePaths` 启动时注入设备偏移；月份分组改走 `local_year_month` |

### 1.8 隐私空间

| ID | Kotlin 功能 | Rust 状态 | 说明 |
| --- | --- | --- | --- |
| R1 | 启用隐私记忆开关 | ✅ | 写 `privacy_on` |
| R2 | PIN 设置 / 校验（4–12 位） | ✅ | 两次输入一致校验、错误提示 |
| R3 | 解锁后列表包含隐私条目 | ✅ | `list()` 按 `privacy_unlocked && privacy_on` 过滤 |
| R4 | 解锁态不落盘（重启加锁） | ✅ | 原子量，仅本会话 |
| R5 | 生物识别开关 | ⛔ | 页内只有一句「由 Kotlin 主包承载」，无控件 |
| R6 | 诱饵 PIN | ⛔ | 无 |
| R7 | 独立隐私空间密码（区别于应用锁 PIN） | ⛔ | 无 |
| R8 | 切后台自动上锁 | ⛔ | 无（应用锁是 Kotlin 壳行为，隐私解锁态 Rust 自己管） |
| R9 | 禁截屏 / 最近任务预览 | ⛔ | 无 `FLAG_SECURE` 等价设置 |
| R10 | PIN 存储安全 | ✅ | P0-1：PBKDF2-HMAC-SHA256 120k 轮 + 16 字节随机盐，只存 `privacy_pin_hash`/`privacy_pin_salt`；老明文 PIN 读到即迁移并覆盖磁盘，明文不再落盘 |

## 2. 缺口优先级

### P0（先修，影响正确性或安全）——✅ 三项已于 2026-11-29 完成，见 §9

1. ~~**B9 自动备份**~~：已做（开关 + 间隔 + 启动/回前台到期检查 + 本机密钥加密上传）。
2. ~~**R10 PIN 明文**~~：已做（PBKDF2 加盐哈希，老明文自动迁移并覆盖）。
3. ~~**I7 MCP 无鉴权**~~：已做（Bearer token，`GET /health` 白名单；无 token 拒绝启动）。

### P1（P3 验收口径内的低成本项）

| 项 | 成本 | 依赖 |
| --- | --- | --- |
| S11 恢复默认设置（偏好 reset + 确认框） | 低 | 无 |
| S13 分组排序 / S14 底栏自定义 / S15 快捷功能 | 中 | 偏好层扩展 |
| A2 检查更新（Toast）+ A3 更新日志（静态） | 低 | 无 |
| P3「跟随系统」三态 | 低 | `prefs` 增加 `theme_mode` |
| T6 / L5 缩略图 | 低 | 复用 `image::data_url_cached` |
| L4 那年今日（同月同日） | 低 | 纯数据计算 |
| L3 年度回顾 | 中 | 统计 + 卡片 UI |
| I2/I3/I4 AI 总开关 / 重试 / 节省 / Agent 模式 | 中 | 聊天链路分支 |
| L7 时区修正（按设备时区取月份） | 低 | 需要时区偏移来源（目前硬编码 +8） |

### P2（平台件或大改，建议留给 Kotlin 壳或 P4）

- S12 通知记忆（通知监听服务在 Kotlin 侧）、S16 自定义图标（activity-alias）
- P7–P12 模糊/材质/纹理/分割线（需要补一套 CSS 令牌，工作量大但不难）
- B4/B5 系统文件选择器导入导出（需要新的 ContentProvider/ActivityResult 桥）
- R5/R6/R7/R8/R9 生物识别、诱饵 PIN、独立密码、自动上锁、禁截屏（都是平台能力）
- I6/I7/I8/I9/I10/I11/I12 MCP 端口/鉴权/局域网/自测/完整协议/落库（等于重做 MCP 服务端）
- S17 更新设置（没有应用商店通道，价值低）

## 3. 本轮顺手修的（已编译验证）

| 修复 | 位置 |
| --- | --- |
| 回收站 30 天自动清理（此前只有「剩 N 天」展示，永不真删） | `pronto-ui/src/store.rs` `TRASH_KEEP_DAYS` + `purge_expired_trash()`；`lib.rs` `App` 里 `use_hook` 启动调用一次 |
| 回收站泄露隐私记忆（未解锁也直接列出） | `store.rs::trash()` 增加隐私过滤 + 新增 `hidden_trash_count()`；`trash.rs` 顶部提示「N 条隐私记忆已隐藏」 |
| 数据页写权文案过期（还写「真库写权交接在后续阶段」） | `settings.rs::DataPage` 改为「并存期走命令队列（ContentProvider → 主包 Room），主包是唯一写者；切换后转 Rust 唯一写者」 |
| 设置入口副标题过度承诺（「导出当前会话 JSON」/「版本、开源许可」） | `settings.rs` 改为「加密导出 / 本机恢复 / WebDAV」「版本号与平台件说明」 |

## 4. 验证

| 项 | 结果 |
| --- | --- |
| `cargo test -p pronto-core` | **79 passed / 0 failed** |
| `cargo check -p pronto-ui`（host） | 0 error（18 warnings，均既有项） |
| `cargo check -p pronto-ui --target aarch64-linux-android` | 0 error |
| release `.so` | **7,753,576 字节**，md5 `b47725f96036ba29e8ee6540171433d5` |
| `:app-rs:assembleDebug` | BUILD SUCCESSFUL，APK **11,846,569 字节**，md5 `eb5948ba330635e0da461c10aca06b44` |

未验：无真机 → 回收站自动清理、隐私隐藏提示、以及矩阵里所有 Android-only 路径（WebDAV 真网络、MCP 真监听、相册选图）都只有编译与单测支撑。

## 5. 建议的推进顺序

1. **P1 低成本项批量做掉**（S11、A2/A3、P3、T6/L5、L4、L7），一次构建解决 7 项，把 ✅ 从 35 提到 ~42。
2. **S13/S14/S15 + I2/I3/I4**（偏好层二次扩展），再提 7 项。
3. **P0-2 PIN 加密** 与 **B9 自动备份**，前者保安全底线，后者保数据闭环。
4. 平台件（生物识别/图标/通知记忆/MCP 鉴权）留给 Kotlin 壳或 P4，不在 P3 硬啃。

## 6. 变更记录

- 2026-11-29 首版：两侧只读审计（Kotlin 145 文件 / Rust 11,126 行）→ 83 项矩阵 + 缺口分级 + 4 项顺手修复。

## 7. P1 批次落地（2026-11-29，✅ 35 → 42）

一次构建解决 7 项，全部是纯 Rust / 单机可验证的低成本项：

| 项 | 落点 |
| --- | --- |
| S11 恢复默认设置 | `settings.rs::SettingsPage` 底部 `settings-row` + `menu-scrim`/`confirm-dialog`；`prefs::reset_appearance()` 清主题色/主题模式/瀑布流/背景图，**不动 `privacy_on`/`privacy_pin`** |
| P3 主题三态 | `prefs::ThemeMode{System,Light,Dark}` + `Prefs::theme_mode()`（空串旧数据回落 `dark_mode`）；`lib.rs::global_css()` 按模式注入 `theme::light_vars()`/`dark_vars()`，System 不注入（交 `prefers-color-scheme`） |
| A2 检查更新 | 关于页「版本」区块按钮 → 状态行「已是最新版本 4.0.0-rc1」 |
| A3 更新日志 + 许可 | 关于页三条静态（P3/P2/P1）+ 开源许可一段（Dioxus/wry/tao、rusqlite、aes-gcm/pbkdf2/sha2、ureq） |
| T6/L5 缩略图 | `images::memory_thumb(memory, max_bytes)`（优先 `thumbnailPath`，否则首图，走 `image::data_url_cached`）+ `.thumb-banner`（整宽 112px）；回收站卡片与时间线行已接 |
| L4 那年今日 | `TimelinePage` 顶部区块：`local_date` 同月同日、年份更早、`updated_at` 倒序取 3 条 |
| L7 时区修正 | `timefmt::set_tz_offset_minutes`（`AtomicI64`，钳制 `-12*60..=+14*60`，非法返回 false 且不改值）+ `tz_offset_minutes()`/`local_year_month()`/`local_date()`/纯函数 `year_month_at()`；JNI `Java_dev_dioxus_main_NativePaths_setTimeZoneOffsetMinutes`；Kotlin `NativePaths.ensure` 里 `TimeZone.getDefault().getOffset(now) / 60000` 注入。`timeline.rs::month_key` 不再硬编码 `+8h` |

验证：`cargo test -p pronto-core` **82 passed**（+3 timezone 测试）；`cargo check -p pronto-ui` host 与 `--target aarch64-linux-android` 均 0 error（18 warnings，均既有项）；release `.so` **7,770,272 字节**（md5 `2786f3ef9051c3c651ed6c82974a0ee0`，**36 个 `Java_*` 符号**，4 个 LOAD 段 `Align 0x4000`）；`:app-rs:compileDebugKotlin` + `:app-rs:assembleDebug` BUILD SUCCESSFUL，APK **11,851,059 字节**（md5 `872b589d1199c30e9b086e935b88bdbd`），APK 内 `lib/arm64-v8a/libpronto_ui.so` md5 与 jniLibs 一致。

未验：无真机 → 时区注入只在代码层保证（设备实际偏移、以及跨时区月份分组没跑过）；缩略图在超大数据集上的内存占用没量。

## 8. 变更记录续

- 2026-11-29 晚：P1 批次 7 项落地（S11/A2/A3/P3/T6/L5/L4/L7），✅ 35 → 42，`.so`/APK 重建。

## 9. P0 三项落地（2026-11-29，✅ 42 → 45 / 🟡 4 → 5 / ⛔ 37 → 33）

三项都按「纯 Rust 可测、不引新依赖」做：加密复用已有 `aes-gcm/pbkdf2/sha2/getrandom`，网络复用 `ureq`。

| 项 | 落点 | 关键行为 |
| --- | --- | --- |
| R10 PIN 加密 | `pronto-core/src/pin.rs`（新）、`pronto-ui/src/prefs.rs`、`settings.rs::PrivacyPage` | `hash_pin` = PBKDF2-HMAC-SHA256 120_000 轮 + 16 字节盐；只存 hash/salt；`migrate_plaintext_pin` 读到老 `privacy_pin` 立即换哈希并 `write_prefs` 覆盖磁盘；校验用常数时间比较 |
| B9 自动备份 | `pronto-core/src/webdav.rs`（`auto_interval_hours`、`interval_hours()`）、`pronto-ui/src/backup_web.rs`（`auto_backup_due`/`run_auto_backup`/`record_auto_failure`/`auto_backup_summary`/`local_backup_key`）、`settings.rs::BackupPage`、JNI `NativePaths_runAutoBackup` | 密钥 `backup_key.bin`（32 字节 hex，自动生成，不用记密码）；`auto_backup_state.json` 记上次时间/结果；启动与回前台各检查一次，到期才 PUT；失败只记录不重试轰炸 |
| I7 MCP 鉴权 | `pronto-core/src/mcp.rs`、`pronto-ui/src/settings.rs::AiPage` | `start(port, token)` token < 8 字符 → `MissingToken`；`GET /health` 与 `GET /` 白名单，其余要 `Authorization: Bearer`，否则 401 + `WWW-Authenticate`；`load_or_create_token()` 落 `mcp_token.txt`，设置页可查看/重生成；`memory_save` 改为明确 `isError:true`（不再假成功） |

顺带修的两个真问题：
- `mcp::stop()` 原来连的是 `DEFAULT_PORT`，`start(0)` 时唤不醒 accept 循环 → 新增 `BOUND_PORT` 记录实际端口。
- MCP 服务是进程级单例，测试并行跑会互抢端口/把 `is_running()` 置真 → 测试加 `TEST_LOCK` 串行 + `start_for_test()` 统一入口。

验证：`cargo test -p pronto-core` **91 passed / 0 failed**（新增 9 项：pin 4、webdav 1、mcp 4）；`cargo check -p pronto-ui` host 与 `--target aarch64-linux-android` 均 0 error（22 warnings，均既有 `unused_mut`/`Route::AppLock`）；release `.so` **7,798,840 字节**（md5 `ac26a168320bfa34fc08e326d194bdfc`，**37 个 `Java_*` 符号**，含 `NativePaths_runAutoBackup`，4 个 LOAD 段 `Align 0x4000`）；`:app-rs:assembleDebug` BUILD SUCCESSFUL，APK **11,865,317 字节**（md5 `406df7001d68f5a40499e654d6c3d439`），APK 内 `lib/arm64-v8a/libpronto_ui.so` md5 与 jniLibs 一致。

已知边界（诚实记录）：
- **Kotlin 主包 PIN 明文** → **已解决（2026-12-02）**：`AgentPrefs` 不再存明文，改为 `PinHasher`/`PinSlots`（PBKDF2-HMAC-SHA256、120,000 轮、16 字节随机盐、32 字节哈希、常数时间比较）；旧明文在首次访问对应槽位时懒迁移并删除，MMKV 里的死明文副本（`SettingsMigrator` 写入、从未读取）也一并清理。
- **自动备份只有本机密钥**：密钥文件在私有目录，卸载/清数据即丢；「仅充电 / 记忆范围 / 含图片」未做，仍是全量导出。
- **MCP 仍只绑 127.0.0.1**，且是极简裸 TCP 实现（无 SSE/Streamable HTTP）；Token 一旦泄露只影响只读接口，但写工具（I12）落地前必须先补作用域。
- 无真机：自动备份的到期判断、以及 MCP 401 在设备上的实测都没跑过。

## 10. 2026-11-30 状态更正（P3/P4 推进后）

首版矩阵中的多项 ⛔/🟡 已落地，本文不再回改每一行，以本节为最新状态：

- ✅ S13/S14/S15：分组排序、底栏显隐/排序/预览/启动页、快捷功能。
- ✅ P7/P8/P10/P11/P12/P13：模糊、分割线、材质、内置场景、底栏预览；P8 缓存键已修。
- ✅ I2/I3/I4/I6/I8/I9/I10/I11/I12：AI 开关/重试/节省/Agent、MCP 端口/LAN/复制/自测/重启/Streamable HTTP/写命令桥。
- ✅ B1/B2/B4/B5/B7/B8/B10：SGB1 无 AAD 兼容、Kotlin v2 信封、SAF 导入导出/分享、命令桥恢复、WebDAV 异步。
- ✅ T5/L6：回收站内联解锁、时间轴长按删除。
- ✅ R5/R6/R8/R9：隐私生物识别、诱饵 PIN、自动上锁、FLAG_SECURE。
- ✅ S12/S16/S17/S18/S19/S20：通知记忆（含系统授权状态检测、一键跳转授权页、独立空间隔离与列表）、图标切换、更新设置、完整日志、协议/政策、帮助 FAQ。
- ✅ B9：自动备份周期已接 WorkManager，且「仅充电 / 备份范围（全部·除隐私·仅隐私）/ 含图片（含跨包缩略图回退）」策略已全部补齐。
- ✅ I12/B2：写命令已真实入队并通过 `NativePaths.pokeMainAppCommandConsumer()` + `MemoriesExportProvider.call("pullCommands")` 主动唤醒主包消费；备份内嵌 `imageData`（解码落盘 + `CommandBridgeProvider.openFile` 跨包拉取）、`snaps`（`snap.create`）与 `sessions`/`messages`（`session.upsert`/`session.delete`）均已接入命令桥；MCP 官方 SDK 探针（`tools/mcp-probe/probe.mjs`）已纳入 `cargo test -p pronto-core` 自动回归（142 passed）。
- ⏳ 真机长时与外部环境项：无设备连接时，提醒 72h、SAF 系统弹窗交互、WebDAV 远端真服务、生物识别/通知权限真机授权矩阵待插机验收。
