package com.mt.pronto.data.settings

import android.content.Context
import com.mt.pronto.data.flags.Flags
import com.mt.pronto.data.settings.proto.AiConfig
import com.mt.pronto.data.settings.proto.AppSettings
import com.mt.pronto.data.settings.proto.Appearance
import com.mt.pronto.data.settings.proto.BackupPolicy
import com.mt.pronto.data.settings.proto.Notification
import com.mt.pronto.data.settings.proto.Privacy
import com.mt.pronto.data.settings.proto.UpdatePolicy
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 一次性把旧的 SharedPreferences（agentdai_settings）迁移到 Protobuf/DataStore + MMKV。
 * - 只在首次启动（DataStore 仍为默认 + 迁移标记未置位）时执行；
 * - 迁移后保留 SP 文件不删（回滚安全），但运行时不再读写它。
 */
object SettingsMigrator {
    private const val LEGACY_PREFS = "agentdai_settings"
    private const val MIGRATED_KEY = "__settings_migrated_v1"
    private val mutex = Mutex()

    suspend fun migrateOnce(context: Context, repo: SettingsRepository) = mutex.withLock {
        val legacy = context.applicationContext.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
        if (legacy.getBoolean(MIGRATED_KEY, false)) return@withLock

        val cur = repo.get()
        // 只有当前仍是默认值（尚未被新代码写过）才覆盖，避免覆盖用户在新版做的修改
        val isPristine = cur == DEFAULT
        if (isPristine) {
            val migrated = cur.copy(
                themeColor = legacy.getString("theme_color", DEFAULT.themeColor) ?: DEFAULT.themeColor,
                dividerVisible = legacy.getBoolean("divider_visible", DEFAULT.dividerVisible),
                appIcon = legacy.getString("app_icon_style", DEFAULT.appIcon) ?: DEFAULT.appIcon,
                quickFeatures = legacy.getString("quick_features", null)
                    ?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
                    ?: DEFAULT.quickFeatures,
                groupOrder = legacy.getString("group_order", null)
                    ?.split(",")?.mapNotNull { it.trim().toLongOrNull() }
                    ?: DEFAULT.groupOrder,
                ai = AiConfig(
                    enabled = legacy.getBoolean("ai_enabled", true),
                    apiUrl = legacy.getString("ai_api_url", "") ?: "",
                    model = legacy.getString("ai_model", "gpt-4o-mini") ?: "gpt-4o-mini",
                    // 旧版无 apiStyle 字段，默认按 OpenAI Chat；GLM/Responses 由用户在设置里选
                    apiStyle = "OPENAI_CHAT",
                    persona = legacy.getString("persona", "default") ?: "default",
                    retryOnFail = legacy.getBoolean("ai_retry_on_fail", false),
                    saveMode = if (legacy.getBoolean("ai_save_mode", false)) "strict" else "normal",
                    hasApiKey = (legacy.getString("ai_api_key", "") ?: "").isNotEmpty(),
                    agentMode = legacy.getBoolean("agent_mode", false),
                    autoAnalyze = legacy.getBoolean("auto_ai_analyze", false),
                ),
                backup = BackupPolicy(
                    frequency = legacy.getString("auto_backup_frequency", "off") ?: "off",
                    chargingOnly = legacy.getBoolean("auto_backup_charging_only", false),
                ),
                update = UpdatePolicy(
                    remind = legacy.getBoolean("update_remind", true),
                    betaChannel = legacy.getBoolean("beta_channel", false),
                ),
                appearance = Appearance(
                    darkMode = legacy.getBoolean("dark_mode", false),
                    waterfallLayout = legacy.getBoolean("waterfall_layout", false),
                    bottomBarTabs = legacy.getString("bottom_bar_tabs", "MEMORY,GROUPS,REMINDERS")
                        ?: "MEMORY,GROUPS,REMINDERS",
                    themeIcon = legacy.getBoolean("theme_icon", false),
                    hideBackground = legacy.getBoolean("hide_background", false),
                ),
                privacy = Privacy(
                    appLockOn = legacy.getBoolean("app_lock_on", false),
                    lockTimeout = legacy.getInt("lock_timeout", 300),
                    biometricEnabled = legacy.getBoolean("biometric_enabled", false),
                    privacyMemoryOn = legacy.getBoolean("privacy_memory_on", false),
                    notificationMemoryOn = legacy.getBoolean("notification_memory_on", false),
                    notificationMemorySeparate = legacy.getBoolean("notification_memory_separate", false),
                    notificationApps = legacy.getString("notification_apps", "") ?: "",
                    notificationKeywords = legacy.getString("notification_keywords", "") ?: "",
                ),
                notification = Notification(
                    realtimeDefault = legacy.getBoolean("default_realtime", false),
                    screenshotAnalyze = legacy.getBoolean("screenshot_analyze", false),
                ),
            )
            repo.update { migrated }
        }

        // 敏感值 → MMKV（始终迁移，独立于 Protobuf 是否 pristine）
        if (!Flags.flagsMigrated) {
            legacy.getString("ai_api_key", "")?.takeIf { it.isNotEmpty() }?.let { Flags.apiKey = it }
            legacy.getString("mcp_token", "")?.takeIf { it.isNotEmpty() }?.let { Flags.mcpToken = it }
            Flags.mcpEnabled = legacy.getBoolean("mcp_enabled", false)
            Flags.mcpPort = legacy.getInt("mcp_port", 8711)
            Flags.mcpAllowLan = legacy.getBoolean("mcp_allow_lan", false)
            Flags.aiAnalysisEnabled = legacy.getBoolean("auto_ai_analyze", false)
            Flags.screenshotAnalyze = legacy.getBoolean("screenshot_analyze", false)
            Flags.flagsMigrated = true
        }

        // PIN 不再进 MMKV：4.0 起由 AgentPrefs 以 PBKDF2 加盐哈希保存，
        // 早期版本写进去的是明文副本，这里每次都清一遍（幂等）。
        Flags.clearLegacyPins()

        legacy.edit().putBoolean(MIGRATED_KEY, true).apply()
    }
}
