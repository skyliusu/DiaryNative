package com.mt.pronto.core

/**
 * Rust 核心（`pronto-core`）的唯一 JNI 入口。
 *
 * 约定（见 `docs/rust/PLAN.md` §3）：
 * - Kotlin → Rust 只从这里进，方法少而稳定；
 * - Rust → 平台能力走 [Platform] 回调，Rust 侧不允许直接依赖 Android API；
 * - 加载失败不抛异常，只把 [available] 置为 false，让调用方自行降级。
 *   这样即使某个 ABI 少了 .so，老版本编译链路也不会跟着崩。
 *
 * P0 阶段这里只有一个握手探针，业务方法在 P1 起逐个加。
 */
object NativeBridge {

    private const val LIB_NAME = "pronto_core"

    /** .so 是否加载成功。首次访问 [NativeBridge] 时才真正 dlopen。 */
    val available: Boolean by lazy {
        runCatching { System.loadLibrary(LIB_NAME) }.isSuccess
    }

    /**
     * 握手探针：返回 `"pong: <msg> (core x.y.z)"`。
     *
     * Rust 侧未加载或调用抛错时返回 null，不抛给调用方。
     */
    fun pingOrNull(msg: String): String? {
        if (!available) return null
        return runCatching { ping(msg) }.getOrNull()
    }

    /**
     * 让 Rust 的 `log` 输出接到 logcat。Application 启动时调用一次，重复调用无副作用。
     *
     * @param minLevel 与 [android.util.Log] 对齐：0=Off 1=Error 2=Warn 3=Info 4=Debug 5=Trace
     */
    fun ensureLogging(minLevel: Int = 4) {
        if (!available) return
        runCatching { initLogging(minLevel) }
    }

    /** 对应 Rust 的 `Java_com_mt_pronto_core_NativeBridge_ping`，返回 `pong: <msg> (core 1.0.0)`。 */
    @JvmStatic
    private external fun ping(msg: String): String

    /** 对应 Rust 的 `Java_com_mt_pronto_core_NativeBridge_initLogging`。 */
    @JvmStatic
    private external fun initLogging(minLevel: Int)

    // ------------------------------------------------------------------
    // 数据库只读探针（P1）。Rust 侧用自带的 SQLite 以只读方式打开 Room 的库，
    // 绝不写、绝不 DDL（见 docs/rust/PLAN.md §5）。
    // ------------------------------------------------------------------

    /**
     * Room 的 schema 版本（`PRAGMA user_version`）；读不到返回 -1。
     *
     * @param dbPath `context.getDatabasePath("shiguang.db").absolutePath`
     */
    fun schemaVersion(dbPath: String): Int {
        if (!available) return -1
        return runCatching { dbSchemaVersion(dbPath) }.getOrDefault(-1)
    }

    /** 未删除（不在回收站）的记忆条数；读不到返回 -1。 */
    fun countMemories(dbPath: String): Int {
        if (!available) return -1
        return runCatching { dbCountMemories(dbPath) }.getOrDefault(-1)
    }

    /**
     * 首页列表（未删除，updatedAt 倒序）的 JSON 数组；读不到返回 null。
     *
     * 字段名与 Kotlin 模型同名（camelCase），可直接给解析器用。
     */
    fun listMemoriesJson(dbPath: String, limit: Int = 50): String? {
        if (!available) return null
        return runCatching { dbListMemoriesJson(dbPath, limit) }.getOrNull()
    }

    @JvmStatic
    private external fun dbSchemaVersion(dbPath: String): Int

    @JvmStatic
    private external fun dbCountMemories(dbPath: String): Int

    @JvmStatic
    private external fun dbListMemoriesJson(dbPath: String, limit: Int): String?
}
