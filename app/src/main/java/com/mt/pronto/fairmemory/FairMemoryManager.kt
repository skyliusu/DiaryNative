package com.mt.pronto.fairmemory

import android.content.Context

/**
 * 公平运行内存适配总入口。
 *
 * - TRIM：轻量化备份现场（apply）+ 分级释放缓存，PSS 逼近预算时直接全清；
 * - KILL：现场数据同步落盘（commit）+ 全清缓存，全部是轻量操作，稳在 3 秒内；
 * - 标准 onTrimMemory：非金标机型同样受益，作为兼容兜底。
 *
 * 全程不弹 Toast / 通知、不启动 Activity、不请求网络：UI 提示由系统按场景化规范负责。
 */
object FairMemoryManager {

    fun initialize(context: Context) {
        val app = context.applicationContext
        MemoryPressure.configure(app)
        SceneRestore.offer(SceneStateStore.consume(app))
        FairMemoryRegistrar.register(app)
    }

    fun onTrim(app: Context, notifyType: Int, pssKb: Int, pssLimitKb: Int): String {
        val snapshot = SceneStateRegistry.collect()
        val saved = if (snapshot.hasContent()) {
            SceneStateStore.save(app, snapshot, sync = false)
        } else {
            true
        }
        val mode = if (MemoryBudget.budgetExceeded(pssKb, pssLimitKb)) {
            ReleaseMode.ALL
        } else {
            ReleaseMode.HALF
        }
        val freed = MemoryPressure.release(mode)
        return describeReply("trim", notifyType, freed, saved, snapshot.hasContent())
    }

    fun onKill(app: Context, notifyType: Int): String {
        val snapshot = SceneStateRegistry.collect()
        val saved = if (snapshot.hasContent()) {
            // commit 同步写：进程可能在回调后立刻被杀，apply 有丢数据窗口
            SceneStateStore.save(app, snapshot, sync = true)
        } else {
            true
        }
        val freed = MemoryPressure.release(ReleaseMode.ALL)
        return describeReply("kill", notifyType, freed, saved, snapshot.hasContent())
    }

    fun onStandardTrim(app: Context, level: Int) {
        val mode = MemoryBudget.releaseModeFor(level)
        if (mode == ReleaseMode.NONE) return
        val snapshot = SceneStateRegistry.collect()
        if (snapshot.hasContent()) SceneStateStore.save(app, snapshot, sync = false)
        MemoryPressure.release(mode)
    }

    /** 回执内容：官方 extra 目前只约定一个 reply 字段，把释放量 / 备份结果编码在字符串里。 */
    fun describeReply(
        kind: String,
        notifyType: Int,
        freedBytes: Long,
        saved: Boolean,
        hasScene: Boolean,
    ): String = buildString {
        append(kind)
        append("|type=").append(notifyType)
        append("|freedKb=").append(freedBytes / 1024)
        append("|scene=").append(
            when {
                !hasScene -> "none"
                saved -> "saved"
                else -> "failed"
            }
        )
    }
}
