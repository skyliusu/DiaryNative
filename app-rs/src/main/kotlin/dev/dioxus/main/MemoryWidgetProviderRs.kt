package dev.dioxus.main

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * 2×2 桌面小组件：展示品牌与「记录此刻」。
 * 只构建静态 RemoteViews，不读取数据库或启动 Rust；点击后才拉起 MainActivity。
 */
class MemoryWidgetProviderRs : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        appWidgetIds.forEach { widgetId ->
            val views = RemoteViews(context.packageName, R.layout.widget_memory)
            views.setOnClickPendingIntent(
                R.id.widget_root,
                pending(context, ACTION_NEW_MEMORY, REQUEST_NEW_MEMORY),
            )
            views.setOnClickPendingIntent(
                R.id.widget_add,
                pending(context, ACTION_NEW_MEMORY, REQUEST_NEW_MEMORY),
            )
            views.setOnClickPendingIntent(
                R.id.widget_timeline,
                pending(context, ACTION_TIMELINE, REQUEST_TIMELINE),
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
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private companion object {
        const val ACTION_NEW_MEMORY = "dev.dioxus.main.action.NEW_MEMORY"
        const val ACTION_TIMELINE = "dev.dioxus.main.action.TIMELINE"
        const val REQUEST_NEW_MEMORY = 101
        const val REQUEST_TIMELINE = 102
    }
}
