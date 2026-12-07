package com.mt.pronto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryCodecTest {

    private val sample = AgentMemory(
        id = 12L,
        title = "分享图片 · 10-25 21:00",
        content = "来源：系统分享\n图片：2 张",
        createdAt = 1_700_000_000_000L,
        updatedAt = 1_700_000_100_000L,
        images = listOf("/data/images/12_0.jpg", "/data/images/12_1.jpg"),
        source = "shared",
        thumbnailPath = "/data/thumbs/12_0.jpg",
        imageHashes = listOf("abc123", "def456"),
        links = listOf("https://a.com/1.png")
    )

    @Test
    fun `编码后解码字段完全一致`() {
        val decoded = MemoryCodec.decode(MemoryCodec.encode(sample))
        assertEquals(sample, decoded)
    }

    @Test
    fun `旧版本 JSON 缺少新字段时回落到默认值`() {
        val legacy = """
            {"id":1,"title":"旧记忆","content":"正文","createdAt":100,"updatedAt":200,
             "images":["/a.jpg"]}
        """.trimIndent()
        val decoded = MemoryCodec.decode(legacy)
        assertEquals("manual", decoded!!.source)
        assertNull(decoded.thumbnailPath)
        assertTrue(decoded.imageHashes.isEmpty())
        assertTrue(decoded.links.isEmpty())
        assertEquals(listOf("/a.jpg"), decoded.images)
    }

    @Test
    fun `损坏的 JSON 返回 null 而不是抛异常`() {
        assertNull(MemoryCodec.decode("{不是 json"))
        assertNull(MemoryCodec.decode(""))
    }

    @Test
    fun `不存在的图片与缩略图会被过滤`() {
        val decoded = MemoryCodec.decode(MemoryCodec.encode(sample)) { path ->
            path.endsWith("12_0.jpg")
        }
        assertEquals(listOf("/data/images/12_0.jpg"), decoded!!.images)
        assertEquals("/data/thumbs/12_0.jpg", decoded.thumbnailPath)

        val missing = MemoryCodec.decode(MemoryCodec.encode(sample)) { false }
        assertTrue(missing!!.images.isEmpty())
        assertNull(missing.thumbnailPath)
    }

    @Test
    fun `空字符串与空白项不会写入列表`() {
        val json = """
            {"id":2,"title":"t","content":"c","createdAt":1,"updatedAt":1,
             "images":["","/b.jpg"],"imageHashes":[""],"links":["  "]}
        """.trimIndent()
        val decoded = MemoryCodec.decode(json)!!
        assertEquals(listOf("/b.jpg"), decoded.images)
        assertTrue(decoded.imageHashes.isEmpty())
        assertTrue(decoded.links.isEmpty())
    }

    @Test
    fun `中文与换行在往返中保持原样`() {
        val memory = sample.copy(content = "第一行\n第二行 · 中文标点，测试。")
        val decoded = MemoryCodec.decode(MemoryCodec.encode(memory))!!
        assertEquals("第一行\n第二行 · 中文标点，测试。", decoded.content)
    }
}
