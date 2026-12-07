package com.mt.pronto.shared

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.mt.pronto.shared.SharedInbox.InboxItem
import java.io.File

/**
 * 分享接收协调器：Intent 解析 → 收件箱落盘 → 归档 → 状态回写。
 *
 * 顺序很关键：**先入队再处理**。这样即使下载失败、权限被拒、进程被杀，
 * 分享内容仍保留在收件箱里，可自动续跑或手动重试。
 */
class ShareIntake(context: Context) {

    private val appContext = context.applicationContext

    val inbox = SharedInbox(File(appContext.filesDir, "shared_inbox"))

    /**
     * 解析并落盘；返回 null 表示这次分享没有任何可用内容。
     *
     * 入队前先把 content:// 图片字节固化到应用缓存（spool）：
     * 系统给分享应用的 Uri 读权限只在本次 Activity 生命周期内有效，
     * 固化后即使进程被杀、下次启动再续跑，图片依然可读。
     */
    fun accept(payload: SharePayload): InboxItem? {
        if (payload.isEmpty) return null
        val spooled = payload.copy(imageUris = payload.imageUris.map { spool(it) ?: it })
        return inbox.enqueue(spooled)
    }

    /** 复制到 cache/share_spool；失败或本来就是本地文件时返回 null（保留原 Uri）。 */
    private fun spool(uriString: String): String? = runCatching {
        val uri = Uri.parse(uriString)
        if (uri.scheme == "file") return null
        val dir = File(appContext.cacheDir, "share_spool").also { it.mkdirs() }
        val dst = File(dir, "spool_${System.currentTimeMillis()}_${(1000..9999).random()}")
        val copied = appContext.contentResolver.openInputStream(uri)?.use { input ->
            dst.outputStream().use { output -> input.copyTo(output) }
            true
        } ?: false
        if (!copied) {
            dst.delete()
            null
        } else {
            Uri.fromFile(dst).toString()
        }
    }.getOrNull()

    /** 处理单条：成功后标记 DONE 并记住记忆 id；失败标记 FAILED 等待重试。 */
    fun process(item: InboxItem): SharedImageIngest.Outcome = synchronized(lock) {
        val processing = inbox.markProcessing(item)
        val outcome = runCatching {
            SharedImageIngest.ingest(
                context = appContext,
                uris = processing.uris,
                text = processing.text,
                links = processing.links
            )
        }.getOrElse { e ->
            SharedImageIngest.Outcome(
                rejected = listOf("处理异常：${e.localizedMessage ?: e.javaClass.simpleName}")
            )
        }
        val latest = inbox.get(item.id) ?: processing
        when {
            outcome.hasMemory -> {
                inbox.markDone(latest, outcome.savedMemoryId, SharedImageIngest.summarize(outcome))
                cleanupSpool(processing)
            }

            // 全部重复：不是失败，已完成（内容本来就在记忆里），避免队列里堆积假失败
            outcome.duplicateCount > 0 && outcome.rejected.isEmpty() -> {
                inbox.markDone(latest, 0L, "内容已存在，未重复保存")
                cleanupSpool(processing)
            }

            else -> {
                val reason = outcome.rejected.joinToString("；").ifBlank { "没有可保存的内容" }
                inbox.markFailed(latest, reason)
            }
        }
        return outcome
    }

    /** 已成功归档后删除 spool 副本；失败项保留，供重试使用。 */
    private fun cleanupSpool(item: InboxItem) {
        item.uris.forEach { uriString ->
            if (uriString.startsWith("file:") && uriString.contains("share_spool")) {
                runCatching {
                    Uri.parse(uriString).path?.let { File(it).delete() }
                }
            }
        }
    }

    /** 应用启动时续跑：处理上次未完成的分享（含处理中被杀死的条目）。 */
    fun resumePending(): List<SharedImageIngest.Outcome> =
        inbox.pending().map { process(it) }

    /** 手动重试所有失败项（例如网络恢复、重新授权之后）。 */
    fun retryFailed(): List<SharedImageIngest.Outcome> =
        inbox.failed().map { process(it) }

    companion object {

        /** 全进程串行处理分享，避免自动续跑与手动重试并发造成重复归档。 */
        private val lock = Any()

        /** 从系统分享 Intent 解析出统一载荷：图片 Uri + 文本 + 文本中的链接。 */
        @Suppress("DEPRECATION")
        fun parse(intent: Intent?): SharePayload {
            if (intent == null) return SharePayload()
            val action = intent.action
            if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) {
                return SharePayload()
            }
            val uris = LinkedHashSet<String>()

            fun add(uri: Uri?) {
                if (uri != null) uris.add(uri.toString())
            }

            when (action) {
                Intent.ACTION_SEND -> add(intent.getParcelableExtra(Intent.EXTRA_STREAM))
                Intent.ACTION_SEND_MULTIPLE ->
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.forEach { add(it) }
            }
            intent.clipData?.let { clip ->
                for (i in 0 until clip.itemCount) add(clip.getItemAt(i).uri)
            }

            return SharePayload.of(
                imageUris = uris.toList(),
                rawText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            )
        }
    }
}
