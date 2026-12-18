package com.github.kr328.clash

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.github.kr328.clash.common.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Downloads an update APK into the public Downloads/ClashMeta directory and
 * returns a content:// Uri that can be granted to the system installer.
 *
 * - Android 10+ (API 29): uses MediaStore.Downloads (scoped storage).
 * - Older Android: falls back to a plain file exposed via FileProvider.
 */
object ApkDownloader {
    private const val TAG = "ApkDownloader"
    private const val SUB_DIR = "ClashMeta"
    private const val APK_MIME = "application/vnd.android.package-archive"

    data class Progress(val downloaded: Long, val total: Long, val percent: Int)

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun download(
        context: Context,
        url: String,
        fileName: String,
        onProgress: suspend (Progress) -> Unit,
        isCancelled: () -> Boolean,
    ): Uri = withContext(Dispatchers.IO) {
        require(url.isNotBlank()) { "Empty download URL" }
        val name = fileName.ifBlank { "cmfa-update.apk" }

        val target = createTarget(context, name)
        try {
            target.outputStream.use { out ->
                val request = Request.Builder().url(url).get().build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                    val body = response.body ?: throw IOException("Empty response body")
                    val total = body.contentLength()
                    val input = body.byteStream()
                    val buffer = ByteArray(16 * 1024)
                    var downloaded = 0L
                    var lastEmit = 0L

                    while (true) {
                        if (isCancelled()) throw CancellationException()
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        downloaded += read

                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 100) {
                            onProgress(progress(downloaded, total))
                            lastEmit = now
                        }
                    }
                    out.flush()
                    onProgress(progress(downloaded, total))
                }
            }
            finishTarget(context, target)
            Log.i("$TAG: downloaded $name -> ${target.uri}")
            target.uri
        } catch (e: CancellationException) {
            // Remove the partial file on cancel.
            discardTarget(context, target)
            throw e
        } catch (e: Exception) {
            discardTarget(context, target)
            throw e
        }
    }

    private fun progress(downloaded: Long, total: Long): Progress {
        val percent = if (total > 0) (downloaded * 100 / total).toInt().coerceIn(0, 100) else -1
        return Progress(downloaded, total, percent)
    }

    private data class Target(val uri: Uri, val outputStream: java.io.OutputStream, val mediaStore: Boolean)

    private fun createTarget(context: Context, fileName: String): Target {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, APK_MIME)
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOWNLOADS}/$SUB_DIR"
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                values
            ) ?: throw IOException("Unable to create download entry")
            val stream = context.contentResolver.openOutputStream(uri)
                ?: throw IOException("Unable to open download stream")
            return Target(uri, stream, true)
        }

        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            SUB_DIR
        )
        if (!dir.exists() && !dir.mkdirs()) throw IOException("Unable to create $SUB_DIR directory")
        val file = File(dir, fileName)
        if (file.exists()) file.delete()
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Target(uri, FileOutputStream(file), false)
    }

    private fun finishTarget(context: Context, target: Target) {
        if (target.mediaStore && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            context.contentResolver.update(target.uri, values, null, null)
        }
    }

    private fun discardTarget(context: Context, target: Target) {
        try {
            if (target.mediaStore) {
                context.contentResolver.delete(target.uri, null, null)
            } else {
                // Resolve the file back from the FileProvider uri is awkward; the path is
                // deterministic, so delete via the known public directory instead.
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            SUB_DIR
        )
        File(dir, target.uri.lastPathSegment ?: "cmfa-update.apk").delete()
            }
        } catch (e: Exception) {
            Log.w("$TAG: failed to discard partial download: ${e.message}")
        }
    }
}
