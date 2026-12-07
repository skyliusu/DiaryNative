package com.mt.pronto.snap

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * 拾光「截屏识记」无障碍服务。
 *
 * 能力：
 *  - **手动触发**：App 内点击「立即识记」→ 通过 [SnapBridge] 通知本服务
 *  - **跟随系统截图**：ContentObserver 监听 MediaStore 新增图片，识别到截图后识记当前界面（推荐，最省电）
 *  - **主动识记**：窗口状态变化去抖后识记，受最小间隔与来源黑名单限制
 *
 * 隐私：
 *  - 安全窗口（FLAG_SECURE，如银行/支付页）拿不到根节点，自动放弃，不记录
 *  - 密码输入框（isPassword）整棵子树不入库
 *  - 用户屏蔽的来源应用不记录；本应用自身前台不记录
 *  - 全部数据仅写入应用私有目录，无任何网络上传
 *
 * 稳定性：
 *  - 事件处理全部包在 runCatching 内，单次异常不影响服务存活
 *  - 截图请求节流 ≥ 400ms（AOSP 自身也有约 333ms 限制）
 *  - 节点遍历在 IO 线程，主线程只做事件分发
 */
class SnapMemoryService : AccessibilityService() {

    companion object {
        private const val TAG = "SnapMemoryService"
        private const val ACTION_MANUAL = "com.diary.app.snap.MANUAL_CAPTURE"
        private const val SETTLE_MS = 1200L          // 窗口事件去抖
        private const val SHOT_DEBOUNCE_MS = 900L    // 截图回调去抖
        private const val SHOT_MAX_AGE_MS = 15_000L  // 只处理刚刚生成的截图
        private const val MIN_SCREENSHOT_GAP_MS = 400L

        private val shotKeywords = listOf(
            "screenshot", "screen_shot", "screencap", "screen_capture",
            "screen-shot", "截图", "屏幕截图"
        )

        /** UI → 服务：请求一次手动识记。 */
        private val manualRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

        /** 服务 → UI：最近一次识记结果（供界面提示）。 */
        private val lastResult = MutableStateFlow<String?>(null)

        fun isEnabled(context: Context): Boolean {
            val expected = ComponentName(context, SnapMemoryService::class.java)
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabled.split(':').any { flat ->
                ComponentName.unflattenFromString(flat) == expected
            }
        }

        fun requestManualCapture() {
            manualRequests.tryEmit(Unit)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store by lazy { SnapMemoryStore.get(applicationContext) }
    private val mainHandler = Handler(Looper.getMainLooper())

    private var captureInFlight = false
    private var lastCaptureAt = 0L
    private var lastScreenshotAt = 0L
    private var pendingWindowRunnable: Runnable? = null
    private var pendingShotRunnable: Runnable? = null
    private var pendingShotUri: Uri? = null
    private var currentPackage: String = ""

    private val screenshotObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            super.onChange(selfChange, uri)
            if (SnapPrefs.autoMode(applicationContext) != SnapAutoMode.FOLLOW_SHOT) return
            if (captureInFlight) return
            pendingShotRunnable?.let(mainHandler::removeCallbacks)
            pendingShotUri = uri
            val runnable = Runnable { handleScreenshotDetected(uri) }
            pendingShotRunnable = runnable
            mainHandler.postDelayed(runnable, SHOT_DEBOUNCE_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "snap service connected")
        applicationContext.contentResolver.registerContentObserver(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            true,
            screenshotObserver
        )
        scope.launch {
            manualRequests.collect {
                val pkg = currentPackage
                scope.launch { capture(trigger = "manual", sourcePackage = pkg, imageUri = null) }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_MANUAL) {
            requestManualCapture()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val ev = event ?: return
        runCatching {
            when (ev.eventType) {
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                    val pkg = ev.packageName?.toString().orEmpty()
                    if (pkg.isNotBlank()) currentPackage = pkg
                    scheduleWindowCapture()
                }
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
                AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                    // 内容变化仅做轻量去抖：刷新当前包名，不直接触发识记
                    val pkg = ev.packageName?.toString().orEmpty()
                    if (pkg.isNotBlank()) currentPackage = pkg
                }
            }
        }.onFailure { Log.w(TAG, "event handling failed: ${it.message}") }
    }

    override fun onInterrupt() {
        // 系统要求实现；无需额外处理
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { applicationContext.contentResolver.unregisterContentObserver(screenshotObserver) }
        scope.cancel()
    }

    // ── 触发策略 ──

    private fun scheduleWindowCapture() {
        if (SnapPrefs.autoMode(applicationContext) != SnapAutoMode.ACTIVE) return
        pendingWindowRunnable?.let(mainHandler::removeCallbacks)
        val runnable = Runnable {
            scope.launch { capture(trigger = "auto", sourcePackage = currentPackage, imageUri = null) }
        }
        pendingWindowRunnable = runnable
        mainHandler.postDelayed(runnable, SETTLE_MS)
    }

    private fun handleScreenshotDetected(uri: Uri?) {
        scope.launch {
            runCatching {
                if (captureInFlight) return@runCatching
                val resolver = applicationContext.contentResolver

                // 去重：同一次截图可能触发多次 onChange
                val uriKey = uri?.toString().orEmpty()
                if (uriKey.isNotBlank() && uriKey == SnapPrefs.lastShotUri(applicationContext)) {
                    return@runCatching
                }

                // 校验：必须是「刚刚生成的截图」
                val isRecentScreenshot = if (uri != null) {
                    resolver.query(
                        uri,
                        arrayOf(
                            MediaStore.Images.Media.DISPLAY_NAME,
                            MediaStore.Images.Media.DATE_ADDED,
                            MediaStore.Images.Media.RELATIVE_PATH
                        ),
                        null,
                        null,
                        null
                    )?.use { c ->
                        if (!c.moveToFirst()) return@use false
                        val name = (c.getString(c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)) ?: "").lowercase()
                        val path = runCatching {
                            c.getString(c.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH))
                        }.getOrNull()?.lowercase().orEmpty()
                        val addedSeconds = c.getLong(c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED))
                        val fresh = System.currentTimeMillis() / 1000 - addedSeconds <= SHOT_MAX_AGE_MS / 1000
                        fresh && (shotKeywords.any { name.contains(it) || path.contains(it) })
                    } ?: false
                } else false

                if (!isRecentScreenshot) return@runCatching

                SnapPrefs.setLastShotUri(applicationContext, uriKey)
                capture(trigger = "screenshot", sourcePackage = currentPackage, imageUri = uri)
            }.onFailure { Log.w(TAG, "screenshot handling failed: ${it.message}") }
        }
    }

    // ── 识记主流程 ──

    private suspend fun capture(trigger: String, sourcePackage: String, imageUri: Uri?) {
        if (captureInFlight) return
        val context = applicationContext
        val mode = SnapPrefs.autoMode(context)

        // 手动触发不受自动模式限制；自动触发受模式与频率限制
        if (trigger != "manual") {
            if (mode == SnapAutoMode.OFF) return
            if (trigger == "auto" && mode != SnapAutoMode.ACTIVE) return
            if (trigger == "screenshot" && mode != SnapAutoMode.FOLLOW_SHOT) return
            val interval = SnapPrefs.interval(context).ms
            if (System.currentTimeMillis() - lastCaptureAt < interval) return
        }

        // 隐私：本应用自身前台不记录
        if (sourcePackage == packageName) return
        // 隐私：用户屏蔽的来源
        if (sourcePackage.isNotBlank() && sourcePackage in SnapPrefs.blockedPackages(context)) return

        captureInFlight = true
        try {
            val roots = collectRoots() ?: run {
                // 安全窗口或无内容：静默放弃
                return
            }
            val screen = Rect().also { r ->
                runCatching {
                    val dm = resources.displayMetrics
                    r.set(0, 0, dm.widthPixels, dm.heightPixels)
                }
            }
            val snapshot = SnapNodeParser.parse(roots, screen)
            roots.forEach { runCatching { it.recycle() } }
            if (snapshot == null) return

            val id = store.save(
                SnapMemory(
                    title = snapshot.screenTitle,
                    summary = snapshot.summary,
                    content = snapshot.content,
                    category = SnapNodeParser.guessCategory(sourcePackage),
                    sourcePackage = sourcePackage,
                    sourceLabel = appLabel(sourcePackage),
                    screenTitle = snapshot.screenTitle,
                    capturedAt = System.currentTimeMillis(),
                    elements = snapshot.elements,
                    trigger = trigger
                )
            )

            // 截图（手动 / 跟随截图都有图；主动识记默认只存文字，省电且更轻）
            val shouldShoot = when (trigger) {
                "manual" -> true
                "screenshot" -> false // 截图文件已由系统生成，下面直接导入
                else -> false
            }
            if (shouldShoot && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                takeScreenshot(id)
            } else if (imageUri != null) {
                val path = store.importImage(imageUri, id)
                if (path == null) {
                    // 缺少媒体读取权限等情况：识记仍然保存，只是没有截图
                    Log.i(TAG, "screenshot import skipped (permission?)")
                }
            }

            lastCaptureAt = System.currentTimeMillis()
            SnapPrefs.setLastCaptureAt(context, lastCaptureAt)
            store.trim()
            lastResult.value = "已识记：${snapshot.screenTitle.take(20)}"
        } catch (e: Exception) {
            Log.w(TAG, "capture failed: ${e.message}")
        } finally {
            captureInFlight = false
        }
    }

    /** 收集窗口根节点；安全窗口会返回 null。 */
    private fun collectRoots(): List<AccessibilityNodeInfo>? {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                windows?.forEach { window ->
                    runCatching { window.root }.getOrNull()?.let { roots.add(it) }
                }
            }
            if (roots.isEmpty()) {
                runCatching { rootInActiveWindow }.getOrNull()?.let { roots.add(it) }
            }
        }
        return roots.filter { it != null }.takeIf { it.isNotEmpty() }
    }

    /** 主动截图（API 30+，配置了 canTakeScreenshot 才能用）。 */
    private fun takeScreenshot(memoryId: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val now = System.currentTimeMillis()
        if (now - lastScreenshotAt < MIN_SCREENSHOT_GAP_MS) return
        lastScreenshotAt = now
        runCatching {
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                { mainHandler.post(it) },
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        runCatching {
                            val hw = result.hardwareBuffer
                            val cs = result.colorSpace
                            val bitmap = Bitmap.wrapHardwareBuffer(hw, cs)
                            if (bitmap != null) {
                                val soft = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
                                val path = store.saveBitmap(soft, memoryId)
                                bitmap.recycle()
                                if (soft != bitmap) soft.recycle()
                                hw.close()
                                if (path != null) {
                                    scope.launch(Dispatchers.IO) {
                                        store.all().firstOrNull { it.id == memoryId }?.let { m ->
                                            store.update(m.copy(imagePath = path))
                                        }
                                    }
                                }
                            }
                        }.onFailure { Log.w(TAG, "screenshot save failed: ${it.message}") }
                    }

                    override fun onFailure(errorCode: Int) {
                        Log.i(TAG, "takeScreenshot failed: $errorCode，识记以纯文本保存")
                    }
                }
            )
        }.onFailure { Log.w(TAG, "takeScreenshot exception: ${it.message}") }
    }

    private fun appLabel(pkg: String): String {
        if (pkg.isBlank()) return "未知应用"
        return runCatching {
            val pm = packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
    }

    /** UI 观察最近一次识记结果。 */
    object Bridge {
        val lastResult: StateFlow<String?> = Companion.lastResult
    }
}

/** UI 与服务之间的桥：查询开关状态、请求手动识记、读取最近结果。 */
object SnapBridge {
    val serviceEnabled: (Context) -> Boolean = SnapMemoryService::isEnabled
    val requestManual: () -> Unit = SnapMemoryService::requestManualCapture
    val lastResult: StateFlow<String?> = SnapMemoryService.Bridge.lastResult

    /** 打开系统无障碍设置页，引导用户开启服务。 */
    fun openAccessibilitySettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
