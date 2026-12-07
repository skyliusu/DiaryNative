package dev.dioxus.main

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Shared atomic text commit for app-private JSON files. */
internal fun writeAtomically(destination: File, text: String) {
    DocumentPickerBridge.writeBytesAtomically(destination, text.toByteArray(Charsets.UTF_8))
}

/**
 * System document bridge for the Rust backup page.
 *
 * Rust atomically writes `files/documents/request.json`; MainActivity polls while it is
 * visible and launches the matching Storage Access Framework / share intent. Results are
 * committed to `files/documents/result.json` with a same-directory fsync + rename so Rust
 * never observes a partial status document.
 *
 * `active.json` survives process recreation while a system picker is open. Export sources
 * and imported bytes stay in app-private storage; Rust performs the actual restore.
 */
object DocumentPickerBridge {
    const val REQUEST_DOCUMENT = 0x0DC1

    private const val PROTOCOL_VERSION = 1
    private const val DOCUMENTS_DIR = "documents"
    private const val REQUEST_FILE = "request.json"
    private const val ACTIVE_FILE = "active.json"
    private const val RESULT_FILE = "result.json"
    private const val MAX_TEXT_SHARE_BYTES = 512L * 1024L

    private val lock = Any()
    private var pending: Request? = null

    private data class Request(
        val id: String,
        val operation: String,
        val fileName: String,
        val mimeType: String,
        val sourcePath: String?,
    )

    /** Consume at most one Rust request. Safe to call repeatedly on window focus / polling. */
    fun launchPendingRequest(activity: Activity): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false
        synchronized(lock) {
            if (pending != null) return false
            val root = activity.filesDir
            val documents = File(root.path, DOCUMENTS_DIR)
            val requestFile = File(documents, REQUEST_FILE)
            val activeFile = File(documents, ACTIVE_FILE)
            val resultFile = File(documents, RESULT_FILE)

            if (activeFile.exists()) {
                // A result committed just before process death is authoritative; do not
                // reopen the picker in that case.
                if (resultFile.exists()) {
                    deleteQuietly(activeFile)
                    return false
                }
                val active = try {
                    activeFile.readText()
                } catch (e: IOException) {
                    Log.w(TAG, "read active document request failed", e)
                    return false
                }
                val request = try {
                    parseRequest(active)
                } catch (e: IllegalArgumentException) {
                    Log.w(TAG, "discard malformed active document request", e)
                    deleteQuietly(activeFile)
                    return false
                }
                pending = request
                return launch(activity, request, activeFile)
            }

            if (!requestFile.exists()) return false
            val text = try {
                requestFile.readText()
            } catch (e: IOException) {
                Log.w(TAG, "read document request failed", e)
                return false
            }
            val request = try {
                parseRequest(text)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "malformed document request", e)
                writeMalformedResult(activity, text, e.message ?: "请求格式无效")
                deleteQuietly(requestFile)
                return false
            }

            return try {
                // Commit the recovery marker before removing the request. A crash can cause
                // a retry, but cannot make Rust's newly written payload disappear silently.
                writeBytesAtomically(activeFile, text.toByteArray(Charsets.UTF_8))
                if (!requestFile.delete() && requestFile.exists()) {
                    throw IOException("cannot consume document request")
                }
                pending = request
                launch(activity, request, activeFile)
            } catch (e: Exception) {
                Log.w(TAG, "launch document request failed", e)
                pending = null
                deleteQuietly(activeFile)
                false
            }
        }
    }

    /** Returns true when this callback belonged to the document bridge. */
    fun onActivityResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQUEST_DOCUMENT) return false
        val request = synchronized(lock) {
            pending ?: run {
                val activeFile = File(activity.filesDir.path, "$DOCUMENTS_DIR/$ACTIVE_FILE")
                if (!activeFile.exists()) return false
                try {
                    parseRequest(activeFile.readText()).also { pending = it }
                } catch (e: Exception) {
                    Log.w(TAG, "document result has no valid active request", e)
                    deleteQuietly(activeFile)
                    return false
                }
            }
        }

        if (resultCode != Activity.RESULT_OK) {
            finish(activity, request, "cancelled", "已取消系统文档操作")
            return true
        }
        val uri = data?.data
        if (uri == null) {
            finish(activity, request, "failed", "系统没有返回文件 URI")
            return true
        }

        val app = activity.applicationContext
        Thread {
            try {
                when (request.operation) {
                    OPERATION_EXPORT_PLAIN, OPERATION_EXPORT_ENCRYPTED -> {
                        val source = resolveSource(app, request)
                        val bytes = copyToUserUri(app, source, uri)
                        finish(app, request, "succeeded", "已通过系统文件选择器导出 $bytes 字节", bytes)
                    }
                    OPERATION_IMPORT_PLAIN, OPERATION_IMPORT_ENCRYPTED -> {
                        val extension = if (request.operation == OPERATION_IMPORT_ENCRYPTED) "sgbk" else "json"
                        val destination = File(app.filesDir.path, "$DOCUMENTS_DIR/import-${safeId(request.id)}.$extension")
                        val bytes = copyFromUserUri(app, uri, destination)
                        val relative = destination.relativeTo(app.filesDir).invariantSeparatorsPath
                        finish(app, request, "succeeded", "已复制到应用私有目录，等待 Rust 恢复", bytes, relative)
                    }
                    else -> throw IllegalArgumentException("unsupported operation ${request.operation}")
                }
            } catch (e: Exception) {
                Log.w(TAG, "document transfer failed", e)
                finish(app, request, "failed", e.message ?: "文件复制失败")
            }
        }.apply { isDaemon = true }.start()
        return true
    }

    private fun launch(activity: Activity, request: Request, activeFile: File): Boolean {
        return try {
            if (request.operation == OPERATION_SHARE_PLAIN) {
                val message = sharePlain(activity, request)
                pending = null
                deleteQuietly(activeFile)
                writeBytesAtomically(
                    File(activity.filesDir.path, "$DOCUMENTS_DIR/$RESULT_FILE"),
                    resultJson(request, "succeeded", message, resolveSource(activity, request).length()).toByteArray(Charsets.UTF_8),
                )
            } else {
                val intent = when (request.operation) {
                    OPERATION_EXPORT_PLAIN, OPERATION_EXPORT_ENCRYPTED ->
                        Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            type = request.mimeType
                            putExtra(Intent.EXTRA_TITLE, safeFileName(request.fileName))
                        }
                    OPERATION_IMPORT_PLAIN, OPERATION_IMPORT_ENCRYPTED ->
                        Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            // .sgbk has no standard MIME type, so encrypted import accepts
                            // any document and Rust validates SGB1 + password + schema.
                            type = "*/*"
                            if (request.operation == OPERATION_IMPORT_PLAIN) {
                                putExtra(
                                    Intent.EXTRA_MIME_TYPES,
                                    arrayOf("application/json", "text/json", "text/plain"),
                                )
                            }
                        }
                    else -> throw IllegalArgumentException("unsupported operation ${request.operation}")
                }
                intent.addCategory(Intent.CATEGORY_OPENABLE)
                activity.startActivityForResult(intent, REQUEST_DOCUMENT)
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "launch system document UI failed", e)
            pending = null
            deleteQuietly(activeFile)
            finish(activity, request, "failed", e.message ?: "无法打开系统文档界面")
            false
        }
    }

    private fun sharePlain(activity: Activity, request: Request): String {
        val source = resolveSource(activity, request)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_SUBJECT, request.fileName)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = activity.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeFileName(request.fileName))
                put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("无法在下载目录创建分享文件")
            try {
                resolver.openOutputStream(uri)?.use { output ->
                    source.inputStream().use { input ->
                        val copied = copyStream(input, output)
                        output.flush()
                        if (output is FileOutputStream) output.fd.sync()
                        if (copied <= 0L) throw IOException("分享文件为空")
                    }
                } ?: throw IOException("无法写入分享文件")
                val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                if (resolver.update(uri, ready, null, null) != 1) {
                    throw IOException("无法发布分享文件")
                }
                send.putExtra(Intent.EXTRA_STREAM, uri)
                send.clipData = android.content.ClipData.newUri(resolver, "明文备份", uri)
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            try {
                activity.startActivity(Intent.createChooser(send, "分享明文备份"))
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            return "已打开系统分享；明文副本保存在下载目录（是否发送由你选择）"
        }

        // Android 8/9 cannot expose an app-private file without a manifest FileProvider.
        // This shell deliberately has no such provider, so share small documents as full
        // text and fail explicitly rather than truncating a backup or using a file:// URI.
        if (source.length() > MAX_TEXT_SHARE_BYTES) {
            throw IOException("Android 8/9 的系统分享仅支持 512 KB 以内的明文备份；请改用「导出 JSON」")
        }
        send.putExtra(Intent.EXTRA_TEXT, source.readText(Charsets.UTF_8))
        activity.startActivity(Intent.createChooser(send, "分享明文备份"))
        return "已打开系统分享（以完整文本发送，内容未经截断）"
    }

    private fun parseRequest(text: String): Request {
        val json = JSONObject(text)
        if (json.optInt("protocolVersion", -1) != PROTOCOL_VERSION) {
            throw IllegalArgumentException("unsupported document protocol version")
        }
        val id = json.optString("requestId").trim()
        if (!Regex("[A-Za-z0-9_-]{1,80}").matches(id)) {
            throw IllegalArgumentException("invalid requestId")
        }
        val operation = json.optString("operation").trim()
        if (operation !in setOf(
                OPERATION_EXPORT_PLAIN,
                OPERATION_EXPORT_ENCRYPTED,
                OPERATION_IMPORT_ENCRYPTED,
                OPERATION_IMPORT_PLAIN,
                OPERATION_SHARE_PLAIN,
            )
        ) {
            throw IllegalArgumentException("unsupported operation")
        }
        val fileName = json.optString("fileName").trim()
        val mimeType = json.optString("mimeType").trim()
        if (fileName.isEmpty() || mimeType.isEmpty()) {
            throw IllegalArgumentException("missing fileName or mimeType")
        }
        val sourcePath = json.optString("sourcePath").trim().takeIf { it.isNotEmpty() }
        if (operation in setOf(OPERATION_EXPORT_PLAIN, OPERATION_EXPORT_ENCRYPTED, OPERATION_SHARE_PLAIN) && sourcePath == null) {
            throw IllegalArgumentException("export request has no sourcePath")
        }
        return Request(id, operation, fileName, mimeType, sourcePath)
    }

    private fun writeMalformedResult(context: Context, requestText: String, message: String) {
        val json = runCatching { JSONObject(requestText) }.getOrNull()
        val id = json?.optString("requestId")?.takeIf { it.isNotEmpty() } ?: "malformed"
        val operation = json?.optString("operation")?.takeIf { it.isNotEmpty() } ?: OPERATION_EXPORT_PLAIN
        val result = JSONObject().apply {
            put("protocolVersion", PROTOCOL_VERSION)
            put("requestId", safeId(id))
            put("operation", if (operation in KNOWN_OPERATIONS) operation else OPERATION_EXPORT_PLAIN)
            put("status", "failed")
            put("message", "文档请求无效：$message")
            put("bytes", 0L)
            put("path", JSONObject.NULL)
        }
        runCatching { writeBytesAtomically(File(context.filesDir.path, "$DOCUMENTS_DIR/$RESULT_FILE"), result.toString().toByteArray()) }
            .onFailure { Log.w(TAG, "write malformed-request result failed", it) }
    }

    private fun resolveSource(context: Context, request: Request): File {
        val relative = request.sourcePath ?: throw IOException("导出请求缺少源文件")
        val root = context.filesDir.canonicalFile
        val source = File(root.path, relative).canonicalFile
        if (!source.toPath().startsWith(root.toPath()) || !source.isFile) {
            throw IOException("导出源文件不在应用私有目录")
        }
        return source
    }

    private fun copyToUserUri(context: Context, source: File, uri: Uri): Long {
        val output = context.contentResolver.openOutputStream(uri, "w")
            ?: throw IOException("系统文件不可写")
        return output.use { out ->
            source.inputStream().use { input ->
                val copied = copyStream(input, out)
                out.flush()
                if (out is FileOutputStream) out.fd.sync()
                if (copied <= 0L) throw IOException("导出文件为空")
                copied
            }
        }
    }

    private fun copyFromUserUri(context: Context, uri: Uri, destination: File): Long {
        destination.parentFile?.mkdirs()
        val temporary = tempFileFor(destination)
        return try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("系统文件不可读")
            val copied = input.use { source ->
                FileOutputStream(temporary).use { output ->
                    val count = copyStream(source, output)
                    output.flush()
                    output.fd.sync()
                    count
                }
            }
            if (!temporary.renameTo(destination)) {
                throw IOException("无法提交导入文件")
            }
            copied
        } catch (e: Exception) {
            deleteQuietly(temporary)
            throw e
        }
    }

    private fun copyStream(input: java.io.InputStream, output: java.io.OutputStream): Long {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            output.write(buffer, 0, read)
            total += read
        }
        return total
    }

    private fun finish(
        context: Context,
        request: Request,
        status: String,
        message: String,
        bytes: Long = 0L,
        path: String? = null,
    ) {
        val activeFile = File(context.filesDir.path, "$DOCUMENTS_DIR/$ACTIVE_FILE")
        try {
            writeBytesAtomically(
                File(context.filesDir.path, "$DOCUMENTS_DIR/$RESULT_FILE"),
                resultJson(request, status, message, bytes, path).toByteArray(Charsets.UTF_8),
            )
            synchronized(lock) {
                if (pending?.id == request.id) pending = null
            }
            deleteQuietly(activeFile)
        } catch (e: Exception) {
            // Keep active.json for recovery. Never report success before the atomic commit.
            Log.e(TAG, "commit document result failed", e)
        }
    }

    private fun resultJson(
        request: Request,
        status: String,
        message: String,
        bytes: Long,
        path: String? = null,
    ): String = JSONObject().apply {
        put("protocolVersion", PROTOCOL_VERSION)
        put("requestId", request.id)
        put("operation", request.operation)
        put("status", status)
        put("message", message)
        put("bytes", bytes)
        put("path", path ?: JSONObject.NULL)
    }.toString()

    internal fun writeBytesAtomically(destination: File, bytes: ByteArray) {
        destination.parentFile?.mkdirs()
        val temporary = tempFileFor(destination)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.flush()
                output.fd.sync()
            }
            if (!temporary.renameTo(destination)) {
                throw IOException("cannot atomically replace ${destination.name}")
            }
        } catch (e: Exception) {
            deleteQuietly(temporary)
            throw e
        }
    }

    private fun tempFileFor(destination: File): File {
        val parent = destination.parentFile ?: throw IOException("file has no parent")
        return File(
            parent.path,
            ".${destination.name}.${android.os.Process.myPid()}.${System.nanoTime()}.tmp",
        )
    }

    private fun safeId(value: String): String = value.replace(Regex("[^A-Za-z0-9_-]"), "_")

    private fun safeFileName(value: String): String = value.replace(Regex("[/\\\\\\u0000]"), "_")

    private fun deleteQuietly(file: File) {
        if (!file.delete() && file.exists()) Log.w(TAG, "cannot delete ${file.name}")
    }

    private const val TAG = "DocumentPickerBridge"
    private const val OPERATION_EXPORT_PLAIN = "export_plain"
    private const val OPERATION_EXPORT_ENCRYPTED = "export_encrypted"
    private const val OPERATION_IMPORT_ENCRYPTED = "import_encrypted"
    private const val OPERATION_IMPORT_PLAIN = "import_plain"
    private const val OPERATION_SHARE_PLAIN = "share_plain"
    private val KNOWN_OPERATIONS = setOf(
        OPERATION_EXPORT_PLAIN,
        OPERATION_EXPORT_ENCRYPTED,
        OPERATION_IMPORT_ENCRYPTED,
        OPERATION_IMPORT_PLAIN,
        OPERATION_SHARE_PLAIN,
    )
}
