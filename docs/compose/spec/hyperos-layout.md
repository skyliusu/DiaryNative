---
feature: HyperOS 排版骨架（统一顶栏 + 页面网格 + 4dp 节奏）
status: delivered
updated: 2026-11-19
source: refactor/hyper-architecture
---

# HyperOS 风格排版重构（界面沿用新拟态）

## Report

**What was built** — 把全应用的「排版」收敛到一套 HyperOS 骨架令牌上，表面渲染（新拟态浮雕 / 玻璃态）一行未动：

1. **统一顶栏 `SgPageHeader`**（`ui/SgPageHeader.kt`，新增）：返回圆钮 + 标题 / 副标题 + 右侧动作区，替代 10 处各自手写的顶栏 Row。配 `SgPageBackButton` / `SgHeaderActionButton` 两枚同尺寸同表面的圆钮。
2. **排版令牌**（`SgSpacing` 新增）：`headerVertical=8` / `headerButton=40` / `headerGap=12` / `headerActionGap=8` / `listTop=8`，顶栏从「16dp 或 20dp 边距 + 10dp 竖距」的散值统一到 **20dp 网格 + 8dp 竖距 = 56dp 工具栏节奏**。
3. **内容网格归一**：页面左右边距统一 20dp（原对话页 / 瀑布流 16dp），列表首项距顶栏 8dp（原 4/6/10/14 混用），列表项距 12dp（原瀑布流 10、气泡 14、时间轴 10）。
4. **纵向节奏落 4dp 刻度**：详情页区块间距 22/26→24、标题下 10→12、Hero 上 6→8、底部避让 90→88；设置行 13/14→12/16；三处分区标签各自的 6/10/2dp 收敛到刻度。
5. **字阶零改动**：全应用文字仍只经 `SgTextRole` 8 档渲染，本次未新增游离 `sp`（图谱 Canvas 绘制字号除外，属图形不属排版）。

净效果：**-484 / +200 行**（含新增组件文件），手写顶栏样板删除 10 份，`SgIcons.ArrowBack` 的引用从 10 处收敛到 `SgPageHeader` 一处。

## [S1] Problem

- **顶栏 10 套手写实现**：主页（`MemoryPageScaffold`）20dp/10dp、设置（`SettingsScaffold`）`start=8 end=16 top=4 bottom=2`、工具箱（`ToolScaffold`）20dp/10dp、时间轴 / 回收站 / 隐私 / 历史 / 对话 16dp/10dp、详情顶栏 16dp/10dp、更多选项 `start=8 end=16 top=4 bottom=6`。同是「返回 + 标题」，网格线、竖距、返回钮与标题的间距（4dp vs 12dp）全都不一致，跨页切换时标题左缘跳动。
- **页面网格两套**：列表页 20dp、对话页与瀑布流 16dp；同一页里瀑布流 16dp、列表 20dp，切换布局时卡片边缘错位 4dp。
- **纵向节奏脱离 4dp 刻度**：列表顶 4/6/8/10/14 混用、项距 10/12/14 混用、详情页 22/26/18/14/6/90 散值——`SgSpacing` 早已声明「4dp 基准，全应用只允许使用该档位」，但页面骨架从未执行。
- **返回钮实现不一致**：有的 `sgSkeuSurface(elevation=4)`、有的裸 `clip` 无表面、图标 19/20/21dp 三种。

## [S2] Design

### S2.1 顶栏骨架 `SgPageHeader`（`ui/SgPageHeader.kt`）

```
|← 20dp →|返回40|12| 标题/副标题（weight 1）        |8| 动作40 … |← 20dp →|
|← 上 8dp →|                                   |← 下 8dp →|
```

| 参数 | 语义 |
|---|---|
| `title` / `subtitle` | 标题用 `TitleLarge`；根页面（记忆 / 分组 / 提醒）传 `titleRole = TitleXLarge` 走大标题 |
| `onBack` | 非 null 渲染 40dp 返回圆钮（`SgPageBackButton`）；根页面传 null |
| `titleIcon` | 标题左侧小图标（隐私页锁标），18dp |
| `actions` | 右侧动作区，null 不占位；间距 `headerActionGap=8dp` |

- **只管版式不管皮肤**：圆钮表面走既有 `sgSkeuSurface(elevation=4)`，与原 6 处手写返回钮同表面；调用方的删除钮（历史页 44dp 危险色）、玻璃动作钮（隐私页）仍由各自传入 `actions`，新拟态 / 玻璃态分工不变。
- **副标题 `maxLines=1`**：工具箱子页副标题最长 14 字（"连续拍照或多页相册，AI 提取文字" 15 字），20dp 网格下标题区 ≥200dp，单行足够；原实现的 2 行是未约束的遗留。

### S2.2 迁移矩阵（10 处手写顶栏 → 1 处）

| 页面 | 原边距 | 原返回钮 | 现状 |
|---|---|---|---|
| 记忆 / 分组 / 提醒（`MemoryPageScaffold`） | 20/10 | 无（动作钮 `sgSkeuWhite` 6dp） | `SgPageHeader(TitleXLarge)` + `SgHeaderActionButton` |
| 设置 8 子页（`SettingsScaffold`） | 8-16/4-2 | 裸 clip 无表面，图标 21dp | `SgPageHeader(title, onBack)` |
| 工具箱 7 子页（`ToolScaffold`） | 20/10 | `ToolBackButton` 19dp | `SgPageHeader(title, subtitle, actions)`；`ToolBackButton` 删除 |
| 对话 | 16/4-8 | 19dp | `SgPageHeader` + 2 枚 `SgHeaderActionButton`（历史 / 新建，新建钮保留 `onGloballyPositioned` 供容器变换） |
| 时间轴 / 回收站 / 隐私 / 历史对话 | 16/10 | 20dp | `SgPageHeader`（回收站条数进 `actions`，隐私锁标进 `titleIcon`） |
| 详情顶栏 | 16/10 | `DetailCircleButton` | `SgPageHeader(title="")`；标题在下方 Hero 区 |
| 更多选项 | 8-16/4-6 | 裸 clip 21dp | `SgPageHeader(title, onBack)` |

### S2.3 页面网格与纵向节奏

| 令牌 | 值 | 统一前 |
|---|---|---|
| 页面左右边距 | 20dp（`SgSpacing.screenHorizontal`） | 对话页、两处瀑布流为 16dp |
| 列表首项距顶栏 | 8dp（`SgSpacing.listTop`） | 4 / 6 / 10 / 14dp |
| 列表项距 | 12dp（`SgSpacing.cardGap`） | 瀑布流 10、气泡 14、时间轴 10、历史详情 10 |
| 分区块间距 | 24dp（`SgSpacing.sectionGap`） | 详情页 22 / 26dp |
| 设置行竖距 | 12dp（`SgSpacing.md`） | 13dp；动作行 14→16dp |
| 分区标签 | 底 4 / 8dp | 设置底 6、工具箱叠 8+2、时间轴 10/2 |

### S2.4 明确不动的

- **表面渲染**：`sgSurface` / `neumConvex` / `glassConvex` / `sgSkeuSurface` 全部原样——「界面沿用新拟态」。
- **字阶**：`SgTextRole` 8 档不动，不新增 `sp`。
- **1-3dp 光学值**：发丝线、文字内缩、色点间距属微调不属排版骨架，保留。
- **组件内部 padding**：卡片内 16dp（`cardPadding`）、弹层内边距等在令牌刻度内，保留。

## Verification

- `:app:compileDebugKotlin` BUILD SUCCESSFUL。
- `:app:testDebugUnitTest` PASS（13 个测试类 / 112 项）。
- `:app:assembleDebug` BUILD SUCCESSFUL。
- **未接真机**：顶栏跨页一致性、瀑布流切列表的边缘对齐需上机目检。

## Notes

- 仓库 `.gitattributes` 把 `*.png` / `*.apk` 声明为 LFS 而本机无 git-lfs，已用 `git config filter.lfs.{clean,smudge,process,required}` 降级为直通（不动 `.gitattributes`），`git status` / `diff` 方可读。
- 构建环境为本机新配：Gradle 8.11.1（`/opt/gradle`）、platform-36（`/opt/android-sdk`）、`local.properties` 指向本机 SDK、`~/.gradle/gradle.properties` 覆盖 `org.gradle.java.home` 与 `android.aapt2FromMavenOverride`（x86_64 aapt2 走 qemu 包装）。
