package com.mt.pronto.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SharedInboxTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun inbox(dir: File = temp.newFolder("inbox")): SharedInbox = SharedInbox(dir)

    private fun payload(
        uris: List<String> = listOf("content://media/1"),
        text: String = "截图",
        links: List<String> = emptyList()
    ) = SharePayload(uris, text, links)

    @Test
    fun `入队后立即落盘并可重新读取`() {
        val dir = temp.newFolder("persist")
        val first = SharedInbox(dir)
        val item = first.enqueue(payload())
        assertNotNull(item)

        // 模拟进程重启：新实例读同一目录
        val reopened = SharedInbox(dir)
        val loaded = reopened.get(item!!.id)
        assertNotNull(loaded)
        assertEquals(listOf("content://media/1"), loaded!!.uris)
        assertEquals("截图", loaded.text)
        assertEquals(SharedInbox.Status.PENDING, loaded.status)
    }

    @Test
    fun `相同内容的分享不会重复入队`() {
        val inbox = inbox()
        val first = inbox.enqueue(payload())
        val second = inbox.enqueue(payload())
        assertEquals(first!!.id, second!!.id)
        assertEquals(1, inbox.list().size)
    }

    @Test
    fun `已完成的相同内容允许再次入队`() {
        val inbox = inbox()
        val first = inbox.enqueue(payload())!!
        inbox.markDone(first, memoryId = 42, note = "ok")
        val second = inbox.enqueue(payload())
        assertEquals(2, inbox.list().size)
        assertTrue(second!!.id != first.id)
    }

    @Test
    fun `空载荷不入队`() {
        assertNull(inbox().enqueue(SharePayload()))
    }

    @Test
    fun `处理失败会记录原因并进入失败列表`() {
        val inbox = inbox()
        val item = inbox.enqueue(payload())!!
        val processing = inbox.markProcessing(item)
        assertEquals(1, processing.attempts)
        assertEquals(SharedInbox.Status.PROCESSING, processing.status)

        inbox.markFailed(processing, "网络不可用")
        val failed = inbox.failed()
        assertEquals(1, failed.size)
        assertEquals("网络不可用", failed.first().lastError)
        assertTrue(inbox.pending().isEmpty())
    }

    @Test
    fun `待处理包含上次处理中被中断的条目`() {
        val inbox = inbox()
        val item = inbox.enqueue(payload())!!
        inbox.markProcessing(item)
        // 进程被杀后重启：PROCESSING 也要当作待处理续跑
        assertEquals(1, inbox.pending().size)
    }

    @Test
    fun `成功标记会记录记忆 id 与统计`() {
        val inbox = inbox()
        val item = inbox.enqueue(payload())!!
        inbox.markDone(item, memoryId = 7, note = "已保存 1 张")
        assertEquals(7L, inbox.get(item.id)!!.memoryId)
        val counts = inbox.counts()
        assertEquals(0, counts.first)
        assertEquals(0, counts.second)
    }

    @Test
    fun `写入过程不残留临时文件`() {
        val dir = temp.newFolder("atomic")
        val inbox = SharedInbox(dir)
        inbox.enqueue(payload())
        inbox.enqueue(payload(text = "另一条", uris = listOf("content://media/2")))
        val leftovers = dir.listFiles()!!.filter { it.name.endsWith(".tmp") }
        assertTrue(leftovers.isEmpty())
    }

    @Test
    fun `清理只删除过期已完成项并保留失败项`() {
        val dir = temp.newFolder("prune")
        val inbox = SharedInbox(dir)
        val old = 1_600_000_000_000L
        val done = inbox.enqueue(payload(uris = listOf("content://a")), now = old)!!
        inbox.markDone(done, 1, "ok")
        val failed = inbox.enqueue(payload(uris = listOf("content://b")), now = old)!!
        inbox.markFailed(failed, "下载失败")

        val removed = inbox.prune(keepDays = 30)
        assertEquals(1, removed)
        assertEquals(1, inbox.list().size)
        assertEquals(SharedInbox.Status.FAILED, inbox.list().first().status)
    }

    @Test
    fun `仅链接的分享也能入队并保留链接`() {
        val inbox = inbox()
        val item = inbox.enqueue(
            SharePayload(
                imageUris = emptyList(),
                text = "看看这个",
                links = listOf("https://a.com/1.png")
            )
        )!!
        assertEquals(listOf("https://a.com/1.png"), inbox.get(item.id)!!.links)
    }
}
