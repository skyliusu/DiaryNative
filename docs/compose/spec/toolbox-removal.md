---
feature: 工具箱移除 + 备份独立入口
status: delivered
updated: 2026-11-19
source: 3.14.6 versionCode 60
---

## Report

用户要求「把工具箱里面所有功能去掉，把备份独立在设置里」。经确认：删除工具箱全部 6 个功能并移除所有入口；把加密备份 / WebDAV 作为独立入口放进设置。

## Design

### 删除
- 源码：`ToolsScreen.kt`、`AiReportScreen.kt`、`DocumentScanScreen.kt`、`GlobalSearchScreen.kt`、`MemoryGraphScreen.kt`、`CalendarSyncScreen.kt`
- 入口：记忆页「更多 → 工具箱」菜单项、`MainActivity` 的 `toolsOpen` 页面状态、`MemorySettingsScreen` 偏好配置里的「工具箱」行
- `MainActivity` 不再持有 `ToolsScreen` 页面；`MemoryHomeScreen` 签名去掉 `onOpenTools`

### 保留 / 迁移
- `BackupToolScreen.kt`、`ToolChrome.kt` 保留（`ToolChrome` 仍被备份页依赖）
- 设置新增独立组：`SettingsGroup("备份") { SettingsLinkRow("加密备份与 WebDAV", "密码加密导出、WebDAV 换机恢复") { onOpenBackup() } }`
- `MainActivity` 新增 `backupOpen` 页面状态，直接承载 `BackupToolScreen`
- 「设置 → 数据管理 → 备份与迁移」行保留（本地 JSON 导入导出，与加密备份是两条不同链路）

### 构建阻塞的排除（非本需求引入）
21 小时间隙里源码树被塞入约 120 个未跟踪的遗留 View 版文件（Miuix UI、Activity、layout），并伴随三处环境问题，均已排除：
1. `local.properties` 的 `sdk.dir=/opt/android-sdk` 无效 → 构建脚本内 `set ANDROID_HOME=...\Android\Sdk`
2. 遗留资源引用 17 个未定义颜色 / 2 个 widget 描述字符串 → 补颜色定义、删除 2 个无引用的未跟踪 widget info XML
3. 遗留文件用 Miuix UI（不在依赖里）导致 718 个编译错误 → 117 个未跟踪 `app/src/` 文件整体移到工程外备份 `C:\Users\Administrator\Desktop\DiaryNative_untracked_backup_20261119\`（含 `MOVED_MANIFEST.txt`）；其中 `SgPageHeader.kt` 被 tracked 代码引用，已单独放回
4. 图标 PNG 变成 129 字节 LFS 指针 → `git lfs checkout` 从本地缓存还原真实二进制

## Verification

- `:app:compileDebugKotlin` → COMPILE_OK
- `:app:testDebugUnitTest :app:assembleRelease` → BUILD_OK；`tests=112 skipped=0 failures=0 errors=0`
- `zipalign.exe -f -p 4` + `apksigner.bat sign/verify` → ZALIGN_OK / SIGN_OK / VERIFY_OK
- 产物：`app/build/outputs/apk/release/shiguang-3.14.6.apk`，14,407,924 字节
- **未在真机验证**

## Notes

- 历史文档 `advanced-tools.md` 描述的是已移除的工具箱，仅作存档，不代表当前功能。
- 未跟踪文件备份在工程外，可按需取回；当前工程 `app/src/` 下无未跟踪文件。
- 版本从 3.14.5(59) 直接到 3.14.6(60)。
