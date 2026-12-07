package com.mt.pronto.fairmemory

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** 接收 TRIM（预警）/ KILL（查杀）广播，处理后必须在 3 秒内回执。 */
class FairMemoryReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val kill = FairMemoryContract.isKillAction(action)
        if (!kill && !FairMemoryContract.isTrimAction(action)) return

        val app = context.applicationContext
        val data = intent.extras ?: return
        val common = runCatching { data.getBundle(FairMemoryContract.BUNDLE_COMMON) }
            .getOrNull() ?: return
        val extra = runCatching { data.getBundle(FairMemoryContract.BUNDLE_EXTRA) }
            .getOrNull()
        val notifyType = common.getInt(FairMemoryContract.KEY_NOTIFY_TYPE, 0)
        val notifyId = common.getInt(FairMemoryContract.KEY_NOTIFY_ID, 0)
        val callback = runCatching { common.getBinder(FairMemoryContract.KEY_CALLBACK) }
            .getOrNull()
        val pssKb = extra?.getInt(FairMemoryContract.KEY_PSS, 0) ?: 0
        val pssLimitKb = extra?.getInt(FairMemoryContract.KEY_PSS_LIMIT, 0) ?: 0

        val replied = AtomicBoolean(false)
        fun replyOnce(result: Int, message: String) {
            // 无论正常完成、异常还是超时兜底，只回一次
            if (replied.compareAndSet(false, true)) {
                FairMemoryCallback.reply(callback, notifyType, notifyId, result, message)
            }
        }

        // 独立看门狗线程：即便业务处理被意外拖住，也在系统 3 秒超时前给出回执。
        val guard = FairMemoryWatchdog.arm {
            replyOnce(FairMemoryContract.RESULT_PARTIAL, "timeout-guard")
        }
        try {
            val message = if (kill) {
                FairMemoryManager.onKill(app, notifyType)
            } else {
                FairMemoryManager.onTrim(app, notifyType, pssKb, pssLimitKb)
            }
            replyOnce(FairMemoryContract.RESULT_OK, message)
        } catch (t: Throwable) {
            Log.w(TAG, "handle failed: ${t.javaClass.simpleName}")
            replyOnce(FairMemoryContract.RESULT_PARTIAL, "handle-error")
        } finally {
            guard.cancel(false)
        }
    }

    companion object {
        private const val TAG = "FairMemory"
    }
}

private object FairMemoryWatchdog {
    private val scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "FairMemoryWatchdog").apply { isDaemon = true }
    }

    fun arm(task: () -> Unit): ScheduledFuture<*> = scheduler.schedule(
        task,
        FairMemoryContract.REPLY_TIMEOUT_MS,
        TimeUnit.MILLISECONDS
    )
}

/**
 * 按官方示例动态注册（不是 Manifest 静态注册）：
 * - 专门的 HandlerThread 处理广播，绝不占主线程 / 不影响 120Hz 动画帧；
 * - Android 13+ 用 RECEIVER_EXPORTED，否则收不到系统进程发来的广播；
 * - 幂等，Application 只初始化一次。
 */
internal object FairMemoryRegistrar {
    @Volatile
    private var registered: FairMemoryReceiver? = null

    fun register(context: Context) {
        if (registered != null) return
        synchronized(this) {
            if (registered != null) return
            val thread = HandlerThread("FairMemory").apply { start() }
            val receiver = FairMemoryReceiver()
            val filter = IntentFilter().apply {
                addAction(FairMemoryContract.ACTION_TRIM)
                addAction(FairMemoryContract.ACTION_KILL)
            }
            val handler = Handler(thread.looper)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.registerReceiver(receiver, filter, null, handler, Context.RECEIVER_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    context.registerReceiver(receiver, filter, null, handler)
                }
                registered = receiver
            }.onFailure {
                thread.quitSafely()
                Log.w("FairMemory", "register failed: ${it.javaClass.simpleName}")
            }
        }
    }
}
