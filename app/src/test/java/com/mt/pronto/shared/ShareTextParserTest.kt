package com.mt.pronto.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareTextParserTest {

    @Test
    fun `从中文分享文案中提取链接`() {
        val text = "这张图不错 https://example.com/a.png 你看看，还有 https://img.test.cn/b.jpg"
        assertEquals(
            listOf("https://example.com/a.png", "https://img.test.cn/b.jpg"),
            ShareTextParser.extractLinks(text)
        )
    }

    @Test
    fun `去掉链接后的中文标点`() {
        val text = "看看这个：https://example.com/a.png。还有（https://example.com/b.jpg）"
        assertEquals(
            listOf("https://example.com/a.png", "https://example.com/b.jpg"),
            ShareTextParser.extractLinks(text)
        )
    }

    @Test
    fun `重复链接只保留一次`() {
        val text = "https://a.com/1.png https://a.com/1.png"
        assertEquals(listOf("https://a.com/1.png"), ShareTextParser.extractLinks(text))
    }

    @Test
    fun `识别常见图片扩展名`() {
        assertTrue(ShareTextParser.looksLikeImage("https://a.com/x.JPG?w=100"))
        assertTrue(ShareTextParser.looksLikeImage("https://a.com/x.webp#top"))
        assertFalse(ShareTextParser.looksLikeImage("https://a.com/article"))
        assertFalse(ShareTextParser.looksLikeImage("https://a.com/x.pdf"))
    }

    @Test
    fun `只允许 http 与 https`() {
        assertTrue(ShareTextParser.isDownloadable("https://a.com/x.png"))
        assertTrue(ShareTextParser.isDownloadable("http://a.com/x.png"))
        assertFalse(ShareTextParser.isDownloadable("file:///sdcard/x.png"))
        assertFalse(ShareTextParser.isDownloadable("content://media/external/images/1"))
        assertFalse(ShareTextParser.isDownloadable("ftp://a.com/x.png"))
        assertFalse(ShareTextParser.isDownloadable("https://a.com/a b.png"))
    }

    @Test
    fun `剥离链接后保留说明文字`() {
        val text = "今天的会议记录 https://a.com/1.png 记得看"
        assertEquals("今天的会议记录 记得看", ShareTextParser.stripLinks(text))
    }

    @Test
    fun `驼峰域名与查询参数不会被截断`() {
        val url = "https://Img.Example.COM/Path/AbC.jpeg?x=1&y=2"
        val action = ShareTextParser.extractLinks("图 $url 完")
        assertEquals(listOf(url), action)
    }

    @Test
    fun `短链接显示会截断并加省略号`() {
        val short = ShareTextParser.shortUrl("https://a.com/x.png", max = 12)
        assertEquals(12, short.length)
        assertTrue(short.endsWith("…"))
    }

    @Test
    fun `构造载荷时拆分说明文字与链接`() {
        val payload = SharePayload.of(
            imageUris = listOf("content://a", "content://a", "content://b"),
            rawText = "今天的设计稿 https://a.com/1.png 记得归档"
        )
        assertEquals(listOf("content://a", "content://b"), payload.imageUris)
        assertEquals("今天的设计稿 记得归档", payload.text)
        assertEquals(listOf("https://a.com/1.png"), payload.links)
    }

    @Test
    fun `只有纯文本时链接为空且文本保留`() {
        val payload = SharePayload.of(emptyList(), "  随手记一句  ")
        assertEquals("随手记一句", payload.text)
        assertTrue(payload.links.isEmpty())
        assertTrue(payload.imageUris.isEmpty())
    }

    @Test
    fun `只有链接时说明文字为空`() {
        val payload = SharePayload.of(emptyList(), "https://a.com/1.png")
        assertTrue(payload.text.isEmpty())
        assertEquals(listOf("https://a.com/1.png"), payload.links)
    }

    @Test
    fun `签名对同一内容稳定且与顺序无关`() {
        val a = SharePayload(
            imageUris = listOf("content://a", "content://b"),
            text = "hello",
            links = listOf("https://x/1", "https://x/2")
        )
        val b = SharePayload(
            imageUris = listOf("content://b", "content://a"),
            text = "hello ",
            links = listOf("https://x/2", "https://x/1")
        )
        assertEquals(a.signature(), b.signature())
    }
}
