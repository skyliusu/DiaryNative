package com.mt.pronto.mcp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.mt.pronto.AgentPrefs
import com.mt.pronto.DiaryApplication
import com.mt.pronto.MainActivity
import com.mt.pronto.R

/**
 * 保持 MCP HTTP 服务在应用退到后台后仍可被小爱 / MCP 客户端访问。
 * 使用 dataSync 前台服务：本地工具服务不是网络下载，但 Android 14 没有更贴近的通用类型。
 */
class McpServerService : Service() {

    private var server: McpServer? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(NOTIFICATION_ID, notification())
        } catch (e: Exception) {
            McpServerStatus.failed(
                AgentPrefs.mcpPort(this),
                "前台服务启动失败：${e.localizedMessage ?: e.javaClass.simpleName}"
            )
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_STOP -> {
                stopServer()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_RESTART -> {
                stopServer()
                // 让旧 ServerSocket 先释放端口，再拉起新配置
                handler.postDelayed({ launchServer() }, 150)
            }

            else -> if (server == null) launchServer()
        }
        return START_STICKY
    }

    private fun launchServer() {
        if (server != null) return
        val config = ((application as DiaryApplication).container).currentMcpConfig()
        val port = config.httpPort
        val token = AgentPrefs.mcpToken(this)
        McpServerStatus.starting(port)
        try {
            val started = McpServer(
                context = this,
                port = port,
                token = token,
                allowLan = config.allowLan,
                config = config
            )
            try {
                started.start()
                server = started
                McpServerStatus.running(port)
                updateNotification(port)
            } catch (e: Throwable) {
                runCatching { started.stop() }
                throw e
            }
        } catch (e: Throwable) {
            val reason = when {
                e.localizedMessage?.contains("address already in use", true) == true ->
                    "端口 $port 已被占用"
                else -> e.localizedMessage ?: e.javaClass.simpleName
            }
            McpServerStatus.failed(port, reason)
            server = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun stopServer(updateStatus: Boolean = true) {
        server?.stop()
        server = null
        if (updateStatus) McpServerStatus.stopped()
    }

    override fun onDestroy() {
        stopServer(updateStatus = false)
        // 端口占用等启动失败原因要留给设置页展示，不要被“已停止”覆盖
        if (McpServerStatus.state.value.error == null) {
            McpServerStatus.stopped()
        }
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "MCP 服务",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "拾光供小爱 / MCP 客户端调用的本地服务"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun notification(port: Int = AgentPrefs.mcpPort(this)): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("拾光 MCP 已开启")
            .setContentText("127.0.0.1:$port · 小爱 / MCP 客户端可连接")
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(port: Int) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, notification(port))
    }

    companion object {
        private const val CHANNEL_ID = "shiguang_mcp"
        private const val NOTIFICATION_ID = 8711
        private const val ACTION_START = "com.diary.app.mcp.START"
        private const val ACTION_RESTART = "com.diary.app.mcp.RESTART"
        private const val ACTION_STOP = "com.diary.app.mcp.STOP"

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, McpServerService::class.java).setAction(ACTION_START)
                )
            }.onFailure {
                McpServerStatus.failed(
                    AgentPrefs.mcpPort(context),
                    "无法启动 MCP 前台服务：${it.localizedMessage ?: it.javaClass.simpleName}"
                )
            }
        }

        fun restart(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, McpServerService::class.java).setAction(ACTION_RESTART)
                )
            }.onFailure {
                McpServerStatus.failed(
                    AgentPrefs.mcpPort(context),
                    "无法重启 MCP 前台服务：${it.localizedMessage ?: it.javaClass.simpleName}"
                )
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, McpServerService::class.java))
            }
        }

        fun ensureRunning(context: Context) {
            if (AgentPrefs.mcpEnabled(context) && !McpServerStatus.state.value.running) {
                start(context)
            }
        }
    }
}
