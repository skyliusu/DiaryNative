package com.mt.pronto.aiframework.mcp

import com.mt.pronto.aiframework.tools.AppFunctions
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * McpResourceCatalog 契约测试。
 *
 * 关键约束只有一条：**资源通道必须与工具通道共享同一份隐私规则**。
 * 这里用一个只返回「可见记忆」的假 AppFunctions 来证明资源层不会自己去碰仓储，
 * 因此不会绕过 AppFunctions 里的 privacy / archived / deletedAt 过滤。
 */
class McpResourceCatalogTest {

    private class FakeFunctions(
        private val items: List<AppFunctions.MemorySnapshot> = sample,
    ) : AppFunctions {
        var lastListLimit: Int = -1

        override suspend fun search(query: String, limit: Int): List<AppFunctions.MemorySnapshot> =
            items.take(limit)

        override suspend fun list(limit: Int): List<AppFunctions.MemorySnapshot> {
            lastListLimit = limit
            return items.take(limit)
        }

        override suspend fun get(id: Long): AppFunctions.MemorySnapshot? =
            items.firstOrNull { it.id == id }

        override suspend fun save(content: String, title: String?, link: String?): Long = 1L
    }

    private fun catalog(
        functions: AppFunctions = FakeFunctions(),
        config: McpConfig = McpConfig(httpPort = 8711),
    ) = McpResourceCatalog(functions) { config }

    @Test
    fun definitionsExposeThreeStableUris() {
        val uris = catalog().definitions().map { it.uri }
        assertEquals(
            listOf(
                McpResourceCatalog.WELCOME_URI,
                McpResourceCatalog.INDEX_URI,
                McpResourceCatalog.CONFIG_URI,
            ),
            uris,
        )
    }

    @Test
    fun everyResourceHasNameDescriptionAndMimeType() = runTest {
        catalog().definitions().forEach { resource ->
            assertTrue("${resource.uri} 缺少 name", resource.name.isNotBlank())
            assertTrue("${resource.uri} 缺少 description", resource.description.isNotBlank())
            assertTrue("${resource.uri} 缺少 mimeType", resource.mimeType.isNotBlank())
        }
    }

    @Test
    fun welcomeMentionsToolsAndPrivacyRule() = runTest {
        val text = read(McpResourceCatalog.WELCOME_URI)
        assertTrue(text.contains("memory_search"))
        assertTrue(text.contains("memory_save"))
        assertTrue(text.contains("隐私"))
        assertTrue(text.contains("memory://index"))
    }

    @Test
    fun indexListsVisibleMemoriesAsJson() = runTest {
        val functions = FakeFunctions()
        val raw = read(McpResourceCatalog.INDEX_URI, functions)
        val array = McpResourceCatalog.asArray(raw)
        assertEquals(sample.size, array.size)
        // 索引是概览：只读一次 list，且限额与 INDEX_LIMIT 一致
        assertEquals(McpResourceCatalog.INDEX_LIMIT, functions.lastListLimit)
        assertTrue(raw.contains("第一条"))
    }

    @Test
    fun indexIsEmptyArrayWhenNoVisibleMemories() = runTest {
        val raw = read(McpResourceCatalog.INDEX_URI, FakeFunctions(emptyList()))
        assertEquals("[]", raw)
    }

    @Test
    fun configSummaryReflectsLiveConfig() = runTest {
        val config = McpConfig(httpPort = 9000, httpPath = "/custom", allowLan = true)
        val raw = read(McpResourceCatalog.CONFIG_URI, config = config)
        val obj = McpResourceCatalog.asObject(raw)
        assertEquals("9000", obj["httpPort"].toString())
        assertEquals("\"/custom\"", obj["httpPath"].toString())
        assertEquals("true", obj["allowLan"].toString())
    }

    private suspend fun read(
        uri: String,
        functions: AppFunctions = FakeFunctions(),
        config: McpConfig = McpConfig(),
    ): String {
        val resource = catalog(functions, config).definitions().first { it.uri == uri }
        return resource.read()
    }

    private companion object {
        val sample = listOf(
            AppFunctions.MemorySnapshot(
                id = 1L,
                title = "第一条",
                content = "正文",
                category = "生活",
                updatedAt = 1_700_000_000_000L,
                links = emptyList(),
            )
        )
    }
}
