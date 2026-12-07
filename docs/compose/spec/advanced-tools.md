# 拾光 3.2 工具箱与隐私增强

## 入口

- 记忆页右上「更多 → 工具箱」
- 设置 → 偏好配置 → 工具箱
- 工具箱内部：文档扫描、AI 周报/月报、全局搜索、关系图谱、加密备份/WebDAV、日历同步

## 视觉语言（3.11 统一）

工具箱 6 个子页与记忆页共用同一套外壳（`ToolChrome.kt` + `MemoryChrome.kt#SgPageBackgroundLayer`）：

- **背景**：与记忆页同一份「记忆背景」（纯色 / 风景 / 自定义图 / 流动渐变），实时跟随偏好切换
- **玻璃**：所有卡片、胶囊、返回钮走 `sgGlass` 透明玻璃，采样真实背景层做模糊与折射
- **圆角**：卡片 `SuperellipseShape(24.dp)`，图标容器 `size/2.6` 超椭圆，按钮 / 筛选统一胶囊
- **标题区**：44dp 玻璃返回圆钮 + 标题 / 副标题 + 右侧动作（loading 指示）
- **工具箱首页**：数据概览卡（记忆 / 含图片 / 带标签）+ 两列磁贴网格，替代原来的长条列表

## 数据层

Room 升级到 **6**：

```sql
ALTER TABLE memories ADD COLUMN tags TEXT NOT NULL DEFAULT '[]';
ALTER TABLE memories ADD COLUMN imageLabels TEXT NOT NULL DEFAULT '[]';
```

- `tags`：`人物:张三` / `地点:上海` / 普通标签 `旅行`，最多 12 个
- `imageLabels`：AI 生成的图片关键词，最多 24 个
- 列表搜索同时匹配 title / content / tags / imageLabels
- 备份、数据导出、MemoryCodec 均包含这两个字段

## 文档扫描

- 相机：`ActivityResultContracts.TakePicture` + FileProvider `cache/camera/`
- 相册：Photo Picker 多选，最多 9 页
- 识别：`AiAgent.complete` 视觉模型，多页一次发送，要求逐页保留段落
- 识别后可编辑；标题优先 AI 生成，失败回落首行
- 保存为普通记忆，自动带 `文档扫描` 标签，正文进入 Room 搜索

限制：没有本地 OCR / ML Kit，需要支持图片输入的 AI 模型。

## AI 周报 / 月报

- 近 7 / 30 天切换，打开页面自动生成，可重新生成
- 只统计非隐私、未删除记忆
- 提示词覆盖：记录概览、情绪与主题、未完成/跟进、建议
- 结果按天缓存于页面内；切换周期重新请求

限制：没有后台定时生成/推送，属于“打开时自动总结”。

## 全局搜索

- 本地：记忆（标题/正文/标签/图片索引）、对话标题与消息命中的会话、识记
- 标签快捷筛选
- AI 语义：把候选记忆摘要发给模型，让模型返回匹配 id
- 以图搜：视觉模型生成关键词 → 本地索引 + 语义搜索
- 图片索引：批量给带图记忆生成 `imageLabels`，一次 8 条，可重复

限制：语义搜索是 AI 重排而非向量索引；图片搜索依赖先建立索引。

## 关系图谱

- 在记忆编辑页添加 `人物:name` / `地点:name` / 普通标签
- 图谱按类型聚合，Canvas 画中心与节点，下面按标签列出关联记忆
- 点击记忆进入详情

限制：人物/地点来自手动标签，不做自动实体抽取。

## 加密备份 / WebDAV

- JSON：记忆、标签、图片索引、分组、会话、消息、识记
- 范围：全部 / 不含隐私 / 仅隐私
- 加密：PBKDF2WithHmacSHA256（120000 次，256 bit）+ AES-GCM；文件头 `SGB1`
- 本地：CreateDocument 导出 `.sgbk`，OpenDocument 恢复
- WebDAV：OkHttp PUT/GET，Basic Auth
- 自动：每天首次打开时上传一次；密码/WebDAV 密码用 Android Keystore 加密后存 SharedPreferences
- 恢复：重新分配 id，保留标签/隐私/提醒；分组做旧 id → 新 id 映射

图片：
- 备份页可打开「包含图片」；只打包单张 ≤3MB、总计 ≤30MB 的文件，Base64 嵌入 JSON
- 恢复时写入 `filesDir/backup_images/` 并改写记忆图片路径
- 超过限制的图片不会嵌入，仍保留原路径

限制：
- “定时”是打开应用时触发，不使用 WorkManager/AlarmManager
- 恢复是追加导入，不做去重

## 日历同步

- Manifest 增加 `READ_CALENDAR` / `WRITE_CALENDAR`，运行时申请
- 导出：未来有提醒、未归档、非隐私的记忆 → 系统主日历，记录 eventId 以便更新
- 导入：未来 30 天系统日历事件 → 带提醒的记忆，按 eventId 去重，跳过拾光自己导出的事件
- 不会导出隐私记忆，避免泄露到系统日历

限制：手动“导出/导入”合并成双向，不是实时增量同步。

## 隐私增强

- 隐私空间 / 隐私回收站：`FLAG_SECURE` 禁止截屏与最近任务预览
- `ON_STOP` 自动上锁：退出隐私页；如果详情页还开着会一起关闭
- 独立隐私 PIN：`privacy_pin`，为空时回落应用锁 PIN
- 诱饵 PIN：`decoy_pin`，进入外观相同、`display` 强制为空的隐私页；回收站中隐藏隐私条目
- 隐私页只有 `privacy=true` 的记忆；普通页永远不显示

限制：生物识别仍沿用应用锁配置，未做独立生物识别开关。

## MCP / 小爱接入

完整说明见 [mcp-xiaoai.md](../../mcp-xiaoai.md)。

- `McpServer`：官方 **MCP Kotlin SDK 0.14.0 + Ktor 3.4.3** 的 `mcpStreamableHttp`，端点 `/mcp`，协议 `2025-11-25` / `2025-06-18`
- `McpServerService`：specialUse 前台服务，保活并显示通知
- 202 通知响应清理：SDK 0.14 返回 `null` body，应用侧转成空 body 以兼容 MiAIPlus
- 工具：`memory_search` / `memory_list` / `memory_get` / `memory_save`
- 认证：`Authorization: Bearer <token>`；默认只监听 127.0.0.1
- 隐私：MCP 只暴露过滤了 `privacy=true` 的记忆；不暴露删除、对话、识记、图片
- 小爱：原生不支持 MCP，需 MiAIPlus 等 HTTP MCP 注入模块
- 协议层测试：`McpServerTest` 覆盖 initialize / tools/list / tools/call / 401 / 202 / 版本严格匹配

## 浮层点击穿透修复（3.2.2）

录屏反馈：关系图谱没有任何标签、看起来是空页面时，点击空白处却打开了底层首页的记忆详情。

原因：`SgAnimatedPage` 只画了不透明背景，但空白区域没有 pointer input；Compose 命中测试会继续落到下层 Home 的可点击卡片上。

修复：在 `SgAnimatedPage` 的 content 下方增加全屏 `pointerInput` 拦截层：

- 内容自己的可点击区域 / 滚动区域仍然优先命中
- 空白区域的触摸被浮层消费，不再穿透到底层页面
- 时间轴、回收站、工具页、图谱、设置等所有 `SgAnimatedPage` 页面统一生效

## 长按删除与删除面板

- 首页、时间轴、隐私空间的记忆卡片支持长按：
  - `sgInteractive` 增加可选 `onLongClick`，底层改为 `combinedClickable`
  - 长按打开 `MemoryDeleteSheet`，预览标题/正文/标签，再选择「删除到回收站」
  - 普通卡片进入回收站后仍保留首页 5 秒撤销条；隐私记忆删除后提示已移入回收站
- 所有 `DeleteConfirmDialog` 从居中对话框改为 **底部 25dp 圆角面板**：
  - 危险图标 + 说明 + 全宽危险按钮 + 取消
  - 适用于记忆详情删除、清空归档、回收站彻底删除、对话删除、关闭隐私密码
- 删除面板打开时按系统返回只关闭面板；首页/时间轴/隐私页各自注册 BackHandler
- 删除仍是软删除：`deletedAt` 非空，30 天后由回收站清理

## 批量整理

- 选择模式新增「分组」「导出」
- 分组：底部弹层选择已有分组 / 未分组，调用 `moveToGroup`
- 导出：把所选记忆拼成文本，走系统分享

## 验证

```bash
gradle :app:testDebugUnitTest :app:assembleDebug
gradle :app:assembleRelease
```

- 全量单元测试通过（含备份加密 round-trip、标签/图片索引编解码、HyperOS 动效）
- debug / release 构建通过
- 未连接真机：Room 5→6、相机、日历、WebDAV、生物识别、Keystore 仍需真机验证
