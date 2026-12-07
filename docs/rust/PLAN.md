# 拾光 Rust 重写方案（v0 草案）

> 状态：P0 链路已打通（见 §10）。Kotlin 版 v3.22.31 是唯一可发版，直到 Rust 版通过 P2 验收。
> 本文只写「为什么这么选」和「按什么顺序做」，实施细节随阶段补充。

## 0. TL;DR

- **UI 框架选 Dioxus（Rust RSX + 系统 WebView 渲染 + CSS）**，Slint 作为备选并设了明确的切换闸门（见 §4）。
- 逻辑层独立成 `pronto-core`（纯 Rust，不依赖 Android SDK），UI 与 Kotlin 壳都只调它。
- **不新建数据**：沿用同一 `applicationId`、同一 `shiguang.db`、同一 schema v7、同一签名，覆盖安装即可平滑升级。
- 平台件（小组件 RemoteViews、通知渠道、前台服务、生物识别、ITGSA 共享元素转场）**必须留 Kotlin**，这是 Android 的硬约束，不是偷懒。
- 真实工作量：**4–6 周全职等效**，且动效验收必须有真机（现在 `adb devices` 为空）。

## 1. 现状基线（已核实）

| 指标 | 数值 |
|---|---|
| Kotlin 文件 / 行数 | 143 / 33,727 |
| 其中 Compose UI | 19,861 行（59%），约 50 个文件 |
| 数据层 | 1,784 行（Room v7，5 张表） |
| ViewModel | 1,490 行 |
| 其他逻辑 | aiframework 943 / snap 913 / agent 900 / shared 822 / mcp 808 / notification 691 / fairmemory 549 / backup 507 |
| 数据库 | `shiguang.db`，version 7，`exportSchema = false` |
| 表 | `memories`、`memory_groups`、`sessions`、`messages`、`snaps` |
| JSON 列 | `images` / `imageHashes` / `links` / `tags` / `imageLabels`（List<String>）、`elements`（List<SnapElement>） |

## 2. 为什么是 Dioxus（WebView）而不是 Slint

这套 UI 的识别度全部落在四件事上，逐条对比：

| 需求 | 现状实现 | Dioxus（WebView） | Slint |
|---|---|---|---|
| 实时背景模糊（顶栏/底栏/弹层玻璃） | `SgGlass.sgTopBarGlass` → `drawBackdrop { blur(48.dp) }` + `vibrancy()` + feather mask | `backdrop-filter: blur(48px)`，Chromium 合成器做，GPU 直出 | **没有 backdrop blur**。只能 Rust 侧离屏渲染 + 软件模糊再贴回，`android-activity` 后端不给离屏合成入口，等于自己造 `RenderEffect` |
| 超椭圆圆角 | `SgShape.SuperellipseShape` | `clip-path: path(...)`（SVG 曲线）可行 | 自绘 `Path`，可行但布局/裁剪要手写 |
| 弹簧动效（0.8 / 200，无过冲） | `MotionSpec.iosSpring` 逐帧写 `graphicsLayer` | WAAPI `element.animate(keyframes)` 可在合成器上跑；或 Rust 每帧写 `transform` | Rust 定时器逐帧写属性，可行 |
| **中日韩输入法** | 系统 IME（编辑器 816 行 + 聊天 1,656 行） | 系统 IME / 候选框 / 选区 / 剪贴板全部原生 | `TextInput` 在 Android 的 IME 与候选框支持是短板，CJK 输入是核心路径，赌不起 |

决定性因素是最后一行：这个 App 有 2,470 行代码在「用户往输入框里打中文」。WebView 把 IME、长按选择、光标、拼写候选全部白送；Slint 这块要自己趟。

## 3. 目标架构

```
┌──────────────────────────────────────────────────────────┐
│ Kotlin 平台壳（目标 2–3k 行，永久保留）                      │
│ MainActivity（承载 Dioxus 的 WryActivity）、AppWidget、      │
│ 通知渠道 + 前台服务、生物识别、ITGSA 共享元素转场 Activity、  │
│ 拍照/选图/分享 Intent、运行时权限、深链                     │
├──────────────────────────────────────────────────────────┤
│ pronto-ui（Rust，Dioxus RSX + CSS + WAAPI）                 │
│ 页面 / 组件 / 玻璃层 / 转场；只调 pronto-core 的 API          │
├──────────────────────────────────────────────────────────┤
│ pronto-core（Rust，不依赖 Android SDK）                     │
│ 领域模型、Dao（rusqlite → 系统 libsqlite3）、搜索排序、       │
│ 提醒与循环规则、备份导出导入、MCP HTTP 服务（axum）           │
└──────────────────────────────────────────────────────────┘
```

JNI 边界原则：
- **Kotlin → Rust**：只有 `com.mt.pronto.core.NativeBridge` 一个入口类，方法少而稳。
- **Rust → 平台能力**：`Platform` trait，Kotlin 侧实现后注入（通知、权限、文件选择、分享、生物识别）。core 里不允许出现 `android_logger` 之外的平台假设。
- UI 不跨 JNI 传大数据：图片路径传字符串，缩略图由 WebView 直接读 `file://`（自定义 protocol handler），不经过 base64 序列化。

## 4. 切换闸门：什么时候改用 Slint

P1 结束（只读列表跑通）时用真机测三组数：

1. 首屏到可交互 < 800ms；
2. 瀑布流快速滚动 30s，掉帧帧数占比 < 5%；
3. 顶栏 `backdrop-filter` 保持开启时上面两条仍达标。

**任一条不达标** → 切 Slint，模糊改成 Rust 侧「离屏快照 → 降采样 → 盒式模糊 → 贴图」两段式（成本约 +1 周，且低端机上要接受模糊层 30fps 上限）。
达标 → 按本方案继续。

## 5. 数据兼容（决定能不能平滑升级，必须先钉死）

- applicationId 保持 `com.diary.app`，DB 文件保持 `shiguang.db`（`AppDatabase.kt` 的 `DB_NAME`），schema 保持 v7。
- Rust 侧**只读写业务表，绝不 DDL**：`room_master_table` 的 identity hash 一旦被破坏，老版本 Room 打开会直接 schema 校验失败。
- Room 与 rusqlite 同时打开同一文件是安全的（SQLite 文件锁 + WAL），但**同一时刻只能有一个写入者**，写权交接按阶段走（见 §6）。
- 链接方式用 Android 自带的 `libsqlite3`（`-lsqlite3`），不用 `rusqlite` 的 `bundled`：后者要交叉编译 SQLite 的 C 源码，多一条 NDK/cc 工具链依赖，收益是版本可控。
- `Converters`（List<String> / List<SnapElement> ↔ JSON 文本）在 Rust 用 `serde_json` 同构实现，字段名必须逐字一致。

## 6. 阶段计划

| 阶段 | 范围 | 验收 | 写权 |
|---|---|---|---|
| **P0**（✅ 已完成） | 工具链、NDK、`libpronto_core.so` 编出并塞进现有 APK 仍能 `assembleRelease`，JNI 符号可验证 | `nm -D` 有 `Java_com_mt_pronto_core_NativeBridge_ping` / `_initLogging`；APK 里 `lib/<abi>/libpronto_core.so` 存在 | 无 |
| **P1** | 新 Gradle module `app-rs`（`applicationIdSuffix ".rs"`，与 Kotlin 版并存）+ Dioxus 骨架 + rusqlite 读 `shiguang.db` + 记忆列表（瀑布流/列表 + 顶栏玻璃） | 两个包同装，数据一致；§4 三组数据 | Rust 只读 |
| **P2** | 详情页、编辑器、新建、图片查看、下拉关闭、共享元素转场（FLIP + WAAPI） | 主链路功能对齐 v3.22.31 | Rust 只读 |
| **P3** | 设置/个性化/关于/AI/备份/回收站/时间线/隐私空间全量对齐 | 功能矩阵逐项打勾 | Rust 写，Kotlin 转 `applicationIdSuffix .legacy` 对照 |
| **P4** | 提醒通知与循环规则、小组件、应用锁、深链、MCP 服务（axum 单线程） | 后台路径连续 72h 无漏提醒 | Rust 写 |
| **P5**（🚧 接管已落地，写路径待真机复测） | 动效打磨、移除 Kotlin UI、发 v4.0 | 视觉验收 + 覆盖安装验收 | Rust 写 |

每个阶段都有可回滚点：P0–P2 期间 Kotlin 版始终可发版，`app-rs` 是独立 APK；P3 起写权才交接。

## 7. 屏幕迁移清单（按 LOC 排序，前 15）

| Kotlin 文件 | 行数 | Rust 侧归宿 | 阶段 |
|---|---|---|---|
| `ui/memory/MemoryChatScreen.kt` | 1,656 | `pages/chat.rs` + `components/bubble.rs` | P3 |
| `ui/memory/MemoryHomeScreen.kt` | 1,260 | `pages/home.rs` + `components/memory_card.rs` | P1 |
| `ui/ShiGuangComponents.kt` | 1,025 | `components/*`（按钮/输入/菜单/空态） | P1 |
| `ui/memory/MemoryChrome.kt` | 977 | `components/chrome.rs`（顶栏玻璃、底部弹层） | P1 |
| `ui/memory/MemoryDetailScreen.kt` | 895 | `pages/detail.rs` | P2 |
| `ui/memory/NewMemorySheet.kt` | 816 | `pages/editor.rs` | P2 |
| `ui/memory/SettingsPages.kt` | 742 | `pages/settings/*.rs` | P3 |
| `ui/ShiGuangDesign.kt` | 738 | `design/tokens.rs` + CSS 变量 | P1 |
| `ui/memory/PersonalizationScreen.kt` | 712 | `pages/personalization.rs` | P3 |
| `ui/HyperosMotion.kt` | 537 | `motion/container.rs`（FLIP + spring 采样） | P2 |
| `ui/memory/SettingsScaffold.kt` | 526 | `components/settings_layout.rs` | P3 |
| `ui/memory/MemoryOptionsScreen.kt` | 495 | `pages/options.rs` | P2 |
| `ui/SgIcons.kt` | 475 | SVG sprite（自动从现有矢量提取） | P1 |
| `ui/memory/ReminderSettingsSheet.kt` | 474 | `pages/reminder.rs` | P3/P4 |
| `ui/memory/MemoryBackgrounds.kt` | 473 | `core/bg.rs` + `assets/backgrounds` | P2 |

（完整 50 个文件的映射在 P1 时随代码一起落到 `rust/MIGRATION.md`。）

## 8. 风险与缓解

| 风险 | 影响 | 缓解 |
|---|---|---|
| Dioxus 的 mobile 支持仍标 experimental | 构建/生命周期问题 | 平台壳自己持有 Activity + WebView，Dioxus 只负责 DOM 与状态；不依赖其移动端脚手架 |
| WebView 滚动 + 模糊掉帧（低端机） | 用户可感知卡顿 | 沿用现有 `LocalSgGlassEnabled`/`LocalSgTransitioning` 降级思路，CSS 里做 `.no-glass` 开关 |
| 首次打开白屏（WebView 初始化） | 「第一次打不开」重演 | 平台壳先显示原生启动图 / 原生白卡占位，等首帧 `rendered` 回调再淡入 |
| 中文输入法/候选框异常 | 核心功能不可用 | P2 验收必含「输入法打中文、长按选词、粘贴图片」用例 |
| 无真机（当前 `adb devices` 空） | 动效无法验收，只能盲写 | **需要你接一台设备的 USB 调试或开无线 adb**，否则 P1 的闸门数据拿不到 |
| 数据损坏 | 用户数据丢失 | P0–P2 Rust 只读；写入前先在 Kotlin 版做一份导出备份；`sqlite3_backup` API 快照 |

## 9. 本机环境现状（已核实）

- `rustc` / `cargo` **1.100.0**，host `x86_64-pc-windows-gnu`（自带 rust-mingw 链接器，不依赖 Visual Studio）。
- 已装 target：`aarch64-linux-android`、`armv7-linux-androideabi`、`x86_64-linux-android`。
- NDK：r27c，位于 `C:/Users/Administrator/ndk/android-ndk-r27c`（直连 `dl.google.com` 下载；`sdkmanager` 在本机会卡在交互式 license 提示；MSYS 没有 `unzip`，用 `tar -xf` 解 zip）。
- **Windows 上给 cargo 配 NDK 链接器的坑**：NDK 只提供 `aarch64-linux-android24-clang.cmd` 这种批处理包装，`CreateProcess` 不能直接执行 `.cmd`，所以 `linker` 必须指向 `bin/clang.exe`，目标三元组与 API level 用 `-C link-arg=--target=aarch64-linux-android24` 传给 clang。封装好的脚本：`.workbuddy/build-android.sh [arm64-v8a|armeabi-v7a|x86_64]`（编译 + 拷进 `app/src/main/jniLibs/<abi>/`）。
- 构建命令：`bash .workbuddy/build-android.sh`，之后 `export JAVA_HOME=C:/Users/Administrator/Java/jdk21 && ./gradlew.bat :app:assembleRelease --offline`。
- 网络：`github.com` 不通；`static.rust-lang.org` 约 33 KB/s（已改用清华 TUNA 镜像）；`dl.google.com` 约 6.9 MB/s；`crates.io` sparse index 与 `static.crates.io` 正常。
- 设备：`adb devices` 为空 → P0 只在二进制层验证（ELF 机器字、导出符号、APK 打包结果），JNI 往返要等有真机。

## 10. P0 验收记录（2026-11-28）

| 检查项 | 结果 |
|---|---|
| `cargo build --release --target aarch64-linux-android` | ✅4m01s（首次含依赖） |
| ELF 头 | ✅`ELF64 / DYN / Machine: AArch64`；armv7 = `ARM`，x86_64 = `X86-64`，x86 = `Intel 80386` |
| 导出 JNI 符号 | ✅`Java_com_mt_pronto_core_NativeBridge_ping`、`..._initLogging`（每个 ABI 各 2 个） |
| 纯 C ABI 符号 | ✅`pronto_core_version` |
| .so 体积 | arm64 355 KB / armv7 240 KB / x86_64 383 KB / x86 384 KB（`opt-level="z"` + LTO + strip） |
| 打包进 APK | ✅`lib/{arm64-v8a,armeabi-v7a,x86,x86_64}/libpronto_core.so` 均存在 |
| `:app:assembleRelease` | ✅BUILD SUCCESSFUL（AGP 提示 "Unable to strip libpronto_core.so" = 已 strip 过，无影响） |
| `:app:testDebugUnitTest` | ✅通过（含 `NativeBridgeTest` 桌面 JVM 降级路径） |
| 签名产物 | ✅`dist/shiguang-release.apk` 22,144,732 B，v2/v3 签名验证通过 |
| **未验证** | ⏳真机 JNI 往返（`ping()` 返回 `pong: … (core 1.0.0)`），需设备 |

## 11. P1 第 1 步：只读数据层（2026-11-28）

目标：在没有 Rust UI 的阶段，就让 Rust 侧能读 Kotlin 写的库，并在真机上能自证。

| 项 | 结论 |
|---|---|
| SQLite 从哪来 | NDK sysroot 里**没有** libsqlite3（不是公开 NDK API），所以 `rusqlite` 用 `bundled` 自带 SQLite 源码，只在 `cfg(target_os = "android")` 下编译；桌面 `cargo test` 完全不碰 SQLite。 |
| 只读保证 | `SQLITE_OPEN_READ_ONLY | NO_MUTEX` + `PRAGMA query_only = 1`；Rust 侧 P0–P2 **绝不 DDL**（动了表结构会破坏 `room_master_table` 的 identity hash，导致老 Kotlin 版打开库直接 schema 校验失败）。 |
| 可测性 | 数据库实现只在 Android 编译，但列名映射/JSON 列容错是数据兼容关键 → 抽出 `RowSource` trait，映射层用内存假行单测；`cargo test` 9 passed。 |
| JSON 列口径 | `src/codec.rs` 1:1 复刻 Kotlin `Converters`：空值/空白→空列表；坏 JSON→空列表；逐项 `optString` 后跳过空白项；elements 缺字段给默认值、非对象项跳过。 |
| JNI | `NativeBridge.schemaVersion/countMemories/listMemoriesJson`（失败 -1 / null，不抛）；Rust 侧 `Java_com_mt_pronto_core_NativeBridge_db*`，失败 `log::warn!` 进 logcat。 |
| 真机自证 | `DiaryApplication.probeRustCoreReadPath()`：启动 1.5s 后用 Rust 只读打开 `shiguang.db`，logcat 过滤 `DiaryApplication` 看到 `rust read probe ok: schema=7 memories=N path=…`。 |
| .so 体积 | 自带 SQLite 后：arm64 1,480,432 B / armv7 1,251,556 / x86_64 1,563,504 / x86 1,663,856（原为 355 KB 级）→ 未压缩 APK 22.1 MB → 26.7 MB。**后续可减小**：`LIBSQLITE3_FLAGS` 关掉未用的 SQLite 特性，或只保留 arm64+armv7 两个 ABI。 |
| 验收 | `:app:assembleRelease` ✅、`:app:testDebugUnitTest` ✅、`dist/shiguang-release.apk` 26,748,636 B（v2/v3 通过）；四个 ABI 的 `libpronto_core.so` 均打入 APK，`llvm-readelf -d` 确认没有动态依赖 libsqlite3（静态编入）。 |

## 12. UI 渲染路径的重新确认（2026-11-28）

查 crates.io 索引确认：**Dioxus 0.7.10 的 `mobile` feature = `dep:dioxus-desktop` + `dioxus-config-macro/mobile`**，
也就是说官方移动端走的就是 **wry + android-activity（系统 WebView）**，这正是 §2 选 Dioxus 时依赖的
「WebView 白送 IME/候选框 + CSS `backdrop-filter`」前提。据此新建 `rust/crates/pronto-ui`：
`dioxus = { version = "0.7", default-features = false, features = ["lib", "launch", "logger", "mobile"] }`，
`crate-type = ["cdylib", "rlib"]`，先只渲染一个 `拾光 · Rust 核心 x.y.z` 占位页，用来验证「Rust RSX → Android WebView」这条链路能编、能链、能打包。


## 13. P1 第 2 步：Android 壳打通（app-rs，2026-11-28）

目标：让 Dioxus 写的那一页真的能在设备上被 WebView 渲染出来 —— 这是「UI 用 Rust」的最后一道未知数，
过了这一步，后面才是量（逐屏复刻）。

### 13.1 关键事实（都是查源码确认的，不是猜的）

| 问题 | 答案 |
|---|---|
| 谁把 Rust 拉起来 | tao 的 `android_binding!` 生成 `Java_dev_dioxus_main_WryActivity_{create,start,stop,resume,pause,save,destroy,memory,focus,onActivityDestroy}`；`create` 里调 `root()`，`root()` 用 `dlsym(RTLD_DEFAULT, "main")` 找符号再调用。 |
| 所以 cdylib 要做什么 | `pronto-ui` 必须自己导出裸 `main`（`#[unsafe(no_mangle)] pub extern "C" fn main()`），角色等同 `dx` 生成的 bin 里的 `fn main`。已加。 |
| Kotlin 胶水层从哪来 | wry 的 `build.rs` 在**交叉编译 Android 时**把 `src/android/kotlin/*.kt` 里的 `{{package}}`/`{{library}}` 替换后写到 `WRY_ANDROID_KOTLIN_FILES_OUT_DIR`。7 个文件 + `proguard-wry.pro`。 |
| 包名能不能改 | **不能**：JNI 符号名硬编码 `dev.dioxus.main`。所以 app-rs 的 `namespace = 'dev.dioxus.main'`（`Logger.kt` 直接用同命名空间下的 `BuildConfig.DEBUG`），`applicationId = com.diary.app.rs`（与 Kotlin 版并存安装）。 |
| Activity 要写什么 | `class MainActivity : WryActivity()`，`WryActivity` 是 `abstract class ... : AppCompatActivity()`，必须配 AppCompat 主题（`Theme.AppCompat.Light.NoActionBar`）。 |
| 页面从哪加载 | dioxus-desktop 内嵌了 `prod.index.html`（release 用 `prod`），WebView 打开 `dioxus://index.html/`；Android 分支 `BASE_URI = https://dioxus.index.html/` 且 `with_https_scheme(true)`，由 `RustWebViewClient` 的 `WebViewAssetLoader` 拦截。**不需要 dx serve**。 |
| 环境变量坑 | `WRY_ANDROID_KOTLIN_FILES_OUT_DIR` 会被 `canonicalize()`，MSYS 风格 `/c/...` 路径直接 panic；必须 `cygpath -w` 转成 `C:\...`，且目录要预先存在。已写进 `.workbuddy/build-android.sh`。 |

### 13.2 新增 / 改动

- `rust/crates/pronto-ui/src/lib.rs`：加 Android `main` 导出；占位页改成一张「玻璃卡片 + 网格渐变背景」的首页（内联 `<style>`，不引 manganis 资源，排除「资源没打包导致白屏」的干扰项），用来同时验证中文渲染、圆角阴影、`backdrop-filter`。
- `app-rs/`（新 Gradle 模块，已 `include ':app-rs'`）：`namespace dev.dioxus.main`、`applicationId com.diary.app.rs`、`minSdk 26 / compileSdk 36 / targetSdk 36`、`abiFilters arm64-v8a`（P1 只验一个 ABI）、`useLegacyPackaging = true` 配 `extractNativeLibs="true"`、debug/release 都可出包。资源（图标/AppTheme/network_security_config）从 dioxus-cli 0.7.10 的 `assets/android/gen/app/src/main/res` 复制。
- `.workbuddy/build-android.sh`：`PKG=pronto-ui` 时自动导出 `WRY_ANDROID_PACKAGE=dev.dioxus.main`、`WRY_ANDROID_LIBRARY=pronto_ui`、`WRY_ANDROID_KOTLIN_FILES_OUT_DIR`（cygpath -w），产物拷进 `app-rs/src/main/jniLibs`。**一条命令就能重建**：`PKG=pronto-ui JNILIBS_DIR="$PWD/app-rs/src/main/jniLibs" bash .workbuddy/build-android.sh arm64-v8a`。
- 16KB page size：`targetSdk 35+` 要求 `.so` 按 16KB 对齐（Android 15 有 16KB 页设备，Play 也强制）。直接调 clang 链接时 r27 的默认 spec 没带上来，之前四个 ABI 的 `.so` 都是 `Align 0x1000`。已在脚本里对 arm64-v8a / x86_64 补 `-Wl,-z,max-page-size=16384`，`llvm-readelf -l` 现在是 `0x4000`。

### 13.3 验收（无真机，只到二进制层）

| 项 | 结论 |
|---|---|
| `libpronto_ui.so`（arm64-v8a） | ✅5,671,024 B，`Align 0x4000`；导出 `main` + `start_app` + 10 个 `Java_dev_dioxus_main_*` |
| `:app-rs:assembleDebug` | ✅BUILD SUCCESSFUL，`dist/shiguang-rs-debug.apk` 10,148,670 B |
| APK 结构 | ✅`lib/arm64-v8a/libpronto_ui.so` 在包内；`aapt2 dump badging` → `package=com.diary.app.rs`、`launchable-activity=dev.dioxus.main.MainActivity`、`native-code='arm64-v8a'` |
| 签名 | ✅debug keystore 自动签名（`apksigner verify` → CN=Android Debug），可直接安装 |
| `:app` 侧回归 | ✅`:app:assembleRelease` 仍成功（四个 ABI 的 core `.so` 重新按 16KB 对齐后重打），`dist/shiguang-release.apk` 26,748,636 B（v2/v3 通过），`cargo test -p pronto-core` 9 passed |
| 16KB 页对齐（APK 内副本） | ✅从两个 APK 里解出 arm64 `.so` 复核：`libpronto_core.so` / `libpronto_ui.so` 的 LOAD 段 Align 均为 `0x4000` |
| **未验证** | ⏳真机启动（`adb devices` 仍为空）：① 页面是否渲染出玻璃卡片；② logcat 有无 `Tauri` 前缀日志/panic |

### 13.4 上机自检清单（给用户 / 下一轮有设备时）

1. 装 `dist/shiguang-rs-debug.apk`（与 Kotlin 版并存，图标「拾光 · Rust」）。
2. 打开后应看到：网格渐变背景 + 「记忆」标题 + 一张能透出背景模糊的玻璃卡片。
3. 若白屏：`adb logcat | grep -E "pronto|Tauri|dioxus|AndroidRuntime"`；白屏但无崩溃通常是 WebView 没拿到 `dioxus://index.html/`（asset loader）或 Rust 侧 `main` 没被调到。
4. 若闪退：多半是 `System.loadLibrary("pronto_ui")` 失败（ABI 不匹配/16KB 对齐）或 panic（`panic = "abort"` 会直接杀进程，日志里能看到 `attempt to unwind out of rust`）。

## 14. P1 第 3 步：主页复刻 + 设计令牌单一来源（2026-11-28）

本轮把「占位页」换成了真正的主页（记忆列表），并把 Kotlin 的设计令牌搬到 Rust，
避免后续逐屏迁移时颜色/圆角/字阶各写一份而漂移。

### 14.1 新增 / 改动

| 文件 | 作用 |
| --- | --- |
| `rust/crates/pronto-ui/src/theme.rs` | 设计令牌：`LIGHT`/`DARK` 两套 `Palette`（与 `ShiGuangTheme.kt` 的 `lightDefaultPalette()`/`darkDefaultPalette()` 逐值对应）、`Radius`（SgShape 12/16/24/28/32）、`Space`（SgSpacing）、`global_css()` 生成 CSS 变量 + reset + 复用组件样式 |
| `rust/crates/pronto-ui/src/home.rs` | 主页：悬浮玻璃顶栏（大标题 + 两枚圆形按钮）→ 分类胶囊行 → 记忆卡列表 → 玻璃底栏 + 中间加号；样例数据用真 `pronto_core::model::Memory` |
| `rust/crates/pronto-core/src/timefmt.rs` | 时间标签（今天 `14:46` / `昨天` / `周六` / `11月28日` / 跨年补年份）；Howard Hinnant civil-from-days，无依赖 |
| `rust/crates/pronto-ui/src/lib.rs` | 根组件改为 `HomePage`；`render_static_html()`（`snapshot` feature） |
| `rust/crates/pronto-ui/src/preview.rs` | 桌面预览 bin（`preview` feature，`cargo run -p pronto-ui --features preview`） |
| `rust/crates/pronto-ui/src/snapshot.rs` | 把同一套 RSX 用 `dioxus-ssr` 渲染成静态 HTML 的 bin（`snapshot` feature） |
| `.workbuddy/shot.sh` | Edge 无头模式截图：`bash .workbuddy/shot.sh <html> <png> [宽 高]`，默认 412x915 @2x（Pixel 7 视口） |

为什么 `timefmt` 放 core 而不是 ui：桌面（WebView 相关依赖）在这台机器上链接不正常（见 14.3），
放 core 里就能跑单测；以后通知、小组件也要用同一个时间口径。

### 14.2 令牌对照（Kotlin → Rust）

| Kotlin | Rust | 值（浅色） |
| --- | --- | --- |
| `ShiGuangPalette.bg` / `bgGradient` | `Palette::bg` / `bg_gradient` | `#EEF0F4` / `#F1F3F6 #EBEDF2 #F1F3F6` |
| `cardSurface`（本轮白卡） | `Palette::card` | `#FFFFFF` |
| `detailSurface` | `Palette::detail` | `#FFFFFF` |
| `onSurface` / `onSurfaceSecondary` / `onSurfaceTertiary` | 同名 | `#2B2D33` / `#6A6E78` / `#9AA0AB` |
| `hairline` | `Palette::hairline` | `#D8DCE3` |
| `accent` / `accentText` / `accentSoft` | 同名 | `#FF6900` / `#C24E00` / `#FBE8D8` |
| `SgShape` large / xLarge / sheet / popup | `Radius::LARGE` … | 24 / 28 / 32 / 25 px |
| `SgSpacing` screenHorizontal / cardPadding / cardGap | `Space::*` | 20 / 16 / 12 px |
| `SgTextRole` TitleXLarge / TitleLarge / Body / BodySmall / Label | CSS 内联（23/19/14/13/12 px） | 行高 30/27/22/19/16 |

超椭圆：CSS 只能写圆弧，`24px` 与 `SuperellipseShape(24.dp)` 的差别只在拐角收尾；
P1 先对齐尺寸，若真机对比后觉得「圆得发钝」，再考虑 `paint worklet` 或内联 SVG 路径。

### 14.3 视觉验证：桌面 WebView 这条路在本机不通（已定位）

- 现象：`cargo build -p pronto-ui`（宿主 `x86_64-pc-windows-gnu`）能过，但产物一启动就
  `STATUS_ACCESS_VIOLATION (0xC0000005)`，连 `unittests` 二进制都在 `main` 之前就崩，无任何输出。
- 根因：`windows-sys 0.61`（dioxus-desktop / webview2-com 依赖链）用 `kind = "raw-dylib"`，
  rustc 需要外部 `dlltool` 生成 import library。本机没有 mingw-w64 binutils；
  rust-mingw 自带的 `dlltool.exe` 只是个 stub（`CreateProcess` 直接失败）。
  换用 NDK 的 `llvm-dlltool.exe` 能骗过链接，但产物 import table 不可靠 → 启动即 AV；
  单独验证 `cargo add windows-sys` 的最小程序则报
  `failed to add native library ... kernel32.dll_imports.lib: 系统找不到指定的文件`。
- 结论：**这不是我们的代码问题，Android 路径（NDK clang/llvm）完全不受影响**。
  要让桌面预览/`cargo test -p pronto-ui` 可用，需要装真 mingw-w64 binutils
  （MSYS2 的 `mingw-w64-x86_64-binutils` + `-gcc`），或者给宿主再装 MSVC 工具链走 msvc target。
- 因此本轮的界面正确性只能靠：① 二进制层检查（`.so` 符号、APK 内容、16KB 对齐、验签）；
  ② 真机截图；③ `snapshot` feature（等宿主链修好后一条命令就能出图）。

### 14.4 验收（本轮）

| 项 | 结果 |
| --- | --- |
| `cargo test -p pronto-core --target x86_64-pc-windows-gnu` | **15 passed**（新增 timefmt 6 项：今天/昨天/周几/同年/跨年/零值） |
| `libpronto_ui.so`（arm64-v8a，含新主页） | 5,753,296 B |
| `:app-rs:assembleDebug` | BUILD SUCCESSFUL |
| `dist/shiguang-rs-debug.apk` | 10,180,909 B，v2 验签通过（CN=Android Debug），内含 `lib/arm64-v8a/libpronto_ui.so` 5,753,296 B |
| 真机显示效果 | **未验证**（`adb devices` 依然为空） |

### 14.5 真实数据的接管方式（待定，P1 的下一步）

app-rs 是独立沙箱（`com.diary.app.rs`），读不到 `com.diary.app` 私有目录里的 `shiguang.db`。
三个选项：

- **A. 覆盖安装接管（推荐，也是 PLAN §5 的终局）**：Rust 版直接用 `applicationId com.diary.app`
  + 同签名覆盖安装，DB 路径完全相同，`pronto-core` 打开就是同一份库。风险：一旦装上就回不去了
  （除非用户备份），所以放在 P2 完成「列表 + 详情 + 编辑器」可日常使用之后再做。
- **B. 内置样例库**（P1 期间）：`assets/` 里带一份脱敏小库，体验路径先跑通。
- **C. 签名级 ContentProvider 导出**：Kotlin 版暴露 `signature` 保护的只读 provider，
  app-rs 首次启动把 DB 复制进自己沙箱。只适合开发期对照，多一份同步成本。

当前 `home.rs` 用样例数据（`sample_memories()`），接口已经按 `Vec<Memory>` 写死，
换真实查询时只改数据源，不动视图。

## 15. P1 第 4 步：分类对齐 + 主页⇄详情导航（2026-11-28）

在样例数据阶段先把「筛选口径」和「点卡片进详情」钉死，避免后面接真库时再改视图契约。

### 15.1 新增 / 改动

| 文件 | 作用 |
| --- | --- |
| `pronto-core/src/categories.rs` | 复刻 Kotlin `MemorySections`：分组 `""/life/work/note`、分类 id/标签/圆点色、`section_id_of_category` / `matches_section`；单测锁映射 |
| `pronto-core/src/timefmt.rs` | 新增 `format_full`（详情页 `yyyy年M月d日 HH:mm`） |
| `pronto-ui/src/detail.rs` | 详情阅读页：返回/更多圆钮、Hero 标题、时间+分类点、标签胶囊、「原始输入」表面卡、提醒占位、更多菜单浮层 |
| `pronto-ui/src/home.rs` | 筛选胶囊改用 `SECTIONS`；卡片加分类头/圆点/时间；空态对齐 `CheckEmptyState`（灰圆+✓+暂无记忆）；`on_open: EventHandler<Memory>` |
| `pronto-ui/src/lib.rs` | 轻量路由：`use_signal<Option<Memory>>` 在 `HomePage` / `DetailPage` 间切换（P1/P2 不引 router） |
| `pronto-ui/src/theme.rs` | 卡片头/空态/详情/菜单 CSS |

### 15.2 验收

| 项 | 结果 |
| --- | --- |
| `cargo test -p pronto-core` | **18 passed**（新增 categories 3 项） |
| `cargo check -p pronto-ui`（host gnu） | ✅ |
| `PKG=pronto-ui … build-android.sh arm64-v8a` | ✅ `libpronto_ui.so` 5,808,760 B |
| `:app-rs:assembleDebug` | ✅ BUILD SUCCESSFUL → `dist/shiguang-rs-debug.apk` 10,201,712 B |
| 桌面 snapshot / preview | ⏳ 仍受宿主 `dlltool` 限制（同 §14.3），未跑通 |
| 真机点卡片→详情 | ⏳ 无设备 |

### 15.3 下一步（P1 收尾 / P2）

1. **数据源**：按 §14.5 选 A/B/C；选定后把 `home.rs` 的 `sample_memories` 换成 `pronto-core` 查询（视图不动）。
2. **详情数据**：主页传入的已是完整 `Memory`；接真库后同一结构体即可。
3. **编辑器 / 新建**（`NewMemorySheet`）→ P2。
4. 有真机后装 `dist/shiguang-rs-debug.apk`：筛选胶囊、点卡片进详情、返回。

## 16. P2 第 1 步：新建/编辑器 + 会话内存数据源（2026-11-28）

写权仍在 Kotlin（P3 才交接），所以新建/编辑先进 **进程内 Store**，把
「列表 → 详情 → 编辑 → 回写列表」主链路先点通；接真库时只换 Store 实现。

### 16.1 新增 / 改动

| 文件 | 作用 |
| --- | --- |
| `pronto-ui/src/store.rs` | `Store(Arc<Mutex<Vec<Memory>>>)`：list/insert/update/soft_delete；`PartialEq` 按 Arc 指针；单测 3 项 |
| `pronto-ui/src/editor.rs` | 新建/编辑全屏表单：关闭/标题/保存圆钮、大内容区（字数/清空）、可选标题、分类圆点选择 |
| `pronto-ui/src/home.rs` | 接 `Store` + `rev` 刷新；FAB → `on_new`；空态改「点右下角 +」 |
| `pronto-ui/src/detail.rs` | 菜单「编辑」→ `on_edit`（回传当前 `Memory`） |
| `pronto-ui/src/lib.rs` | 路由 `Home / Detail(id) / Editor(Option<id>)`；保存后 `data_rev++` 强制主页重读 |
| `pronto-ui/src/theme.rs` | 编辑器顶栏/表面卡/分类胶囊 CSS |

### 16.2 验收

| 项 | 结果 |
| --- | --- |
| `cargo check -p pronto-ui` | ✅ |
| `cargo test -p pronto-ui` | ⏳ 编译过，**运行**仍触发宿主 `0xC0000005`（同 §14.3 dlltool）；store 逻辑在 Android 路径用 |
| `cargo test -p pronto-core` | ✅ 18 passed |
| `libpronto_ui.so` arm64 | 5,867,952 B |
| 打包 | 见 `dist/`（与 `pack-dist.sh` 一致） |
| 真机主链路 | ⏳ 无设备 |

### 16.3 仍未做（P2 余量）

- 图片选择/预览（需平台 Intent / file protocol）——格子与全屏查看占位已做
- 真库只读接入（§14.5 A/B/C）
- 容器变换转场、下拉关闭
- 提醒/更多选项二级页

## 17. P2 收尾 + P3 主屏骨架（2026-11-28）

映射表见 `rust/MIGRATION.md`。

### 17.1 本轮落地

| 能力 | 文件 |
| --- | --- |
| Store：搜索 / 分组 CRUD / 回收站恢复与彻底删 | `store.rs` |
| 搜索模式顶栏 | `home.rs` |
| 详情：删除确认、图片全屏查看 | `detail.rs` |
| 时间轴按月分组 | `timeline.rs` |
| 回收站 30 天 | `trash.rs` |
| 分组页 + 组详情 | `groups.rs` |
| 设置导航壳 + 关于/数据 | `settings.rs` |
| 底栏：记忆/分组/回收站/设置 | `home.rs` + `lib.rs` 路由 |
| 编辑器分组选择 | `editor.rs` |

### 17.2 验收

| 项 | 结果 |
| --- | --- |
| `cargo check -p pronto-ui` | ✅ |
| `cargo test -p pronto-core` | ✅ 18 passed |
| 真库写 / P4 后台 / P5 去 Kotlin UI | ⏳ 未做（需 A/B/C 决策 + 真机 + 平台件） |

## 18. 数据方案 C+B 真机打通（2026-11-28）

设备：`4d9b219d`（24129PN74C）。双装 `com.diary.app` + `com.diary.app.rs`。

### 18.1 实现

| 件 | 说明 |
| --- | --- |
| `MemoriesExportProvider` | authority `com.diary.app.memories`，**同签名**只读 JSON（memories+groups） |
| app-rs `<queries>` | Android 11+ 包可见性，否则 `query=null` |
| `MainActivity.inject` | 查询 Provider → 写 `files/remote_payload.json` → JNI `loadRemoteJson` |
| `Store::with_sample` | 读磁盘 payload → `from_remote`，否则样例（B） |
| serde `default` | kotlinx `encodeDefaults=false` 省略字段，Rust 必须 `#[serde(default)]` |

### 18.2 真机验收

| 项 | 结果 |
| --- | --- |
| Provider 签名校验 | ✅ shell 调用 SecurityException；双 debug 包 SHA-256 一致 |
| `inject_status` | ✅ `ok=true remoteCount=10` |
| `home_probe` | ✅ `n=10 remote=true titles=["随手记","表白网页 HTML 源码",…]` |
| 冷启动 `am start -W` | ✅ **TotalTime ≈ 292ms**（P1 闸门「<800ms」达标） |
| uiautomator（一次全量 dump） | ✅ 可见「随手记 10」「表白网页 HTML 源码」等真数据 |
| screencap | ⚠️ 本机对 WebView 偶发抓到旧帧/样例帧；以 `home_probe` + uiautomator 为准 |
| `adb shell input tap` | ⚠️ 设备禁用 INJECT_EVENTS，无法脚本点卡片 |

### 18.3 仍开放

- P3：主题材质/背景图全量、加密备份(WebDAV)、隐私 PIN 校验、**真 LLM 对话**  
- P4：提醒调度、应用锁、深链、MCP(axum)；小组件等留 Kotlin  
- P5：动效验收、去 Kotlin UI、v4.0 —— 需人工真机点选  
- §4 掉帧闸门需人工滚动测量  

## 19. P3 增量：设置可交互子集（2026-11-28）

| 页 | 能力 |
| --- | --- |
| 个性化 | 浅/深切换 UI、瀑布流开关 UI（会话级） |
| 备份 | `Store::export_json` / `write_backup_file` → `files/backup-export.json` |
| 隐私 | 启用/生物识别开关 UI；PIN 仍走 Kotlin |
| AI 与 MCP | 迁移状态说明 |
| 数据 | 显示当前是否 Provider 真数据 + 计数 |
| 分类归一 | Provider 空 `category` → `note`，筛选圆点正常 |

验收：`cargo check -p pronto-ui` ✅；真机 `home_probe n=10`。

## 20. 聊天主屏（P3，2026-11-28）

`rust/crates/pronto-ui/src/chat.rs` 对齐 `MemoryChatScreen` 主结构：

- 空态：欢迎语 + 建议问题（可点发送）+ 换一换  
- 消息：用户右侧气泡 / 助手无气泡 Markdown（段落·列表·代码）  
- 快捷胶囊：检索范围 / 记忆洞察 / 提醒速览 / 今日回顾  
- 输入条：多行 textarea + 发送  
- **mock 回复**：本地检索 Store（未接 LLM；接入在 AI 阶段）  
- 底栏改为 Kotlin 布局：**问拾光 | 记忆 | 分组 | + | 设置**；回收站/时间轴进设置  

验收：Android `libpronto_ui.so` 6,165,288 B；`dist/shiguang-rs-debug.apk` 10,322,258 B。真机点「✦ 问拾光」验证。

## 21. 聊天功能补齐（P3，2026-11-28）

在 §20 基础上补齐：

| 能力 | 实现 |
| --- | --- |
| 检索范围弹层 | `ScopeSheet`：全部/分组/指定记忆 + 应用；`MemoryScope` 对齐 Kotlin |
| 历史会话 | `chat_history.json`；列表/继续对话/删除；发送后自动 `save_chat` |
| Enter 发送 | textarea `onkeydown` Enter（Shift+Enter 换行） |
| 重新生成 | 弹出最后一条 assistant，按上一条 user 重发 mock |
| 复制 | toast 提示 + `copy_via_dom` 钩子 |
| 新对话 | 顶栏「＋」清空会话 |
| mock 按范围过滤 | `scope.filter(&store.list())` 再检索 |
| 图片 | 占位 toast（系统相册待接） |

Store：`ChatSession` / `ChatMessage` / `MemoryScope` + `save_chat`/`list_chats`/`delete_chat`。

验收：`cargo check -p pronto-ui` ✅；`libpronto_ui.so` **6,260,224 B**；APK 已打包。

**仍未做**：真 LLM、图片多选、Room 会话写库、WebView 剪贴板完整 IPC。

## 22. P4 第 1 步：提醒列表 + MCP 骨架（2026-11-28）

| 项 | 内容 |
| --- | --- |
| 提醒页 | `reminders.rs`：有 `reminderAt` 的记忆、过期标红、清除提醒、点开详情 |
| Store | `list_reminders` / `set_reminder`（0=清除） |
| 设置入口 | 设置 →「提醒事项」 |
| MCP | `pronto-core/src/mcp.rs`：单线程 `std::net` HTTP，`GET /health` + JSON-RPC `initialize`/`tools/list`/`tools/call`/`resources/list`；默认端口 8711 |
| AI 设置页 | 启动/停止本地 MCP 探针 |

验收：`cargo test -p pronto-core` **19 passed**（含 `mcp_health_and_initialize`）；`libpronto_ui.so` **6,320,008 B**；APK 已打包。

**P4 仍开放**：AlarmManager 真提醒调度、应用锁、深链、完整 MCP Streamable HTTP（axum+SDK）、小组件（Kotlin）。

## 23. P4 第 2 步：提醒编辑 + MCP 绑真数据（2026-11-28）

| 项 | 内容 |
| --- | --- |
| 提醒弹层 | 详情菜单「提醒/修改提醒」→ `datetime-local` + 提前量 + 重复；保存/校验「须晚于现在」/清除 |
| timefmt | 新增 `from_civil` / `parse_datetime_local` |
| 详情提醒区 | 显示具体时间 + 清除按钮；未设置时「设置提醒」 |
| MCP 快照 | `mcp::set_snapshot`；`memory_search` / `memory_list` 读快照返回标题列表 |
| AI 设置 | 启动 MCP 时 `set_snapshot(store.list())` |

验收：`cargo test -p pronto-core` **19 passed**（含快照搜索）；`libpronto_ui.so` **6,361,624 B**；APK 已打包。

## 24. P4 第 3 步：Alarm 提醒桥 + 深链（2026-11-28）

| 项 | 内容 |
| --- | --- |
| `reminders.json` | Rust `set_reminder` → `persist_reminders()` 写全量清单 |
| `ReminderSync`（app-rs） | 读清单 → `AlarmManager.setExactAndAllowWhileIdle`（无精确权限则降级） |
| `FireReceiver` | 到点通知 + 循环 `nextOccurrence` 重排 |
| 同步时机 | `onCreate` / `onWindowFocusChanged` 调 `ReminderSync.sync` |
| 深链 | `shiguang://memory/{id}`、`shiguang://chat` intent-filter（UI 路由后续接） |
| 权限 | POST_NOTIFICATIONS / SCHEDULE_EXACT_ALARM / RECEIVE_BOOT_COMPLETED |

验收：`:app-rs:assembleDebug` ✅；`libpronto_ui.so` **6,363,624 B**；APK 已打包。真机设提醒后回前台应出现闹钟（需通知权限）。

**P4 仍开放**：Boot 后 reschedule 进 app-rs、完整 MCP Streamable、应用锁。

## 25. 深链路由（2026-11-28）

| 项 | 内容 |
| --- | --- |
| `deeplink.rs` | 解析 `shiguang://memory/{id}` / `chat` / `groups` / `timeline` / `trash` / `settings` / `reminders` / `new` |
| 冷启动 | `PENDING` 字符串 → App `attach(Signal)` 首帧消费 |
| 热启动 | `onNewIntent` → JNI `loadDeepLink` → 直接 `Signal.set` |
| Kotlin | `MainActivity.handleDeepLink` 双次投递（create 前后 + newIntent），`setIntent` 更新 |
| Route | 新增 `Route::Reminders` |

验收：`cargo check -p pronto-ui` ✅；`libpronto_ui.so` **6,374,048 B**；APK 已打包。

真机：`adb shell am start -a android.intent.action.VIEW -d "shiguang://chat"` 应打开问拾光；`shiguang://memory/1` 进详情（需该 id 存在）。

## 26. P4 第 5 步：Boot 重排 + 应用锁（2026-11-28）

| 项 | 内容 |
| --- | --- |
| `BootReceiver` | `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` / QUICKBOOT → `ReminderSync.sync` |
| `AppLockRs` | app-rs 私有 PIN；`showIfLocked` 叠在 WebView 上 |
| 设置 → 应用锁 | Rust 写 `files/app_lock_pin` / `app_lock_disable`；回前台 Kotlin 导入 SharedPreferences |
| 深链 host | 扩展 groups/timeline/trash/settings/reminders/new |

验收：`:app-rs:assembleDebug` ✅；`libpronto_ui.so` **6,386,400 B**；APK 已打包。

**P4 基本齐**（提醒列表/编辑/Alarm/Boot/MCP 骨架+快照/深链/应用锁）。仍开放：完整 MCP Streamable、生物识别锁、小组件（Kotlin）。

## 27. MCP 协议补全（2026-11-28）

| 能力 | 说明 |
| --- | --- |
| HTTP | 读满 Content-Length；`Mcp-Session-Id` 响应头；404 |
| JSON-RPC | 批量数组；notification（无 id）不回 result；标准 error `{code,message}` |
| tools | `memory_search` / `memory_list` / **`memory_get`**，结果为 JSON 文本 |
| resources | list + **read**：`memory://index` / `welcome` / `config` |
| 快照 | `set_snapshot` 仍由设置页启动时注入 |

验收：`cargo test -p pronto-core` **19 passed**（含 resources/read、memory_get）；`libpronto_ui.so` **6,399,472 B**；APK 已打包。

试调用：
```bash
# 设置 → AI 与 MCP → 启动 后
curl -s http://127.0.0.1:8711/health
curl -s http://127.0.0.1:8711/ -d '{"jsonrpc":"2.0","id":1,"method":"resources/read","params":{"uri":"memory://welcome"}}'
```

## 28. 版本 / 图标 / 剩余功能批量迁移（2026-11-28）

| 项 | 内容 |
| --- | --- |
| 版本 | `versionCode 129` · `versionName 4.0.0-rc1`（衔接 Kotlin 128/3.22.31） |
| 图标 | 从主包拷贝全套 mipmap PNG + adaptive vector（HyperOS 风格） |
| `prefs.rs` | `ui_prefs.json`：强调色 / 深色 / 瀑布流 / 隐私开关 |
| 个性化 | 6 色主题、浅深、瀑布流（主页 `columns:2`） |
| 关于页 | 显示 4.0.0-rc1 / versionCode 129 |
| MCP | 新增 **`memory_save`**（写入快照，source=agent） |

验收：`cargo check` ✅；`cargo test -p pronto-core` 19 passed；APK badging 应显示 `4.0.0-rc1`；图标与主包一致。

**已迁（见 MIGRATION）**：真 LLM（配置回落 mock）、系统相册选图、加密备份 SGB1、隐私 PIN 验证解锁。  
**仍未迁**：WebDAV 自动定时备份、生物识别、小组件等平台件（Kotlin）；背景图与 LLM 异步化在 P3-2/P3-3 已补。

## 29. P1 边界冻结与迁移清单（2026-11-29）

| 项 | 内容 |
| --- | --- |
| 契约 | C1 路径（`filesDir` 由 Kotlin 注入）、C2 单一写入者、C3 桥接名单、C4 `namespace` 与 `applicationId` 分开处理、C5 schema v7 不 DDL |
| 新增 | `pronto-core/src/paths.rs`（`set_files_dir` / `file` / `database_path`）；JNI `MainActivity.setFilesDir`；`MainActivity.ensureNative()` |
| 清理 | 8 个文件、15 处写死的 `/data/user/0/com.diary.app.rs/files/...` |
| 文档 | [P1-boundary.md](P1-boundary.md)：功能矩阵、JNI 与文件协议表、写权阶段表、切换演练与回滚步骤 |

验收：`cargo test -p pronto-core` **29 passed**；`cargo check -p pronto-ui`（host 与 `aarch64-linux-android`）通过；
`grep -r com.diary.app.rs rust/` 仅剩 `paths.rs` 的过渡常量。

下一步：真机确认日志 `setFilesDir ok=true`；随后进 Phase 2 —— 写权实验（副本库 CRUD、双向打开）与 `Store` → `Repository` 解耦。

## 30. P2 写权实验与决策（2026-11-29）

| 项 | 内容 |
| --- | --- |
| 实验 E1–E6 | 写后 Room 校验通过（`user_version`/`identityHash` 不变、`integrity_check=ok`）、事务原子、单写者（`busy_timeout=3000` 阻塞 3.3 s 仍 locked）、**跨连接失效通知不成立**、只读连接可见新提交、误 `ALTER TABLE` 被 Room 拒绝打开 |
| 决策 | 并存期（P2–P4）**Kotlin Room 唯一写者**，Rust 只读 + 写命令桥；切换后（P5+）**Rust 唯一写者**；**不做双写** |
| 新增 | `pronto-core/src/db_write.rs`（SQL 常量 + `Param` + `RoomFingerprint` + `android::{Writer, probe}`，只在副本库上写）；JNI `MainActivity.runDbWriteProbe`；`MainActivity.maybeRunDbWriteProbe()`（`--es probeDbPath` 触发）；`tools/room-write-probe/{probe.py,device-probe.sh}` |
| 文档 | [P2-write-ownership.md](P2-write-ownership.md)：实验结果表、A/B/C 对比、桥接写命令契约、P2-1…P2-6 拆解 |

验收：`cargo test -p pronto-core` **40 passed**（新增 11 项契约测试）；`cargo check -p pronto-ui --target aarch64-linux-android` 通过；
`.so` 导出 `runDbWriteProbe` 且 LOAD 段 16 KB 对齐；`:app-rs:compileDebugKotlin` BUILD SUCCESSFUL。

下一步：真机跑 `bash tools/room-write-probe/device-probe.sh` 记录基线（当前无设备，阻塞中）；
随后 P2-3 `Store` → `Repository`、P2-4 写命令协议与幂等。

## 31. P2-3/P2-4 写命令协议与 Repository 抽象（2026-11-29）

把 `pronto-ui::store` 从「内存 Session 直改 + 磁盘重读」拆成**只读快照 + 写命令队列**，
这样并存期 Rust 不碰数据库、切换期又能直接把队列换成真正的 Rust 写入器。

| 项 | 内容 |
| --- | --- |
| 新增 | `pronto-core/src/commands.rs`（388 行）：`MemoryCommand` 线格式、`kind` 九种写命令、`ReminderPatch`、`CommandQueue`（`requestId` 去重、`MAX_PENDING=512`、落盘失败回滚）、`next_request_id`；`CORE_VERSION` → `0x00_02_00` |
| 重写 | `pronto-ui/src/repository.rs`（247 行）：`Snapshot`/`SnapshotSource`、`trait Repository`、`FileRepository`（队列落 `filesDir/command_queue.json`）、`InMemoryRepository`（单测用）、`ACTIVE` 全局仓库 |
| 改造 | `pronto-ui/src/store.rs`（797 行）：`insert/update/soft_delete/restore/purge/set_reminder/insert_group/rename_group/delete_group` 全部改为「先入队、再改内存」；新增 `read_snapshot()`、`normalize()`、`refresh_from_repository()`、`refresh_from_snapshot()`（有待执行命令时拒绝刷新，防冲掉乐观写入） |
| 桥接 | JNI `loadRemoteJson` 注入快照后立刻 `refresh_from_snapshot`；Rust 侧仍不持有 Room 连接 |

线格式（Kotlin 消费端按这个实现）：队列文件 `filesDir/command_queue.json`、`protocolVersion = 1`、
`requestId = "{kind}-{毫秒}-{序号}"`、命令可选字段一律 `camelCase` 且空字段省略、单条命令 1–3 KB。

验收：`cargo test -p pronto-core` **50 passed**；`cargo check -p pronto-ui`（host 与 `aarch64-linux-android`）通过；
release `.so` 7,657,432 字节、30 个 JNI 符号、4 个 LOAD 段 `0x4000` 对齐；
`:app-rs:assembleDebug` BUILD SUCCESSFUL（APK 11,804,383 字节，内含同一个 `.so`）。

未完成事项见 §32。

## 32. P2-5 / P2-7：跨进程命令消费端闭环（2026-11-29）

并存期的写入闭环打通：Rust UI 的写操作 → 命令队列 → ContentProvider → 正式版 Room 事务 → ack 删除。

| 方向 | 落点 |
| --- | --- |
| Rust 生产 | `store.rs` 写路径已在 P2-3 改为入队；本轮到 `commands.rs` 加 `ack()`、`repository.rs` 加 `trait Repository::ack` |
| Rust 暴露 | `pronto-ui/src/lib.rs`：`NativePaths_setFilesDir`（幂等注入）、`CommandBridgeProvider_pendingCommandsJson(max)`、`CommandBridgeProvider_ackCommands(idsJson)` |
| app-rs 桥 | 新 `NativePaths.kt`（Provider 与 Activity 共用的唯一注入点）、`CommandBridgeProvider.kt`（authority `com.diary.app.rs.commands`，签名级只读 + `call("ack")`） |
| 正式版消费 | 新 `data/bridge/RustCommandClient.kt`：`withTransaction` 逐条落 Room、`requestId` 记 SharedPreferences 防重放、失败不 ack；`AppContainer.rustCommandClient`；`MainActivity.onCreate` 后台触发 |
| P2-5 自检 | `MemoriesExportProvider` 新增 `/count`；app-rs 冷启动比对 `providerCount` vs Rust 解析条数，写入 `files/inject_status.txt` 的 `match=` 字段 |
| 清单/权限 | app-rs：`<permission com.diary.app.rs.permission.BRIDGE signature>` + Provider 声明；正式版：`<queries>` 加 provider/package + `<uses-permission BRIDGE>` |

验收：`cargo test -p pronto-core` **51 passed**；`.so` **7,674,512 字节**、33 个 `Java_*` 符号、4 个 LOAD 段 `0x4000` 对齐；
`:app-rs:compileDebugKotlin`、`:app:compileDebugKotlin`、`:app-rs:assembleDebug` 全部 BUILD SUCCESSFUL；
APK **11,810,064 字节**（内含同一 `.so`）；两侧 merged manifest 均含 Provider authority 与权限。

已知未验：没有真机 / 模拟器，`pullAndApply()` 与 `device-probe.sh` 都还没有在设备上跑过；
命令重放窗口（ack 前崩溃）靠 SharedPreferences 幂等键兜住，但仍需真机验证一次。

## 33. P2-2：增量数据通道（2026-11-29）

冷启动不再每次全量导出：有水位就只拉 `since` 之后的变化，增量不可信才回退全量。
线格式细节见 [P2-write-ownership.md §5.3](P2-write-ownership.md)。

| 方向 | 落点 |
| --- | --- |
| 协议/合并 | 新 `pronto-core/src/sync.rs`：`SyncMarker`（水位）、`MemoryDelta`/`Counts`/`StateRow`、`merge_delta`（upsert → 丢弃消失行 → 对齐删除/恢复 → 整表换 groups → 倒序 → 条数核对）、`MergeReport` |
| Rust 落盘 | `store.rs`：`persist_bundle`（`remote_payload.json` 改由 Rust 写）、`sync_marker_since`、`commit_full`、`apply_delta_json`（返回 -1/-2/-3 语义） |
| Rust 暴露 | JNI `MainActivity_syncMarkerSince()->jlong`、`MainActivity_loadRemoteDelta(JString)->jint`；`loadRemoteJson` 改走 `commit_full` 并接受 `serverTime` |
| 正式版产数据 | `Daos.kt` 新增 `MemorySyncState` / `changedSince(since)` / `syncStates()`；`MemoriesExportProvider` 全量加 `serverTime`/`counts`，新增 `?since=` 增量分支（`ExportDelta`） |
| app-rs 冷启动 | `injectRemoteMemories()` 拆为 `injectRemoteDelta()`（无水位/被拒 → null）+ `injectRemoteFull()` 回退；`remote_payload.json` 不再由 Kotlin 写 |

关键设计：**软删/恢复都不改 `updatedAt`**（`Daos.kt` 注释「保留记忆自己的时间」），
所以增量必须额外带全量行状态 `state: [[id, updatedAt, deletedAt]]`（5000 条约 100 KB），
否则恢复、永久删除都会漏。`state` 与全量导出的可见集一致，只含 `deletedAt IS NULL` 的行。

验收：`cargo test -p pronto-core` **61 passed**（sync 模块 10 项，含「条数不符回退全量」「按 state 对齐删除时间」）；
`cargo test -p pronto-ui --no-run` 编译通过（本机跑不了：桌面 WebView 缺 dlltool，见 §14）；
host / `aarch64-linux-android` 双 target `cargo check` 通过；
`.so` **7,696,288 字节**、35 个 `Java_*` 符号（新增两个同步入口）、4 个 LOAD 段 `0x4000`；
`:app:compileDebugKotlin` + `:app-rs:compileDebugKotlin` + `:app-rs:assembleDebug` 全 BUILD SUCCESSFUL；
APK **11,822,390 字节**（内含同一 `.so`，md5 `1168f200…`）。

已知未验/限制：
- 无真机，`syncMarkerSince` / `loadRemoteDelta` 的真实 IPC 往返没跑过。
- 首次启动仍全量一次（要写初始水位），之后才是增量。
- 回收站行不参与同步（与全量导出一致，Rust 侧回收站仍由正式版独占）。

## 34. P3-1：WebDAV 云端备份（2026-11-29）

设置 → 备份与恢复里的 WebDAV 从占位变成可用：把 SGB1 加密备份传到 WebDAV，
换机时拉回来解密并直接应用。

| 方向 | 落点 |
| --- | --- |
| 协议/传输 | 新 `pronto-core/src/webdav.rs`：`WebDavConfig`（url/username/password/remoteDir/autoBackup）、`normalize_base`（补 scheme、去尾斜杠）、`remote_dir_url`/`backup_url`（固定文件名 `shiguang-backup.sgbk`）、手写 base64 + `basic_auth_header`、`Request`/`Response`/`trait Transport`、`put_request`/`mkcol_request`/`get_request`、`upload`（404/409 → MKCOL 后重试一次；405 视为目录已存在）、`download`（404 → 「云端还没有备份」）、`status_error`（401/403/404/409/423/507/5xx 中文映射）、`display_url` 脱敏 |
| Android 传输 | `#[cfg(target_os = "android")] UreqTransport`：ureq 的 4xx/5xx 不当错误，取出状态码走统一映射 |
| 配置 | `files/webdav_config.json`（应用私有目录；密码与 PIN 同级别明文，展示时脱敏） |
| 编排 | 新 `pronto-ui/src/backup_web.rs`：`save_config`（校验后落盘）、`upload_backup(password)`（`export_json` → `backup::encrypt` → PUT）、`download_backup(password)`（GET → 解密 → `parse_remote_bundle` → `store::commit_full`）、`restore_local_backup(password)`（读 `files/backup-encrypted.sgbk` → `backup::decrypt_file` → `commit_full`，不联网） |
| UI | `settings.rs` BackupPage 新增 WebDAV 表单：地址/用户名/密码/远程目录 + 保存配置 + 备份密码 + 上传 / 恢复，状态与错误复用页面提示行；「加密导出」卡片加「从本机备份恢复（用上面的密码）」按钮 |

验收：`cargo test -p pronto-core` **74 passed**（webdav 12 项：base64 标准向量、Basic 头、
URL 拼接、PUT 载荷、404→MKCOL→重试、405 目录已存在、401 不重试、下载 404/空体、
配置落盘 roundtrip、脱敏；另 `backup::decrypt_file_roundtrip_and_missing`）；
host 与 `aarch64-linux-android` 双 target `cargo check` 0 error；
`.so` **7,727,488 字节**（md5 `c60620dbb931467d446c562c21b861bd`），35 个 `Java_*` 符号（本次无新 JNI），
4 个 LOAD 段 `0x4000`；`:app-rs:assembleDebug` BUILD SUCCESSFUL，APK **11,836,315 字节**
（md5 `59d1c432d444bc652627f9324fb8388a`，包内 `.so` 与 jniLibs 同 md5）。

已知未验/限制：
- 无真机：真实 WebDAV 服务（Nextcloud / 坚果云 / nginx-dav）的 PUT/MKCOL/认证没跑过，目前只有协议层单测。
- 上传/下载是同步网络调用，会阻塞 UI（与 LLM 调用同一批 P4 异步化）。
- 只做手动上传/恢复；`autoBackup` 字段已留但未接定时任务（P4）。
- 「从本机备份恢复」读的是私有目录里上一次「加密导出」写的 `backup-encrypted.sgbk`，不弹系统文件选择器（那是 P4 平台件）。
- 恢复整体替换本地镜像（`commit_full`），不做按 id 合并；回收站行不在备份可见集内（与全量导出一致）。

## 35. P3-2：LLM 请求异步化（2026-11-29）

聊天页点「发送」后不再卡住整个 WebView：网络请求挪到 tokio 的 blocking 线程池，
UI 立刻回到可交互（输入框、返回、滚动都能用），回复到了再落到消息列表。

| 方向 | 落点 |
| --- | --- |
| 运行时 | `pronto-ui/Cargo.toml` 新增 `tokio = { version = "1", default-features = false, features = ["rt"] }`（`dioxus-desktop` 的 `tokio_runtime` 默认开着，多线程 runtime 由它创建） |
| 调用 | `chat.rs`：点击处理只做「落用户消息 + `loading=true`」，然后 `Handle::try_current()` → `spawn_blocking(chat_completion)` → `dioxus::prelude::spawn` 里 await 结果 |
| 回填 | 新增 `fn deliver_reply(messages, loading, persist, reply)` 供两条路径共用；`persist()` 仍是原来那次本地会话落盘 |
| 兜底 | 拿不到 tokio runtime（宿主/无 runtime 环境）时退回同步调用，行为与改造前一致；网络失败/未配置/空回复统一由 `pronto_core::llm::choose_reply(model, fallback)` 决定用模型文本还是本地检索话术 |

验收：`cargo test -p pronto-core` **75 passed**（新增 `choose_reply_prefers_non_empty_model_text`）；
host 与 `aarch64-linux-android` 双 target `cargo check` 0 error。

已知未验/限制：
- 无真机：`spawn_blocking` 的唤醒链路（tokio timer → dioxus 事件循环）只在代码层保证，没在设备上观察过。
- `loading` 期间仍然禁用输入（前端行为不变），只是不再阻塞渲染线程。

## 36. P3-3：个性化背景图（2026-11-29）

设置 → 个性化新增「背景图」：从系统相册选一张，压到 1440px 长边后内联成 data URL，
盖在 `.app` 的三段渐变之上；可一键恢复默认。

| 方向 | 落点 |
| --- | --- |
| 图片内联 | 新 `pronto-core/src/image.rs`：`mime_for_path`（jpg/jpeg/png/webp/gif）、`data_url_for_file(path, max_bytes)`、`data_url(path, max_bytes)`、`MAX_IMAGE_BYTES = 2 MB`；复用 `webdav::base64_encode`（不引新依赖） |
| 降采样 | `app-rs/.../ImagePickerBridge.kt`：`launch(activity, maxItems, source)` 记住来源；`source == "background"` 时走 `saveBackground`——`inJustDecodeBounds` 估 `inSampleSize` → `createScaledBitmap` 长边 ≤1440 → JPEG 85 写 `files/background.jpg`（固定名，换图覆盖） |
| 偏好 | `prefs.rs`：新增 `background_image: String`（绝对路径）+ `background_css()`（按「路径|大小|mtime」缓存，未设置返回空串） |
| 样式 | `lib.rs::global_css()` 末尾拼 `prefs::background_css()`；`global_css_once()` 从 `OnceLock` 改成「偏好版本号 + 缓存」（`prefs::rev()` 每次 `set` 自增），改完不用重启进程 |
| 交互 | `images.rs`：`request_background_pick()`（落 `bg_pick_pending.txt` 再发选图请求）、`take_background_pick()`（读过即清标记）；`settings.rs::PersonalizationPage` 渲染前消费，落偏好并自增 tick 触发重建 |

验收：`cargo test -p pronto-core` **78 passed**（新增 `mime_by_extension` / `data_url_prefix_and_payload` / `rejects_too_large_and_unsupported`）；
host + `aarch64-linux-android` 双 target `cargo check` 0 error；`:app-rs:compileDebugKotlin` BUILD SUCCESSFUL；
release `.so` **7,746,048 字节**（md5 `5685aac7abb68b8566fd93a2fd39e260`，35 个 `Java_*` 符号）；
`:app-rs:assembleDebug` BUILD SUCCESSFUL，APK **11,843,411 字节**（md5 `2fbfa75f6783bb0ac116bc3f7743b3a4`，包内 `.so` 同 md5）。

已知未验/限制：
- 无真机：相册返回 → 页面刷新的时序没在设备上走过；当前实现是「回到个性化页/切页时消费」，若相册返回后页面没重绘，需要先切一次页面才看到效果。
- 图片是内联 data URL，不是 `file://` 或自定义协议：上限 2 MB（base64 后约 2.7 MB 样式文本）；换 P5 时若要更大/更省内存，应改成 wry 自定义协议。
- 背景图之外，详情页 gallery 的真实图片渲染在 P3-4 补齐（同一套 data URL 通道）。

## 37. P3-4：详情页 gallery 真实图片（2026-11-29）

详情页原来的 `.gallery-tile` 只是带路径 `title` 的空方块，点开查看器也是空盒子。
这一节把「图片通道」复用到阅读路径上：缩略图和查看器都直接渲染 `<img src="data:...">`。

| 方向 | 落点 |
| --- | --- |
| 编码缓存 | `pronto-core/src/image.rs` 新增 `data_url_cached(path, max_bytes)`：键 `路径|字节数|修改时间`，进程内最多缓存 8 张（LRU 淘汰最旧）；文件同名覆盖后键变化自动失效 |
| 渲染 | `detail.rs` 渲染前把前 12 张图的 data URL 算好；`.gallery-tile` 内放 `img.gallery-img`（`object-fit: cover`），失败显示「图片不可用」；超过 12 张补一行「还有 N 张」 |
| 查看器 | 点开查看器时从同一批结果里取，`img.viewer-img`（`object-fit: contain`、`max-height: 62vh`），找不到才退回原来的占位方块 |
| 样式 | `theme.rs`：`.gallery-tile` 加 `overflow:hidden` + `place-items:center`，新增 `.gallery-img` / `.gallery-fallback` / `.gallery-more` / `.viewer-img` |

验收：`cargo test -p pronto-core` **79 passed**（新增 `cached_url_survives_and_reacts_to_file_change`）；
host + `aarch64-linux-android` 双 target `cargo check` 0 error（顺手删掉 `lib.rs` 里没人用的 `use std::sync::OnceLock;`，warning 19 → 18）；
release `.so` **7,750,384 字节**（md5 `57fb6bedebf547e574cf6f6da9a815f8`，35 个 `Java_*` 符号，4 个 LOAD 段 `Align 0x4000`）；
`:app-rs:assembleDebug` BUILD SUCCESSFUL，APK **11,845,490 字节**（md5 `6e52ccdd8695d06a5b575e9d91484d03`，包内 `.so` 同 md5）。

已知未验/限制：
- 无真机：WebView 里一次塞进多张大图后的首帧耗时、内存占用没量过；单张上限 1.2 MB、最多 12 张，最坏约 19 MB 样式文本。
- 仍然没有生成缩略图：渲染的是原图降采样后的 data URL，图片本体不落第二份缓存文件；要省内存应在 P5 换成 wry 自定义协议 + 真实缩略图。
- 查看器没有翻页：一次只看一张，点关闭返回列表。

## 38. P3 验收自查：八块逐项打勾（2026-11-29）

P3 的验收口径是「设置/个性化/关于/AI/备份/回收站/时间线/隐私空间全量对齐、功能矩阵逐项打勾」。
这一节不再搬新功能，而是两侧各做一次只读审计后逐项对表，产出缺口清单：
见 **[P3-verification.md](P3-verification.md)**（83 项矩阵、优先级分级、验证与建议顺序）。

首版结论（数字见该文档）：**✅ 35 / 🟡 6 / ⛔ 42**，P3「全量对齐」目前不成立；
缺口集中在设置类偏好（通知记忆、底栏/快捷功能、分组排序）、AI 总开关与 MCP 鉴权、
系统文件选择器导入导出、缩略图与年度回顾；平台件（生物识别/图标/通知监听）仍留给 Kotlin 壳。

顺手修掉 4 项：
- 回收站 30 天自动清理（此前只有「剩 N 天」展示、永不真删）→ `store::purge_expired_trash()` + `App` 启动调用；
- 回收站未解锁时泄露隐私记忆 → `Store::trash()` 过滤 + `hidden_trash_count()` + 页面提示；
- 数据页写权文案过期（还写「真库写权交接在后续阶段」）→ 改成命令队列 + 主包唯一写者；
- 设置入口副标题过度承诺（「导出当前会话 JSON」「版本、开源许可」）→ 改成实际能力。

验收：79 passed（core 单测）/ 双 target check 0 error / `.so` 7,753,576 字节 md5 `b47725f9…` /
APK 11,846,569 字节 md5 `eb5948ba…`。

## 39. P3 验收补齐：P1 批次 7 项（2026-11-29）

按 [P3-verification.md](P3-verification.md) §2 的 P1 清单一次做完 7 项，✅ 从 35 提到 42（83 项口径）。

| 维度 | 落点 |
| --- | --- |
| 偏好重置 | `settings.rs`「恢复默认设置」+ 确认弹层 → `prefs::reset_appearance()`（含隐私 PIN 保护） |
| 主题 | `Prefs.theme_mode`（system/light/dark）+ `global_css()` 按模式注入 `theme::light_vars()/dark_vars()`；System 交 `prefers-color-scheme` |
| 关于页 | 检查更新（版本号比对话术）+ 更新日志三条 + 开源许可 |
| 缩略图 | `images::memory_thumb` + `.thumb-banner`，回收站/时间线接图 |
| 时间线 | 「那年今日」（同月同日、年份更早、≤3 条） |
| 时区 | `timefmt::set_tz_offset_minutes` + JNI `NativePaths_setTimeZoneOffsetMinutes` + Kotlin `TimeZone.getDefault().getOffset()` 注入；`timeline::month_key` 去掉硬编码 `+8h` |

验收：core 82 passed；双 target check 0 error；`.so` 7,770,272 字节 / **36 个 JNI 符号** / 16 KB 对齐；APK 11,851,059 字节。

口径说明：这些是「Kotlin 有、Rust 缺」的低成本补充，不代表 P3 全量对齐（仍余 🟡4 / ⛔37，P0 的自动备份、PIN 加密、MCP 鉴权未做）。
## 40. P0 三项：PIN 加密 / 自动备份 / MCP 鉴权（2026-11-29）

P3 验收自查里唯一的三个 P0，本轮全部落地。口径：纯 Rust、可单测、不引新依赖（加密复用已有 aes-gcm/pbkdf2/sha2/getrandom，网络复用 ureq）。

| 维度 | 落点 |
| --- | --- |
| PIN 不再明文 | `pronto-core/src/pin.rs`（PBKDF2-HMAC-SHA256 120k 轮 + 16 字节盐 + 常数时间比较）→ `prefs::{set_pin, has_pin, verify_pin, migrate_plaintext_pin}`；读到老 `privacy_pin` 立即换哈希并覆盖磁盘 |
| 自动备份 | `webdav.rs` 加 `auto_interval_hours` + `interval_hours()`（0→24，clamp 1..336）；`backup_web.rs` 加 `auto_backup_due/run_auto_backup/record_auto_failure/auto_backup_summary/local_backup_key`（密钥 `backup_key.bin`，状态 `auto_backup_state.json`）；JNI `NativePaths_runAutoBackup`；Kotlin 启动与回前台各触发一次（后台线程） |
| MCP 鉴权 | `mcp::start(port, token)` token < 8 字符 → `MissingToken`；`GET /health` 与 `GET /` 白名单，其余要 `Authorization: Bearer`（401 + `WWW-Authenticate`）；`mcp_token.txt` + 设置页查看/重生成；`memory_save` 明确 `isError:true`，不再假成功 |
| 测试基础设施 | 服务是进程级单例，测试并行会互抢端口 → `TEST_LOCK` 串行 + `start_for_test()`；`BOUND_PORT` 记录实际端口，修掉 `start(0)` 时 `stop()` 连错端口唤不醒的问题 |

验收：`cargo test -p pronto-core` **91 passed / 0 failed**；host 与 `aarch64-linux-android` 均 0 error（22 warnings，均既有）；release `.so` **7,798,840 字节**（md5 `ac26a168…`，**37 个 `Java_*` 符号**，4 个 LOAD 段 `Align 0x4000`）；`:app-rs:assembleDebug` 成功，APK **11,865,317 字节**（md5 `406df700…`），包内 `.so` md5 与 jniLibs 一致。

已知边界：Kotlin 主包 `AgentPrefs.kt` 的 PIN 仍是明文（legacy 包 P5 退场前单独处理）；自动备份密钥只在本机、不含「仅充电/范围/含图片」；MCP 只绑 `127.0.0.1` 且无 SSE，Token 泄露只影响只读接口，但写工具（I12）落地前必须先补作用域；无真机，到期判断与 401 未在设备实测。

## 41. UI 对齐第一批：主页 / 详情 / 编辑 / 设置中心（2026-11-29）

用户指令「把 UI 和排版都做成和原来的一模一样」（Compose v3.22.31 为基准）。规格来自两个只读子代理对 Compose 源码的逐文件审计（间距/字阶/圆角/行高/商品级数值），落地方式是把规格写进 `theme.rs` 的类 + 各页 rsx 结构，不改数据层。

| 落点 | 内容 |
| --- | --- |
| `pronto-ui/src/theme.rs` | 新增 `Radius`（含 `superellipse(dp)`）、`Palette.action`；BASE_CSS 按 Kotlin 分节重写：`.topbar(.plain/.center)`、`.round-btn`、`.chip`、`.card(.cover)`、`.tabbar/.nav-*`、`.empty-state`、`.detail-*`、`.carousel`、`.editor-*`、`.set-*` |
| `pronto-ui/src/icons.rs` | 新增 `icon(name)` → 24×24 / 1.8 描边 / 圆角端点的 SVG（26 个几何近似，非 `SgIcons.kt` 路径级搬运） |
| `pronto-ui/src/home.rs` | 顶栏三圆钮、等高 chip、卡片层级（分类点/实时胶囊/时间/提醒/缩略图 +N）、悬浮底栏、空态 |
| `pronto-ui/src/detail.rs` | 纯白纸面、4:5 折叠轮播、Hero、标签、8 项右上菜单、全屏黑查看器 |
| `pronto-ui/src/editor.rs` | 44px 圆钮顶栏、内容卡 + 无边框 textarea、卡底统计、92px 图片条、内嵌选项页 |
| `pronto-ui/src/settings.rs` | 居中标题骨架、分组灰标 + 白卡、64 行高设置行、危险操作行 + 确认弹窗；子页改 `set-card` |
| `pronto-core/src/timefmt.rs` | 新增 `format_month_day`（`M/d`，瀑布流窄卡） |
| `pronto-ui/src/{trash,timeline,groups,reminders,chat}.rs` | 顶栏统一（返回图标 + 标题 + 副标题），回收站加「N 条」 |

验收：`cargo test -p pronto-core` **93 passed**；host + `aarch64-linux-android` 双 target check 0 error（19 / 20 warnings 均既有）；release `.so` **7,876,384 字节**（md5 `d827f6ec4712f973dc4d63408a81cd9c`）；`:app-rs:assembleDebug` 成功，APK **11,885,369 字节**（md5 `f007b2769eadda9d5dc593f2687cc527`），包内 `.so` md5 与 jniLibs 一致。

已知差异（详见 `docs/rust/UI-PARITY.md` §3）：图标为近似而非路径级一致；设置子页表单控件仍是旧类；回收站/时间轴/分组/提醒/聊天只统一了顶栏；动效未做 Compose 弹簧等值；**本机无法运行桌面 WebView/snapshot（0xC0000005、缺 dlltool），因此没有像素级截图比对**。

## 42. UI 对齐第二批：表单控件 / 图标路径导出 / 行内排版（2026-11-29）

顺序按上一轮建议「2 表单控件 → 1 图标导出 → 3 行内排版」执行。

| 落点 | 内容 |
| --- | --- |
| `pronto-ui/src/theme.rs` | `Palette.on_action`；`.text-field`/`.dialog-input` 56 高 + 16 圆角 + 凹陷内阴影 + 聚焦 action 描边；`.switch` 52×32 + 24 滑块；`.seg` 凹陷胶囊 + 选中白面（min 38）；`.btn` min 48 + 胶囊 + 左右 24（primary = action/onAction，secondary 透明 + hairline，danger 实色）；新增时间轴 `.tl-*`/`.year-*`/`.otd-*`、回收站 `.trash-*`、分组 `.group-*`、提醒 `.reminder-*`、聊天 `.msg-*`/`.chat-imgs`/`.chat-img`/`chat-input-bar` 重写 |
| `tools/icon-sync/gen.py`（新） | 解析 `SgIcons.kt` 的 `lineIcon/filledIcon` DSL，把 `moveTo/lineTo/quadTo/curveTo/circle/roundRect/close` 转成 SVG path，输出 `pronto-ui/src/icons_data.rs`（43 条，保留 3 位有效数字） |
| `pronto-ui/src/icons.rs`（重写） | `canonical()` 短名映射 + `lookup()`；`icon(name)` 按「是否填充」切 `fill/stroke`；未收录返回空 path |
| `pronto-ui/src/timeline.rs`（重写） | 小节标题竖条、年度回顾卡（记忆数/图片数/记录天数/前二分类/最活跃月）、那年今日横滑卡、日期轨行卡、空态 |
| `pronto-ui/src/trash.rs`（重写） | 副标题 + 条数、隐私隐藏卡、时钟/天数（≤3 天 danger）、删除于时间、恢复/彻底删除胶囊、空态、确认弹窗文案 |
| `pronto-ui/src/groups.rs` | 行卡改 40dp 图标 + 名称/条数 + 36dp 编辑钮 + 箭头；删除入口移入编辑弹窗 danger 行；卡片上旧文字按钮移除 |
| `pronto-ui/src/reminders.rs` | 行卡改分类点 + 时间（过期 danger）+ 正文 clamp 4 + 「打开 / 标记完成」胶囊 |
| `pronto-ui/src/chat.rs` | 用户气泡圆角 15/最大 300/实色 + 真图（112dp）；助手动作行加 copy/refresh 图标；输入条凹陷壳 + 相机 36 + 发送 46 图标按钮 |
| `pronto-core/src/timefmt.rs` | 新增 `local_hour_minute`、`local_weekday`（周一=1） |

验收：`cargo test -p pronto-core` **93 passed / 0 failed**；host + `aarch64-linux-android` 双 target check 0 error（19 / 20 warnings，均既有）；release `.so` **7,940,112 字节**（md5 `2a36448229194357fbb3f92ab33f254c`，`llvm-nm -D` **37 个 `Java_*` 符号**，`llvm-readelf -l` 4 个 LOAD 段 `Align 0x4000`）；`:app-rs:assembleDebug` BUILD SUCCESSFUL，APK **11,903,895 字节**（md5 `8318dbe3fb1a118c23a25453c3fafd1b`），`jar xf` 取出的 `lib/arm64-v8a/libpronto_ui.so` md5 与 jniLibs 一致。

仍未还原（详见 `docs/rust/UI-PARITY.md` §3）：聊天页快捷 chip / 建议卡 / 两个底部弹层仍是旧版；`SgIcons` 的 `fillAlpha`、`trimPath` 等 Compose 专有参数未搬；Compose 弹簧动效未复刻；回收站隐私卡无「验证查看」；**本机无法截图比对**（`pronto-ui-snapshot` 崩 `0xC0000005`，`--no-default-features` 缺 `dlltool.exe`）。

## 43. UI 对齐第三批：聊天页收尾（2026-11-30）

| 落点 | 内容 |
| --- | --- |
| `pronto-ui/src/chat.rs` | 欢迎页建议卡改 `SgFormCard` 语言（图标块 + 文案 + 箭头 + 发丝线 + 「换一换」）；快捷胶囊加图标/箭头（`surfaceVariant` 底、无描边）；检索范围弹层改黑色 35% 遮罩 + 12px 外边距 + 27px 圆角 + 44 圆钮 + `form-card` 正文 + 单选行；历史对话弹层改居中标题头 + `form-card` 行卡 |
| `pronto-ui/src/theme.rs` | 新增 `.form-card/.form-title/.form-block/.form-row/.form-row-icon/.form-div/.form-sep/.form-refresh`、`.scope-row(.on)`（20px 圆环 + 10px 实心点）、`.sheet-scrim`；`.bottom-sheet` 改「左右 12 + 底部 safe+12 + 圆角 27」；`.sheet-head` 头部改 23/30 标题 + 3px 副标题；`.sheet-head .round-btn` 44 圆 `surfaceVariant`；`.sheet-head .save-btn` 44 圆 `on` 底 + `card` 图标；`.quick-chip` 改胶囊无描边；删除已无引用的 `.suggestion-row` 规则 |

验收：`cargo test -p pronto-core` **93 passed / 0 failed（4.11s）**；host check 0 error（19 warnings）与 `aarch64-linux-android` check 0 error（20 warnings，均既有）；release `.so` **7,951,680 字节**（md5 `5926aa8ff66e8d0a84e78cc3c94db561`，**37 个 `Java_*` 符号**，4 个 LOAD 段 `Align 0x4000`）；`:app-rs:assembleDebug` BUILD SUCCESSFUL，APK **11,906,245 字节**（md5 `4daa172ae6717602ded6546d34771d5a`），`jar xf` 取出的 `lib/arm64-v8a/libpronto_ui.so` md5 与 jniLibs 一致。

仍存差异（详见 `docs/rust/UI-PARITY.md` §3）：「历史对话」在 Kotlin 是独立页、Rust 仍是弹层（样式已对齐，信息架构未改）；`SgIcons` 的 `fillAlpha`/`trimPath` 未搬；Compose 弹簧动效未复刻；回收站隐私卡无「验证查看」；本机无法截图（`pronto-ui-snapshot` 仍崩 `0xC0000005`）。

## 44. UI 对齐第四批：历史对话独立页（2026-11-30）

Kotlin 的 `ConversationHistoryScreen.kt` 是独立页（`SgPageHeader` + 会话列表 + 会话详情），此前 Rust 侧是底部弹层。本轮改成真实路由页并补齐对话详情。

| 环节 | 落点 |
| --- | --- |
| 新页面 | `rust/crates/pronto-ui/src/history.rs`：`ChatHistoryPage(store, on_back, on_continue)`，内部 `detail` / `confirm_del` / `rev` 三个信号；`SessionCard` / `HistoryBubble` / 空态 / 删除确认 |
| 路由 | `lib.rs` 新增 `Route::ChatHistory` 与 `resume_chat` 信号；`ChatPage` 增加 `on_open_history` 与 `initial_session`（继续对话时带入历史消息） |
| 聊天页 | 顶栏「历史对话」不再开弹层，改跳路由；删除 `ChatOverlay::History` 与 `HistorySheet` |
| 样式 | `theme.rs` 新增 `.hist-body/.hist-list/.hist-card*/.hist-bubble*/.hist-text/.hist-imgs/.hist-meta/.hist-foot/.btn.block`；`.guard-scrim`（35% 遮罩）替换各页确认弹窗原来的透明遮罩；`.topbar h1.sm` 19/27 |

验收：

| 项 | 结果 |
| --- | --- |
| `cargo test -p pronto-core` | 93 passed / 0 failed（4.13s） |
| `cargo check -p pronto-ui`（host） | 0 error / 19 warnings |
| `cargo check -p pronto-ui --target aarch64-linux-android` | 0 error / 20 warnings |
| release `.so` | 7,970,024 字节，md5 `4836ddda4b716b711bf5c03d7dae51a0`，37 个 `Java_*` 符号，4 段 LOAD `0x4000` |
| APK | 11,914,074 字节，md5 `dbb7dcff0ebcfed0eaaa237c8dd1b525`，包内 `.so` 同一 md5 |

已知差异：无真机/无截图链路（`pronto-ui-snapshot` 崩 0xC0000005、缺 `dlltool.exe`），布局按 Kotlin 数值落地未做像素比对；「历史对话 →「继续此对话」的过渡没有 Compose 弹簧。

## 45. UI 对齐第五批：真机逐屏比对与记忆页背景（2026-11-30）

用户指令：把 UI 做到和原来「一模一样」（m01813），并选择「插真机、装 APK、逐页截图对比着改」（m02644）。

| 落点 | 说明 |
| --- | --- |
| `rust/crates/pronto-ui/assets/backgrounds/bg_{cloudsea,ocean,dune}_v3.jpg` | 从 `app/src/main/assets/backgrounds/` 拷贝，与 Kotlin 同源 |
| `rust/crates/pronto-ui/src/scene.rs` | 场景/纯色背景 id、`include_bytes!` 内嵌、base64 data URL 缓存、`css_for`、个性化选择器组件 |
| `rust/crates/pronto-ui/src/prefs.rs` | 新增 `background_id`（`gradient`/`solid:*`/`scene:*`/`file:*`）；`background_css()` 只生成 `.app.memory-bg{…}`；`Default` 改为瀑布流 |
| `rust/crates/pronto-ui/src/{home,groups,reminders}.rs` | 根节点加 `memory-bg` 类（Kotlin `MemoryChrome.drawMemoryBackground` 的作用范围） |
| `rust/crates/pronto-ui/src/theme.rs` | `--sg-glass-fill` / `--sg-glass-line` 令牌；chip / 底栏 / 圆钮统一玻璃面；顶栏 `::before` 去白雾 |

真机验证（设备 4d9b219d）：`adb install -r` → `am start -n com.diary.app.rs/dev.dioxus.main.MainActivity`（冷启动 763–949ms）→ `adb exec-out screencap -p`；对照片存于 `.workbuddy/parity/`（`kt_home.png` / `home_c.png` / `detail_a.png` / `settings_b.png`）。主页已对齐：瀑布流双列卡片、玻璃 chip（选中白面）、三枚玻璃圆钮（布局图标随模式翻转）、悬浮玻璃底栏五格、场景背景；设置页恢复主题底色后分组标题对比度正常。

| 项 | 结果 |
| --- | --- |
| `cargo test -p pronto-core` | 93 passed / 0 failed |
| release `.so` | 9,011,552 字节，md5 `07ee8eb2d4dd5b9fc247b17554c132b8`，37 个 `Java_*` 符号，4 段 LOAD `0x4000` |
| APK | 12,946,144 字节，md5 `ea1899e9a99a4537d558530e6e6a3096` |

已知差异：卡片缩略图缺数据源（跨应用私有目录）、设备上旧版用 `_v2` Canvas 背景而本仓库用 `_v3` 实拍图、图标 `trimPath` 未搬、Compose 弹簧未复刻、回收站无「验证查看」。

## 46. UI 对齐第六批：卡片缩略图通道（2026-11-30）

| 方向 | 落点 |
|---|---|
| 主包导出 | `MemoriesExportProvider` 的 `/thumbs`：JSON 路径数组 + 最长边（64..512），只放行应用私有目录，JPEG q78 base64，单次 ≤64 张 |
| Rust 壳拉取 | `MainActivity.injectThumbs()` 从 `remote_payload.json` 收集 `thumbnailPath` + 每条前 3 张图片，8 条一批 query，写 `files/thumbs.json` |
| Core 取用 | `pronto_core::image::remote_thumb()` 懒加载映射；`data_url_cached` 先查映射再读盘，跨包图片不再失败 |
| 版式修正 | 瀑布流卡片只渲染封面一张，其余用 `+N` 角标（此前误渲染 3 张竖排） |

验收：`cargo test -p pronto-core` **94 passed**；release `.so` **9,016,416 字节**（md5 `531138be59d34eb61349b4850316c8f3`，37 个 `Java_*` 符号，4 段 LOAD `0x4000`）；APK **12,948,212 字节**（md5 `efeb9d48785d612d606e762a60995d7d`）；`app-rs:assembleDebug` 与主包 `:app:compileDebugKotlin` 均 BUILD SUCCESSFUL；真机 4d9b219d 用合成 `thumbs.json` 验证 Rust 侧渲染链路（`.workbuddy/parity/home_thumbs2.png`）。

已知边界：设备上的 3.22.31 没有 `/thumbs`，本机不能重装主包（debug 签名与 release 不一致、卸载会清库），因此端点只在编译层验证；图片仍是 base64 传输（单张 ≤256px JPEG，48 张约 0.1–2 MB）。

## 47. 深链在应用运行中不跳转的修复（2026-11-30）

真机现象：应用已在前台时 `am start -a android.intent.action.VIEW -d shiguang://settings` 无反应，logcat 里 `loadDeepLink ... ok=false`。

根因：`deeplink::deliver` 把目标写进 `thread_local` 的 `Signal` 槽位。JNI 调用来自 Kotlin 线程，而槽位只在 Dioxus 渲染线程被 `attach` 填过——`thread_local` 按线程隔离，于是永远命中不到，且信号本身也不能跨线程写（Dioxus 信号绑定当前运行时）。

改法：

| 环节 | 落点 |
|---|---|
| 投递 | `deeplink.rs` 改成进程级 `static INBOX: Mutex<Option<DeepTarget>>` + `static GEN: AtomicU64`；`deliver` 只入箱并自增代数，返回 true |
| 消费 | `lib.rs::App` 首帧先 `take_target()` 消费冷启动那条；运行中由 `use_future` 每 300ms 比对代数，变了就 `take_target()` 并 `route.set(route_of(t))` |
| 依赖 | `pronto-ui/Cargo.toml` 给 tokio 增加 `time` 特性（仍是已有依赖，无新增 crate） |
| 兜底 | `Route::Detail(id)` 找不到记忆时仍回落主页（原有行为，未变） |

验证（真机 4d9b219d）：运行中依次投递 `chat / trash / timeline / reminders / groups / memory/1 / new / home`，8 条全部 `ok=true`，截图 `shiguang://settings` 稳定停在设置页（`.workbuddy/parity/deeplink_settings2.png`）；冷启动投递同样生效（首帧消费）。

验收：`cargo test -p pronto-core` **94 passed**；release `.so` **9,032,888 字节**（md5 `ad8c60cc8eb654eae473516f6a03e03a`）；APK **12,956,036 字节**（md5 `46c0d4cdef9fd714ebfde64db0151a89`），`:app-rs:assembleDebug` BUILD SUCCESSFUL。

已知边界：轮询间隔 300ms，运行中的深链最多有 0.3s 延迟；若将来换成 wry 的 JS 事件通道可去掉轮询。

## 48. 主包重装链路与 Provider 停用诊断（2026-11-30）

**为什么重装不用卸载**：`app` 与 `app-rs` 用的是同一个 debug 签名（`dumpsys package` 都是 `signatures:[d1863049]`，
keystore 指纹 `E1:0A:A5…:40:4A`），所以 `adb install -r` 直接覆盖，`run-as com.diary.app` 仍可用、Room 库与 `files/` 图片不受影响
（实测重装后 `shiguang.db` 仍 94,208 字节、116 张图片 224 MB 未动）。重装前用
`adb exec-out run-as com.diary.app tar -c databases files > .workbuddy/backup/kt-data.tar` 做了 224 MB 全量备份兜底。

**冷启动首次拉取失败的根因**：主包处于 **stopped 状态**（被 force-stop 过，或装完从未打开）时，
跨应用 ContentProvider 查询会**直接返回 null 且不拉起对方进程**——不是权限、不是签名、不是包可见性问题：

| 观测 | 结果 |
|---|---|
| `packageManager.resolveContentProvider("com.diary.app.memories", 0)` | 非空（可见） |
| `contentResolver.query(...)` × 8（间隔 400ms） | 全部 `null`，无异常 |
| `pidof com.diary.app` | 空（进程根本没起） |
| 手动 `am start` 主包一次后再冷启动 Rust 版 | `delta merged=10 providerCount=10 match=true`、`thumbs imported n=16 bytes=352812` |

**对策（产品层，而非 hack）**：主页读 `files/inject_status.txt`，若含 `query=null` 则渲染提示条
「正式版「拾光」当前处于停用状态，数据没有同步过来。请先打开一次「拾光」主程序，再回到这里。」
文案落在 `rust/crates/pronto-ui/src/home.rs::sync_warning()`（进程内 `OnceLock` 缓存，避免每帧读盘），
样式 `.sync-warn` 在 `theme.rs`。真机两张证据：`.workbuddy/parity/warn_stopped.png`（有提示条）、
`.workbuddy/parity/warn_ok.png`（无提示条 + 缩略图正常）。

**验收**：`cargo test -p pronto-core` 94 passed；host + aarch64 check 0 error（19/20 warnings）；
release `.so` **9,033,848 字节**（md5 `668653a89088ab333a9d3665879cb55b`，37 个 `Java_*` 符号、4 段 `0x4000`）；
APK **12,956,904 字节**（md5 `66bc042678761f6bafa1370128e938ee`），包内 `.so` md5 与 jniLibs 一致。

**遗留**：`queryWithRetry` 的 `resolved=`/`attempt=` 诊断日志目前留在代码里（只打 logcat，不影响界面），
发版前可以降到 verbose；提示条目前是静态文案，没有「一键打开主程序」按钮（跨包 launch 需要 `queries` 里已有主包声明，可加）。

## 49. P3/P4 剩余项推进（2026-11-30）

本轮按「正确性与安全 → 用户可见功能 → Android 平台壳」顺序继续补齐，尚未把 P3/P4 标记为最终验收完成。

### 已落地

- **P3 设置/个性化**：分组上移/下移与持久化；底栏页签显隐、排序、实时预览与启动页；快捷功能开关；主题三态/单列默认；顶栏/背景模糊、分割线、玻璃/磨砂/纯色材质、减少动态效果；自定义启动图标入口。
- **P3 隐私**：诱饵 PIN（加盐哈希、空隐私视图）、回收站内联 PIN 解锁、切后台自动锁定；应用锁 PIN 改为 PBKDF2 加盐哈希并迁移旧明文；AndroidX 生物识别与 PIN 兜底。
- **P3 AI/MCP**：AI 总开关、失败重试、节省模式、Agent 模式提示词；MCP 端口/局域网/开关、复制接入信息、自测、重启、恢复默认；`memory_save` 经写命令桥入队，队列拒绝返回错误；MCP 可见集排除私有/归档/回收站。
- **P3 备份**：SGB1 改为 Kotlin 兼容的无 AAD AES-GCM（保留旧 Rust AAD 文件解密）；导出信封对齐 `shiguang-backup` v2；恢复改为 `group.create`/`memory.create` 命令队列，不再用本地快照冒充 Room 恢复；WebDAV 上传/下载/恢复移出 UI 线程。
- **P3 信息页**：更新设置、完整 42 版更新日志、用户协议、隐私政策、可搜索帮助 FAQ。
- **P3 其他**：时间轴长按删除、年度回顾图片统计按 Kotlin 口径计算。
- **P4 提醒**：纯 Rust 规则库（提前量/重复/生日/自定义 N 天/月度与闰年向量）；保存/清除立即请求 Alarm 重排；取消对账、触发前重校验、通知完成动作、深链打开详情；Boot/时间/时区变化重排；通知与精确闹钟权限提示。并存期 AlarmManager 唯一所有者为 app-rs，主包消费 Rust 写命令时只取消旧 Alarm，避免双通知。
- **P4 MCP**：Streamable HTTP JSON/SSE、GET SSE keepalive、DELETE 会话、通知 202、协议版本（含 2025-11-25）、Origin/Content-Type/大小校验、Bearer token、多客户端 worker、自测与前台服务壳。
- **P4 平台壳**：启动图标 activity-alias、2×2 桌面小组件、深链严格 scheme/正 id/队列/磁盘兜底/隐私路由守卫、WorkManager 自动备份周期调度、MCP 前台服务壳。
- **P3 文档桥**：SAF `CreateDocument/OpenDocument` 导入导出、纯文本分享、加密导入先校验再恢复。
- **P3 通知记忆**：NotificationListener 配置页、应用/关键词过滤、本地去重，经同进程 JNI 交 Rust 命令桥入队。
- **P4 隐私安全**：隐私生物识别成功回调解锁 Rust 会话并刷新隐私空间；`FLAG_SECURE` 截屏/最近任务保护；应用锁与隐私窗口原因分离管理。

### 验证（2026-11-30）

- `cargo test -p pronto-core`：**138 passed / 0 failed**（含 20 次固定端口 MCP 停止/重启回归）。
- `cargo check -p pronto-ui`：0 error；`cargo test -p pronto-ui --no-run`：通过。
- `:app:compileDebugKotlin :app-rs:compileDebugKotlin`：通过。
- Android arm64 `libpronto_ui.so`：**9,497,480 B**，4 个 LOAD 段均为 `0x4000`；17 个新增/既有 JNI 符号可见。
- `:app-rs:assembleDebug`：通过；APK **13,134,813 B**，包内 `.so` MD5 与 jniLibs 一致（`f85ccdbca90be76ea00602a0cd6859a7`），debug 签名验证通过。

### 尚未完成 / 需要后续验收（已在 §50 收尾代码层，余真机长时验收）

- 自动备份「仅充电 / 范围 / 含图片」策略；备份内嵌图片与 snaps 的命令桥恢复（✅ 已在 §50 完成）。
- Provider 查询移出主线程、主包命令消费可靠触发、前台 MCP 进程被杀后的自动恢复（✅ 已在 §50 完成）。
- 真机 72 小时提醒、WebDAV 真服务、SAF/小组件/生物识别/通知权限矩阵验收（MCP 官方 SDK 探针已纳入 `cargo test` 自动化回归）。
- 真机长时验收全部打勾并进 P5 切换演练前，Kotlin 主包仍是唯一可发版应用。

## 50. P3/P4 代码层收尾闭环（2026-12-01）

将 §49 遗留的 P3/P4 代码缺口全部收口：

| 维度 | 落点 | 说明 |
| --- | --- | --- |
| 自动备份完整策略（B9） | `webdav.rs`、`charging.rs`、`backup_web.rs`、`store.rs::export_json_opts`、`settings.rs`、`NativePaths.isCharging()` | 支持「仅充电 / 备份范围（全部·除隐私·仅隐私）/ 包含图片（单张 ≤3MB、合计 ≤30MB）」；跨包记忆图片不可直读时自动回退从 `remote_thumb` data URL 提取字节 |
| 备份恢复完整命令桥 | `webdav::base64_decode`、`commands.rs`（新增 `snap.create` / `session.upsert` / `session.delete`）、`store.rs`、`CommandBridgeProvider.openFile`、`RustCommandClient.kt` | 恢复备份时解码 `imageData` 落盘 `filesDir/backup_images/` 并回填 `memory.images`/`thumbnail_path`；`snaps` 与 `sessions`/`messages` 均生成真实写命令入队；主包消费端支持多批次循环排空，并经 `CommandBridgeProvider.openFile` 跨包拉取 `app-rs` 侧新图片落入主包私有目录 |
| 通知记忆独立空间与授权跳转 | `notification_memory.rs`、`store.rs::list_notification_space`、`NativePaths.kt` | 开启 `separate_space` 时主页默认过滤 `space:notification` 标签记忆；通知记忆设置页实时展示系统「通知使用权」授权状态、提供一键跳转系统设置页按钮与独立空间列表 |
| 主包写命令可靠触发 | `MemoriesExportProvider.kt`（`call("pullCommands")` + `/export`、`/count` 前置消费）、`MainActivity.kt`（主包 `onResume` + `app-rs` 入队/切后台/回前台主动唤醒） | 不再依赖用户手动冷启动主包界面；`app-rs` 入队写命令或切后台时通过反向 JNI `NativePaths.pokeMainAppCommandConsumer()` 主动唤醒主包 Provider 消费并 ack |
| 前台 MCP 进程被杀自动恢复 | `settings.rs::ensure_mcp_running_from_prefs`、JNI `NativePaths_ensureMcpRunning`、`McpServerService.kt` | `McpServerService.onStartCommand`（含进程被系统回收后的 `START_STICKY` 重建）在 `NativePaths.ensure` 后立即调 `ensureMcpRunning()`，恢复可见集快照、写命令桥与 TCP 监听；启动失败则自动停止前台壳，杜绝「有通知无监听」 |
| 异步注入时序修正 | JNI `MainActivity_notifyRemoteInjectFinished`、`app-rs/.../MainActivity.kt` | `startRemoteInjectAsync()` 单飞防重入：先唤醒主包消费待处理命令，再依次完成记忆同步、`inject_status.txt` 落盘、`injectThumbs()`、`injectLlmConfig()`，最后统一调 `notifyRemoteInjectFinished()` 重载缩略图并推进 `store::generation` |
| 官方 MCP SDK 自动化探针 | `mcp.rs::tests::official_mcp_sdk_probe_passes` | 在 `cargo test -p pronto-core` 中直接调用 `node tools/mcp-probe/probe.mjs`（`@modelcontextprotocol/sdk` Streamable HTTP 客户端）完成 `initialize → tools/list → tools/call` 端到端握手验证 |

### 验证（2026-12-01）

- `cargo test -p pronto-core`：**142 passed / 0 failed**（含 `base64_decode`、`snap.create`/`session.upsert`/`session.delete` 协议 roundtrip、官方 `@modelcontextprotocol/sdk` `probe.mjs` 端到端握手）。
- `cargo check -p pronto-ui`（host 与 `aarch64-linux-android`）：0 error；`cargo test -p pronto-ui --no-run`：编译通过（含完整备份恢复 `imageData` + `snaps` + `sessions` 单测）。
- `:app:compileDebugKotlin :app-rs:compileDebugKotlin`：BUILD SUCCESSFUL。
- Android arm64 `libpronto_ui.so`：**9,569,800 B**（MD5 `d812e1b67d8a7c6dd2a24d9581052da3`），46 个导出 `Java_*` 符号（新增 `NativePaths_ensureMcpRunning`、`MainActivity_notifyRemoteInjectFinished`），4 个 LOAD 段均为 `0x4000`（16KB 页对齐）。
- `:app-rs:assembleDebug`：BUILD SUCCESSFUL；APK **16,000,208 B**（MD5 `331001680d31fd623a5d0376077a3f82`），包内 `lib/arm64-v8a/libpronto_ui.so` 与 `jniLibs` MD5 一致。

## 51. Kotlin 主包 PIN 明文收口：PBKDF2 加盐哈希（2026-12-02）

§50 与 `P3-verification.md` 里「Kotlin 主包 PIN 仍明文」是唯一与真机无关的遗留项，本轮把它闭环，口径与 Rust 侧 `pronto-core/src/pin.rs` 对齐。

| 维度 | 落点 | 说明 |
| --- | --- | --- |
| 哈希原语 | 新增 `app/src/main/java/com/mt/pronto/data/security/PinHasher.kt` | PBKDF2-HMAC-SHA256、120,000 轮、16 字节随机盐、32 字节哈希、hex 小写、常数时间比较；与 Rust 侧同参数，同一 PIN 的存储格式跨版本一致 |
| 槽位与迁移 | 新增 `app/src/main/java/com/mt/pronto/data/security/PinSlots.kt` | 抽象 `PinStore`（生产实现走 SharedPreferences，单测走内存 Map）；每个槽位存 `«slot»_salt` + `«slot»_hash`；**按槽位懒迁移**：首次访问才把旧明文哈希化并删明文，避免启动时连做 3 次 PBKDF2 卡主线程；隐私密码仍保持「独立密码优先、未设置回落应用锁 PIN」 |
| 调用面改写 | `AgentPrefs.kt`、`AppLock.kt`、`MemoryViewModel.kt`、`MemoryHomeScreen.kt`、`PrivacyMemoryScreen.kt`、`PrivacySettingsScreen.kt`、`MainActivity.kt` | 全部改为 `has*`/`verify*` 语义，删除 `appLockPin()`/`privacyPin()`/`decoyPin()` 这三个明文读接口与 `observePin()`；`observeHasPin()` 只暴露布尔，UI 不再持有明文 |
| 死明文副本清理 | `Flags.kt::clearLegacyPins()`、`SettingsMigrator.kt` | MMKV 里 `appLockPin`/`privacyPin`/`decoyPin` 三个属性只在迁移时写、从未被读，直接删除；迁移器每次启动幂等清理这三个键 |
| 单元测试 | 新增 `app/src/test/java/com/mt/pronto/data/security/PinHasherTest.kt` | 10 个用例：哈希形态、校验对错、同 PIN 异盐异哈希、非法盐、PIN 形态 4–12 位、槽位 roundtrip、旧明文迁移并删除、迁移幂等盐不变、主备回落优先级、clear 三键 |

### 验证（2026-12-02）

- `:app:compileDebugKotlin`：BUILD SUCCESSFUL in 50s。
- `:app:testDebugUnitTest --tests "com.mt.pronto.data.security.PinHasherTest"`：**10 passed / 0 failed**（0.493s）。
- `:app:testDebugUnitTest`（全量）：BUILD SUCCESSFUL in 26s。
- 版本：Kotlin 主包 **3.22.32 / versionCode 129**（原 3.22.31 / 128，`app-rs` 130 仍在其上）；两处更新日志（`SettingsPages.kt::ChangelogScreen`、`AboutScreen.kt::changelog`）已同步。

## 52. P5 动效层：iOS 弹簧 → CSS `linear()`（2026-12-02）

P5 的第一块（动效打磨）：把 Kotlin `MotionSpec` 的弹簧参数搬进 WebView，覆盖页面进场、弹层、按压三类高频转场。去 Kotlin UI 与发 v4.0 仍是 P5 剩余项。

| 维度 | 落点 | 说明 |
| --- | --- | --- |
| 参数同源 | 新增 `rust/crates/pronto-motion/src/lib.rs` | ζ = 0.8、stiffness = 200（= Kotlin `IOS_DAMPING_RATIO` / `IOS_STIFFNESS`，ω₀ = √200 ≈ 14.14 rad/s）；按阻尼振荡解析解 `x(t) = 1 - e^(-ζω₀t)(cos ω_d t + ζω₀/ω_d · sin ω_d t)` 采样 32 段喂给 CSS `linear()`：过冲峰值 ≈ 1.0152、落地（\|x−1\| < 0.5%）≈ 0.51s（真机实测 `--sg-spring-ms` = 512ms）全是物理量算出来的，不是手调 cubic-bezier |
| 为什么不用 bezier | 同上 | cubic-bezier 值域是 [0,1] 的单调曲线，表达不了 1.5% 过冲；`linear()` 支持分段任意值域 |
| 透明度分工 | `FADE_IN_MS = 260` / `FADE_OUT_MS = 200` | 与 Kotlin「透明度走 tween、不跟弹簧抖」一致；弹簧只驱动位移/缩放 |
| 独立 crate | `crates/pronto-motion`（workspace member） | `pronto-ui` 的 test harness 在 Windows 启动即 `0xC0000005`（dioxus/wry 链接产物，与本次改动无关），纯数学拆出去才能被 `cargo test` 真正跑到；`pronto-ui/src/motion.rs` 只剩 `pub use pronto_motion::*;` |
| 接入 | `pronto-ui/src/lib.rs::global_css()` 末尾 `css.push_str(&motion::css())` | 放在 theme/prefs 之后，覆盖 base 里的 `.delete-bar` 动画与各控件过渡；`global_css_once()` 的 rev 缓存逻辑不变 |
| 覆盖范围 | 页面：`.app/.paper/.editor-page/.options-page` 淡入 + `.topbar/main/.editor-scroll/.editor-bar/.options-list` 弹簧上浮；弹层：遮罩淡入、`.confirm-dialog`（保留 `translate(-50%,-50%)`）、`.bottom-sheet`、`.delete-bar` 弹簧；控件：`.round-btn/.card/.btn/...` 按压回程 90ms |
| fixed 祖先约束 | 只动 `.topbar`/`main` 等子级 | 底栏 `.tabbar` 是 `position: fixed`，给 `.app` 加 transform 会换掉它的包含块 |
| 无障碍 | `@media (prefers-reduced-motion: reduce)` | 全部动画与过渡关闭 |

### 验证（2026-12-02）

- `cargo test -p pronto-motion`：**4 passed / 0 failed**（过冲峰值 1.010–1.020；落地 0.30–0.70s 且此后不越容差；`linear()` 首尾/百分比递增/末值精确 1；CSS token、keyframe、reduced-motion 齐备、无未转义花括号）。
- `.workbuddy/build-android.sh`（`PKG=pronto-ui`）：0 error，27 warnings 与基线一致。
- Android arm64 `libpronto_ui.so`：**9,583,360 B**（md5 `0599130a7838d331d8c44341307c7c2d`，内嵌 `4.0.0-rc3`、无 `rc2` 残留）。
- `:app-rs:assembleDebug`：BUILD SUCCESSFUL；APK **11,467,885 B**（md5 `e86b45ee5410cf9bf67070d3f7c6e7d6`），aapt2 实测 `versionCode='131' versionName='4.0.0-rc3'`；包内 `.so` md5 与 `jniLibs` 一致。`.workbuddy/pack-dist.sh` 已刷新 `dist/`。
- 打包坑：只替换 `jniLibs` 里的 `.so` 后直接增量 `:app-rs:assembleDebug`，Gradle 会把旧 `.so` 的压缩字节留在 APK 内（实测产物体积 16,050,466 B，多出约 4.58 MB 死数据），**必须先 `:app-rs:clean` 再 assemble**；clean 后 APK 恢复正常体积。
- 版本：app-rs **4.0.0-rc3 / versionCode 131**（与 Kotlin 3.22.32 / 129 衔接），`info_pages.rs::CURRENT_VERSION` 与 `settings.rs` 三处显示同步。
- 未验证：无真机（`adb devices` 为空），WebView 里弹簧动画的实际观感/帧率没测；本机 snapshot/preview 仍 `0xC0000005`，因此本轮视觉验证只能靠代码与单测，需真机补一次「页面切场 + 底部弹层 + 删除条」逐项对照。
- 顺带修正 `UI-PARITY.md` §3：第 3 条「动效未复刻」改为已落地；第 4 条「回收站隐私卡缺验证查看」为过时信息（`trash.rs:100-146` 早已有 `guard-scrim` 解锁弹层）。

## 53. P5 动效收口：删除收起 + 弹出菜单进场（2026-12-02）

§52 的动效层补了页面/弹层/按压三类高频转场，剩下的是「逐帧驱动」的两个具体形态。本轮把 Kotlin `DeleteCollapse` 与 `SgOverflowMenu` 的入场搬进 WebView。

| 维度 | 落点 | 说明 |
| --- | --- | --- |
| 删除收起参数 | `rust/crates/pronto-motion/src/lib.rs::DELETE_COLLAPSE_MS` | 与 Kotlin `DeleteCollapseSpec.DURATION_MS = 240` 同源；CSS 里的 `240ms` 由该常量 format 生成，不再手写两处 |
| 删除收起形态 | `pronto-motion::css()` 的 `.card.collapsing` + `@keyframes sg-card-collapse` | `transform-origin: 0 100%`（锚点左下，Kotlin `TransformOrigin(0f, 1f)`）；tween `--sg-ease-accel`（**刻意不用弹簧**：收起是一次性动作，回弹会读成「抖了一下」）；60% 前 `opacity` 保持 1，60%→100% 才淡出；终态 `scaleX(.04) scaleY(.68)` + `translateY(18%)`，与录屏量出的 0.68 倍高/左缘不动一致 |
| 删除时序 | `rust/crates/pronto-ui/src/home.rs` | 新增 `collapsing: Signal<Option<i64>>`；确认删除后先给卡片挂 `collapsing` 类，`tokio::time::sleep(240 + 16ms)` 后才 `store.soft_delete()` 并清状态——收起期间卡片仍在列表里（数据尚未删），列表不会先闪一帧空位；卡片补 `data-id` 便于 CDP 探针定位 |
| 弹出菜单进场 | `pronto-motion::css()` 的 `.detail-menu` | 覆盖 `home.rs` / `detail.rs` / `groups.rs` 三处「更多」菜单：`sg-popup-fade 200ms cubic-bezier(.05,.7,.1,1)`（Kotlin `durationScrim = 200` / `easingDecelerate`）+ `sg-popup-scale var(--sg-spring-ms) var(--sg-spring)`，从 `scale(.90)`、`transform-origin: top right`（Kotlin `TransformOrigin(1f, 0f)`）弹簧放大 |
| 退场未复刻 | — | Kotlin 的 `sgPopupExit`（scaleOut 0.94 + fadeOut）需要节点在关闭后继续存活 ~200ms；当前菜单是条件渲染、关闭即移除，退场直接消失。要补齐得给三处页面各加一个「closing」状态机，留待后续 |
| 无障碍 | `pronto-motion::css()` 的 reduced-motion 块 | 新增 `.detail-menu`、`.card.collapsing` 两个选择器，动画与过渡全关 |

### 验证（2026-12-02）

- `cargo test -p pronto-motion`：**4 passed / 0 failed**（新增断言：`sg-popup-fade`/`sg-popup-scale`/`sg-card-collapse` 与 `.card.collapsing` 选择器必须存在）。
- `cargo check -p pronto-ui`（host）：0 error、27 warnings（与改动前基线一致）。
- `.workbuddy/build-android.sh`（`PKG=pronto-ui`）：0 error，28 warnings（与基线一致）。
- Android arm64 `libpronto_ui.so`：9,585,104 B，md5 `f034604240f5226ad177bc4483e6f825`，字符串只含 `4.0.0-rc4`；`strings` 可见 `sg-card-collapse`、`sg-popup-scale`。
- `:app-rs:clean :app-rs:assembleDebug`：BUILD SUCCESSFUL；APK 11,468,901 B（md5 `acd451861e59df6b12bccb8359623d2d`），aapt2 实测 `versionCode='132' versionName='4.0.0-rc4'`；包内 `lib/arm64-v8a/libpronto_ui.so` md5 与 jniLibs 一致。`.workbuddy/pack-dist.sh` 已刷新 `dist/`。
- 版本：app-rs **4.0.0-rc4 / versionCode 132**（Kotlin 主线 3.22.32 / 129 不动），`info_pages.rs::CURRENT_VERSION` 与 `settings.rs` 三处显示同步。
- 未验证：本轮 `adb devices` 为空（设备未连），删除收起与菜单放大的真机观感、`.card.collapsing` 的关键帧采样都还没在 CDP 里跑；本机 snapshot 仍 `0xC0000005`，故只能靠单测断言 + 构建产物核对，真机接回后需补测两项。

## 54. P5 接管：Rust 包覆盖安装为 `com.diary.app`（2026-12-02）

P5 的前两步（动效、去 Kotlin 调用链）完成后，正式把「谁是 App」换过来：`app-rs` 的 release 变体直接以 `com.diary.app` 发布、同签名覆盖安装，数据库原地接管，不再经过 Kotlin。

| 维度 | 落点 | 说明 |
| --- | --- | --- |
| 接管判据 | `MainActivity.isOwnerMode` = `!BuildConfig.APPLICATION_ID.endsWith(".rs")` | 同一份源码同时产出「开发壳（`.rs`，与接管包并存调试）」和「接管包（`com.diary.app`）」；debug 用 `applicationIdSuffix '.rs'`，行为差异都由这一个判据控制 |
| 读库启动 | `MainActivity.ensureOwnerData()` → JNI `setOwnerData` → `Database::open_read_only` → `commit_full` | 在 `super.onCreate`（WebView 首帧）之前完成：先读 `shiguang.db` 的 memories/groups，把 `chat_history` 从 `sessions`/`messages` 导出并导入，保证首屏就是真数据而不是样例 |
| 写仓库 | `pronto-ui/src/writer.rs::DirectRepository` | `Repository` 的第 3 个实现：`submit` 把 `MemoryCommand` 经 `db_write::from_command` 翻成 `WriteCommand`，单事务直写 Room 库；`pending/peek/take/ack` 归零（没有离线队列）。失败一律 `Rejected`，不改内存 |
| 写语义对齐 | `pronto-core/src/db_write.rs` | 扩到 13 种 `WriteCommand`：memories 增删改恢复、`SetReminder`、group 增改删（删除先 `groupId=0` 清关联）、snap upsert、session upsert（先删旧消息再插）、session delete；全部复用 Kotlin `RustCommandClient.applyOne` 的语义，host 单测钉住 SQL 无 DDL、占位符与参数个数一致 |
| 包名与权限 | `app-rs/src/main/AndroidManifest.xml`、`CommandBridgeProvider` | `${applicationId}.permission.BRIDGE`、`${applicationId}.commands` 参数化；`com.diary.app` 时 authority 自然回到 `com.diary.app.commands`，与 Kotlin 侧共存引用一致 |
| 版本 | `app-rs/build.gradle`：`140` / `4.0.0` | 必须高于设备上 Kotlin 版（实测 122，发布版 129）；Kotlin 回滚包保持 `129 / 3.22.32`，可用 `-PlegacyVersionCode` 抬高 |
| 发布链路 | `gradle packageAll` → `:app-rs:assembleRelease`；`gradle packageLegacy` → Kotlin 回滚包；`.workbuddy/pack-dist.sh` 统一签名与 manifest | `dist/shiguang-release.apk` 变为接管包，`dist/shiguang-legacy.apk` 是回滚包，`dist/shiguang-rs-debug.apk` 保留并存开发壳 |

### 验证（2026-12-02）

- `cargo test -p pronto-core`：146 项全绿（其中 4 个新增 P5 语义测试）。另有既有 `mcp::tests::official_mcp_sdk_probe_passes` 偶发失败（Node probe `fetch failed`，与本轮改动无关，重跑即过）。
- `cargo check -p pronto-ui`：0 error；`.workbuddy/build-android.sh`：0 error。
- host 侧 SQL 语义校验：从 `db_write.rs` 抽出全部 15 条 SQL，在按 Room 实体建的 SQLite 库上逐条执行，语法与列名全部有效。
- `gradle :app-rs:clean packageAll`：BUILD SUCCESSFUL；release APK **10,135,831 B**（md5 `718cf723c04847c56826b9bd84275429`），`applicationId=com.diary.app`、`versionCode=140`、`versionName=4.0.0`，`apksigner` v2/v3 通过；包内 `libpronto_ui.so` = **9,603,064 B**（md5 `b999d987f7937f67303ef2cd02421606`，含 `setOwnerData`、`4.0.0 (140)` 更新日志文案，已无 `rc4` 残留）。
- 真机覆盖安装（设备 `4d9b219d`，Android 17）：已装 Kotlin 3.22.29/122 → `install -r` 接管包成功，`dumpsys package` 只有一份 `com.diary.app`，无签名冲突。
- **未验证（关键）**：上述安装用的是早一版构建（`.so` 尚未包含 `setOwnerData`）；最新包的本机 owner 读库/写库路径、以及写操作冒烟（新建/编辑/删除/恢复/提醒/分组/聊天）、回滚演练，都因设备在复测途中断开（`adb devices` 为空）而未做。**写路径跑通前，P5 只能算「接管安装成功」，不能算「切换完成」。**

## 55. 系统返回键：Rust 路由栈接管「上一级」（2026-12-03）

**现象**：接管包里按返回（按键或手势）直接退回桌面，而不是回上一级。

**根因**：UI 是 `Signal<Route>` 的自定义路由，WebView 从不产生历史记录；`WryActivity.onKeyDown` 只认 `mWebView.canGoBack()`，恒为 false → 落到 Activity 默认行为 → finish。

| 维度 | 落点 | 说明 |
| --- | --- | --- |
| 路由栈 | `pronto-ui/src/nav.rs` | 前进时把上一级压栈（上限 32）；`record` 检测到「新路由 == 栈顶」视为界面返回按钮，弹栈而不压栈——两套返回方式共用同一个栈 |
| 返回请求 | JNI `MainActivity.handleBack()` → `nav::request_back()` | 栈非空 → 弹栈并投递收件箱、返回 true（Activity 不 finish）；根页面返回 false，交给系统退出 |
| 跨线程投递 | 同深链：`INBOX` + `AtomicU64` 代数 | JNI 来自 Kotlin 主线程，不能直接写 Dioxus Signal；UI 每 60 ms 轮询 `nav::take_target()` 后 `route.set` |
| 按键与手势 | `MainActivity.onKeyDown` / `onBackPressed` | 硬件返回键与 Gesture Back 都先问 Rust；清单里 `enableOnBackInvokedCallback="false"` 让 Android 13+ 走高优先级 `onBackPressed` 而不是预测返回 |

### 验证（2026-12-03）

- `cargo check -p pronto-ui`（host）：0 error、27 warnings（基线）。
- `.workbuddy/build-android.sh`：0 error；`libpronto_ui.so` **9,614,144 B**（md5 `83da2e4c606e501aec719506597839f8`），`strings` 可见 `handleBack`。
- `gradle :app-rs:clean packageAll :app-rs:assembleDebug`：BUILD SUCCESSFUL；接管包 **10,139,927 B**（`com.diary.app` / 140 / 4.0.0，v2/v3 签名），开发壳 11,482,301 B（`com.diary.app.rs`）；包内 `.so` 与 jniLibs 逐字节一致。
- 未验证：`adb devices` 为空（设备未连），返回行为需真机复测；`pronto-ui` 的单元测试在本机仍 `0xC0000005`，`nav` 的两个单测只能靠 CI/其他机器跑。


## 56. P5 动效收口第三批：菜单退场（sgPopupExit）

**依据**：Kotlin `app/src/main/java/com/mt/pronto/ui/HyperosMotion.kt:525` `sgPopupExit()` = `fadeOut(200ms, SgMotion.easingAccelerate)` + `scaleOut(targetScale = 0.94f, MotionSpec.cardExitSpring(), origin = TransformOrigin(1f, 0f))`；`MemoryChrome.kt:601-606` 的 `AnimatedVisibility(exit = sgPopupExit(...))`。

**问题**：WebView 版此前用 `if *menu_open.read()` 条件渲染，点空白/选中项时菜单瞬间消失，没有退场。

| 维度 | 落点 | 说明 |
| --- | --- | --- |
| CSS | `rust/crates/pronto-motion/src/lib.rs` | 新增 `.detail-menu.closing`：`sg-popup-fade-out 200ms var(--sg-ease-accel)` + `sg-popup-scale-out var(--sg-spring-ms) var(--sg-spring)`（scale 1 → .94）；`pointer-events: none`；`prefers-reduced-motion` 覆盖 `.detail-menu.closing` |
| 状态机 | `rust/crates/pronto-ui/src/popup.rs`（新文件） | `close(menu_open, menu_exiting)`：已退场中则忽略；置 `.closing` 后 spawn 等 `FADE_OUT_MS + 16ms` 再置 `menu_open=false`。与删除收起的「先播完再改状态」同一套做法 |
| 接入 | `home.rs` / `detail.rs` / `groups.rs` | 各加 `menu_exiting` signal；关闭按钮改为 `close`（打开中再点=关闭）；`class` 按 `menu_exiting` 切 `detail-menu closing`；空白遮罩与 26 个菜单行点击都改走 `crate::popup::close(...)` |
| 语义 | —— | 开关状态仍以 `menu_open` 为准；退场期间节点保留在 DOM，遮罩同步卸载（Kotlin 里 Scrim 也在同一 AnimatedVisibility 内，观感一致） |

### 验证（2026-12-03）

- `cargo test -p pronto-motion`：4 passed（`css_exposes_tokens_and_keyframes` 增断言 `sg-popup-fade-out` / `sg-popup-scale-out`）。
- `cargo run -p pronto-motion --example dump_css`：`sg-popup-fade-out 200ms var(--sg-ease-accel) both, sg-popup-scale-out var(--sg-spring-ms) var(--sg-spring) both` 已生成。
- `cargo check -p pronto-ui`（host）：0 error、27 warnings（基线）。
- `.workbuddy/build-android.sh`：0 error；`libpronto_ui.so` **9,616,376 B**（md5 `5f71fa30d707a84d883f8db0d2dc04c9`）。
- `gradle :app-rs:clean packageAll :app-rs:assembleDebug`：BUILD SUCCESSFUL；接管包 **10,139,927 B**（sha256 `86885ec40e3b4fd52b6e22dc835efec3b4efad896b7e77b2e8737d40c8990a21`，aapt2 `com.diary.app` / 141 / 4.0.0），开发壳 **11,483,401 B**（sha256 `4c554f97f036b6b18aa8acc94a5ac4f27f89057d278cc02739ae54dc25b10a73`，`com.diary.app.rs`）；两个包内 `lib/arm64-v8a/libpronto_ui.so` 均与 jniLibs 逐字节一致。回滚包保持 26,785,500 B 同签名。
- 未验证：`adb devices` 为空，退场观感的真机采样待补。

## 57. 模糊背景 CSS 压掉 fixed 浮层（「界面和排版都是乱的」修复）（2026-12-03）

**现象**：开启「背景模糊」后，记忆主页整页排版错乱——底栏掉进文档流中间、右侧溢出、菜单/删除条定位错乱、页面可横向拖动 24px。

**根因**：`rust/crates/pronto-ui/src/scene.rs:90` 与 `rust/crates/pronto-ui/src/prefs.rs:611` 注入的模糊背景 CSS 里有一条
`.app.memory-bg>*{position:relative;z-index:1;}`（权重 0,2,0）。它把**所有直接子元素**（包括 `position:fixed` 的 `.tabbar`、`.detail-menu`、`.menu-scrim`、`.delete-bar`）强制改成 `position:relative`，于是 `.tabbar{position:fixed;left:16px;right:16px;…}`（权重 0,1,0）被覆盖 → 底栏回文档流、宽度变 100%、右侧溢出 16px；同时 `::before{inset:-14px;transform:scale(1.05)}` 让文档 `scrollWidth` 比 `clientWidth` 多 24px，整页可横向拖动。

**修复**（两处同改）：

| 改动 | 说明 |
| --- | --- |
| `.app.memory-bg{isolation:isolate;overflow-x:clip;…}` | 建立层叠上下文 + 裁掉模糊层溢出；`overflow-x:clip` 不产生滚动容器，`sticky` 顶栏与页面纵向滚动不受影响 |
| `::before{…z-index:-1}` | 模糊层降到内容之下（配合 `isolation`），不再需要逐个抬升子元素 |
| 删除 `.app.memory-bg>*{position:relative;z-index:1;}` | fixed 浮层不再被压成 relative |

**验证（真机，`com.diary.app.rs` 4.0.0/142，设备 4d9b219d）**：

- CDP 实测：`.app.memory-bg` `isolation=isolate`、`overflow-x=clip`；`scrollWidth=355=clientWidth`（修复前 379）；`.tabbar` `position=fixed`、z=30、rect x=16/w=323.6/right=339.6；直子元素恢复（topbar=sticky、sync-warn/filters/list=static）。
- 菜单：`.menu-scrim` fixed 全屏、`.detail-menu` fixed（x=135.6 / right=335.6，20px 右边距）；设置页 `scrollWidth==clientWidth`，17 行/5 组正常；详情页 `.paper` 无溢出；分组页 `.app.memory-bg` 的 isolation/clip 生效。
- 截图：`.workbuddy/parity/fix-home-menu.jpg`、`fix-settings.jpg`、`fix-detail.jpg`。
- 构建：`cargo check -p pronto-ui` 0 error / 27 warnings（基线）；`.so` **9,616,376 B** md5 `cdef9e3ae7c8568d43ef6348f5a6607e`；`gradle :app-rs:clean packageAll :app-rs:assembleDebug` BUILD SUCCESSFUL；`dist/` 刷新为 142（接管包 sha256 `e0f146f2…`、开发壳 `2fa3f854…`）。

**未验证**：关闭模糊的路径（无 `::before`，逻辑未变）；接管包在真机上的同轮复测（未替换设备上的 Kotlin 3.22.32）。

## 58. 设置二级页视觉对齐（2026-12-03）

**背景**：PLAN §57 修好布局后，设置二级页仍沿用早期「卡片里塞 `p.detail-content` + 大按钮」的排版，与 Kotlin 版的行式设置卡差距明显（用户：「把设置的二级页面视觉对齐一下」）。

**做法**：以 `app/src/main/java/com/mt/pronto/ui/memory/SettingsPages.kt` 为基准，逐页重排为「分组标题 + 白色行式卡片 + 右侧对勾/开关/箭头 + 卡外 12sp 说明」。

| 页面 | 落点 | 变化 |
| --- | --- | --- |
| 通知记忆 | `rust/crates/pronto-ui/src/notification_memory.rs` | 副标题移到 scaffold；说明改为卡外 `.set-hint`；关键词改为「标题行 + 输入框」；授权/应用过滤改为 `SetLink` + 输入；首行开关不再误置灰（`enabled` 默认 true） |
| 应用锁 | `rust/crates/pronto-ui/src/settings.rs` | 行式卡：设置 PIN 链接 / 生物识别开关（未开锁时禁用）/ 立即验证；危险区「关闭应用锁」；两段卡外说明 |
| 显示与主题 | `rust/crates/pronto-ui/src/settings.rs` 的 `PersonalizationPage` | 外观、材质由并排按钮改为 `SetChoiceRow`（行 + 对勾）；其余保持开关行 |
| 主题色 | 新增 `ThemeColorPage`（settings.rs:2345） | 强调色网格 + 说明 |
| 自定义图标 | 新增 `AppIconPage`（settings.rs:2390） | 默认/玻璃/单色 行式选择 |
| 自定义底栏 | 新增 `TabOrderPage`（settings.rs:2434） | 底栏预览 + 页签多选 + 上移/下移 + 快捷功能开关 |

配套：`SettingsTarget` 增 `ThemeColor/AppIcon/TabOrder`；新增 `SetChoiceRow` 组件；`theme.rs` 的 `.set-card` 圆角 24px、卡内 `detail-content` 统一为 12sp 说明、`.set-check` 对勾样式；`lib.rs` 增 3 个 dispatch arm。

**验证（真机 4d9b219d，`com.diary.app.rs` 4.0.0/143）**：

- 截图：`.workbuddy/parity/r4-set-root.png`、`r4-set-notif.png`、`r4-set-applock.png`、`r4-set-personalization.png`、`r4-set-color.png`、`r4-set-icon.png`、`r4-set-taborder.png`。
- `cargo check -p pronto-ui`：0 error / 31 warnings；`.so` 9,650,544 B（md5 `c9b32372e09c57058ff972ae29e78222`）。
- `gradle :app-rs:clean packageAll :app-rs:assembleDebug packageLegacy` BUILD SUCCESSFUL；接管包 10,152,215 B，aapt2 `com.diary.app` / 143 / 4.0.0，包内 `.so` 与 jniLibs 一致，签名与已装 Kotlin 版相同。
- 坑：CDP `Page.captureScreenshot` 会把居中标题渲染成压扁字形，真机观感以 `adb exec-out screencap -p` 为准；应用重启后 `adb forward tcp:9222` 需重建。

**未完成**：备份与恢复、数据与存储、关于、更新设置、更新日志、帮助与反馈 6 页仍是旧排版（下一批）；Kotlin 版存在而 Rust 版缺失的「分组排序 / 快捷功能 / 主题色 / 自定义图标 / 自定义底栏」中，后三者已补，前两者未单独成页。

## 59. 设置二级页视觉对齐（第二批：备份/数据/关于/更新/日志/帮助）（2026-12-03）

**背景**：PLAN §58 完成第一批 6 页后，剩下 6 页仍是早期「卡片内 `p.detail-content` + 大按钮堆叠」排版。

| 页面 | 落点 | 变化 |
| --- | --- | --- |
| 备份与恢复 | `rust/crates/pronto-ui/src/settings.rs` 的 `BackupPage` | 自动备份改为开关行（自动备份/仅充电/含图片）+「立即备份」链接行 + 间隔与范围改为卡内 chip 行；加密导出/明文导出/系统文档改为字段行 + 行动行；WebDAV 改为字段行（地址/用户名/密码/目录/备份密码）+ 上传/恢复行动行；状态与错误改为 `.set-hint` |
| 数据与存储 | 同文件 `DataPage` | 当前数据组（数据源/活跃记忆/回收站三行）+ 存储与写权说明卡 |
| 关于 | 同文件 `AboutPage` | 应用信息行式卡 + 更新日志摘要卡 + 指向完整日志的说明 |
| 更新设置 | `rust/crates/pronto-ui/src/info_pages.rs` | 改用公共 `SetGroup`/`SetLink`/`SetSwitch`，删除私有的 `InfoToggleRow` |
| 更新日志 | 同文件 `ChangelogPage` | 版本分组内改为「圆点 + 文本」要点行，`.set-bullet` 新增样式 |
| 帮助与反馈 | 同文件 `HelpPage` | 答案字号统一 13px/20（与 Kotlin Body 对齐） |

**验证**：`cargo check -p pronto-ui` 0 error、31 warnings（与第一批后的基线一致）；`.so` **9,638,776 B** md5 `1584a80e24941995bc96b79c51e08b03`；`gradle :app-rs:clean packageAll :app-rs:assembleDebug` BUILD SUCCESSFUL；`dist/` 刷新为 **144**：接管包 10,152,215 B（aapt2 `com.diary.app` / 144 / 4.0.0，包内 `.so` 与 jniLibs 一致）、开发壳 11,492,805 B、回滚包不变。

**未验证**：真机截图——`adb devices` 为空（设备断开），第二批 6 页未做真机对照；布局改动均为同一套行式卡组件，风险低但需设备接回后补拍。

## 60. 首页底部导航栏缩小 + 隐私记忆入口改为「首页下拉」（2026-12-03）

用户要求：「把首页导航栏缩小一点，然后把隐私记忆入口改成从首页下滑」。改动全部在 Rust UI 层，不涉及 Room schema 与接管链路。

### 落点

| 面 | 文件 | 改动 |
| --- | --- | --- |
| 底部导航尺寸 | `rust/crates/pronto-ui/src/theme.rs` | `.tabbar` 底部偏移 8→6px、padding 5px 6px→3px 5px、圆角 24→22；`.nav-btn` 44→40；`.nav-tile` 34→30（圆角 11→10、图标 20→17）；`.tab` gap 4→2、padding 3px 5px；`.tab .tile` 30→27（圆角 10→9、图标 18→16）；`.tab .lbl` 12/16→11/15 |
| 删除栏同步 | `theme.rs` `.delete-bar` | 底部偏移 8→6px、min-height 60→54、padding 6px 8px 6px 12px、圆角 22 |
| 下拉手势 | `rust/crates/pronto-ui/src/gesture.rs`（新增） | JS（`document::eval`）监听 touch：仅 `window.scrollY<=4` 起手、向下 `>110px` 且横向 `<60px` 时 `dioxus.send("privacy")`；Rust 侧 `INBOX+AtomicU64` 收件箱，`listen()` 常驻 `recv`；脚本以 `await new Promise(()=>{})` 保持挂起（desktop eval 在脚本 resolve 后关闭通道） |
| 手势接线 | `lib.rs` | `pub mod gesture;` + `use_future(crate::gesture::listen);` |
| 首页消费 | `home.rs` | 每 120ms 轮询 `gesture::generation()`，变化且 `take()` 为真时 `on_privacy.call(())`；删除「更多」菜单里的隐私记忆行 |
| 快捷功能 | `prefs.rs` / `settings.rs` | `quick_features::ALL` 由 4 项改为 3 项（new/timeline/search）；快捷功能编辑列表删除 `("privacy","隐私记忆")` |
| 隐私页编译约束 | `settings.rs` | rsx 属性值为 `if` 表达式时必须加括号：`label: (if has_pin { … } else { … })`，否则宏解析歧义 → `expected &str, found String` |

### 验证

- `cargo check -p pronto-ui`：0 error、30 warnings（手势模块本身无告警）。
- `.workbuddy/build-android.sh`（`PKG=pronto-ui JNILIBS_DIR="$PWD/app-rs/src/main/jniLibs"`）：`libpronto_ui.so` **9,651,912 B** md5 `d711ed9fbb104f549b7480775d0a07ec`；`llvm-readelf` 确认含 `Java_dev_dioxus_main_MainActivity_handleBack`、`setOwnerData`。
- `gradle --no-daemon :app-rs:clean packageAll :app-rs:assembleDebug packageLegacy`：BUILD SUCCESSFUL in 1m17s；`pack-dist.sh` EXIT=0。
- `dist/` 刷新为 **145**：接管包 10,152,215 B（aapt2 `com.diary.app` / versionCode 145 / 4.0.0；包内 `lib/arm64-v8a/libpronto_ui.so` md5 与 jniLibs 一致）、开发壳 11,497,249 B、unsigned 10,071,788 B、回滚包不变。

### 未验证

- 真机行为：`adb devices` 为空（设备断开）。下拉触发是否只在页面顶部生效、上滑是否误触、底栏缩小后的点击热区与安全区，均需设备接回后实测。
- 手势脚本依赖 WebView 的 `touchstart/touchmove/touchend`，桌面端（`dx serve`）不做此手势，属预期。

## 61. 设置页四项调整：去通知记忆入口 / 去提醒事项 / 背景网格 / 自定义底栏三段式（2026-12-04）

### 动手前观察

- 设置根页「偏好配置」组挂着 4 个入口：AI 功能、通知记忆、提醒事项、隐私记忆（+ 应用锁 4 项）。通知记忆入口与提醒事项选项被用户点名去掉；`SettingsTarget` 里 `NotificationMemory`/`Reminders` 两个变体随之失效。
- 「显示与主题」里的「记忆页背景」是两行大按钮（渐变 / 从相册选照片）+ 一段灰色说明，和 Kotlin 的 `BackgroundPreviewGrid`（缩略图网格）差距大。
- 「自定义底栏」二级页只有排序行 + 快捷功能列表，缺 Kotlin `TabOrderScreen` 的三段结构（功能开关 / 排序 / 快捷功能）。

### 改了什么

| 位置 | 改动 |
|---|---|
| settings.rs 根页 | 「偏好配置」组只剩 AI 功能 / 隐私记忆 / 应用锁；`SettingsTarget` 删 `NotificationMemory`、`Reminders` 两个变体及 dispatch arm |
| lib.rs | 删 `use notification_memory::NotificationMemoryPage;` 与两个 dispatch arm；`notification_memory` 保留为私有 `mod`（`store.rs` 仍依赖 `load_config`/`SEPARATE_SPACE_TAG`，其中 `SEPARATE_SPACE_TAG` 是恢复旧文件后补回的 `pub const`） |
| info_pages.rs | 删 FAQ「通知记忆怎么用？」；CHANGELOG v4.0.0 增补一条 |
| settings.rs `SetActionRow` | 新增 `note: Option<&'static str>` 属性（`#[props(default)]`），渲染 `span.set-row-main` 包 title+note |
| scene.rs | 新增 `preview_css(id, dark)`（gradient/scene/solid/file 前缀映射到 CSS 背景）；`BackgroundPicker` 重写为 4 列缩略图网格 + 选中描边/对勾 + 「自定义」瓦片 |
| settings.rs 记忆页背景组 | 换成 `BackgroundPicker` + 「从相册选择照片」+ 条件「清除自定义图片」+ 组后 `p.set-hint`「当前：…」 |
| settings.rs `TabOrderPage` | 重写为 `SettingsSubPage` 三段：功能开关（`SetSwitch` 显示提醒事项）/ 底栏排序（每行图标+名称+首项「默认启动页」+ 上移/下移按钮）/ 快捷功能（3 个 `SetSwitch`），并加 `tab_name`/`tab_icon` 辅助函数 |
| theme.rs | 删 `.bg-picker/.bg-chip`，新增 `.bg-grid`(grid 4 列)/`.bg-tile`/`.bg-thumb`(3:4、圆角 12、选中 outline 2px accent)/`.bg-check`；删 `.order-row`，新增 `.order-item`/`.order-icon`/`.order-arrow` |
| 版本 | 146（`app-rs/build.gradle`、`info_pages.rs`、`settings.rs` 三处、CHANGELOG） |

### 验证

- `cargo check -p pronto-ui`：0 error（37 warnings，全部基线）。
- `PKG=pronto-ui JNILIBS_DIR="$PWD/app-rs/src/main/jniLibs" bash .workbuddy/build-android.sh`：`libpronto_ui.so` 9,611,344 B md5 `3f107951160abf4651d4018084f96320`，`strings` 含 `4.0.0 (146)`。
- `./gradlew :app-rs:clean packageAll :app-rs:assembleDebug packageLegacy`：BUILD SUCCESSFUL 1m34s（JAVA_HOME 必须 `C:/Users/Administrator/Java/jdk21`）。
- `bash .workbuddy/pack-dist.sh`：EXIT=0；`dist/shiguang-rs-debug.apk` 11,486,933 B（aapt2：com.diary.app.rs/146/4.0.0，包内 .so md5 与 jniLibs 一致）。
- 设备 `4d9b219d` 在线但 `adb install` 持续超时（push 成功、`pm install` 无回执），146 尚未装到 `com.diary.app.rs`；UI 实机验证待补。

### 未验证

- 实机：设置根页只剩 3 项入口；背景网格选中态、自定义照片瓦片、清除按钮；自定义底栏三段式与排序按钮的点击热区。
- `BackgroundPicker` 的 `file:` 瓦片在真机大图下的渲染性能（data URL 由 `pronto_core::image::data_url_cached` 提供，按 path 缓存）。

## 62. 修复「新建记忆不能添加图片」（2026-12-04）

### 根因

- Rust 侧点「添加图片」只做一件事：把 `editor` 写进 `files/pick_request.txt`（`images::request_image_pick`）。
- Android 侧 `MainActivity.maybeLaunchImagePicker()` 只在 `onCreate` / `onResume` / `onWindowFocusChanged` 被调用；同一 Activity 内的按钮点击不会触发这三个回调，请求文件于是没人消费，相册永远拉不起来。
- 对照：文档导出/导入有 `documentPollHandler` 每 400ms 轮询，所以文档桥一直正常——选图桥缺了同样的轮询。
- 次因：相册返回后 Rust 只在渲染时调 `take_picked_images()`，页面不重绘时新图不会出现。

### 修复

- `app-rs/src/main/kotlin/dev/dioxus/main/MainActivity.kt`：`documentPollRunnable` 里补 `maybeLaunchImagePicker()`（前台每 400ms 检查一次，`takeRequest` 消费请求文件所以不会重复弹）。
- `rust/crates/pronto-ui/src/editor.rs`：删渲染期合并，改 `use_future` 每 400ms 轮询 `take_picked_images()` 写入 `images` 信号（≤6 张、去重）→ 信号变化自动重绘。
- `rust/crates/pronto-ui/src/chat.rs`：同样改为轮询合并到 `draft_images` 并更新草稿提示。

### 验证

- `cargo check -p pronto-ui` 0 error；版本 147；`libpronto_ui.so` 9,619,448 B md5 `6593aa935b68c0a559b606d5b982063d`。
- gradle `packageAll/assembleDebug/packageLegacy` BUILD SUCCESSFUL；`dist/shiguang-rs-debug.apk` 11,489,553 B（aapt2：com.diary.app.rs/147/4.0.0，包内 .so md5 一致）。
- 设备在收尾前被拔掉（`adb devices` 空），真机验证待补：点「添加图片」应立即拉起相册，选完在 0.4s 内出现在图片条，可继续加满 6 张。

## 63. 多选图片只出现一张（2026-12-04）

### 两个叠加原因

1. **选图方式不保证多选**：`ImagePickerBridge.launch` 用 `ACTION_GET_CONTENT + EXTRA_ALLOW_MULTIPLE`，ColorOS 的文件选择器对 `GET_CONTENT` 只回单个 URI（`clipData` 为空），所以无论选几张只回来一张。Kotlin 主线用的是 `ActivityResultContracts.PickMultipleVisualMedia(6)`（系统 Photo Picker），多选是它的原生能力。
2. **缩略图有 480 KB 上限**：Rust 侧 `editor.rs` 用 `data_url_cached(p, 480*1024)` 渲染 92dp 缩略图，相册原图 3–10 MB 全部超限 → 只有小图能显示，其余是灰块。

### 修复

- `MainActivity.kt`：用 `registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6))` 注册系统相册（Android 13+ Photo Picker，低版本自动回落多选文档选择器）；`maybeLaunchImagePicker` 改为 `ImagePickerBridge.begin(req)` + `launcher.launch(PickVisualMediaRequest(ImageOnly))`。
- `ImagePickerBridge.kt`：
  - 新增 `onPickedUris(activity, uris)`：逐个 `saveImage`；`background` 来源只取第一张且存 `background.jpg`，编辑器/聊天按 `picked_<时间戳>_<序号>.jpg` 落盘，换行拼接写 `picked_images.txt`。
  - 新增 `saveImage`：解码 → `inSampleSize` 过采样 → 长边压到 **1280** → JPEG **82**，一张约 150–400 KB，远低于 480 KB 上限。
  - 旧 `onActivityResult` 保留但改为复用 `onPickedUris`。
- `app-rs/build.gradle`：显式 `androidx.activity:activity:1.10.0`（`PickMultipleVisualMedia` 需要 ≥1.7；缓存里已有 1.10.0）。
- 升级 activity 后 `ComponentActivity.onNewIntent` 签名变为非空 `Intent`，`MainActivity.onNewIntent(intent: Intent?)` 改为 `Intent`。

### 验证

- `cargo check -p pronto-ui` 0 error；版本 148；`libpronto_ui.so` 9,619,464 B md5 `9b22168a629c2453cba27d0c489f896d`。
- gradle `packageAll/assembleDebug/packageLegacy` BUILD SUCCESSFUL；`dist/shiguang-rs-debug.apk` 11,509,481 B（aapt2：com.diary.app.rs/148/4.0.0，包内 .so md5 一致）。
- 设备已拔线，真机验证待补：Photo Picker 可一次选 6 张、图片条显示 6 张缩略图、单张均可删除、重新进入编辑页仍能显示。

## 64. 详情页图片画廊改为可滑动翻页（2026-12-04）

### 目标

用户反馈「还是不能滑动查看图片」：详情页画廊此前是静态折叠轮播（只渲染 `thumbs[0]/thumbs[1]` 两张、计数写死 `1/n`），全屏查看器只显示点开的那一张，都没有翻页能力。Kotlin 版 `MemoryImageGallery.kt` 用 `HorizontalPager` 左右滑，`SgImageViewer` 单图缩放。

### 改动

- `rust/crates/pronto-ui/src/detail.rs`
  - 画廊数据改为信号：`let mut gallery_images = use_signal(|| images)`，缩略图每帧从信号生成，删除后只刷新本地列表。
  - 画廊改为横向 scroll-snap 轮播：`.carousel-scroll > .carousel-track > .slide × n`，点第 i 张 → `viewer.set(Some(i))`；计数徽标读 `gallery_page` 信号。
  - 全屏查看器同样改为 scroll-snap 分页（`.viewer-scroll > .viewer-track > .viewer-slide`），`data-init` 指定打开时先滚到第 i 张，底部中央显示 `i/n`。
  - 页码回传：`use_future` 里起一个局部 `document::eval`，用 `MutationObserver` 给 `.carousel-scroll` / `.viewer-scroll` 绑 `scroll` 监听，`dioxus.send({k,i})` 回传当前页；Rust 侧 `recv::<serde_json::Value>()` 写 `gallery_page` / `viewer_page`。（同首页下拉：位置只有 JS 读得到。）
  - 新增 `delete_gallery_image(...)`：删除当前缩略图 → 本地列表移除 → `store.update` 写回 `Memory.images`；删到 0 张自动关闭查看器。两个删除角标（画廊右上、全屏右上）都接上，不再只弹 toast。
- `rust/crates/pronto-ui/src/theme.rs`
  - 新增 `.carousel-scroll/.carousel-track/.slide`（`flex:0 0 100%`、`scroll-snap-type:x mandatory`、隐藏滚动条、`overscroll-behavior-x:contain`）。
  - 新增 `.viewer-scroll/.viewer-track/.viewer-slide/.viewer-count`；`.image-viewer` 改为 `overflow:hidden` 的空容器。
- 版本 149；CHANGELOG v4.0.0 增加一条。

### 验证

- `cargo check -p pronto-ui` 0 error（38 warnings，基线量级）；`libpronto_ui.so` 9,639,416 B md5 `6cdb5a660b175ac9cbdd619c37507a1e`。
- gradle `packageAll/assembleDebug/packageLegacy` BUILD SUCCESSFUL 1m15s；`dist/shiguang-rs-debug.apk` 11,514,749 B（aapt2：com.diary.app.rs/149/4.0.0；包内 `.so` md5 一致）。
- 设备已拔线（`adb devices` 空），真机待验证：详情页左右滑换图、计数跟随、全屏可滑、删除单张后列表刷新。

## 65. 修复恢复备份/新建记忆的主键冲突（2026-12-04）

### 问题

真机从系统明文备份导入时报「写命令被拒绝：执行写入失败（`INSERT INTO memories ... UNIQUE constraint failed: memories.id`）」，只写进了 2 张内嵌图片、记忆行 0 条。

### 根因

Room 的软删只置 `deletedAt`、行仍占 `memories` 主键，而 UI 侧快照（`Daos.kt` 的 `byId` / `nextId`）都只算未删除行。恢复/新建按「可见行 max+1」分配 id，撞上回收站里的软删行即触发 UNIQUE。

### 改动

- `rust/crates/pronto-core/src/ids.rs`（新模块）：`pick_memory_id(db_next, local_next)`、`local_memory_floor(memories)`、`next_memory_id(memories, db_next)` —— 库水位与镜像水位取较大者，纯逻辑可 host 单测。
- `rust/crates/pronto-core/src/db_write.rs`：`NEXT_MEMORY_ID_SQL = "SELECT COALESCE(MAX(id), 0) + 1 FROM memories"`（含软删行）；`Writer::next_memory_id()` 查询并校验水位。
- `rust/crates/pronto-ui/src/repository.rs`：`Repository::next_memory_id()` 默认 `None`；自由函数 `repository::next_memory_id()`。
- `rust/crates/pronto-ui/src/writer.rs`：`DirectRepository` 实现水位（持锁读 `Writer`；失败 `log::warn!` 回退 `None`）。
- `rust/crates/pronto-ui/src/store.rs`：`restore_backup_document`、`insert_checked`、`insert` 全部改走 `next_memory_id()`（库水位优先）；恢复循环加 `id <= 0 || 已存在` 的兜底。
- 顺带修 `rust/crates/pronto-ui/src/nav.rs` 测试里 `assert_eq!(Route…)` 缺 `Debug` 的 host 编译错误（改 `matches!`）。
- 版本 150；CHANGELOG v4.0.0 增加一条。

### 验证

- `cargo test -p pronto-core` **149 passed**（含新增 `ids::tests` 3 条）；`cargo check -p pronto-ui` 0 error。
- `PKG=pronto-ui … .workbuddy/build-android.sh arm64-v8a` → `libpronto_ui.so` 9,640,704 B md5 `39df0b2e0b7f14de6ee78e05dbd82c55`；`bash scripts/package-all.sh` → `dist/shiguang-release.apk` md5 `31623d5b70f49afd34bca1ac594ff856`（aapt2：com.diary.app/150/4.0.0，v2/v3 验签通过）。
- 设备 USB 调试断开（`adb devices` 空，PnP 里 `VID_2717&PID_5111` 仍在），装机验证待补：重新导入 `_twimg_backup.json` 应「1 条记忆、0 警告」，且软删后新建不再撞 id。

## 66. 底栏端头缩小 / 瀑布流实时 / 记忆助手视觉对齐（151）

对应 Kotlin 视觉规范的三处收尾（用户 00:14 需求）。

### 改动

- 底栏端头：`rust/crates/pronto-ui/src/theme.rs` 的 `.nav-btn` 40→32、`.nav-tile` 30→24（圆角 10→8）、`.nav-tile .ic` 17→14，即两侧「问拾光 / 新建」整体缩到 80%；中间 `.tab` 不动。`home.rs` 头部注释同步。
- 瀑布流实时：
  - `rust/crates/pronto-ui/src/home.rs`：新增本地 `layout_tick` 信号并在渲染期读一次；顶栏切换按钮先落盘 `prefs::set` 再 bump，点击立刻重排（此前只改 prefs 不触发重绘）。
  - `rust/crates/pronto-ui/src/lib.rs`：根部 300ms 轮询新增 `prefs::rev()` 世代比对（`prefs_gen`），与 `store::generation()` 任一变化都 bump `data_rev`；设置页改「瀑布流」返回主页也即时生效。
  - `rust/crates/pronto-ui/src/settings.rs`：开关说明改为「开启后主页立刻切换」。
- 记忆助手视觉对齐（`theme.rs` + `chat.rs`）：
  - 外壳不再覆盖 `.app` 的品牌渐变；`.chat-app` 固定 `height:100vh/100dvh`，输入条与快捷胶囊固定在底部、消息区内部滚动。
  - 顶栏复用 `.topbar` 玻璃（去掉自定义 16px 内边距与 color-mix 底），标题回到 23/30；`.chat-welcome` 去掉与 `.chat-body` 重复的 20px 横向内边距。
  - 输入条改为与搜索框同源的凹陷面（tile 渐变 + inset 1px + hairline）；快捷胶囊改为 glassFill/glassLine + 10px 模糊，与筛选 chip 同源；发送钮改用 `--sg-action`/`--sg-on-action`。
  - 气泡圆角 15→18 加 hairline，消息图片圆角 10→12；右上「新建记忆」由「✍」文字换成 `edit` 图标钮（补 aria-label）。

### 验证

- `cargo check -p pronto-ui --target aarch64-linux-android` 0 error。
- `.workbuddy/build-android.sh arm64-v8a` → `libpronto_ui.so` 9,641,872 B md5 `afa82a90f9a00f843738d6c43ed4d91a`（两次增量：先 18.6s，改预览尺寸后 18.5s）。
- 版本 151；`packageAll + :app-rs:assembleDebug` + `pack-dist.sh`：`dist/shiguang-release.apk` 10,172,695 B md5 `be46a2a7b88fbe2b5835df009dc4bd52`（com.diary.app/151，v2/v3 通过）、`dist/shiguang-rs-debug.apk` 16,126,806 B md5 `848b849237bd4fcb844f36e8ababc070`（com.diary.app.rs/151），两包内 `libpronto_ui.so` md5 与新产物一致。
- 设备仍离线，真机外观待验：底栏两侧变小、顶栏点布局图标立即切换、瀑布流与单列互相即时切换、助手页顶栏/输入条/胶囊与其它页一致。

## 67. 底栏收窄居中 + 适配系统预测性返回手势（152）

用户 20:09 反馈：底栏不是只缩两端，而是整条向中间收窄、去掉两侧留白；并适配系统预测性返回（predictive back）。

### 改动

- 底栏收窄（`rust/crates/pronto-ui/src/theme.rs`）：`.tabbar` 增加 `width: max-content; max-width: calc(100vw - 32px); margin-inline: auto;`，`padding` 3px 5px→3px 7px；两侧 16px 只作最小安全边，胶囊宽度随五个条目收紧。`rust/crates/pronto-ui/src/home.rs` 模块注释同步。
- 预测性返回（Rust）：
  - `rust/crates/pronto-ui/src/nav.rs` 新增只读 `pub(crate) fn can_back()`（返回栈非空），`stack_tracks_forward_and_ui_back` 测试补断言。
  - `rust/crates/pronto-ui/src/lib.rs` 新增 JNI `Java_dev_dioxus_main_MainActivity_canBack`。
- 预测性返回（Kotlin，`app-rs/src/main/kotlin/dev/dioxus/main/MainActivity.kt`）：
  - Manifest 的 `enableOnBackInvokedCallback` 由 false 改为 true；`activity-compose` 不行——用的是 `androidx.activity:1.10.0` 的 `OnBackPressedCallback`（该版本无 `OnBackAnimationCallback` 类，`handleOnBackStarted/Progressed/Cancelled` 直接挂在回调上）。
  - 每 120ms 轮询 Rust `canBack()` 同步 `predictiveBackCallback.isEnabled`：只有返回栈有上一级才接管，根页面禁用、交系统默认退出（已用 javap 验证 `isEnabled=false; onBackPressedDispatcher.onBackPressed()` 会走 ComponentActivity fallback finish）。
  - 跟手动效与 Kotlin 参考版对齐：`scale → 0.93`、`translationX → 0.12×宽`、圆角 → 26dp（可变 `ViewOutlineProvider`，每帧只改半径）、背景黑色浮层 alpha → 0.20；取消时 220ms 减速复位。
  - `applyPredictiveProgress` 直接给 WebView 设 `scaleX/scaleY/translationX/clipToOutline`，WebView 被 View 变换而非 CSS 变换；`onWebViewCreate` 抓 WebView 并在其父容器插入压暗层。
  - 删除 `onKeyDown`/`onBackPressed` 覆写，避免与 dispatcher 双路径消费；`handleBack()` 首次返回 false 时 `isEnabled=false; onBackPressedDispatcher.onBackPressed()`。
  - `onStart/onStop/onDestroy` 管理轮询 Runnable 与动画取消。
- 版本 152：`app-rs/build.gradle`、`info_pages.rs`（CURRENT_VERSION + CHANGELOG 两条）、`settings.rs` 两处。

### 验证

- `cargo check -p pronto-ui --target aarch64-linux-android`：0 error，39 warnings（既有）。
- `libpronto_ui.so` 9,642,032 B md5 `9892f63cc983bf8d2567f52986609f0b`。
- 版本 152：`dist/shiguang-release.apk` 10,172,695 B md5 `5c62600ac253ed30b622ef01d7b6a53f`（com.diary.app/152，v2/v3 通过，包内 .so md5 与产物一致）；`dist/shiguang-rs-debug.apk` 11,521,413 B md5 `e3d620a7941ea4105542597bf3ec57b2`；legacy 26,785,500 B 未变。
- 设备离线（`adb devices` 空），真机待验：底栏是否按内容收窄居中、预测性返回是否跟手、根页面是否正常退桌面、WebView 边缘横滑（画廊）是否与返回手势冲突、151 三项外观 + 150 备份导入 id 修复回归。

## 68. 页内二级页接入预测性返回手势（153）

### 背景

用户：「把二级页都适配预测返回手势」。

排查后结论：`Route` 枚举（`rust/crates/pronto-ui/src/lib.rs:730` 一带）里的设置二级页、分组详情、回收站、时间轴、聊天历史等**已经走 `nav` 路由栈**，预见性返回天然可用；真正的缺口是没有独立 `Route` 的**页内二级页**：

- 新建/编辑页的「更多选项」（`rust/crates/pronto-ui/src/editor.rs` 的 `options_open`，整页覆盖渲染，对应 Kotlin 版 `MemoryOptionsScreen`；`docs/compose/spec/white-skeu.md` 要求「BackHandler 拦截系统返回，先关二级页而不是关整个新建记忆」）；
- 详情页的全屏图片查看器（`rust/crates/pronto-ui/src/detail.rs` 的 `viewer: Signal<Option<usize>>`）。

此前这两处**没有登记进返回栈**：Rust `can_back()` 只看路由栈 → Kotlin 轮询判定「没有上一级」→ 手势直接退到系统桌面并关闭整个页面，而不是先关这一层。

### 改动

- `rust/crates/pronto-ui/src/nav.rs`：
  - 新增 `static LAYER_OPEN: AtomicBool`、`static LAYER_BACK: AtomicBool`、`#[derive(Clone, Copy)] pub(crate) struct BackLayerRequest(pub Signal<u32>)`、`pub(crate) fn set_layer_open(open: bool)`、`fn layer_open() -> bool`、`pub(crate) fn take_layer_back() -> bool`。
  - `can_back()` 改为 `layer_open() || 路由栈非空`；`request_back()` 开头：有层展开则 `LAYER_BACK.store(true)` 并返回 true（不弹路由栈）。
  - 新 hook `pub(crate) fn use_layer_back(mut open: Signal<bool>, mut close: impl FnMut() + 'static)`：`try_consume_context::<BackLayerRequest>()` 拿不到（静态快照/预览渲染）时直接空跑；`open` 变化时同步 `LAYER_OPEN`；收到返回请求且本层仍展开则调用 `close()`；`use_drop` 注销，避免残留状态让根页面误判「还有上一级」。
  - 单测新增 `layer_back_closes_in_page_level_before_route`：层展开时 `request_back` 只置位页内层、不弹栈；关层后再次返回才退到上一级路由。
- `rust/crates/pronto-ui/src/lib.rs`：根部 `let mut layer_req = use_signal(|| 0u32); use_context_provider(|| nav::BackLayerRequest(layer_req));`；60ms 轮询里 `if nav::take_layer_back() { layer_req 自增 }`（JNI 线程不能写 Dioxus Signal，用信号透传）；路由切换 effect 里 `nav::set_layer_open(false)` 清理卸载页面留下的登记。
- `rust/crates/pronto-ui/src/editor.rs`：`options_open` 之后 `crate::nav::use_layer_back(options_open, move || options_open.set(false));`。
- `rust/crates/pronto-ui/src/detail.rs`：`viewer` 之后加 `viewer_open` 镜像信号（effect 跟随 `viewer`）并 `use_layer_back(viewer_open, move || viewer.set(None));`。
- 版本 153：`app-rs/build.gradle` versionCode、`info_pages.rs` CURRENT_VERSION + CHANGELOG 一条、`settings.rs` 两处版本号。
- 附带修正：`settings.rs` 关于页「版本」note 的 `versionCode 148` 过时，一并更新为 153。

### 验证

- `cargo check -p pronto-ui --target aarch64-linux-android`：0 error。
- 构建链修复：Gradle 在 MSYS bash 里被路径转换弄坏（`Error opening zip file ... C;/Users/.../gradle-instrumentation-agent-8.11.1.jar`），改为批处理文件（`set "JAVA_HOME=C:\Users\Administrator\Java\jdk21"` + `call gradlew.bat --no-daemon --console=plain packageAll :app-rs:assembleDebug`）在 `cmd.exe` 下执行才正常。
- `libpronto_ui.so` 9,664,552 B md5 `828b1f8b3b236f876a5063c0e11a510b`。
- 版本 153：`dist/shiguang-release.apk` 10,180,887 B md5 `8d0142c59e9e0da34a986b5aa4df60ce`（com.diary.app/153）；`dist/shiguang-rs-debug.apk` 11,528,185 B md5 `f4cbea0ba105afca07fecbf1fcdf5403`（com.diary.app.rs/153）；两包内 `lib/arm64-v8a/libpronto_ui.so` 均为 9,664,552 B md5 `828b1f8…`；v2/v3 验签通过。
- 设备仍离线（`adb devices` 空），真机待验：编辑页点开「更多选项」后侧滑返回先收起选项页、再滑才退编辑页；详情页全屏看图侧滑先关查看器、再滑退详情；其它二级页/根页面行为不变；152 底栏收窄、151 三项外观、150 备份导入 id 修复回归。


## 69. 首页横滑切页 + 底栏动作独立（154）

用户：「把首页导航栏切换方式从点击改成左右滑动，把记忆助手和新建记忆的按钮独立出来」。

### 改动

- 新增 `rust/crates/pronto-ui/src/swipe.rs`：JS 侧监听 `touchstart/touchmove`，横向位移 ≥64px 且横向明显占优（|dx| > 1.4·|dy|）时 `dioxus.send('l'/'r')`；触点向上的祖先里有「可横向滚动且内容确实溢出」的元素（筛选胶囊、图片画廊、时间轴的横排卡片等）时整次手势跳过。Rust 侧沿用 `gesture`/`deeplink` 的代数 + 收件箱模式，60ms 轮询消费。
- `rust/crates/pronto-ui/src/lib.rs`：`App` 里 `use_future(swipe::listen)`；60ms 轮询里消费滑动方向，用 `swipe_target(当前路由, 方向)` 按用户自定义的底栏顺序（`prefs.bottom_tabs()`：记忆/分组/提醒事项）算落点，到两端停住、不循环；切页前调 `swipe::animate(dir)`，用 Web Animations API 给根节点做 300ms 推入（`translateX(±56px)` + 淡入，`fill: none` 保证结束后 `transform` 归位，`position: fixed` 的底栏不错位）。
- `rust/crates/pronto-ui/src/home.rs`：底栏由「一条胶囊塞五个动作」改为 `div.dock`：左 52dp 圆形「问拾光」、中间 `nav.tabbar` 只放三个标签、右 52dp 实心圆形「新建记忆」；模块文档同步。
- `rust/crates/pronto-ui/src/theme.rs`：新增 `.dock`（fixed 居中，`pointer-events: none`，子元素恢复）、`.dock-btn`（52dp 玻璃圆钮）、`.dock-btn.dock-btn-main`（`--sg-action` 实心 + 投影）；`.tabbar` 去掉 fixed/left/right/bottom，改回普通 flex 胶囊；`.nav-btn/.nav-tile` 保留给设置页「底栏预览」。
- 版本 154：`app-rs/build.gradle` versionCode、`info_pages.rs` CURRENT_VERSION + CHANGELOG 两条、`settings.rs` 两处版本号与关于页 note。

### 验证

- `cargo check -p pronto-ui --target aarch64-linux-android`：0 error（40 warnings）。
- `libpronto_ui.so` 9,674,440 B md5 `b7969d44a461f7283023fdd947d1a4a2`。
- `dist/shiguang-release.apk` 10,184,983 B md5 `0bcc38bc2d8966ab385cca3ed6ce3c16`（com.diary.app/154）；`dist/shiguang-rs-debug.apk` 11,532,025 B md5 `39088e278903c6c7a6f21fb8866825ec`（com.diary.app.rs/154）；两包内 `lib/arm64-v8a/libpronto_ui.so` 均为 9,674,440 B md5 `b7969d44…`；`pack-dist.sh` v2/v3 验签通过。
- 设备仍离线（`adb devices` 空），真机待验：首页左滑去分组、再左滑去提醒事项、右滑回落；滑动经过筛选胶囊/时间轴横排卡片/图片画廊时不误触；底栏两枚圆钮位置与主色；点击标签仍能切页；153 的页内返回与 152 的预测返回、151 的外观、150 的备份导入回归。

## 70. 分组/提醒事项独立成页 + 新建按钮同风格（155）

用户：「把分组和提醒事项做成独立的页面，然后把新建记忆改成首页导航栏一致的风格」。

### 改动

- 新增 `rust/crates/pronto-ui/src/dock.rs`：`Tab` 枚举与 `BottomDock` 组件从 `home.rs` 抽出，三个标签页共用一条 dock（左「问拾光」圆钮、中间三标签玻璃胶囊、右「新建记忆」圆钮）。
- `rust/crates/pronto-ui/src/home.rs`：删掉内联底栏与 `Tab` 定义，改用 `BottomDock { active: Tab::Memory, .. }`。
- `rust/crates/pronto-ui/src/groups.rs` / `rust/crates/pronto-ui/src/reminders.rs`：改为独立页面——去掉顶栏返回箭头与 `on_back` 属性，新增 `on_tab`/`on_new`，页内挂 `BottomDock`（`active` 分别为 `Groups` / `Reminders`）。
- `rust/crates/pronto-ui/src/lib.rs`：`use dock::Tab`；新增 `fn tab_route(tab: Tab) -> Route` 统一标签→路由映射；`GroupsPage`/`RemindersPage` 传 `on_tab`/`on_new`，不再传 `on_back`。
- `rust/crates/pronto-ui/src/theme.rs`：删除 `.dock-btn.dock-btn-main` 实心主色样式，「新建记忆」与「问拾光」完全同款玻璃圆钮。
- 版本 155：`app-rs/build.gradle` versionCode、`info_pages.rs` CURRENT_VERSION + CHANGELOG 两条、`settings.rs` 两处版本号与关于页 note。

### 验证

- `cargo check -p pronto-ui --target aarch64-linux-android`：0 error（43 warnings）。
- `libpronto_ui.so` 9,678,080 B md5 `fb3063ef23265f172b44b3213d1dd3e0`。
- `dist/shiguang-release.apk` 10,189,079 B md5 `466db9bcb55638a89899f83e6618d232`（com.diary.app/155，v2/v3 签名）；`dist/shiguang-rs-debug.apk` 11,533,913 B md5 `8c9150012b2f255fcb3de325a154dfbf`（com.diary.app.rs/155，v2 签名）；`dist/shiguang-legacy.apk` 26,785,500 B 未变。
- 设备仍离线，真机待验：分组/提醒事项页底部 dock 选中态、系统返回与滑动切页在三页间的对应关系、新建按钮观感与导航栏一致。

## 71. 主题色改为逐色开关（156）

用户：「把设置页的主题色加一个开关」→ 补充澄清「在每个颜色后面加一个开关」。

### 改动

- `rust/crates/pronto-ui/src/settings.rs`：
  - 新增组件 `ColorSwitchRow`（色点 + 颜色名 + 右侧 Material3 开关，复用人 `SetSwitch` 的 `.set-row`/`.switch` 样式）。
  - `ThemeColorPage` 的强调色区从 `cat-grid` 胶囊按钮改为逐行开关：`for (index, (key, label, hex)) in crate::prefs::THEME_COLORS.iter().copied().enumerate()`，行间插 `.set-div`。
  - 开关语义：打开某色 → `theme_color = key`（全局立即生效）；关闭当前色 → 回退 `"default"`（默认橙）；默认橙自身的开关保持常开（关闭等于回到自身，不做变化）。
  - 底部提示改为「同一时间只有一个强调色生效；关闭当前颜色会恢复默认橙，改动立即生效。」
- 版本 156：`app-rs/build.gradle` versionCode、`info_pages.rs` CURRENT_VERSION + CHANGELOG 一条、`settings.rs` 版本串两处与关于页 note。

### 验证

- `cargo check -p pronto-ui --target aarch64-linux-android`：0 error（既有 43 warnings）。
- `libpronto_ui.so` 9,682,224 B md5 `bcb6c698e6292c8245cc40102a12f1c3`。
- `dist/shiguang-release.apk` 10,189,079 B md5 `a76cbe6e7dbd9904236e4713fcbece35`（com.diary.app/156，v2/v3 签名）；`dist/shiguang-rs-debug.apk` 11,535,717 B md5 `1a253e982982dc3cc697c5d8e169b29c`（com.diary.app.rs/156）；`dist/shiguang-legacy.apk` 未变；两包内 so 与产物一致。
- 设备仍离线，真机待验：六个颜色行的开关观感与间距、互斥切换（打开一个自动关掉另一个）、关闭当前色回默认橙、强调色在按钮/开关/选中态的即时生效。

## 72. 「更多」菜单上移贴住顶栏动作钮（157）

用户反馈：截图里「回收站 / 设置」弹窗悬在筛选条（全部 / 生活 / 工作 / 随手记）下方、压在卡片上，与触发它的「…」按钮脱节，要求把弹窗移到设置按钮那里。

### 改动

- `rust/crates/pronto-ui/src/theme.rs` `.detail-menu`：`top` 由 `calc(env(safe-area-inset-top, 0px) + 108px)` 改为 `calc(env(safe-area-inset-top, 0px) + 56px)`。
  - 依据：`.topbar` 高度 = safe + 8（上内边距）+ 40（圆钮）+ 8（下内边距）= safe + 56，按钮下沿在 safe + 48，弹窗上沿贴顶栏底边、与按钮留 8px，视觉上直接从「…」下方展开。
  - 右边缘不变（`right: 20px`，与动作钮右缘对齐，与 Kotlin `SgOverflowMenu` 的 end 20 一致）。
- `rust/crates/pronto-ui/src/home.rs`：菜单注释同步说明锚定顶栏动作钮。
- 该 `.detail-menu` 同时被 `home.rs`、`detail.rs`、`groups.rs` 三处「更多」菜单复用（顶栏同构），三处一起上移，保持位置一致。
- 版本 157：`app-rs/build.gradle` versionCode、`info_pages.rs` CURRENT_VERSION + CHANGELOG 一条、`settings.rs` 版本串两处与关于页 note。

### 验证

- `.so` 9,682,240 B md5 `73c1d3e3aa0e2dcd38c3f02d0c5b18f1`（`build-android.sh arm64-v8a`）。
- `dist/shiguang-release.apk` 10,189,079 B md5 `3689aafcf1f84120272a897921942c80`（com.diary.app/157，v2/v3 签名），包内 so 与产物一致。
- `dist/shiguang-rs-debug.apk` 11,535,865 B md5 `a32260c9a0d9f2aef425b3971d26b8c4`（com.diary.app.rs/157，v2 签名），包内 so 与产物一致。
- `dist/shiguang-legacy.apk` 26,785,500 B 未变。
- 设备仍离线，真机待验：首页/详情/分组三处「更多」弹窗是否都紧贴顶栏按钮展开、是否覆盖筛选条时观感自然、右侧与按钮右缘对齐。

## 73. 设置里的「时间轴」改为时间轴设置页（158）

用户要求：「把设置里的时间轴改成一个时间轴的设置页面」。此前「设置 → 记忆与数据 → 时间轴」直接打开时间轴视图，现在改为打开一个设置页，只放时间轴相关的选项，再从设置页里进入时间轴视图。

### 改动

- `rust/crates/pronto-ui/src/prefs.rs`：新增三个持久化偏好（全部默认开，`#[serde(default = "default_true")]`）：`timeline_year_review`（年度回顾卡片）、`timeline_on_this_day`（那年今日）、`timeline_images`（卡片缩略图）；`Default` 同步。
- `rust/crates/pronto-ui/src/settings.rs`：新增 `TimelineSettingsPage`：
  - `SettingsSubPage(title="时间轴", subtitle="调整时间轴里展示的内容与卡片样式")`；
  - 「内容」组：「年度回顾」「那年今日」两个 `SetSwitch`；
  - 「卡片」组：「显示图片」开关；
  - 底部 `SetLink("查看时间轴")` 进入时间轴视图；
  - 开关写入 `prefs::update` 并 bump 本地 `tick` 立即重绘（与其它设置页同一套模式）。
- `rust/crates/pronto-ui/src/timeline.rs`：`TimelinePage` 读取 `crate::prefs::get()`，按偏好决定是否渲染 `YearReviewCard`、是否渲染「那年今日」段、是否传图；`OnThisDayCard`/`TimelineRow` 新增 `show_image: bool`，关闭时不加载缩略图（省一次 base64 读）。
- `rust/crates/pronto-ui/src/lib.rs`：
  - `SettingsTarget::Timeline` 分支改为渲染 `TimelineSettingsPage`，`on_open_timeline` 进 `Route::Timeline`；
  - `Route::Timeline` 的 `on_back` 改为「优先 `nav::request_back()`，栈空才回首页」，这样从设置进入时返回设置页、从首页菜单进入时返回首页。
- 版本 158：`app-rs/build.gradle`、`info_pages.rs` CURRENT_VERSION + CHANGELOG 一条、`settings.rs` 两处版本串与关于页 note。

### 验证

- `cargo check` 通过（`build-android.sh arm64-v8a`，release 27.94s）。
- `libpronto_ui.so` 9,687,632 B md5 `a41d065e4f4a21b19f809933b3bb415a`。
- `dist/shiguang-release.apk` 10,193,175 B md5 `fbf2119c5c8325a42632754b27a435d7`（com.diary.app/158，v2/v3 签名）；`dist/shiguang-rs-debug.apk` 11,538,061 B md5 `485c1a0c896b8676b7e9f644872538f4`（com.diary.app.rs/158）；两包内 so 与产物一致；legacy 未变。
- 设备离线，真机待验：设置项位置与文案、三个开关的即时生效、关闭后在时间轴里的实际表现（年度回顾消失、那年今日段消失、卡片变纯文字）、从设置页进入时间轴后的返回落点。

## 74. 时间轴分批加载，不再一次渲染全部记忆（159）

用户要求：「时间轴里面的记忆不要显示全」。

### 改动

- `rust/crates/pronto-ui/src/timeline.rs`：
  - 新增常量 `TIMELINE_PAGE = 30`（首批与每次加载的条数）。
  - `TimelinePage` 新增 `visible_limit: Signal<usize>`；渲染前按上限把按月分组切成 `shown_months`（月份只展示切到的部分），其余月份不渲染、不加载缩略图。
  - 「全部记忆」末尾在 `total > limit` 时显示底部按钮「加载更早的记忆（还有 N 条）」，点击一次多加 30 条。
- `rust/crates/pronto-ui/src/theme.rs`：新增 `.tl-more`（底部居中）与按钮尺寸（44dp 高、圆角 22），与现有 `.btn secondary` 配套。
- 版本 159：`app-rs/build.gradle`、`info_pages.rs` CURRENT_VERSION + CHANGELOG 一条、`settings.rs` 两处版本串与关于页 note。

### 说明

- 「那年今日」「年度回顾」不受分页影响；月份标题随切到的最后一条出现。
- 打开页面默认 30 条，点两次以内即可展开一两年的记录，长列表入口保持轻。

### 验证

- `build-android.sh arm64-v8a`：release 18.57s 通过。
- `libpronto_ui.so` 9,698,080 B md5 `cdf1bcb5e4fdd3805e79f5d2b9883bf7`。
- `dist/shiguang-release.apk` 10,193,175 B md5 `913ad9cde42a79379252dafa4f77e2da`（com.diary.app/159）；`dist/shiguang-rs-debug.apk` 11,539,133 B md5 `dd4c9b633ac66be39deea04301774d17`（com.diary.app.rs/159）；两包内 so 一致；legacy 未变。
- 设备离线，真机待验：首屏 30 条、按钮文案条数、点击后追加、缩略图按需加载的表现。

## 75. 时间轴横向溢出修复（160）

用户反馈「把时间轴缩放成正常的手机比例」，澄清为「内容超出屏幕：横向溢出或只能看到一部分」。根因是页面内存在比视口更宽的元素，而 WebView 以 overview 方式把整页缩小显示，观感像被缩放。

### 改动

- `rust/crates/pronto-ui/src/theme.rs`：
  - `.app` 增加 `overflow-x: clip`（clip 不建立滚动容器，不影响 sticky 顶栏与 fixed dock），任何页面都不再能被横向拖动；
  - `.content`、`.tl-content` 增加 `max-width: 100%; min-width: 0`；
  - `.year-stats` 允许换行（`flex-wrap: wrap`）；
  - `.otd-row` 显式 `width/max-width: 100%; min-width: 0; overscroll-behavior-x: contain; -webkit-overflow-scrolling: touch`（横向滚动只发生在容器内部）；
  - 时间轴收缩链补 `min-width: 0`：`.tl-row` / `.tl-card` / `.tl-head` / `.tl-body` / `.tl-text`，`.tl-text` 额外 `overflow-wrap: anywhere; word-break: break-word`，长串拉丁文本不再把卡片撑出屏幕。
- 版本 160：`app-rs/build.gradle`、`info_pages.rs` CURRENT_VERSION + CHANGELOG 一条、`settings.rs` 两处版本串与关于页 note。

### 验证

- `build-android.sh arm64-v8a`：release 18.88s 通过。
- `libpronto_ui.so` 9,698,096 B md5 `fdee8d1c7925b9808ed83e9136c15932`。
- `dist/shiguang-release.apk` 10,193,175 B md5 `baddd451b6d099c375c89b53c260095d`（com.diary.app/160）；`dist/shiguang-rs-debug.apk` 11,539,461 B md5 `fa4049a74e23cd29129f30914803920a`（com.diary.app.rs/160）；两包内 so 均为 `fdee8d1c…`；v2/v3 验签通过；legacy 未变。
- 设备离线，真机待验：时间轴整页不可左右拖动、长文本换行、那年今日卡只在自身容器内横滑、其它页面不受影响。

## 76. 全量缺陷排查与修复批次（161）

触发：用户要求「查一下看看有没有bug」。用三个并行子代理分别审计 `pronto-core` 数据层、`pronto-ui` 外壳/交互、页面族与聊天页，主代理逐条复核代码后再修，修复后跑 `cargo check` / `cargo test` 回归。

### 已修

1. **外部写入不刷新**：`store::insert` / `insert_checked` 在通知桥等外部路径写入后立即 `bump_generation()`，首页/时间轴不用等用户再操作才刷新。
2. **隐私锁回前台不重绘**：`lib.rs` 的 `lockPrivacy` 外层命令结束后由 `request_command_consume()` 改为 `bump_generation()`。
3. **相册多图删除错位**：详情页缩略图携带原始下标（`(usize, String)`），删除当前图用原下标、页码用视图位置；缩略图解码失败不再让删除偏移。
4. **编辑页误触关闭丢草稿**：× 在前台有未保存内容时弹「放弃这次修改？」确认框；编辑态 `can_save` 也要求正文非空，不会把标题写成正文。
5. **「粘贴剪贴板」无效**：改为 `document::eval` 读 `navigator.clipboard.readText()` 后追加。
6. **聊天「重新生成」重复用户消息**：`regen_once` 标记控制本次不再 push 用户消息。
7. **新建对话后旧回复污染新会话**：`chat_gen` 代际号；异步回复返回时校验代际，不匹配直接丢弃并复位 loading。
8. **模型请求无超时一直转圈**：`ureq` 连接 8s / 读 60s 超时。
9. **WebDAV 父目录不存在时备份失败**：`mkcol_requests` 逐级 MKCOL（409/405 视为已存在）。
10. **回收站/提醒事项不刷新**：根轮询在 `Reminders`/`Trash` 路由下按分钟推进 `data_rev`。
11. **通知记忆设置写入后不重绘**：命令消费后 bump generation。
12. **深链冷启动返回直接退出**：`last_route` 初值改为 `Route::Home`；`resume_chat` 改为一次性消费。
13. **接稿 `setOwnerData` 恒报成功**：`repository::set_active` 失败时返回 `JNI_FALSE`。
14. **错误串回显账号信息**：WebDAV/LLM 错误经 `sanitize_error` 抹掉 URL 凭据与 query，并截断长度。
15. **导出分享文件记录混淆**：导出后登记导出文件，取消分享不再误报。
16. **保存按钮逻辑**：新建/编辑统一 `!content.trim().is_empty() || !title.trim().is_empty()`，图片可选。

### 未修（记录，供后续排期）

- Kotlin 主包写入路径未按 Rust 契约做 id remap：回滚到 Kotlin 主包后再接管可能出现 UNIQUE 冲突（软件内提示已改为"库内真实水位"，但跨包契约未覆盖）。
- 聊天队列 pending 有两套实现，极端并发下仍可能重复/丢消息。
- MCP 服务 `Access-Control-Allow-Origin: *`，未校验 Origin（本机 App 内嵌场景风险有限）。
- 聊天正文搜索对 CJK 分词后 LIKE 无 NULL 防护；检索范围过滤语料空时无结果。
- `store::generation` 泄漏：异常路径上代际计数可能只增不清（仅影响刷新次数）。
- 子页面浮层（聊天历史、查看器）尚未接入返回手势；回收站/详情部分浮层同一问题。
- 主题切换 `set_theme` 未 bump（主题守卫已兜底）。
- 详情页 `meta` 数据源可能过时；相册缩略图复用原图（内存）。

### 验证

- `cargo check -p pronto-ui`：EXIT=0（49 warnings，均为既有）。
- `cargo test -p pronto-core`：149 passed / 0 failed / 1 ignored（`official_mcp_sdk_probe_passes` 需干净本地代理环境，标 `#[ignore]`；单跑偶发 `fetch failed`，非代码缺陷）。
- `build-android.sh`（pronto-ui, arm64-v8a）：release 37.90s；`libpronto_ui.so` 9,718,040 B md5 `287745c7462dffa3f35ff317a66f83c8`。
- `dist/shiguang-release.apk` 10,205,463 B md5 `0e4949fdf179cf8f9a56e8e625d6bd14`（com.diary.app/161，v2/v3 验签通过，包内 so 同 so md5）；`dist/shiguang-rs-debug.apk` 11,550,405 B md5 `23455c77ad011312e61455a57017b787`（com.diary.app.rs/161，包内 so 同 md5）；legacy 未变。
- 设备离线，真机回归待：通知记忆即时刷新、隐私锁回前台重绘、多图删除、编辑关闭确认、粘贴、聊天重新生成/新会话、WebDAV 备份、模型超时。
