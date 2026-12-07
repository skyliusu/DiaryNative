package com.mt.pronto.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.mt.pronto.MainActivity
import com.mt.pronto.R

/**
 * 2×2 桌面小组件：展示品牌与「记录此刻」，
 * 主按钮新建记忆，副按钮进入时间轴。不查询数据库，保持 onUpdate 极轻。
 */
class MemoryWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { widgetId ->
            val views = RemoteViews(context.packageName, R.layout.widget_memory)
            views.setOnClickPendingIntent(
                R.id.widget_root,
                pending(context, MainActivity.ACTION_NEW_MEMORY, 101)
            )
            views.setOnClickPendingIntent(
                R.id.widget_add,
                pending(context, MainActivity.ACTION_NEW_MEMORY, 101)
            )
            views.setOnClickPendingIntent(
                R.id.widget_timeline,
                pending(context, MainActivity.ACTION_TIMELINE, 102)
            )
            appWidgetManager.updateAppWidget(widgetId, views)
        }
    }

    private fun pending(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            this.action = action
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
