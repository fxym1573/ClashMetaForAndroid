package com.github.kr328.clash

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
 * Downloads a Geo database from a user-selected URL and atomically replaces
 * the matching file inside clashDir.
 *
 * The kernel (mihomo) loads MMDB databases with mmap, so the file must be
 * replaced (not patched in place) and the app restarted afterwards. The
 * caller is responsible for triggering the restart.
 */
object GeoDatabaseUpdater {
    private const val TAG = "GeoDatabaseUpdater"
    private const val MIN_SIZE = 1024L

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    data class Progress(val downloaded: Long, val total: Long, val percent: Int)

    /**
     * Result of an update attempt.
     * - [notModified] true: server replied 304 (content unchanged), no file was
     *   written, so the caller must not update time or offer a restart.
     * - [etag]: response ETag to cache for the next conditional request.
     * - [bytes]: bytes written, 0 when not modified.
     */
    data class UpdateResult(val notModified: Boolean, val etag: String?, val bytes: Long)

    /**
     * Download [url] and replace [targetFile]. Sends [cachedEtag] as
     * If-None-Match so an unchanged remote file short-circuits with 304.
     */
    suspend fun update(
        url: String,
        targetFile: File,
        onProgress: (Progress) -> Unit,
        isCancelled: () -> Boolean = { false },
        cachedEtag: String? = null,
    ): UpdateResult = withContext(Dispatchers.IO) {
        require(url.isNotBlank()) { "Empty download URL" }

        val tmp = File(targetFile.parentFile, "${targetFile.name}.download")
        if (tmp.exists()) tmp.delete()

        try {
            val requestBuilder = Request.Builder().url(url).get()
            if (!cachedEtag.isNullOrBlank()) {
                requestBuilder.header("If-None-Match", cachedEtag)
            }

            client.newCall(requestBuilder.build()).execute().use { response ->
                // 304: remote content matches our cached ETag — nothing to do.
                if (response.code == 304) {
                    Log.i("$TAG: not modified ($url)")
                    return@use UpdateResult(notModified = true, etag = cachedEtag, bytes = 0)
                }
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")

                val etag = response.header("ETag")
                val body = response.body ?: throw IOException("Empty response body")
                val total = body.contentLength()
                val size = tmp.outputStream().use { out ->
                    val input = body.byteStream()
                    val buffer = ByteArray(16 * 1024)
                    var downloaded = 0L

                    while (true) {
                        if (isCancelled()) throw CancellationException()
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        downloaded += read

                        val percent =
                            if (total > 0) (downloaded * 100 / total).toInt().coerceIn(0, 100) else -1
                        onProgress(Progress(downloaded, total, percent))
                    }
                    out.flush()
                    downloaded
                }

                if (size < MIN_SIZE) throw IOException("Downloaded file too small ($size bytes)")
                // Guard against an HTML error page served with a 200 response.
                val head = ByteArray(512)
                tmp.inputStream().use { input ->
                    val read = input.read(head)
                    if (read > 0) {
                        val text = String(head, 0, read, Charsets.UTF_8)
                        if (text.contains("<!doctype", ignoreCase = true) ||
                            text.contains("<html", ignoreCase = true)
                        ) {
                            throw IOException("Server returned an HTML page")
                        }
                    }
                }

                // Atomic-ish replacement: delete old, rename temp into place.
                if (targetFile.exists() && !targetFile.delete()) {
                    throw IOException("Unable to remove old database file")
                }
                if (!tmp.renameTo(targetFile)) {
                    // Fallback: copy then delete temp (rename can fail across mounts).
                    FileOutputStream(targetFile).use { out -> tmp.inputStream().use { it.copyTo(out) } }
                    tmp.delete()
                }

                Log.i("$TAG: updated ${targetFile.name} ($size bytes) from $url")
                UpdateResult(notModified = false, etag = etag, bytes = size)
            }
        } catch (e: CancellationException) {
            tmp.delete()
            throw e
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }
}
