---
feature: birthday
status: delivered
updated: 2026-11-16
source: 3.12.1 / versionCode 41
---

# 记生日（分类入口）

## Report

**What was built** — 生日改为**一个分类**：新建记忆的「分类」里多了「生日」选项，选中它之后分类卡下方才出现「生日日期」行，点开 `BirthdayPickerSheet` 填姓名、阳历/农历、出生年月日（农历显示「八月 / 十五」、支持闰月）。**提醒时间完全共用**新建记忆里的「选项 → 提醒时间」，生日弹层自己不再设置提醒。保存后详情页照旧显示生日卡（蛋糕图标 + 姓名/日期 + 倒计时 + 下次公历日期 + 将满年龄）。

**3.12.0 → 3.12.1 的变化** — 原实现把生日放在「选项」区，并在弹层里带一个「每年自动提醒」开关，会自行写入 `reminderAt` / `reminderRepeat`。这样等于有了两套提醒入口，用户容易困惑（在提醒时间里改过之后又被生日弹层覆盖）。现在统一为：生日只负责「日期」，提醒只由「提醒时间」负责。

**3.12.1 → 3.12.2 的变化（弹层 UI）** — 用户发截图（m01433）指出「把这个界面优化一下」，实际里面藏着一个真缺陷：

- **滚轮读数偏 1（bug）** — `BdWheel` 的中心项判定写成 `firstVisibleItemIndex + centerOffset + round(scrollOffset / itemHeight)`，但顶部 `contentPadding = itemHeight * centerOffset` 已经把第一项推到视口中心，`centerOffset` 被算了两次。结果一打开就显示「1900年 / 2月 / 2日」而不是「不记 / 1月 / 1日」。修正为 `firstVisibleItemIndex + (scrollOffset >= itemPx/2 ? 1 : 0)`；`initialFirstVisibleItemIndex` 与点击项对齐同样去掉 `- centerOffset`。
- **两个 `LaunchedEffect` 合并为一个** — 原来「回读中心项」和「吸附到中心」分属两个 effect，停手那一帧会互相把列表滚到不同位置，表现为滚轮回弹/抖动。现在按 `selectedIndex, isScrollInProgress, firstVisibleItemIndex, firstVisibleItemScrollOffset` 一次裁决：滚动中直接返回；停下后若中心项与状态不符则回写，否则仅在 `scrollOffset != 0` 时吸附。
- **可见项 3 → 5、行高 42dp → 40dp** — 3 项上下没有上下文，看不出还能滚。
- **删掉上下两层 `Brush.verticalGradient` 渐隐** — 渐隐用的是 `colors.surface.copy(alpha=0.9f)`，但滚轮卡是半透明的，压上去会浮出两块白色色块。立体感改由「离中心越远越淡」的文字透明度承担（中心=强调色加粗，相邻=次级色，其余=三级色 55% 透明）。
- **新增结果预览行** — 三个滚轮下方用一句话回显当前选择（`1990年3月5日` / `每年农历八月初二`），避免「选完不知道对不对」。
- 空生日默认值从 1月1日改为**今天**；卡片底色 `surfaceVariant` 55% → 45%、中心高亮 0.85 → 0.6 且内缩 4dp，与弹层玻璃底拉开层次。

**3.12.2 → 3.12.3 的变化（HyperOS 视觉）** — 用户要求「改成 HyperOS 风格，标题要缩进」：

- **标题改为左对齐 + 缩进 16dp** — 不再用居中的 `SheetHeader`，改为 HyperOS 的大标题块：左边两行（`TitleXLarge`「记生日」+ 一行三级色说明「提醒时间沿用新建记忆里的设置」），右边关闭圆钮 + 强调色对勾圆钮。标题左边缘与下方小节标题、卡片内文字对齐（sheet 外层还有 12dp 内边距）。
- **分组标题同样缩进 16dp** — 新增私有 `BdSectionLabel`，替掉原来只缩进 4dp 的 `SheetSectionLabel`。
- **卡片改实色** — `BdCard` 由 `surfaceVariant 45%` 改为实心 `colors.surface`，24dp 超椭圆、无描边无投影；卡片内边距 16dp，与 HyperOS 设置卡一致。
- **历法改分段控件** — 新增私有 `BdSegmented`（胶囊容器 `surfaceVariant 85%` + 4dp 内衬 + 选中段强调色填充），替代两个独立 `ToolChip`。
- **闰月改开关行** — 原来是一个整宽 `ToolChip` + 说明文字，现在收进卡片成为标准行：标题「生日在闰月」+ 副标题「没有闰月的年份自动按普通月过」+ 右侧 `SgSwitch`。
- **结果预览并入滚轮卡片** — 在滚轮下方、卡片内部，加一条发丝线再放预览行（蛋糕图标 + `BodyLarge` 一级色文字），不再浮在卡片外。

**3.12.3 → 3.12.4 的变化（合并成一张带框的卡片）** — 用户要求「把这个用框框起来，然后用线条把它们分离」：

- **三块内容合成一张卡** — 原来「TA 的名字」「历法」「生日」是三张各自独立的无边框卡片，标题浮在卡片外，视觉上散成一片。现在共用一个 `BdCard`，外面一圈 1dp 发丝描边（`colors.hairline` 90% 不透明）把它整体框住，内边距 16×14dp。
- **段间用发丝线分离** — 新增 `BdSeparator()`（1dp 线，上下各 14dp 留白），把名字 / 历法 / 生日 / 闰月 / 移除生日分开，取代原来的「卡片之间的空隙」。
- **段标题改卡内小标题** — 新增 `BdBlock(title, content)`，标题在卡片内部、内容上方，跟卡片左边缘对齐（`BdSectionLabel` 已删除）。闰月不再单独一张卡，成为同一张卡里的一段；「移除生日」同样降到最后一段。
- **预览行改为浅色药丸** — 原先是「发丝线 + 裸文字」，现在是 `accentSoft 60%` 底的 40dp 圆角条（14dp 超椭圆），随卡片宽度走，读起来像一个结果回显。
- **顺手修姓名过滤** — `ch != '\\n'` → `ch != '\n'`。原写法匹配的是反斜杠 + n 两个字符，会把姓名里的小写 n 一起吃掉（“Anna” 会变成 “Aa”）。

**Verification** — `:app:compileDebugKotlin`、`:app:testDebugUnitTest`（112 项）、`:app:assembleRelease` + debug 签名 `apksigner verify` 通过。**未接真机**，滚轮手感、农历换算、通知栏展示待装机确认。

## [S1] Problem

3.12.0 交付后用户要求（m01268）：「把记生日的功能改成添加到分类里，提醒时间共用新建记忆里面的提醒时间」。

原设计的问题：生日弹层内含独立的「每年自动提醒」，会覆盖 `reminderAt`/`reminderRepeat`；而「选项 → 提醒时间」又是另一套入口，两者状态互相踩。同时生日挂在「选项」里，与「分类」这个语义更贴的入口重复。

## [S2] Design

### S2.1 数据模型（未变）

`MemoryEntity` 的 `birthday: String = ""`（`@ColumnInfo(defaultValue = "''")`），Room v7 + `MIGRATION_6_7`。编码：

```
"1|calendar|year|month|day|leap|name"
 1  = VERSION
 calendar: 0 阳历 / 1 农历
 year: 出生年，0 = 不记（不显示年龄）
 month/day: 1..12 / 1..30（day 在换算时 clamp 到该月实际天数）
 leap: 0/1，农历闰月标记
 name: UTF-8 明文，输入时过滤 '|' 与换行
```

### S2.2 分类入口

`app/src/main/java/com/diary/app/data/db/MemoryCategories.kt`：`object MemorySections` 新增 `const val BIRTHDAY_ID = "birthday"`，`LIFE` 分组末尾追加 `MemoryCategory(BIRTHDAY_ID, "生日", Color(0xFFFF6F91))`。

`NewMemorySheet` 的分类面板里，`if (categoryId == MemorySections.BIRTHDAY_ID)` 时才渲染「生日日期」`SheetRow`（蛋糕图标 + 摘要 + 清除圆钮 / 箭头）。切走其他分类后该行消失，但已填的 `birthday` 值保留（切回还在），提交时照常带上。

### S2.3 提醒共用

- `BirthdayPickerSheet` 的签名收窄为 `(initialEncoded, onClose, onApply: (encoded) -> Unit, onClear)`，不再碰提醒相关状态。
- `ReminderScheduler.nextOccurrence`：`rule == 4`（每年）且 `memory.birthday` 是农历时，走 `BirthdayUtils.nextBirthdayMillis` 按农历推进；阳历生日直接用 `Calendar.add(YEAR, 1)`。保留 `rule == 5` 分支仅为兼容 3.12.0 已写入的旧数据。

### S2.4 只填生日也能保存

`canSave = content.isNotBlank() || images.isNotEmpty() || birthday.isNotBlank()`。提交时若 `content` 为空但有生日，用 `BirthdayUtils.display(birthday)` 兜底写进 `content`——否则列表卡片（`content.ifBlank { title }`）、搜索结果、详情页都会是空白。

## [S3] 边界与注意事项

- 农历仅覆盖 1900–2100；出生年滚轮上限为当前年份，超出范围或该年无闰月时 `lunarToSolar` 返回 null / 回退普通月。
- 「不记出生年」时不显示年龄（`ageText` 返回 null）。
- 生日不再自动创建提醒：要提醒就在「提醒时间」里设，并把重复设为「每年」，农历生日会自动按农历推进。
- 通知依赖 `POST_NOTIFICATIONS` 权限，在「提醒时间」里设置时走 `ensureNotificationPermission()`。
- 生日字段随 `BackupManager.buildJson` / `restoreJson` 一起导出还原（旧备份无该字段时用空串）。
