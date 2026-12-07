# 图片记忆详情：折叠画廊

## 效果

有图片的记忆详情改为图片优先布局：

- 顶部大图，24dp 圆角，4:5 画幅
- 多图时当前图向内收 12dp，后面压着下一张图，形成微信式“折叠”
- 左右滑动切换图片，右下角显示 `1/3` 计数
- 点大图打开全屏图片查看器
- 右上角删除当前图片
- 图片下方才是标题、日期 / 分类、标签；正文非空时再显示“原始输入”

示例见用户提供的 `Screenshot_2026-11-08-19-15-05-958_com.mt.pronto.jpg`：

- 大图居中
- 标题“图片记忆”
- 日期 + “随手记”分类
- 没有多余的文字卡片

## 实现

新增 [MemoryImageGallery.kt](../app/src/main/java/com/diary/app/ui/memory/MemoryImageGallery.kt)：

- `HorizontalPager` + `rememberPagerState`
- `beyondViewportPageCount = 1`
- 背景层绘制下一张图，透明度 0.58，当前页 `padding(12dp)` 露出折叠边
- `rememberThumbnail` 本地解码，不请求网络
- 当前页点击 → `onOpenImage`
- 右上角删除 → `onDeleteImage(images[currentPage])`
- 图片数量变化时把 pager 当前页收敛到有效范围

`MemoryDetailScreen`：

- 有图：gallery → title → date/category → tags → content（非空且不是标题）→ reminder
- 无图：保持原来的文字详情顺序
- 图片网格已移除，避免同一组图片出现两套交互
- 隐私记忆打开详情时也使用同一套画廊（FLAG_SECURE 仍由隐私页控制）

## 边界

- 图片只从本地 `rememberThumbnail` 读取；图片文件丢失时显示占位背景
- 删除当前图片后 pager 自动收敛；全部删完会回到普通文字详情
- 目前没有缩放手势 / 双击放大；全屏查看器负责大图浏览
- 没有真机截图验证折叠层在 HyperOS 120Hz 下的实际滑动观感
