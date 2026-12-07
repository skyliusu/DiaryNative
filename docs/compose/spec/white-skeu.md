---
feature: 真实液态玻璃引擎（backdrop + Shapes）+ Miuix 组件层 + 更多选项二级页
status: delivered
updated: 2026-11-21
source: 3.16.13 versionCode 86
---

# 全局纯白纸面 + 悬浮拟物图标 + 更多选项二级页

## Report

用户要求：把整个应用改成白色为底色的简洁风格，保留液态玻璃与莫奈取色，
应用内图标改为悬浮拟物风格，新建记忆的「更多选项」分离出来，
新建记忆点进去的二级页也改成白底极简。

`ask_user_question` 确认「更多选项分离」= **独立二级页面**（不是弹层、不是折叠块）。

四项落地：

1. **纯白纸面** — 浅色板 `bg` / `surface` 全部改成 `#FFFFFF`，`bgGradient` 三段全白，
   `monetPalette` 浅色分支也不再取 `system_neutral1_*` 当底色；暗色板不动。
2. **保留玻璃与莫奈** — `sgGlass` / `SgBackdrop` / `AppearancePrefs` 四个键全部未动，
   底栏、弹层、卡片仍可走真实背景采样与模糊；莫奈取色仍写 `accent*` 字段（见 Notes）。
3. **悬浮拟物图标** — 新增 `SgSkeu.kt`，把「白底 + 发丝描边」的圆钮 / 图标方块
   换成「白面 + 柔和外投影 + 顶部高光 + 底部内阴影」的浮起实体。
4. **更多选项二级页** — 新增 `MemoryOptionsScreen.kt`，承载标题 / 分类 / 分组 / 选项四组，
   新建记忆首屏只剩「写 + 图 + 更多选项 + 保存」。

## [S1] Problem

- 纯白底会让原本「靠底色反差」的卡片与圆钮彻底消失边界：`surface` 与 `bg` 同为白，
  只剩 1dp 发丝线，视觉上是「纸上画的框」，不是实体。
- 品牌橙（`accent`）与纯白纸面冲突：大面积橙色药丸 / 渐变发送键在极简白底上非常跳。
- 新建记忆表单在 3.12.7 已经把「标题 / 分类 / 分组 / 选项」收进折叠块，
  但折叠块展开后仍嵌在表单里，滚动很长、层级混乱。

## [S2] Design

### 纯白板（`app/src/main/java/com/diary/app/ui/ShiGuangTheme.kt`）

| token | 值 | 说明 |
| --- | --- | --- |
| `bg` | `#FFFFFF` | 页面底色，与卡片同色 |
| `surface` | `#FFFFFF` | 卡片 / 弹层实体面 |
| `surfaceVariant` | `#F5F6F8` | 唯一的「弱表面」，承担分层 |
| `hairline` | `#EDEEF1` | 发丝线，卡片描边 / 分隔 |
| `shadow` | `#141A1A1C` | 8% 黑（3.13.0 起 UI 已不再引用） |

层次表达顺序：**渐变 > 弱表面 > 发丝线**。纯白底上不再靠底色差，也不再靠投影。

### 拟物表面（`app/src/main/java/com/diary/app/ui/SgSkeu.kt`）

```kotlin
fun Modifier.sgSkeuSurface(
    shape: Shape = SgShape.medium,
    elevation: Dp = 6.dp,
    highlightAlpha: Float = 0.9f
): Modifier

@Composable
fun SgSkeuBadge(
    icon: ImageVector,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    tint: Color? = null,
    elevation: Dp = 5.dp
)
```

**3.13.0 起全局无阴影**，所以只剩两层叠加：

1. `background(Brush.verticalGradient(White → surfaceVariant))` — 上亮下暗的实体感；
2. `drawWithContent` 顶部 1.2dp 圆头白线（两端各内缩 `width * 0.18f`）— 高光；

外面再套 1dp 发丝描边把形状从纯白纸面上「切」出来。`elevation` 参数仅为兼容旧调用点
保留（`@Suppress("UNUSED_PARAMETER")`），**不再产生任何投影**。

> 不用经典 neumorphism 的「底色即阴影」，因为那要求底色不是纯白。这里改用
> 「白面 + 上亮下暗渐变 + 顶部高光 + 发丝线」，在 `#FFFFFF` 上仍读得出浮起实体。

### 去橙（品牌橙 → 中性深色）

| 位置 | 旧 | 新 |
| --- | --- | --- |
| `PrimaryButton` | `accentGradient` 渐变 + `onAccent` 字 | `onSurface` 实底 + `surface` 字 |
| `ToolPrimaryButton` / `ToolChip` 选中 | `accent` 底 | `onSurface` 底 |
| `SgSwitch` 开启轨道 / `SgCheckSwitch` | `accent` | `onSurface` |
| 焦点环 / 选中描边 | `accent` | `onSurface` |
| 图标容器（`ToolIconBadge` / 行内徽章） | `accentSoft` 底 + `accent` 图标 | `sgSkeuSurface` + `onSurface` 图标 |
| 标签 / 状态文字 | `accent` / `accentText` | `onSurface` / `onSurfaceSecondary` |

暗色模式下 `onSurface` 是近白、`surface` 是近黑，同一套代码自动反转。
`accent` / `accentSoft` / `accentGradient` 字段**保留未删**，莫奈取色仍写入，随时可回退。

### 更多选项二级页（`app/src/main/java/com/diary/app/ui/memory/MemoryOptionsScreen.kt`）

```
┌ 返回 ←   更多选项
│
│ 标题
│  ┌ 输入框（留空自动取正文首行）        0/40
│
│ 分类
│  分类                    随手记  ›
│    （展开：生活 / 工作 / 随手记 分组标题 + 彩色圆点分类行）
│    生日日期              农历八月十五  ›   ← 仅 categoryId == "birthday"
│
│ 分组
│  归属分组                  未分组  ›
│
│ 选项
│  实时动态                          开关
│  隐私记忆                          开关
│  提醒时间               10月3日 09:00  ⊗
└
```

- 状态仍由 `NewMemorySheet` 持有，二级页全参数回调读写，**不复制状态**；
- 与设置子页同一骨架：`pageBg = if (dark) colors.bg else Color.White`、40dp 无底色返回钮、
  左对齐 `TitleLarge`、无卡片、只有 `OptionsDivider()` 发丝线；
- 进场 `AppearAnimatable`（`transitionEnter()`）向右滑入 + 淡入，48dp 位移；
- `BackHandler` 拦截系统返回，先关二级页而不是关整个新建记忆；
- 提醒 / 生日仍复用 `ReminderSettingsSheet` / `BirthdayPickerSheet` 弹层。

### 新建记忆首屏（`app/src/main/java/com/diary/app/ui/memory/NewMemorySheet.kt`）

改前 1384 行 → 改后约 900 行：折叠块整块删除，死代码（`TagEditor` /
`CategoryRow` / `GroupChoiceRow` / `RowIconBadge` / `generateTitle` / `addTags`）一并清掉。

```
┌ ✕        新建记忆          ✓
│  大输入区（文本 + 粘贴剪贴板 + 字数）
│  图片区（空态整行入口 / 缩略图 + 添加磁贴 + 0/6）
│  更多选项            分类、分组、提醒等  ›
└
```

### 3.13.0 · 全局去阴影

需求原文：User said (m03136): "不要加阴影"。`ask_user_question` 确认范围 = **全应用去掉所有阴影**。

清零清单（33 处，按文件）：

| 文件 | 处数 | 原阴影 |
| --- | --- | --- |
| `app/src/main/java/com/diary/app/ui/SgSkeu.kt` | 2 | `shadow(elevation)` + 底部 `drawArc` 内阴影 |
| `app/src/main/java/com/diary/app/ui/SgGlass.kt` | 1 | `Shadow.Default.copy(radius = 30.dp, …)` → 零值 `noShadow` |
| `app/src/main/java/com/diary/app/ui/ShiGuangComponents.kt` | 6 | `Surface` / `FloatingAction` / `SgTextField` / `SgSwitch` 滑块 / `SgSegmentedControl` 选中段 / `SgDialog` |
| `app/src/main/java/com/diary/app/ui/ShiGuangDesign.kt` | 1 | `sgAccentPill()` |
| `app/src/main/java/com/diary/app/ui/memory/GroupReminderScreens.kt` | 2 | 分组行、提醒记忆卡 |
| `app/src/main/java/com/diary/app/ui/memory/MemoryHomeScreen.kt` | 2 | 选择模式底部操作条（10dp）、下拉刷新药丸（8dp） |
| `app/src/main/java/com/diary/app/ui/memory/MemoryImageGallery.kt` | 1 | 图集（12dp） |
| `app/src/main/java/com/diary/app/ui/memory/TimelineScreen.kt` | 2 | 时间轴卡 ×2 |
| `app/src/main/java/com/diary/app/ui/memory/TrashScreen.kt` | 1 | 回收站卡 |

连带处理：

- `Surface` 原来只在**亮色**下加 1dp 描边（因为亮色有投影、暗色没有，靠投影分界）；投影去掉后改成**恒定** `.border(1.dp, colors.hairline, shape)`，边界由发丝线承担。
- `SgGlass.kt` 的 `drawBackdrop(shadow = …)` 参数类型是 `Function0<Shadow>` **非空**，不能传 null，所以构造 `val noShadow = remember { Shadow.Default.copy(radius = 0.dp, alpha = 0f) }` 并恒定传入；原先转场降级用的临时 `noShadow` 一行随之删除。
- 各文件里残留的 `import androidx.compose.ui.draw.shadow` 已一并清理（Kotlin 不报未用 import，但会让后续排查误判）。

### 3.13.1 → 3.13.2 · 三处区域改纯白悬浮按钮（无描边、无线条）

需求原文：User said (m03202): "把我框出来的三个区域改成纯白色的拟物悬浮栏，不需要加阴影"，
随后 User said (m03299): "不要线条框起来就白色为底色把按钮变成悬浮的按钮" —— 把 3.13.1 的白瓷条 + 描边方案整体推翻。

最终形态：**没有「栏」，只有一排各自浮着的白按钮**。三处（顶栏动作钮 / 筛选胶囊 / 底部导航）
全部去掉描边、去掉竖向分隔线、不去渐变之外的任何装饰，浮起感只由**上亮下暗的竖向渐变**承担。

| 区域 | 文件 | 3.13.2 形态 |
| --- | --- | --- |
| 顶栏三枚动作钮（搜索 / 布局 / 更多） | `app/src/main/java/com/diary/app/ui/memory/MemoryChrome.kt` `MemoryPageScaffold` | 三枚各自独立的 40dp `sgSkeuWhite(SgShape.full)` 白圆钮，间距 10dp；不再是合成条 |
| 筛选胶囊行（全部 / 生活 / 工作 / 随手记） | `app/src/main/java/com/diary/app/ui/memory/MemoryChrome.kt` `SectionChips` | 四颗各自独立的 `weight(1f)` 胶囊 `sgSkeuWhite(pressed = isSel)`；**选中用反向渐变（上暗下亮）读成凹陷**，不靠线条区分状态 |
| 底部导航胶囊（✦ / 页签 / ＋） | `app/src/main/java/com/diary/app/ui/memory/MemoryChrome.kt` `MemoryBottomBar` | 外层托盘就是页面底色 `Color.White`（不描边、不投影，只用来挡住滚过去的列表内容）；里面的 `NavIconButton` 34dp 与选中态 `NavTab` 30dp 是 `sgSkeuWhite` 白按钮；未选中的页签不画任何底与线，直接融进托盘 |

`sgSkeuWhite` 的最终签名（`app/src/main/java/com/diary/app/ui/SgSkeu.kt`）：

```kotlin
fun Modifier.sgSkeuWhite(
    shape: Shape = SgShape.full,
    /** true：渐变反向（上暗下亮），读起来像被按下去的凹面，用于「已选中」。 */
    pressed: Boolean = false
): Modifier = composed {
    // 未选：上缘纯白 → 下缘弱表面（凸起）；已选：上下反转（凹下）。
    // 状态区分完全靠明暗，不用任何线条。
    val fill = if (dark) {
        if (pressed) Brush.verticalGradient(listOf(colors.surface, colors.surfaceVariant))
        else Brush.verticalGradient(listOf(colors.surfaceVariant, colors.surface))
    } else {
        if (pressed) Brush.verticalGradient(listOf(colors.surfaceVariant, Color.White))
        else Brush.verticalGradient(listOf(Color.White, colors.surfaceVariant))
    }
    this.clip(shape).background(fill)
}
```

`sgSkeuSurface` 同时新增第四个参数 `outline: Boolean = true`，`false` 时不画那 1dp 描边，
只留渐变 + 顶部高光 —— 留给「一排密集小按键」这类线条会显得脏的场景。

为什么不给按钮加回描边：纯白纸面 + 全局禁阴影的条件下，1dp `hairline` 在 40dp 圆钮上
会读成「一根框」，而不是「厚度」；而一排按钮各画一个框，整行看起来就像表格。
渐变没有这个问题：上缘接近白、下缘落到 `surfaceVariant`，边界本来就靠明暗过渡读出来。

连带清理（3.13.1 留下、3.13.2 移除或改写）：

- `app/src/main/java/com/diary/app/ui/memory/MemoryChrome.kt`：删除 `NavDivider()` 及其两个调用点
  （用户要求「不要线条」，竖向发丝线也一并去掉），三个动作区改为靠 10dp 间距分隔。
- 底栏不再采样页面内容，`MemoryBottomBar` 的 `contentBackdrop` 参数、`MainActivity.kt` 里的
  `rememberLayerBackdrop()` / `if (glassEnabled) Modifier.layerBackdrop(contentBackdrop) else Modifier`
  与 `LocalSgGlassEnabled` import 全部移除 —— 原先每次页面内容变化都要整层录制一遍，现在省掉这笔逐帧开销。

## [S3] 边界

- 无设备 / 模拟器（`adb devices` 为空），**未在真机上验证**观感；
  投影与高光的具体强度只在代码层控制，实际屏幕可能需要二次微调 `elevation` / `highlightAlpha`。
- 暗色主题未按本轮同步：拟物在暗色下走 `surfaceVariant → surface` 反向渐变（3.13.0 起已无投影），
  观感与亮色不对称，后续如需统一需单独一轮。
- 二级页是 `Box` 覆盖而非独立路由，新建记忆关闭时二级页随之销毁，状态不会残留。
- 记忆卡片仍走 `sgGlass`（轻量模糊 + 发丝线），未改拟物 —— 列表卡片数量多，
  逐卡投影在滚动时会叠成脏边。

## Verification

| 项 | 结果 |
| --- | --- |
| `:app:compileDebugKotlin` | PASS（每步增量编译，末次 COMPILE_OK） |
| `:app:testDebugUnitTest` | `tests=112 skipped=0 failures=0 errors=0` |
| `:app:assembleRelease` | BUILD_OK |
| `apksigner verify` | VERIFY_OK |
| 真机验证 | **未做** |

产物：`app/build/outputs/apk/release/shiguang-3.13.2.apk`（14,457,076 字节，debug 签名）。

## Notes

- `colors.accent` 这类字段没删，只是 UI 不再读。莫奈取色打开后写入的仍是这两个字段，
  当前视觉上看不出变化；若以后想恢复品牌色，改回读取即可。
- `SgBottomSheet` 新增 `glass: Boolean = false` 参数：默认白底极简，
  传 `true` 才恢复液态玻璃弹层。当前所有调用点保持默认。
- `SgTextField` 的 `gradient = true` 分支（卡片动态渐变）本轮未改，现在是全工程
  唯一还在读 `cardGradient` 的地方，且没有调用点传 `true`。
- 3.13.0 后玻璃（`sgGlass`）也不再投影：`ShiGuangPalette.shadow` 字段保留但**零引用**，
  想恢复投影时改回 `SgGlass.kt` 里的 `drawBackdrop(shadow = …)` 即可。
- 无阴影后，卡片/弹层/按钮与纯白背景的分界完全由 1dp `hairline` + `surfaceVariant` 承担；
  暗色模式下 `hairline`（`#2C2C31`）对比度足够，无需额外处理。
- 3.13.2 只有「一排小按钮」这一类改成无线条的 `sgSkeuWhite`；卡片、弹层、输入框仍然保留
  1dp `hairline` 描边（面积大，没有描边会糊在纸面上分不出层次）。

## 3.14.0 · 双引擎重构（新拟态 + 玻璃态）

`ask_user_question` 用户拍板：不要纯白、用新拟态 + 玻璃态重构，一次性全量重做所有页面，原有功能不变。

### 方向反转
- 上一阶段「纯白 + 禁阴影」被推翻：新拟态的浮雕必须要有**参照底色**，纯白底画不出凹凸。
- 浅色板改回浅灰 `bg = surface = #EEF0F4`，`surfaceVariant = #E3E6EC`；暗色不动。
- `shadow` 恢复为 `0x331A1A1C`（浮雕阴影由 `SgSkeu.kt` 内部 `BlurMaskFilter` 绘制，不依赖系统 `Modifier.shadow`）。

### `SgSkeu.kt` 重写为双引擎（约 330 行）
- `enum AppSkin { NEUMORPHISM, GLASS }` + `LocalAppSkin` + `LocalGlassTokens`（`LightGlassTokens` / `DarkGlassTokens`）。
- `neumConvex(shape, elevation, bgColor)`：`nativeCanvas` + 两枚 `BlurMaskFilter` 偏移 roundRect（右下暗影 + 左上高光）。
- `neumConcave(shape, elevation, bgColor)`：两枚 STROKE 内阴影（左上暗 + 右下亮）。
- `glassConvex/glassConcave(shape, tokens)`：Mesh 径向光斑对位 + 半透叠加 + 顶部 1dp 内高光 + 渐变描边。
- `sgSurface(shape, pressed, elevation)`：统一路由（`LocalAppSkin` 决定走新拟态还是玻璃）。
- 旧 `sgSkeuSurface/sgSkeuWhite/SgSkeuBadge` 保留为别名，转发到 `sgSurface`，避免改所有调用点。

### 接入范围
- 主题层 `ShiGuangTheme.kt`：`SgTheme` 注入 `LocalAppSkin` + `LocalGlassTokens`；浅色板恢复灰底。
- 共享基件 `ShiGuangComponents.kt`：`SgCard`/`SgTextField`/`SgSwitch`/`SgSegmentedControl`/`PrimaryButton`/`SecondaryButton`/`SgDialog` 全部接新引擎。
- 表单卡 `SgFormCard.kt`：`SgFormCard`/`SgFormSegmented` 接 `neumConvex/neumConcave`。
- 工具箱 `ToolChrome.kt`：`ToolCard`/`ToolTile`/`ToolChip` 接玻璃 / 新拟态。
- 记忆页各卡片（`MemoryHomeScreen`/`MemoryDetailScreen`/`TimelineScreen`/`TrashScreen`/`GroupReminderScreens`/`ConversationHistoryScreen`/`MemoryDeleteSheet`/`MemoryGraphScreen`/`ReminderSettingsSheet`/`NewMemorySheet`/`MemoryChatScreen`/`GlobalSearchScreen`/`PrivacyMemoryScreen`）全部从「surface + hairline 描边」换成 `neumConvex/neumConcave/glassConvex`。
- 全工程 `.border(1.dp, colors.hairline)` 残留 **0**：边界改为浮雕明暗 + `glassConvex` 的渐变描边承担。

### 关键取舍
- 输入框 / 勾选开关 / 分段控件容器用**凹陷面**（`neumConcave`），读成「可以填、可以按下去」；卡片、按钮、磁贴用**凸面**（`neumConvex`）。
- 玻璃只用于浮层类（`SgDialog`、`SgBottomSheet`、`ToolCard`、菜单、搜索键），列表卡片改用更轻的新拟态凸面，兼顾 120Hz 滚动。

## Verification
- `:app:compileDebugKotlin` → COMPILE_OK。
- `:app:testDebugUnitTest` → `tests=112 skipped=0 failures=0 errors=0`。
- `:app:assembleRelease` → BUILD_OK。
- 签名 `shiguang-3.14.0.apk` → ZALIGN_OK / SIGN_OK / VERIFY_OK（14,473,460 字节）。

### 3.14.7 · 真正引入 Miuix 库（MIUIx 重新排版）

用户 m04372「用 MIUIx 重新排版」，`ask_user_question` 确认「真正引入 Miuix 库」+「全部界面」。
- **依赖**：`implementation 'top.yukonga.miuix.kmp:miuix:0.8.8'`（0.8.8 源码直接 import `androidx.compose.*`，与工程 Compose 1.12 / Kotlin 2.3.0 + `-Xskip-metadata-version-check` 共存；全程编译通过）。
- **主题根单点接入** `ShiGuangTheme.kt`：`SgTheme` 内用拾光 `ShiGuangPalette` 构造 Miuix `Colors`（`lightColorScheme()/darkColorScheme().copy(primary=colors.accent, background/surface/onSurface/surfaceVariant/hairline…)`），在最外层包 `MiuixTheme(colors = miuixColors) { content() }`，原 `LocalSg*` 全部保留 → 深浅色 / 莫奈取色自动贯通到库组件。
- **共享 choke point 换 Miuix 组件**（覆盖全部页面，最小改动）：
  - `ShiGuangComponents.kt`：`PrimaryButton` / `SecondaryButton` / `DangerButton` → `top.yukonga.miuix.kmp.basic.Button`（配色用 `ButtonColors` 映射拾光 palette，保留 loading/icon/text 与 48dp 高）；`SgSwitch` → `MiuixSwitch`（内置按压反馈与拖拽）。
  - `SettingsScaffold.kt`：`SettingsGroup` / `SettingsInfoCard` → `MiuixCard`（`CardColors` 映射 surface / surfaceVariant）。
  - `MemoryChrome.kt`：`SheetCard` → `MiuixCard`。
  - `ToolChrome.kt`：`ToolCard` → `MiuixCard`（保留 onClick 交互与 24dp 圆角）。
- **底栏保留悬浮胶囊 + 功能边界测量**（`onAdd` 回传窗口坐标用于新建记忆转场起点），未换成 Miuix `NavigationBar`（后者为通栏 + weight 布局，会破坏悬浮胶囊与起点测量）；但其配色由 `MiuixTheme` 统一提供。
- APK 体积从 14.4MB → **15.16MB**（含 Miuix 依赖）。
- Verification：compile / 112 单测 / assembleRelease 全过；`shiguang-3.14.7.apk` ZALIGN_OK / SIGN_OK / VERIFY_OK。
- **未在真机验证**（`adb devices` 为空）：浮雕强度、Mesh 光斑位置、暗色对比度均为代码估算。

### 3.14.8 · 移除新拟态，玻璃态 + Miuix 单一表面引擎

用户 m04636「把新拟态全部去掉，用玻璃态加 MIUIx 重新构建一个」。
- **SgSkeu.kt 重写为玻璃单一引擎**：删除 `AppSkin` 枚举、`LocalAppSkin`、`deriveShadowColors`、
  `neumConvex` / `neumConcave` 全部 BlurMaskFilter 双色浮雕绘制与 `android.graphics.Paint/BlurMaskFilter`
  依赖。`glassConvex` / `glassConcave` 保留 Mesh 光斑 + 半透叠加 + 顶部高光 + 渐变描边，
  并兼容旧的 `elevation` / `bgColor` 参数（`elevation` 不参与绘制；`bgColor` 可覆盖网格底色，
  供深色 / 危险色按钮用）。`sgSurface` 现在只走玻璃（pressed → concave）。
- **全工程 54 处 `neumConvex/neumConcave` 调用统一改 `glassConvex/glassConcave`**（16 个文件），
  主题层移除 `LocalAppSkin provides AppSkin.NEUMORPHISM`；Miuix 组件层（主题根 MiuixTheme +
  Button/Switch/Card）原样保留，即「玻璃态 + MIUIx」组合。
- 遗留注释同步：浅色板注释从「浮雕阴影」改为「Mesh 光斑 + 渐变描边」。
- Verification：compile / 112 单测 / assembleRelease 全过；
  `shiguang-3.14.8.apk` ZALIGN_OK / SIGN_OK / VERIFY_OK（15,145,593 字节）。
- **未在真机验证**：玻璃 Mesh 光斑位置、渐变描边对比度、深色模式观感均为代码估算。

### 3.14.9 · 开关拆分 + 导航栏专用玻璃 + 柔和纹理背景 + 大圆角半透卡片

用户 m04704：个性化里的材质开关拆成「玻璃态 / 莫奈取色」两个独立项、去掉高斯模糊开关；
记忆背景改云海 / 海面 / 沙丘这类大块柔和纹理并保证文字可读；首页导航栏玻璃要
「28px 模糊 + 170% 饱和 + 10% 透明白底 + 1px 内白亮边 + SVG 位移滤镜边缘折射褶皱」；卡片改大圆角半透悬浮。

**① 开关拆分 / 去高斯模糊**
- `AppearancePrefs.kt`：删 `KEY_BLUR` / `blurEnabled()` / `setBlurEnabled()` / `materialEffectsEnabled()` / `setMaterialEffects()`。
- `ShiGuangTheme.kt`：删 `LocalSgBlurEnabled` 与其状态 / 监听 / provide。
- `SgGlass.kt`：高斯模糊改为**恒开**（转场期降到 60% 半径保帧率），不再有独立开关。
- `PersonalizationScreen.kt`：「材质与取色」总开关拆成「玻璃态」（直接写 `KEY_GLASS`）与
  「莫奈取色」（写 `KEY_MONET`，API 31 以下禁用并说明）两个独立 `SettingsSwitchRow`。

**② 记忆背景（大块柔和纹理）**
- `MemoryBackgrounds.kt`：scenes 改为 云海 / 海面 / 沙丘 / 晨曦四款，文件名带 `_v2` 绕过旧磁盘缓存；
  全部重绘为大幅平滑渐变 + 大椭圆云带 / 柔和反光 / 平滑 S 丘，删除细碎的 `mountains` / `trees` / 小船；
  `drawScene` 末尾统一叠一层底部暗渐变（0 → 33% → 60% 黑），保证压在背景上的白字可读。
- `PersonalizationScreen.kt`：`MemoryBackgroundPicker` 去掉「纯色 / 风景」两排 `SwatchRow`，
  改为「柔和纹理」大图卡横排 `SceneCards`（116×128dp 超椭圆卡片 + 底部暗罩 + 名称 + 选中勾），
  「流动渐变」与「从相册选择」仍保留为整行卡。弱化纯色、突出风景大图。

**③ 导航栏玻璃（底栏专用引擎）**
- `SgGlass.kt` 新增 `NavEdgeRefractionShader`（AGSL）：圆角矩形 SDF 判定边缘带，
  在边缘一带对采样坐标叠加正弦扰动位移后 `content.eval(displaced)`，形成「SVG 位移滤镜式」折射褶皱。
- 新增 `Modifier.sgNavGlass(shape, backdrop, cornerRadius, enabled)`：`colorControls(saturation = 1.7f)`
  + `blur(28f)` + `runtimeShaderEffect(...)` + 10% 白底 + 1dp 内白亮边，shadow 传零值。
  圆角用 `cornerRadius.toPx()` 直接传 uniform（底栏是 `SuperellipseShape`，内置 lens 只认 CornerBasedShape，
  故绕过其 shape 解析）。API 33 以下 `runtimeShaderEffect` 自动跳过，只剩模糊 + 饱和。
- `MemoryChrome.kt`：`MemoryBottomBar` 新增 `backdrop` 参数，托盘由 `glassConvex` 换成 `sgNavGlass`。
- `MainActivity.kt`：页面内容 Box 上建 `rememberLayerBackdrop()` + `layerBackdrop(pageBackdrop)`，
  传给底栏采样真实背景；这样玻璃采到的是「背后真正画着的内容」而非合成底色副本。

**④ 卡片大圆角半透悬浮**
- `SgSkeu.kt`：`LightGlassTokens.tintConvex` 由 `0xCCFFFFFF`（80%）降到 `0x8AFFFFFF`（54%），让背景透出。
- `SettingsScaffold.kt`：`SettingsGroup` 圆角 20→28dp、`SettingsInfoCard` 16→24dp，`CardColors` 加 0.82 / 0.78 alpha。
- `MemoryChrome.kt` `SheetCard`、`SgFormCard.kt`：圆角 20/24→28dp。
- `MemoryHomeScreen.kt`：记忆卡 `SgShape.large`(20dp) → `SgShape.xLarge`(28dp)。

Verification：compile / 112 单测（0 失败）/ assembleRelease 全过；
`shiguang-3.14.9.apk` ZALIGN_OK / SIGN_OK / VERIFY_OK（15,161,977 字节）。
**未在真机验证**：AGSL 折射褶皱仅 API 33+ 生效（低版本自动降级为模糊 + 饱和），
云海渐变层次与文字对比度、卡片透明度均为代码估算。

### 3.15.0 · 用 AndroidLiquidGlass + Shapes 源码重做玻璃态（versionCode 64）

用户提供 `AndroidLiquidGlass-2.0.1.zip`（= 已依赖的 backdrop 2.0.1 源码）与
`Shapes-1.2.1.zip`，要求「用这两个源码把玻璃态重新做一遍」。三项决策：真玻璃全量重做、
全部界面、加 Shapes 1.2.1 依赖（与 Miuix 带的 1.2.0 统一升级）。

**核心变化：从 Mesh 假玻璃 → backdrop 真实玻璃。**
- `app/build.gradle`：新增 `implementation 'io.github.kyant0:shapes:1.2.1'`。
- `app/src/main/java/com/diary/app/ui/ShiGuangDesign.kt`：`SuperellipseShape` 暴露 `cornerRadius`，
  供玻璃引擎映射成 Shapes 连续圆角。
- `app/src/main/java/com/diary/app/ui/SgSkeu.kt` 整体重写：
  - 删掉 Mesh 假玻璃绘制（`drawGlassMesh` 径向光斑、`drawBehind` 覆膜、渐变描边）——
    那只是「画几团渐变冒充磨砂」，并不采样背后真实内容。
  - 新增 `Shape.asGlassShape()`：把 `SuperellipseShape` / `CircleShape` / 未知形状统一映射成
    Shapes 的 `RoundedRectangle(cornerRadius)` / `Capsule()`（`RoundedRectangularShape`），
    这样 backdrop 原生 `lens()` 能解析圆角半径（它只认 RoundedRectangularShape / CornerBasedShape，
    否则抛 `UnsupportedOperationException`）。
  - 新增 `Modifier.realGlass(...)`：走官方配方 `drawBackdrop` + `vibrancy()`（饱和 150%）
    + `blur()`（凸起 14px / 凹陷 10px / 转场 8px）+ `lens()`（凸起 12/20px、凹陷 6/10px、
    `chromaticAberration=true`）+ 顶部内高光；全局无阴影（`Shadow.Default.copy(radius=0.dp, alpha=0f)`）。
    `onDrawSurface` 铺半透明覆膜（bgColor 覆盖色 0.32 / 令牌覆膜 0.55）+ 上下微渐变，
    `onDrawFront` 叠顶部 9% 高光条。
  - `glassConvex` / `glassConcave` / `sgSurface` / `sgSkeuSurface` / `sgSkeuWhite` / `SgSkeuBadge`
    签名全部不变（tokens / elevation / bgColor / pressed 等参数保留兼容），内部统一转发 `realGlass`
    ——改一处即全应用 22 个文件的所有表面同时升级，无需动调用点。
- `app/src/main/java/com/diary/app/ui/SgGlass.kt`：`sgGlass` 也经 `asGlassShape()` 映射，
  `canLens` 改判 `RoundedRectangularShape || CornerBasedShape`，弹层玻璃同样获得连续圆角折射。
- 底栏 `sgNavGlass`（3.14.9 的 170% 饱和 + 28px 模糊 + AGSL 折射褶皱）保持不变，
  它是首页导航栏的专用增强玻璃。

Verification：compile / 112 单测（0 失败）/ assembleRelease 全过；
`shiguang-3.15.0.apk` ZALIGN_OK / SIGN_OK / VERIFY_OK（15,161,977 字节）。
**未在真机验证**：真实 backdrop 采样效果、连续圆角 lens 折射、色散与覆膜透明度均为代码估算，
依赖 Android 13+ 的 runtime shader；低版本 lens 自动降级为模糊 + 饱和。


### 3.15.1 · 内置壁纸换成真实照片（versionCode 65）

需求：用户给三张实拍/渲染图（海浪沙滩、积云层叠、黄昏沙丘），要求「替换默认壁纸」。

- `app/src/main/assets/backgrounds/` 新增三张 1080×1920 JPEG（PIL 居中裁 9:16 + LANCZOS + q84 progressive）：
  `bg_ocean_v3.jpg`(486,646B) / `bg_cloudsea_v3.jpg`(228,869B) / `bg_dune_v3.jpg`(314,186B)。
- `app/src/main/java/com/diary/app/ui/memory/MemoryBackgrounds.kt`：
  - `data class Scene(val id: String, val name: String, val fileName: String, val asset: String? = null)`
    ——`asset` 为 assets 路径，null 才走程序绘制。
  - `scenes` 改为 3 项：云海 / 海面 / 沙丘，一一对应上面三张图。
    **「晨曦」已从列表移除**：没有对应素材，与真实照片并排时画风明显不搭；
    其绘制函数 `drawDawn` 仍保留在代码里作兜底。
  - `loadSceneBitmap(context, id)` 解码顺序：内存 LruCache → 磁盘 `filesDir/backgrounds/`
    → **`context.assets.open(scene.asset)`**（素材直接随包解码，不复制到应用目录，省一份重复存储）
    → `drawScene` 兜底并写磁盘缓存。
  - 新增 `suspend fun loadSceneThumbnail(context, id, width, height)`：复用解码 + 缩放，
    避免选择器为画缩略图而重新跑一遍 Canvas 绘制。
  - 文件名带 `_v3` 是为了绕过旧磁盘缓存（3.14.9 已缓存过 `_v2` 的绘制结果）；
    `drawScene` 开头把 `_v3.jpg` 映射回 `_v2.jpg` 再做 `when` 分派，老绘制函数仍可兜底。
- `app/src/main/java/com/diary/app/ui/memory/PersonalizationScreen.kt`：
  `MemoryBackgroundPicker` 取 `LocalContext`，缩略图改走 `loadSceneThumbnail(232×256)`，
  仍渲染在 116×128dp 的 `SuperellipseShape(18.dp)` 卡片里（3.14.9 的 `SceneCards` 布局不变）。

Verification：compile / 112 单测（0 失败）/ assembleRelease 全过；
`shiguang-3.15.1.apk` ZALIGN_OK / SIGN_OK / VERIFY_OK（16,190,315 字节，比 3.15.0 大约 +1.0MB，
即三张内置壁纸的体积）。
**未在真机验证**：素材的实际观感、与玻璃卡片叠加后的可读性、选择器缩略图加载耗时均为代码与素材推算。

## 3.15.2 · 照片背景可读性 + 卡片大圆角半透（versionCode 66）

用户要求：首页导航栏做成「28px 背景模糊 + 170% 饱和度 + 10% 透明白底 + 1px 内白亮边 +
SVG 位移滤镜做边缘折射褶皱」，文字下方背景别太亮保证可读性，卡片做大圆角半透悬浮样式。

### 导航栏：本来就已实现，没有重写
`sgNavGlass`（`app/src/main/java/com/diary/app/ui/SgGlass.kt:235`）从 3.14.9 起就是这套参数：
`colorControls(saturation = 1.7f)` + `blur(28f)` + `runtimeShaderEffect(NavEdgeRefractionShader)`
+ `Highlight.Default.copy(width = 1.dp)` + `onDrawSurface` 10% 白底 + `onDrawFront` 顶部高光。
AGSL 里 `band = clamp(1.0 - (-sd) / edgeWidth, 0, 1)`，`wave = sin(coord.y * waveFrequency) * waveAmplitude * band`，
`content.eval(coord + float2(wave, wave * 0.25))`——即「SVG 位移滤镜」的等价实现（API 33+ 生效，低版本自动降级）。

**但发现一个真 bug 并修掉**：`blur()` 的单位是**物理像素**，原来写死 `blur(28f)`，
在 3x 屏上只相当于约 9dp，磨砂几乎看不出来。改为 `blur(28f * density)`，
让各密度屏上都是「28px 设计稿」的观感。

### 可读性：照片背景缺少压暗层（真正的缺口）
3.14.9 时代背景是程序绘制，`drawScene` 末尾统一叠了一层底部暗渐变。
3.15.1 换成真实照片后走 `loadSceneBitmap` 的 assets 分支，**完全绕过了那层压暗**，
照片（尤其是沙丘的亮沙）直接顶在标题与二级文字下面。

新增 `private fun PhotoScrim(modifier: Modifier = Modifier)`（`app/src/main/java/com/diary/app/ui/memory/MemoryChrome.kt:813`），
按四段垂直渐变压低上下两端、中间留亮保住照片通透感：

| 位置 | 暗色 | 亮色 |
| --- | --- | --- |
| 0% | 黑 46% | 白 46% |
| 24% | 黑 20% | 白 18% |
| 55% | 黑 16% | 白 12% |
| 100% | 黑 50% | 白 52% |

**关键点：压的方向按主题翻转。** 亮色模式文字是深色（`onSurface ≈ #2B2D33`），
照片要往**白**里压才读得清；暗色模式文字是浅色，照片要往**黑**里压。
一开始写成两种模式都压黑，亮色下反而越压越糊。

挂载点：`SceneImageBackground` 与 `UserImageBackground` 两个 helper 内部各包一层 `Box`，
照片之上叠 `PhotoScrim()`——首页、详情页、新建弹层三处同时生效。

### 卡片：大圆角 + 更半透
- `SgShape.large`：`SuperellipseShape(20.dp)` → **`24.dp`**（`app/src/main/java/com/diary/app/ui/ShiGuangDesign.kt:119`），
  影响 25 处调用（卡片、气泡、弹层卡）。
- `realGlass` 的 `onDrawSurface` 覆膜 alpha：`if (bgColor != null) 0.32f else 0.55f` →
  **`0.28f / 0.46f`**（`app/src/main/java/com/diary/app/ui/SgSkeu.kt:179`）。
  覆膜更薄，靠 `blur + lens` 采样出的真实背景撑起通透感。
- MiuixCard 三处底色再透一档：
  `SettingsGroup` 0.82→**0.70**、`SettingsInfoCard` 0.78→**0.64**、
  `SheetCard` 0.82→**0.70**。

Verification：compile 通过 / 112 单测（0 失败）/ assembleRelease 通过；
`shiguang-3.15.2.apk` ZALIGN_OK / SIGN_OK / VERIFY_OK（16,190,315 字节）。
**未在真机验证**：模糊强度、压暗比例、半透程度都是按代码推的，
实际要看照片明暗与屏幕亮度；AGSL 折射褶皱仅 Android 13+ 生效。

## 3.15.3 · 沉浸顶栏 + 18dp 内容卡 + 助手共用壁纸 + 底栏文字对比度（versionCode 67）

四项都是「壁纸铺开之后露出来的问题」，一起修：

| 需求 | 改法 |
| --- | --- |
| 顶部沉浸 | `NewMemorySheet.kt` 的 `windowInsetsPadding(WindowInsets.safeDrawing)` 从根 `Box` 移到内容 `Column`。背景层 `fillMaxSize()` 因此铺到状态栏下，安全区留白只作用于文字与控件。 |
| 白色圆角框 32→18dp | `NewMemorySheet.kt` 私有 `SheetSurface` 的 `SuperellipseShape(32.dp)` → `SuperellipseShape(18.dp)`。 |
| 记忆助手换壁纸 | `MemoryChatScreen.kt` 根节点加 `rememberLayerBackdrop()` + `SgPageBackgroundLayer(pageBackdrop)`，内容层用 `CompositionLocalProvider(LocalSgPageBackdrop provides pageBackdrop)` 包住，玻璃卡片因此采样真实壁纸而不是合成底。 |
| 底栏文字对比度 | `MemoryChrome.kt` 的 `NavTab`：未选中图标 `onSurfaceSecondary` → `onSurface.copy(alpha = 0.72f)`，未选中文字 `onSurfaceTertiary` → `onSurfaceSecondary`，选中文字加 `FontWeight.SemiBold`（未选中 `Medium`）。 |

要点：`SgPageBackgroundLayer` 内部已经包含 `layerBackdrop(backdrop)`，所以助手页不需要再单独挂一次；
该层只画背景不画卡片，玻璃不会自引用。沉浸的关键是**背景与安全区解耦**——inset 挂在内容上，
背景才能真的铺到状态栏下。

Verification：compile 通过 / 112 单测（0 失败）/ assembleRelease 通过；
`shiguang-3.15.3.apk` ZALIGN_OK / SIGN_OK / VERIFY_OK（16,190,315 字节）。
**未在真机验证**：沉浸后状态栏图标与壁纸的明暗搭配、底栏文字在云海照片上的实际可读性需要真机看。
## 3.15.4 · 全局动画去回弹 + 设置页 HyperOS 化（versionCode 68）

两项改造：

| 需求 | 改法 |
| --- | --- |
| 动画无回弹 | `ShiGuangDesign.kt`：`rememberSgSpring` / `pressSpring` 从 `spring()` 改为限时 `tween(durationFast, easingStandard)`；`dampingRatio`/`stiffness` 参数保留兼容但不再参与计算，删 `Spring`/`spring` import。`SgCheckSwitch` 里一处 damping=0.9f（会过冲）改成 1f。全部弹簧清除，全应用动画只剩 tween（贝塞尔曲线控制在 0..1 内，不越过目标值）。 |
| 设置页 HyperOS 风格 | `SettingsScaffold.kt`：顶栏只留返回圆钮，标题改左对齐大标题区（TitleXLarge + 副标题）；分组标题缩进 16dp；新增 `SettingsIconTile`（40dp 玻璃圆角方块 + 20dp 线性图标），`SettingsLinkRow`/`SettingsSwitchRow` 加可选 `icon`/`iconTint`；`SettingsDivider` 起点与图标后文字对齐。`MemorySettingsScreen.kt` 五组每行配上图标瓦片与副标题。 |

要点：去回弹集中在 `rememberSgSpring` 这个 choke point，改一处覆盖所有调用点；
设置页只改公共骨架，所有设置子页自动获得 HyperOS 排版。

Verification：compile 通过 / 112 单测（0 失败）/ assembleRelease 通过；
`shiguang-3.15.4.apk` ZALIGN_OK / SIGN_OK / VERIFY_OK（16,190,315 字节）。
**未在真机验证**：动画手感与大标题排版需真机确认。

## 3.15.5 · 找到回弹真凶（Miuix Switch 内部弹簧）+ 转场玻璃降级保帧（versionCode 69）

用户反馈 3.15.4「动画还是有回弹，而且动画目测不是120帧的」。定位与修复：

| 症状 | 真凶 / 改法 |
| --- | --- |
| 开关仍有回弹 | 3.15.4 已把工程内所有 `spring()` 改成 tween，但**回弹来自 Miuix 库内部**：`Switch.kt` 的 `thumbOffset = spring(dampingRatio=0.7f, stiffness=987f)`、`thumbScale = spring(0.6f, 987f)`（按压放大到 1.127f）、轨道色 `spring(0.99f, 438.6f)`——欠阻尼弹簧，第三方库内部动画无法从外部覆盖。`ShiGuangComponents.kt` 把 `SgSwitch` 从 `MiuixSwitch` 换成**自绘**：52×32dp 轨道 + 26dp 滑块，位移/缩放全走工程无回弹的 `rememberSgSpring()`；配色沿用主题（开=onSurface 轨道 + surface 反白滑块，关=surfaceVariant 轨道）。`MiuixCard`/`MiuixButton` 无回弹（Card 的 `pressFeedbackType` 默认 None、Button 无 spring 引用）故保留。 |
| 动画掉帧（非 120Hz） | 底栏 `sgNavGlass` 采样整页 backdrop，切页时内容逐帧剧变，28px 模糊 × density + AGSL `runtimeShaderEffect` 每帧重算 renderEffect，是掉帧主因。`SgGlass.kt` 增加转场降级：`LocalSgTransitioning` 为 true 时模糊降到 8px 并**跳过 AGSL 折射**，false 时才全功率。`MainActivity.kt` 新增 `pageSwitching` 离散状态（LaunchedEffect(selectedPage) 置 true，延时 `durationPage+durationPageFadeIn` 复位），包住底栏的 `CompositionLocalProvider` 提供 transitioning——只触发切页开始/结束两次重组，不逐帧重组。 |

要点：回弹是**第三方组件内部动画**，只改工程代码永远覆盖不到；必须定位到库实现本身。
`isTransitioning` 在 `sgNavGlass` 组合期读取以订阅离散状态，effect lambda 内直接读该快照。

Verification：compile 通过 / 112 单测（0 失败）/ assembleRelease 通过；
`shiguang-3.15.5.apk` ZALIGN_OK / SIGN_OK / VERIFY_OK（16,190,315 字节）。
**未在真机验证**：开关手感、切页流畅度与 120Hz 表现需真机确认。

## 3.15.6 · 设置页改 4×4 彩色宫格（versionCode 70）

用户提供「大狗记」设置页结构图（4 列 × 4 行彩色宫格），要求照搬结构 + 重写功能。
`MemorySettingsScreen.kt` 整体重写：弃原纵向列表分组，改 4×4 宫格，保留蓝 / 绿 / 橙 / 灰四组
浅色底卡片（深色模式映射暗色同色系，见 `groupColors`）。每格 = 卡片（84dp 高 + 14dp 圆角
+ 0.5dp 描边）+ 16dp 图标 + 名称 + 英文小字键名。功能全部换成拾光真实页面：
- 蓝组：外观与主题→个性化 / AI 助手→AI 设置 / 提醒管理→提醒页 / 隐私记忆→隐私设置
- 绿组：加密备份→WebDAV / 数据管理→数据管理 / 存储清理→数据管理 / 时间轴→时间轴页
- 橙组：记忆背景→个性化 / 分组管理→分组页 / 底栏排序→个性化 / 回收站→回收站
- 灰组：帮助与反馈 / 关于拾光 / 版本更新→关于 / 恢复默认→数据管理

`MainActivity.kt` 的 `MemorySettingsScreen` 调用新增 `onOpenTimeline` / `onOpenTrash` /
`onNavigatePage`（后两者切底栏页：分组 / 提醒）。仍复用 `SettingsScaffold` 大标题骨架，
只把内容区换成宫格。

Verification：compile 通过 / 112 单测（0 失败）/ assembleRelease 通过；
`shiguang-3.15.6.apk` ZALIGN_OK / SIGN_OK / VERIFY_OK（16,190,315 字节）。
**未在真机验证**：宫格在窄屏（4 列）的文字换行与深色配色需真机确认。

## 3.15.7 · 设置页回退 HyperOS 纵向列表（versionCode 71）

用户要求「把设置重新改回去」。撤销 3.15.6 的 4×4 彩色宫格，`MemorySettingsScreen.kt`
恢复 3.15.5 的 HyperOS 纵向列表分组（偏好配置 / 备份 / 外观 / 数据管理 / 其他五组，
每行 40dp 玻璃图标瓦片 + 发丝线分隔）；`MainActivity.kt` 调用移除 `onOpenTimeline` /
`onOpenTrash` / `onNavigatePage` 三个新增回调。其余改动（开关自绘无回弹、转场玻璃降级等）保留。

Verification：compile 通过 / 112 单测（0 失败）/ assembleRelease 通过；
`shiguang-3.15.7.apk` ZALIGN_OK / SIGN_OK / VERIFY_OK（16,190,315 字节）。

## 3.15.8 · 设置页改为「居中标题 + 白色分组卡片」参考图样式（versionCode 72）

用户给出一张参考截图（居中「设置」标题 + 左侧圆形返回钮、灰色分组标题、白色大圆角卡片、
卡片内是**无图标无副标题的加粗单行** + 右箭头），要求「把设置页改成这样子的」。
`SettingsScaffold.kt` 整体重写（8 个设置子页共用，全部随之统一）：

| 组件 | 3.15.7 | 3.15.8 |
| --- | --- | --- |
| 顶栏 | 左对齐大标题 + 副标题 + 40dp 返回钮 | **居中 TitleMedium 标题** + 左侧 40dp 实心圆返回钮 |
| 分组标题 | 三级色、缩进 16dp | 二级色（更亮一档）、缩进 4dp |
| 分组卡片 | MiuixCard 28dp / surface 70% | **实色 `colors.surface` + 20dp SuperellipseShape**（无玻璃覆膜、无描边） |
| 行高 | `SgSpacing.md`(12dp) 上下 | **18dp 上下**（行更高，贴近参考图） |
| 行文字 | BodyLarge 常规字重 + 副标题 | **BodyLarge + SemiBold**，无副标题时只剩一行 |
| 行图标 | 40dp 玻璃瓦片 20dp 图标 | 36dp 浅底瓦片 18dp 图标（仅为兼容其它页保留可选 `icon` 参数） |
| 分隔线 | 起点 56dp（对齐图标后文字） | **左右各内缩 16dp**（与行文字同一条网格线） |

`MemorySettingsScreen.kt` 同步精简为参考图的四组、纯标题行（去掉图标/副标题）：
偏好配置（AI 功能 / 隐私记忆）、个性化（显示与主题）、数据管理（备份与迁移 / 存储空间清理）、
其他（帮助与反馈 / 更新设置 / 关于）。

Verification：compile 通过 / 112 单测（0 失败）/ assembleRelease 通过；
`shiguang-3.15.8.apk` ZALIGN_OK / SIGN_OK / VERIFY_OK（16,190,315 字节）。
**未在真机验证**：行高、卡片圆角与深色模式下的 `surface` 实色对比需真机确认。

## 3.16.3 · 莫奈取色重做（壁纸色贯穿界面）

用户反馈开莫奈取色后界面几乎没变化——`accent`（壁纸色）被算出来但几乎没用，
主按钮、选中态仍全是 `onSurface`（墨色）。本轮让壁纸色真正贯穿界面，仍走系统动态色。

诊断与决策（用户确认）：范围=完整生效（壁纸色用到主按钮/选中态/开关/焦点环/图标高亮），
取色来源=Android 12+ `system_accent1_*` / `system_neutral1_*`（跟随系统壁纸与主题风格）。
不引入实时壁纸监听，也不改主题色（非莫奈）路径的黑白克制风格。

改法（用语义动作色隔离「莫奈开/关」两种表现，避免到处 `if (monet)`）：

- `ShiGuangTheme.kt`：`ShiGuangPalette` 新增两个带默认值的字段
  `action: Color = onSurface` / `onAction: Color = surface`——**默认 = 现状黑白**，
  主题色（非莫奈）路径无需任何改动。仅 `monetPalette()` 的 `fallback.copy(...)`
  显式设 `action = accent` / `onAction = onAccent`，让莫奈开时动作色 = 壁纸强调色。
  两个默认值保证测试/其它构造点不破坏（app/src/test 未构造该 data class）。
- `ShiGuangComponents.kt` choke point：`PrimaryButton` 填充/内容色、`SgSwitch` 选中轨道/滑块、
  `SgCheckSwitch` 实心圆、`SgTextField` 聚焦描边、`SgSegmentedControl` 选中文字
  全部由 `onSurface`/`surface` 改用 `action`/`onAction`；`SectionLabel` 圆点改用 `accent`。
- `MemoryChrome.kt`：`NavTab` 选中图标与文字改用 `action`；未选中态仍用 `onSurface`
  系列保持可读（底栏压在壁纸+玻璃上，不能跟着变色糊掉）。
- 系统动态色映射沿用原样：`system_neutral1_*` 走背景/文字，`system_accent1_*` 走强调，
  `onAccent` 按 `accent.luminance() > 0.5` 选深/浅字保证对比。

Verification：compile 通过 / 112 单测（0 失败）/ assembleRelease 通过；
`shiguang-3.16.3.apk` ZALIGN_OK / SIGN_OK / VERIFY_OK（16,227,515 字节）。
**未在真机验证**：壁纸色实际观感、浅/深文字对比需真机确认（无设备/模拟器）。


## 3.16.4 · 用 Telephoto 重构图片浏览并加入放大（versionCode 77）

用 saket/telephoto 的 `ZoomableAsyncImage` 替换原 `SgImageViewer` 里手动
`BitmapFactory.decodeFile` + 静态 `Image` 的实现，全部图片浏览路径统一支持
双击放大、双指缩放、单指拖拽平移与超大图分块加载。

- 依赖：`app/build.gradle` 加 `me.saket.telephoto:zoomable-image-coil:0.19.0`
  （内含 coil-compose 2.7.0；图片均为本地文件，Coil 直接解码）。版本低于工程
  Kotlin/Compose，配合 `-Xskip-metadata-version-check` 干净编译，无版本冲突。
- `ShiGuangComponents.kt` 的 `SgImageViewer(path, onDismiss, onDelete)` 重写为
  `ZoomableAsyncImage(model = File(path), contentScale = Fit, onClick = { onDismiss() })`，
  保留右上角删除/关闭按钮。三处调用点（对话、详情、新建记忆）签名未变，
  多图折叠 pager（MemoryImageGallery）点击缩略图后也进入此可缩放查看器。
- 手势协调：多图场景沿用「缩略 pager → 点击进入全屏缩放」的微信式做法，
  不把 ZoomableAsyncImage 直接嵌进横向 pager，避免平移与翻页手势冲突。
- 踩坑：`ZoomableAsyncImage.onClick` 类型是 `(Offset) -> Unit`，直接传
  `() -> Unit` 会编译报错，需包一层 `{ onDismiss() }`。

Verification：compile 通过 / 112 单测（0 失败）/ assembleRelease 通过；
`shiguang-3.16.4.apk` ZALIGN_OK / SIGN_OK / VERIFY_OK（16,670,073 字节，
因 Telephoto + Coil 体积增大）。**未在真机验证**：缩放/平移手感、
大图分块加载与软件渲染需真机确认（无设备/模拟器）。

## 3.16.5 · 深度解析重构为结构化智能总结

把记忆详情页原「深度解析」（一大段纯文本 AI 输出）重做为结构化「智能总结」，对单条记忆生成可读的摘要卡片，并在无网络/未配置 AI 时用纯本地算法兜底。

- 纯 Kotlin 逻辑 `app/src/main/java/com/diary/app/MemorySummary.kt`：`MemorySummary(oneLiner, keyPoints, mood, nextSteps)` + `MemorySummaryKit`。`parse()` 容错解析模型 JSON（支持 JSON 代码围栏、前后说明、字段缺失）；`local()` 离线提取式兜底（标题/首句概括、按句取要点、词典判情绪、信号词给下一步）。
- `MemoryDetailScreen.kt` 的 `MemoryAnalysisSheet` 重写：`SgBottomSheet` + 「智能总结」标题 + 来源标记胶囊（本地提取 / AI 智能总结）+ `SgFormCard` 四段（一句话概括 / 关键要点 / 主题情绪 / 下一步）+ 「重新总结」按钮。已配置 AI 时走 `AiAgent.complete()`（maxTokens=900），否则/失败回落本地。菜单入口更名「智能总结」。
- 新增 `app/src/test/java/com/diary/app/MemorySummaryTest.kt` 7 个单测（纯 JSON / 围栏 / 字段缺失 / 非法 JSON / 离线要点 / 情绪词典 / 短内容），单测数 112 → 119。踩坑：情绪词典测试原文同时含「旅行」「开心」两词，词典先判开心导致断言失败，改为无歧义输入后通过。

Verification：compile 通过 / 119 单测（0 失败）/ assembleRelease 通过；`shiguang-3.16.5.apk` ZALIGN_OK / SIGN_OK / VERIFY_OK（16,686,457 字节）。**未在真机验证**：AI 实际返回与本地兜底的手感需真机确认（无设备/模拟器）。

## 3.16.6 · 修复「智能总结」点击闪退

用户反馈点击「智能总结」立即闪退（弹层尚未出现即崩），无 logcat 可精确定位。做两处结构性加固：

- 协程全路径异常兜底：`MemoryDetailScreen.kt` 的 `MemoryAnalysisSheet` 中，LaunchedEffect 的生成逻辑整体包进 `runCatching`，图片列表读取也单独 `runCatching`；失败后依次回落 `MemorySummaryKit.local(...)`，最终仍失败则手造一条最小 `MemorySummary`。任何异常都不会再让协程崩溃。
- 去掉嵌套滚动：`SgBottomSheet`（`MemoryChrome.kt`）外层已带 `verticalScroll`，内容 Column 原本又套了一层，嵌套滚动在无界约束下可能抛异常。移除内容层 `verticalScroll`，与 `ReminderSettingsSheet` 等其他弹层保持一致。

Verification：compile 通过 / 119 单测（0 失败）/ assembleRelease 通过；`shiguang-3.16.6.apk` ZALIGN_OK / SIGN_OK / VERIFY_OK（16,686,457 字节）。**未在真机验证**：由于没有 logcat，无法百分之百确认崩溃根因；若仍闪退，需崩溃堆栈才能进一步定位。

## 3.16.9 · 依据 aiforui.dev/skills 优化全局动画

用户 m09206：用 Emil Kowalski 的动画技能集（https://aiforui.dev/skills ，GitHub emilkowalski/skills）优化拾光动画。

### 依据的规则（源自 improve-animations / animate / animation-performance）

- 缓动：进场与状态反馈一律强 ease-out cubic-bezier(0.23, 1, 0.32, 1)；UI 上永远不要 ease-in；对称 ease-in-out 太肉。
- 时长：按钮/开关等高频反馈 100–160ms；UI 动画一律 <300ms（弹层/抽屉/转场例外）。
- 物理性：进场缩放从 0.9–0.97 起，绝不 scale(0)；按压缩放取 0.97。
- 性能：只动 transform/opacity（Compose 里即 graphicsLayer 的 scale/alpha/translation）；转场期降低玻璃模糊。

### 落地改动（app/src/main/java/com/diary/app/ui/ShiGuangDesign.kt）

- 新增 durationPress = 140ms（按压/开关反馈预算），easingOut = CubicBezierEasing(0.23, 1, 0.32, 1)。
- easingStandard（对称 ease-in-out）保留兼容但不再作为默认微交互曲线。
- pressSpring / sgTweenFast / rememberSgTween / rememberSgSpring 默认曲线统一改 easingOut；高频反馈时长改 durationPress。
- pressScale 0.95 → 0.97；dialogScaleFrom 0.85 → 0.90（进场缩放下限 0.9）。

### 未改（本就符合规则）

- sgInteractive 按压缩放只在 graphicsLayer 里读、不在组合期读；SgSpinner / sgAnimatedGradient 走绘制阶段、量化帧率。
- SgAnimatedPage 用 Animatable + graphicsLayer + 两帧预热；AnimatedContent 页签切换为 tween slide+fade，无回弹。
- reduced-motion 接线（去掉位移保留透明度）、转场期降玻璃模糊、点击原点生长弹层、组进场 stagger 均已具备。
- 全工程无裸 spring（Miuix Switch 内部弹簧已在 3.15.5 改自绘规避）。

### Verification

- :app:compileDebugKotlin PASS；:app:testDebugUnitTest 119 项全过（0 失败）；assembleRelease + 签名 VERIFY_OK。
- 无设备/模拟器，动画体感（跟手程度、是否 120Hz）未做真机验证，需用户实际体验确认。

## 3.16.10 · 重构「打开 / 新建记忆」的容器变换动画

用户 m09331：把打开和新建记忆的动画用 aiforui.dev/skills 的规则重构，要求不回弹、不卡顿。

### 症结诊断

- 打开「新建记忆」与「详情」共用 MainActivity 的 sheetProgress / detailProgress（Animatable），进场用 transitionEnter()。
- transitionEnter 原用 easingEmphasized = CubicBezierEasing(0.2, 0, 0, 1)：其第二个控制点 x2=0 造成尾部约 27% 的时间只推进最后约 3% 的进度——在大尺度缩放（0.1 → 1）上被感知为「回弹 / 收尾慢挪」。
- 进场时长 340ms 超出技能规定的 UI 动画 < 300ms 预算。
- sgContainerTransform 的圆角每帧变化，outline 量化步长只有 2px，重建频繁，构成掉帧来源。

### 落地改动

- app/src/main/java/com/diary/app/ui/ShiGuangDesign.kt：
  - containerEnterDuration 340 → 280ms（进入 < 300ms），containerExitDuration 240 → 180ms（退场更快更跟手）。
  - transitionEnter() 的 easing 由 easingEmphasized 改 easingOut（强 ease-out 0.23,1,0.32,1），起步快、收尾稳、速度单调整减，无长尾；退场仍用 easingAccelerate。
- app/src/main/java/com/diary/app/ui/HyperosMotion.kt：
  - sgContainerTransform 圆角量化步长 2px → 4px，outline 重建次数减半（卡顿优化）；静止态圆角保持 30dp 不变。

### Verification

- :app:compileDebugKotlin PASS；:app:testDebugUnitTest 119 项全过（0 失败）；assembleRelease + 签名 VERIFY_OK。
- 无设备/模拟器，动画体感（是否回弹、是否 120Hz）未做真机验证，需用户实际体验确认。

## 3.16.11 · 打开 / 新建记忆动画的性能治本

用户 m09445 反馈 3.16.10 的动画「太卡了」——只调曲线和圆角量化步长未解决。重新审计转场链路后定位真凶并治本。

### 真凶

- sgContainerTransform 把整屏复杂页面（玻璃 + 图片 + 文字）从 containerStartScale（0.1~0.6 的巨幅缩放）放大到 1，且圆角逐帧变化 → RenderNode 每一帧重建全屏 outline 并重新裁切整页，玻璃 / 图片 / 文字全被逐帧重采样；120Hz 下合成带宽吃紧，严重掉帧。
- 这违反 skill 的两条核心原则：进场缩放只用 0.9~0.97、只动 transform/opacity。

### 落地改动（app/src/main/java/com/diary/app/ui/HyperosMotion.kt）

- sgContainerTransform 重写为轻量 GPU 进场：缩放固定 0.94 → 1（skill 区间），不再巨幅放大；
- 位移改为从点击点朝屏幕中心的轻微 translation（幅度 4%，纯 GPU 变换，随进度归零）；
- 圆角固定为静止值 30dp，动画期间不再变化 → Compose 跳过 outline 重建（治本，展开结束帧与静止态一致，不会弹成方形）；
- 淡入仍由调用方 drawBehind（颜色 alpha）+ 内容层 graphicsLayer alpha 承担，整层 alpha 不参与，避免离屏合成。

### Verification

- :app:compileDebugKotlin PASS；:app:testDebugUnitTest 119 项全过（0 失败）；assembleRelease + 签名 VERIFY_OK。
- 无设备 / 模拟器，掉帧与 120Hz 体感未做真机验证，需用户实际体验确认。

## 3.16.12 · iOS 风格模态过渡（page sheet 堆叠层次）

用户 m09514 反馈 3.16.11 流畅但「过渡动画没有细节，要求是 iOS 那样的过渡动画」。3.16.11 为保证帧率把动画压成近乎纯淡入，丢了 iOS 模态呈现的堆叠层次。本版在完全不重建 outline 的前提下补回三要素。

### iOS page sheet 三要素（全部只动 GPU transform，形状/圆角恒定不逐帧重建）

- 前景卡片：`app/src/main/java/com/diary/app/ui/HyperosMotion.kt` 的 `sgContainerTransform` 改为从屏幕下方滑入（translationY = h * 0.72 * (1 - p)）+ 轻微缩放（0.96 → 1），固定圆角 `RoundedCornerShape(restingCornerRadius)`，`clip = true`。展开后保留圆角，形成 iOS 卡片叠层观感。
- 背景后退：`app/src/main/java/com/diary/app/MainActivity.kt` 主页背景层在原有缩小（1 → 0.92）+ 上移（-28dp）基础上，新增固定圆角 `RoundedCornerShape(28.dp)` + `clip = p > 0.001f`，progress 首尾圆角值恒定（只在 p≈0 时关裁剪），outline 只创建一次。
- 遮罩变暗：`MainActivity.kt` 遮罩层随 progress 用 `drawRect(Color.Black, alpha = 0.30 * p)` 线性加深（绘制阶段读进度，不触发重组），此前已存在，本版复用。

### 关键取舍

- origin / rootInWindow 参数保留在 `sgContainerTransform` 签名以兼容调用点（详情页 / 新建记忆）；iOS sheet 从底部升起，不再按点击点展开，参数在函数体内未使用会有 unused 警告但不影响编译。
- 圆角、缩放起点全程为常量，动画期间没有任何会被写进 graphicsLayer shape 的逐帧变化 → RenderNode 不重建 outline，规避 3.16.11 定位到的掉帧真凶。

### Verification

- :app:testDebugUnitTest 119 项全过（0 失败）；assembleRelease + 对齐签名 VERIFY_OK；APK 16,702,841 字节。
- 无设备 / 模拟器，iOS 堆叠观感与 120Hz 帧率未做真机验证，需用户实际体验确认。

## 3.16.13 · HyperOS 抛物线过渡（取代 iOS page sheet）

用户 m09600 指出要的不是 iOS 底部滑入，而是 HyperOS 风格的抛物线动画：卡片从被点击处沿一条弧线飞向屏幕中心并放大展开。3.16.12 的 iOS page sheet 方向作废。

### 轨迹实现（app/src/main/java/com/diary/app/ui/HyperosMotion.kt · sgContainerTransform）

- 起点：复用已有的点击原点 `origin`（被点元素的 56dp 矩形）。起始缩放 = `containerStartScale(origin, w, h)` 钳到 0.55~0.85，让卡片从小尺寸长大。
- 水平：`translationX = dx * (1 - p)`，dx = 点击中心相对图层中心的横向偏移，线性收敛到 0。
- 垂直：`translationY = dy * (1 - p) - arc * 4p(1 - p)`，前项是起点→终点的直线，后项是二次抛物线；p=0.5 时弧高最大（arc = 高 × 0.16），形成 HyperOS 标志性的「抛出→落向中心」弧线。
- 锚点固定 `TransformOrigin.Center`，位移全靠 translation；圆角恒定 `RoundedCornerShape(restingCornerRadius)` 不逐帧变 → 不重建 outline，守住 3.16.11 治本后的 120Hz 流畅度。
- 无点击原点时（预览 / 外部调用）降级：起点缩放 0.72、从屏幕下方 30% 处抛物线飞入。

### Verification

- :app:testDebugUnitTest 119 项全过（0 失败）；assembleRelease + 对齐签名 VERIFY_OK；APK 16,702,841 字节。
- 无设备 / 模拟器，抛物线弧线与帧率未做真机验证，需用户实际体验确认。
