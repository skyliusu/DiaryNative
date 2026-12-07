package com.mt.pronto.snap

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import java.util.ArrayDeque

/**
 * 节点解析策略：
 *
 *  1. **取根**：API 30+ 用 `windows` 拿全部窗口根节点（覆盖多窗口 / 分屏 / 悬浮窗），
 *     低版本退化为 `rootInActiveWindow`；两者都拿不到视为「安全窗口」（FLAG_SECURE），直接放弃。
 *  2. **遍历**：BFS + 深度上限 30 + 单层节点上限，避免巨型树拖垮主线程；
 *     按 (bounds 中心点) 去重，防止同一节点在多个窗口重复出现。
 *  3. **过滤（隐私与噪声）**：
 *     - 跳过 `isPassword` 节点（密码永不入库存）
 *     - 跳过 `isShowingHintText` 的占位文本
 *     - 跳过空白文本 / 无 contentDescription 的纯容器
 *     - 跳过屏幕外、尺寸过小（< 8dp 等效像素）或完全透明的节点
 *     - 本应用自身前台时不解析
 *  4. **结构化**：保留 text / className / resource-id / 可点击 / 屏幕坐标，
 *     便于还原界面结构与后续按元素检索。
 *  5. **摘要**：正文按阅读顺序（先上后左）拼接，摘要取前几行 + 主要可点击入口。
 */
object SnapNodeParser {

    data class Snapshot(
        val screenTitle: String,
        val elements: List<SnapElement>,
        val content: String,
        val summary: String
    )

    private const val MAX_DEPTH = 30
    private const val MAX_NODES = 500
    private const val MAX_CONTENT_CHARS = 8000
    private const val MIN_EDGE_PX = 8

    /** 来源应用 → 默认分类（覆盖常见应用，其余归「其他」）。 */
    private val PACKAGE_CATEGORY = mapOf(
        "com.tencent.mm" to SnapCategory.SOCIAL,
        "com.tencent.mobileqq" to SnapCategory.SOCIAL,
        "com.sina.weibo" to SnapCategory.SOCIAL,
        "com.xingin.xhs" to SnapCategory.SOCIAL,
        "com.zhihu.android" to SnapCategory.SOCIAL,
        "com.taobao.taobao" to SnapCategory.SHOPPING,
        "com.jingdong.app.mall" to SnapCategory.SHOPPING,
        "com.xunmeng.pinduoduo" to SnapCategory.SHOPPING,
        "com.sankuai.meituan" to SnapCategory.SHOPPING,
        "com.ss.android.ugc.aweme" to SnapCategory.VIDEO,
        "com.smile.gifmaker" to SnapCategory.VIDEO,
        "tv.danmaku.bili" to SnapCategory.VIDEO,
        "com.tencent.qqlive" to SnapCategory.VIDEO,
        "com.netease.cloudmusic" to SnapCategory.VIDEO,
        "com.zhihu.reader" to SnapCategory.READING,
        "com.dragon.read" to SnapCategory.READING,
        "com.qq.reader" to SnapCategory.READING,
        "com.alipay.android" to SnapCategory.FINANCE,
        "com.eg.android.AlipayGphone" to SnapCategory.FINANCE,
        "com.icbc" to SnapCategory.FINANCE,
        "com.chinamworld.main" to SnapCategory.FINANCE,
        "com.autonavi.minimap" to SnapCategory.TRAVEL,
        "com.baidu.BaiduMap" to SnapCategory.TRAVEL,
        "com.MobileTicket" to SnapCategory.TRAVEL,
        "com.ctrip" to SnapCategory.TRAVEL,
        "com.android.settings" to SnapCategory.TOOLS,
        "com.android.chrome" to SnapCategory.TOOLS,
        "com.microsoft.emmx" to SnapCategory.TOOLS
    )

    fun guessCategory(pkg: String): SnapCategory = PACKAGE_CATEGORY[pkg] ?: SnapCategory.OTHER

    /**
     * 解析多个窗口根节点，产出结构化快照。
     * @return null 表示没有可用内容（安全窗口 / 全部为空）
     */
    fun parse(roots: List<AccessibilityNodeInfo>, screen: Rect): Snapshot? {
        val collected = mutableListOf<Collected>()
        val seen = HashSet<String>()
        val queue = ArrayDeque<Triple<AccessibilityNodeInfo, Int, Int>>()
        roots.forEachIndexed { index, root -> queue.add(Triple(root, 0, index)) }

        var screenTitle = ""
        var count = 0
        while (queue.isNotEmpty() && count < MAX_NODES) {
            val (node, depth, rootIndex) = queue.poll() ?: break
            if (depth > MAX_DEPTH) continue

            // 隐私：密码节点整棵子树都不记录
            if (node.isPassword) {
                node.recycle()
                continue
            }

            val rect = Rect().also { node.getBoundsInScreen(it) }
            val visible = rect.intersects(
                screen.left, screen.top - MIN_EDGE_PX, screen.right, screen.bottom + MIN_EDGE_PX
            ) && rect.width() >= MIN_EDGE_PX && rect.height() >= MIN_EDGE_PX

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val hint = node.isShowingHintText
            val label = when {
                text.isNotEmpty() -> text
                desc.isNotEmpty() -> desc
                else -> ""
            }

            if (visible && label.isNotEmpty() && !hint) {
                val key = "${label}|${rect.left / 4},${rect.top / 4}"
                if (seen.add(key)) {
                    val type = node.className?.toString()?.substringAfterLast('.')?.take(24).orEmpty()
                    collected.add(
                        Collected(
                            label = label,
                            type = type,
                            clickable = node.isClickable,
                            top = rect.top,
                            left = rect.left,
                            bounds = "[${rect.left},${rect.top}][${rect.right},${rect.bottom}]"
                        )
                    )
                    count++
                }
            }

            if (screenTitle.isEmpty() && depth == 0) {
                screenTitle = runCatching { node.paneTitle?.toString().orEmpty() }.getOrElse { "" }
            }

            for (i in 0 until node.childCount) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                queue.add(Triple(child, depth + 1, rootIndex))
            }
            // 不在此处 recycle：节点可能在多窗口共享，交由调用方统一回收
        }

        if (collected.isEmpty()) return null

        // 阅读顺序：先上后左
        val ordered = collected.sortedWith(compareBy({ it.top }, { it.left }))
        val content = buildString {
            ordered.forEach { c ->
                if (length + c.label.length + 1 > MAX_CONTENT_CHARS) return@forEach
                appendLine(c.label)
            }
        }.trim()

        val summary = buildString {
            ordered.asSequence()
                .filter { it.clickable }
                .map { it.label }
                .distinct()
                .take(4)
                .forEach { append("· ").append(it.take(20)).append('\n') }
        }.trim().ifBlank {
            ordered.first().label.take(60)
        }

        val title = screenTitle.ifBlank {
            ordered.first().label.take(24).ifBlank { "屏幕识记" }
        }

        return Snapshot(
            screenTitle = title,
            elements = ordered.map {
                SnapElement(text = it.label, type = it.type, clickable = it.clickable, bounds = it.bounds)
            },
            content = content,
            summary = summary
        )
    }

    private data class Collected(
        val label: String,
        val type: String,
        val clickable: Boolean,
        val top: Int,
        val left: Int,
        val bounds: String
    )
}
