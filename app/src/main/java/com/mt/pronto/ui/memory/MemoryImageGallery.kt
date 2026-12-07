package com.mt.pronto.ui.memory

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CircleShape
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgIcons
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.rememberThumbnail
import com.mt.pronto.ui.sgInteractive

/**
 * 微信式折叠图片：当前大图 + 后面压着一张下一张图，左右滑动换页。
 *
 * - 多图时当前页向内缩 12dp，后面露出下一张的边，形成“折叠”；
 * - 右下角计数，右上角删除当前图；
 * - 点击大图打开全屏查看器。
 */
@Composable
internal fun MemoryImageGallery(
    images: List<String>,
    onOpenImage: (String) -> Unit,
    onDeleteImage: (String) -> Unit
) {
    if (images.isEmpty()) return
    val colors = LocalSgColors.current
    val shape = RoundedCornerShape(24.dp)
    val pagerState = rememberPagerState(pageCount = { images.size })
    val multi = images.size > 1
    val currentIndex = pagerState.currentPage.coerceIn(0, images.lastIndex)
    val backIndex = if (multi) {
        if (currentIndex + 1 < images.size) currentIndex + 1 else (currentIndex - 1).coerceAtLeast(0)
    } else {
        -1
    }
    val backBitmap = rememberThumbnail(
        if (backIndex >= 0) images[backIndex] else "",
        maxSize = 720
    )

    LaunchedEffect(images.size) {
        if (pagerState.currentPage > images.lastIndex) {
            pagerState.scrollToPage(images.lastIndex)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(4f / 5f)
    ) {
        if (multi) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.surfaceVariant, shape)
            ) {
                if (backBitmap != null) {
                    Image(
                        bitmap = backBitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(0.58f)
                    )
                }
            }
        }

        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = if (multi) 12.dp else 0.dp,
                    end = if (multi) 12.dp else 0.dp,
                    top = if (multi) 12.dp else 0.dp
                ),
            beyondViewportPageCount = 1
        ) { page ->
            val path = images[page]
            val bitmap = rememberThumbnail(path, maxSize = 960)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.surfaceVariant, shape)
                    .sgInteractive(
                        shape = shape,
                        semanticRole = Role.Button,
                        onClick = { onOpenImage(path) }
                    )
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "查看图片 ${page + 1}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        if (multi) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(18.dp)
                    .clip(SgShape.full)
                    .background(Color.Black.copy(alpha = 0.46f))
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SgText(
                    "${currentIndex + 1}/${images.size}",
                    role = SgTextRole.Label,
                    color = Color.White
                )
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(18.dp)
                .size(30.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.42f))
                .sgInteractive(
                    shape = CircleShape,
                    semanticRole = Role.Button,
                    onClick = { onDeleteImage(images[currentIndex]) }
                ),
            contentAlignment = Alignment.Center
        ) {
            SgIcon(
                SgIcons.DeleteOutline,
                "删除当前图片",
                tint = Color.White,
                size = 15.dp
            )
        }
    }
}
