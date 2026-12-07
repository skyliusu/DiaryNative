---
feature: custom-icons
status: delivered
updated: 2026-11-03
source: refactor/hyper-architecture
---

# 应用内图标重设计（SgIcons）

## Report

**What was built** — 全应用图标从 Google Material Icons 换成一套自绘的 `SgIcons`：39 枚 24×24 线性图标，统一 1.8px 描边、圆角端点 / 圆角连接；替换了 13 个文件、93 处图标引用，并移除了体积较大的 `androidx.compose.material:material-icons-extended` 依赖。生成了一张图标总览图用于视觉校对：`docs/mockups/sg-icons.png`。

**Verification** — `:app:compileDebugKotlin`、`:app:testDebugUnitTest`（8 项）、`:app:assembleDebug`、`:app:assembleRelease` + debug 签名通过；已确认 APK 内不再包含 `androidx.compose.material.icons` 类。**未接真机**，图标在真实字号 / 深色模式下的观感待装机确认。

## [S1] Problem

应用内图标全部来自 Material Icons（Outlined / Filled / AutoMirrored 混用），与 HyperOS / MIUI 的视觉语言不统一：线宽、圆角、视觉盒、填充规则都由 Google 图标决定；同时 `material-icons-extended` 是一份体积很大的依赖。

## [S2] Design

### S2.1 统一规格

| 项 | 规格 |
|---|---|
| 网格 | 24×24，主体收在 4–20 的视觉盒 |
| 描边 | 1.8px，`StrokeCap.Round` / `StrokeJoin.Round` |
| 填充 | 除 `MoreHoriz` 点状图标外全部无填充 |
| 颜色 | 只用黑色绘制，由 `SgIcon` 的 `ColorFilter.tint` 着色 |
| 隐喻 | 与 Material 图标一一对应，不改变用户已有认知 |

### S2.2 `SgIcons`（`ui/SgIcons.kt`）

- `lineIcon(name) { ... }`：描边图标构造器；`filledIcon` 用于三个点的 `MoreHoriz`。
- 内部工具：`PathBuilder.circle(cx, cy, r)`（四段三次贝塞尔逼近圆）、`roundRect(l, t, r, b, radius)`（二次贝塞尔圆角）。
- 39 枚：Add / Close / Check / DoneAll / Search / MoreHoriz / ChevronRight / ArrowBack / ArrowDownward / Send / Description / Folder / Label / ContentPaste / Edit / Share / DeleteOutline / Archive / Lock / Alarm / NotificationsActive / History / Today / EventNote / Refresh / AutoAwesome / Bolt / Visibility / VisibilityOff / AddPhotoAlternate / Image / Settings / Tune / GridView / ViewAgenda / CheckCircle / Circle / Info / ErrorOutline。
- 注意：Compose `PathBuilder` 的曲线方法是 `curveTo` / `quadTo`，不是 `Path` 的 `cubicTo` / `quadraticBezierTo`；`moveTo` / `lineTo` / `close` 是成员函数，不要额外 import。

### S2.3 替换

- 对 13 个 Kotlin 文件做机械替换：`Icons.*` → `SgIcons.*`；`ui` 包内无需 import，其余文件补 `import com.diary.app.ui.SgIcons`。
- 删除全部 `import androidx.compose.material.icons.*`（91 行），移除 `material-icons-extended` 依赖。
- `SgIcon` 的签名不变（`ImageVector` + tint），所有调用点无需改布局；尺寸仍按 22 / 20 / 18 / 14dp 使用。

### S2.4 校对

- 用 Python 解析 `SgIcons.kt` 的路径指令生成 HTML 总览，Edge headless 截图成 `docs/mockups/sg-icons.png`。
- 检查项：线宽一致、视觉重量一致、齿轮的 8 个齿向外、日历 / 通知 / 编辑等隐喻清晰、深色模式靠 tint 自动适配。
- 发现并修正：`Settings` 的 4 条斜齿原本落在内圈，看起来像太阳；改为从外圈向外。

## [S3] Out of Scope

- 桌面启动器图标（`mipmap`）与开屏图片。
- 品牌 4 角星 Logo（已是自绘 `sparkleShape`，与 `AutoAwesome` 同源）。
- 彩色 / 双色图标、动态图标。
- RTL 镜像（当前中文界面；`ArrowBack` / `Send` 不自动镜像）。

## Tasks

- [x] T1: 设计文档与图标规格 (covers: S2.1)
- [x] T2: `SgIcons` 39 枚 + 圆 / 圆角工具 (covers: S2.2)
- [x] T3: 全量替换 93 处引用并清理 Material Icons 依赖 (covers: S2.3)
- [x] T4: 生成图标总览并修正 Settings 齿形 (covers: S2.4)
- [x] T5: 编译 / 测试 / debug + release 打包 (covers: 全部)

## Journey log

- 2026-11-03：完成 SgIcons 设计与全量替换；debug / release 构建通过；图标总览见 `docs/mockups/sg-icons.png`。
