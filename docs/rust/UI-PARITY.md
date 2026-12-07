# UI 对齐记录（Rust/WebView ⇄ Kotlin/Compose）

> 目标（用户 2026-11-29 指令）：「把 UI 和排版都做成和原来的一模一样」。
> 基准 = `app/src/main/java/com/mt/pronto/ui/` 下的 Compose 实现（v3.22.31 正式版）。
> 本文记录：设计令牌的对应关系、逐屏对齐状态、已知差异与剩余工作。

## 0. 结论

| 屏 | Kotlin 入口 | Rust 文件 | 状态 |
| --- | --- | --- | --- |
| 记忆主页 | `MemoryHomeScreen.kt` | `home.rs` + `scene.rs` | ✅ 真机对照通过（背景/玻璃面/瀑布流/底栏/卡片封面图） |
| 详情页 | `MemoryDetailScreen.kt` + `MemoryImageGallery.kt` | `detail.rs` | ✅ 结构/数值对齐 |
| 新建/编辑 | `NewMemorySheet.kt` + `MemoryOptionsScreen.kt` | `editor.rs` | ✅ 结构/数值对齐 |
| 设置中心 | `MemorySettingsScreen.kt` + `SettingsScaffold.kt` | `settings.rs::SettingsPage` | ✅ 底色/分组/卡片/行高/箭头对齐（`.app.settings` 纯色 + 600dp 限宽 720） |
| 设置子页 | `SettingsPages.kt` 等 | `settings.rs::{About,Data,Personalization,Backup,Privacy,AppLock,Ai}Page` | ✅ 顶栏居中/卡片/表单控件对齐；27+5 处已换 `SetGroup`/`SetSwitch`/`SetInfoCard` |
| 回收站 | `TrashScreen.kt` | `trash.rs` | ✅ 顶栏/卡片/动作按钮/隐私卡对齐 |
| 时间轴 | `TimelineScreen.kt` | `timeline.rs` | ✅ 月度分组/年度回顾/那年今日/行卡对齐 |
| 分组 | `GroupReminderScreens.kt` | `groups.rs` | ✅ 行卡/图标/箭头/危险删除行对齐 |
| 提醒 | `GroupReminderScreens.kt` / `ReminderSettingsSheet.kt` | `reminders.rs` | ✅ 行卡/时间标签/动作按钮对齐 |
| 聊天 | `MemoryChatScreen.kt` | `chat.rs` | ✅ 欢迎页建议卡 / 快捷胶囊 / 气泡 / 输入条 / 检索范围弹层对齐 |
| 历史对话 | `ConversationHistoryScreen.kt` | `history.rs` | ✅ 独立路由页：会话列表 / 会话详情（气泡 + 继续此对话）/ 删除确认 |
| 图标 | `SgIcons.kt`（45 个手绘 ImageVector） | `icons.rs` + `icons_data.rs`（43 条路径级导出） | ✅ 路径级一致（`trimPath` 等高级参数未搬） |

## 1. 设计令牌对应表

| Kotlin | 值 | Rust |
| --- | --- | --- |
| `SgSpacing.xs/sm/md/lg/xl/xxl/xxxl` | 4/8/12/16/20/24/32 | 直接写 px（1dp ≈ 1px） |
| `SgSpacing.screenHorizontal` | 20 | `.content{padding:0 20px 128px}`、`.set-list{padding:8px 20px 40px}` |
| `SgSpacing.headerButton / headerVertical` | 40 / 8 | `.round-btn{40×40}`、`.topbar{padding:calc(safe+8px) 20px 8px}` |
| `SgShape.small/medium/large/xLarge/popup/sheet` | 12/16/24/28/25/32 | `Radius::SM/MD/LG/CARD_22/PAGE/IMAGE_24/POPUP_30` |
| 超椭圆 smoothness 0.72 | 视觉 ≈ 0.85×radius | `Radius::superellipse(dp)` |
| `SgTextRole.Hero` | 30/38 Bold | `.t-hero` |
| `TitleXLarge` | 23/30 Bold | `.topbar h1`、`.hero` |
| `TitleLarge` | 19/27 Bold | `.topbar.center h1`、`.empty-state h2` |
| `TitleMedium` | 16/24 SemiBold | `.t-md`、编辑器标题 |
| `BodyLarge` | 15/23 Medium | `.t-body-lg`、卡片正文 |
| `Body` | 14/22 Normal | `.t-body` |
| `BodySmall` | 13/19 Normal | `.t-sm` |
| `Label` | 12/16 Medium | `.t-label`、`.card-time`、`.set-group-title` |
| 深浅底/面 | `bg / surface / surfaceVariant / hairline` | `--sg-bg / --sg-card / --sg-surface-variant / --sg-hairline` |
| `action`（主题色派生） | 默认 = onSurface | `--sg-action` |

## 2. 逐屏落点

### 2.1 记忆主页（`home.rs` + `.topbar/.filters/.list/.card/.tabbar`）

- 顶栏：返回位换成「搜索 / 布局 / 更多」三枚 40dp 圆钮，间距 8；标题 TitleXLarge。
- 筛选：等高 chip（`flex:1`、圆角 999、高 42、间距 10、左右 20）。
- 卡片：圆角 24（超椭圆）、`cardSurface` 实色 + 1px hairline、内边距 16（瀑布流 12）；首行分类点 8dp + 分类名 Label(on2) + 实时胶囊/已归档 + 时间（`M/d` 或 `M月d日 HH:mm`）+ 提醒铃；正文 15/23 clamp 6；缩略图最多 3 张、`aspect-ratio:1.4`、圆角 10；瀑布流单图 `aspect-ratio:1.1` + `+N` 角标。
- 底栏：左右 16、底部 `safe+8`、壳高 70、圆角 24、`blur(28px) saturate(170%)`；左「问拾光」(sparkle) / 中三 tab（记忆·分组·提醒事项）/ 右「新建」(plus)。
- 背景：与 Kotlin `MemoryBackgrounds.kt` 同源——`scene:cloudsea|ocean|dune` 三张实拍图（`assets/backgrounds/*_v3.jpg`，`include_bytes!` 内嵌 + base64 缓存）、`solid:*` 四色、`file:<path>` 自定义图；**只作用在记忆页壳（`.app.memory-bg`）**，设置/详情/聊天等页仍用主题底色。
- 玻璃：chip / 底栏 / 顶栏 / 圆钮统一用 `--sg-glass-fill`（浅 54% 白、深 8% 白）+ `--sg-glass-line` 描边 + `backdrop-filter`；顶栏不做白雾（对应 `sgTopBarGlass` 纯 blur）。
- 空态：72dp 圆底 + 36dp 图标、TitleLarge、Body(on2)。

### 2.2 详情页（`detail.rs` + `.detail-page/.carousel/.image-viewer`）

- 纯白纸面（浅色 `#FFFFFF` / 深色 `#131315`），顶栏无玻璃，无底部操作条。
- Hero 30/38 Bold 最多 3 行；元信息 `yyyy年M月d日 HH:mm` + 分类点；标签 pill 高 24。
- 图片：**4:5 折叠轮播**（不是网格）——前景内缩 12、后景 alpha 0.58、右下 `i/n`、右上删除角标。
- 菜单：右上锚定、宽 200、圆角 30、行高 48、8 项（编辑/分享/智能总结/实时/提醒/归档/隐私/删除 danger）。
- 查看器：全屏纯黑、右上白圆 Close + danger 删除圆。

### 2.3 编辑页（`editor.rs`）

- 顶栏 16/12：44dp 圆关闭 + TitleMedium 标题 + 44dp 圆保存（不可保存时 50% 透明）。
- 内容卡 `surfaceVariant` + 超椭圆 18 + 内边距 16；textarea 无边框、15/23 Medium、min 260 / max 480；卡底 hairline + 「粘贴剪贴板 / 清空 / n 字」。
- 图片条：padding 14、缩略图 92 方、圆角 20、间距 10、删除角标 22、添加磁贴（上限 6）。
- 更多选项：52dp 行 → 内嵌选项页（标题 `n/40`、分类展开行 46dp、开关行）。

### 2.4 设置中心（`settings.rs`）

- **底色**：外壳 `.app.settings` 只用静态 `--sg-bg`，不叠首页那层 radial + 168deg 渐变（Kotlin `SettingsScaffold` 用 `colors.bg`，实测左右留白均 `#EEF0F4`，颜色数 1981 → 857）。
- **宽屏**：`@media (min-width: 600px)` 时 `.set-list` 限宽 720 居中，对应 Kotlin `isWideScreen()`（`screenWidthDp >= 600`）+ `sgContentWidth()`（`widthIn(max = 720.dp)`）。
- 顶栏**居中标题**（TitleLarge 19/27）+ 左上 40dp 圆返回钮，无右侧动作。
- 列表：左右 20、上 8；「分组灰标（Label on2，缩进 16）+ 白色大圆角卡片（20px/超椭圆）」交替，组间 24（裸卡片相邻也走 `.set-card + .set-card { margin-top: 24px }`）。
- 行：最小高 64、内边距 14/16、标题 15/23 SemiBold + 右箭头 18(on3)；危险行居中、`danger` 色。
- 恢复默认：危险行 → 确认弹窗（圆角 25、左右按钮 40 高）。
- **行组件已按 `SettingsScaffold.kt` 收敛成一套**（`settings.rs` 导出给各子页复用）：
  | 组件 | 对应 Kotlin | 关键 CSS |
  | --- | --- | --- |
  | `SetGroup` | `SettingsGroup` | `.set-group > .set-group-title + .set-card`，可选 `note` 渲染 `.set-hint` |
  | `SetLink` | `SettingsLinkRow` | `.set-row` + `.set-row-main`（`set-title` + `set-note`）+ `.chev .ic` 18px |
  | `SetSwitch` / `ToggleRow` | `SettingsSwitchRow` | `.switch` 52×32 轨道 + `.switch::after` 24px 滑块，`[data-on="true"]` 走 `--sg-accent` |
  | `SetInfoCard` | `SettingsInfoCard` | `.set-info-card`：14/22/400 on2、`--sg-surface-variant` 70% |
  | `SetActionRow` | `SettingsActionRow` | `.set-row.action(.danger)` |
  | — | `SettingsIconTile` | `.set-tile` 36dp / radius 10 / `--sg-surface-variant` / 图标 18px |
  | — | `SettingsHint` | `.set-hint` 12/16/500 on3 |
- 关于页去掉自绘 hero（`.about-hero`/`.about-logo` 已删），改按 `AboutScreen.kt` 走「应用信息 / 更新日志」两组 `SetGroup`。
- 子页沿用同一骨架；分类选择按 `.cat-pill`（56 高、16 内衬、圆点 22、选中勾 `--sg-action`）。
- 27 处子页 + 5 处通知记忆的 `div.set-card > h3.section-title` 已全部换成 `SetGroup`，`.set-card > .section-title` 这条 CSS 随之删除。

### 2.5 回收站（`trash.rs` + `.trash-*`）

- 顶栏：`回收站` + 副标题「保留 30 天，到期自动清除」+ 右侧「N 条」。
- 卡片：圆角 24、内边距 16；首行分类 Label(on2) + 隐私锁图标 + 「剩 N 天」（≤3 天转 danger）；正文 clamp 4 + 64dp 缩略图；「删除于 yyyy年M月d日 HH:mm」；两枚胶囊动作「恢复 / 彻底删除」（dangerSoft 底）。
- 隐私隐藏卡：lock + 「N 条隐私记忆已隐藏」+ 指路说明（Rust 侧无解锁弹层）。
- 空态沿用 72dp 圆底 + 36dp 图标。

### 2.6 时间轴（`timeline.rs` + `.tl-*` / `.year-*` / `.otd-*`）

- 小节标题：3×14 主题色竖条 + 8 间距 + TitleMedium。
- 年度回顾卡：标题 + sparkle；三列统计（值 TitleLarge + 标签 Label(on2)）；「最常记录」「最活跃」两行说明。
- 「那年今日」横滑卡：宽 220、圆角 24、56dp 缩略图。
- 行：左日期轨 44（日 TitleLarge / 周几 Label / 竖线）+ 卡片（分类 + `HH:mm` + 正文 clamp 4 + 72dp 缩略图）。
- 空态：「暂无时间轴 / 记录第一条记忆后，这里会按月份串起你的记录」。

### 2.7 分组 / 提醒（`groups.rs` / `reminders.rs`）

- 分组行：40dp 圆底图标（folder）+ 名称 + 「N 条记忆」+ 36dp 编辑钮 + 右箭头；删除移入编辑弹窗的 danger 行。
- 提醒卡：分类点 + 分类 + 时间（过期前缀 `已过期 · ` 用 danger）+ 正文 clamp 4 + 「打开 / 标记完成」两枚胶囊。

### 2.8 聊天（`chat.rs` + `.msg-*` / `.chat-input-bar` / `.form-*` / `.scope-row`）

- 欢迎页：`TitleXLarge` 标题 + `Label` 副标题；建议问题收进 `SgFormCard` 语言的白卡（24 圆角、14/16 内边距），条目按「30px 图标块 + 文案 + 箭头」分格，行间发丝线，底部「换一换」一行。
- 快捷胶囊：`surfaceVariant` 底、无描边、padding 11/7、Label 12/16 三级色；首颗带图标 + 箭头（检索范围），后续带图标；横向滚动、间距 10、左右 20。
- 用户气泡右对齐、最大 300、圆角 15、`cardSurface` 实色、内边距 10/14；图片在气泡上方（112dp 圆角 10）。
- 助手消息无气泡（正文直接铺底），动作行「复制 / 重新生成」小按钮（16dp 图标 + 文字）+ 右侧 `HH:mm`(on3)。
- 输入条：外层 20/8；凹陷壳（圆角 21、内阴影、hairline）；相机钮 36（图标 21、on2）；输入区透明无边框；发送钮 46 圆。
- 检索范围弹层：黑色 35% 遮罩 + 12px 外边距 + 27px 圆角白卡；头部「TitleXLarge 标题 + Label 副标题」+ 44 圆关闭钮 + 44 圆应用钮（不可用时 `surfaceVariant`）;正文是若干 `form-card`（检索模式分段 / 说明 / 分组或记忆单选行「20px 圆环 + 10px 实心点」/ 将检索什么）。
### 2.8.1 历史对话页（`history.rs` + `.hist-*`）

- 顶栏：`SgPageHeader` 语言——44 圆返回钮 + 居中/左对齐标题（详情标题或「历史对话」，19/27）；详情态右上出现 danger 圆钮（删除会话）。
- 列表：左右 20、顶部 8、底部 24、间距 12；`SessionCard` = 白卡 + hairline + 20 圆角 + 内边距 16：标题 15/23 单行省略、预览 13/19 二级色 2 行、元信息 12/16 三级色（`M月d日 HH:mm · N 条消息`）、右侧 20 箭头。
- 详情：消息气泡列表（用户右对齐 `surfaceVariant` 无描边、助手左对齐 `cardSurface` + hairline，最大 320 或 84vw、圆角 20、内边距 10/14、正文 14/22），气泡下 3px 依次「我 / 拾光 · HH:mm」；底部整宽主按钮「继续此对话」（无消息时 disabled）。
- 删除确认：35% 黑遮罩 + 25 圆角对话框，文案「将删除「…」及其全部消息，无法恢复。」，取消 / danger 删除。
- 空态：`doc` 图标 + 「暂无历史对话」+ 「在对话页点「保存对话」，会话就会出现在这里」。
- 会话来源：`store.list_chats()` / `get_chat(id)` / `delete_chat(id)`（`files/chat_history.json`），与聊天页共用同一份会话。

### 2.9 表单控件（`theme.rs`）

- `.text-field` / `.dialog-input`：56 高、圆角 16、凹陷内阴影、聚焦 action 描边。
- `.switch`：52×32、滑块 24、开 = accent 轨 + 白滑块。
- `.seg`：凹陷胶囊 + 选中白面凸起（min 38）。
- `.btn`：min 48、胶囊、左右 24、15/23/600；primary = `action` + `onAction`，secondary 透明 + hairline，danger 实色。

### 2.10 缩略图通道（跨应用私有目录）

| 环节 | 落点 |
| --- | --- |
| 主包导出 | `MemoriesExportProvider.query()` 的 `/thumbs` 分支：`selectionArgs[0]` = JSON 路径数组、`[1]` = 最长边（64..512，默认 256）；只放行 `filesDir.parentFile` 下的路径；`encodeThumb` 采样解码 → 缩放到最长边 → JPEG q78 → `Base64.NO_WRAP`；单次最多 64 张 |
| Rust 壳拉取 | `MainActivity.injectThumbs()`：读 `files/remote_payload.json` 的 `thumbnailPath` 与每条前 3 张 `images`，去重后最多 48 条，按 8 条一批 query，写 `files/thumbs.json`（`{"thumbs":{path:dataUrl}}`） |
| Rust UI 取用 | `pronto_core::image::remote_thumb(path)`（首次调用懒加载 `thumbs.json`，进程内缓存）→ `data_url_cached` 直接命中，不再读盘 |
| 真机证据 | 用 `bg_cloudsea_v3.jpg` 裁 12 块合成 `thumbs.json` 推进沙箱后重启：卡片显示单张封面 + `+5` 角标，与 `kt_home.png` 一致（`.workbuddy/parity/home_thumbs2.png`） |

## 3. 已知差异 / 剩余工作

1. **图标的少数高级参数未搬**：`tools/icon-sync/gen.py` 把 `SgIcons.kt` 的 path 指令逐条转成 SVG path（43 个），但 `fillAlpha` / `trimPath` 这类 Compose 专有参数不起作用；`MoreHoriz` 三点按 filled 处理。
2. **历史对话已改独立页**（第四批）：结构、尺寸、文案按 `ConversationHistoryScreen.kt` 落地，剩下的差异只是「删除/继续」的过渡动效没有 Compose 弹簧。
3. **动效层已落地（P5）**：新建纯 crate `rust/crates/pronto-motion`，按 Kotlin `MotionSpec`（dampingRatio 0.8 / stiffness 200）的阻尼振荡解析解采样 32 点生成 CSS `linear()`——过冲约 1.5%、落地 ~0.51s（真机 `--sg-spring-ms` 512ms）都是真弹簧算出来的，而不是手调 cubic-bezier；透明度按 Kotlin 分工走 tween（260/200ms）。接入点 `rust/crates/pronto-ui/src/lib.rs` 的 `global_css()`（拼在 theme/prefs 之后覆盖）。覆盖：页面进场（`.app/.paper/.editor-page` 淡入 + `.topbar/main/.editor-scroll` 弹簧上浮）、遮罩淡入、确认弹窗/底部弹层/删除条弹簧、控件按压回程过渡、`prefers-reduced-motion` 关闭。此后又补了两种逐帧形态：删除记忆的横向收起（`.card.collapsing`，锚点左下、tween 加速、60% 前不淡，见 PLAN §53）与「更多」菜单从右上角弹簧放大（`.detail-menu`，`sg-popup-scale`）；菜单退场（`sgPopupExit`）已于 2026-12-03 补齐（`.detail-menu.closing` = fadeOut 200ms + 弹簧缩小到 .94，见 PLAN §56），预测返回已于 152/153 落地；卡面一镜到底（`CardExpandTransition`）仍没有等价物——金标联盟 Kit 需要「源 View + 目标 Activity」，单 Activity + 单 WebView 架构暂不适用；曾试做应用内等价实现（154）后按用户要求回退。
4. **回收站隐私卡「验证查看」已补**：`rust/crates/pronto-ui/src/trash.rs:100-146` 有 `guard-scrim` 解锁弹层（输入隐私 PIN，本会话内可查看/恢复隐私条目），与 Kotlin 版一致。
5. **卡片缩略图通道已实机打通**：主包 `MemoriesExportProvider` 的 `/thumbs` 端点（见 §2.10）配合 app-rs `injectThumbs()` 已在本机 debug 主包上跑通（`thumbs imported n=16 bytes=352812`，卡片显示真实照片 + `+5` 角标）。两个包共用同一 debug 签名（`d1863049`），`adb install -r` 覆盖安装后 Room 库与图片都在（`shiguang.db` 仍 94,208 字节）；正式发版时需要把该端点打进签名包。
6. **背景素材版本差异**（真机实测）：设备上装的正式版 3.22.31 用 Canvas 绘制的 `bg_cloudsea_v2.jpg` 兜底图，本仓库设计是 `_v3` 实拍图；Rust 版渲染的是 `_v3`，与原设计一致，与设备上的旧版观感不同属版本差。
7. **视觉验证方式已从「无法截图」变为「真机截图」**：本轮起用 `adb exec-out screencap -p` 抓机截图（`.workbuddy/parity/`）与 Kotlin 版逐屏对照；桌面 `pronto-ui-snapshot` 仍崩溃（`0xC0000005`）。

8. **主包被停用（stopped）时首次拉数据会失败**：跨应用 ContentProvider 查询直接返回 null 且不会拉起主包进程（实测 8 次重试全 null、`pidof` 为空）；打开一次主包后立刻恢复（`delta merged=10 providerCount=10 match=true`）。已加主页提示条（读 `files/inject_status.txt` 的 `query=null`），提示「请先打开一次「拾光」主程序」。

## 4. 变更记录

| 日期 | 变更 |
| --- | --- |
| 2026-12-03 | P5 动效收口第三批：菜单退场 `sgPopupExit` —— `pronto-motion` 新增 `.detail-menu.closing`（`sg-popup-fade-out` 200ms EaseAccelerate + `sg-popup-scale-out` 弹簧到 scale(.94)），新增 `pronto-ui/src/popup.rs` 退场状态机（保留节点 216ms 再卸载，重复点击幂等），home/detail/groups 三处菜单接入（26 个调用点）；reduced-motion 覆盖 `.detail-menu.closing`。版本 4.0.0 / versionCode 141。验证：`cargo test -p pronto-motion` 4 passed（含退场 keyframe 断言）；host check 0 error / 27 warnings 基线；`.so` 9,616,376 字节（md5 `5f71fa30d707a84d883f8db0d2dc04c9`）；接管包 10,139,927 字节（sha256 `86885ec4…`，`com.diary.app` / 141 / 4.0.0，v2/v3 签名，包内 `.so` md5 一致）；开发壳 11,483,401 字节（sha256 `4c554f97…`，com.diary.app.rs）。未验证：设备未连，真机退场观感待补。 |
| 2026-12-02 | P5 动效收口第二批：`pronto-motion` 新增 `DELETE_COLLAPSE_MS = 240`（与 Kotlin `DeleteCollapseSpec` 同源），`.card.collapsing` 按 Kotlin `deleteCollapse` 落地「锚点左下、tween 加速、60% 前不淡、终态 0.04×0.68 + 下沉 18%」；`home.rs` 新增 `collapsing` 状态，确认删除后先播 256ms 收起再真删，卡片补 `data-id`。`.detail-menu` 入场改为 `sg-popup-fade`(200ms) + `sg-popup-scale`(spring 0.90→1，锚点右上)，覆盖 home/detail/groups 三处菜单；退场（`sgPopupExit`）因条件渲染暂未复刻。reduced-motion 覆盖两个新选择器。版本 4.0.0-rc4 / versionCode 132。验证：`cargo test -p pronto-motion` 4 passed；host check 0 error / 27 warnings 基线；`build-android.sh` 0 error / 28 warnings 基线；`.so` 9,585,104 字节（md5 `f034604240f5226ad177bc4483e6f825`，仅含 `rc4`）；APK 11,468,901 字节（md5 `acd451861e59df6b12bccb8359623d2d`，aapt2 `versionCode='132' versionName='4.0.0-rc4'`，`.so` md5 一致，clean 后打包无增量残留）。未验证：本轮 `adb devices` 为空，真机 CDP 采样待补。 |
| 2026-12-02 | P5 动效层：新建 `pronto-motion` 纯 crate（ζ=0.8/stiffness=200 解析解 → 32 点 CSS `linear()`，过冲 ~1.5%、落地 ~0.51s；tween 260/200 分管透明度），接入 `global_css()`；页面进场/遮罩/弹窗/底部弹层/删除条/按压回程 + `prefers-reduced-motion`。顺带修正 §3 第 4 条（回收站解锁弹层早已存在）。版本 4.0.0-rc3 / versionCode 131（与 Kotlin 3.22.32 / 129 衔接）。验证：`cargo test -p pronto-motion` 4 passed；`build-android.sh` 0 error；`.so` 9,583,360 字节（md5 `0599130a7838d331d8c44341307c7c2d`，内嵌 `4.0.0-rc3`、无 `rc2` 残留）；APK 11,467,885 字节（md5 `e86b45ee5410cf9bf67070d3f7c6e7d6`，aapt2 `versionCode='131' versionName='4.0.0-rc3'`，替换 `.so` 后需 `:app-rs:clean` 再打包，否则增量会残留约 4.58 MB 旧库字节）。本机 `cargo test -p pronto-ui`/snapshot 仍 `0xC0000005`（dioxus/wry 链接产物，非本次改动），故弹簧数学拆到纯 crate 才跑得到单测。真机（PMA110 / Android 17）已连测：`--sg-spring` 解析为 32 段 `linear()`，返回转场在 520ms 采样到 topbar `matrix(1.00007,…,−0.16px)` 过冲；确认弹窗 `sg-dialog-in` 保留 `translate(-50%,−50%)` 居中且 scale 0.94→1.00079 过冲；底部弹层 `sg-sheet-in`、删除条 `sg-delete-in` 均按弹簧曲线；`prefers-reduced-motion` 模拟下逐项 `animation: none`（按压类控件 `transition-duration` 亦为 0s）。 |
| 2026-12-01 | 设置页视觉对齐（第九批）：外壳 `.app.settings` 纯色底（去掉首页渐变，实测 `#EEF0F4` 左右一致、颜色数 1981→857）；600dp 起 `.set-list` 限宽 720 居中；`.chev .ic` 18px；新增 `SetGroup`/`SetSwitch`/`SetInfoCard`/`SetActionRow`/`.set-tile`/`.set-hint`/`.cat-pill`/`.set-info-card` CSS，`ToggleRow` 从「●/○」文本态改为 Material3 真开关；27 处子页 + 5 处通知记忆的 `div.set-card > h3.section-title` 全部换 `SetGroup`；关于页删自绘 hero 改按 `AboutScreen.kt` 两组；删死 CSS `.set-card > .section-title`、`.about-hero`、`.about-logo`。验证：`cargo check -p pronto-ui --no-default-features --features snapshot --bin pronto-ui-snapshot` 0 error / 27 warnings（与改动前基线一致）；`python tools/settings-preview/build.py` 首页底色/卡片断言通过；新增 `tools/settings-preview/components.py` 组件回归（components + dialog 两变体，断言 `#EEF0F4` 底、≥6 张卡、`--sg-accent`/`--sg-surface-variant`/`--sg-action`/`--sg-danger` 四色）全通过。本机 snapshot/preview 仍 `0xC0000005`（缺 mingw dlltool 的历史缺陷），无真机 |
| 2026-11-30 | 第七批：主包重装 + 数据无损验证（同签名 `install -r`）、冷启动 Provider stopped 根因定位与主页提示条、`queryWithRetry` 探针日志；`cargo test -p pronto-core` 94 passed；`.so` 9,033,848 字节（md5 `668653a89088ab333a9d3665879cb55b`，37 个 `Java_*` 符号、4 段 `0x4000`）、APK 12,956,904 字节（md5 `66bc042678761f6bafa1370128e938ee`） |
| 2026-11-30 | 第五批（真机对照）：记忆页场景背景接入（`scene.rs` + 三张 `_v3` 素材内嵌）、背景只作用记忆页壳、玻璃令牌统一（`--sg-glass-fill/--sg-glass-line`）、顶栏去白雾、默认瀑布流 + 布局按钮图标随模式翻转；实机 4d9b219d 逐屏截图比对（主页/详情/设置）；`.so` 9,011,552 字节（md5 `07ee8eb2…`，37 个 JNI 符号、4 段 `0x4000`）、APK 12,946,144 字节（md5 `ea1899e9…`） |
| 2026-11-30 | 第四批：历史对话从底部弹层改为独立路由页 `history.rs`（列表 / 详情 / 继续此对话 / 删除确认 / 空态）；确认弹窗遮罩统一为 35% `guard-scrim`；`.so` 7,970,024 字节（md5 `4836ddda…`，37 个 JNI 符号、4 段 `0x4000`）、APK 11,914,074 字节（md5 `dbb7dcff…`） |
| 2026-11-29 | 建立文档；主页/详情/编辑/设置中心完成结构级对齐；其余页顶栏统一；`.so` 7,876,384 字节、APK 11,885,369 字节 |
| 2026-11-30 | 第三批：聊天空态建议卡 / 快捷胶囊 / 检索范围弹层 / 历史对话弹层按 `SgFormCard`+`SgBottomSheet` 重写（遮罩 35%、27 圆角、44 圆钮、单选行）；`.so` 7,951,680 字节（md5 `5926aa8f…`，37 个 JNI 符号）、APK 11,906,245 字节 |
| 2026-11-29 | 第二批：表单控件（文本域/开关/分段/按钮）按 `ShiGuangComponents` 重写；`tools/icon-sync/gen.py` 从 `SgIcons.kt` 导出 43 条路径（`icons_data.rs`）；时间轴/回收站/分组/提醒/聊天气泡与输入条逐项重排；`.so` 7,940,112 字节（37 个 JNI 符号、4 段 `0x4000` 对齐）、APK 11,903,895 字节 |
| 2026-11-30 | 第六批（缩略图通道）：主包 `MemoriesExportProvider` 新增 `/thumbs` 导出、app-rs 新增 `injectThumbs()` 写 `files/thumbs.json`、core `image::remote_thumb` 接管跨包图片、瀑布流卡片改为单封面 + `+N`；`cargo test -p pronto-core` 94 passed；`.so` 9,016,416 字节（md5 `531138be59d34eb61349b4850316c8f3`，37 个 JNI 符号、4 段 `0x4000`）、APK 12,948,212 字节（md5 `efeb9d48785d612d606e762a60995d7d`）；主包 `:app:compileDebugKotlin` BUILD SUCCESSFUL |
