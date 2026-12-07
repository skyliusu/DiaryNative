---
feature: 设置页二级导航 + 主题色 / 应用图标 / 通知记忆 / 排序 / 更新 / 协议 等子页
status: delivered
updated: 2026-11-21
source: 3.16.8 versionCode 81
---

# 设置页分层重构（对齐「大狗记」的设置结构）

## Report

3.15.8 把设置页改成了「居中标题 + 白色分组卡片」，但内容仍只有六行入口，
大量能力（主题色、应用图标、通知记忆、排序、更新、调试、协议）**没有可进入的界面**。
本轮按用户给出的 `com.mt.pronto` 反编译结构，把设置做成**二级导航**：
首页按用途分六组，每组里的行进入各自的子页。所有开关都落到真实的偏好键，
排序会真正影响首页/底栏顺序，图标切换会真正改系统桌面图标。

## Design

### 首页结构（`MemorySettingsScreen.kt`）

| 分组 | 行 |
| --- | --- |
| 显示与主题 | 显示与主题 · 主题色 · 应用图标 |
| AI 与 MCP | AI 功能 |
| 记忆能力 | 通知记忆 · 隐私记忆 · 分组排序 · 底栏排序 |
| 数据 | 备份与迁移 · 存储空间清理 · 设备迁移 |
| 系统 | 更新设置 · 更新日志 · 调试设置 · 高级功能 · 快捷功能 |
| 关于 | 帮助与反馈 · 用户协议 · 隐私政策 · 关于拾光 · 恢复默认设置（红字） |

所有行都是 3.15.8 的样式：无图标、无副标题、`BodyLarge + SemiBold` 加粗单行 + 右箭头。

### 新增子页（`SettingsPages.kt`）

| 页面 | 关键行为 |
| --- | --- |
| `ThemeColorScreen` | 六套强调色（拾光橙/天青蓝/豆沙绿/藕荷紫/绯粉/石墨灰），选中写 `SettingsPrefs.themeColor`，`SgTheme` 监听后重建调色板立即生效 |
| `AppIconScreen` | 默认 / 玻璃 / 单色三风格，切换走 `AppIconSwitcher.apply`（activity-alias + `setComponentEnabledSetting`） |
| `NotificationMemoryScreen` | 通知记忆总开关、独立空间、关键词过滤（复用 `AgentPrefs` 既有键） |
| `GroupOrderScreen` | 读 `MemoryViewModel.groups`，上移/下移写 `SettingsPrefs.groupOrder` |
| `TabOrderScreen` | 底栏三个页签排序，写 `AgentPrefs.bottomBarTabs`（与个性化页同源） |
| `QuickFeaturesScreen` | 勾选首页露出哪些快捷入口，写 `SettingsPrefs.quickFeatures` |
| `UpdateSettingsScreen` | 检查更新（当前版本号取自 `BuildConfig.VERSION_NAME`）、更新提醒、Beta 通道 |
| `ChangelogScreen` | 3.13 → 3.16 分版本日志 |
| `DebugSettingsScreen` | 布局边界、崩溃日志 |
| `AdvancedScreen` | 高级功能总开关 |
| `DeviceMigrationScreen` | 换机四步说明 + 直达「备份与迁移」 |
| `PrivacyPolicyScreen` / `UserAgreementScreen` | 共用私有 `LegalScreen(title, sections)` 渲染分节正文 |

### 主题色实现（`ShiGuangTheme.kt`）

新增 `shiGuangPaletteWithThemeColor(base, themeColor, dark)`：只覆盖
`accent / onAccent / accentText / accentSoft / brandFrom / brandTo / accentGradient / bubbleGradient`，
底色（`bg`/`surface`/`onSurface` 等）保持不变——避免彩色底衬影响阅读。
`SgTheme` 里 `colors` 改为 `remember(dark, monet, themeColor, context)`；
**莫奈取色优先**：开启莫奈时直接用系统调色板，不再套主题色。

### 应用图标（`AppIconSwitcher.kt` + manifest）

- 三个 `activity-alias` 指向同一个 `MainActivity`：`.LauncherDefault`（enabled）、`.LauncherGlass`、`.LauncherMono`（disabled）。
- `MainActivity` 自身的 LAUNCHER intent-filter 被移除（否则桌面会出现两个入口），分享 / 快捷方式 intent-filter 保留。
- 新资源：`mipmap-anydpi-v26/ic_launcher_{glass,mono}.xml` + `drawable/ic_launcher_glass_{background,foreground}.xml`（渐变底 + 半透明白便签 + 顶部弧形高光）+ `ic_launcher_mono_background.xml`。
- `AppIconSwitcher.apply(context, key)` 只启用目标 alias、禁用另两个，用 `DONT_KILL_APP` 不重启进程。
- `MainActivity.onCreate` 里补一次 `AppIconSwitcher.apply(context, SettingsPrefs.appIcon(context))`，覆盖安装/清数据后系统 alias 状态可能与偏好不一致。

### 自动备份频率（`BackupManager.kt` + `BackupToolScreen.kt`）

`autoBackupOnLaunch` 原先把间隔写死 24 小时。现在：
- 间隔取 `SettingsPrefs.autoBackupIntervalMs(context)`（off=0 / daily=24h / weekly=7d），为 0 直接返回；
- 新增「仅充电时上传」，用 `BatteryManager.isCharging` 判断，拿不到状态时按未充电处理；
- 备份页在「自动上传」开关下展开 `SgSegmentedControl` 频率选择 + 仅充电开关。

### 其他接线

- `SettingsDivider()` 读 `SettingsPrefs.dividerVisible`，可在系统分组里关掉所有分隔线。
- `PersonalizationScreen` 的「主题图标」假徽标改成「应用图标 · 当前使用：X →」，点击进入 `AppIconScreen`。
- `MemoryHomeScreen` 顶栏搜索与「时间轴」菜单项受 `SettingsPrefs.quickFeatures` 控制。
- `HelpScreen` 里 3 条过时 FAQ（提「工具箱」「工具箱 → 文档扫描」）已改写为时间轴/回收站/底栏排序/主题色/通知记忆。

## Verification

- `:app:compileDebugKotlin` → `COMPILE_OK`
- `:app:testDebugUnitTest` → `tests=112 skipped=0 failures=0 errors=0`
- `:app:assembleRelease` + zipalign + apksigner → `ZALIGN_OK` / `SIGN_OK` / `VERIFY_OK`
- 产物：`app/build/outputs/apk/release/shiguang-3.16.0.apk`（16,243,899 字节）
- **未在真机验证**：无设备/模拟器，以上仅为编译与单测结果。

## Notes

- 图标切换依赖 `activity-alias`，桌面缓存刷新时机不可控，因此设置页文案明确写出「可能需要重新添加图标」。
- 主题色目前只作用于强调色；若以后要连卡片描边一起换，扩展 `shiGuangPaletteWithThemeColor` 即可。
- 「更新设置」里的检查更新是本地占位（拾光没有服务端版本接口），文案已如实写成"目前最新版本"。

## 3.16.1 · 去掉存储空间清理 / 设备迁移 / 调试设置 / 高级功能

用户要求精简设置项，四个入口连同子页一起移除：

| 去掉的项 | 原位置 | 连带删除 |
| --- | --- | --- |
| 存储空间清理 | 数据 | `DataManagementScreen.kt` 整页；`MainActivity` 的 `dataManagementOpen` 状态与 `SgAnimatedPage` |
| 设备迁移 | 数据 | `SettingsPages.kt` 的 `DeviceMigrationScreen` |
| 调试设置 | 系统 | `SettingsPages.kt` 的 `DebugSettingsScreen`；`SettingsPrefs.debugUiBounds`/`crashLog` 及两个 key、`reset()` 里的 remove |
| 高级功能 | 系统 | `SettingsPages.kt` 的 `AdvancedScreen`；`SettingsPrefs.advancedEnabled` 及 key、`reset()` 里的 remove |

**没有一起丢掉的东西**：

- 「数据管理」页里的**未加密 JSON 导出 / 导入**搬到了「备份与迁移」页底部，新文件
  `app/src/main/java/com/diary/app/ui/memory/DataTransfer.kt`（`exportMemoriesJson` / `importMemoriesJson`，
  两者都是 `internal suspend`）。理由是加密备份密码丢失或要迁到别的工具时，明文导出是唯一退路；
  它在备份页明确标注「不含图片、不加密，换机恢复请用上面的加密备份」。
- 「清空已归档记忆 / 清理图片缓存」随该页一起移除：清空归档在首页右上菜单 →「已归档记忆」→「清空已归档」仍可用，
  故未额外保留入口。
- 设置首页现在四个分组：显示与主题（3 行）、AI 与 MCP（1 行）、记忆能力（4 行）、数据（1 行）、系统（2 行）、关于（5 行）。

验证：`COMPILE_OK`、`tests=112 skipped=0 failures=0 errors=0`、`ZALIGN_OK`/`SIGN_OK`/`VERIFY_OK`，
产物 `app/build/outputs/apk/release/shiguang-3.16.1.apk`（16,227,515 字节）。未在真机验证。

## 3.16.2 · 修复页面返回栈（子页返回父页）

用户反馈「备份页面退回会退回到首页」。根因是设置页打开备份时把父页一起关掉了：

- `MainActivity.kt` 的 `onOpenBackup` 原先是 `{ settingsOpen = false; backupOpen = true }`，
  关掉了父页 `settingsOpen`，备份页返回后没有父页可回 → 直接落首页。

修法（全部在 `app/src/main/java/com/diary/app/MainActivity.kt`）：

1. `onOpenBackup` 改为 `{ backupOpen = true }`，保留 `settingsOpen` 作为父页。
2. `SgAnimatedPage` 的声明顺序即 z-order。`backupOpen` 与 `appIconOpen` 两个页面块
   移到最后一个 `aboutOpen` 之后（最高层），确保子页永远盖在父页之上——
   尤其是从「个性化」进入「应用图标」时不再被个性化页遮住。
3. `BackHandler` 的 `when` 分支里把 `backupOpen -> backupOpen = false` 从末尾
   上移到 `settingsOpen` 分支之前，保证按返回键先关子页、再退父页（系统键与页面 onBack 一致）。

其余页面（chat↔history、各设置子页→设置、timeline/trash/privacySpace→home）
原本就遵循「父页保持打开、子页声明在后」的正确模式，未改动。

验证：`COMPILE_OK`、`tests=112 skipped=0 failures=0 errors=0`、`ZALIGN_OK`/`SIGN_OK`/`VERIFY_OK`，
产物 `app/build/outputs/apk/release/shiguang-3.16.2.apk`（16,227,515 字节）。未在真机验证。

## 3.16.7 · 设置页对齐参考图：四组 + 纯白卡 + 分割线

按用户提供的参考图（mt.pronto 设置页）把设置首页排版改为四组结构，并让分组卡在浅色下为纯白：

| 组 | 行 |
| --- | --- |
| 偏好配置 | AI 功能 / 通知记忆 / 隐私记忆 / 分组排序 / 快捷功能 |
| 个性化 | 显示与主题 / 主题色 / 自定义图标 / 自定义底栏 |
| 数据管理 | 备份与迁移 |
| 其他 | 帮助与反馈 / 更新设置 / 更新日志 / 用户协议 / 隐私政策 / 关于拾光 / 恢复默认设置 |

- 卡片圆角 `SettingsCardShape` 20dp → 24dp；浅色模式下卡片与返回钮改用 `Color.White`（新增私有 `settingsCardColor()`，暗色仍用 `colors.surface`），灰底页面与白卡形成参考图那种对比。
- 分组标题左缩进从 4dp 改为 `SettingsCardInset`(16dp)，与行文字对齐。
- `SettingsDivider()` 改为只缩进左侧（`padding(start = SettingsCardInset)`），右侧通到卡片边缘，与参考图一致；分割线显隐仍受 `SettingsPrefs.dividerVisible` 控制。
- 顶栏标题字号 `TitleMedium` → `TitleLarge`。

Verification：compile 通过 / 119 单测（0 失败）/ assembleRelease 通过；`shiguang-3.16.7.apk` ZALIGN_OK / SIGN_OK / VERIFY_OK（16,686,457 字节）。**未在真机验证**。

## 3.16.8 · 五个设置子页对齐参考图（versionCode 81）

用户给出 5 张参考截图（备份与迁移 / 自定义底栏 / 自定义图标 / 显示与主题 / AI 功能），
要求「一模一样」。本轮把这 5 页全部改成与主设置页同一套视觉语言。

### 共同的视觉语言

| 元素 | 规格 |
| --- | --- |
| 顶栏 | 居中标题 `TitleLarge` + 左上 40dp 圆形返回钮 |
| 分组标题 | `Label` + `onSurfaceSecondary`，左缩进 `SettingsCardInset`（16dp） |
| 卡片 | `SuperellipseShape(24.dp)`，浅色一律纯白，无描边无阴影 |
| 卡内行 | 加粗黑标题 + 可选灰副标题；行间发丝线只缩进左侧、右端通到卡边 |
| 说明文字 | **放卡下灰字（`SettingsHint`），不再塞进卡内副标题** |

### 新增的共享组件

- `SettingsHint(text: String)`：卡下灰字说明，`Label` + `onSurfaceTertiary`，左右 16dp。
- `SettingsCheckRow(title, checked, onClick, subtitle, enabled)`：单选行，选中时右侧显示
  `colors.action` 的勾选图标（替代原先的开关）。

### 各页改动

**显示与主题（原「个性化」页）**
- 标题改「显示与主题」；`AppearancePrefs` 新增三态主题，`themeModeNames` =
  跟随系统 / 浅色模式 / 深色模式，用 `SettingsCheckRow` 呈现。
- 新增「主题颜色」行（跳到主题色页）、「顶栏模糊效果」「背景模糊效果」「显示分割线」开关，
  以及「使用系统转场动画」（置灰并注明当前设备不支持）。
- 新增「材质选择」分段控件：纯色 / 磨砂 / 玻璃。走
  `AppearancePrefs.material`，主题层据此推出 `LocalSgGlassEnabled`（纯色即关闭玻璃）
  与 `LocalSgFrosted`（磨砂＝有模糊无折射）。

**AI 功能**
- 重排为「AI 功能」（启用开关 + AI 模型管理跳转）/「体验配置」（重试、节省模式，说明放卡下灰字）/
  「实验性功能」（MCP Server）/ 红色「恢复默认」。
- 模型地址、Key、名称与对话模式搬进二级页「AI 模型管理」，标题随 `showModelConfig` 切换。

**自定义底栏**
- 新增「功能开关」组：显示提醒事项开关（等于 `MemoryPage.REMINDERS` 是否在页签里）。
- 「底栏排序」每行前置图标 + 副标题「默认启动页」，卡下两行灰字说明。

**自定义图标**
- 三个分组（经典 / 简约 / 玻璃）各一张白卡，卡内横排 88dp 真实图标预览
  （`ic_launcher` / `ic_launcher_glass` / `ic_launcher_mono`），选中右下角打勾。

**备份与迁移**
- 外壳从 `ToolChrome`（`ToolScaffold`）整体换成 `SettingsScaffold`。
- 三组：备份（备份设置折叠出自动上传频率/充电限制/范围/包含图片/密码/保存）/
  导入与导出（从文件导入、导出备份、导出纯文本、导入纯文本）/ 设备间迁移（WebDAV 折叠）。
- 备份逻辑（加解密、WebDAV 上传下载、纯文本导入导出）全部原样保留，只换外壳。

### 验证

- `:app:compileDebugKotlin` → COMPILE_OK
- `:app:testDebugUnitTest` → tests=119 skipped=0 failures=0 errors=0
- `:app:assembleRelease` → BUILD_OK，`shiguang-3.16.8.apk` 16,702,841 字节
- zipalign / apksigner → ZALIGN_OK / SIGN_OK / VERIFY_OK
- **未在真机验证**；「材质选择」的磨砂与纯色只影响玻璃绘制分支，未做运行期实测。
