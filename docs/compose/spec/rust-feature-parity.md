---
feature: rust-feature-parity
status: delivered
updated: 2026-11-28
source: refactor/hyper-architecture
---

# Rust 重构剩余功能对齐（feature parity）

## Report

**What was built** — 在 `app-rs` / `pronto-core` / `pronto-ui` 落地四项对齐：①编辑器+聊天系统相册选图（`ImagePickerBridge` → 草稿/消息 `images`）；②隐私 PIN 设置与会话解锁（解锁后 `list()` 含隐私）；③加密备份 `SGB1` PBKDF2+AES-GCM（与 Kotlin 字节兼容）+ 备份页 UI；④LLM 配置（主包 Provider 导出 + 设置页手填）与 `chat_completion`（失败回落 mock，chip 显示 LLM/mock）。

**Verification** — `cargo test -p pronto-core` → **25 passed**（backup roundtrip/错密码、llm build/parse、mcp 等）；`cargo check -p pronto-ui` → PASS（仅 warning）；`gradlew :app:assembleDebug :app-rs:assembleDebug` → SUCCESS；`pack-dist.sh` → `dist/shiguang-rs-debug.apk` **11,778,078** B 签名通过。Review#1 FAIL → 修复 T5/T3/RNG/选图/文案 → Review#2 **PASS**（无新 critical）。

## [S1] Problem

`app-rs`（4.0.0-rc1）主链路已通，但 `rust/MIGRATION.md` 中仍有四项 ⏳，与 Kotlin 3.22.31 不对等：

1. 编辑器/聊天无法从系统相册选图  
2. 隐私记忆 PIN 只有开关 UI，无校验闭环  
3. 备份只有明文 JSON，无加密导出  
4. 聊天仍是本地 mock，未接真 LLM  

用户要求本轮把上述四项迁到重构包。

## [S2] Design

### S2.1 图片选图（编辑器 + 聊天）

- **Kotlin `app-rs`**：`ImagePickerBridge` 使用 `ACTION_GET_CONTENT` 多选。
- 结果写 `files/picked_images.txt`（换行路径）；取消写空文件。
- **Rust**：`images::request_image_pick` 写 `pick_request.txt`；`take_picked_images` 读完即删。
- 编辑器：并入 `images` 后随保存写入 `Memory.images`。
- 聊天：并入 `draft_images`，发送时写入 `Msg.images` / `ChatMessage.images`，列表渲染缩略格。
- **Acceptance**：编辑器选图后保存 `images` 非空；聊天带图消息出现在列表不崩。

### S2.2 隐私 PIN 校验闭环

- 设置页：写 `prefs.privacy_pin`（4–12 位）+ `privacy_on`（`ui_prefs.json`）。
- **验证并解锁**：PIN 正确 → `set_privacy_unlocked(true)`（会话级 AtomicBool，不落盘）；错误 → 解锁 false。
- **可见性**：`Store::list()` 在 `privacy_unlocked && privacy_on` 时包含 `privacy=true` 记忆；否则排除。
- 生物识别仍由 Kotlin 壳承载。
- **Acceptance**：设置内错误 PIN 提示失败；正确提示解锁；解锁后主页列表可含隐私条目（若数据里有）。

### S2.3 加密备份导出

- 对齐 Kotlin `BackupManager` **最小集**（不做 WebDAV）：
  - 导出时用户输入密码（≥8 位）+ 确认；
  - `PBKDF2-HMAC-SHA256`（**120_000** 轮）+ 随机 16B salt + 12B nonce；
  - AES-256-GCM，AAD=`SGB1`；
  - 文件：`MAGIC("SGB1") || salt || iv || ciphertext`（与 Kotlin 字节兼容）。
- 实现放在 `pronto-core`（可单测）：`backup::encrypt(plain, password)` / `decrypt`。
- UI `BackupPage`：明文导出保留；新增「加密导出」。
- **Acceptance**：`cargo test` 加解密 roundtrip；错误密码 decrypt 失败。

### S2.4 真 LLM 聊天

- **配置来源（用户选定）**：Kotlin 主包优先，Rust 设置回落。
  1. 启动/进聊天时尝试从 `com.diary.app` 的 Provider `content://com.diary.app.memories/llm` 导出 `baseUrl/apiKey/model`；
  2. 回落：Rust 设置 → AI 页可编辑并存 `files/llm_config.json`。
- **调用**：`pronto-core::llm::chat_completion`（Android 上 `ureq`）；宿主不发 HTTP。
- **chat.rs**：有可用配置则走网络；失败或无配置回落 mock；chip 显示 `模型 · LLM` / `模型 · mock`。
- 系统提示带 scope 过滤后的记忆摘要。
- **Acceptance**：无配置→mock；有配置且网络可用→真实回答；单元测试覆盖 request 构建与 response 解析。

### S2.5 版本与文档

- versionName 保持 `4.0.0-rc1`（本批功能并入 rc1，不另 bump）。
- 更新 `rust/MIGRATION.md` 四项状态。

## [S3] Out of Scope

- WebDAV / 自动备份（**手动上传/恢复已由 P3-1 补上，自动定时仍不做**，见 docs/rust/PLAN.md §34）  
- 真库 Room 写权切换、覆盖安装 applicationId  
- 小组件、超级岛、生物识别硬件  
- 完整 MCP Streamable SSE 会话  
- 去掉 Kotlin 主包 UI（P5 总验收）  
- ~~LLM 请求移出 UI 线程（异步化）~~ — 已在 P3-2 完成（tokio `spawn_blocking` + dioxus `spawn`）  

## Tasks

- [x] T1: `pronto-core` 加密备份 encrypt/decrypt + 单测 — acceptance: `cargo test -p pronto-core` 含 roundtrip 与错密码失败 (covers: S2.3)
- [x] T2: BackupPage 加密导出 UI（密码+确认） — acceptance: 生成 `.sgbk` 文件且状态提示成功/失败 (depends: T1, covers: S2.3)
- [x] T3: 隐私 PIN 设置 + 验证解锁（`privacy_unlocked` 会话态，解锁后 `list()` 含隐私） — acceptance: 错误 PIN 拒绝、正确放行 (covers: S2.2)
- [x] T4: 图片选图 Kotlin bridge + Rust 编辑器接入 — acceptance: 选图后 images 非空并可保存到 Store (covers: S2.1)
- [x] T5: 聊天 Msg.images + 草稿图发送与列表渲染 — acceptance: 带图消息出现在列表不崩 (depends: T4, covers: S2.1)
- [x] T6: `llm` 配置读写（Kotlin 导出优先 / Rust json 回落） — acceptance: 配置文件可读且 AI 页可编辑回落项 (covers: S2.4)
- [x] T7: `llm::chat_completion` + chat 接线（失败回落 mock） — acceptance: 无配置 mock；有配置走 HTTP (depends: T6, covers: S2.4)
- [x] T8: 更新 MIGRATION/PLAN + 打包 — acceptance: 文档四项不再标 ⏳；APK 已打包 (depends: T2,T3,T5,T7) — 版本保持 `4.0.0-rc1`（S2.5）

## Journey log

- Android 交叉编译 `ureq`→`ring` 因 TEMP 无权限失败：在 `.workbuddy/build-android.sh` 将 `TEMP`/`TMP` 指到 `rust/target/cc-tmp` 后通过。
- 宿主无 gcc 时 `ureq` 默认 TLS 编不过：HTTP 仅挂 `cfg(target_os = "android")`，宿主测试只覆盖 request/parse。
- Compose Next workspace：迁移代码在 `refactor/hyper-architecture` 检出且未提交（`rust/`、`app-rs/` untracked），未另开 worktree，避免脱离既有工作。
- Review#1 FAIL：T5 聊天无 images、T3 无解锁态、LLM 同步、选图不刷新、RNG 弱回退。已修：`Msg.images`+草稿图+渲染；`privacy_unlocked` 会话解锁且 `list()` 含隐私；`get_random` 失败即 Err；选图 always remove_file；模型 chip LLM/mock；取消清空 picked txt。LLM 仍在调用线程同步（阻塞 UI）——记为已知限制，后续 spawn 化。
- Review#2 PASS：上述 critical 均确认已修，无新 critical。
- Spec 文案对齐实现：magic `SGB1` / 120k（Kotlin 兼容）而非初稿 SGBK1/100k。
