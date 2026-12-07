package com.mt.pronto.fairmemory

/**
 * 金标联盟（ITGSA）「公平运行内存机制」广播协议。
 *
 * 依据：小米 HyperOS《公平运行内存适配：开发者文档》(2026-04-28, pId=2304)
 * 与 vivo 开放平台《公平运行内存机制适配》(doc/1013)，两家字段定义一致，一次接入多端通用。
 *
 * 流程：系统按 PSS / Java 堆阈值发 TRIM（预警）或 KILL（查杀）广播 →
 * 应用释放内存 / 备份现场 → 通过广播里携带的 [KEY_CALLBACK] Binder 回调处理结果（系统侧超时 3 秒）。
 */
object FairMemoryContract {
    const val ACTION_TRIM = "itgsa.intent.action.TRIM"
    const val ACTION_KILL = "itgsa.intent.action.KILL"

    const val BUNDLE_COMMON = "common"
    const val BUNDLE_EXTRA = "extra"

    const val KEY_NOTIFY_TYPE = "notifyType"
    const val KEY_NOTIFY_ID = "notifyId"
    const val KEY_REASON = "reason"
    const val KEY_ACTION = "action"
    const val KEY_CALLBACK = "callback"

    const val KEY_PSS = "pss"
    const val KEY_PSS_LIMIT = "pssLimit"
    const val KEY_HEAP_ALLOC = "heapAlloc"
    const val KEY_HEAP_CAPACITY = "heapCapacity"

    /** 1000 = 物理内存（PSS）异常，extra 里是 pss / pssLimit；2000 = Java 堆异常，extra 里是 heapAlloc / heapCapacity。 */
    const val NOTIFY_TYPE_PHYSICAL = 1000
    const val NOTIFY_TYPE_JAVA_HEAP = 2000

    /** 等价于 IBinder.FIRST_CALL_TRANSACTION；写成字面量便于 JVM 单测引用。 */
    const val TRANSACTION_EXCEPTION_REPLY = 1

    /** 0 = 已处理完成；非 0 = 部分完成（官方示例返回 0）。 */
    const val RESULT_OK = 0
    const val RESULT_PARTIAL = 1

    /** 系统侧超时 3 秒，留出余量在 2.5 秒兜底回调。 */
    const val REPLY_TIMEOUT_MS = 2_500L
    const val KEY_REPLY = "reply"

    fun isTrimAction(action: String?): Boolean =
        action?.endsWith(".TRIM", ignoreCase = true) == true

    fun isKillAction(action: String?): Boolean =
        action?.endsWith(".KILL", ignoreCase = true) == true
}
