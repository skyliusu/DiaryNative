package com.mt.pronto.ui.memory

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.SgTheme
import com.mt.pronto.ui.enableHighRefreshRate
import com.mt.pronto.viewmodel.MemoryViewModel

/**
 * 记忆详情页（一镜到底的**目标页**）。
 *
 * 转场路径：列表卡片 → [MemoryDetailActivity] → 返回列表。
 * - 打开：由列表侧用 [SharedViewTransition.buildOpenOptions] 构造的 ActivityOptions 启动，
 *   系统把卡片从点击处展开成全屏。
 * - 返回：在本页 `finish()` **之前**调用 [SharedViewTransition.overrideBack] 刷新落点，
 *   系统把详情页精准收回卡片原位。
 * - 内容：阅读态 [MemoryDetailScreen]（标题 / 时间 / 原始输入 / 图片 / 提醒 + 右上角更多菜单）；
 *   点「编辑」才叠出 [NewMemorySheet]，编辑表单返回键只关表单，不退出详情。
 * - 中断/异常：记忆不存在（已被删除）时直接返回；所有关闭路径（返回键 / 删除后）都收敛到
 *   [finishWithTransition]，并以 [overridden] 防重复写入。
 */
class MemoryDetailActivity : ComponentActivity() {

    /** 返回落点（已转换为 SDK 要求的坐标系）。 */
    private var backBounds: Rect? = null
    private var radiusPx: Float = 0f
    private var listColor: Int = 0
    private var overridden = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 详情页也走一镜到底转场，同样请求最高刷新率
        enableHighRefreshRate()
        val memoryId = intent.getLongExtra(EXTRA_MEMORY_ID, 0L)
        // 一镜到底关键：列表页把被点击的记忆随 Intent 传过来，目标页首帧就是真实内容。
        // 否则要等 Room 异步查询，系统展开动画会先截到一帧空白。
        val inlineMemory = intent.entityExtra(EXTRA_ENTITY)
        backBounds = intent.rectExtra(EXTRA_BOUNDS)
        radiusPx = intent.getFloatExtra(EXTRA_RADIUS_PX, 0f)
        listColor = intent.getIntExtra(EXTRA_LIST_COLOR, 0)

        setContent {
            SgTheme {
                val vm: MemoryViewModel = viewModel()
                var memory by remember(memoryId) { mutableStateOf(inlineMemory) }
                var loaded by remember(memoryId) { mutableStateOf(inlineMemory != null) }
                // 详情页是阅读态；点「编辑」才叠出编辑表单
                var editing by remember { mutableStateOf<MemoryEntity?>(null) }

                LaunchedEffect(memoryId) {
                    // 已随 Intent 传入实体时无需查库；仅深链等场景才回源
                    if (memory == null) {
                        memory = vm.getMemory(memoryId)
                        loaded = true
                    }
                }

                // 编辑表单打开时，返回键先关表单，不退出详情页
                BackHandler(enabled = editing != null) { editing = null }

                val current = memory
                when {
                    // 极少数没有实体的入口（深链）：渲染同色底，避免展开时闪白
                    !loaded -> Box(
                        Modifier
                            .fillMaxSize()
                            .background(LocalSgColors.current.bg)
                    )
                    // 异常衔接：记忆已被删除（如从通知深链进入后清空）→ 直接返回
                    current == null -> LaunchedEffect(Unit) { finishWithTransition() }
                    else -> {
                        MemoryDetailScreen(
                            memoryId = memoryId,
                            initialMemory = current,
                            viewModel = vm,
                            onBack = { finishWithTransition() },
                            onEdit = { editing = it },
                            onGone = { finishWithTransition() }
                            // 一镜到底由系统接管，页面本身不再播容器变换（默认 progress = 1）
                        )
                        val editingMemory = editing
                        if (editingMemory != null) {
                            NewMemorySheet(
                                viewModel = vm,
                                editing = editingMemory,
                                onClose = { editing = null },
                                enterAnimation = false
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 详情页同样请求最高刷新率，保证一镜到底 / 返回动画跑满高刷
        enableHighRefreshRate()
    }

    /** 所有主动关闭路径统一入口：先刷新返回落点，再 finish。 */
    private fun finishWithTransition() {
        overrideBackOnce()
        finish()
    }

    override fun finish() {
        // 覆盖 finish() 以覆盖返回键 / 手势 / 代码关闭等所有路径
        overrideBackOnce()
        super.finish()
    }

    private fun overrideBackOnce() {
        if (overridden) return
        overridden = true
        val bounds = backBounds ?: return
        SharedViewTransition.overrideBack(
            activity = this,
            boundsInRequiredCoordinate = bounds,
            radiusPx = radiusPx,
            listBackgroundColor = listColor
        )
    }

    companion object {
        const val EXTRA_MEMORY_ID = "memory_id"
        const val EXTRA_BOUNDS = "shared_view_bounds"
        const val EXTRA_RADIUS_PX = "shared_view_radius"
        const val EXTRA_LIST_COLOR = "shared_view_color"

        /**
         * @param boundsInRequiredCoordinate 已转换到 SDK 坐标系的卡片落点（null 则走普通返回动画）
         */
        const val EXTRA_ENTITY = "memory_entity"

        /**
         * @param memory 被点击的记忆实体，随 Intent 传给目标页保证首帧有内容
         * @param boundsInRequiredCoordinate 已转换到 SDK 坐标系的卡片落点（null 则走普通返回动画）
         */
        fun intent(
            context: Context,
            memory: MemoryEntity,
            boundsInRequiredCoordinate: Rect?,
            radiusPx: Float,
            listColor: Int
        ): Intent = Intent(context, MemoryDetailActivity::class.java).apply {
            putExtra(EXTRA_MEMORY_ID, memory.id)
            putExtra(EXTRA_ENTITY, memory)
            boundsInRequiredCoordinate?.let { putExtra(EXTRA_BOUNDS, it) }
            putExtra(EXTRA_RADIUS_PX, radiusPx)
            putExtra(EXTRA_LIST_COLOR, listColor)
        }
    }
}

/** MemoryEntity 取值：API 33+ 走类型安全重载，低版本回退旧 API。 */
@Suppress("DEPRECATION")
private fun Intent.entityExtra(key: String): MemoryEntity? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(key, MemoryEntity::class.java)
    } else {
        getParcelableExtra(key)
    }

/** Rect 取值：API 33+ 走类型安全重载，低版本回退旧 API。 */
@Suppress("DEPRECATION")
private fun Intent.rectExtra(key: String): Rect? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(key, Rect::class.java)
    } else {
        getParcelableExtra(key)
    }
