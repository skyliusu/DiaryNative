package com.mt.pronto.fairmemory

import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.util.Log

/**
 * 通过广播里携带的 IBinder 把处理结果回给系统。
 *
 * 协议（小米 / vivo 文档一致）：Parcel 依次写 notifyType、notifyId、result、Bundle，
 * 以 IBinder.FIRST_CALL_TRANSACTION + FLAG_ONEWAY 调用 transact。
 * 不持有全局 remote：每次广播用自己的 callback，避免旧 Binder 死亡后一直回执失败。
 */
object FairMemoryCallback {
    private const val TAG = "FairMemory"

    fun reply(
        binder: IBinder?,
        notifyType: Int,
        notifyId: Int,
        result: Int,
        message: String,
    ): Boolean {
        val remote = binder ?: return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            if (!remote.isBinderAlive) return false
            data.writeInt(notifyType)
            data.writeInt(notifyId)
            data.writeInt(result)
            // 官方示例只约定 extra 里放一个「reply」描述字段，不额外塞自定义 key
            data.writeBundle(Bundle().apply { putString(FairMemoryContract.KEY_REPLY, message) })
            remote.transact(
                FairMemoryContract.TRANSACTION_EXCEPTION_REPLY,
                data,
                reply,
                IBinder.FLAG_ONEWAY
            )
            reply.readException()
            true
        } catch (t: Throwable) {
            Log.w(TAG, "reply failed: ${t.javaClass.simpleName}")
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }
}
