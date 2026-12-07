package com.mt.pronto

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import com.mt.pronto.data.security.PinSlots
import com.mt.pronto.data.security.PinStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import java.security.SecureRandom
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.map

/** agentdai 的本地偏好设置。 */
object AgentPrefs {
    private const val NAME = "agentdai_settings"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    /** 把 SharedPreferences 适配成 [PinStore]，PIN 槽位的哈希/迁移逻辑见 [PinSlots]。 */
    private class SpPinStore(private val p: SharedPreferences) : PinStore {
        override fun getString(key: String, def: String): String = p.getString(key, def) ?: def
        override fun putString(key: String, value: String) {
            p.edit().putString(key, value).apply()
        }
        override fun remove(key: String) {
            p.edit().remove(key).apply()
        }
    }

    private fun store(context: Context): PinStore = SpPinStore(prefs(context))

    // ── AI Agent ──
    fun aiApiUrl(context: Context): String =
        prefs(context).getString("ai_api_url", "") ?: ""

    fun setAiApiUrl(context: Context, value: String) {
        prefs(context).edit().putString("ai_api_url", value).apply()
    }

    fun aiApiKey(context: Context): String =
        prefs(context).getString("ai_api_key", "") ?: ""

    fun setAiApiKey(context: Context, value: String) {
        prefs(context).edit().putString("ai_api_key", value).apply()
    }

    fun aiModel(context: Context): String =
        prefs(context).getString("ai_model", "gpt-4o-mini") ?: "gpt-4o-mini"

    fun setAiModel(context: Context, value: String) {
        prefs(context).edit().putString("ai_model", value).apply()
    }

    /** 人格预设 id（见 [com.mt.pronto.AiAgent.personas]），默认 default。 */
    fun persona(context: Context): String =
        prefs(context).getString("persona", "default") ?: "default"

    fun setPersona(context: Context, value: String) {
        prefs(context).edit().putString("persona", value).apply()
    }

    // ── Agent 模式 ──
    /** 对话页是否以 Agent（规划 + 工具调用）方式处理用户目标。 */
    fun agentMode(context: Context): Boolean =
        prefs(context).getBoolean("agent_mode", false)

    fun setAgentMode(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("agent_mode", value).apply()
    }

    // ── 主题 ──
    fun darkMode(context: Context): Boolean =
        prefs(context).getBoolean("dark_mode", false)

    fun setDarkMode(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("dark_mode", value).apply()
    }

    // ── 对话自动保存 ──
    /** 退出智能体时自动把对话保存为会话历史。 */
    fun autoSaveChat(context: Context): Boolean =
        prefs(context).getBoolean("auto_save_chat", true)

    fun setAutoSaveChat(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("auto_save_chat", value).apply()
    }

    // ── 分享图片自动归档 ──
    /** 从系统分享进来的图片，是否自动归档为一条记忆（默认开启）。 */
    fun autoArchiveSharedImages(context: Context): Boolean =
        prefs(context).getBoolean("auto_archive_shared_images", true)

    fun setAutoArchiveSharedImages(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("auto_archive_shared_images", value).apply()
    }

    // ── Biometric ──
    fun biometricEnabled(context: Context): Boolean =
        prefs(context).getBoolean("biometric_enabled", false)

    fun setBiometricEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("biometric_enabled", value).apply()
    }

    fun lockTimeoutSeconds(context: Context): Int =
        prefs(context).getInt("lock_timeout", 300)

    fun setLockTimeoutSeconds(context: Context, value: Int) {
        prefs(context).edit().putInt("lock_timeout", value).apply()
    }

    fun lastActiveTimestamp(context: Context): Long =
        prefs(context).getLong("last_active", 0L)

    fun setLastActiveTimestamp(context: Context, value: Long) {
        prefs(context).edit().putLong("last_active", value).apply()
    }

    // ── 应用锁 ──
    fun appLockOn(context: Context): Boolean =
        prefs(context).getBoolean("app_lock_on", false)

    /** 是否已设置应用锁 PIN（磁盘上只有加盐哈希，明文不落盘）。 */
    fun hasAppLockPin(context: Context): Boolean =
        PinSlots.has(store(context), PinSlots.APP_LOCK)

    /** 应用锁 PIN 哈希；仅供响应式读取判断「是否已设置」，不能当明文用。 */
    fun appLockPinHash(context: Context): String =
        PinSlots.hashOf(store(context), PinSlots.APP_LOCK)

    /** 常数时间校验应用锁 PIN。 */
    fun verifyAppLockPin(context: Context, input: String): Boolean =
        PinSlots.verify(store(context), PinSlots.APP_LOCK, input)

    /**
     * 只写入 PIN，不改动应用锁开关。
     * 隐私记忆与应用锁共用同一份 PIN，但两个开关各自独立：
     * 在隐私记忆页设置 PIN 不应顺带打开应用锁。
     */
    fun setAppLockPin(context: Context, pin: String) {
        PinSlots.set(store(context), PinSlots.APP_LOCK, pin)
    }

    /** 设置应用锁开关（开启前调用方需确保已设置 PIN）。 */
    fun setAppLockOn(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("app_lock_on", value).apply()
        // 隐私记忆也没开的话，PIN 已无人使用，顺带清除，避免残留密码
        if (!value && !privacyMemoryOn(context)) PinSlots.clear(store(context), PinSlots.APP_LOCK)
    }

    /** 关闭应用锁；隐私记忆也未启用时一并清除 PIN。 */
    fun disableAppLock(context: Context) {
        prefs(context).edit().putBoolean("app_lock_on", false).apply()
        if (!privacyMemoryOn(context)) PinSlots.clear(store(context), PinSlots.APP_LOCK)
    }

    /** 清除 PIN（关闭隐私密码）。应用锁仍处于开启状态时不允许清除。 */
    fun clearPin(context: Context) {
        if (appLockOn(context)) return
        PinSlots.clear(store(context), PinSlots.APP_LOCK)
    }

    // ── 设置中心：AI 功能 ──
    /** 启用 AI 功能（总开关，默认开）。 */
    fun aiEnabled(context: Context): Boolean =
        prefs(context).getBoolean("ai_enabled", true)

    fun setAiEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("ai_enabled", value).apply()
    }

    /** 分析失败时自动重试（可能消耗较多词元）。 */
    fun aiRetryOnFail(context: Context): Boolean =
        prefs(context).getBoolean("ai_retry_on_fail", false)

    fun setAiRetryOnFail(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("ai_retry_on_fail", value).apply()
    }

    /** 节省模式：降低识别费用，精度可能下降。 */
    fun aiSaveMode(context: Context): Boolean =
        prefs(context).getBoolean("ai_save_mode", false)

    fun setAiSaveMode(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("ai_save_mode", value).apply()
    }

    /** 实验性：MCP Server（允许其他应用通过 MCP 协议访问拾光）。 */
    fun mcpEnabled(context: Context): Boolean =
        prefs(context).getBoolean("mcp_enabled", false)

    fun setMcpEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("mcp_enabled", value).apply()
    }

    fun mcpPort(context: Context): Int =
        prefs(context).getInt("mcp_port", 8711)

    fun setMcpPort(context: Context, value: Int) {
        prefs(context).edit().putInt("mcp_port", value.coerceIn(1024, 65535)).apply()
    }

    /** MCP 访问 Token；首次读取时自动生成并持久化。 */
    fun mcpToken(context: Context): String {
        val existing = prefs(context).getString("mcp_token", "") ?: ""
        if (existing.isNotBlank()) return existing
        val token = newMcpToken()
        prefs(context).edit().putString("mcp_token", token).apply()
        return token
    }

    fun setMcpToken(context: Context, value: String) {
        val token = value.trim()
        if (token.isBlank()) return
        prefs(context).edit().putString("mcp_token", token).apply()
    }

    fun regenerateMcpToken(context: Context): String {
        val token = newMcpToken()
        prefs(context).edit().putString("mcp_token", token).apply()
        return token
    }

    private fun newMcpToken(): String {
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        return Base64.encodeToString(
            bytes,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
    }

    /** 默认只监听 127.0.0.1；开启后监听 0.0.0.0，供同一局域网的小爱 / MCP 客户端访问。 */
    fun mcpAllowLan(context: Context): Boolean =
        prefs(context).getBoolean("mcp_allow_lan", false)

    fun setMcpAllowLan(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("mcp_allow_lan", value).apply()
    }

    /** 重置 AI 功能相关配置为默认值。 */
    fun resetAi(context: Context) {
        prefs(context).edit()
            .putBoolean("ai_enabled", true)
            .putBoolean("ai_retry_on_fail", false)
            .putBoolean("ai_save_mode", false)
            .putBoolean("mcp_enabled", false)
            .putInt("mcp_port", 8711)
            .putBoolean("mcp_allow_lan", false)
            .remove("mcp_token")
            .apply()
    }

    // ── 设置中心：快捷功能 ──
    /** 默认开启实时动态：新建记忆或 AI 分析时默认开启实时动态通知。 */
    fun defaultRealtime(context: Context): Boolean =
        prefs(context).getBoolean("default_realtime", false)

    fun setDefaultRealtime(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("default_realtime", value).apply()
    }

    /** 自动 AI 分析：分享内容或截屏时自动进行 AI 分析。 */
    fun autoAiAnalyze(context: Context): Boolean =
        prefs(context).getBoolean("auto_ai_analyze", false)

    fun setAutoAiAnalyze(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("auto_ai_analyze", value).apply()
    }

    /** 截屏后台分析：需先启用「自动 AI 分析」。 */
    fun screenshotAnalyze(context: Context): Boolean =
        prefs(context).getBoolean("screenshot_analyze", false)

    fun setScreenshotAnalyze(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("screenshot_analyze", value).apply()
    }

    /** 隐藏应用后台（Android 12+ 的「隐藏应用后台」）。 */
    fun hideBackground(context: Context): Boolean =
        prefs(context).getBoolean("hide_background", false)

    fun setHideBackground(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("hide_background", value).apply()
    }

    // ── 设置中心：通知记忆 ──
    /** 通知记忆总开关。 */
    fun notificationMemoryOn(context: Context): Boolean =
        prefs(context).getBoolean("notification_memory_on", false)

    fun setNotificationMemoryOn(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("notification_memory_on", value).apply()
    }

    /** 单独显示通知记忆：通知转化而来的记忆在列表中单独成组。 */
    fun notificationMemorySeparate(context: Context): Boolean =
        prefs(context).getBoolean("notification_memory_separate", false)

    fun setNotificationMemorySeparate(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("notification_memory_separate", value).apply()
    }

    /** 参与通知记忆的应用包名列表（JSON 数组字符串；空 = 全部应用）。 */
    fun notificationApps(context: Context): String =
        prefs(context).getString("notification_apps", "") ?: ""

    fun setNotificationApps(context: Context, value: String) {
        prefs(context).edit().putString("notification_apps", value).apply()
    }

    /** 全局关键词（逗号分隔）；通知标题/正文命中任一即转记忆。 */
    fun notificationKeywords(context: Context): String =
        prefs(context).getString("notification_keywords", "") ?: ""

    fun setNotificationKeywords(context: Context, value: String) {
        prefs(context).edit().putString("notification_keywords", value).apply()
    }

    // ── 设置中心：隐私记忆 ──
    /** 隐私记忆功能开关。 */
    fun privacyMemoryOn(context: Context): Boolean =
        prefs(context).getBoolean("privacy_memory_on", false)

    fun setPrivacyMemoryOn(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("privacy_memory_on", value).apply()
    }

    /** 隐私空间是否有可用 PIN：独立密码优先，未设置时回落应用锁 PIN。 */
    fun hasPrivacyPin(context: Context): Boolean {
        val s = store(context)
        return PinSlots.has(s, PinSlots.PRIVACY) || PinSlots.has(s, PinSlots.APP_LOCK)
    }

    fun hasOwnPrivacyPin(context: Context): Boolean =
        PinSlots.has(store(context), PinSlots.PRIVACY)

    fun setPrivacyPin(context: Context, pin: String) {
        PinSlots.set(store(context), PinSlots.PRIVACY, pin)
    }

    fun clearPrivacyPin(context: Context) {
        PinSlots.clear(store(context), PinSlots.PRIVACY)
    }

    /** 诱饵 PIN：输入后进入空的隐私页。 */
    fun hasDecoyPin(context: Context): Boolean =
        PinSlots.has(store(context), PinSlots.DECOY)

    /** 校验输入是否命中诱饵 PIN（未设置时恒 false）。 */
    fun verifyDecoyPin(context: Context, input: String): Boolean =
        PinSlots.verify(store(context), PinSlots.DECOY, input)

    fun setDecoyPin(context: Context, pin: String) {
        PinSlots.set(store(context), PinSlots.DECOY, pin)
    }

    fun clearDecoyPin(context: Context) {
        PinSlots.clear(store(context), PinSlots.DECOY)
    }

    /** 隐私 PIN 校验：独立密码优先，否则跟随应用锁 PIN。 */
    fun verifyPrivacyPin(context: Context, input: String): Boolean =
        PinSlots.verifyWithFallback(store(context), PinSlots.PRIVACY, PinSlots.APP_LOCK, input)

    // ── 首页布局 ──
    /** 首页记忆是否使用瀑布流（两列错落）；默认 false = 单列列表。 */
    fun waterfallLayout(context: Context): Boolean =
        prefs(context).getBoolean("waterfall_layout", false)

    fun setWaterfallLayout(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("waterfall_layout", value).apply()
    }

    /** 观察首页布局偏好的变化（设置页 / 顶栏切换后首页立即生效）。 */
    fun observeWaterfallLayout(context: Context): Flow<Boolean> =
        observeBoolean(context, "waterfall_layout", false)

    // ── 设置中心：个性化 ──
    /** 底栏显示的页签（逗号分隔：MEMORY,GROUPS,REMINDERS）。 */
    fun bottomBarTabs(context: Context): String =
        prefs(context).getString("bottom_bar_tabs", "MEMORY,GROUPS,REMINDERS") ?: "MEMORY,GROUPS,REMINDERS"

    fun setBottomBarTabs(context: Context, value: String) {
        prefs(context).edit().putString("bottom_bar_tabs", value).apply()
    }

    /** 主题图标（Android 13+ 系统级单色图标）。 */
    fun themeIcon(context: Context): Boolean =
        prefs(context).getBoolean("theme_icon", false)

    fun setThemeIcon(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("theme_icon", value).apply()
    }

    // ── 响应式读取 ──
    // 设置页改动偏好后，首页等界面需要立刻生效，而不是等到下次重新组合。

    /** 观察某个 Boolean 偏好的变化（首次会立即发射当前值）。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeBoolean(context: Context, key: String, default: Boolean): Flow<Boolean> =
        callbackFlow {
            val p = prefs(context)
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
                if (changed == key) trySend(p.getBoolean(key, default))
            }
            p.registerOnSharedPreferenceChangeListener(listener)
            trySend(p.getBoolean(key, default))
            awaitClose { p.unregisterOnSharedPreferenceChangeListener(listener) }
        }

    /** 观察某个 String 偏好的变化（首次会立即发射当前值）。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeString(context: Context, key: String, default: String): Flow<String> =
        callbackFlow {
            val p = prefs(context)
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
                if (changed == key) trySend(p.getString(key, default) ?: default)
            }
            p.registerOnSharedPreferenceChangeListener(listener)
            trySend(p.getString(key, default) ?: default)
            awaitClose { p.unregisterOnSharedPreferenceChangeListener(listener) }
        }

    /** 隐私记忆功能开关（响应式）。 */
    fun observePrivacyMemoryOn(context: Context): Flow<Boolean> =
        observeBoolean(context, "privacy_memory_on", false)

    /** PIN 变化（响应式，用于判断当前是否已设置 PIN）。 */
    fun observeHasPin(context: Context): Flow<Boolean> =
        observeString(context, PinSlots.hashKey(PinSlots.APP_LOCK), "")
            .map { it.isNotEmpty() }
}
