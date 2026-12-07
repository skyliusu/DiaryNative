---
feature: hyperos-120fps
status: delivered
updated: 2026-11-02
source: refactor/hyper-architecture
---

# 120Hz 过渡动画性能优化

## Report

**What was built** — 针对「过渡动画太卡」做了一轮性能审计：修掉 6 类每帧重组 / 每帧全屏重绘 / 多层全屏合成，页面转场从 3 层 `AnimatedVisibility` 合成改为**单 graphicsLayer**，编辑弹层去掉整层 alpha 离屏层，装饰性渐变从 120fps 降到 30fps；首次打开前先等两帧完成冷组合。另出 release 签名包（debug 签名）用于公平测 120fps。

**Verification** — `:app:compileDebugKotlin`、`:app:testDebugUnitTest`（8 项）、`:app:assembleDebug`、`:app:assembleRelease` 全部通过；release 包已用 debug keystore 签名（v2/v3）并确认包含最新代码。**未接真机**（`adb devices` 为空），帧率需装机确认。

## [S1] Problem

HyperOS 转场接好后，用户反馈「过渡动画太卡」，要求优化到 120 帧。

120Hz 的帧预算只有 **8.3ms**，卡顿通常不是动画曲线，而是三类问题：

1. **动画值在组合阶段被读取** → 每帧重组（甚至重排）；
2. **大面积逐帧重绘**（全屏动态渐变、整页 alpha / clip）；
3. **多层全屏图层叠加合成**。

## [S2] Design

### S2.1 根因 1：装饰渐变每帧重组（影响最大）

`Modifier.sgAnimatedGradient` 原先：

```kotlin
val animated by transition.animateFloat(...)   // ← 组合阶段读值
val progress = if (reduced) 0f else animated
return drawBehind { ... progress ... }
```

全应用每个渐变面（全屏聊天背景、每条用户气泡、主按钮、发送键、头像…）都会**每帧重组调用方**。聊天页一屏几十个气泡，120Hz 下几乎等于每帧重组整页。

修法：

```kotlin
val raw = transition.animateFloat(...)          // 只拿 State，不在组合读
val progress = remember(raw) {
    derivedStateOf { if (reduced) 0f else quantize(raw.value) }  // 30fps 量化
}
return drawBehind { val p = progress.value; ... }  // 只在绘制阶段读
```

- `derivedStateOf` 只在量化值变化时让绘制失效 → 装饰渐变 30fps，肉眼不可见（6–12s 才走完一轮）；
- 动画帧不重组、不重排，只触发局部重绘。

同批修复的「组合阶段读动画值」：

| 位置 | 原问题 | 修法 |
|---|---|---|
| `SgSpinner` | 每帧重组 | 角度改在 `Canvas` 绘制阶段读 |
| `ThinkingParticles` | 思考时每帧重组整条消息 | 旋转角在 `Canvas` 内读 |
| `SgDialog` | `progress.value` 作组合条件 + scale/alpha 在组合算 → 进出场每帧重组整个弹窗 | 新增 `render` 状态控制组合；scale+alpha 合并进一个 `graphicsLayer`，只读绘制 |
| `sgInteractive` | 按压缩放在组合读 → 每次按压每帧重组 + 重排 | 改到 `graphicsLayer` 绘制阶段 |
| `SgSwitch` | 滑块 `offset` + 轨道 alpha 在组合读 | `translationX` + alpha 都改到 `graphicsLayer` |

### S2.2 根因 2：多层全屏合成

- 全屏浮层原先 `AnimatedVisibility + fadeIn + slideIn + scaleIn`，三种效果各带一层 `graphicsLayer`，整页最多 **3 层全屏 RenderNode** 叠加。
  改为 `SgAnimatedPage`：一个 `graphicsLayer` 同时写 `alpha / translationX / scale`，进度只在绘制阶段读；整页只多 **1 层**。
- 编辑弹层原先外层层 alpha（整页离屏） + 内容层 alpha（第二个整页层）。
  外层改为用 `drawRect(color, alpha)` 直接画背景色（不建层），只保留内容层一个 alpha 层。
- 底部弹层遮罩由 `graphicsLayer.alpha` 改为 `drawBehind { drawRect(alpha=...) }`，少一层全屏层。
- 页签切换去掉旧页的 `scaleOut(1.04)`，少一层。

### S2.3 根因 3：冷组合和动画抢同一帧

首次打开编辑弹层 / 设置页 / 对话页时，页面组合 + 测量 + 类加载本身就重；如果动画在同一帧启动，前几帧必然掉。

- `SgAnimatedPage`：先把页面组合出来并画一帧，`withFrameNanos` 等两帧后再启动 tween；
- `NewMemorySheet`：`sheetProgress` 启动前同样等两帧（此时进度 0，弹层完全透明，不会闪）。

### S2.4 其它

- 缩略图增加 8MB `LruCache`（按 path + 采样尺寸）：列表 → 编辑弹层复用同一张 Bitmap，转场期间不再磁盘解码 + 纹理上传。
- `MainActivity / MemoryDetailActivity` 在 `onResume` 重新请求最高刷新率（系统从后台回来可能降回 60）。
- 页签切换保留「新页 fade+scale / 旧页 fade」。

### S2.5 120 帧的现实边界

App **不能强制**超过屏幕刷新率，只能：

1. 请求设备最高刷新率（`preferredRefreshRate` + Android 15 的 `View.setRequestedFrameRate`）；
2. 把每帧工作量压到 8.3ms 以内。

因此新增 release 构建用于性能验收：debug 包带 `debuggable=true`，ART / Compose 都有额外开销，**不代表真实帧率**。release 包未开启 R8（避免 Room / 金标联盟反射风险），但已显著轻于 debug。

## [S3] Out of Scope

- 开启 R8 / 生成自定义 Baseline Profile（需真机 Macrobenchmark）。
- 思考粒子的 30fps 量化（画布仅 128×56dp，开销可接受）。
- 全局「转场期间冻结装饰动画」开关（当前 30fps 量化已足够）。

## Tasks

- [x] T1: 性能审计与设计文档 (covers: S1/S2)
- [x] T2: 渐变 / Spinner / 粒子 / Dialog / 按压 / 开关改为绘制阶段读值 (covers: S2.1)
- [x] T3: `SgAnimatedPage` 单层整页转场并替换 12 处 (covers: S2.2)
- [x] T4: 弹层背景 / 遮罩去层，页签去 scaleOut (covers: S2.2)
- [x] T5: 首次打开等两帧再启动动画 (covers: S2.3)
- [x] T6: 缩略图 LruCache + onResume 高刷请求 (covers: S2.4)
- [x] T7: 编译 / 单测 / debug + release 打包 + release 签名 (covers: S2.5)

## Journey log

- 2026-11-02：完成审计与改造；debug / release 均构建通过；release 包 14.2MB、debug 签名。待真机看 High Refresh Rate 白名单与帧率。
- 2026-11-07：回退离线 OCR 后复核，120Hz 实现完整未受影响；补掉最后两处组合阶段读动画值
  （`SgTextField` 边框色、`ChatInputBar` 发送键底色），改为绘制阶段读；全项目已无 `by animate*AsState`。
  重新签出 `app-release-120fps.apk`（debug keystore，v2/v3 通过）用于真机帧率验收。
