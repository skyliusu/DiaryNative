package com.mt.pronto.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 采样解码图片：先读尺寸算 inSampleSize，再解码，避免把原图整张读入内存。
 * 列表缩略图与编辑器预览统一走这里，降低大图 OOM / 掉帧风险。
 */
fun decodeSampledBitmap(path: String, maxSize: Int): Bitmap? {
    if (path.isBlank()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { BitmapFactory.decodeFile(path, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sample = 1
    while (bounds.outWidth / sample > maxSize || bounds.outHeight / sample > maxSize) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return runCatching { BitmapFactory.decodeFile(path, opts) }.getOrNull()
}

private const val DEFAULT_THUMBNAIL_CACHE_BYTES = 8 * 1024 * 1024

/**
 * 进程内缩略图缓存（按 path + 采样尺寸）。
 *
 * 列表与编辑弹层用同一尺寸：点卡片打开编辑层时直接复用已解码的 Bitmap，
 * 不再在转场动画期间做磁盘解码 + 纹理上传（首次打开卡顿的主要来源之一）。
 * 上限由公平运行内存适配层按设备 memoryClass / lowRam 动态下发，不再是所有机型固定 8MB；
 * 被淘汰的图仍由显示它的 Compose 节点持引用，不会提前回收。
 */
private val thumbnailCache = object : LruCache<String, Bitmap>(DEFAULT_THUMBNAIL_CACHE_BYTES) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
}

/** 由公平运行内存适配层在启动时下发设备对应的缓存预算。 */
fun configureThumbnailCache(maxBytes: Int) {
    if (maxBytes > 0) runCatching { thumbnailCache.resize(maxBytes) }
}

/**
 * 分级释放：全清（KILL / 内存危急）或收缩到一半（TRIM / 退到后台）。
 * @return 大约释放的字节数，用于回执给系统。
 */
fun trimThumbnailCache(evictAll: Boolean): Long {
    val before = thumbnailCache.size().toLong()
    runCatching {
        if (evictAll) {
            thumbnailCache.evictAll()
        } else {
            thumbnailCache.trimToSize(thumbnailCache.maxSize() / 2)
        }
    }
    return (before - thumbnailCache.size()).coerceAtLeast(0L)
}

/** 在 IO 线程解码缩略图；命中进程内缓存时立即返回，不再触发重组。 */
@Composable
fun rememberThumbnail(path: String, maxSize: Int = 480): Bitmap? {
    if (path.isBlank()) return null
    val key = "$path@$maxSize"
    val cached = thumbnailCache.get(key)
    val bitmap by produceState<Bitmap?>(initialValue = cached, key) {
        // key 变化时 produceState 会保留旧值，这里显式复位，避免短暂显示上一张图
        value = cached
        if (cached == null) {
            value = withContext(Dispatchers.IO) {
                decodeSampledBitmap(path, maxSize)?.also { thumbnailCache.put(key, it) }
            }
        }
    }
    return bitmap
}

/**
 * 预热缩略图：把马上要显示的图提前解码进同一份缓存。
 *
 * 转场动画期间做磁盘解码 + 纹理上传是「动画末尾顿一下」的典型来源：
 * 解码在线程池完成的时间点不受控，很容易正好落在动画收尾那一帧。
 * 在动画开始前预热，动画期间就只剩绘制。
 */
suspend fun prewarmThumbnail(path: String, maxSize: Int = 480) {
    if (path.isBlank()) return
    val key = "$path@$maxSize"
    if (thumbnailCache.get(key) != null) return
    val bitmap = withContext(Dispatchers.IO) { decodeSampledBitmap(path, maxSize) } ?: return
    if (thumbnailCache.get(key) == null) thumbnailCache.put(key, bitmap)
}

/**
 * 预热「详情页首帧」真正会命中的缩略图缓存键。
 *
 * 详情页的图库不是只解一张：
 * - 当前页 ``rememberThumbnail(path, 960)``；
 * - ``HorizontalPager(beyondViewportPageCount = 1)`` 会连带组合下一页，也就是第二张 @960；
 * - 多图时还有一层虚化背景 ``rememberThumbnail(images[1], 720)``。
 *
 * 之前只预热 ``images.firstOrNull() @960``：单图恰好命中，于是「大多数记忆正常」；
 * 多图 / 首路径为空 / 有重复路径的记忆，这三个键一个都没预热，解码就落在首帧动画里，
 * 正是反馈里「有一些记忆要点两次」的那一类。
 *
 * 过滤空白与去重必须与展示层（DetailBody 的 images）保持一致，否则键仍然对不上。
 * 全部在 IO 线程完成，按压期就发起，抬手时通常已命中。
 */
suspend fun prewarmDetailImages(paths: List<String>) {
    val clean = paths.filter { it.isNotBlank() }.distinct()
    if (clean.isEmpty()) return
    prewarmThumbnail(clean[0], 960)
    if (clean.size > 1) {
        prewarmThumbnail(clean[1], 960)
        prewarmThumbnail(clean[1], 720)
    }
}

/**
 * 预热「编辑器首帧」会命中的键：编辑页每条图片都是 @480。
 * 只预热前三条，避免多图记忆一次性把 8MB 缓存冲掉。
 */
suspend fun prewarmEditorImages(paths: List<String>) {
    paths.filter { it.isNotBlank() }.distinct().take(3).forEach {
        prewarmThumbnail(it, 480)
    }
}
