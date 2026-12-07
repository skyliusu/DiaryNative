package dev.dioxus.main

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.text.InputType
import android.util.Base64
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.Executors
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * app-rs 应用锁。PIN 只以带随机盐的 PBKDF2 摘要保存，生物识别失败时保留 PIN 兜底。
 *
 * Rust 设置页沿用 files/ 下的命令文件协议；MainActivity 聚焦时调用
 * [processRustCommands] 消费。后台超时应在 Activity.onStart 中调用
 * [onActivityStarted]，并在 onStop 中调用 [onActivityStopped]，这样超时遮罩会在
 * 首帧绘制前加上，而不是等内容显示后再补锁。
 */
object AppLockRs {
    private const val TAG = "AppLockRs"
    private const val PREF = "app_lock"
    private const val KEY_ON = "on"
    private const val KEY_BIOMETRIC = "biometric_enabled"

    // 旧的 KEY_PIN("pin") 只用于迁移；迁移成功后立即删除。
    private const val KEY_PIN_LEGACY = "pin"
    private const val KEY_HASH = "pin_hash"
    private const val KEY_SALT = "pin_salt"
    private const val KEY_ITERATIONS = "pin_iterations"
    private const val KEY_ALGORITHM = "pin_algorithm"

    private const val KEY_LAST_ACTIVE = "last_active"
    private const val KEY_TIMEOUT_SECONDS = "lock_timeout_seconds"
    private const val DEFAULT_TIMEOUT_SECONDS = 300

    private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA1"
    private const val PBKDF2_ITERATIONS = 120_000
    private const val HASH_BITS = 256
    private const val SALT_BYTES = 16

    private const val OVERLAY_TAG = "app_lock_overlay"
    private const val INPUT_TAG = "app_lock_input"
    private const val ERROR_TAG = "app_lock_error"

    /** Rust 写入的旧 PIN 文件；导入成功后由 Kotlin 删除。 */
    const val FILE_PIN = "app_lock_pin"
    const val FILE_DISABLE = "app_lock_disable"
    const val FILE_BIOMETRIC_ENABLE = "app_lock_biometric_enable"
    const val FILE_BIOMETRIC_DISABLE = "app_lock_biometric_disable"
    const val FILE_BIOMETRIC_PROMPT = "app_lock_prompt_biometric"
    const val FILE_PRIVACY_BIOMETRIC_PROMPT = "privacy_biometric_prompt"

    /** Rust 隐私空间验证成功后回调（由 MainActivity 注入，避免 Kotlin 依赖 Rust 模块）。 */
    @Volatile
    var privacyBiometricSuccessCallback: (() -> Unit)? = null

    private val credentialLock = Any()
    private val secureRandom = SecureRandom()
    private val pinExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "AppLockRs-PIN").apply { isDaemon = true }
    }

    @Volatile
    private var biometricInFlight = false

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean {
        migrateLegacyPin(context)
        val p = prefs(context)
        return p.getBoolean(KEY_ON, false) && readStoredCredential(p) != null
    }

    /**
     * 保存新 PIN。空字符串等价于清除 PIN；非空 PIN 保持原有调用约定，由设置页校验位数。
     * 使用 commit 确保导入文件删除前，摘要已经持久化。
     */
    fun setPin(context: Context, pin: String) {
        storePin(context, pin)
    }

    private fun storePin(context: Context, pin: String): Boolean {
        synchronized(credentialLock) {
            val p = prefs(context)
            val editor = p.edit()
            if (pin.isEmpty()) {
                editor
                    .remove(KEY_HASH)
                    .remove(KEY_SALT)
                    .remove(KEY_ITERATIONS)
                    .remove(KEY_ALGORITHM)
                    .putBoolean(KEY_ON, false)
                    .putBoolean(KEY_BIOMETRIC, false)
            } else {
                val salt = ByteArray(SALT_BYTES).also(secureRandom::nextBytes)
                val hash = derivePbkdf2(pin, salt)
                editor
                    .putString(KEY_HASH, encode(hash))
                    .putString(KEY_SALT, encode(salt))
                    .putInt(KEY_ITERATIONS, PBKDF2_ITERATIONS)
                    .putString(KEY_ALGORITHM, PBKDF2_ALGORITHM)
            }
            // 同一事务写入摘要并移除旧明文，避免升级后 pin 键继续留在磁盘上。
            return editor.remove(KEY_PIN_LEGACY).commit()
        }
    }

    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_ON, on).apply()
    }

    fun verify(context: Context, input: String): Boolean {
        if (input.isEmpty()) return false
        migrateLegacyPin(context)
        val credential = readStoredCredential(prefs(context)) ?: return false
        val actual = try {
            derivePbkdf2(input, credential.first)
        } catch (_: Exception) {
            return false
        }
        return constantTimeEquals(actual, credential.second)
    }

    fun isBiometricEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BIOMETRIC, false)

    /** 开启生物识别前必须已有可用 PIN；硬件是否可用由 [canUseBiometric] 单独判断。 */
    fun setBiometricEnabled(context: Context, enabled: Boolean): Boolean {
        if (enabled && !isEnabled(context)) return false
        prefs(context).edit().putBoolean(KEY_BIOMETRIC, enabled).apply()
        return true
    }

    fun canUseBiometric(context: Context): Boolean =
        isEnabled(context) && isBiometricEnabled(context) && BiometricHelper.isAvailable(context)

    fun lockTimeoutSeconds(context: Context): Int =
        prefs(context).getInt(KEY_TIMEOUT_SECONDS, DEFAULT_TIMEOUT_SECONDS)
            .coerceIn(0, MAX_TIMEOUT_SECONDS)

    fun setLockTimeoutSeconds(context: Context, seconds: Int) {
        prefs(context).edit()
            .putInt(KEY_TIMEOUT_SECONDS, seconds.coerceIn(0, MAX_TIMEOUT_SECONDS))
            .apply()
    }

    /** 时钟回拨也按超时处理，避免回拨系统时间绕过应用锁。 */
    fun isTimedOut(context: Context): Boolean {
        if (!isEnabled(context)) return false
        val lastActive = prefs(context).getLong(KEY_LAST_ACTIVE, 0L)
        if (lastActive <= 0L) return true
        val elapsed = System.currentTimeMillis() - lastActive
        return elapsed < 0L || elapsed >= lockTimeoutSeconds(context) * 1000L
    }

    /** 解锁成功或用户恢复交互时刷新；[onActivityStopped] 记录的是真正的后台起点。 */
    fun refreshActivity(context: Context) {
        prefs(context).edit().putLong(KEY_LAST_ACTIVE, System.currentTimeMillis()).apply()
    }

    /**
     * 在 Activity.onStart 中调用。未超时只刷新时间；超时则在窗口首帧前安装锁屏。
     * 返回 true 表示当前显示应用锁（或原本已经显示）。
     */
    fun onActivityStarted(activity: Activity): Boolean {
        if (!isEnabled(activity)) return false
        if (!isTimedOut(activity)) refreshActivity(activity)
        return showIfLocked(activity)
    }

    /** 在 Activity.onStop 中、super.onStop() 之前调用，记录后台超时起点。 */
    fun onActivityStopped(context: Context) {
        if (isEnabled(context)) refreshActivity(context)
    }

    /**
     * 导入旧 Rust 文件协议。只有成功哈希化并开启后才删除明文文件；无效内容也消费掉，
     * 避免无主明文继续留在私有目录。读取失败时保留文件等待下次重试。
     */
    fun importLegacyPinFile(context: Context): Boolean {
        val file = File(context.filesDir, FILE_PIN)
        if (!file.exists()) return false
        val pin = try {
            file.readText().trim()
        } catch (e: Exception) {
            Log.w(TAG, "read $FILE_PIN failed: $e")
            return false
        }
        if (!isValidImportedPin(pin)) {
            file.delete()
            return false
        }
        return try {
            if (!storePin(context, pin)) return false
            setEnabled(context, true)
            if (!isEnabled(context)) return false
            if (!file.delete() && file.exists()) {
                Log.w(TAG, "could not delete imported $FILE_PIN")
            }
            true
        } catch (e: Exception) {
            // 哈希或持久化失败时不能删除唯一明文，下次聚焦再试。
            Log.w(TAG, "import $FILE_PIN failed: $e")
            false
        }
    }

    fun hasPendingRustCommands(context: Context): Boolean = commandFiles(context).any(File::exists)

    /**
     * Rust 设置页 → Kotlin 的文件协议入口，应由 MainActivity 在 onWindowFocusChanged(true)
     * 中调用。支持旧 PIN/关闭命令，以及生物识别开关和立即验证命令。
     *
     * 立即验证成功会解除当前锁；取消或失败会强制显示 PIN 兜底锁屏。
     */
    fun processRustCommands(activity: Activity): Boolean {
        var handled = false
        if (importLegacyPinFile(activity)) handled = true

        val disable = File(activity.filesDir, FILE_DISABLE)
        if (disable.exists()) {
            setEnabled(activity, false)
            removeOverlay(activity)
            deleteCommand(disable)
            handled = true
        }

        val enableBiometric = File(activity.filesDir, FILE_BIOMETRIC_ENABLE)
        if (enableBiometric.exists()) {
            if (setBiometricEnabled(activity, true)) {
                deleteCommand(enableBiometric)
                handled = true
            }
        }

        val disableBiometric = File(activity.filesDir, FILE_BIOMETRIC_DISABLE)
        if (disableBiometric.exists()) {
            setBiometricEnabled(activity, false)
            deleteCommand(disableBiometric)
            handled = true
        }

        val prompt = File(activity.filesDir, FILE_BIOMETRIC_PROMPT)
        if (prompt.exists()) {
            deleteCommand(prompt)
            handled = true
            requestBiometricPrompt(
                activity,
                onSuccess = { completeUnlock(activity) },
                onFallbackToPin = { showPinFallback(activity) },
            )
        }

        val privacyPrompt = File(activity.filesDir, FILE_PRIVACY_BIOMETRIC_PROMPT)
        if (privacyPrompt.exists()) {
            deleteCommand(privacyPrompt)
            handled = true
            requestBiometricPrompt(
                activity,
                onSuccess = {
                    completeUnlock(activity)
                    privacyBiometricSuccessCallback?.invoke()
                },
                onFallbackToPin = { showPinFallback(activity) },
            )
        }
        return handled
    }

    /**
     * 触发 AndroidX 生物识别。成功/取消/错误均通过回调返回；失败的单个生物特征不会立即
     * 中断系统重试，系统终止验证后才走 PIN 兜底。所有 UI 回调都在主线程执行。
     */
    fun requestBiometricPrompt(
        activity: Activity,
        onSuccess: () -> Unit,
        onFallbackToPin: () -> Unit,
    ): Boolean {
        if (!canUseBiometric(activity)) {
            onFallbackToPin()
            return false
        }
        if (biometricInFlight) return true
        val fragmentActivity = activity as? FragmentActivity ?: run {
            onFallbackToPin()
            return false
        }

        biometricInFlight = true
        return try {
            BiometricHelper.authenticate(
                activity = fragmentActivity,
                onSuccess = {
                    biometricInFlight = false
                    if (isEnabled(activity)) onSuccess()
                },
                onFallbackToPin = {
                    biometricInFlight = false
                    onFallbackToPin()
                },
            )
            true
        } catch (e: Exception) {
            biometricInFlight = false
            Log.w(TAG, "biometric prompt failed: $e")
            onFallbackToPin()
            false
        }
    }

    /** 若超时需要在 content 上叠加锁屏；未开启或未超时返回 false，已叠加返回 true。 */
    fun showIfLocked(activity: Activity): Boolean = showLockOverlay(activity, force = false)

    /** 生物识别取消/不可用后的 PIN 兜底；强制锁定当前会话。 */
    fun showPinFallback(activity: Activity): Boolean = showLockOverlay(activity, force = true)

    private fun showLockOverlay(activity: Activity, force: Boolean): Boolean {
        if (!isEnabled(activity)) return false
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return false
        val existing = content.findViewWithTag<View>(OVERLAY_TAG)

        if (!force && !isTimedOut(activity)) {
            refreshActivity(activity)
            if (existing != null) content.removeView(existing)
            SecureWindow.set(activity, false, "app_lock")
            return false
        }
        if (force) {
            prefs(activity).edit().putLong(KEY_LAST_ACTIVE, 0L).apply()
        }

        val root = if (existing is LinearLayout) {
            existing
        } else {
            buildLockOverlay(activity).also { content.addView(it) }
        }
        SecureWindow.set(activity, true, "app_lock")
        // 普通锁屏自动尝试生物识别；PIN 兜底不重新弹框，避免取消后形成循环。
        if (!force) {
            // 等 overlay attach 后再弹系统生物识别框，避免 FragmentManager 尚未进入可启动状态。
            root.post {
                if (root.isAttachedToWindow) startBiometricUnlock(activity)
            }
        }
        return true
    }

    private fun buildLockOverlay(activity: Activity): LinearLayout {
        val density = activity.resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val root = LinearLayout(activity).apply {
            tag = OVERLAY_TAG
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(ContextCompat.getColor(activity, android.R.color.white))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        val title = TextView(activity).apply {
            text = "拾光已锁定"
            textSize = 22f
            gravity = Gravity.CENTER
        }
        val input = EditText(activity).apply {
            tag = INPUT_TAG
            hint = "输入 PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE
            gravity = Gravity.CENTER
        }
        val err = TextView(activity).apply {
            tag = ERROR_TAG
            setTextColor(0xFFE5342A.toInt())
            textSize = 13f
            visibility = View.GONE
        }
        var verifying = false
        val ok = Button(activity).apply {
            text = "解锁"
            setOnClickListener {
                if (verifying) return@setOnClickListener
                val candidate = input.text?.toString().orEmpty()
                if (candidate.isEmpty()) {
                    err.text = "请输入 PIN"
                    err.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                verifying = true
                isEnabled = false
                err.visibility = View.GONE
                pinExecutor.execute {
                    // 120k 次 PBKDF2 不阻塞 UI；成功后先刷新会话，再移除遮罩。
                    val valid = verify(activity, candidate)
                    if (valid) refreshActivity(activity)
                    activity.runOnUiThread {
                        verifying = false
                        if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                        if (valid) {
                            contentFor(activity)?.removeView(root)
                        } else {
                            isEnabled = true
                            err.text = "PIN 不正确"
                            err.visibility = View.VISIBLE
                            input.selectAll()
                        }
                    }
                }
            }
        }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                ok.performClick()
                true
            } else {
                false
            }
        }
        val hint = TextView(activity).apply {
            text = "忘记 PIN：清除应用数据"
            textSize = 12f
            setTextColor(0xFF9AA0AB.toInt())
            gravity = Gravity.CENTER
        }

        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad * 2, pad, pad * 2, pad)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { gravity = Gravity.CENTER }
        }
        box.addView(title)
        val spacer = LinearLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = pad
                bottomMargin = pad
            }
            addView(input)
        }
        box.addView(spacer)
        box.addView(err)
        box.addView(ok)
        box.addView(hint)
        root.addView(box)
        return root
    }

    private fun startBiometricUnlock(activity: Activity) {
        if (!canUseBiometric(activity)) return
        requestBiometricPrompt(
            activity,
            onSuccess = { completeUnlock(activity) },
            onFallbackToPin = {
                if (activity.isFinishing || activity.isDestroyed) return@requestBiometricPrompt
                val root = activity.findViewById<ViewGroup>(android.R.id.content)
                    ?.findViewWithTag<View>(OVERLAY_TAG)
                val err = root?.findViewWithTag<TextView>(ERROR_TAG)
                err?.text = "请使用 PIN 解锁"
                err?.visibility = View.VISIBLE
                root?.findViewWithTag<EditText>(INPUT_TAG)?.requestFocus()
            },
        )
    }

    /** 生物识别或 PIN 验证成功后调用；不要把它当作未验证的解锁入口。 */
    fun completeUnlock(activity: Activity) {
        refreshActivity(activity)
        removeOverlay(activity)
    }

    private fun removeOverlay(activity: Activity) {
        contentFor(activity)?.let { content ->
            content.findViewWithTag<View>(OVERLAY_TAG)?.let(content::removeView)
        }
        SecureWindow.set(activity, false, "app_lock")
    }

    private fun contentFor(activity: Activity): ViewGroup? =
        activity.findViewById<ViewGroup>(android.R.id.content)

    private fun migrateLegacyPin(context: Context) {
        synchronized(credentialLock) {
            val p = prefs(context)
            val legacy = p.getString(KEY_PIN_LEGACY, null) ?: return
            val editor = p.edit()
            if (legacy.isNotEmpty() && readStoredCredential(p) == null) {
                val salt = ByteArray(SALT_BYTES).also(secureRandom::nextBytes)
                val hash = derivePbkdf2(legacy, salt)
                editor
                    .putString(KEY_HASH, encode(hash))
                    .putString(KEY_SALT, encode(salt))
                    .putInt(KEY_ITERATIONS, PBKDF2_ITERATIONS)
                    .putString(KEY_ALGORITHM, PBKDF2_ALGORITHM)
            }
            editor.remove(KEY_PIN_LEGACY).commit()
        }
    }

    private fun readStoredCredential(p: SharedPreferences): Pair<ByteArray, ByteArray>? {
        if (p.getString(KEY_ALGORITHM, null) != PBKDF2_ALGORITHM) return null
        if (p.getInt(KEY_ITERATIONS, 0) != PBKDF2_ITERATIONS) return null
        val salt = decode(p.getString(KEY_SALT, null)) ?: return null
        val hash = decode(p.getString(KEY_HASH, null)) ?: return null
        if (salt.size != SALT_BYTES || hash.size != HASH_BITS / 8) return null
        return salt to hash
    }

    private fun derivePbkdf2(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, PBKDF2_ITERATIONS, HASH_BITS)
        return try {
            SecretKeyFactory.getInstance(PBKDF2_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    /** 逐字节异或，避免 String.equals 可能出现的提前返回。 */
    private fun constantTimeEquals(actual: ByteArray, expected: ByteArray): Boolean {
        if (actual.size != expected.size) return false
        var difference = 0
        for (index in actual.indices) {
            difference = difference or (actual[index].toInt() xor expected[index].toInt())
        }
        return difference == 0
    }

    private fun encode(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun decode(value: String?): ByteArray? {
        if (value.isNullOrEmpty()) return null
        return try {
            Base64.decode(value, Base64.NO_WRAP)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun isValidImportedPin(pin: String): Boolean =
        pin.length in 4..12 && pin.all { it in '0'..'9' }

    private fun commandFiles(context: Context): Array<File> = arrayOf(
        File(context.filesDir, FILE_PIN),
        File(context.filesDir, FILE_DISABLE),
        File(context.filesDir, FILE_BIOMETRIC_ENABLE),
        File(context.filesDir, FILE_BIOMETRIC_DISABLE),
        File(context.filesDir, FILE_BIOMETRIC_PROMPT),
        File(context.filesDir, FILE_PRIVACY_BIOMETRIC_PROMPT),
    )

    private fun deleteCommand(file: File) {
        if (!file.delete() && file.exists()) Log.w(TAG, "could not delete ${file.name}")
    }

    private const val MAX_TIMEOUT_SECONDS = 86_400
}

/** AndroidX BiometricPrompt 的薄封装；错误/取消后由调用方决定如何显示 PIN 兜底。 */
object BiometricHelper {
    fun isAvailable(context: Context): Boolean {
        return try {
            BiometricManager.from(context).canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG,
            ) == BiometricManager.BIOMETRIC_SUCCESS
        } catch (_: Exception) {
            false
        }
    }

    fun authenticate(
        activity: FragmentActivity,
        onSuccess: () -> Unit,
        onFallbackToPin: () -> Unit,
    ) {
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                onFallbackToPin()
            }

            override fun onAuthenticationFailed() {
                // 单次指纹/面容不匹配仍让系统重试；锁死或用户取消时走 onAuthenticationError。
                super.onAuthenticationFailed()
            }
        }
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            callback,
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("解锁拾光")
            .setSubtitle("使用指纹或面部识别解锁")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButtonText("使用 PIN")
            .build()
        prompt.authenticate(info)
    }
}
