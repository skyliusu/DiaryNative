package com.mt.pronto

import android.app.Application
import android.util.Log
import androidx.work.Configuration
import androidx.work.WorkManager
import com.mt.pronto.core.AppContainer
import com.mt.pronto.core.NativeBridge
import com.mt.pronto.core.motion.MotionPrefs
import com.mt.pronto.data.flags.Flags
import com.mt.pronto.data.settings.SettingsMigrator
import com.mt.pronto.fairmemory.FairMemoryManager
import com.mt.pronto.fairmemory.TrimLevel
import com.mt.pronto.notification.Notifier
import com.mt.pronto.worker.AppWorkerFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 应用入口：接入金标联盟「公平运行内存机制」，并作为新架构的全局装配点。
 *
 * - 启动时按设备内存等级配置缓存预算、装载上次被查杀后的现场数据、注册 TRIM/KILL 广播；
 * - 标准 onTrimMemory / onLowMemory 作为非金标机型的兼容兜底；
 * - 注册走独立 HandlerThread，不占主线程，不影响 120Hz 动效帧预算。
 * - Flags(MMKV) 必须最先初始化，随后装配 [AppContainer] 与 WorkManager 自定义工厂。
 */
class DiaryApplication : Application(), Configuration.Provider {

    /** 全局手动 DI 容器；Repository / Worker / MCP / UI / 兼容层从这里取依赖。 */
    val container: AppContainer by lazy { AppContainer(this) }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        // MMKV 必须在任何 Flags 读写之前初始化
        Flags.initialize(this)
        // 动效开关：紧跟在 MMKV 之后，保证首帧动画就能读到用户设置，
        // 不会出现「冷启动先按默认动效播一半再跳变」。
        MotionPrefs.initialize(this)
        // Rust 核心（pronto-core）：把 Rust 的 log 接到 logcat。
        // .so 未加载成功时 ensureLogging 内部直接返回，不影响启动（P0 只验证链路）。
        NativeBridge.ensureLogging(if (BuildConfig.DEBUG) 4 else 3)
        FairMemoryManager.initialize(this)
        Notifier.ensureChannels(this)
        // 已移除 WorkManager 默认 initializer（见 Manifest），这里显式按自定义配置初始化，
        // 确保 AppWorkerFactory 生效（否则 AIAnalysisWorker 无注入构造器会崩溃）。
        WorkManager.initialize(this, workManagerConfiguration)
        // 一次性把旧 SharedPreferences 配置迁入 Protobuf / Flags（后台，不阻塞启动）
        appScope.launch {
            runCatching { SettingsMigrator.migrateOnce(this@DiaryApplication, container.settings) }
        }
        probeRustCoreReadPath()
    }

    /**
     * Rust 核心只读自检（P1 前置项）：
     * 用 Rust 自带的 SQLite 只读打开 Room 的库，把 schema 版本与记忆条数打到 logcat。
     *
     * 目的：在没有 Rust UI 的阶段，就能在真机上确认「Rust 能读 Kotlin 写的库」这一条链路。
     * 失败只会打警告，不影响任何现有功能。
     */
    private fun probeRustCoreReadPath() {
        if (!NativeBridge.available) return
        appScope.launch(Dispatchers.IO) {
            // 等 Room 首次建库 / 迁移完成，避免探针在库文件还不存在时误报失败。
            delay(1_500)
            val dbPath = getDatabasePath("shiguang.db").absolutePath // 同名常量见 AppDatabase.DB_NAME
            val schema = NativeBridge.schemaVersion(dbPath)
            val count = NativeBridge.countMemories(dbPath)
            if (schema < 0 || count < 0) {
                Log.w("DiaryApplication", "rust read probe FAILED: schema=$schema count=$count path=$dbPath")
            } else {
                Log.i("DiaryApplication", "rust read probe ok: schema=$schema memories=$count path=$dbPath")
            }
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(AppWorkerFactory(container))
            .build()

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        FairMemoryManager.onStandardTrim(this, level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        FairMemoryManager.onStandardTrim(this, TrimLevel.COMPLETE)
    }
}
