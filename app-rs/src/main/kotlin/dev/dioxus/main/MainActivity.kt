// 壳：界面在 Rust（pronto-ui）。onCreate 先注入真数据（方案 C），再 super 拉起 Dioxus。
package dev.dioxus.main

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Outline
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.webkit.WebView
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.material.snackbar.Snackbar
import java.io.File
import java.lang.ref.WeakReference

class MainActivity : WryActivity() {

    /** 系统相册多选（Android 13+ 走 Photo Picker，低版本自动回落 OPEN_DOCUMENT 多选）。 */
    private val imagePickerLauncher: ActivityResultLauncher<PickVisualMediaRequest> =
        registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { uris ->
            ImagePickerBridge.onPickedUris(this, uris)
        }

    // A Rust button click does not change Android window focus. Poll only while this
    // Activity is visible so picker requests launch promptly, not just on refocus.
    private val documentPollHandler = Handler(Looper.getMainLooper())
    private val remoteInjectInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    private val documentPollRunnable = object : Runnable {
        override fun run() {
            maybeLaunchImagePicker()
            maybeLaunchDocumentPicker()
            if (!isFinishing && !isDestroyed) {
                documentPollHandler.postDelayed(this, DOCUMENT_POLL_MS)
            }
        }
    }

    /** P5 接管：正式包（com.diary.app）自己就是数据主人；debug 的 .rs 包仍走原有注入链路。 */
    private val isOwnerMode: Boolean
        get() = !BuildConfig.APPLICATION_ID.endsWith(".rs")

    /**
     * 系统返回键：交给 Rust 的路由栈（`pronto_ui::nav`）。true = 还有上一级，
     * 弹栈并异步切过去；false = 已在根页面，交给系统退出 App。
     *
     * 界面里的返回按钮走 Rust 内部 `route.set`，两边共用同一个栈，不会错位。
     */
    private external fun handleBack(): Boolean

    /** Rust 路由栈是否还有上一级（只读、不弹栈）。预测性返回只在有上一级时接管。 */
    private external fun canBack(): Boolean

    // ---------- 预测性返回（Android 14+ 跟手；13 起走系统统一返回调用链） ----------
    //
    // 和 Kotlin 参考实现（`ui/motion/PredictiveBackMotion.kt` + `MainActivity` 的
    // `predictiveBackActive`）同一策略：只有在「Rust 路由栈确实还有上一级」时才启用
    // 回调，根页面保持禁用、把返回交还系统默认，这样看到的是系统自带的退出动画，
    // 不会出现「滑了有跟手缩放，松手却直接退到桌面」的割裂。

    /** 手势跟手变换的作用对象（整个 WebView）。 */
    private var webViewForBack: WebView? = null

    /** WebView 下面垫的黑色背景：手势期间按进度压暗，露出「被推远」的页面层次。 */
    private var backDim: View? = null

    private var predictiveProgress = 0f
    private var predictiveAnimator: ValueAnimator? = null
    private var predictiveInGesture = false
    private val backOutline = PredictiveRoundOutline()

    private val predictiveBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackStarted(backEvent: BackEventCompat) {
            cancelPredictiveAnimation()
            predictiveInGesture = true
            applyPredictiveProgress(0f)
        }

        override fun handleOnBackProgressed(backEvent: BackEventCompat) {
            predictiveInGesture = true
            applyPredictiveProgress(backEvent.progress.coerceIn(0f, 1f))
        }

        override fun handleOnBackCancelled() {
            predictiveInGesture = false
            animatePredictiveToZero()
        }

        override fun handleOnBackPressed() {
            predictiveInGesture = false
            cancelPredictiveAnimation()
            applyPredictiveProgress(1f)
            val handled = handleBack()
            resetPredictiveTransform()
            if (!handled) {
                // 调用瞬间已经回到根页面（例如刚被界面返回按钮退掉）：交系统退出。
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        }
    }

    /** 圆形轮廓：每帧只改半径，避免手势期间反复分配 Provider / Outline。 */
    private class PredictiveRoundOutline : ViewOutlineProvider() {
        var radius = 0f

        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
    }

    override fun onWebViewCreate(webView: WebView) {
        super.onWebViewCreate(webView)
        webViewForBack = webView
        ensurePredictiveBackdrop()
    }

    /** 在 WebView 下面垫一层透明黑色（手势期间压暗，露出完整页面）。 */
    private fun ensurePredictiveBackdrop() {
        if (backDim != null) return
        val webView = webViewForBack ?: return
        val parent = webView.parent as? ViewGroup ?: return
        val dim = View(this).apply {
            setBackgroundColor(Color.BLACK)
            alpha = 0f
            isClickable = false
            isFocusable = false
        }
        runCatching {
            parent.addView(
                dim,
                0,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            backDim = dim
        }
    }

    /** 按手势进度 p∈[0,1] 把 WebView 缩小 / 右移 / 收圆角，并压暗背景。 */
    private fun applyPredictiveProgress(p: Float) {
        val webView = webViewForBack ?: return
        if (webView.width <= 0 || webView.height <= 0) return
        val progress = p.coerceIn(0f, 1f)
        if (progress <= 0f) {
            resetPredictiveTransform()
            return
        }
        ensurePredictiveBackdrop()
        predictiveProgress = progress
        webView.pivotX = webView.width / 2f
        webView.pivotY = webView.height / 2f
        webView.scaleX = 1f - (1f - PREDICTIVE_SCALE_TO) * progress
        webView.scaleY = webView.scaleX
        webView.translationX = PREDICTIVE_TRANSLATE_X * webView.width * progress
        backOutline.radius = PREDICTIVE_CORNER_DP * resources.displayMetrics.density * progress
        webView.outlineProvider = backOutline
        webView.clipToOutline = true
        backDim?.alpha = PREDICTIVE_DIM_TO * progress
    }

    /** 复位到「原尺寸、无圆角、背景不压暗」。 */
    private fun resetPredictiveTransform() {
        val webView = webViewForBack ?: return
        webView.scaleX = 1f
        webView.scaleY = 1f
        webView.translationX = 0f
        webView.clipToOutline = false
        webView.outlineProvider = null
        backDim?.alpha = 0f
        predictiveProgress = 0f
    }

    /** 松手取消：按当前进度快速回位（近指数缓出，收尾不拖泥带水）。 */
    private fun animatePredictiveToZero() {
        val from = predictiveProgress
        if (from <= 0.001f) {
            resetPredictiveTransform()
            return
        }
        cancelPredictiveAnimation()
        predictiveAnimator = ValueAnimator.ofFloat(from, 0f).apply {
            duration = 220L
            interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener { animation ->
                applyPredictiveProgress(animation.animatedValue as Float)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (predictiveAnimator === animation) {
                        predictiveAnimator = null
                        resetPredictiveTransform()
                    }
                }
            })
            start()
        }
    }

    private fun cancelPredictiveAnimation() {
        predictiveAnimator?.let { animator ->
            predictiveAnimator = null
            animator.cancel()
        }
    }

    /**
     * 用 `canBack()` 同步回调启用状态（JNI 只读路由栈，很轻，120ms 一次）。
     *
     * 手势进行中绝不改 `isEnabled`：那样会把当前手势判成取消并打断跟手。
     */
    private fun syncPredictiveBackCallback() {
        if (predictiveInGesture) return
        val next = runCatching { canBack() }.getOrDefault(false)
        if (predictiveBackCallback.isEnabled != next) predictiveBackCallback.isEnabled = next
    }

    private val backPollRunnable = object : Runnable {
        override fun run() {
            syncPredictiveBackCallback()
            if (!isFinishing && !isDestroyed) {
                documentPollHandler.postDelayed(this, BACK_POLL_MS)
            }
        }
    }

    /**
     * 接管模式的启动钩子：直接读 Room 库、导入聊天、把写仓库换成直写实现。
     *
     * 必须在 `super.onCreate`（WebView 首帧）之前完成。只有覆盖安装在已有
     * Kotlin 版之上时才存在 `shiguang.db`；全新安装没有库，返回 false，
     * 此时 Rust 侧退回样例数据（写操作会报错），与回滚方案的边界一致。
     */
    private fun ensureOwnerData(): Boolean {
        val database = getDatabasePath("shiguang.db")
        if (!database.exists()) {
            Log.w("MainActivity", "owner db missing: ${'$'}{database.absolutePath}")
            return false
        }
        return runCatching { setOwnerData(database.absolutePath) }.getOrElse { error ->
            Log.e("MainActivity", "owner bootstrap failed: ${'$'}error")
            false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // P1 边界：Rust 的私有目录一律从这里注入，Rust 侧不再拼包名路径。
        // 正式包名从 com.diary.app.rs 切回 com.diary.app 时 Rust 不用改。
        ensureNative()
        // P5：接管包在首帧前灌库并切换写仓库（先于 super.onCreate，仓库单例还没被初始化）。
        if (isOwnerMode) ensureOwnerData()
        BackupScheduler.ensureScheduled(this)
        AppLockRs.privacyBiometricSuccessCallback = { notifyPrivacyBiometricUnlocked() }
        reminderContext = applicationContext
        reminderActivity = WeakReference(this)
        // P0-2：到期就后台跑一次 WebDAV 自动备份（没配置/没开开关时是一次空检查）。
        NativePaths.runAutoBackupInBackground()
        if (!isOwnerMode) maybeRunDbWriteProbe()
        // Provider 查询带最多 3.2s 重试 sleep，绝不能堵在主线程：
        // 先 super 起 WebView（磁盘 remote_payload.json 已能提供上次快照），再后台增量刷新。
        handleDeepLink(intent)
        super.onCreate(savedInstanceState)
        // 预测性返回：挂到 Activity 的返回分发器上；启停由 canBack() 轮询同步
        // （根页面禁用 → 系统默认退出动画接管）。
        onBackPressedDispatcher.addCallback(this, predictiveBackCallback)
        if (!isOwnerMode) startRemoteInjectAsync()
        requestReminderSync()
        handleDeepLink(intent)
        NativePaths.processRustMcpCommand(this)
        if (NativePaths.isMcpServiceEnabled(this)) {
            runCatching { NativePaths.ensureMcpRunning() }
            McpServerService.ensureRunning(this)
        }
        AppLockRs.showIfLocked(this)
        maybeLaunchImagePicker()
        maybeLaunchDocumentPicker()
    }

    /**
     * 后台拉取主包数据并刷新 Rust 侧（先推待消费写命令 → 增量/全量 → `inject_status.txt` → 缩略图 → LLM 配置 → 通知 Rust 重绘）。
     */
    private fun startRemoteInjectAsync() {
        if (!remoteInjectInFlight.compareAndSet(false, true)) return
        Thread {
            try {
                runCatching {
                    contentResolver.call(
                        Uri.parse("content://com.diary.app.memories"),
                        "pullCommands",
                        null,
                        null,
                    )
                }
                val status = injectRemoteMemories()
                try {
                    File(filesDir, "inject_status.txt").writeText(status)
                } catch (_: Exception) {
                }
                Log.i("MainActivity", status)
                injectThumbs()
                injectLlmConfig()
                runCatching { notifyRemoteInjectFinished() }
            } catch (e: Throwable) {
                Log.w("MainActivity", "async remote inject failed: $e")
                try {
                    File(filesDir, "inject_status.txt")
                        .writeText("err=${e.javaClass.simpleName}: ${e.message}")
                } catch (_: Exception) {
                }
                runCatching { notifyRemoteInjectFinished() }
            } finally {
                remoteInjectInFlight.set(false)
            }
        }.apply {
            isDaemon = true
            name = "remote-inject"
        }.start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent)
    }

    override fun onDestroy() {
        documentPollHandler.removeCallbacks(documentPollRunnable)
        documentPollHandler.removeCallbacks(backPollRunnable)
        cancelPredictiveAnimation()
        if (reminderActivity?.get() === this) reminderActivity = null
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        documentPollHandler.removeCallbacks(documentPollRunnable)
        documentPollHandler.post(documentPollRunnable)
        documentPollHandler.removeCallbacks(backPollRunnable)
        documentPollHandler.post(backPollRunnable)
        if (!isOwnerMode) startRemoteInjectAsync()
        if (AppLockRs.onActivityStarted(this)) {
            AppLockRs.showIfLocked(this)
        }
    }

    override fun onStop() {
        documentPollHandler.removeCallbacks(documentPollRunnable)
        documentPollHandler.removeCallbacks(backPollRunnable)
        AppLockRs.onActivityStopped(this)
        runCatching { lockPrivacy() }
        NativePaths.pokeMainAppCommandConsumer()
        super.onStop()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        ImagePickerBridge.onActivityResult(this, requestCode, resultCode, data)
        DocumentPickerBridge.onActivityResult(this, requestCode, resultCode, data)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            requestReminderSync()
            importAppLockFromRust()
            NativePaths.processRustMcpCommand(this)
            if (NativePaths.isMcpServiceEnabled(this)) {
                runCatching { NativePaths.ensureMcpRunning() }
                McpServerService.ensureRunning(this)
            }
            maybeLaunchImagePicker()
            maybeLaunchDocumentPicker()
            // 回到前台也算一次「启动」：长驻进程不重启也能等到下一次自动备份。
            NativePaths.runAutoBackupInBackground()
        }
    }

    /** 载入 .so 并注入私有目录；失败只记录，不阻断冷启动。 */
    private fun ensureNative() {
        // 与 Provider 共用同一注入点：谁先起来谁注入，后到的不覆盖。
        NativePaths.ensure(this)
    }

    /**
     * P2 写权实验（**只在副本库上写**）。
     *
     * 触发：`adb shell am start -n com.diary.app.rs/dev.dioxus.main.MainActivity \
     *        --es probeDbPath /data/local/tmp/shiguang.db`
     * 报告写到 files/db_write_probe.json，由 tools/room-write-probe/device-probe.sh 取回。
     * 没有这个 extra 时整个流程不执行，不影响正常启动。
     */
    private fun maybeRunDbWriteProbe() {
        val source = intent?.getStringExtra("probeDbPath") ?: return
        val reportFile = File(filesDir, "db_write_probe.json")
        val report = try {
            val copy = File(cacheDir, "db_write_probe/snapshot.db")
            runDbWriteProbe(source, copy.absolutePath)
        } catch (e: Throwable) {
            """{"ok":false,"stage":"kotlin","error":"${e.javaClass.simpleName}: ${e.message}"}"""
        }
        val text = report
            ?: """{"ok":false,"stage":"native","error":"native probe returned null","source":"$source"}"""
        try {
            reportFile.writeText(text)
        } catch (e: Exception) {
            Log.w("MainActivity", "write probe report failed: $e")
        }
        val ok = text.contains("\"ok\":true")
        Log.i("MainActivity", "db write probe ok=$ok bytes=${text.length} source=$source")
    }

    private fun maybeLaunchImagePicker() {
        val req = ImagePickerBridge.takeRequest(this) ?: return
        Log.i("MainActivity", "image pick request=$req")
        ImagePickerBridge.begin(req)
        imagePickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    private fun maybeLaunchDocumentPicker() {
        runCatching { DocumentPickerBridge.launchPendingRequest(this) }
            .onFailure { Log.w("MainActivity", "document bridge failed: $it") }
    }

    /** 主包 LLM 配置 → files/llm_config.json（Rust load_config 读取）。 */
    private fun injectLlmConfig() {
        try {
            val uri = Uri.parse("content://com.diary.app.memories/llm")
            contentResolver.query(uri, null, "llm", null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex("payload")
                    if (idx >= 0) {
                        val json = c.getString(idx)
                        if (!json.isNullOrEmpty()) {
                            File(filesDir, "llm_config.json").writeText(json)
                            Log.i("MainActivity", "llm config imported ${json.length}b")
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("MainActivity", "injectLlmConfig: $e")
        }
    }

    /**
     * 卡片缩略图桥：把 remote_payload.json 里出现过的图片路径送去主包，拿回 base64 缩略图存 `files/thumbs.json`。
     *
     * Rust 侧 `pronto_core::image::data_url_cached` 会优先读这份映射，读不到再回落磁盘（跨包私有目录必然读不到）。
     * 上限 [MAX_THUMBS] 张、单张最长边 256px，避免一次传输过大。
     */
    private fun injectThumbs() {
        try {
            val payload = File(filesDir, "remote_payload.json")
            if (!payload.isFile) return
            val memories = org.json.JSONObject(payload.readText()).optJSONArray("memories") ?: return
            val paths = LinkedHashSet<String>()
            for (i in 0 until memories.length()) {
                val m = memories.optJSONObject(i) ?: continue
                val thumb = m.optString("thumbnailPath", "")
                if (thumb.isNotBlank()) paths.add(thumb)
                val imgs = m.optJSONArray("images") ?: continue
                for (j in 0 until minOf(imgs.length(), 3)) {
                    val p = imgs.optString(j, "")
                    if (p.isNotBlank()) paths.add(p)
                }
                if (paths.size >= MAX_THUMBS) break
            }
            if (paths.isEmpty()) return
            val list = paths.toList()
            val uri = Uri.parse("content://com.diary.app.memories/thumbs")
            val merged = org.json.JSONObject()
            var offset = 0
            while (offset < list.size) {
                val chunk = org.json.JSONArray()
                var n = 0
                while (offset < list.size && n < THUMB_BATCH) {
                    chunk.put(list[offset])
                    offset++
                    n++
                }
                queryWithRetry(uri, "thumbs", arrayOf(chunk.toString(), "256"))?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex("payload")
                        if (idx >= 0) {
                            val json = c.getString(idx)
                            if (!json.isNullOrEmpty()) {
                                val thumbs = org.json.JSONObject(json).optJSONObject("thumbs")
                                thumbs?.keys()?.forEach { key ->
                                    val value = thumbs.optString(key)
                                    if (value.isNotEmpty()) merged.put(key, value)
                                }
                            }
                        }
                    }
                }
            }
            if (merged.length() == 0) return
            val out = org.json.JSONObject().put("thumbs", merged).toString()
            File(filesDir, "thumbs.json").writeText(out)
            Log.i("MainActivity", "thumbs imported n=${merged.length()} bytes=${out.length}")
        } catch (e: Throwable) {
            Log.w("MainActivity", "injectThumbs: $e")
        }
    }

    companion object {
        private const val REQUEST_POST_NOTIFICATIONS = 7_301

        @Volatile
        private var reminderContext: Context? = null

        @Volatile
        private var reminderActivity: WeakReference<Activity>? = null

        @Volatile
        private var notificationPermissionRequested = false

        @Volatile
        private var exactAlarmWarningShown = false

        /** Rust 反向 JNI 的落点：立即重排，并在有提醒时处理通知/精确闹钟权限。 */
        @JvmStatic
        fun onReminderSyncRequested() {
            val context = reminderContext ?: return
            val hasReminders = ReminderSync.load(context).any { it.at > 0L }
            ReminderSync.sync(context)
            val activity = liveReminderActivity() ?: return
            if (!hasReminders) return
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                requestNotificationPermissionIfNeeded(activity)
                warnIfExactAlarmsDisabled(activity)
            }
        }

        /** Android 13+ 每次进程内最多主动请求一次，避免窗口聚焦时反复弹权限框。 */
        private fun requestNotificationPermissionIfNeeded(activity: Activity) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || notificationPermissionRequested) return
            val granted = ContextCompat.checkSelfPermission(
                activity,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) return
            notificationPermissionRequested = true
            ActivityCompat.requestPermissions(
                activity,
                arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_POST_NOTIFICATIONS,
            )
        }

        private fun warnIfExactAlarmsDisabled(activity: Activity) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || exactAlarmWarningShown) return
            val exact = runCatching {
                (activity.getSystemService(Context.ALARM_SERVICE) as? AlarmManager)
                    ?.canScheduleExactAlarms() == true
            }.getOrDefault(false)
            if (exact) return
            val root = activity.findViewById<View>(android.R.id.content) ?: return
            exactAlarmWarningShown = true
            Snackbar.make(root, "精确闹钟未开启，提醒可能延迟", Snackbar.LENGTH_LONG)
                .setAction("去设置") { openExactAlarmSettings(activity) }
                .show()
        }

        /** 精确闹钟设置页；系统不提供专用页时回退到应用详情设置。 */
        @JvmStatic
        fun openExactAlarmSettings(activity: Activity) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val exact = Intent(
                    Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:${activity.packageName}"),
                )
                if (runCatching { activity.startActivity(exact) }.isSuccess) return
            }
            runCatching {
                activity.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${activity.packageName}"),
                    ),
                )
            }.onFailure { Log.w("MainActivity", "open exact-alarm settings failed", it) }
        }

        private fun liveReminderActivity(): Activity? =
            reminderActivity?.get()?.takeUnless { it.isFinishing || it.isDestroyed }

        /** 保存/清除后由 Rust 主动调用；内部刷新 reminders.json 并立即同步 AlarmManager。 */
        @JvmStatic
        external fun requestReminderSync(): Boolean

        /** 隐私生物识别成功：只更新 Rust 会话态并跳回隐私空间。 */
        @JvmStatic
        external fun notifyPrivacyBiometricUnlocked()

        /** 循环推进或通知完成；next=0 表示完成并清除。 */
        @JvmStatic
        external fun advanceReminder(id: Long, next: Long): Boolean

        /** pronto_core::reminder::next_occurrence 的 JNI 包装。 */
        @JvmStatic
        external fun nextReminderOccurrence(at: Long, repeat: Int, now: Long): Long

        /** 前台时检查 Rust 文档请求的间隔。 */
        private const val DOCUMENT_POLL_MS = 400L

        /** 前台时同步「路由栈是否还有上一级」的间隔（只读 JNI，很轻）。 */
        private const val BACK_POLL_MS = 120L

        // 预测性返回跟手参数：与 Kotlin 参考实现（MotionSpec / PredictiveBackMotion）对拍。
        /** 划到底时页面缩到 93%。 */
        private const val PREDICTIVE_SCALE_TO = 0.93f
        /** 右移量为屏宽的 12%。 */
        private const val PREDICTIVE_TRANSLATE_X = 0.12f
        /** 背景最暗 20%。 */
        private const val PREDICTIVE_DIM_TO = 0.20f
        /** 划到底时页面圆角 26dp。 */
        private const val PREDICTIVE_CORNER_DP = 26f

        /** 最多为多少张图取缩略图（够首页与前几屏用，避免冷启动解码过多）。 */
        const val MAX_THUMBS = 48
        /** 单次 query 的路径条数。 */
        const val THUMB_BATCH = 8
        /** Provider 冷启动重试：最多约 3.2s（主包进程冷启动 + 迁移期间 query 会返回 null）。 */
        const val PROVIDER_TRIES = 8
        const val PROVIDER_RETRY_MS = 400L
    }

    private fun importAppLockFromRust() {
        try {
            AppLockRs.processRustCommands(this)
            AppIconSwitcherRs.processRustCommand(this)
        } catch (e: Exception) {
            Log.w("MainActivity", "processRustCommands: $e")
        }
    }

    private fun handleDeepLink(intent: Intent?) {
        if (intent == null) return
        val memoryId = intent.getLongExtra("memory_id", 0L).takeIf { it > 0 }
        val url = when {
            intent.data?.scheme == "shiguang" -> intent.data.toString()
            memoryId != null -> "shiguang://memory/$memoryId"
            intent.action == "dev.dioxus.main.action.NEW_MEMORY" -> "shiguang://new"
            intent.action == "dev.dioxus.main.action.TIMELINE" -> "shiguang://timeline"
            else -> return
        }
        Log.i("MainActivity", "deep link: $url")
        try {
            File(filesDir, "deeplink.txt").writeText(url)
        } catch (_: Exception) {}
        try {
            System.loadLibrary("pronto_ui")
            val ok = loadDeepLink(url)
            Log.i("MainActivity", "loadDeepLink ok=$ok")
        } catch (e: Throwable) {
            Log.w("MainActivity", "loadDeepLink failed: $e")
        }
    }

    private fun injectRemoteMemories(): String {
        return try {
            // P2-2：有水位就只拉增量，省掉每次冷启动的全量导出
            val deltaStatus = injectRemoteDelta()
            if (deltaStatus != null) return deltaStatus
            injectRemoteFull()
        } catch (e: Throwable) {
            "err=${e.javaClass.simpleName}: ${e.message}"
        }
    }

    /**
     * 增量注入。返回 null 表示需要回退全量（没有水位，或 Rust 判定增量不可信）。
     */
    private fun injectRemoteDelta(): String? {
        val since = try {
            syncMarkerSince()
        } catch (e: Throwable) {
            Log.w("MainActivity", "syncMarkerSince failed: ${e.message}")
            return null
        }
        if (since <= 0) return null
        val json = try {
            val uri = Uri.parse("content://com.diary.app.memories/export")
                .buildUpon()
                .appendQueryParameter("since", since.toString())
                .build()
            queryWithRetry(uri)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val idx = cursor.getColumnIndex("payload")
                if (idx < 0) null else cursor.getString(idx)
            }
        } catch (e: Throwable) {
            Log.w("MainActivity", "delta query failed: ${e.message}")
            null
        }
        if (json.isNullOrEmpty()) return null

        val merged = try {
            loadRemoteDelta(json)
        } catch (e: Throwable) {
            Log.w("MainActivity", "loadRemoteDelta failed: ${e.message}")
            -1
        }
        if (merged < 0) {
            // -2 = 增量条数对不上，本地副本没被破坏；这里回退全量即可
            Log.w("MainActivity", "delta rejected code=$merged since=$since, falling back to full")
            return null
        }
        val providerCount = queryProviderCount()
        val match = providerCount < 0 || providerCount == merged
        if (!match) Log.w("MainActivity", "delta count mismatch provider=$providerCount merged=$merged")
        return "delta merged=$merged since=$since providerCount=$providerCount match=$match bytes=${json.length}"
    }

    /**
     * 查询主包 Provider，带重试：冷启动时主包进程可能还没起来，
     * `contentResolver.query` 会返回 null（Android 侧此时还不算异常）。
     */
    private fun queryWithRetry(uri: Uri, selection: String? = null, args: Array<String>? = null): android.database.Cursor? {
        // 诊断：Provider 是否可见（Android 11+ 包可见性会过滤掉未在 <queries> 里声明的 Provider）。
        val resolved = try {
            packageManager.resolveContentProvider(uri.authority ?: "", 0)
        } catch (e: Throwable) {
            null
        }
        Log.i("MainActivity", "provider ${uri.authority}: resolved=${resolved != null}")
        repeat(PROVIDER_TRIES) { attempt ->
            val cursor = try {
                contentResolver.query(uri, null, selection, args, null)
            } catch (e: Throwable) {
                Log.w("MainActivity", "query ${uri.path} attempt=$attempt failed: ${e.javaClass.simpleName}: ${e.message}")
                null
            }
            if (cursor == null) Log.i("MainActivity", "query ${uri.path} attempt=$attempt -> null")
            if (cursor != null) {
                if (attempt > 0) Log.i("MainActivity", "provider ready after ${attempt + 1} tries")
                return cursor
            }
            if (attempt < PROVIDER_TRIES - 1) {
                try {
                    Thread.sleep(PROVIDER_RETRY_MS)
                } catch (_: InterruptedException) {
                }
            }
        }
        return null
    }

    private fun injectRemoteFull(): String {
        return try {
            val uri = Uri.parse("content://com.diary.app.memories/export")
            val c = queryWithRetry(uri)
            if (c == null) {
                return "query=null"
            }
            c.use { cursor ->
                if (!cursor.moveToFirst()) return "cursor=empty cols=${cursor.columnCount}"
                val idx = cursor.getColumnIndex("payload")
                if (idx < 0) return "no payload col cols=${cursor.columnNames.joinToString()}"
                val json = cursor.getString(idx)
                if (json.isNullOrEmpty()) return "payload=empty"
                System.loadLibrary("pronto_ui")
                // 全量只在没有水位时走；Rust 侧负责落盘 remote_payload.json 与写水位
                val ok = loadRemoteJson(json)
                val rc = remoteCount()
                // P2-5 一致性自检：正式版报的行数 vs Rust 真正解析进来的行数。
                // 不一致说明导出被截断/解析丢字段，留痕给 device-probe 判定，不阻断启动。
                val providerCount = queryProviderCount()
                val match = providerCount < 0 || providerCount == rc
                if (!match) Log.w("MainActivity", "count mismatch provider=$providerCount rust=$rc")
                "ok=$ok remoteCount=$rc providerCount=$providerCount match=$match bytes=${json.length}"
            }
        } catch (e: Throwable) {
            "err=${e.javaClass.simpleName}: ${e.message}"
        }
    }

    /** 正式版的 `/count` 端点：`{"memories":N,"groups":M}`；失败返回 -1。 */
    private fun queryProviderCount(): Int {
        return try {
            val uri = Uri.parse("content://com.diary.app.memories/count")
            queryWithRetry(uri, "count")?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex("payload")
                    if (idx >= 0) {
                        val json = c.getString(idx) ?: return -1
                        return org.json.JSONObject(json).optInt("memories", -1)
                    }
                }
                -1
            } ?: -1
        } catch (e: Exception) {
            Log.w("MainActivity", "queryProviderCount: $e")
            -1
        }
    }

    /** P5 owner 模式：读 Room 库并切换写仓库（实现见 pronto-ui 的 setOwnerData JNI）。 */
    private external fun setOwnerData(dbPath: String): Boolean
    private external fun loadRemoteJson(json: String): Boolean
    private external fun remoteCount(): Int
    private external fun loadDeepLink(url: String): Boolean

    /** 切后台时按 Rust 偏好锁定隐私会话。 */
    private external fun lockPrivacy()

    /** 后台注入（记忆 + 状态文件 + 缩略图 + LLM）全部完成后通知 Rust 刷新缩略图与世代。 */
    private external fun notifyRemoteInjectFinished()

    /** P2-2：上次增量同步水位（毫秒）；-1 = 没有可信水位，要走全量。 */
    private external fun syncMarkerSince(): Long

    /** P2-2：合并增量 JSON；返回合并后条数，负数 = 失败（-2 需回退全量）。 */
    private external fun loadRemoteDelta(json: String): Int

    /** P2：Room 兼容写入探针（副本库），返回 JSON 报告；失败返回 null。 */
    private external fun runDbWriteProbe(dbPath: String, copyPath: String): String?
}
