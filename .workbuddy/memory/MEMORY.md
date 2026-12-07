# 拾光 / 记忆助手（DiaryNative）项目笔记

## 构建环境（本机已就绪，2026-10-27 验证可打包）
- **JDK 21**：`C:/Users/Administrator/Java/jdk21`（Microsoft OpenJDK 21.0.6），Gradle 运行用。
- **JDK 17**：`C:/Users/Administrator/Java/jdk17`（17.0.14），项目编译 toolchain 用。
- **Android SDK**：`C:/Users/Administrator/AppData/Local/Android/Sdk`（`cmdline-tools/latest`、`platforms/android-36`、`build-tools/36.0.0`、`platform-tools`）。
- **Gradle 8.11.1**：`C:/Users/Administrator/gradle-8.11.1/bin/gradle.bat`（手动下载解压，不用 wrapper，避免其不可续传下载失败）。
- `gradle.properties`：`org.gradle.java.home=.../jdk21`、`org.gradle.java.installations.paths=.../jdk17,.../jdk21`；`local.properties`：`sdk.dir=C:\\Users\\Administrator\\AppData\\Local\\Android\\Sdk`。

## 打包命令（代理端口每次会变，必须现取）
```bash
cd /c/Users/Administrator/Desktop/DiaryNative
export JAVA_HOME=/c/Users/Administrator/Java/jdk21
export PATH="$JAVA_HOME/bin:$PATH"
P="${HTTPS_PROXY#*//}"; PH="${P%:*}"; PP="${P##*:}"; PP="${PP%%/*}"
/c/Users/Administrator/gradle-8.11.1/bin/gradle.bat --no-daemon --console=plain \
  -Dhttp.proxyHost="$PH" -Dhttp.proxyPort="$PP" -Dhttps.proxyHost="$PH" -Dhttps.proxyPort="$PP" \
  assembleDebug
```
产物：`app/build/outputs/apk/debug/app-debug.apk`（debug 签名，可直接装机；Release 需自配签名）。

## 本机网络绕坑（重要，复用价值高）
- 代理走 `HTTPS_PROXY`（`http://127.0.0.1:<随机端口>`），**端口每次调用会变**；Java/Gradle 需用 `-Dhttps.proxyHost/Port` 或 `_JAVA_OPTIONS` 显式传入。
- **大文件下载会被代理中途截断**：必须用 `curl -sL -C -` 断点续传循环，并以 `unzip -t` 校验完整性（不能只靠 Content-Length，重定向链常取不到）。
- `download.java.net` 的 GET 被屏蔽；Adoptium 的 GitHub release 资源也被屏蔽（HEAD 通、GET 断）。**JDK 改从 Microsoft `https://aka.ms/download-jdk/microsoft-jdk-*-windows-x64.zip` 下载**（最终落到 download.visualstudio.microsoft.com，可通）。
- `sdkmanager` 走 Java TLS 会报 **"Remote host terminated the handshake"**（Java 对代理的 TLS 握手问题）。**解决办法：用 curl 从 `https://dl.google.com/android/repository/` 直接下包再解压**：
  - `platform-36_r02.zip` → 解压后放到 `platforms/android-36`
  - `build-tools_r36_windows.zip` → 放到 `build-tools/36.0.0`
  - `platform-tools_r37.0.1-win.zip` → 放到 `platform-tools`
  - 包名清单可从 `repository2-3.xml` 里 grep。
- Maven 依赖：`maven.aliyun.com` 镜像可通（项目 settings.gradle 已配置），google()/mavenCentral() 也可通。
- 后台任务在新一轮对话开始时可能被回收；长时间的安装/构建要尽量在**同一轮内**用阻塞式等待完成。

## 架构要点（视频版改造后）
- 入口 `MainActivity.MainShell()`：悬浮胶囊底栏 `MemoryBottomBar`（记忆/分组/提醒事项 + ✦对话 + +新建），叠加层导航 chatOpen/newMemoryOpen/settingsOpen/aiSettingsOpen。
- 数据层：`memories` 表 v1→v2 迁移新增 category/groupId/reminderAt/realtime/archived 列 + `memory_groups` 表；`MemoryRepository`/`GroupRepository` 提供记忆与分组读写。
- 主题 `ShiGuangTheme` 已改为 MIUIx「小米橙」风格：浅灰底 + 纯白卡片 + 橙强调色，`shiGuangPalette()` 是唯一色源；品牌渐变 `brandBarBrush` = 橙→深橙。
- 旧三页签（对话/时光/设置）代码已于 2026-10-28 晚连同 `assistant/` 包一并删除，**不要再去补这批文件**。
- 现行 UI 全部集中在 `ui/memory/`（Home / Groups / Reminders / Chat / Settings / AiSettings / NewMemorySheet）+ `ui/MemoryChrome.kt` 的悬浮胶囊底栏。

## 2026-10-28 功能完善（Room 为唯一数据源）
- 对话：`data/MemoryContext.kt` 的 `MemoryContextBuilder` 按「关键词 2-gram + 时效 + 提醒」检索 Room 记忆，拼进系统提示词；`ChatUiState.scope`（`MemoryScope`）支持 全部/指定分组/指定记忆，「检索范围」弹层已真正生效。
- 提醒：新增 `reminder/ReminderScheduler|ReminderReceiver|BootReceiver`；AlarmManager 精确排程（无权限自动降级）、通知渠道、开机/升级重建；创建/编辑/归档/删除/清除都会取消或重排。
- 分组：编辑器可选分组（`groupId`）；`MemoryViewModel.groupFilter` 按组筛选；分组页点击进入组内记忆，卡片可改名/删除。
- 其他：修复「全选」；`realtime` 置顶 + 徽标；图片改 `ui/ImageDecode.kt` 采样解码（IO 线程）；Agent `memory_*` 工具、`AgentEnvironment` 计数、分享归档（`SharedImageIngest` 双写）均改为 Room。
- 待办：`ChatViewModel.saveChatAsMemory()` 仍写 AgentStore（新 UI 未使用该入口）；`HistoryViewModel` 已随旧 UI 一并删除。

## 2026-10-28 清理无用功能（源码 66 → 50 文件，APK 20.4MB → 19M）
**方法（可复用）**：写成了一次性脚本 `.workbuddy/audit_deadcode.py`，做「入口 → 图遍历」可达性分析，
但**脚本会误报**，必须再用 grep 按符号逐个复核，最后**以编译器为准**。
```bash
python .workbuddy/audit_deadcode.py     # 输出「可达 / 不可达」文件清单
```
**已知脚本误报（别删！）**：`AppDatabase` / `MemoryCodec` / `LegacyJsonImporter` ——
三者构成旧 JSON 迁移链（`AppDatabase` 建库时调 `LegacyJsonImporter.runOnce`），真引用 25+ 处。
原因是脚本的符号→声明文件解析不精确，grep 才是准的。

已删除：UI 兼容层契约 `AppUi`/`SgAppUi`（`LocalAppUi` 只被注入不被消费）、旧三页签
（`HistoryScreen`/`HistoryViewModel`/`SettingsScreen`/`AppNavigation`）、整个 `assistant/` 包、
`SnapMemoryScreen`、`AsyncBitmap`（被 `ImageDecode` 取代）、`PermissionsHelper`、
损坏且零引用的 `MiuiDesign.kt`。

**保留判断依据（重要）**：`snap/` 包虽无浏览 UI，但 `SnapSearch(snaps)` 注册在 `BuiltInTools.all()`，
是 Agent 真实可用的检索工具，且是 Manifest 里的无障碍服务 —— **不要当作死代码删**。

## 图片链路结论（决定了能否去掉存储权限）
相册走 `PickMultipleVisualMedia`，分享走 intent；两者都经
`ContentResolver.openInputStream` 复制到 app 私有目录
（`AgentStore.importChatImage` → filesDir/chat_images，`SharedImageIngest.writeStaged` → cacheDir/shared_staging），
显示只读私有路径（`ui/ImageDecode.kt`）。因此**无需** `READ_MEDIA_IMAGES` / `READ_EXTERNAL_STORAGE`，
连同零使用的 `RECORD_AUDIO` 与 `<queries>` 语音识别块已一并移除。

## 动效约定（2026-11-02 更新）
- **弹簧全部临界阻尼**（damping 1.0），不做回弹；转场曲线 `easingEmphasized / easingDecelerate / easingAccelerate` 都在 `SgMotion`。
- **点击原点**：根容器 `Modifier.sgRecordTapOrigin`（`PointerEventPass.Initial`）记录最近按下点；弹层用 `Modifier.sgContainerTransform`，显式 `transformOrigin`，禁止再用「默认中心锚点 + 左上角平移」的混搭写法。
- **全屏浮层**（设置 / 对话 / 历史）统一 `SgAnimatedPage`（单 graphicsLayer，alpha + 位移 + 缩放）；顶栏菜单统一 `SgOverflowMenu`。
- **120Hz 性能铁律**：动画值只在 `graphicsLayer` / `drawBehind` / `Canvas` 绘制阶段读，禁止 `by animateFloat` 直接读进组合；装饰渐变量化 30fps；整页转场只允许一层；弹层背景用颜色 alpha，不用整层 alpha；首次打开先等两帧再启动动画。
- 细节与验证见 `docs/compose/spec/hyperos-motion-origin.md`、`docs/compose/spec/hyperos-120fps.md`。

## AI 标题（2026-11-04）
- 新建/编辑表单顶部「标题」+「AI 生成 / AI 重写」；`MemoryViewModel.generateMemoryTitle` 结合正文+图片，清理后填 40 字内。
- `addMemory / updateMemory` 新增 `title` 参数；空标题回退正文首行/分类/当前标题。
- 说明 `docs/compose/spec/ai-title.md`。

## 回收站 / 时间轴 / 小组件（2026-11-04）
- 回收站：`MemoryEntity.deletedAt` + Room 4→5；所有正常查询排除软删除；`TrashUndoBus` 进程级 5 秒撤销；`TrashScreen` 30 天、隐私 PIN 锁定、彻底删除清图片；启动自动清理过期。
- 时间轴：`TimelineScreen` 年度回顾 + 那年今日 + 按月分组；只显示非 privacy、未归档、未删除；详情复用容器变换。
- 小组件/快捷方式：`MemoryWidgetProvider` 2×2 + 静态 `shortcuts.xml` 四项；MainActivity `pendingAction` / `ACTION_*` 消费；Widget 不查库。
- 详情：`docs/compose/spec/recycle-timeline-widget.md`。

## 设置精简（2026-11-04）
- 设置中心移除「通知记忆 / 快捷功能 / 辅助功能」三个入口与对应页面、路由、返回栈；偏好配置只剩 AI 功能 / 隐私记忆。
- `AndroidManifest.xml` 同时移除 `NotificationMemoryService`（通知监听）和 `SnapMemoryService`（无障碍截屏）的 service 声明，避免入口没了后台还在跑。
- 屏幕文件已删除；两个 Service 源码与既有数据保留。说明 `docs/compose/spec/settings-cleanup.md`。

## 弹层与隐私入口（2026-11-03 / 2026-11-04）
- 弹层统一 25dp：`SgShape.popup`（对话框/菜单/检索范围）+ 底部弹层顶角 25 + 容器变换 25；聊天输入条 28dp 不是弹层。
- 隐私记忆：记忆页下拉 72dp → 160ms 停稳 → PIN/生物识别 → **独立 `PrivacyMemoryScreen`**；普通记忆页始终排除 privacy，不再有提示文案 / 收起条 / 下拉提示设置。
- 隐私页数据 `MemoryViewModel.privacyMemories`（active + archived 的 privacy，已归档卡片带「已归档」）；返回即退出，隐私关闭 / 清 PIN 自动退出。
- 下拉状态在 `PrivacyPullState`，offset 只在 `PrivacyPullIndicator` 的 `graphicsLayer` 读，避免整页每帧重组。

## 自绘图标（2026-11-03）
- 应用内图标全部为 `ui/SgIcons.kt` 自绘（39 枚，24×24，1.8px 描边，圆角端点），`material-icons-extended` 已移除。
- 新增图标必须加进 `SgIcons`；不要再引入 `Icons.*`。总览图 `docs/mockups/sg-icons.png`，规范 `docs/compose/spec/custom-icons.md`。
- **`PathBuilder` 用 `curveTo` / `quadTo`**（不是 `cubicTo` / `quadraticBezierTo`）。

## 记忆详情页（2026-11-03）
- 点卡片进入阅读态 `MemoryDetailScreen`（标题 / 时间 / 原始输入 / 图片 / 提醒），编辑从右上角「更多」进 `NewMemorySheet`。
- 更多菜单：编辑 / 分享为图片（PixelCopy + FileProvider）/ 深度解析（AiAgent）/ 实时 / 提醒 / 归档 / 隐私 / 删除。
- `MemoryDetailActivity`（ITGSA）与 `MainActivity` 降级共用该页；深链也开详情。
- 图片删除：表单加载 `distinct()` + `filterNot` 删全部同路径；大图查看器可删。详见 `docs/compose/spec/memory-detail-page.md`。

## AI 对话图片（2026-11-03）
- 输入条左侧「+ 添加图片」→ Photo Picker（最多 9 张），复用 `ChatViewModel.attachImages`；草稿为缩略图队列（处理中/失败重试/移除）。
- 纯图片可发送；`ChatBubble` 显示 76dp 缩略图，点开 `SgImageViewer`。
- `attachImages` 的探测在 IO 线程，避免多选卡输入条。
- **图片识别**：普通模式直接带图请求；Agent 模式先用 `describeImages()` 视觉预识别把描述拼进 goal。
  纯图消息自动补 text part；草稿未 READY 时禁用发送。纯文本模型（deepseek-chat 等）会在附件时提示换视觉模型。
- **`ChatViewModel.toasts` 必须在对话页 collect**（之前漏了，图片处理中/模型不支持等提示全被静默丢弃）。

## 记忆布局（2026-11-02）
- 首页支持列表 / 瀑布流切换：顶栏「布局」图标 + 个性化开关；偏好 `waterfall_layout`（默认列表），`observeWaterfallLayout` 实时同步。
- 瀑布流：`LazyVerticalStaggeredGrid` 手机 2 列 / ≥600dp 3 列；`MemoryCard(compact=true)` 紧凑卡片（首图封面、`M/d`、8 行正文）。
- 新增顶栏动作后，`MemoryPageScaffold` 标题用 `weight(1f)` + 省略，避免窄屏挤压图标。

## 本仓库 git 当前不可用（待处理）
`.gitattributes` 把 `*.png` / `*.apk` 声明为 LFS，但本机没装 git-lfs，
任何 `git status` / `commit` 都会报 `clean filter 'lfs' failed`。
解法二选一：安装 git-lfs；或移除 lfs filter 配置。**动之前要先问用户。**

## ⚠️ 写文件工具的已知翻车模式（务必遵守）
- 用 `Write` **整体覆写**过大的已有文件（尤其是 `ShiGuangTheme.kt` / `ShiGuangDesign.kt`）时，
  曾出现内容被污染、混入无意义外文 token、甚至丢内容的情况。
  → 改文件一律优先用 **Edit 做定点小改**；确需整体重写时先 `git show HEAD:<file>` 取原文，再改完立刻 `Read` 复核。
- 长 bash 命令里若夹带大段自然语言文本，会在执行时被串扰成乱码并误执行。
  → 命令要短、纯 ASCI／参数明确，别在命令里塞散文。

## 金标联盟公平运行内存（2026-11-07）
- 新增 `com.diary.app.fairmemory` 包 + `DiaryApplication`（Manifest `android:name`）：
  动态注册 `itgsa.intent.action.TRIM/KILL`（RECEIVER_EXPORTED + HandlerThread），
  用广播里的 `callback` IBinder 以 `FIRST_CALL_TRANSACTION` 回执，3 秒内完成，
  独立看门狗 2.5s 兜底。**别把 DiaryApplication 当成已回退的 OCR 预热删掉**。
- TRIM 分级释放缩略图缓存；KILL 同步 `commit()` 落现场数据；标准 `onTrimMemory` 兼容兜底。
- 缓存上限按 memoryClass/lowRam 动态 2/4/6/8MB；现场数据只存文本（新建草稿 / 对话输入 / 路由），
  冷启动 `SceneRestore` 接续一次。详情 `docs/compose/spec/itgsa-fair-memory.md`。
- 自查：dex 里能搜到 `itgsa.intent.action.TRIM` / `KILL` 即视为已接入。依赖与权限零新增。

## MCP 服务项目 `mcp-server/`（2026-11-07，已嵌套）
- 已通过外层 `settings.gradle` 的 `includeBuild('mcp-server') { name = 'mcp-server' }`
  作为**复合构建**纳入拾光；自带 settings.gradle.kts / wrapper，仍可独立构建。
  Android 内那套手写 HTTP MCP 服务没有改动，别混淆。
- 用复合构建而非普通子模块的原因：Android 侧 Kotlin 被 KSP/Compose 锁在 2.3.0，
  MCP SDK 0.16.0 由 Kotlin 2.4.21 编译，直接 `include ':mcp-server'` 会元数据冲突。
- 根 `gradle packageAll` 一次打出 release APK + MCP fat jar 到 `dist/`；
  `scripts/package-all.sh` / `.bat` 额外做 v2/v3 签名，产物 `dist/shiguang-release.apk` 可装机。
- 官方 `io.modelcontextprotocol:kotlin-sdk-server:0.16.0` + Kotlin 2.4.21 + Ktor 3.6.0 + JDK 17；
  **不要套用 0.4/0.5 旧教程 API**：新包名 `...sdk.server.*` / `...sdk.types.*`，
  `server.createSession(transport)`（不是 connect）、`instructionsProvider`、`System.in.asSource()`。
- 协议全交 SDK，业务只有配置解析 / 工具 / 资源 / 日志 / 优雅关闭；stdio 日志一律 stderr。
- 验证：`gradle clean build fatJar`（15 测试）、`scripts/verify.mjs`（stdio）、
  `scripts/verify-http.mjs`（HTTP）三套都通过；Node 脚本需 `MCP_JAVA` 指向本机 java.exe。
- 详情 `mcp-server/README.md`。
