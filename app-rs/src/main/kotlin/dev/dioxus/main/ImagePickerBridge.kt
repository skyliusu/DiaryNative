package dev.dioxus.main

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Log
import java.io.File

/**
 * 系统相册多选：Rust 写 `files/pick_request.txt`，回前台时拉起选图，
 * 结果写 `files/picked_images.json`。
 */
object ImagePickerBridge {
    const val REQUEST_PICK = 0x51C

    /** 选中图片落盘前的长边上限：WebView 里是 data URL，原图 5 MB 会直接超限不显示。 */
    private const val MAX_SIDE = 1280
    private const val QUALITY = 82

    /** 本次选图的来源（`editor` / `chat` / `background`），决定回写时是否降采样。 */
    private var pendingSource: String? = null

    fun hasRequest(context: android.content.Context): Boolean =
        File(context.filesDir, "pick_request.txt").exists()

    fun takeRequest(context: android.content.Context): String? {
        val f = File(context.filesDir, "pick_request.txt")
        if (!f.exists()) return null
        val v = f.readText().trim()
        f.delete()
        return v.ifEmpty { null }
    }

    /** 记录本次来源；Photo Picker 的启动由 MainActivity 的 launcher 负责。 */
    fun begin(source: String?) {
        pendingSource = source
    }

    /** Photo Picker 回调：把选中 URI 逐个降采样落盘，再写 `picked_images.txt`（换行分隔）。 */
    fun onPickedUris(activity: android.app.Activity, uris: List<Uri>) {
        val txt = File(activity.filesDir, "picked_images.txt")
        val source = pendingSource
        pendingSource = null
        if (uris.isEmpty()) {
            txt.writeText("")
            File(activity.filesDir, "picked_images.json").writeText("[]")
            return
        }
        if (source == "background") {
            val path = saveImage(activity, uris[0], "background.jpg")
            txt.writeText(path ?: "")
            Log.i("ImagePickerBridge", "background -> $path")
            return
        }
        val stamp = System.currentTimeMillis()
        val paths = mutableListOf<String>()
        uris.forEachIndexed { index, uri ->
            saveImage(activity, uri, "picked_${stamp}_$index.jpg")?.let { paths.add(it) }
        }
        txt.writeText(paths.joinToString("\n"))
        Log.i("ImagePickerBridge", "picked ${paths.size}/${uris.size}")
    }

    /**
     * 解码 + 降采样长边到 [MAX_SIDE] + JPEG [QUALITY] 落盘。
     * 固定名（背景图）会覆盖旧文件，避免私有目录堆垃圾。
     */
    private fun saveImage(activity: android.app.Activity, uri: Uri, destName: String): String? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            activity.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = activity.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null
            val longSide = maxOf(decoded.width, decoded.height)
            val scaled = if (longSide > MAX_SIDE) {
                val ratio = MAX_SIDE.toFloat() / longSide
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * ratio).toInt().coerceAtLeast(1),
                    (decoded.height * ratio).toInt().coerceAtLeast(1),
                    true,
                )
            } else {
                decoded
            }
            val dest = File(activity.filesDir, destName)
            dest.outputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
            }
            if (scaled !== decoded) scaled.recycle()
            decoded.recycle()
            dest.absolutePath
        } catch (e: Exception) {
            Log.w("ImagePickerBridge", "saveImage: $e")
            null
        }
    }

    fun onActivityResult(activity: android.app.Activity, requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQUEST_PICK) return false
        val txt = File(activity.filesDir, "picked_images.txt")
        if (resultCode != android.app.Activity.RESULT_OK) {
            txt.writeText("")
            File(activity.filesDir, "picked_images.json").writeText("[]")
            return true
        }
        val uris = mutableListOf<Uri>()
        val clip = data?.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri)
        } else {
            data?.data?.let { uris.add(it) }
        }
        onPickedUris(activity, uris)
        return true
    }
}
