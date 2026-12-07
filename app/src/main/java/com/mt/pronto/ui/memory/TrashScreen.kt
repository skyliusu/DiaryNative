package com.mt.pronto.ui.memory

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.data.db.MemorySections
import com.mt.pronto.ui.DeleteConfirmDialog
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.SecureWindow
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgPageHeader
import com.mt.pronto.ui.SgIcons
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.rememberThumbnail
import com.mt.pronto.ui.sgInteractive
import com.mt.pronto.ui.sgPageContainer
import com.mt.pronto.viewmodel.MemoryViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TRASH_KEEP_DAYS = 30L
private const val DAY_MS = 24L * 60 * 60 * 1000

/**
 * 回收站：软删除记忆保留 30 天，可恢复或彻底删除。
 * 隐私记忆默认只显示锁定卡片，PIN / 生物识别通过后才展示内容。
 */
@Composable
fun TrashScreen(
    viewModel: MemoryViewModel,
    onBack: () -> Unit
) {
    val colors = LocalSgColors.current
    val trash by viewModel.trash.collectAsStateWithLifecycle()
    val privacyOn by viewModel.privacyEnabled.collectAsStateWithLifecycle()

    var privacyUnlocked by remember { mutableStateOf(false) }
    var decoyUnlocked by remember { mutableStateOf(false) }
    var showPrivacyUnlock by remember { mutableStateOf(false) }
    var pendingPurge by remember { mutableStateOf<MemoryEntity?>(null) }

    BackHandler(enabled = showPrivacyUnlock) { showPrivacyUnlock = false }

    val lockedPrivacy = remember(trash, privacyOn, privacyUnlocked, decoyUnlocked) {
        if (privacyOn && !privacyUnlocked && !decoyUnlocked) trash.filter { it.privacy }
        else emptyList()
    }
    val visible = remember(trash, privacyOn, privacyUnlocked, decoyUnlocked) {
        when {
            decoyUnlocked -> trash.filterNot { it.privacy }
            !privacyOn || privacyUnlocked -> trash
            else -> trash.filterNot { it.privacy }
        }
    }

    // 隐私回收站显示期间禁止截屏 / 最近任务预览；离开页面自动重新锁定
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = view.context.findActivity()
    DisposableEffect(privacyUnlocked, activity) {
        if (privacyUnlocked) SecureWindow.acquire(activity)
        onDispose {
            if (privacyUnlocked) SecureWindow.release(activity)
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) onBack()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val timeFmt = remember { SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()) }

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(Modifier.sgPageContainer()) {
            // HyperOS 排版骨架：与记忆页 / 工具箱同一套顶栏网格
            SgPageHeader(
                title = "回收站",
                subtitle = "保留 30 天，到期自动清除",
                onBack = onBack,
                actions = if (visible.isEmpty()) null else {
                    {
                        SgText(
                            "${visible.size} 条",
                            role = SgTextRole.Label,
                            color = colors.onSurfaceTertiary
                        )
                    }
                }
            )

            if (privacyOn && privacyUnlocked) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp)
                        .clip(SgShape.medium)
                        .background(colors.cardSurface, SgShape.medium)
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SgIcon(SgIcons.Lock, null, tint = colors.onSurface, size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                    SgText(
                        "隐私记忆已解锁",
                        role = SgTextRole.Body,
                        color = colors.onSurface
                    )
                    Spacer(Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .clip(SgShape.full)
                            .sgInteractive(
                                shape = SgShape.full,
                                semanticRole = Role.Button,
                                onClick = { privacyUnlocked = false }
                            )
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        SgText(
                            "重新锁定",
                            role = SgTextRole.Label,
                            color = colors.onSurfaceSecondary
                        )
                    }
                }
            }

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (trash.isEmpty()) {
                    CheckEmptyState(
                        title = "回收站为空",
                        subtitle = "删除的记忆会在这里保留 30 天，期间可以随时恢复",
                        icon = SgIcons.DeleteOutline
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (lockedPrivacy.isNotEmpty()) {
                            item(key = "privacy-locked") {
                                Box(Modifier.animateItem()) {
                                    PrivacyLockedCard(
                                        count = lockedPrivacy.size,
                                        onUnlock = { showPrivacyUnlock = true }
                                    )
                                }
                            }
                        }
                        items(visible, key = { it.id }) { memory ->
                            Box(Modifier.animateItem()) {
                                TrashCard(
                                    memory = memory,
                                    timeFmt = timeFmt,
                                    onRestore = { viewModel.restoreMemory(memory.id) },
                                    onPurge = { pendingPurge = memory }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPrivacyUnlock) {
        PrivacyUnlockSheet(
            onDismiss = { showPrivacyUnlock = false },
            onUnlock = {
                privacyUnlocked = true
                decoyUnlocked = false
                showPrivacyUnlock = false
            },
            onDecoy = {
                decoyUnlocked = true
                privacyUnlocked = false
                showPrivacyUnlock = false
            }
        )
    }

    val purging = pendingPurge
    if (purging != null) {
        DeleteConfirmDialog(
            visible = true,
            title = "彻底删除",
            message = "「${purging.title.ifBlank { purging.content.take(18) }}」将被永久删除，图片也会一并清除，无法恢复。",
            confirmText = "彻底删除",
            onConfirm = {
                viewModel.purgeMemory(purging.id)
                pendingPurge = null
            },
            onDismiss = { pendingPurge = null }
        )
    }
}

@Composable
private fun PrivacyLockedCard(count: Int, onUnlock: () -> Unit) {
    val colors = LocalSgColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(SgShape.medium)
            .background(colors.cardSurface, SgShape.medium)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SgIcon(SgIcons.Lock, null, tint = colors.onSurface, size = 18.dp)
            Spacer(Modifier.width(8.dp))
            SgText(
                "$count 条隐私记忆已隐藏",
                role = SgTextRole.BodyLarge,
                color = colors.onSurface
            )
        }
        Spacer(Modifier.height(4.dp))
        SgText(
            "验证 PIN / 生物识别后才能查看和恢复",
            role = SgTextRole.Label,
            color = colors.onSurfaceSecondary
        )
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .clip(SgShape.full)
                .background(colors.onSurface, SgShape.full)
                .sgInteractive(
                    shape = SgShape.full,
                    semanticRole = Role.Button,
                    onClick = onUnlock
                )
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            SgText("验证查看", role = SgTextRole.Label, color = colors.surface)
        }
    }
}

@Composable
private fun TrashCard(
    memory: MemoryEntity,
    timeFmt: SimpleDateFormat,
    onRestore: () -> Unit,
    onPurge: () -> Unit
) {
    val colors = LocalSgColors.current
    val deletedAt = memory.deletedAt ?: System.currentTimeMillis()
    val remaining = ((deletedAt + TRASH_KEEP_DAYS * DAY_MS - System.currentTimeMillis()) / DAY_MS)
        .coerceAtLeast(0L)
    val image = rememberThumbnail(memory.images.firstOrNull().orEmpty(), maxSize = 240)

    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.cardSurface, SgShape.large)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SgText(
                MemorySections.labelOf(memory.category),
                role = SgTextRole.Label,
                color = colors.onSurfaceSecondary
            )
            if (memory.privacy) {
                Spacer(Modifier.width(6.dp))
                SgIcon(SgIcons.Lock, "隐私记忆", tint = colors.onSurfaceSecondary, size = 14.dp)
            }
            Spacer(Modifier.weight(1f))
            SgText(
                "剩 $remaining 天",
                role = SgTextRole.Label,
                color = if (remaining <= 3) colors.danger else colors.onSurfaceTertiary
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                SgText(
                    memory.content.ifBlank { memory.title },
                    role = SgTextRole.BodyLarge,
                    color = colors.onSurface,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (image != null) {
                Spacer(Modifier.width(10.dp))
                Image(
                    bitmap = image.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(10.dp))
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        SgText(
            "删除于 ${timeFmt.format(Date(deletedAt))}",
            role = SgTextRole.Label,
            color = colors.onSurfaceTertiary
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TrashAction(
                text = "恢复",
                foreground = colors.onSurface,
                background = colors.surfaceVariant,
                onClick = onRestore
            )
            TrashAction(
                text = "彻底删除",
                foreground = colors.danger,
                background = colors.dangerSoft,
                onClick = onPurge
            )
        }
    }
}

@Composable
private fun TrashAction(
    text: String,
    foreground: Color,
    background: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(SgShape.full)
            .background(background, SgShape.full)
            .sgInteractive(shape = SgShape.full, semanticRole = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        SgText(text, role = SgTextRole.Label, color = foreground)
    }
}
