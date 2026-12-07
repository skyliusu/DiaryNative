# 拾光 · Pronto — Android 原生版

## 项目说明

> **仓库结构提示**：`app/` 是 Kotlin + Compose 版本（本 README 主要描述它）；`rust/crates/` + `app-rs/` 是当前主线的 **Rust + Dioxus + 系统 WebView** 版本（`pronto-core` / `pronto-ui` / `pronto-motion`，由 `app-rs` 壳加载 `libpronto_ui.so`）。构建与改动记录见 `docs/rust/PLAN.md`、`docs/rust/UI-PARITY.md`。

使用 **Kotlin + Jetpack Compose** 编写的新一代记忆 / 日记应用，完美适配小米 15 等全面屏手机，支持小米超级岛。

- 单模块架构，源码根目录 `com.mt.pronto.*`（`data / ui / aiframework / notification / worker / core`）
- `applicationId` 仍为 `com.diary.app`——这是**有意保留**：用户数据目录、`${applicationId}.fileprovider`、快捷方式、桌面小组件配置均依赖它，改动会导致覆盖安装后数据丢失。namespace 已切换为 `com.mt.pronto`，但应用身份不变。

## 技术栈

| 领域 | 方案 |
| --- | --- |
| UI | Jetpack Compose + Material3 + Navigation Compose + 自研玻璃拟态主题（Miuix 外壳） |
| 本地主库 | Room（`shiguang.db`，version 7，含 1→7 全套迁移） |
| 结构化设置 | Protobuf（Wire 5.3.3）+ DataStore |
| 轻量开关 / 敏感值 | MMKV（API Key、MCP Token、锁屏 PIN 等） |
| 网络 | OkHttp + Retrofit + kotlinx.serialization，兼容 OpenAI / GLM / Responses 三种协议风格 |
| 后台任务 | WorkManager（`AIAnalysisWorker` 自动图片打标 / 索引） |
| 外部 Agent | 内嵌 MCP 本地服务（官方 SDK 0.14.0 + Ktor CIO），工具与资源统一收敛到 `AppFunctions` |
| 提醒 / 通知 | AlarmManager + 通知渠道 + 小米超级岛 |

## 功能特性

- ✅ 记忆创建、编辑、删除、归档、回收站、隐私空间
- ✅ 时间轴、分组、提醒（含农历生日与自定义周期）
- ✅ 搜索、AI 对话、会话历史、AI 自动生成标签 / 图片索引
- ✅ 备份与恢复（JSON + PBKDF2 + AES-GCM）、应用锁（PIN / 生物识别）
- ✅ MCP 本地服务：外部 Agent 可 search / list / get / save 记忆（写入统一标记 `source=agent`，不进隐私空间），并通过 `memory://index` / `memory://welcome` / `memory://config` 三个资源只读浏览
- ✅ 通知监听写记忆、分享导入、桌面小组件、小米超级岛
- ✅ 深浅色 / 玻璃拟态主题、莫奈取色、图标切换

## 构建说明

### 方法一：Android Studio（推荐）

1. 打开 Android Studio，选择 `Open an existing Android Studio project`
2. 选择 `DiaryNative` 文件夹
3. 等待 Gradle 同步完成，点击 `Build` → `Build Bundle(s) / APK(s)` → `Build APK(s)`
4. APK 生成在 `app/build/outputs/apk/debug/app-debug.apk`

### 方法二：命令行构建

需要 **JDK 21**（见 `gradle.properties` 的 `org.gradle.java.home`）与 Android SDK：

```bash
# Windows
gradlew.bat assembleDebug

# macOS/Linux
./gradlew assembleDebug
```

`local.properties` 的 `sdk.dir` 指向本机 Android SDK（当前配置为 `C:/Users/Administrator/AppData/Local/Android/Sdk`）。

### 统一打包

```bash
gradle packageAll           # 构建 release APK，汇总到 dist/
bash scripts/package-all.sh # 额外用 debug keystore 做 v2/v3 签名（Windows 用 .bat）
```

产物：

| 文件 | 说明 |
| --- | --- |
| `dist/shiguang-release.apk` | 已签名、可直接装机 |
| `dist/shiguang-release-unsigned.apk` | 未签名原始包 |
| `dist/manifest.txt` | 产物清单 |

MCP 服务从 v3.17 起**内置在 App 内**，不再单独出包：`McpServerService`（前台 Service）承载 Streamable HTTP 服务端，能力收敛到 `aiframework/mcp` 的 `McpConfig` / `McpResourceCatalog` / `McpToolRegistry`。设置 → AI 与 MCP 里可开关服务、改端口和 Token、跑自检。

## 项目结构

```
DiaryNative/
├── app/src/main/
│   ├── java/com/mt/pronto/
│   │   ├── DiaryApplication.kt        # 全局装配（Flags/Migration/Notifier/WorkManager）
│   │   ├── MainActivity.kt            # 瘦壳 + 现有 MainShell 状态机（导航骨架包裹）
│   │   ├── core/                      # AppContainer 手动 DI、Constants
│   │   ├── data/
│   │   │   ├── db/                    # Room 实体 / DAO / 数据库 / 迁移
│   │   │   ├── repository/            # Repository 接口与实现
│   │   │   ├── settings/              # Protobuf + DataStore 设置
│   │   │   ├── flags/                 # MMKV 轻量开关
│   │   │   ├── backup/ snap/ share/   # 备份 / 快照 / 分享导入
│   │   ├── ui/
│   │   │   ├── theme/ navigation/     # 主题 / 类型安全导航
│   │   │   ├── memory/ settings/ ...  # 各功能页面
│   │   ├── aiframework/
│   │   │   ├── llm/                   # 三风格 LLM 客户端、请求/响应编解码
│   │   │   ├── agent/ tools/          # Agent 运行时、AppFunctions
│   │   │   ├── mcp/ persona/          # MCP 配置/资源目录/工具适配、提示词规则
│   │   ├── notification/              # 提醒调度、通知出口、通知监听
│   │   └── worker/                    # WorkManager Worker 与调度
│   ├── proto/app_settings.proto       # 设置结构定义
│   └── res/
└── settings.gradle
```

## 动效架构

全站空间量（缩放 / 位移 / 圆角）统一走**同一颗物理弹簧**，参数与 iOS 端
`ios/DiaryMotion/Sources/DiaryMotion/MotionSpec.swift` 逐项对齐：

| 项 | 值 | 说明 |
| --- | --- | --- |
| `dampingRatio` | `0.8` | 约 1.5% 过冲，落点有确认感但不「硬」 |
| `stiffness` | `200` | ω₀ = √200 ≈ 14.14 rad/s，收敛到 1% ≈ 0.29s（视觉约 0.45s） |
| 帧率 | 120fps 底线 / 120Hz 自然跑满 | 弹簧跑屏幕刷新率，不锁帧 |

核心文件：

- `ui/motion/MotionSpec.kt` —— 弹簧 / 曲线 / 几何常量唯一来源。`iosSpring()` 是通用入口，
  `pageSpring` / `cardExpandSpring` / `cardExitSpring` / `backdropSinkSpring` /
  `bottomBarSpring` / `predictiveCancelSpring` 全部委托它（同一条曲线保证手感一致）。
- `ui/motion/MotionSpring.kt` —— **跟手 + 速度交接**。`settleTo(target, velocity, spec)` 把
  手势末帧速度塞进 `animateTo` 的 `initialVelocity`，对应 iOS 的
  `continueAnimation(withTimingParameters:velocity:)`；`rememberDragDismissModifier`
  实现「静止 → 跟手（snapTo 1:1）→ 弹簧收敛（带初速度）」三段式，只从顶部头部区域起手
  以避开内层 `verticalScroll`。
- `ui/HyperosMotion.kt` —— `sgContainerTransform` 做卡片→全屏的非等比展开：
  X/Y 各自按卡片相对整层比例取样（`containerStartReach`），锚点用
  `ux = left / (width - cardWidth)` 反解，**起点与卡片逐像素重合**，因此不需要位移补偿。
  进度分两段：`GEOM_SHARE = 0.42` 前只做几何形变（内容 alpha = 0），之后内容显影
  （`containerContentAlpha`），整屏真实背景再晚一步（`containerBackdropAlpha`）。
- `ui/motion/CornerLadder.kt` —— 圆角预建离散阶梯查表，避免绘制期每帧
  `RoundedCornerShape(...)` 分配 + RenderNode outline 重建。
- `ui/HighRefreshRate.kt` —— `FrameRateBoost` 在动画/跟手期间请求高帧率，结束后归还，
  避免 LTPO 把纯 scale/alpha 判成低负载停在 60Hz。

「减少动态效果」（`reduced_motion_enabled`）与「使用系统转场 / 强制系统转场」在
设置 → 个性化 → 动效 里，开关由 `core/motion/MotionPrefs`（MMKV + StateFlow）持有。

## 适配说明

### 小米 15 全面屏 / 返回手势

- `WindowCompat.setDecorFitsSystemWindows(window, false)` 实现全面屏适配
- `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES` 适配刘海屏 / 打孔屏
- 状态栏与导航栏图标随主题深浅自动切换
- 支持 Android 13+ 预测性返回手势，手势区域透明

### 小米超级岛接入

通过 Android Widget 机制接入 HyperOS 超级岛（`SuperIslandWidget` / 桌面标准 Widget），显示最新记忆标题与摘要，支持快速创建、打开列表、自动刷新。长按桌面空白处 → 添加小部件 → 搜索「拾光」即可添加。

## 数据迁移与兼容性

- **数据库**：Room 按表名管理 schema，DB 名 `shiguang.db` 与表名保持不变，覆盖安装后用户数据零丢失。首次建库会从历史 JSON 一次性导入。
- **设置**：首次启动把旧 SharedPreferences（`agentdai_settings` 等）全量迁入 Protobuf / MMKV，旧 SP 保留不删，敏感值与开关落 MMKV。
- **LLM 配置**：UI 设置页仍以 SP 为写入源，`AppContainer` 以 SP 为运行时真源、Protobuf 作回退，保证 UI 对话与后台 Worker 配置一致。

## 测试

```bash
./gradlew :app:testDebugUnitTest   # JVM 单元测试（LLM 协议契约 / 摘要解析等）
```

首次运行需联网拉取 WorkManager 的传递依赖，之后可加 `--offline`。

## 注意事项

- 应用身份为 `com.diary.app`，数据随应用目录存储；卸载应用会清除所有记忆，请先备份。
- 关键构建约束：Kotlin / Compose Compiler / KSP 统一锁 2.3.0（KSP 上限），勿单独升级 Kotlin；`kotlinOptions` 中的 `-Xskip-metadata-version-check` 用于兼容由 Kotlin 2.4 编译的 backdrop 依赖，不可随意移除。
- MCP SDK 在 app 内保持 0.14.0（与 Ktor 3.4.3 配套），升级需同步验证 Streamable HTTP 的握手与 202 空响应行为。
