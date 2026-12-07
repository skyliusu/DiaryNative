package com.mt.pronto.aiframework.llm

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayOutputStream

/**
 * 把本地图片编码成多模态请求可接受的 data URI。
 * 先按最长边 1024 采样压缩为 JPEG，避免原图 base64 后请求体过大。
 * 供 Worker / 兼容层共用，替代原 AiAgent 中的私有实现。
 */
object ImageEncoder {
    fun toDataUri(path: String): String? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val sample = computeSample(bounds.outWidth, bounds.outHeight, 1024)
        val bitmap = BitmapFactory.decodeFile(
            path,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return null
        val bytes = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
            out.toByteArray()
        }
        bitmap.recycle()
        "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }.getOrNull()

    private fun computeSample(width: Int, height: Int, maxEdge: Int): Int {
        var sample = 1
        var max = maxOf(width, height)
        while (max > maxEdge) {
            max /= 2
            sample *= 2
        }
        return sample
    }
}
