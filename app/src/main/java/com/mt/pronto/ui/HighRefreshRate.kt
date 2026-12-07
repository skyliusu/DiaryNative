package com.mt.pronto.ui

import android.app.Activity
import android.os.Build
import android.view.View

/**
 * 请求设备支持的最高刷新率（90 / 120Hz），让转场动画与滚动跑满高刷。
 *
 * 设计要点：
 * - **自动适配**：60Hz 设备直接返回，不做任何事；120Hz 设备才生效。
 * - **不锁定帧率**：只请求「首选刷新率」，LTPO 屏幕在静止时仍会正常降频省电，
 *   不会因为这一行代码让整机常驻高刷。
 * - **两级 API 兜底**：
 *   - Android 15+（API 35）：`View.setRequestedFrameRate`，对窗口根 View 直接请求帧率，
 *     系统在动画期间优先采纳，最贴近「跑满 120 帧」的诉求；
 *   - 全部版本：`WindowManager.LayoutParams.preferredRefreshRate` 作为兼容兜底，
 *     系统会挑选最接近的显示模式。
 *
 * 注意：帧率上限由屏幕硬件与系统策略决定，App 只能「请求」不能强制。
 * 真正不掉帧还依赖每帧的工作量——见 [FrameRateBoost] 与 [com.mt.pronto.ui.motion.CornerLadder]：
 * 转场期间不能有逐帧对象分配、不能逐帧重建 outline、不能让整页内容重组。
 */
fun Activity.enableHighRefreshRate() {
    val maxRefresh = maxSupportedRefreshRate() ?: return
    if (maxRefresh <= 60f) return

    runCatching {
        val attrs = window.attributes
        attrs.preferredRefreshRate = maxRefresh
        window.attributes = attrs
    }

    if (Build.VERSION.SDK_INT >= 35) {
        // Android 15+：窗口根 View 请求帧率，动画期间系统会优先按该帧率刷新
        runCatching { window.decorView.setRequestedFrameRate(maxRefresh) }
    }

    if (Build.VERSION.SDK_INT >= 36) {
        // Android 16+：打开「触摸时帧率提升」。系统会在手指接触窗口期间自动抬帧，
        // 覆盖那些没被 whileAnimating 显式包住的跟手路径（滚动、长按、拖拽等），
        // 作为 FrameRateBoost 之外的兜底。用反射调用以免在低版本设备上加载类时出错。
        runCatching {
            val method = android.view.Window::class.java.getMethod(
                "setFrameRateBoostOnTouchEnabled", Boolean::class.javaPrimitiveType
            )
            method.invoke(window, true)
        }
    }
}

/** 设备当前窗口支持的最高刷新率；取不到返回 null。 */
internal fun Activity.maxSupportedRefreshRate(): Float? {
    val displayInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        display
    } else {
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay
    } ?: return null
    return displayInfo.supportedModes.maxOfOrNull { it.refreshRate }
}

/**
 * 一段动画期间的「高帧率提升」开关。
 *
 * ## 为什么需要它
 *
 * [enableHighRefreshRate] 设置的是**窗口首选帧率**，它在整个 Activity 生命周期内生效。
 * 但真正的 120Hz 流畅度问题往往出在「系统在动画期间仍在按 60Hz 出帧」——
 * LTPO 面板默认按内容变化速度自适应，一个纯 scale / alpha 的图层在系统看来
 * 「变化不大」，就可能停在 60Hz。于是动画明明 0.9s，实际只出了 54 帧，
 * 观感是「慢，但不够顺」——这正是「放慢动画后更要显式要帧」的原因。
 *
 * 这里把「抬高 / 恢复」包成一对操作，由动画协程在 `try/finally` 里成对使用，
 * 避免遗留高刷请求把整机钉在高功耗档。
 *
 * ## 用法
 *
 * ```
 * val boost = rememberFrameRateBoost()
 * withFrameNanos { }            // 先让首帧落地
 * boost.whileAnimating {        // 动画期间请求高刷，结束后自动恢复
 *     progress.animateTo(1f, spec)
 * }
 * ```
 *
 * 低于 Android 15 时，[whileAnimating] 直接执行 block，不产生任何额外开销。
 */
class FrameRateBoost internal constructor(private val view: View?, private val maxRefresh: Float) {

    /** 本机是否真的支持高刷（60Hz 设备上所有操作都是空转）。 */
    val isSupported: Boolean = maxRefresh > 60f

    /**
     * 活跃请求计数。多个动画/手势会并行抬帧（例如页签 delay 期间详情页展开），
     * 若每次 release 都直接 `setRequestedFrameRate(0f)`，先结束的那个会把还在
     * 进行的另一个的帧率一起撤掉，动画后段又会掉回 60Hz。
     *
     * 改成引用计数：只在 0→1 时真正抬高，1→0 时才真正恢复。
     */
    private var activeRequests = 0

    /** 抬高帧率请求。可重复调用，内部按引用计数合并。 */
    @Synchronized
    fun request() {
        val target = view ?: return
        if (!isSupported) return
        if (activeRequests++ > 0) return // 已有其它动画 Hold 住高刷，不重复下发
        if (Build.VERSION.SDK_INT < 35) return
        runCatching { target.setRequestedFrameRate(maxRefresh) }
    }

    /**
     * 撤销一次抬高请求（0f = 不指定）。只有最后一个持有者离开时才交还给系统，
     * LTPO 该降频就降频；否则其它动画仍在跑，不能被连累降帧。
     */
    @Synchronized
    fun release() {
        val target = view ?: return
        if (!isSupported) return
        if (activeRequests == 0) return // 防御：多 release 不会把计数打成负数
        if (--activeRequests > 0) return
        if (Build.VERSION.SDK_INT < 35) return
        runCatching { target.setRequestedFrameRate(0f) }
    }

    /** 在 [block] 执行期间请求高刷，无论正常结束、取消还是抛异常都会恢复。 */
    suspend fun <T> whileAnimating(block: suspend () -> T): T {
        request()
        return try {
            block()
        } finally {
            release()
        }
    }
}

/**
 * 取得当前 Activity 窗口根的帧率提升器。
 *
 * 直接绑在 `decorView` 上而不是 Activity：`setRequestedFrameRate` 是 View 级 API，
 * 且窗口根的请求优先级高于任何子 View。拿不到 Activity 时退化为空实现，
 * 调用方不需要判空。
 */
@androidx.compose.runtime.Composable
fun rememberFrameRateBoost(): FrameRateBoost {
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = androidx.compose.runtime.remember(context) { context.findActivity() }
    val view = androidx.compose.runtime.remember(activity) {
        activity?.window?.decorView
    }
    val maxRefresh = androidx.compose.runtime.remember(activity) {
        activity?.maxSupportedRefreshRate() ?: 0f
    }
    return androidx.compose.runtime.remember(view, maxRefresh) { FrameRateBoost(view, maxRefresh) }
}

/** 从任意 Context 向上找 Activity（Compose 里拿到的是 ContextWrapper 链）。 */
internal fun android.content.Context.findActivity(): Activity? {
    var current: android.content.Context? = this
    while (current != null) {
        if (current is Activity) return current
        current = (current as? android.content.ContextWrapper)?.baseContext
    }
    return null
}
