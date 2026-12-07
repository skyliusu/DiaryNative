package com.mt.pronto

import android.content.Context

/** 外观材质 / 取色的本地开关。 */
object AppearancePrefs {
    private const val NAME = "agentdai_settings"

    const val KEY_GLASS = "glass_effect_enabled"
    const val KEY_MONET = "monet_color_enabled"
    const val KEY_MEMORY_BACKGROUND = "memory_background"

    /** 深色模式键（旧布尔开关，保留兼容）。 */
    const val KEY_DARK = "dark_mode"

    /** 3.16.8 起：三态主题（system / light / dark），优先级高于 [KEY_DARK]。 */
    const val KEY_THEME_MODE = "theme_mode"

    /** 3.16.8 起：材质（glass 玻璃 / frost 磨砂 / solid 纯色）。 */
    const val KEY_MATERIAL = "ui_material"

    /** 3.16.8 起：记忆背景照片是否做模糊处理。 */
    const val KEY_BG_BLUR = "background_blur"

    /** 3.16.8 起：顶栏（返回钮 / 标题条）是否套毛玻璃。 */
    const val KEY_HEADER_BLUR = "header_blur"

    const val THEME_SYSTEM = "system"
    const val THEME_LIGHT = "light"
    const val THEME_DARK = "dark"

    const val MATERIAL_GLASS = "glass"
    const val MATERIAL_FROST = "frost"
    const val MATERIAL_SOLID = "solid"

    val themeModeNames: List<Pair<String, String>> = listOf(
        THEME_SYSTEM to "跟随系统",
        THEME_LIGHT to "浅色模式",
        THEME_DARK to "深色模式"
    )

    val materialNames: List<Pair<String, String>> = listOf(
        MATERIAL_GLASS to "玻璃",
        MATERIAL_FROST to "磨砂",
        MATERIAL_SOLID to "纯色"
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun glassEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_GLASS, true)

    fun setGlassEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_GLASS, value).apply()
    }

    fun monetEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_MONET, false)

    fun setMonetEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_MONET, value).apply()
    }

    /** 三态主题：未设置过则回落到旧布尔开关（dark = 深色，否则跟随系统）。 */
    fun themeMode(context: Context): String {
        val stored = prefs(context).getString(KEY_THEME_MODE, null)
        if (stored != null) return stored
        return if (prefs(context).getBoolean(KEY_DARK, false)) THEME_DARK else THEME_SYSTEM
    }

    fun setThemeMode(context: Context, value: String) {
        prefs(context).edit()
            .putString(KEY_THEME_MODE, value)
            // 同步旧键，老逻辑（darkMode()）继续给出合理答案
            .putBoolean(KEY_DARK, value == THEME_DARK)
            .apply()
    }

    /** 深色模式（旧布尔语义）：仅当显式选了「深色模式」时为 true。 */
    fun darkMode(context: Context): Boolean = themeMode(context) == THEME_DARK

    fun setDarkMode(context: Context, value: Boolean) {
        setThemeMode(context, if (value) THEME_DARK else THEME_SYSTEM)
    }

    /** 材质：默认玻璃。 */
    fun material(context: Context): String =
        prefs(context).getString(KEY_MATERIAL, MATERIAL_GLASS) ?: MATERIAL_GLASS

    fun setMaterial(context: Context, value: String) {
        prefs(context).edit().putString(KEY_MATERIAL, value).apply()
    }

    /** 顶栏毛玻璃：默认开。 */
    fun headerBlur(context: Context): Boolean =
        prefs(context).getBoolean(KEY_HEADER_BLUR, true)

    fun setHeaderBlur(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_HEADER_BLUR, value).apply()
    }

    /** 背景模糊：默认开（只作用于照片背景，纯色/渐变无效果）。 */
    fun backgroundBlur(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BG_BLUR, true)

    fun setBackgroundBlur(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_BG_BLUR, value).apply()
    }

    /** 记忆页背景：默认 "gradient"（流动渐变），可选纯色 / 风景 / 自定义图片。 */
    fun memoryBackground(context: Context): String =
        prefs(context).getString(KEY_MEMORY_BACKGROUND, "gradient") ?: "gradient"

    fun setMemoryBackground(context: Context, value: String) {
        prefs(context).edit().putString(KEY_MEMORY_BACKGROUND, value).apply()
    }
}
