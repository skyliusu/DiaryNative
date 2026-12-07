package com.mt.pronto.notification

import android.content.Context
import android.graphics.drawable.Icon
import android.os.Bundle
import com.mt.pronto.R
import com.mt.pronto.data.db.MemoryEntity
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 小米「超级岛 / 焦点通知」客户端接入。
 *
 * 机制（与官方《小米超级岛开发指南》客户端方案一致）：在一条常规 Android 通知的
 * extras 中写入键 [EXTRA_FOCUS]（值为焦点模板 JSON，内嵌 `param_island` 超级岛模板），
 * 并把图标等二进制资源以 [EXTRA_BITMAP] Bundle 附带。系统 SystemUI 读到后即在顶部
 * 「超级岛」渲染摘要态/展开态卡片；在其它厂商或无该能力的系统上这些 extras 被忽略，
 * 通知照常显示，不会出错。
 *
 * 展示内容：事件标题、内容摘要、提醒时间（+ 提前量 / 重复），以及两个快捷操作
 * 「查看详情」（跳转到记忆详情）与「完成」（标记完成 / 清除一次性提醒）。
 *
 * ⚠️ 生产须知：要让岛真正「上岛」，应用须按官方流程在小米开放平台注册、开通超级岛服务、
 * 配置指纹证书并通过场景预审 / 设备白名单联调；本地未白名单时不渲染岛，但通知正常。
 */
object XiaomiSuperIsland {

    private const val EXTRA_FOCUS = "miui.focus.param"
    private const val EXTRA_BITMAP = "miui.focus.bitmap"
    private const val PIC_KEY = "island_icon"

    /** 构造可写入 Notification.extras 的 Bundle；任何异常都返回空 Bundle 以保证降级。 */
    fun buildExtras(context: Context, memory: MemoryEntity): Bundle {
        return runCatching { buildExtrasOrThrow(context, memory) }
            .getOrElse { Bundle() }
    }

    private fun buildExtrasOrThrow(context: Context, memory: MemoryEntity): Bundle {
        val summary = buildSummary(memory)
        val body = buildBody(memory)

        val actions = JSONArray().apply {
            put(JSONObject().apply {
                put("type", 0)
                put("actionIntentType", 1)
                put("actionTitle", "查看详情")
                put("actionIntent", viewIntentUri(memory.id))
            })
            put(JSONObject().apply {
                put("type", 2)
                put("actionTitle", "完成")
                put("actionBgColor", "#1EFFFFFF")
                put("actionBgPressColor", "#24FFFFFF")
                put("actionIntentType", 2)
                put("actionIntent", doneIntentUri(memory.id))
            })
        }

        val island = JSONObject().apply {
            put("islandProperty", 2)
            put("islandOrder", true)
            put("expandedTime", 60)
            put("bigIslandArea", JSONObject().apply {
                put("imageTextInfoLeft", JSONObject().apply {
                    put("type", 1)
                    put("picInfo", JSONObject().apply {
                        put("type", 3)
                        put("pic", PIC_KEY)
                    })
                })
                put("picInfo", JSONObject().apply {
                    put("type", 1)
                    put("pic", PIC_KEY)
                    put("contentDescription", "记忆提醒")
                })
            })
            put("smallIslandArea", JSONObject().apply {
                put("picInfo", JSONObject().apply {
                    put("type", 3)
                    put("pic", PIC_KEY)
                })
            })
        }

        val focus = JSONObject().apply {
            put("updatable", true)
            put("enableFloat", true)
            put("aodTitle", "记忆提醒")
            put("islandFirstFloat", false)
            put("baseInfo", JSONObject().apply {
                put("title", memory.title.ifBlank { "记忆提醒" })
                put("colorTitle", "#000000")
                put("content", body)
                put("colorContent", "#000000")
                put("subContent", summary)
                put("colorSubContent", "#FF6700")
                put("type", 2)
            })
            put("iconTextInfo", JSONObject().apply {
                put("title", memory.title.ifBlank { "记忆提醒" })
                put("content", body)
                put("subContent", summary)
            })
            put("actions", actions)
            put("param_island", island)
        }

        val root = JSONObject().apply { put("param_v2", focus) }

        val extras = Bundle()
        extras.putString(EXTRA_FOCUS, root.toString())

        // 图标资源：失败则跳过（系统对缺失图标有兜底，不影响整条通知）
        runCatching {
            val icon = Icon.createWithResource(context, R.drawable.ic_launcher_foreground)
            val bitmap = Bundle()
            bitmap.putParcelable(PIC_KEY, icon)
            extras.putBundle(EXTRA_BITMAP, bitmap)
        }
        return extras
    }

    private fun buildSummary(memory: MemoryEntity): String {
        val fmt = SimpleDateFormat("M月d日 HH:mm", Locale.getDefault())
        val base = fmt.format(Date(memory.reminderAt))
        val lead = leadText(memory.reminderLeadMin)
        val rep = repeatText(memory.reminderRepeat)
        return "$base$lead$rep"
    }

    private fun leadText(leadMin: Int): String = when (leadMin) {
        0 -> ""
        5 -> " · 提前5分钟"
        15 -> " · 提前15分钟"
        30 -> " · 提前30分钟"
        60 -> " · 提前1小时"
        else -> if (leadMin > 0 && leadMin % 60 == 0) " · 提前${leadMin / 60}小时"
        else if (leadMin > 0) " · 提前${leadMin}分钟" else ""
    }

    private fun repeatText(repeat: Int): String = when (repeat) {
        0 -> ""
        1 -> " · 每天"
        2 -> " · 每周"
        3 -> " · 每月"
        4 -> " · 每年"
        else -> if (repeat >= 10) " · 每${repeat - 10}天" else ""
    }

    private fun buildBody(memory: MemoryEntity): String {
        val raw = memory.content.ifBlank { memory.title }
            .replace(Regex("\\s+"), " ")
            .trim()
        return raw.ifBlank { "有一条记忆提醒" }.take(80)
    }

    private fun viewIntentUri(id: Long): String =
        "intent:#Intent;component=com.diary.app/.MainActivity;S.memory_id=$id;end"

    private fun doneIntentUri(id: Long): String =
        "intent:#Intent;action=com.diary.app.action.REMINDER_DONE;S.memory_id=$id;end"
}
