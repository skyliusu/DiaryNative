---
feature: 设置页纯白简洁化 + 个性化入口合并
status: delivered
updated: 2026-11-17
source: 3.12.8 versionCode 48
---

# 设置页纯白简洁化 + 个性化入口合并

## Report

用户要求：把设置里的「个性化」三个设置并成一个选项，UI 改成纯白为底色的简洁设置。
用 `ask_user_question` 确认「三个设置」指代后，用户选择「两者都做」：

1. 设置主页的多个外观入口（深色模式 / 液态玻璃 / 高斯模糊 / 莫奈取色）合并为**一个「个性化」入口**；
2. 个性化页里的三个材质开关合并为**一个「材质与取色」总开关**；
3. 全部设置子页改为**纯白底色 + 无卡片 + 发丝线分隔**的简洁风格。

## Design

### 1. 单个入口（`MemorySettingsScreen.kt`）

改组结构为四组：

- 偏好配置：AI 功能 / 隐私记忆 / 工具箱
- 外观：唯一一行 `SettingsLinkRow("个性化", subtitle = "深色模式、材质与取色、记忆背景、记忆布局、底栏与图标")`
- 数据管理
- 其他

删除了折叠式 `themeExpanded` 与 `DarkModeRow()`（深色模式移进个性化页）。

### 2. 总开关（`AppearancePrefs.kt` + `PersonalizationScreen.kt`）

底层四个 SharedPreferences 键保持不变（`SgTheme` 仍按单项键监听刷新）：

| 键 | 含义 |
| --- | --- |
| `dark_mode` | 深色模式 |
| `glass_effect_enabled` | 液态玻璃 |
| `gaussian_blur_enabled` | 高斯模糊 |
| `monet_color_enabled` | 莫奈取色 |

新增聚合读写：

```kotlin
fun materialEffectsEnabled(context: Context, monetAvailable: Boolean): Boolean =
    glassEnabled(context) && blurEnabled(context) && (!monetAvailable || monetEnabled(context))

fun setMaterialEffects(context: Context, enabled: Boolean, monetAvailable: Boolean) {
    setGlassEnabled(context, enabled)
    setBlurEnabled(context, enabled)
    setMonetEnabled(context, enabled && monetAvailable)
}
```

`materialEffectsEnabled` 要求**全部打开**才算开启，避免历史数据里出现「只开了一半」时开关显示与实际材质不一致。`monetAvailable`（Build.VERSION ≥ 31 且系统支持动态取色）为 false 时，莫奈取色不参与判定，也不写入。

个性化页开关副标题随系统能力变化：

- 支持：`液态玻璃 + 高斯模糊 + 莫奈取色，一次全开或全关`
- 不支持：`液态玻璃 + 高斯模糊；莫奈取色需 Android 12 及以上`

### 3. 纯白简洁骨架（`SettingsScaffold.kt`）

这个文件被 7 个设置子页共用，改它等于改全部设置页。

| 元素 | 改前 | 改后 |
| --- | --- | --- |
| 页面底色 | `colors.bg`（浅灰） | `Color.White`（浅色）/ `colors.bg`（深色） |
| 顶栏 | 44dp 白底描边圆钮 + 居中标题 | 40dp 无底色返回钮 + 左对齐 `TitleLarge` |
| 分组容器 | 白卡 + 1dp 描边 + 大圆角 | 无容器，仅发丝线分隔 |
| 行左侧内距 | 16dp | 2dp（与小节标题对齐） |
| `SettingsInfoCard` | 灰底 + 描边 | 灰底（`surfaceVariant` 60%），无描边 |
| 小节标题 | 总是渲染 | `title.isNotBlank()` 才渲染 |

### 4. 去橙化

设置页与其子页里所有强调色元素改为中性灰阶，避免纯白纸面上出现品牌橙噪点：

- `BottomBarPreview`：去掉描边，底色 `surfaceVariant` 60%，内层胶囊 `surface`
- `TabTile` 选中态：`accentSoft` + `accent` 描边 → `surfaceVariant` 底 + `onSurface` 35% 描边
- 背景选择器：选中描边 `accent` → `onSurface`，角标 `accent`/`onAccent` → `onSurface`/`surface`
- AI 设置页配置状态条：`accentSoft`/`accent` → `surfaceVariant` 60% / `onSurface`，无描边

### 5. 统一到共用骨架

`AiSettingsScreen.kt` 原本自绘顶栏与滚动列，改为 `SettingsScaffold("AI 功能", onBack)`；私有 `SettingsSection` 退化为 `SettingsGroup` 的委托。`HelpScreen.kt` 的 FAQ 行内距一并由 16dp 改 2dp。

## Verification

- `:app:compileDebugKotlin` → `COMPILE_OK`
- `:app:testDebugUnitTest` → tests=112 skipped=0 failures=0 errors=0
- `:app:assembleRelease` → `BUILD_OK`
- `apksigner verify` → `VERIFY_OK`，`shiguang-3.12.8.apk` 14,457,076 字节
- **未在真机验证**（无设备/模拟器连接）

## Notes

- 深色模式下页面底色仍是 `colors.bg`，纯白仅作用于浅色模式。
- 四个旧 SharedPreferences 键未改名，旧版本升级后用户原有开关状态会被 `materialEffectsEnabled` 折算成一个总开关显示（三项全开才为开）。
- `DataManagementScreen.kt` / `AboutScreen.kt` / `PrivacySettingsScreen.kt` 已在 3.12.8 一并走共用骨架，无残留 16dp 行内距（`PrivacySettingsScreen.kt` 的 20dp 属于 PIN 输入弹层，不在设置行体系内）。
- 记忆数据页、时间轴、回收站等非设置页未改动。
