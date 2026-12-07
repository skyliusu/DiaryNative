# Liquid Glass 材质

## 来源

使用 [AndroidLiquidGlass / Backdrop 2.0.1](https://github.com/Kyant0/AndroidLiquidGlass)：

```gradle
implementation 'io.github.kyant0:backdrop:2.0.1'
```

- 库以 Compose 1.12 / Kotlin 2.4 编译
- 拾光当前 Kotlin 2.3.0；通过 `-Xskip-metadata-version-check` 编译并在 Gradle 中解析其 Compose runtime
- 若后续升级 Kotlin/KSP，可移除该兼容参数

## 实现

`ui/SgGlass.kt`：

```kotlin
Modifier.sgGlass(
    shape = SgShape.full,
    surfaceAlpha = 0f,      // 透明玻璃：不铺底色
    blurRadius = 18.dp,
    lensRadius = 24.dp
)
```

内部：

1. `rememberCanvasBackdrop` 画出页面同一套中性 `bg + bgGradient`（不再叠橙色径向光）
2. `drawBackdrop` 执行 `vibrancy()` + `blur()` + `lens()` + `Highlight` + `Shadow`
3. `onDrawSurface` **不再铺白色/深色玻璃底**，只保留极轻的镜面渐变；透出下面的背景
4. 低于 Android 13 时 `RuntimeShader` 不可用，库自动跳过折射；低于 Android 12 时跳过模糊，此时只剩高光/边框（透明玻璃在旧设备上会偏“清透”）

## 使用位置

- 首页记忆卡片：轻量 5dp 模糊，透明表面，不做逐卡折射，兼顾质感与 120Hz 滚动
- 悬浮底栏（页签胶囊 + 两侧圆钮）：18dp 模糊 + 24dp 折射 + 色散
- 页面右上动作圆钮
- 全局 `SgDialog`：30dp 圆角，24dp 模糊 + 32dp 折射；Dialog 窗口背景已设为透明，圆角外不再露方形底色
- `SgBottomSheet`（删除确认、分组、提醒、隐私 PIN 等）：悬浮 12dp，四角 30dp 圆角，24dp 模糊 + 32dp 折射
- 记忆详情页 / 全屏浮层：展开结束仍保留 30dp 大圆角，不再在 p=1 归零成直角
- 隐私空间：卡片、返回 / 搜索 / 布局按钮、详情页表面统一玻璃；PIN 验证面板沿用玻璃 Sheet
- 首页“撤销删除”浮条

## 形状

Backdrop 的边缘折射只支持 `CornerBasedShape`：

- 圆形 / 胶囊：`SgShape.full`
- 弹窗 / 底部面板：`SgGlassShape.popup` / `SgGlassShape.sheet`（RoundedCornerShape）
- 记忆卡片：仍用 `SgShape.large` 超椭圆，自动跳过 `lens`，保留 blur/vibrancy/highlight

## 性能

- 浮层（底栏 / 弹窗 / Sheet）数量有限，使用 18–32dp 模糊与折射
- 列表卡片只做 5dp 轻量模糊，不做逐卡折射，避免滚动时每张卡创建重 RenderEffect
- 弹窗 / Sheet 的窗口背景透明，圆角由内容层统一裁剪；Sheet 离屏幕底边 12dp，四角都可见
- 背景使用 CanvasBackdrop，不额外截屏、不创建全屏图层

## 3.7.0 外观开关

设置 → 个性化 → 材质与取色：

- 液态玻璃：关闭后所有 `sgGlass` 回落为实体表面
- 高斯模糊：关闭后保留折射 / 高光，不做 RenderEffect blur
- 莫奈取色：Android 12+ 从系统壁纸色生成完整调色板

底栏通过 `LayerBackdrop` 采样真实页面内容；详见 [appearance.md](appearance.md)。

## 3.5.2 修复

- 录屏中详情页 `sgContainerTransform` 在 p=1 时 `cornerRadius = 0`，展开完变成直角全屏矩形；现在改为从卡片圆角过渡到 **30dp resting 圆角**，始终保留大 R
- `SgAnimatedPage` 全屏浮层统一加 30dp 圆角裁剪
- `SgDialog` 设置透明 Window 背景，内容层 30dp 圆角
- `SgBottomSheet` 四角 30dp，悬浮 12dp
- 隐私页面和隐私详情补上玻璃按钮 / 卡片 / 内容表面

## 3.6.1 透明玻璃

- `SgGlass` 默认 `surfaceAlpha = 0f`，移除所有调用点的白色/深色玻璃底
- 只保留 blur / lens / vibrancy / 1dp 高光 / 阴影 / 极轻的顶部镜面渐变
- 弹窗、Sheet、底栏、卡片、隐私按钮均改为透明玻璃
- 透明后文字可读性依赖背景模糊与边框；Android 12 以下没有 RenderEffect，观感会更“清透”

## 3.6.2 米色根因

截图里卡片和底栏是暖米色，而不是透明后的页面灰。原因不是 `surfaceAlpha`，而是 `CanvasBackdrop` 在页面灰底上又画了一层 `accent` 橙色径向光：

- 橙色 `#FF6900` 以 7% 叠在白/浅灰上 → 暖米色
- 每张卡片、底栏都复用同一张 CanvasBackdrop，所以颜色完全一样
- 该层是不透明的，`surfaceAlpha = 0` 只能去掉表面底色，去不掉这层 backdrop

3.6.2 已移除橙色径向光，玻璃回到页面本身的中性灰。需要注意：CanvasBackdrop 仍然是“页面底色的副本”，不是屏幕实时内容；如果要在玻璃里看到被遮住的卡片/图片，需要改用 LayerBackdrop 捕获真实内容。

## 未验证

- 没有真机截图/录屏；玻璃在 HyperOS 上的实际观感、120Hz 滚动和低端机 GPU 成本需设备验证
- 低版本 Android 的降级效果仅依赖库的 `isRenderEffectSupported` / `isRuntimeShaderSupported`
