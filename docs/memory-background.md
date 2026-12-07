# 记忆页背景选择

## 入口

设置 → 个性化 → **记忆背景**。

## 选项

| 选项 | id | 内容 |
| --- | --- | --- |
| 流动渐变（默认） | `gradient` | 页面底色 + `bgGradient` 11s 流动，玻璃模糊它 |
| 纸白 / 浅灰 / 奶油 / 天蓝 / 豆沙绿 / 绯粉 | `solid:*` | 纯色块，深色模式有专用深色 |
| 云海 / 海面 / 沙丘 | `scene:*` | 内置照片素材（assets 内 1080×1920 JPEG） |
| 从相册选择 | `file:<path>` | 系统图片选择器，复制进私有目录后使用 |

实现：[MemoryBackgrounds.kt](../app/src/main/java/com/diary/app/ui/memory/MemoryBackgrounds.kt)。

## 风景照：3.15.1 起改为内置照片素材

3.15.1 之前内置风景是用 `Canvas` 现场绘制的（渐变天空 + 山脊 / 沙丘曲线），
观感偏「插画感」，与真实照片差距明显。现在改为随包分发的实拍/渲染图：

- 位置：`app/src/main/assets/backgrounds/`，三张 1080×1920 JPEG（约 1.0MB）
- 云海 `bg_cloudsea_v3.jpg` / 海面 `bg_ocean_v3.jpg` / 沙丘 `bg_dune_v3.jpg`
- `loadSceneBitmap` 解码顺序：内存 LruCache → `filesDir/backgrounds/` 磁盘缓存
  → **assets 直接解码**（不复制进应用目录，省一份重复存储）→ `drawScene` 兜底并写缓存
- 文件名带 `_v3` 是为了绕过旧磁盘缓存（3.14.9 已缓存过 `_v2` 的绘制结果）

`drawScene` 仍保留 `_v2` 的四个绘制函数（含已从列表移除的**晨曦**），仅作 assets 缺失时的兜底；
`drawScene` 开头把 `_v3.jpg` 映射回 `_v2.jpg` 再分派。

「晨曦」已从选择列表移除：没有对应实拍素材，和真实照片并排时画风明显不搭。

## 玻璃与高斯模糊的联动

`MemoryPageScaffold` 的背景层只包背景（不包卡片），卡片玻璃通过
`LocalSgPageBackdrop` 采样这一层：

- 默认流动渐变：模糊的是流动色带
- 纯色：模糊后仍是纯色（等于无模糊收益，但视觉一致）
- 风景 / 相册图：卡片玻璃真的会透出模糊后的照片

「高斯模糊」开关已在 3.14.9 去掉：模糊恒开，转场期间降到 60% 半径保帧率。

## 3.9.6 修复：切换背景不即时生效

三处 `remember { memoryBackground(...) }` 只在首次组合读一次偏好，改完后要换页才刷新。

修复：记忆页骨架（`MemoryPageScaffold`）、记忆详情、新建/编辑弹层都注册
`SharedPreferences.OnSharedPreferenceChangeListener`，监听 `KEY_MEMORY_BACKGROUND`，
改动即时写回 `backgroundId` 状态并触发重组；风景照随 `remember(backgroundId)` 重新解码。
新建/编辑弹层同时补上纯色背景的图片层分支（此前纯色只走 drawBehind）。

## 3.9.2 修复：打开记忆时的白色背景

3.9.1 引入的静态采样层 `background(colors.bg)` 是常驻整屏的，
页面一组合它就铺满，容器变换还没展开时先看到一屏白。

修复：

- 该层改为按 `transitionProgress` 门控 `graphicsLayer.alpha`（p=0 全透明）
- 层内按所选背景渲染：纯色 / 风景 `Image` / 相册图 / 默认 `colors.bg`
- 风景照 `loadSceneBitmap` 预解码后进层；drawBehind 只画默认渐变 / 纯色，图片分支跳过

## 新建 / 编辑记忆弹层（3.9.1）

`NewMemorySheet` 与记忆详情页的容器变换弹层使用同一套背景选择：

- 展开动画期间沿用 `drawBehind` 按 `paletteBg / bgGradient` 淡入（0 重组转场不变）
- **风景照**：`loadSceneBitmap` 预解码后作为 `Image` 层随进度淡入
- **自定义图片**：复用 `UserImageBackground`（IO 线程下采样解码）
- **纯色**：`drawMemoryBackgroundWithAlpha` 直接按进度画 solid 色
- 转场未完成时先透出主页背景，展开完即所选背景

## 缩略图

选择器里的风景缩略图走 `MemoryBackgrounds.loadSceneThumbnail(context, id, 232, 256)`：
复用 `loadSceneBitmap` 的解码结果再缩放，不再为缩略图重跑一遍 Canvas 绘制。
显示在 116×128dp 的 `SuperellipseShape(18.dp)` 卡片里，底部叠暗渐变 + 左下名称 + 右上选中圆勾。

## 边界

- 相册图复制一份到 `filesDir/backgrounds/user_*.jpg`，重启后仍可用；不跟随壁纸变化
- 自定义图片没有去重 / 清理入口；再次选择新图会生成新文件，旧文件暂不删除
- 深色模式：纯色用 `darkColor`；风景 / 相册图不随深色变化（图就是图）
- 未真机验证：3 张照片壁纸的实际观感、玻璃模糊在照片上的透明度、缩略图加载耗时、滚动性能
