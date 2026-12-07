# 外观：液态玻璃 / 高斯模糊 / 莫奈取色

## 入口

设置 → 个性化 → **材质与取色**。

三个开关都会立即写入 `agentdai_settings`，`SgTheme` 通过 `SharedPreferences` 监听器实时刷新，不需要重启。

| 开关 | 默认 | 行为 |
| --- | --- | --- |
| 液态玻璃 | 开 | 透明折射、边缘高光、阴影 |
| 高斯模糊 | 开 | 玻璃后的内容做 RenderEffect 高斯模糊 |
| 莫奈取色 | 关（Android 12+ 可开） | 系统壁纸动态色替换拾光橙 |

## 液态玻璃开关

`AppearancePrefs.KEY_GLASS = "glass_effect_enabled"`：

- 开：`SgGlass` 走 Backdrop 的 `drawBackdrop`
- 关：`SgGlass` 直接返回 `.background(colors.surface, shape)` 实体表面
- 底栏、卡片、弹窗、Sheet、隐私按钮全部生效
- 关闭时，MainActivity 也不再创建页面内容捕获图层

## 高斯模糊开关

`AppearancePrefs.KEY_BLUR = "gaussian_blur_enabled"`：

- `SgGlass` 的 `effects` 中只有开启时才执行 `blur(radius)`
- 底栏使用真实页面内容层（`LayerBackdrop`）做高斯模糊，不再是固定页面底色
- 关闭后仍保留折射 / 高光，只是不模糊
- 低端机可关闭以降低 RenderEffect 成本

### 真实模糊的边界

- 底栏左右圆钮 / 中间胶囊：采样 `MainActivity` 的页面内容层，能看到被模糊的卡片
- **记忆 / 分组 / 提醒页、记忆详情页**：采样各自的**真实背景层**（`LocalSgPageBackdrop`），卡片玻璃模糊的就是页面上真正画着的背景
- 卡片玻璃的 backdrop 优先级：`backdropOverride` → `LocalSgPageBackdrop` → 合成底色副本
- `Dialog` 是独立 Window，无法直接共享 Activity 的 LayerBackdrop

#### 背景层的结构约束

`layerBackdrop` 的录制内容是 `drawContent()`，即该节点的**子节点**。因此背景必须单独包一层：

```kotlin
Box(Modifier.fillMaxSize().layerBackdrop(pageBackdrop)) {   // 外层：只负责录制
    Box(Modifier.fillMaxSize().background(bg).sgAnimatedGradient(...))  // 内层：被录制的背景
}
Box(Modifier.fillMaxSize()) { /* 内容 / 卡片 */ }           // 兄弟层：不进录制，避免自引用
```

若把卡片放进被录制的层，卡片会采样到自己（自引用）。

#### 记忆页背景

`MemoryPageScaffold` 现在自己画背景（`bg` + `sgAnimatedGradient(bgGradient)`），与对话页一致；
此前记忆页背景是纯平 `colors.bg`，玻璃模糊平底不会有任何可见效果。

## 莫奈取色

`AppearancePrefs.KEY_MONET = "monet_color_enabled"`：

- Android 12（API 31）+ 读取 `android.R.color.system_accent1_*` / `system_neutral1_*`
- 不引入 Material Components
- 强调色：浅色用 `accent1_600`，深色用 `accent1_200`
- 页面 / 卡片 / 文字：`neutral1_*`
- 语义色（危险红）保持拾光自己的红，不跟随壁纸
- 资源缺失或低版本逐项回落到 `shiGuangPalette(dark)`

## 实现文件

- [AppearancePrefs.kt](../app/src/main/java/com/diary/app/AppearancePrefs.kt)
- [ShiGuangTheme.kt](../app/src/main/java/com/diary/app/ui/ShiGuangTheme.kt)
- [SgGlass.kt](../app/src/main/java/com/diary/app/ui/SgGlass.kt)（`LocalSgPageBackdrop`）
- [MainActivity.kt](../app/src/main/java/com/diary/app/MainActivity.kt)（LayerBackdrop）
- [MemoryChrome.kt](../app/src/main/java/com/diary/app/ui/memory/MemoryChrome.kt)（`MemoryPageScaffold` 背景层）
- [MemoryDetailScreen.kt](../app/src/main/java/com/diary/app/ui/memory/MemoryDetailScreen.kt)（详情背景层）
- [PersonalizationScreen.kt](../app/src/main/java/com/diary/app/ui/memory/PersonalizationScreen.kt)

## 记忆背景（3.9.0）

设置 → 个性化 → 记忆背景：默认流动渐变 / 6 纯色 / 4 张程序绘制风景照 / 相册自定义图。
玻璃的模糊目标就是当前选中的背景；详见 [memory-background.md](memory-background.md)。

## 未验证

- 没有真机验证 HyperOS 的 `system_accent1_*` 取值和壁纸切换后的颜色刷新
- 没有验证 LayerBackdrop 底栏模糊在 120Hz 上的开销
- 低版本 Android 没有 RenderEffect，模糊开关实际不产生模糊
