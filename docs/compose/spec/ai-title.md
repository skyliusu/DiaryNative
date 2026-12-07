---
feature: ai-title
status: delivered
updated: 2026-11-04
source: refactor/hyper-architecture
---

# AI 生成记忆标题

## Report

**What was built** — 新建 / 编辑记忆表单新增可编辑的「标题」字段，并带「AI 生成 / AI 重写」按钮：

- 标题为空时，保存仍按旧逻辑回退到正文首行（最多 24 字）或分类名；
- 手动输入标题后保存，标题会真正写入 `MemoryEntity.title`（详情页 Hero、搜索、归档等都读取它）；
- AI 按钮结合**正文（最多 2000 字）**生成 6–16 字中文标题；只有**图片-only 记忆**才附带图片（最多 4 张）给视觉模型，避免纯文本模型因附带图片而失败；自动清理引号、编号、前缀和 Markdown；
- 生成期间按钮显示「生成中…」并禁用；失败 toast「AI 生成标题失败，请检查 AI 设置或稍后重试」；
- 标题已有内容时按钮文案变为「AI 重写」，避免覆盖用户手写标题的误解。

**Verification** — `:app:compileDebugKotlin`、`:app:testDebugUnitTest`（8 项）、`:app:assembleDebug` / `:app:assembleRelease` + debug 签名通过；未接真机，AI 标题实际返回质量、图片标题、键盘/滚动布局待装机确认。

## [S1] UI

- `NewMemorySheet` 顶部新增「标题」小节（在「内容」上方）：
  - 单行 `BasicTextField`，最多 40 字，标题字重 SemiBold；
  - 占位「留空自动取正文首行，或让 AI 生成」；
  - 下方 AI 胶囊：`AutoAwesome` +「AI 生成 / AI 重写 / 生成中…」；
  - 有标题时右侧显示 `n/40`。
- AI 按钮启用条件：正文非空或已有图片，且当前不在生成中。
- 生成成功后直接填入标题，**不自动保存**；用户可继续修改或点保存。

## [S2] 数据

- `MemoryViewModel.addMemory / updateMemory` 新增 `title: String = ""` 参数；
- 保存时 `title.trim().take(40)`，空则：
  - 新建：正文首行 24 字，正文为空则分类名；
  - 编辑：正文首行 24 字，正文为空则当前标题；
- 其余调用（AI 助手 / 分享 / 导入）不受影响，仍使用原自动标题。

## [S3] AI 调用

`MemoryViewModel.generateMemoryTitle(content, images)`：

```kotlin
AiAgent.complete(
    messages = [ChatMessage("user", prompt, images.take(4))],
    systemPrompt = "你是拾光的标题助手。只输出一个中文标题，6-16 个字……",
    temperature = 0.4,
    maxTokens = 80
)
```

- 正文截断 2000 字；只有正文为空时才附带图片（最多 4 张）；
- 只取返回内容的第一行，清理「标题：」前缀、`- / *`、数字编号、引号/书名号/句号/感叹号；
- 超过 40 字截断；
- 未配置 API / 网络失败 / 空结果 → 返回 null，UI toast；
- 图片-only 记忆也可生成，但需要模型支持视觉输入（纯文本模型会失败并提示）。

## [S4] 边界

- 手动输入标题后不会被保存流程覆盖（空标题才回退）。
- 编辑旧记忆时标题预填现有标题；内容改动不会自动改标题，想更新用「AI 重写」。
- 标题只用于展示与检索，不影响正文、图片、分组、隐私。
- 生成请求可能包含正文与图片，属于用户主动触发的 AI 调用。

## Tasks

- [x] T1: 标题字段 + AI 生成/重写胶囊 + 加载/失败态
- [x] T2: addMemory/updateMemory 标题参数与回退逻辑
- [x] T3: AI prompt / 输出清理 / 图片支持
- [x] T4: 编译 / 测试 / debug + release 打包

## Journey log

- 2026-11-04：完成 AI 标题；标题真正落库，空标题保持旧自动回退。
