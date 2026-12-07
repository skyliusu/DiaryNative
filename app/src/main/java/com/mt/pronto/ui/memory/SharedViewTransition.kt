package com.mt.pronto.ui.memory

import android.app.Activity
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import com.itgsa.animation.sharedview.ViewAnimationConfig
import com.itgsa.animation.sharedview.ViewAnimationExtras
import com.itgsa.animation.sharedview.ViewAnimationListener
import com.itgsa.animation.sharedview.ViewAnimationManager
import com.itgsa.animation.sharedview.ViewAnimationType

/**
 * 金标联盟（ITGSA）SharedView Kit「一镜到底 / 无缝动画」的统一封装。
 *
 * 三层架构：**应用调用（本对象）→ SDK 适配（gsai.sdk:sharedview-kit）→ 系统执行（设备 ROM）**。
 *
 * 设计要点：
 * - **能力检测不硬编码**：统一以 [isSupported] 的协议版本为准，不判断品牌/系统版本。
 * - **打开**：[buildOpenOptions] 用「源 View + 卡片 bounds」构造 ActivityOptions，由系统从点击处展开。
 * - **返回**：[overrideBack] 必须在 `finish()` 之前调用，刷新落点实现「精准收回原位」。
 * - **异常降级**：所有 SDK 调用包在 runCatching 中（含 NoClassDefFoundError），失败返回 null/false，
 *   调用方退回普通 Activity 转场，功能不受影响。
 */
object SharedViewTransition {

    private const val COORD_SCREEN = "SCREEN"
    private const val COORD_WINDOW = "WINDOW"

    /** 能力检测结果缓存（协议版本在进程生命周期内不变）。 */
    @Volatile
    private var supportedCache: Boolean? = null

    /** 设备是否支持一镜到底（协议版本 > 0）。 */
    fun isSupported(): Boolean {
        supportedCache?.let { return it }
        val value = runCatching {
            ViewAnimationManager.isViewAnimationSupported() > 0
        }.getOrDefault(false)
        supportedCache = value
        return value
    }

    /** 协议版本号，便于日志与验收核对。 */
    fun protocolVersion(): Int =
        runCatching { ViewAnimationManager.isViewAnimationSupported() }.getOrDefault(0)

    /** Kit 版本名（1.0.0.5 等），仅用于展示/日志。 */
    fun kitVersion(): String = runCatching { ViewAnimationManager.KIT_VERSION_NAME }.getOrDefault("unknown")

    /**
     * SDK 要求的 bounds 坐标系：`sharedView.bounds` 的 metadata 第二段（SCREEN / WINDOW）。
     * 不按机型猜测，完全以设备声明为准。
     */
    fun requiredCoordinate(): String = runCatching {
        val meta = ViewAnimationManager.getViewAnimationExtras()
            ?.get(ViewAnimationExtras.EXTRA_BOUNDS)
        parseCoordinate(meta)
    }.getOrDefault(COORD_SCREEN)

    private fun parseCoordinate(value: String?): String {
        if (value.isNullOrBlank()) return COORD_SCREEN
        val parts = value.split("|")
        if (parts.size >= 2) {
            val token = parts[1].trim().uppercase()
            if (token == COORD_SCREEN || token == COORD_WINDOW) return token
        }
        // 老描述兜底：value 里含 WINDOW 即视为窗口坐标
        return if (value.uppercase().contains(COORD_WINDOW)) COORD_WINDOW else COORD_SCREEN
    }

    /**
     * 把 Compose 的**窗口坐标**矩形转换为 SDK 要求的坐标系。
     * @param anchor 用于测量窗口→屏幕偏移的 View（Compose 场景传 LocalView.current）
     */
    fun toRequiredCoordinate(anchor: View, rectInWindow: Rect): Rect {
        if (requiredCoordinate() == COORD_WINDOW) return Rect(rectInWindow)
        val inWindow = IntArray(2).also { anchor.getLocationInWindow(it) }
        val onScreen = IntArray(2).also { anchor.getLocationOnScreen(it) }
        val dx = onScreen[0] - inWindow[0]
        val dy = onScreen[1] - inWindow[1]
        return Rect(
            rectInWindow.left + dx,
            rectInWindow.top + dy,
            rectInWindow.right + dx,
            rectInWindow.bottom + dy
        )
    }

    /**
     * 构造「点开」动画的 ActivityOptions Bundle。
     *
     * @param sourceView 源 View（Compose 场景传 LocalView.current）
     * @param boundsInWindow 被点击卡片的窗口坐标
     * @param radiusPx 卡片圆角半径（px，dp 需 × density）
     * @param listBackgroundColor 列表页背景色 ARGB（返回收尾回弹段可见，须与列表底色一致）
     * @return null 表示不支持或构造失败，调用方需降级
     */
    fun buildOpenOptions(
        sourceView: View,
        boundsInWindow: Rect,
        radiusPx: Float,
        listBackgroundColor: Int,
        listener: ViewAnimationListener? = null
    ): Bundle? {
        if (!isSupported()) return null
        return runCatching {
            val config = ViewAnimationConfig()
                .setBounds(toRequiredCoordinate(sourceView, boundsInWindow))
                .setRadius(radiusPx.coerceAtLeast(0f))
                .setColor(listBackgroundColor)
                .setBackAnimType(ViewAnimationType.VIEW_ANIM_DEFAULT)
            ViewAnimationManager.makeViewAnimationOptions(sourceView, config.toBundle(), listener)
                ?.toBundle()
        }.getOrNull()
    }

    /**
     * 返回前刷新返回落点，**必须在 `Activity.finish()` 之前调用**。
     * 传 `boundsInRequiredCoordinate` 时视为已是 SDK 坐标系，不再二次转换。
     *
     * @return 是否成功写入（false 时系统走默认返回动画）
     */
    fun overrideBack(
        activity: Activity,
        boundsInRequiredCoordinate: Rect,
        radiusPx: Float,
        listBackgroundColor: Int,
        fallbackAnimType: Int = ViewAnimationType.VIEW_ANIM_FADE_OUT
    ): Boolean {
        if (!isSupported()) return false
        return runCatching {
            val bundle = ViewAnimationConfig()
                .setBounds(Rect(boundsInRequiredCoordinate))
                .setRadius(radiusPx.coerceAtLeast(0f))
                .setColor(listBackgroundColor)
                .setBackAnimType(ViewAnimationType.VIEW_ANIM_DEFAULT)
                .toBundle()
            // fallback 扩展仅在设备声明支持时写入，避免无谓的参数污染
            val extras = runCatching { ViewAnimationManager.getViewAnimationExtras() }.getOrNull()
            if (extras != null && extras.containsKey(ViewAnimationExtras.EXTRA_FALLBACK_ANIM_TYPE)) {
                bundle.putInt(ViewAnimationExtras.EXTRA_FALLBACK_ANIM_TYPE, fallbackAnimType)
            }
            ViewAnimationManager.overrideViewAnimationTransition(activity, bundle)
            true
        }.getOrDefault(false)
    }

    /**
     * 强制结束当前一镜到底动画并复位（中断/异常兜底）。
     * 例如快速连续点击导致重复启动时，先取消上一次残留。
     */
    fun cancelCurrent() {
        runCatching { ViewAnimationManager.cancelCurrentViewAnimation() }
    }
}
