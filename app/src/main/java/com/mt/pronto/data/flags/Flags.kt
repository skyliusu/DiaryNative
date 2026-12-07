package com.mt.pronto.data.flags

import android.content.Context
import com.tencent.mmkv.MMKV

/**
 * 轻量开关 / 敏感值存储（MMKV）。
 *
 * - 只在 [initialize] 之后使用；必须在 Application.onCreate 首行调用。
 * - 敏感值（API Key / Token / PIN）当前以明文落 MMKV（MMKV 文件本身在
 *   backup_rules.xml 中排除）；后续可在 security 包接 Keystore 加密而不改调用面。
 * - 结构化设置走 Protobuf/DataStore（见 data.settings.SettingsRepository）。
 */
object Flags {
    private const val MIGRATED_KEY = "__flags_migrated_v1"

    fun initialize(context: Context) {
        MMKV.initialize(context.applicationContext)
    }

    private val kv: MMKV
        get() = MMKV.defaultMMKV()

    private const val API_KEY = "api_key"
    private const val MCP_TOKEN = "mcp_token"
    private const val APP_LOCK_PIN = "app_lock_pin"
    private const val PRIVACY_PIN = "privacy_pin"
    private const val DECOY_PIN = "decoy_pin"

    private const val MCP_ENABLED = "mcp_enabled"
    private const val MCP_PORT = "mcp_port"
    private const val MCP_ALLOW_LAN = "mcp_allow_lan"
    private const val AI_ANALYSIS_ENABLED = "ai_analysis_enabled"
    private const val SCREENSHOT_ANALYZE = "screenshot_analyze"

    // ── 敏感字符串 ──
    var apiKey: String
        get() = kv.decodeString(API_KEY, "") ?: ""
        set(v) { kv.encode(API_KEY, v) }
    val hasApiKey: Boolean get() = apiKey.isNotEmpty()

    var mcpToken: String
        get() = kv.decodeString(MCP_TOKEN, "") ?: ""
        set(v) { kv.encode(MCP_TOKEN, v) }

    /**
     * 清掉旧版本遗留在 MMKV 里的明文 PIN 副本。
     *
     * 4.0 起 PIN 改由 `AgentPrefs` 以 PBKDF2 加盐哈希保存，
     * MMKV 这三个键从未被任何代码读取（只是早期迁移写入的副本），
     * 留着就是一份多余的明文密码，必须在迁移时抹掉。
     */
    fun clearLegacyPins() {
        kv.removeValueForKey(APP_LOCK_PIN)
        kv.removeValueForKey(PRIVACY_PIN)
        kv.removeValueForKey(DECOY_PIN)
    }

    // ── 轻量布尔 / 数字开关 ──
    var mcpEnabled: Boolean
        get() = kv.decodeBool(MCP_ENABLED, false)
        set(v) { kv.encode(MCP_ENABLED, v) }

    var mcpPort: Int
        get() = kv.decodeInt(MCP_PORT, 8711)
        set(v) { kv.encode(MCP_PORT, v) }

    var mcpAllowLan: Boolean
        get() = kv.decodeBool(MCP_ALLOW_LAN, false)
        set(v) { kv.encode(MCP_ALLOW_LAN, v) }

    var aiAnalysisEnabled: Boolean
        get() = kv.decodeBool(AI_ANALYSIS_ENABLED, false)
        set(v) { kv.encode(AI_ANALYSIS_ENABLED, v) }

    var screenshotAnalyze: Boolean
        get() = kv.decodeBool(SCREENSHOT_ANALYZE, false)
        set(v) { kv.encode(SCREENSHOT_ANALYZE, v) }

    /** 迁移完成标记，由 SettingsMigrator 置位。 */
    var flagsMigrated: Boolean
        get() = kv.decodeBool(MIGRATED_KEY, false)
        set(v) { kv.encode(MIGRATED_KEY, v) }
}
