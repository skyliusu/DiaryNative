# 金标联盟「公平运行内存机制」适配

## 1. 规范要点

依据小米 HyperOS《公平运行内存适配：开发者文档》（pId=2304，2026-04-28）与
vivo 开放平台《公平运行内存机制适配》（doc/1013），两家字段定义一致，一次接入覆盖
vivo / 小米 / OPPO / 荣耀。

- 统计口径统一为 **PSS**（高优先级进程集合的 PSS 总和），另有 Java 堆占比维度。
- 内存触达预警 → 系统发 `itgsa.intent.action.TRIM`，应用应主动释放缓存 / 大对象 / 不可见页面资源。
- 内存持续增长触达查杀 → 系统发 `itgsa.intent.action.KILL`，应用需**在 3 秒内**保存现场数据并回调，
  系统收到回执或超时后查杀进程并自行提示用户。
- `notifyType = 1000` 物理内存（extra: `pss` / `pssLimit`），`2000` Java 堆（`heapAlloc` / `heapCapacity`）。
- 处理结果通过广播里的 `IBinder callback` 回传：`Parcel` 依次写 `notifyType`、`notifyId`、`result`、
  `Bundle`（目前约定只放 `reply` 一个字符串字段），以 `IBinder.FIRST_CALL_TRANSACTION` + `FLAG_ONEWAY` transact。

## 2. 协议字段

| 位置 | 字段 | 说明 |
| --- | --- | --- |
| `extras.common` | `notifyType` | 1000 物理内存 / 2000 Java 堆 |
| | `notifyId` | 本次通知 id，回执原样带回 |
| | `reason` / `action` | 系统侧原因与动作描述（仅记录，不依赖） |
| | `callback` | `IBinder`，回执通道 |
| `extras.extra` | `pss` / `pssLimit` | 物理内存用量与上限（KB） |
| | `heapAlloc` / `heapCapacity` | Java 堆用量与上限 |

## 3. 实现

新增包 `com.diary.app.fairmemory`：

| 文件 | 职责 |
| --- | --- |
| `FairMemoryContract.kt` | 协议常量、action 匹配（大小写容错） |
| `FairMemoryReceiver.kt` | 动态注册接收器 + HandlerThread + 独立看门狗线程（2.5s 兜底回执，保证只回一次） |
| `FairMemoryCallback.kt` | Parcel 组装与 `transact` 回执，异常安全、Parcel 必定 recycle |
| `FairMemoryManager.kt` | TRIM / KILL / 标准 `onTrimMemory` 三种入口的业务编排 |
| `MemoryBudget.kt` | 按设备 memoryClass / lowRam 的缓存预算与分级释放策略（纯 Kotlin） |
| `MemoryPressure.kt` | 下发缓存预算、执行释放、回报释放量 |
| `SceneState.kt` | 现场数据编解码 / 落盘 / 注册表 / 待恢复状态（纯 Kotlin 部分可单测） |

`DiaryApplication`（Manifest `android:name`）在 `onCreate` 初始化，`onTrimMemory` / `onLowMemory` 作为
非金标机型的兼容兜底。注册按官方示例**动态注册**：独立 `HandlerThread`，Android 13+ 用
`Context.RECEIVER_EXPORTED`，不占主线程、不影响 120Hz 帧预算。

### 3.1 TRIM 的处理
1. 轻量备份当前现场（`apply()` 异步，不阻塞广播线程）；
2. PSS 用掉预算 90% 以上 → 缓存全清，否则收缩到一半；
3. 回执 `RESULT_OK` + `trim|type=...|freedKb=...|scene=...`。

### 3.2 KILL 的处理（3 秒硬约束）
1. 收集现场数据，`commit()` **同步**落盘（进程可能在回执后立刻被杀，`apply()` 有丢数据窗口）；
2. 清空缩略图缓存；
3. 回执 `RESULT_OK`。全部是轻量文本写入，不做 Room 写库、不解码图片、不起 Activity。
4. 看门狗 2.5 秒兜底：即使业务被意外拖住，也会先回一次 `RESULT_PARTIAL`，避免系统等到 3 秒超时。

**场景化规范**：适配层不弹 Toast、不弹通知、不请求网络、不主动拉起页面；UI 提示完全交给系统。

## 4. 现场数据与接续

只保存「用户还没提交」的轻量文本，不存 Bitmap：

- `MainShell` 注册当前路由（首页 / 新建 / 对话）；
- `NewMemorySheet` 注册**新建**草稿（正文 / 标题 / 图片路径），编辑态不注册，避免恢复时产生重复记忆；
- `ChatInputBar` 注册对话输入。

注册表用 `rememberUpdatedState`，广播线程只读一次最新值，平时输入不写磁盘、不触发额外重组。
冷启动时 `SceneStateStore.consume()` 取回并清除快照（只恢复一次）：
自动打开当时的新建 / 对话页面，并把草稿与输入带回。

## 5. 内存预算（统一标准）

`ImageDecode.thumbnailCache` 从「所有机型固定 8MB」改为按设备动态下发：
低内存设备 2MB，`memoryClass < 192MB` 4MB，`< 384MB` 6MB，其余 8MB。
`LruCache.resize()` 启动时生效，`evictAll()` / `trimToSize()` 在预警时分级释放。

## 6. 验证

- `:app:testDebugUnitTest` **92 项全过**（新增 10 项：协议常量、action 匹配、缓存预算、分级策略、
  PSS 阈值、快照编解码、注册表最新值、恢复只消费一次、回执文本）。
- `:app:testDebugUnitTest` / `:app:assembleDebug` / `:app:assembleRelease` 全绿。
- release 包重新签名（debug keystore，v2/v3 通过）：`app-release-120fps.apk`。
- **社区自查法**：反编译 dex 搜 `itgsa.intent.action.TRIM` / `itgsa.intent.action.KILL`，
  已在签名 APK 的 dex 中同时命中两个 action 与 `FairMemoryReceiver`。
- 依赖块无新增、权限无新增；Manifest 只增加 `android:name=".DiaryApplication"`。

## 7. 边界与待验收

- 未接真机：TRIM/KILL 广播的实际触发时机、系统侧回执解析、查杀后接续体验需装机回归。
- 只保存文本现场；正在进行的网络请求、AI 流式输出、图片处理中状态不做恢复。
- 缓存释放只覆盖本应用最大的可丢弃块（缩略图 LruCache）；Room / 前台服务不在释放范围，
  避免影响提醒、分享归档与小组件等既有功能。
- 官方 `result` 字段当前按示例返回 0（已处理）；若后续规范增加枚举，只需改 `FairMemoryContract`。
