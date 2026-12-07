package dev.dioxus.main

import android.app.Activity
import android.content.Context
import android.os.Looper
import android.util.Log
import java.io.File
import java.lang.ref.WeakReference
import java.util.TimeZone

/**
 * P1 边界的**唯一注入点**：加载 `libpronto_ui.so` 并把 `Context.filesDir` 交给 Rust。
 *
 * 为什么单独抽出来：ContentProvider 的 `onCreate` 早于 Activity，命令桥可能先于
 * MainActivity 起来；两处都要保证 Rust 侧已经有私有目录，否则 `paths::file` 会落到
 * 桌面回退目录（`%TEMP%/shiguang-rs`），队列就写丢了。
 *
 * 幂等：Rust 侧 `paths::is_injected()` 已经为真时返回 true；重复调用不会覆盖目录。
 */
object NativePaths {

    private const val TAG = "NativePaths"
    private const val MCP_SERVICE_PREFS = "mcp_service_rs"
    private const val KEY_MCP_SERVICE_ENABLED = "enabled"
    private const val FILE_MCP_SERVICE_ENABLE = "mcp_service_enable"
    private const val FILE_MCP_SERVICE_DISABLE = "mcp_service_disable"

    private val mcpCommandLock = Any()
    private val commandPokeInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    @Volatile
    private var ready = false

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var currentActivity: WeakReference<Activity>? = null

    @Synchronized
    fun ensure(context: Context): Boolean {
        // Provider 可能先注入并令 ready=true；Activity 到来时仍要更新 JNI 桥需要的上下文。
        appContext = context.applicationContext
        (context as? Activity)?.let { currentActivity = WeakReference(it) }
        if (ready) return true
        return try {
            System.loadLibrary("pronto_ui")
            val ok = setFilesDir(context.filesDir.absolutePath)
            ready = ok
            Log.i(TAG, "setFilesDir ok=$ok dir=${context.filesDir.absolutePath}")
            // L7：Rust 侧时间格式化原来写死 +8h，安卓上一律按设备当前时区注入（分钟）。
            // 失败只记日志：内置默认值仍可用，不该因为时区把启动链拉挂。
            val offsetMinutes = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
            val tzOk = runCatching { setTimeZoneOffsetMinutes(offsetMinutes) }
                .onFailure { Log.w(TAG, "setTimeZoneOffsetMinutes failed: $it") }
                .getOrDefault(false)
            Log.i(TAG, "setTimeZoneOffsetMinutes minutes=$offsetMinutes ok=$tzOk")
            ok
        } catch (e: Throwable) {
            Log.w(TAG, "ensure failed: $e")
            false
        }
    }

    /**
     * P0-2 自动备份：后台线程跑一次「到期检查 + 上传」。
     *
     * 用独立线程而不是协程：app-rs 没有引入 kotlinx-coroutines，这里也不需要结构化并发，
     * 异常一律吞掉记日志——备份失败不能影响启动。
     */
    fun runAutoBackupInBackground() {
        if (!ready) return
        Thread {
            runCatching { runAutoBackup() }
                .onSuccess { if (it.isNotEmpty()) Log.i(TAG, "autoBackup: $it") }
                .onFailure { Log.w(TAG, "autoBackup failed: $it") }
        }.apply { isDaemon = true }.start()
    }

    /** WorkManager 后台调用；Rust 自己判断是否到期，空串表示本次无需备份。 */
    @JvmStatic
    fun runAutoBackupBlocking(): String = if (ready) runAutoBackup() else ""

    /** Rust 侧是否已经拿到目录（调试 / 探针展示用）。 */
    val injected: Boolean get() = ready

    /**
     * Persist the desired MCP foreground-shell state and start or stop the shell.
     * The Rust listener itself is still initialized and stopped by MainActivity.
     *
     * Returns false only when the setting could not be persisted. Callers should
     * retain any Rust command file in that case so it can be retried.
     */
    @JvmStatic
    fun setMcpServiceEnabled(context: Context, enabled: Boolean): Boolean {
        val app = context.applicationContext
        // Commit before starting/stopping: a sticky service restart must immediately
        // observe the user's latest choice, and command files are deleted only on success.
        val saved = app.getSharedPreferences(MCP_SERVICE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_MCP_SERVICE_ENABLED, enabled)
            .commit()
        if (!saved) {
            Log.w(TAG, "Could not persist MCP foreground service enabled=$enabled")
            return false
        }
        if (enabled) McpServerService.start(app) else McpServerService.stop(app)
        Log.i(TAG, "MCP foreground service enabled=$enabled")
        return true
    }

    /** Whether the user has requested the Android MCP foreground shell. */
    @JvmStatic
    fun isMcpServiceEnabled(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(MCP_SERVICE_PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_MCP_SERVICE_ENABLED, false)

    /**
     * Consume the Rust file protocol for the Android MCP foreground shell.
     * MainActivity should call this on creation/window focus, then initialize or
     * stop the in-process Rust listener according to [isMcpServiceEnabled].
     *
     * If both markers exist, disable wins; this prevents a stale enable marker from
     * turning the service back on after a stop command. Returns whether a command
     * was applied. Failed preference writes leave the markers in place for retry.
     */
    @JvmStatic
    fun processRustMcpCommand(context: Context): Boolean = synchronized(mcpCommandLock) {
        val app = context.applicationContext
        val enable = File(app.filesDir, FILE_MCP_SERVICE_ENABLE)
        val disable = File(app.filesDir, FILE_MCP_SERVICE_DISABLE)
        val hasEnable = enable.exists()
        val hasDisable = disable.exists()
        if (!hasEnable && !hasDisable) return@synchronized false

        val enabled = hasEnable && !hasDisable
        if (!setMcpServiceEnabled(app, enabled)) return@synchronized false

        // Delete enable first so a failed disable deletion still leaves a fail-closed
        // marker behind if both commands were present.
        if (hasEnable) deleteMcpCommand(enable)
        if (hasDisable) deleteMcpCommand(disable)
        true
    }

    private fun deleteMcpCommand(file: File) {
        if (!file.delete() && file.exists()) {
            Log.w(TAG, "Could not delete MCP command ${file.name}")
        }
    }

    /**
     * 给 Rust JNI 设置页直接切换生物识别，避免等待下一次窗口聚焦。
     * 开启前必须已经保存并开启应用锁；返回值对应 Kotlin 设置结果。
     */
    @JvmStatic
    fun setAppLockBiometricEnabled(enabled: Boolean): Boolean {
        val context = appContext ?: return false
        return AppLockRs.setBiometricEnabled(context, enabled)
    }

    /**
     * 消费 Rust 写下的 app-lock 命令文件。主线程调用返回是否实际处理命令；
     * 其他线程返回 true 表示已经投递到主线程。无存活 Activity 时返回 false。
     */
    @JvmStatic
    fun processAppLockCommands(): Boolean {
        val activity = liveActivity() ?: return false
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return AppLockRs.processRustCommands(activity)
        }
        activity.runOnUiThread { AppLockRs.processRustCommands(activity) }
        return true
    }

    /**
     * 从 Rust 立即触发生物识别。成功解除锁屏，取消/失败显示 PIN 兜底。
     * 返回值表示已启动或已投递，不代表生物识别最终成功。
     */
    @JvmStatic
    fun requestAppLockBiometricPrompt(): Boolean {
        val activity = liveActivity() ?: return false
        val prompt: () -> Boolean = {
            AppLockRs.requestBiometricPrompt(
                activity,
                onSuccess = { AppLockRs.completeUnlock(activity) },
                onFallbackToPin = { AppLockRs.showPinFallback(activity) },
            )
        }
        return if (Looper.myLooper() == Looper.getMainLooper()) {
            prompt()
        } else {
            activity.runOnUiThread { prompt() }
            true
        }
    }

    private fun liveActivity(): Activity? =
        currentActivity?.get()?.takeUnless { it.isFinishing || it.isDestroyed }

    /**
     * 隐私空间截屏保护：解锁时开 FLAG_SECURE，锁定时关。
     * 无存活 Activity 时静默忽略（窗口都不存在了也就无所谓截屏）。
     */
    @JvmStatic
    fun setSecureWindow(enabled: Boolean) {
        val activity = liveActivity() ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            SecureWindow.set(activity, enabled)
        } else {
            activity.runOnUiThread { SecureWindow.set(activity, enabled) }
        }
    }

    /**
     * 是否正在充电（自动备份「仅充电」策略）。
     * 拿不到电池服务时返回 false——与 Kotlin 主包一致，宁可这次不备份。
     */
    @JvmStatic
    fun isCharging(): Boolean {
        val context = appContext ?: return false
        return runCatching {
            val manager = context.getSystemService(android.os.BatteryManager::class.java)
            manager?.isCharging == true
        }.getOrDefault(false)
    }

    /** 是否已获系统「通知使用权」授权。 */
    @JvmStatic
    fun isNotificationListenerEnabled(): Boolean {
        val context = appContext ?: return false
        return runCatching { NotificationMemoryService.isEnabled(context) }.getOrDefault(false)
    }

    /** 打开 Android 系统「通知使用权」设置页。 */
    @JvmStatic
    fun openNotificationListenerSettings(): Boolean {
        val context = liveActivity() ?: appContext ?: return false
        return runCatching { NotificationMemoryService.openSettings(context) }.getOrDefault(false)
    }

    /**
     * 写命令入队后，后台主动唤醒正式版 `MemoriesExportProvider.call("pullCommands")`
     * 消费并 ack 队列，避免用户不打开主包界面时写命令长期滞留。
     */
    @JvmStatic
    fun pokeMainAppCommandConsumer() {
        val context = appContext ?: return
        if (!commandPokeInFlight.compareAndSet(false, true)) return
        Thread {
            try {
                val uri = android.net.Uri.parse("content://com.diary.app.memories")
                val result = context.contentResolver.call(uri, "pullCommands", null, null)
                val applied = result?.getInt("applied", 0) ?: 0
                val remaining = result?.getInt("remaining", -1) ?: -1
                if (applied > 0 || remaining > 0) {
                    Log.i(TAG, "pokeMainAppCommandConsumer applied=$applied remaining=$remaining")
                }
            } catch (e: Throwable) {
                Log.w(TAG, "pokeMainAppCommandConsumer failed: $e")
            } finally {
                commandPokeInFlight.set(false)
            }
        }.apply {
            isDaemon = true
            name = "command-poke"
        }.start()
    }

    private external fun setFilesDir(path: String): Boolean

    private external fun setTimeZoneOffsetMinutes(minutes: Int): Boolean

    private external fun runAutoBackup(): String

    /** 停止当前 Rust 进程内的 MCP listener（前台服务通知「停止」时调用）。 */
    @JvmStatic
    external fun stopMcp()

    /** 确保当前 Rust 进程内的 MCP listener 已按保存的配置启动（前台服务启动/重建时调用）。 */
    @JvmStatic
    external fun ensureMcpRunning(): Boolean
}
