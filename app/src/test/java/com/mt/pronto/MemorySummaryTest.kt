package com.mt.pronto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemorySummaryTest {

    @Test
    fun `解析纯 JSON 总结`() {
        val raw = """{"oneLiner":"一次愉快的海边旅行","keyPoints":["天气很好","看了日落"],"mood":"旅行","nextSteps":["整理照片"]}"""
        val s = MemorySummaryKit.parse(raw, "海边", "内容", emptyList())
        assertEquals("一次愉快的海边旅行", s.oneLiner)
        assertEquals(listOf("天气很好", "看了日落"), s.keyPoints)
        assertEquals("旅行", s.mood)
        assertEquals(listOf("整理照片"), s.nextSteps)
    }

    @Test
    fun `解析带围栏与前后说明的输出`() {
        val raw = """这是总结：
```json
{"oneLiner":"要点明确","keyPoints":["甲","乙"],"mood":"工作","nextSteps":["跟进"]}
```
希望有用。"""
        val s = MemorySummaryKit.parse(raw, "", "", emptyList())
        assertEquals("要点明确", s.oneLiner)
        assertEquals("工作", s.mood)
        assertEquals(listOf("甲", "乙"), s.keyPoints)
    }

    @Test
    fun `字段缺失时用离线兜底补齐`() {
        val raw = """{"oneLiner":"只有一句话"}"""
        val s = MemorySummaryKit.parse(raw, "标题", "正文内容足够长可以拆分。另一句也足够长。", listOf("旅行"))
        assertEquals("只有一句话", s.oneLiner)
        assertTrue(s.keyPoints.isNotEmpty())
        assertTrue(s.mood.isNotBlank())
        assertTrue(s.nextSteps.isNotEmpty())
    }

    @Test
    fun `非法 JSON 回落离线摘要`() {
        val s = MemorySummaryKit.parse("不是 JSON", "周末爬山", "今天去爬山很开心，看到了很美的风景。下次还要再来。", listOf("开心"))
        assertTrue(s.oneLiner.contains("爬山"))
        assertTrue(s.keyPoints.isNotEmpty())
        assertEquals("开心", s.mood)
    }

    @Test
    fun `离线兜底从标题与句子提取要点`() {
        val s = MemorySummaryKit.local(
            "项目上线",
            "今天项目终于上线了，团队都很兴奋。接下来要观察用户反馈。明天开会复盘。",
            listOf("工作")
        )
        assertEquals("项目上线", s.oneLiner)
        assertTrue(s.keyPoints.size >= 2)
        assertEquals("工作", s.mood)
        assertTrue(s.nextSteps.any { it.contains("日历") || it.contains("提醒") })
    }

    @Test
    fun `情绪词典命中旅行`() {
        val s = MemorySummaryKit.local("", "这周去海边旅行，拍了很多照片。", emptyList())
        assertEquals("旅行", s.mood)
    }

    @Test
    fun `短内容也有兜底要点与下一步`() {
        val s = MemorySummaryKit.local("", "短", emptyList())
        assertTrue(s.keyPoints.isNotEmpty())
        assertTrue(s.nextSteps.isNotEmpty())
        assertEquals("日常记录", s.mood)
    }
}
