package com.mt.pronto.ui.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.SgTextField

/** 帮助与反馈：搜索 + 常见问题（FAQ）。 */
@Composable
fun HelpScreen(onBack: () -> Unit) {
    val colors = LocalSgColors.current
    var keyword by remember { mutableStateOf("") }

    val faqs = remember {
        listOf(
            FaqItem("如何配置 AI 服务？", "进入「设置 → AI 功能」，填写 API 地址、API Key 与模型名称，并开启「启用 AI 功能」即可。"),
            FaqItem("怎么用 AI 生成标题？", "新建或编辑记忆时，在顶部「标题」旁点「AI 生成」；它会结合正文和图片给出 6-16 字标题。标题已有内容时按钮会变成「AI 重写」。"),
            FaqItem("实时动态/定时提醒不显示怎么办？", "请确认已在系统设置中允许拾光发送通知，并将拾光的电池优化设为「无限制」。"),
            FaqItem("AI 分析失败怎么办？", "检查网络与 AI 接口配置是否正确；可在「AI 功能 → 体验配置」开启「分析失败时自动重试」。"),
            FaqItem("删除的记忆还能恢复吗？", "删除后记忆会进入回收站并保留 30 天：记忆页右上「更多 → 回收站」可恢复或彻底删除；删除后 5 秒内首页还会出现「撤销」条。也可以长按任意记忆卡片，在底部删除面板中直接移入回收站。"),
            FaqItem("时间轴和年度回顾在哪里？", "记忆页右上「更多 → 时间轴」。时间轴会按月串起记录，并在顶部显示年度回顾和「那年今日」。"),
            FaqItem("怎么添加桌面小组件或快捷方式？", "桌面长按空白处添加「拾光」小组件；长按拾光图标可直接新建记忆、打开时间轴、搜索或进入隐私记忆。"),
            FaqItem("应用应该如何使用？", "在首页点击「+」新建记忆，或点击左下角「✦ 问拾光」与 AI 对话；分享内容也会归档为记忆。"),
            FaqItem("为什么通知划掉了还是会恢复？", "循环提醒会在到点后自动推进到下一次。要停止请进入该记忆，在「提醒时间」中清除提醒。"),
            FaqItem("为什么我的记忆没有自动进入分组？", "分组需要手动选择。新建/编辑记忆时在「分组」中选择目标分组，或到「分组」页手动归类。"),
            FaqItem("什么是分组？", "分组用于整理记忆，例如「工作」「生活」。在底部导航进入「分组」页即可新建、重命名或删除分组；顺序可在「设置 → 记忆能力 → 分组排序」里调整。"),
            FaqItem("数据存储在哪里？", "所有记忆、会话、识记均保存在本机 Room 数据库（应用私有目录），不经过服务器；可通过「设置 → 数据 → 备份与迁移」导出加密文件。"),
            FaqItem("时间轴、回收站在哪里？", "都在记忆页右上「更多」菜单里：「更多 → 时间轴」按月串起记录并显示年度回顾与「那年今日」；「更多 → 回收站」可恢复 30 天内删除的记忆。"),
            FaqItem("怎么调整底栏的页签顺序？", "进入「设置 → 记忆能力 → 底栏排序」，用上移/下移调整各页签的先后顺序；想隐藏某个页签可在「显示与主题 → 底栏与图标」里取消勾选。"),
            FaqItem("怎么让小爱接入拾光？", "在「设置 → AI 功能 → 小爱 / MCP」开启 MCP Server，复制地址和 Token；超级小爱需借助 MiAIPlus 等支持 HTTP MCP 的模块，在「插件 → MCP 插件」添加上地址与 Token，协议选 2025-11-25 或 2025-06-18。原生小爱不直接支持 MCP。"),
            FaqItem("备份包含图片吗？", "加密备份默认包含记忆、标签、分组、对话和识记数据；可在备份页打开「包含图片」，把图片一起加密（单张 ≤3MB，总计 ≤30MB），文件会明显变大。"),
            FaqItem("怎么换主题色和应用图标？", "「设置 → 显示与主题 → 主题色」可选六套强调色，选中立即生效；「应用图标」可切换默认 / 玻璃 / 单色三种风格，切换后桌面可能需要重新添加图标才刷新。"),
            FaqItem("通知记忆怎么用？", "「设置 → 记忆能力 → 通知记忆」开启后授予通知使用权即可，还能按关键词只保留关心的通知；全部在本机解析，不联网。"),
            FaqItem("隐私空间怎么更安全？", "在「设置 → 隐私记忆」里可设置独立隐私密码和诱饵 PIN。隐私页会禁止截屏、在最近任务中隐藏预览，切到后台自动上锁；诱饵 PIN 会进入空白隐私页。")
        )
    }

    val filtered = remember(keyword, faqs) {
        if (keyword.isBlank()) faqs
        else faqs.filter { it.title.contains(keyword, true) || it.answer.contains(keyword, true) }
    }

    SettingsScaffold("帮助与反馈", onBack) {
        SgTextField(
            value = keyword,
            onValueChange = { keyword = it },
            placeholder = "搜索帮助内容…",
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp)
        )

        if (filtered.isEmpty()) {
            SettingsInfoCard("没有找到相关问题")
        } else {
            SettingsGroup("常见问题") {
                filtered.forEachIndexed { index, faq ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        SgText(faq.title, role = SgTextRole.BodyLarge, color = colors.onSurface)
                        Spacer(Modifier.height(4.dp))
                        SgText(faq.answer, role = SgTextRole.Body, color = colors.onSurfaceSecondary)
                    }
                    if (index != filtered.lastIndex) SettingsDivider()
                }
            }
        }
    }
}

private data class FaqItem(val title: String, val answer: String)
