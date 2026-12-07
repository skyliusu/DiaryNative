package com.mt.pronto.core.motion

import android.content.Context
import com.mt.pronto.AppearancePrefs
import com.tencent.mmkv.MMKV
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 动效开关（MMKV 落盘 + StateFlow 热通知）。
 *
 * 对齐大狗记 3.0.3 的动效架构：所有动效相关开关收敛到一处，
 * 键名与目标 App 保持一致（`*_enabled` 后缀），便于后续设置页直接对照。
 *
 * 读写模型是「MMKV 立即落盘 + StateFlow 立即推送」双写：
 * - MMKV 保证进程被杀后开关不丢（不依赖 Activity 生命周期）；
 * - StateFlow 保证改动在**同一帧**内传导到所有正在跑动画的 Composable，
 *   不需要重启页面，也不会出现「改完设置返回首页还是旧动效」。
 *
 * 旧键位（AppearancePrefs 的 `background_blur` / `header_blur`）做双向桥接，
 * 现有设置页无需改动即可继续工作。
 */
object MotionPrefs {

    // ── 键名：与目标 App 完全对齐 ──
    private const val KEY_REDUCED_MOTION = "reduced_motion_enabled"
    private const val KEY_PREDICTIVE_BACK = "predictive_back_enabled"
    private const val KEY_USE_SYSTEM_TRANSITION = "use_system_transition"
    private const val KEY_FORCE_SYSTEM_TRANSITION = "force_system_transition"
    private const val KEY_TOP_BAR_BLUR = "top_bar_blur_enabled"
    private const val KEY_BACKGROUND_BLUR = "background_blur_enabled"

    /**
     * 打开记忆详情时的动画通道。
     *
     * 新建记忆（NewMemorySheet）只有一条通道：应用内浮层 + [com.mt.pronto.ui.sgContainerTransform]，
     * 也就是 iOS 弹簧（damping 0.8 / stiffness 200）+ 跟手下拉。
     * 打开记忆原本多一条：设备支持 SharedView Kit 时起 [com.mt.pronto.ui.memory.MemoryDetailActivity]
     * 走系统一镜到底，完全绕开上面那套容器变换，于是两处手感不一致。
     *
     * 这个开关把选择权交给用户：
     * - true（默认）：与应用内新建记忆同一套弹簧容器变换，手感一致、可跟手；
     * - false：仍用系统一镜到底（仅当设备支持时生效，不支持时自动回落到弹簧）。
     */
    private const val KEY_OPEN_DETAIL_IN_APP = "open_detail_in_app_enabled"

    /** 动效总开关的快照：一次性读全，避免每个 Composable 各自打 MMKV。 */
    data class Snapshot(
        /** 减少动态效果：所有装饰性动画直接 snap 就位。 */
        val reducedMotion: Boolean = false,
        /** 预测性返回手势：跟手位移 + 松手回弹。 */
        val predictiveBack: Boolean = true,
        /** 使用系统转场动画（Activity 级 fade）。 */
        val useSystemTransition: Boolean = false,
        /** 强制系统转场：忽略一镜到底，一律走 Activity fade。 */
        val forceSystemTransition: Boolean = false,
        /** 顶栏背景模糊。 */
        val topBarBlur: Boolean = true,
        /** 背景模糊（卡片展开时的背景下沉也用它）。 */
        val backgroundBlur: Boolean = true,
        /**
         * 打开记忆详情走应用内弹簧容器变换（与新建记忆同一套），
         * 而不是系统一镜到底。见 [KEY_OPEN_DETAIL_IN_APP]。
         */
        val openDetailInApp: Boolean = true,
    )

    private val _state = MutableStateFlow(Snapshot())

    /** 全局可观察的动效开关；[initialize] 之前是默认值。 */
    val state: StateFlow<Snapshot> = _state.asStateFlow()

    private var initialized = false

    private val kv: MMKV
        get() = MMKV.defaultMMKV()

    /**
     * 从 MMKV 载入当前值。必须在 [com.mt.pronto.data.flags.Flags.initialize]
     * （即 MMKV.initialize）之后调用，推荐在 Application.onCreate 里紧跟其后。
     */
    fun initialize(context: Context) {
        if (initialized) return
        initialized = true
        // 首次运行时把旧键位迁移过来，避免升级用户开关被重置成默认
        migrateLegacyKeys(context)
        _state.value = read()
    }

    /** 直接读一遍 MMKV（不走缓存），用于设置页展示。 */
    fun read(): Snapshot = Snapshot(
        reducedMotion = kv.decodeBool(KEY_REDUCED_MOTION, false),
        predictiveBack = kv.decodeBool(KEY_PREDICTIVE_BACK, true),
        useSystemTransition = kv.decodeBool(KEY_USE_SYSTEM_TRANSITION, false),
        forceSystemTransition = kv.decodeBool(KEY_FORCE_SYSTEM_TRANSITION, false),
        topBarBlur = kv.decodeBool(KEY_TOP_BAR_BLUR, true),
        backgroundBlur = kv.decodeBool(KEY_BACKGROUND_BLUR, true),
        openDetailInApp = kv.decodeBool(KEY_OPEN_DETAIL_IN_APP, true),
    )

    // ── 逐项读写：写的时候同步刷新 StateFlow，并桥接旧键位 ──

    fun setReducedMotion(context: Context, value: Boolean) {
        kv.encode(KEY_REDUCED_MOTION, value)
        publish()
    }

    fun setPredictiveBack(context: Context, value: Boolean) {
        kv.encode(KEY_PREDICTIVE_BACK, value)
        publish()
    }

    fun setUseSystemTransition(context: Context, value: Boolean) {
        kv.encode(KEY_USE_SYSTEM_TRANSITION, value)
        publish()
    }

    fun setForceSystemTransition(context: Context, value: Boolean) {
        kv.encode(KEY_FORCE_SYSTEM_TRANSITION, value)
        publish()
    }

    fun setTopBarBlur(context: Context, value: Boolean) {
        kv.encode(KEY_TOP_BAR_BLUR, value)
        // 桥接：旧设置页写的是 header_blur
        runCatching { AppearancePrefs.setHeaderBlur(context, value) }
        publish()
    }

    fun setBackgroundBlur(context: Context, value: Boolean) {
        kv.encode(KEY_BACKGROUND_BLUR, value)
        runCatching { AppearancePrefs.setBackgroundBlur(context, value) }
        publish()
    }

    fun setOpenDetailInApp(context: Context, value: Boolean) {
        kv.encode(KEY_OPEN_DETAIL_IN_APP, value)
        publish()
    }

    /** 是否需要走 Activity 级系统转场（fade）而不是应用内自绘转场。 */
    fun prefersSystemTransition(snapshot: Snapshot = _state.value): Boolean =
        snapshot.forceSystemTransition || snapshot.useSystemTransition

    /** 一镜到底是否可用：系统转场被强制打开时一律让位，避免两套动画打架。 */
    fun allowsSharedElementTransition(snapshot: Snapshot = _state.value): Boolean =
        !prefersSystemTransition(snapshot) && !snapshot.reducedMotion

    /**
     * 打开记忆详情是否应该留在应用内做弹簧容器变换。
     *
     * 三种情况都必须留在应用内（哪怕用户勾了「用一镜到底」）：
     * - 用户主动选了应用内通道（[Snapshot.openDetailInApp]）；
     * - 减少动态效果：一镜到底自带系统动画，关不掉；
     * - 要求系统转场：详情 Activity 用 TransitionHost 主题、windowAnimationStyle=@null，
     *   起它反而没有任何动画，不如留在应用内做 fade。
     */
    fun prefersInAppDetailTransition(snapshot: Snapshot = _state.value): Boolean =
        snapshot.openDetailInApp || snapshot.reducedMotion || prefersSystemTransition(snapshot)

    private fun publish() {
        _state.value = read()
    }

    private fun migrateLegacyKeys(context: Context) {
        if (kv.decodeBool("__motion_migrated_v1", false)) return
        // 旧键位：background_blur / header_blur（AppearancePrefs，SharedPreferences）
        runCatching {
            kv.encode(KEY_BACKGROUND_BLUR, AppearancePrefs.backgroundBlur(context))
            kv.encode(KEY_TOP_BAR_BLUR, AppearancePrefs.headerBlur(context))
        }
        kv.encode("__motion_migrated_v1", true)
    }
}
