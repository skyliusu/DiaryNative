package com.mt.pronto.fairmemory

/** 与 android.content.ComponentCallbacks2 的 TRIM_MEMORY_* 取值一一对应（写成字面量便于 JVM 单测）。 */
object TrimLevel {
    const val RUNNING_MODERATE = 5
    const val RUNNING_LOW = 10
    const val RUNNING_CRITICAL = 15
    const val UI_HIDDEN = 20
    const val BACKGROUND = 40
    const val MODERATE = 60
    const val COMPLETE = 80
}

/** 释放力度：不清 / 减半 / 全清。 */
enum class ReleaseMode { NONE, HALF, ALL }

/**
 * 按设备内存等级给缓存定预算（公平运行内存「统一标准」的应用侧落点）。
 * 纯 Kotlin，不依赖 Android，便于单测。
 */
object MemoryBudget {
    /** 缩略图 LruCache 上限：低内存设备 2MB，普通 4MB，大内存 6~8MB。 */
    fun thumbnailCacheBytes(memoryClassMb: Int, lowRam: Boolean): Int {
        if (lowRam) return 2 * 1024 * 1024
        return when {
            memoryClassMb <= 0 -> 4 * 1024 * 1024
            memoryClassMb < 192 -> 4 * 1024 * 1024
            memoryClassMb < 384 -> 6 * 1024 * 1024
            else -> 8 * 1024 * 1024
        }
    }

    /** 标准 onTrimMemory 的分级策略：前台只减半，后台 / 危急全清。 */
    fun releaseModeFor(level: Int): ReleaseMode = when (level) {
        TrimLevel.COMPLETE, TrimLevel.MODERATE, TrimLevel.RUNNING_CRITICAL -> ReleaseMode.ALL
        TrimLevel.BACKGROUND, TrimLevel.UI_HIDDEN,
        TrimLevel.RUNNING_LOW, TrimLevel.RUNNING_MODERATE -> ReleaseMode.HALF
        else -> if (level >= TrimLevel.COMPLETE) ReleaseMode.ALL else ReleaseMode.NONE
    }

    /** PSS 已用掉 90% 以上预算时，TRIM 直接全清而不是只减半。 */
    fun budgetExceeded(pssKb: Int, pssLimitKb: Int): Boolean =
        pssLimitKb > 0 && pssKb > 0 && pssKb * 10 >= pssLimitKb * 9
}
