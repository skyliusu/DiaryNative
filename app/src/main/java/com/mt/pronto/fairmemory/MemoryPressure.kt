package com.mt.pronto.fairmemory

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import com.mt.pronto.ui.configureThumbnailCache
import com.mt.pronto.ui.trimThumbnailCache

/**
 * 应用侧内存预算与释放动作。
 *
 * 「统一标准」落点：缓存上限按设备 memoryClass / lowRam 动态给，不再让所有机型都常驻 8MB；
 * 「智能通知」落点：TRIM / onTrimMemory 时分级释放缩略图缓存（本应用最大的可丢弃内存块）。
 */
object MemoryPressure {
    private const val TAG = "FairMemory"

    @Volatile
    private var configured = false

    fun configure(context: Context) {
        if (configured) return
        synchronized(this) {
            if (configured) return
            val am = context.applicationContext
                .getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memoryClassMb = am?.memoryClass ?: 128
            val lowRam = am?.isLowRamDevice == true
            val budget = MemoryBudget.thumbnailCacheBytes(memoryClassMb, lowRam)
            configureThumbnailCache(budget)
            configured = true
            Log.i(TAG, "memoryClass=${memoryClassMb}MB lowRam=$lowRam cache=${budget / 1024}KB")
        }
    }

    /** @return 大约释放的字节数，用于回执给系统。 */
    fun release(mode: ReleaseMode): Long {
        if (mode == ReleaseMode.NONE) return 0L
        val freed = runCatching { trimThumbnailCache(evictAll = mode == ReleaseMode.ALL) }
            .getOrDefault(0L)
        return freed.coerceAtLeast(0L)
    }
}
