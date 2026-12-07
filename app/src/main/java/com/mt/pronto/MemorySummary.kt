package com.mt.pronto

import org.json.JSONObject

/**
 * 单条记忆的结构化总结结果。四段固定结构，供详情页「智能总结」卡片直接渲染。
 */
data class MemorySummary(
    val oneLiner: String,
    val keyPoints: List<String>,
    val mood: String,
    val nextSteps: List<String>
)

/**
 * 记忆总结的纯逻辑层：提示词构造、AI 结果解析、离线提取式兜底。
 * 不依赖 Android / Compose，便于单元测试；UI 只消费 [MemorySummary]。
 */
object MemorySummaryKit {

    const val SYSTEM_PROMPT: String =
        "你是拾光，擅长把生活记录浓缩成清晰的结构化摘要。" +
            "只输出一个 JSON 对象，不要 Markdown 代码块、不要任何解释文字。" +
            "字段：oneLiner（一句话概括，不超过 40 字）、" +
            "keyPoints（2-4 条关键要点，每条不超过 40 字）、" +
            "mood（一个主题或情绪标签，如 开心 / 疲惫 / 旅行 / 思考）、" +
            "nextSteps（1-3 条具体可执行的下一步）。用中文。"

    /** 构造要求结构化输出的提示词；图片路径交给调用方按需附加到 AiAgent.ChatMessage。 */
    fun userPrompt(title: String, content: String, tags: List<String>): String = buildString {
        append("请总结下面这条记忆，严格按系统要求的 JSON 字段输出。\n\n")
        append("标题：").append(title.ifBlank { "（无标题）" }).append('\n')
        append("标签：").append(tags.joinToString("、").ifBlank { "（无）" }).append('\n')
        append("正文：\n").append(content.ifBlank { "（无正文，请依据标题与标签总结）" })
    }

    /**
     * 容错解析 AI 输出：支持 ```json 围栏、前后说明文字、字段缺失与类型偏差。
     * 任一段缺失时用离线兜底补齐，保证返回的一定是可渲染的完整结构。
     */
    fun parse(raw: String, title: String, content: String, tags: List<String>): MemorySummary {
        val fallback = local(title, content, tags)
        val jsonText = extractJsonObject(raw) ?: return fallback
        return try {
            val obj = JSONObject(jsonText)
            MemorySummary(
                oneLiner = obj.optString("oneLiner", "").ifBlank { fallback.oneLiner },
                keyPoints = obj.optStringArray("keyPoints").ifEmpty { fallback.keyPoints },
                mood = obj.optString("mood", "").ifBlank { fallback.mood },
                nextSteps = obj.optStringArray("nextSteps").ifEmpty { fallback.nextSteps }
            )
        } catch (_: Exception) {
            fallback
        }
    }

    private fun JSONObject.optStringArray(name: String): List<String> {
        val arr = optJSONArray(name) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optString(i, "").takeIf { it.isNotBlank() }?.let { normalize(it) }
        }
    }

    /** 从可能带围栏/前后说明的文本里截出第一个完整 JSON 对象。 */
    private fun extractJsonObject(raw: String): String? {
        val start = raw.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until raw.length) {
            val c = raw[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return raw.substring(start, i + 1)
                }
            }
        }
        return null
    }

    /**
     * 离线提取式兜底摘要：不联网、不配置 AI 也能用。
     * - 一句话概括：优先标题，否则取首句；
     * - 关键要点：按句长与信息量挑最多 3 句；
     * - 主题情绪：先取标签，再用小词典匹配，最后回退「日常记录」；
     * - 下一步：按内容里出现的时间/人物/地点信号给两条通用建议。
     */
    fun local(title: String, content: String, tags: List<String>): MemorySummary {
        val cleanTitle = normalize(title)
        val cleanContent = normalize(content)
        val sentences = splitSentences(cleanContent)

        val oneLiner = when {
            cleanTitle.isNotBlank() -> truncate(cleanTitle, 40)
            sentences.isNotEmpty() -> truncate(sentences.first(), 40)
            else -> "这条记忆暂时没有文字内容"
        }

        val keyPoints = sentences
            .asSequence()
            .map { truncate(it, 40) }
            .distinct()
            .take(3)
            .toList()
            .ifEmpty { tags.take(3).map { truncate(normalize(it), 40) } }
            .ifEmpty { listOf("内容较短，建议补充当时的时间、地点与感受") }

        val mood = detectMood(tags, cleanContent)

        val nextSteps = mutableListOf<String>()
        if (containsAny(cleanContent, listOf("明天", "下周", "计划", "要做", "待办", "会议", "截止"))) {
            nextSteps += "把提到的时间安排进日历或提醒"
        }
        if (containsAny(cleanContent, listOf("朋友", "同学", "同事", "家人", "约", "见面")) || tags.any { it.startsWith("人物:") }) {
            nextSteps += "找机会和记录里的人联系一下"
        }
        if (containsAny(cleanContent, listOf("旅行", "去", "景点", "城市", "出差")) || tags.any { it.startsWith("地点:") }) {
            nextSteps += "把这次经历的照片整理进一条回顾"
        }
        if (nextSteps.isEmpty()) {
            nextSteps += "过段时间回看这条记忆，补充新的感受"
        }
        if (nextSteps.size < 2) {
            nextSteps += "把最想记住的一点转述给身边的人"
        }

        return MemorySummary(oneLiner, keyPoints, mood, nextSteps.take(3))
    }

    private fun normalize(s: String): String =
        s.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim().replace(Regex("\\s+"), " ")

    private fun splitSentences(text: String): List<String> =
        text.split(Regex("(?<=[。！？!?；;])|\\s+"))
            .map { it.trim().trim('、', ',', '，', '.') }
            .filter { it.length >= 4 }

    private fun truncate(s: String, max: Int): String =
        if (s.length <= max) s else s.substring(0, max - 1) + "…"

    private fun containsAny(text: String, words: List<String>): Boolean =
        words.any { text.contains(it, ignoreCase = true) }

    /** 主题情绪词典：命中即返回标签，未命中则取第一个普通标签，再回退。 */
    private fun detectMood(tags: List<String>, content: String): String {
        val dictionary = listOf(
            "开心" to listOf("开心", "高兴", "快乐", "笑", "愉快", "惊喜"),
            "难过" to listOf("难过", "伤心", "哭", "失落", "沮丧"),
            "疲惫" to listOf("累", "疲惫", "困", "加班", "熬夜"),
            "旅行" to listOf("旅行", "出游", "景点", "爬山", "海边"),
            "思考" to listOf("思考", "反思", "想到", "意识到", "感悟"),
            "工作" to listOf("工作", "会议", "项目", "客户", "上线"),
            "家人" to listOf("家人", "爸妈", "孩子", "父母", "聚餐")
        )
        for ((label, words) in dictionary) {
            if (containsAny(content, words)) return label
        }
        return tags.firstOrNull { !it.startsWith("人物:") && !it.startsWith("地点:") }
            ?.let { truncate(normalize(it), 12) }
            ?: "日常记录"
    }
}
