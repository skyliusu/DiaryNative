package com.mt.pronto.shared

/**
 * 一次系统分享被解析后的统一载荷：本地图片 Uri、分享文本、文本中的链接。
 * 该模型与 Android Intent 解耦，便于测试与持久化。
 */
data class SharePayload(
    val imageUris: List<String> = emptyList(),
    val text: String = "",
    val links: List<String> = emptyList()
) {
    val isEmpty: Boolean get() = imageUris.isEmpty() && text.isBlank() && links.isEmpty()

    /** 用于入队去重：同一次分享被系统重复投递时不产生第二条收件箱记录。 */
    fun signature(): String = buildString {
        imageUris.sorted().forEach { append("U:").append(it).append('|') }
        links.sorted().forEach { append("L:").append(it).append('|') }
        append("T:").append(text.trim())
    }

    companion object {
        /**
         * 由原始 Intent 数据构造载荷：图片 Uri 去重，文本拆成「说明文字 + 链接」，
         * 这样记忆正文可读、链接可单独检索与去重。
         */
        fun of(imageUris: List<String>, rawText: String): SharePayload {
            val text = rawText.trim()
            val links = ShareTextParser.extractLinks(text)
            val note = if (links.isEmpty()) text else ShareTextParser.stripLinks(text)
            return SharePayload(
                imageUris = imageUris.distinct(),
                text = note,
                links = links
            )
        }
    }
}

/** 分享文本解析：提取 http(s) 链接并判断哪些可能是图片地址。 */
object ShareTextParser {

    /**
     * 链接边界：空白、中英文引号括号、全角标点与中文都不算链接内容。
     * 中文必须排除 —— 否则「https://a.com/x.png。还有…」会把整句吞进 URL。
     */
    private val urlRegex = Regex(
        """https?://[^\s<>"'“”‘’（）()\[\]【】{}，。；：！？、\u4e00-\u9fa5]+""",
        RegexOption.IGNORE_CASE
    )

    private val imageExtensions = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif")

    /** 提取并规范化链接（去掉尾部中英文标点），保持原有顺序去重。 */
    fun extractLinks(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val result = LinkedHashSet<String>()
        urlRegex.findAll(text).forEach { match ->
            val url = normalize(match.value)
            if (url.length > 10) result.add(url)
        }
        return result.toList()
    }

    fun normalize(url: String): String = url.trim()
        .trimEnd('.', ',', ';', ':', '!', '?', '，', '。', '；', '：', '！', '？', '、', '~')

    /** 去掉文本中的链接，剩下的才是用户真正写的说明文字。 */
    fun stripLinks(text: String): String =
        urlRegex.replace(text, " ").replace(Regex("\\s+"), " ").trim()

    /** 是否是合法的可下载地址（仅允许 http/https，拒绝 file://、content:// 等）。 */
    fun isDownloadable(url: String): Boolean {
        val lower = url.lowercase()
        return (lower.startsWith("https://") || lower.startsWith("http://")) &&
            lower.length > 12 && !lower.contains(" ")
    }

    /** 按路径扩展名判断是否像图片链接；不带扩展名的链接仍会尝试下载并按 Content-Type 判定。 */
    fun looksLikeImage(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        val ext = path.substringAfterLast('.', "").takeIf { path.contains('.') } ?: return false
        return ext in imageExtensions
    }

    /** 链接在 UI / 记忆正文中的短显示形式。 */
    fun shortUrl(url: String, max: Int = 48): String =
        if (url.length <= max) url else url.take(max - 1) + "…"
}
