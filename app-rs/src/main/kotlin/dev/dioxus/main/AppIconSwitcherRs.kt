package dev.dioxus.main

import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.util.Log
import java.io.File

/**
 * app-rs 桌面启动图标切换。
 *
 * Android 不能在运行时修改 application/activity 的 android:icon，因此 Manifest 为同一个
 * MainActivity 声明 default / glass / mono 三个 activity-alias。切换时只启用一个 alias，
 * 其余 alias 禁用；深链仍直接指向 MainActivity，不受图标切换影响。
 */
object AppIconSwitcherRs {

    const val KEY_DEFAULT = "default"
    const val KEY_GLASS = "glass"
    const val KEY_MONO = "mono"

    /** Rust 写入 files/app_icon_style 的一次性命令文件。 */
    const val FILE_RUST_COMMAND = "app_icon_style"

    private const val TAG = "AppIconSwitcherRs"
    private const val CLASS_NS = "dev.dioxus.main"
    private const val PREFS_NAME = "app_icon_switcher"
    private const val PREF_LAST_APPLIED = "last_applied"

    private data class Style(val key: String, val component: String)

    private val styles = listOf(
        Style(KEY_DEFAULT, "$CLASS_NS.LauncherDefault"),
        Style(KEY_GLASS, "$CLASS_NS.LauncherGlass"),
        Style(KEY_MONO, "$CLASS_NS.LauncherMono"),
    )

    /**
     * 应用指定图标；未知键回退默认图标。成功返回 true，并保存最后实际应用的键。
     * 非目标 alias 先禁用、目标 alias 最后启用，避免切换过程中出现两个启动入口。
     */
    fun apply(context: Context, key: String): Boolean {
        val target = styles.firstOrNull { it.key == key } ?: styles.first()
        return try {
            val pm = context.packageManager
            styles.filter { it != target }.forEach { style ->
                pm.setComponentEnabledSetting(
                    ComponentName(context.packageName, style.component),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
            pm.setComponentEnabledSetting(
                ComponentName(context.packageName, target.component),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
            prefs(context).edit().putString(PREF_LAST_APPLIED, target.key).apply()
            true
        } catch (e: Exception) {
            Log.w(TAG, "apply icon '${target.key}' failed: $e")
            false
        }
    }

    /** 当前实际启用的图标风格；系统状态不可读时回退到最后成功应用的键。 */
    fun current(context: Context): String {
        val fallback = lastApplied(context)
        return runCatching {
            val pm = context.packageManager
            styles.firstOrNull { style ->
                runCatching {
                    pm.getComponentEnabledSetting(
                        ComponentName(context.packageName, style.component),
                    ) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                }.getOrDefault(false)
            }?.key ?: fallback
        }.getOrDefault(fallback)
    }

    /**
     * 消费 Rust 的图标切换命令。仅在图标和偏好都成功应用后删除命令文件；
     * 读取或应用失败时保留文件，等待 MainActivity 下次获得焦点重试。
     */
    fun processRustCommand(context: Context): Boolean {
        val appContext = context.applicationContext
        val command = File(appContext.filesDir, FILE_RUST_COMMAND)
        if (!command.exists()) return false
        val key = try {
            command.readText().trim()
        } catch (e: Exception) {
            Log.w(TAG, "read $FILE_RUST_COMMAND failed: $e")
            return false
        }
        if (!apply(appContext, key)) return false
        return deleteCommand(command)
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun lastApplied(context: Context): String {
        val saved = prefs(context).getString(PREF_LAST_APPLIED, KEY_DEFAULT)
        return styles.firstOrNull { it.key == saved }?.key ?: KEY_DEFAULT
    }

    private fun deleteCommand(file: File): Boolean {
        if (!file.delete() && file.exists()) {
            Log.w(TAG, "could not delete ${file.name}")
            return false
        }
        return true
    }
}
