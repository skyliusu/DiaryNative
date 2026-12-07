package dev.dioxus.main

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Android foreground-lifetime shell for the Rust MCP listener.
 *
 * The listener itself lives in the Rust process and is initialized by MainActivity.
 * This service deliberately does not create a second listener or claim ownership of
 * its socket; it only keeps the process eligible to run in the background.
 */
class McpServerService : Service() {

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            NativePaths.setMcpServiceEnabled(applicationContext, false)
            runCatching { NativePaths.stopMcp() }
            stopShell()
            return START_NOT_STICKY
        }

        // A sticky restart must not recreate the shell after the user disabled MCP.
        if (!NativePaths.isMcpServiceEnabled(applicationContext)) {
            Log.i(TAG, "MCP foreground service is disabled; stopping shell")
            stopShell()
            return START_NOT_STICKY
        }

        try {
            // The manifest declares specialUse, which is also used by this overload on
            // Android 10+. Enter foreground before loading the native library so the
            // system's foreground-service startup deadline is respected.
            startForeground(NOTIFICATION_ID, buildNotification())
        } catch (error: Throwable) {
            Log.e(TAG, "Could not start MCP foreground shell", error)
            stopShell()
            return START_NOT_STICKY
        }

        val nativeReady = NativePaths.ensure(applicationContext)
        if (!nativeReady) {
            Log.e(TAG, "NativePaths.ensure failed in MCP foreground service; stopping shell")
            stopShell()
            return START_NOT_STICKY
        }
        val listenerReady = runCatching { NativePaths.ensureMcpRunning() }
            .onFailure { Log.e(TAG, "ensureMcpRunning threw in MCP foreground service", it) }
            .getOrDefault(false)
        if (!listenerReady) {
            Log.e(TAG, "Rust MCP listener failed to start in foreground service; stopping shell")
            stopShell()
            return START_NOT_STICKY
        }
        Log.i(
            TAG,
            "MCP foreground shell and Rust listener active (NativePaths.ensure=$nativeReady, listener=$listenerReady)",
        )
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        Log.i(TAG, "MCP foreground shell destroyed; Rust listener lifecycle remains owned by the Activity")
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun stopShell() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "MCP 前台服务", NotificationManager.IMPORTANCE_LOW).apply {
                description = "保持拾光本地 MCP 服务在后台运行"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            },
        )
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            REQUEST_OPEN,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this,
            REQUEST_STOP,
            Intent(this, McpServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("拾光 MCP 前台服务")
            .setContentText("MCP 前台保活已开启")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", stop)
            .build()
    }

    companion object {
        private const val TAG = "McpServerService"
        private const val CHANNEL_ID = "shiguang_mcp_rs"
        private const val NOTIFICATION_ID = 8_711
        private const val REQUEST_OPEN = 8_712
        private const val REQUEST_STOP = 8_713
        private const val ACTION_START = "dev.dioxus.main.mcp.START"
        private const val ACTION_STOP = "dev.dioxus.main.mcp.STOP"

        fun start(context: Context) {
            val app = context.applicationContext
            runCatching {
                ContextCompat.startForegroundService(
                    app,
                    Intent(app, McpServerService::class.java).setAction(ACTION_START),
                )
            }.onFailure { error ->
                Log.e(TAG, "Could not request MCP foreground service start", error)
            }
        }

        fun stop(context: Context) {
            val app = context.applicationContext
            runCatching {
                app.stopService(Intent(app, McpServerService::class.java))
            }.onFailure { error ->
                Log.w(TAG, "Could not request MCP foreground service stop", error)
            }
            // Also clear a stale notification if the service is no longer alive.
            runCatching {
                app.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
            }.onFailure { error ->
                Log.w(TAG, "Could not clear MCP foreground notification", error)
            }
        }

        /** Called by MainActivity after consuming commands, including on cold start. */
        fun ensureRunning(context: Context) {
            if (NativePaths.isMcpServiceEnabled(context)) start(context)
        }
    }
}
