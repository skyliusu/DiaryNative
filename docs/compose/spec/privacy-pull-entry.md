---
feature: privacy-pull-entry
status: delivered
updated: 2026-11-04
source: refactor/hyper-architecture
---

# 隐私记忆：下拉 → PIN → 独立页面

## Report

**What was built** — 隐私记忆改为独立空间：

1. 顶栏眼睛按钮和「下拉查看隐私记忆」提示行都已删除，设置里的「下拉提示」开关也移除；
2. 在记忆页顶部下拉超过 72dp，停稳 / 松手后弹出 PIN（或生物识别）；
3. 验证通过后**进入全新的「隐私记忆」页面**，只展示 `privacy = true` 的记忆（含已归档），不再把隐私记忆混进普通列表；
4. 返回即退出该页面，普通记忆页始终不展示隐私记忆。

**Verification** — `:app:compileDebugKotlin`、`:app:testDebugUnitTest`（8 项）、`:app:assembleDebug` / `:app:assembleRelease` + debug 签名通过；未接真机，下拉手感、页面切换、详情叠层待装机确认。

## [S1] 交互

### S1.1 下拉触发

- 入口条件：`privacyOn && pinSet && !showArchived && !showPrivacyUnlock`。
- 列表 / 瀑布流：根 Box 挂 `NestedScrollConnection`；列表到顶后 `onPostScroll` 的 `available.y > 0` 累加，**不消费**位移，保留系统 overscroll。
- 空列表：`CheckEmptyState` 单独挂 `detectVerticalDragGestures` 兜底。
- 阈值 72dp；达到阈值后延迟 160ms（等手指停稳 / 松开）再打开 PIN；到达阈值轻震。
- 下拉过程中只显示一个小胶囊：未达阈值是向下箭头，达到阈值变成「松开输入密码」。**没有常驻提示文案**。

### S1.2 PIN / 生物识别

- 复用 `PrivacyUnlockSheet`（底部弹层，顶角 25dp）。
- 开启生物识别且可用时先尝试指纹 / 人脸，失败或取消后落到 PIN。
- 失败提示「PIN 不正确」；关闭弹层不进入隐私页。

### S1.3 独立隐私页面 `PrivacyMemoryScreen`

- 全屏 `SgAnimatedPage` 从右侧推入；主页底栏隐藏；返回（按钮 / 系统返回）即退出。
- 头部：返回圆钮 + 锁图标 +「隐私记忆」+「仅在此页显示」；右侧搜索 / 布局切换。
- 数据：`MemoryViewModel.privacyMemories` = 未归档 + 已归档中的 `privacy` 记忆，按实时动态 / 更新时间排序；已归档卡片带「已归档」小字。
- 列表 / 瀑布流沿用主页 `MemoryCard`，点击卡片进入详情（详情叠在隐私页之上，返回先回隐私页）。
- 空态：「暂无隐私记忆 / 在记忆详情里设为隐私后，会出现在这里」，锁图标。
- 隐私功能关闭或 PIN 被清除时，页面自动退出。

### S1.4 普通记忆页

- `MemoryViewModel.memories` 在隐私功能开启时**始终排除** privacy 记忆，不再有「临时显示」状态。
- 普通页不再出现「隐私记忆已显示 / 收起」条，也不再出现任何隐私入口文案；唯一入口是下拉。

## [S2] 实现

- `MemoryHomeScreen`：新增 `onOpenPrivacySpace`；PIN 成功后调用；删除隐私提示 / 收起条 / `privacyPullShow`。
- `MainActivity`：新增 `privacySpaceOpen`，参与返回栈与底栏显隐；`PrivacyMemoryScreen` 叠在主页之上、详情页之下。
- `PrivacyMemoryScreen`：新页面，搜索 / 布局 / 列表 / 瀑布流 / 详情 / 退出。
- `MemoryViewModel`：删除 `privacyVisible` / `setPrivacyVisible` / `privacyPullShow`；新增 `privacyMemories`（active + archived）。
- `MemoryCard` 改为 `internal`，供隐私页复用；`CheckEmptyState` 增加可选 `icon`。
- `AgentPrefs`：删除 `privacyPullShow` / `setPrivacyPullShow` / `observePrivacyPullShow`（旧存储键保留但不读取）。

## [S3] Edge cases

- **无 PIN**：不提供入口（启用隐私记忆时设置页会强制设置 PIN）。
- **空列表**：空态自身承接下拉。
- **已归档隐私记忆**：只出现在隐私页，不在普通归档页；卡片显示「已归档」。
- **隐私设置关闭 / 清 PIN**：隐私页自动退出；清 PIN 会同时关闭隐私记忆，避免出现「隐私已开启但没有密码、普通页和隐私页都看不到」的死状态。普通页恢复为非隐私模式（privacy 开关关闭时隐私标记不再隐藏）。
- **详情页**：从隐私页进入，返回先回隐私页；编辑、隐私开关、删除等操作实时反映到隐私页。
- **搜索**：只搜隐私页内的记忆。

## Tasks

- [x] T1: 删除提示文案 / 下拉提示设置 / 顶栏眼睛
- [x] T2: 下拉触发 + PIN + 进入独立页面
- [x] T3: `PrivacyMemoryScreen`（搜索 / 布局 / 空态 / 详情）
- [x] T4: 普通页永远排除隐私 + 归档隐私纳入
- [x] T5: 编译 / 测试 / debug 打包

## Journey log

- 2026-11-03：初版下拉 + 列表内临时显示。
- 2026-11-04：按反馈删除提示文案，改为独立隐私记忆页面；普通页不再混入隐私记忆。
