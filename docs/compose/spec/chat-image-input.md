---
feature: chat-image-input
status: delivered
updated: 2026-11-03
source: refactor/hyper-architecture
---

# AI 助手「添加图片」入口

## Report

**What was built** — 对话页悬浮输入条新增「+ 添加图片」入口：系统 Photo Picker 多选（上限 `MAX_CHAT_IMAGES = 9`），复用 `ChatViewModel.attachImages` 的格式 / 大小校验与异步导入；待发送图片改为缩略图队列（处理中转圈、失败可点按重试、右上角移除）；发送按钮支持「纯图片消息」；发送后消息气泡直接显示图片缩略图，点开可看大图。

**Verification** — `:app:compileDebugKotlin`、`:app:testDebugUnitTest`（8 项）、`:app:assembleDebug`、`:app:assembleRelease` + debug 签名通过。**未接真机**，Photo Picker 与图片发送链路待装机确认。

## [S1] Problem

AI 对话页此前只有从系统分享进入的图片；输入条没有添加入口，草稿图片只是「🖼 文件名」文字 chip，不能预览、移除或重试；纯图片也无法发送（发送键只看文字）。

## [S2] Design

### S2.1 入口

`ChatInputBar` 输入条左侧新增 36dp 圆形「+」（`AddPhotoAlternate`，`accentSoft` 底）：

```kotlin
val pickImages = rememberLauncherForActivityResult(
    ActivityResultContracts.PickMultipleVisualMedia(maxItems = MAX_CHAT_IMAGES)
) { uris -> if (uris.isNotEmpty()) viewModel.attachImages(uris) }
```

点击 → `PickVisualMediaRequest(ImageOnly)`。Photo Picker 不需要存储权限；系统不支持时由 AndroidX 自动回退文档选择器。

### S2.2 草稿图片队列

- `DraftImage` 三态：`PROCESSING`（转圈）/ `READY`（缩略图）/ `FAILED`（红框 + 重试）。
- 右上角 X 移除；失败态点整张图重试。
- 缩略图走 `rememberThumbnail(path, 480)`，与消息气泡 / 编辑页共用 LruCache。
- 数量上限与格式 / 大小校验完全复用 `ChatViewModel`（png/jpg/jpeg/gif/webp，单张 ≤ 5MB，最多 9 张）。

### S2.3 发送

- 发送键启用条件：`!busy && (文字非空 || 存在 READY 图片)`；纯图片消息可发送。
- 处理中 / 失败的状态由 ViewModel 统一 toast 提示（原有逻辑）。
- `attachImages` 的相册元信息探测移到 `Dispatchers.IO`，一次选 9 张不会卡住输入条。

### S2.4 消息气泡

- `ChatBubble` 在正文上方显示最多一横排缩略图（76dp，横向滚动），点击 → `SgImageViewer` 大图。
- 文字为空时只显示图片；图片路径与历史会话 `MessageEntity.images` 兼容。

### S2.5 图片识别链路修复

用户反馈「添加图片进去不能用 AI 助手识别」，审计出三个问题：

1. **Agent 模式 LLM 只收到文本**：`AgentRuntime` 只把「用户附了 N 张图片，可用 image_analyze」写进 digest，图片本身没进 LLM 请求；模型不主动调工具就完全看不到图。
   → `ChatViewModel.runAgent` 先调用 `describeImages()`（视觉模型 + 图片 + 聚焦提示词）得到文字描述，把描述拼进 Agent 目标再启动；期间 `isLoading` 显示「正在思考」，失败给明确 toast。普通模式仍直接把图片放进请求。
2. **纯图片消息被部分模型忽略**：`AiAgent.complete` 在 `msg.content` 为空时只发一个 image part。
   → 自动补一条 text part「请识别并说明这张图片中的内容。」。
3. **图片处理中发送会被静默挡下**：用户点了发送，ViewModel 因 PROCESSING / FAILED 直接 return，只弹一个容易错过的 toast。
   → 输入条发送键在任意草稿未 READY 时禁用；全部 READY 才能发（纯图片也可发）。
4. **ViewModel 的 toast 在新对话页没有收集者**：`ChatViewModel.toasts` 是 SharedFlow，但页面从未 collect，
   「图片还在处理中」「模型可能不支持图片」「保存失败」等提示全部被丢弃，用户以为发送成功了。
   → `MemoryChatScreen` 增加 `LaunchedEffect(viewModel) { viewModel.toasts.collect { Toast... } }`。

同时补充模型能力提示：

- AI 设置 → 模型配置下方提示「图片识别需要视觉模型（gpt-4o / gpt-4o-mini / qwen-vl-max 等）；纯文本模型只能看到文字」。
- 附件时若模型名命中常见纯文本模型（deepseek / gpt-3.5 / qwen-turbo / qwen-plus / moonshot-v1 / llama / mixtral），一次性 toast 提醒换模型。
- 普通模式请求失败且本轮带图时，额外 toast「图片识别请求失败：请确认当前模型支持视觉输入」。
- Agent 失败会补一条可见的助手错误消息，不再只剩一个消失的「思考中」。
- 对话页现在统一收集 `ChatViewModel.toasts`，上述提示（以及原有的保存 / 上限 / 处理中提示）都能真正显示。

## [S3] Out of Scope

- 拍照（Camera）入口。
- 图片裁剪 / 编辑。
- 发送前的图片大小压缩（沿用现有 5MB 校验与采样解码）。

## Tasks

- [x] T1: 输入条「+ 添加图片」+ Photo Picker (covers: S2.1)
- [x] T2: 草稿缩略图三态 / 移除 / 重试 (covers: S2.2)
- [x] T3: 纯图片发送 + IO 校验 (covers: S2.3)
- [x] T4: 消息气泡图片 + 大图查看 (covers: S2.4)
- [x] T5: Agent 图片预识别 / 纯图默认指令 / 发送前置校验 / 模型提示 (covers: S2.5)
- [x] T6: 编译 / 测试 / debug + release 打包

## Journey log

- 2026-11-03：接入 Photo Picker、草稿缩略图、纯图片发送、气泡图片；debug / release 构建通过。
- 2026-11-03 晚：修复「图片不能被 AI 识别」——Agent 先视觉预识别、纯图补文字指令、未就绪图片禁止发送、补视觉模型提示与失败反馈。
