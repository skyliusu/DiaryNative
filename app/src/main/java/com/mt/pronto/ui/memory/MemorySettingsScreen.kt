package com.mt.pronto.ui.memory

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mt.pronto.SettingsPrefs
import com.mt.pronto.ui.SgDialog
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.LocalSgColors

/**
 * 设置中心主页：二级导航结构（分组 → 子页）。
 *
 * 3.16 起按「大狗记」的设置层级重排：不再是四组平铺，而是按用途分成
 * 显示与主题 / AI 与 MCP / 记忆能力 / 数据 / 系统 / 关于 六组，
 * 每组内的行都是**无图标、无副标题的加粗单行 + 右箭头**，与 3.15.8 的参考图样式一致。
 *
 * 新增子页时只需要在这里加一行，并让 MainActivity 传入对应的回调。
 */
@Composable
fun MemorySettingsScreen(
    onBack: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenPersonalization: () -> Unit,
    onOpenHelp: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenThemeColor: () -> Unit = {},
    onOpenAppIcon: () -> Unit = {},
    onOpenNotificationMemory: () -> Unit = {},
    onOpenGroupOrder: () -> Unit = {},
    onOpenTabOrder: () -> Unit = {},
    onOpenQuickFeatures: () -> Unit = {},
    onOpenUpdateSettings: () -> Unit = {},
    onOpenChangelog: () -> Unit = {},
    onOpenPrivacyPolicy: () -> Unit = {},
    onOpenUserAgreement: () -> Unit = {}
) {
    val context = LocalContext.current
    var confirmReset by remember { mutableStateOf(false) }

    SettingsScaffold("设置", onBack) {
        // ── 偏好配置 ────────────────────────────────────────────────
        SettingsGroup("偏好配置") {
            SettingsLinkRow("AI 功能") { onOpenAiSettings() }
            SettingsDivider()
            SettingsLinkRow("通知记忆") { onOpenNotificationMemory() }
            SettingsDivider()
            SettingsLinkRow("隐私记忆") { onOpenPrivacy() }
            SettingsDivider()
            SettingsLinkRow("分组排序") { onOpenGroupOrder() }
            SettingsDivider()
            SettingsLinkRow("快捷功能") { onOpenQuickFeatures() }
        }

        Spacer(Modifier.height(24.dp))

        // ── 个性化 ─────────────────────────────────────────────────
        SettingsGroup("个性化") {
            SettingsLinkRow("显示与主题") { onOpenPersonalization() }
            SettingsDivider()
            SettingsLinkRow("主题色") { onOpenThemeColor() }
            SettingsDivider()
            SettingsLinkRow("自定义图标") { onOpenAppIcon() }
            SettingsDivider()
            SettingsLinkRow("自定义底栏") { onOpenTabOrder() }
        }

        Spacer(Modifier.height(24.dp))

        // ── 数据管理 ────────────────────────────────────────────────
        SettingsGroup("数据管理") {
            SettingsLinkRow("备份与迁移") { onOpenBackup() }
        }

        Spacer(Modifier.height(24.dp))

        // ── 其他 ───────────────────────────────────────────────────
        SettingsGroup("其他") {
            SettingsLinkRow("帮助与反馈") { onOpenHelp() }
            SettingsDivider()
            SettingsLinkRow("更新设置") { onOpenUpdateSettings() }
            SettingsDivider()
            SettingsLinkRow("更新日志") { onOpenChangelog() }
            SettingsDivider()
            SettingsLinkRow("用户协议") { onOpenUserAgreement() }
            SettingsDivider()
            SettingsLinkRow("隐私政策") { onOpenPrivacyPolicy() }
            SettingsDivider()
            SettingsLinkRow("关于拾光") { onOpenAbout() }
            SettingsDivider()
            SettingsActionRow("恢复默认设置", danger = true) { confirmReset = true }
        }
    }

    SgDialog(
        visible = confirmReset,
        onDismiss = { confirmReset = false },
        title = "恢复默认设置",
        message = "会把主题色、图标风格、通知记忆、排序、快捷功能等偏好恢复为初始值。" +
            "已经记录的记忆、图片和分组不会被删除。",
        confirmButton = {
            SettingsActionRow("确认恢复", danger = true) {
                SettingsPrefs.reset(context)
                confirmReset = false
            }
        },
        dismissButton = {
            SettingsActionRow("取消") { confirmReset = false }
        }
    )
}
