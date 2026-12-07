package com.mt.pronto.shared

import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 分享链接抓取器：把文本里的图片链接下载成字节，交给归档流程统一校验。
 *
 * 安全约束：
 * - 只允许 http/https（由 [ShareTextParser.isDownloadable] 前置过滤）；
 * - 连接 / 读取各 15 秒超时，响应体最多读取 [MAX_BYTES]；
 * - 非图片 Content-Type 不视为错误，而是 [FetchResult.NotImage]，链接仍会记入记忆。
 */
object ShareLinkFetcher {

    const val MAX_BYTES = 8L * 1024 * 1024

    sealed class FetchResult {
        data class Success(val bytes: ByteArray, val mime: String) : FetchResult()
        data class NotImage(val contentType: String) : FetchResult()
        data class Failure(val reason: String) : FetchResult()
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun fetch(url: String): FetchResult {
        if (!ShareTextParser.isDownloadable(url)) {
            return FetchResult.Failure("无效链接")
        }
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "ShiGuang/1.0 (Android; share-image-import)")
                .header("Accept", "image/*,*/*;q=0.8")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@use FetchResult.Failure("HTTP ${response.code}")
                }
                val mime = response.header("Content-Type")?.substringBefore(';')?.trim()
                    ?.lowercase().orEmpty()
                val body = response.body
                if (body == null) return@use FetchResult.Failure("响应为空")
                val declared = response.header("Content-Length")?.toLongOrNull() ?: -1L
                if (declared > MAX_BYTES) {
                    return@use FetchResult.Failure("图片超过 ${MAX_BYTES / 1024 / 1024}MB")
                }
                val bytes = readLimited(body) ?: return@use FetchResult.Failure(
                    "图片超过 ${MAX_BYTES / 1024 / 1024}MB 或内容为空"
                )
                when {
                    mime.startsWith("image/") -> FetchResult.Success(bytes, mime)
                    mime.isBlank() && looksLikeImageBytes(bytes) ->
                        FetchResult.Success(bytes, "image/jpeg")
                    else -> FetchResult.NotImage(mime.ifBlank { "unknown" })
                }
            }
        } catch (e: Exception) {
            FetchResult.Failure(e.localizedMessage ?: e.javaClass.simpleName)
        }
    }

    /** 限量读取响应体；超过上限或内容为空时返回 null。 */
    private fun readLimited(body: okhttp3.ResponseBody): ByteArray? =
        body.byteStream().use { input ->
            val buffer = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                total += read
                if (total > MAX_BYTES) return null
                buffer.write(chunk, 0, read)
            }
            buffer.toByteArray().takeIf { it.isNotEmpty() }
        }

    /** 无 Content-Type 时的魔数嗅探：JPEG / PNG / GIF / WEBP。 */
    private fun looksLikeImageBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val jpeg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
        val png = bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte()
        val gif = bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte()
        val webp = bytes[0] == 0x52.toByte() && bytes[8] == 0x57.toByte() &&
            bytes[9] == 0x45.toByte() && bytes[10] == 0x42.toByte()
        return jpeg || png || gif || webp
    }
}
