package com.mt.pronto.fairmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FairMemoryTest {

    @Test
    fun protocolConstantsMatchItgsaSpec() {
        assertEquals("itgsa.intent.action.TRIM", FairMemoryContract.ACTION_TRIM)
        assertEquals("itgsa.intent.action.KILL", FairMemoryContract.ACTION_KILL)
        assertEquals(1, FairMemoryContract.TRANSACTION_EXCEPTION_REPLY) // IBinder.FIRST_CALL_TRANSACTION
        assertEquals(1000, FairMemoryContract.NOTIFY_TYPE_PHYSICAL)
        assertEquals(2000, FairMemoryContract.NOTIFY_TYPE_JAVA_HEAP)
        assertTrue(FairMemoryContract.REPLY_TIMEOUT_MS < 3_000L)
    }

    @Test
    fun actionMatchingIsCaseTolerant() {
        assertTrue(FairMemoryContract.isTrimAction("itgsa.intent.action.TRIM"))
        assertTrue(FairMemoryContract.isKillAction("itgsa.intent.action.KILL"))
        assertTrue(FairMemoryContract.isKillAction("itgsa.intent.action.KiLL"))
        assertFalse(FairMemoryContract.isKillAction("itgsa.intent.action.TRIM"))
        assertFalse(FairMemoryContract.isTrimAction(null))
    }

    @Test
    fun cacheBudgetScalesWithDeviceMemory() {
        assertEquals(2 * 1024 * 1024, MemoryBudget.thumbnailCacheBytes(512, lowRam = true))
        assertEquals(4 * 1024 * 1024, MemoryBudget.thumbnailCacheBytes(128, lowRam = false))
        assertEquals(6 * 1024 * 1024, MemoryBudget.thumbnailCacheBytes(256, lowRam = false))
        assertEquals(8 * 1024 * 1024, MemoryBudget.thumbnailCacheBytes(512, lowRam = false))
        // 拿不到 ActivityManager 时也不能给 0
        assertTrue(MemoryBudget.thumbnailCacheBytes(0, lowRam = false) > 0)
    }

    @Test
    fun trimLevelsMapToGradualRelease() {
        assertEquals(ReleaseMode.NONE, MemoryBudget.releaseModeFor(0))
        assertEquals(ReleaseMode.HALF, MemoryBudget.releaseModeFor(TrimLevel.RUNNING_MODERATE))
        assertEquals(ReleaseMode.HALF, MemoryBudget.releaseModeFor(TrimLevel.RUNNING_LOW))
        assertEquals(ReleaseMode.ALL, MemoryBudget.releaseModeFor(TrimLevel.RUNNING_CRITICAL))
        assertEquals(ReleaseMode.HALF, MemoryBudget.releaseModeFor(TrimLevel.UI_HIDDEN))
        assertEquals(ReleaseMode.HALF, MemoryBudget.releaseModeFor(TrimLevel.BACKGROUND))
        assertEquals(ReleaseMode.ALL, MemoryBudget.releaseModeFor(TrimLevel.MODERATE))
        assertEquals(ReleaseMode.ALL, MemoryBudget.releaseModeFor(TrimLevel.COMPLETE))
    }

    @Test
    fun pssBudgetDecidesAggressiveTrim() {
        assertTrue(MemoryBudget.budgetExceeded(950, 1000))
        assertTrue(MemoryBudget.budgetExceeded(900, 1000))
        assertFalse(MemoryBudget.budgetExceeded(800, 1000))
        // 系统没给上限时不要误判为超标
        assertFalse(MemoryBudget.budgetExceeded(9000, 0))
        assertFalse(MemoryBudget.budgetExceeded(0, 1000))
    }

    @Test
    fun sceneCodecRoundTrip() {
        val snapshot = SceneSnapshot(
            route = ROUTE_EDITOR,
            editor = mapOf("content" to "买牛奶\n鸡蛋", "title" to "购物", "images" to "/a.jpg\n/b.jpg"),
            chatInput = "",
            at = 1234L,
        )
        val restored = SceneStateCodec.decode(SceneStateCodec.encode(snapshot))
        assertEquals(snapshot, restored)
        assertTrue(snapshot.hasContent())
    }

    @Test
    fun sceneCodecRejectsGarbage() {
        assertNull(SceneStateCodec.decode(null))
        assertNull(SceneStateCodec.decode(""))
        assertNull(SceneStateCodec.decode("not-json"))
        assertFalse(SceneSnapshot().hasContent())
    }

    @Test
    fun registryReadsLatestValuesOnCollect() {
        SceneStateRegistry.clearRouteProvider()
        var text = "第一版"
        var input = "你好"
        val unregisterEditor = SceneStateRegistry.register("editor") { mapOf("content" to text) }
        val unregisterChat = SceneStateRegistry.register("chat") { mapOf("chatInput" to input) }
        SceneStateRegistry.setRouteProvider { ROUTE_CHAT }
        try {
            assertEquals("第一版", SceneStateRegistry.collect().editor["content"])
            assertEquals("你好", SceneStateRegistry.collect().chatInput)
            text = "改过的正文"
            input = "改过的输入"
            assertEquals("改过的正文", SceneStateRegistry.collect().editor["content"])
            assertEquals("改过的输入", SceneStateRegistry.collect().chatInput)
            assertEquals(ROUTE_CHAT, SceneStateRegistry.collect().route)
        } finally {
            unregisterEditor()
            unregisterChat()
            SceneStateRegistry.clearRouteProvider()
        }
    }

    @Test
    fun restoreIsConsumedExactlyOnce() {
        SceneRestore.offer(null)
        assertFalse(SceneRestore.shouldOpenEditor())
        SceneRestore.offer(
            SceneSnapshot(
                route = ROUTE_EDITOR,
                editor = mapOf("content" to "未保存的草稿"),
                chatInput = "待发送",
            )
        )
        assertTrue(SceneRestore.shouldOpenEditor())
        assertEquals(mapOf("content" to "未保存的草稿"), SceneRestore.takeEditor())
        assertEquals(emptyMap<String, String>(), SceneRestore.takeEditor())
        assertEquals("待发送", SceneRestore.takeChatInput())
        assertEquals("", SceneRestore.takeChatInput())
        assertFalse(SceneRestore.shouldOpenEditor())
        SceneRestore.offer(null)
    }

    @Test
    fun replyTextReportsReleaseAndBackup() {
        val ok = FairMemoryManager.describeReply("kill", 1000, 4096L, true, true)
        assertTrue(ok.contains("kill"))
        assertTrue(ok.contains("freedKb=4"))
        assertTrue(ok.contains("scene=saved"))
        assertTrue(FairMemoryManager.describeReply("trim", 2000, 0, true, false).contains("scene=none"))
        assertTrue(
            FairMemoryManager.describeReply("kill", 1000, 0, false, true).contains("scene=failed")
        )
    }
}
