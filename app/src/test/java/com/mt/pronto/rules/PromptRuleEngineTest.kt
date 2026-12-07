package com.mt.pronto.rules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptRuleEngineTest {

    private val json = """
        {
          "version": 1,
          "personas": [
            {"id":"default","label":"贴心伙伴","prompt":"你是拾光，亲切有条理。"},
            {"id":"think","label":"思考伙伴","prompt":"你是拾光，善于提问。"},
            {"id":"broken","label":"缺提示词","prompt":""}
          ]
        }
    """.trimIndent()

    @Test
    fun `解析出全部合法人格`() {
        val list = PromptRuleEngine.parse(json)
        assertEquals(2, list.size)
        assertEquals("default", list.first().id)
        assertEquals("贴心伙伴", list.first().label)
        assertTrue(list.first().prompt.contains("亲切"))
    }

    @Test
    fun `缺少 label 时用 id 兜底`() {
        val list = PromptRuleEngine.parse(
            """{"personas":[{"id":"solo","prompt":"只有 id"}]}"""
        )
        assertEquals("solo", list.first().label)
    }

    @Test
    fun `非法 JSON 返回空列表而不是抛异常`() {
        assertTrue(PromptRuleEngine.parse("{不是 json").isEmpty())
        assertTrue(PromptRuleEngine.parse("").isEmpty())
    }

    @Test
    fun `没有 personas 字段返回空列表`() {
        assertTrue(PromptRuleEngine.parse("""{"version":1}""").isEmpty())
    }
}
