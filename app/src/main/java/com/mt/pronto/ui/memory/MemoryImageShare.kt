package com.mt.pronto.ui.memory

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 「分享为图片」：把当前窗口截成 JPEG，经 FileProvider 以 content:// 分享。
 *
 * 用 PixelCopy 而不是 View.draw：Compose 的硬件层、阴影、图片都能被完整截到，
 * 且不依赖页面内部的具体 View 结构。
 */
object MemoryImageShare {

    /**
     * 截屏并拉起系统分享面板。
     * 必须在页面（尤其右上角菜单）完全收起后调用，否则菜单会被截进图片。
     */
    suspend fun shareWindow(
        activity: Activity,
        window: Window,
        fileName: String
    ): Result<Unit> = runCatching {
        val bitmap = captureWindow(window)
        val dir = File(activity.cacheDir, "shared_images").apply { mkdirs() }
        val file = File(dir, fileName)
        withContext(Dispatchers.IO) {
            file.outputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)) {
                    "图片编码失败"
                }
            }
        }
        bitmap.recycle()

        val uri = FileProvider.getUriForFile(
            activity,
            "${activity.packageName}.fileprovider",
            file
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("memory-image", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(Intent.createChooser(send, "分享记忆"))
    }

    /** 等待下一帧后截取窗口（PixelCopy 只能拿到已经合成的帧）。 */
    private suspend fun captureWindow(window: Window): Bitmap =
        suspendCancellableCoroutine { cont ->
            val decor = window.decorView
            val width = decor.width
            val height = decor.height
            if (width <= 0 || height <= 0) {
                cont.resumeWithException(IllegalStateException("页面尚未绘制完成"))
                return@suspendCancellableCoroutine
            }
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(
                window,
                bitmap,
                { result ->
                    if (result == PixelCopy.SUCCESS) {
                        cont.resume(bitmap)
                    } else {
                        bitmap.recycle()
                        cont.resumeWithException(
                            IllegalStateException("截屏失败（PixelCopy $result）")
                        )
                    }
                },
                Handler(Looper.getMainLooper())
            )
        }
}

/** 从 ContextWrapper 链上找到宿主 Activity（Compose 的 LocalContext 可能是包装过的）。 */
fun Context.findActivity(): Activity? {
    var context: Context? = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}
