---
feature: ai-assistant-visual
status: delivered
updated: 2026-11-16
source: 3.12.6 versionCode 46
---

# AI 助手页视觉统一（HyperOS 表单语言）

## Report

**What was built** — 用户发「记生日」弹层截图说「把 ai 助手改成这样子的」，确认范围为整个助手页。于是把生日弹层那套语言（左对齐大标题 + 三级色副标题、实心 surface 卡片 + 1dp 发丝描边、卡内用发丝线分段、胶囊分段控件）推广到 AI 助手页的四个位置：顶栏、欢迎空态、消息气泡、检索范围弹层。同时把生日弹层里的 `BdCard` / `BdBlock` / `BdSeparator` / `BdSegmented` 抽成共用组件，两个页面从此共用同一份实现。

**Why** — 弹层改完后，助手页还留着中心对齐的欢迎语、带投影的独立建议卡、10dp 投影的悬浮输入条，两套视觉语言并存。抽组件而不是各处复制，是为了避免「弹层再改一次、助手页又落后一版」的老问题（生日弹层已经历 3 次纯手改复制）。

## Design

### 共用组件 `ui/memory/SgFormCard.kt`（新增）

| 组件 | 规格 |
| --- | --- |
| `SgFormCard` | 24dp 超椭圆 + 实心 `colors.surface` + 1dp `hairline 90%` 描边 + 内距 16×14dp |
| `SgFormBlock(title)` | 卡内一段：`Label` 三级色小标题 + 10dp + 内容 |
| `SgFormSeparator()` | 段间分隔：14dp + 1dp `hairline 60%` + 14dp |
| `SgFormRowDivider()` | 行间细分隔：1dp `hairline 50%`，不带呼吸 |
| `SgFormSegmented(...)` | 22dp 胶囊 + `surfaceVariant 85%` + 4dp 内衬；选中段 16dp + `accent` 底 + SemiBold，40dp 高 |

生日弹层 `BirthdayPickerSheet.kt` 已改为调用这套组件，删掉自己那份私有实现（文件从 497 行降到 413 行）。

### AI 助手页 `ui/memory/MemoryChatScreen.kt`

- **顶栏**：居中 `TitleMedium` 标题 → 左对齐 `TitleLarge` + 一行三级色副标题（「已接入 N 条记忆」/「还没有记忆，先去记一条」）。三个圆形按钮 44dp → 40dp，返回钮描边保留，标题获得 `weight(1f)` 可省略号截断。
- **欢迎空态**：删掉 132dp 径向光晕 `SparkleLogo` 与 `WelcomeMeta` 药丸（信息重复，副标题已经说了记忆条数）。改 40dp 品牌徽标 + 左对齐大标题 + 副标题；建议问题收进一张 `SgFormCard`，三条之间用 `SgFormRowDivider()`，「换一换」从独立胶囊降为卡片内最后一行，同样用发丝线分隔。
- **`SuggestionRow`**：去掉 `shadow(2.dp)` 与自己的描边/圆角，改为卡内扁平行（14dp 超椭圆点击态 + 11dp 竖向内距），图标块 32→30dp。
- **消息气泡**：用户侧与助手侧都去掉 `shadow`（原来 4dp / 3dp，暗色下已经归零所以只有亮色可见）。助手侧保留 1dp hairline 描边，`LocalSgDark` 因此不再被引用。
- **`TypingBubble`**：补 `fillMaxWidth()`（原来靠子内容宽度撑，宽度随「正在思考」文字浮动）。
- **输入条**：去掉 `shadow(10.dp)` 悬浮投影，圆角 28dp → 24dp，外距 20dp → 16dp、内衬 8dp → 6dp，改 `hairline 90%` 描边 —— 与 `SgFormCard` 同款平面卡片。
- **列表与快捷入口**：水平内距统一 20dp → 16dp，与顶栏、卡片左边缘对齐。
- **回到底部按钮**：去掉 `shadow(6.dp)`。

### 检索范围弹层 `SearchScopeSheet`

- 头部弃用居中 `SheetHeader("选择检索范围")`，改大标题「检索范围」+ 副标题「决定助手这次能看到哪些记忆」+ 关闭钮 + 44dp 强调色对勾（`canApply` 为 false 时灰底、不可点）。
- 「模式」与「说明」合进第一张 `SgFormCard`（`SgFormBlock("检索模式")` / `SgFormBlock("说明")`，中间 `SgFormSeparator`）；分组单选、指定记忆各占第二张卡，行间用 `SgFormRowDivider()`。
- 分段控件 `SgSegmentedControl` → `SgFormSegmented`（同参数形状）。
- 「将检索」汇总条改 14dp 超椭圆 + `accentSoft 60%`，与生日弹层的预览药丸同款。
- 删除私有 `ScopeHint`（说明文字已升为卡内一段）。

## Verification

- `:app:compileDebugKotlin` PASS（无警告输出）
- `:app:testDebugUnitTest` 112 tests / 0 failures（13 个 suite）
- `:app:assembleRelease` + apksigner 签名 → `shiguang-3.12.5.apk`，`apksigner verify` = VERIFY_OK
- **未在真机/模拟器验证**：无设备连接，以上仅为编译与单测证据，视觉需上机确认。

## Notes / 边界

- 助手页不再有品牌光晕与「已接入 N 条记忆」胶囊；记忆条数改在顶栏副标题显示。
- 暗色模式下气泡与卡片描边均用 `colors.hairline`，透明玻璃层不受影响（本页是 `colors.bg + sgAnimatedGradient` 背景，不参与 `contentBackdrop` 采样）。
- `SgFormCard` 目前只被这两处使用；后续设置页、工具箱若迁移过来，需要先确认工具箱卡片（`ToolCard`）走的是 `sgGlass` 玻璃而非实心，不能直接替换。

## 3.12.6 · 素净纸面 + 无气泡回答（versionCode 46）

参考图取向：把助手页从「App 里的一个页面」改成「一张纸 + 一段对话」。范围用户确认是**整页照做**，强调色也**完全学参考图**（这一页不再出现品牌橙）。

### 背景与顶栏

- 根 `Box` 去掉 `sgAnimatedGradient(colors.bgGradient)`，只保留 `background(colors.bg)` —— 渐变的色彩流动与「纸面」气质冲突。
- 顶栏「＋新建记忆」钮由强调色实心改 `colors.surface` + 1dp hairline 描边 + `onSurface` 图标，三个圆钮同一视觉层级。

### 消息：用户气泡 / 助手裸正文

`ChatBubble(message, onOpenImage, onRegenerate)` 只做分派：

- `UserMessage`：靠右、`widthIn(max = 300.dp)`、`clip(SuperellipseShape(18.dp))`、`background(colors.surfaceVariant)`、内距 14/10dp、`SelectionContainer` 可选中。没有渐变、没有描边。
- `AssistantMessage`：**没有气泡**，`SelectionContainer { MarkdownBody(content) }` 直接铺在纸上；下方一行 `ReplyAction`（复制 / 重新生成）+ 右对齐时间戳。
- 附图统一走 `MessageImages`（84dp、`SuperellipseShape(14.dp)`、`surfaceVariant` 底），不再区分左右两侧底色。

### 轻量 markdown 渲染（新增，`MemoryChatScreen.kt` 内私有）

工程里没有 markdown 渲染库，为了不引入依赖，手写了一个够用的子集：

- `sealed interface MdBlock`：`Paragraph(AnnotatedString)` / `Bullet(marker, AnnotatedString)` / `Code(String)`。
- `parseMarkdown(raw)`：``` 围栏代码块、`-` / `*` / `•` 与 `^(\d{1,2})[.)]\s+` 列表、`#` 标题降级为段落、空行分段。
- `inlineStyled(text)`：`**粗体**` → `SpanStyle(fontWeight = SemiBold)`，`` `代码` `` → `SpanStyle(fontFamily = Monospace)`。
- `MarkdownBody`：段落用 `SgText(AnnotatedString, BodyLarge)`；列表左 18dp 标记列；代码块 12dp 超椭圆 + `surfaceVariant` + `BasicText` 等宽。块间距 `blockGap`：代码 12dp / 列表 6dp / 段落 10dp。
- 只做「看起来对」，不追求完整 CommonMark：表格、嵌套列表、链接、图片语法都不渲染。

### 重新生成（`ChatViewModel`）

`sendMessage()` 拆成三层，让「重新生成」复用同一条链路而不重复写请求逻辑：

- `sendMessage()`：保留原前置校验（busy / 图片处理中 / 空白 / 失败图），Agent 模式走 `runAgent`，否则先追加用户消息再 `requestReply`。
- `regenerateLastReply()`：busy 直接返回；`indexOfLast { it.role == "user" }`，`chatMessages.take(lastUserIndex + 1)` 丢掉末尾助手回复，再 `requestReply(prompt)`。
- `requestReply(prompt)`：`AiAgent.buildSystemPrompt` + `MemoryContextBuilder.build`（+ 仅 `scope.mode == ALL` 时 `ConversationContextBuilder.build`）拼系统提示，`AiAgent.chat` 后追加助手消息。

### 快捷胶囊与输入药丸

- `QuickChip` 去掉 `emphasized` 参数与品牌橙：全部 `surfaceVariant 80%` 底 + `onSurfaceSecondary` 文字，`onClick` 可空（新增「当前模型」只读胶囊，标签取 `uiState.modelName`）。
- `ChatInputBar`：左侧相机图标（新增 `SgIcons.Camera`）无底色；发送键 `accent → onSurface`（深色实心圆）配 `SgIcons.ArrowUpward`（新增），不可发时 `surfaceVariant` + 三级色图标。
- 新增两个自绘图标 `SgIcons.ArrowUpward` / `SgIcons.Camera`（`lineIcon`，24×24、1.8f 描边），继续不使用 Material Icons。

### Verification

- `:app:compileDebugKotlin` PASS
- `:app:testDebugUnitTest` 112 tests / 0 failures
- `:app:assembleRelease` + apksigner → `shiguang-3.12.6.apk`，VERIFY_OK
- **未在真机验证**：markdown 排版与纸面观感需上机确认。
