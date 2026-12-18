package com.github.kr328.clash.backup

import com.github.kr328.clash.common.log.Log
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Minimal WebDAV client based on OkHttp.
 *
 * OkHttp is used instead of HttpURLConnection because the latter enforces a
 * hard-coded whitelist of HTTP methods (GET/POST/PUT/...) and rejects WebDAV
 * methods such as PROPFIND and MKCOL with a ProtocolException before the
 * request ever reaches the network. OkHttp allows arbitrary methods, so
 * PROPFIND / MKCOL / PUT / GET / DELETE all work.
 *
 * Cross-app compatibility: clash-verge-rev stores backups in
 * "clash-verge-rev-backup" (or "-dev"). We scan all known directories so
 * backups from either app are visible, and upload into the Verge directory
 * so Verge can see CMFA backups too.
 */
class WebDavClient(
    private val baseUrl: String,
    private val username: String,
    private val password: String,
) {
    /** dir = WebDAV directory the file lives in (without leading slash). */
    data class RemoteFile(val name: String, val size: Long, val modified: String, val dir: String)

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private fun normalizeBase(): String {
        var url = baseUrl.trim()
        while (url.endsWith("/")) url = url.dropLast(1)
        return url
    }

    private fun urlFor(path: String): String {
        val normalizedPath = if (path.startsWith("/")) path else "/$path"
        return normalizeBase() + normalizedPath
    }

    private fun authHeader(): String = Credentials.basic(username, password)

    /** Build a request with the given (possibly non-standard) HTTP method. */
    private fun request(path: String, method: String, body: okhttp3.RequestBody? = null): Request.Builder {
        return Request.Builder()
            .url(urlFor(path))
            .header("Authorization", authHeader())
            .method(method, body)
    }

    /** Ensure the remote backup directory exists. Returns true if usable. */
    fun ensureDirectory(path: String): Boolean {
        return try {
            // MKCOL has no request body. OkHttp's method() accepts null body here.
            val response = client.newCall(request(path, "MKCOL").build()).execute()
            response.use {
                val code = it.code
                // 201 Created / 200 / 207 Multi-Status / 405 Already Exists
                code == 201 || code == 200 || code == 207 || code == 405
            }
        } catch (e: Exception) {
            Log.w("WebDAV MKCOL failed: $e", e)
            false
        }
    }

    /** Upload a local file. 2xx => success. */
    fun upload(path: String, source: File): Boolean {
        return try {
            val body = source.asRequestBody("application/zip".toMediaType())
            val response = client.newCall(request(path, "PUT", body).build()).execute()
            response.use {
                val code = it.code
                if (code !in 200..299) {
                    Log.w("WebDAV upload HTTP $code for $path")
                    false
                } else {
                    Log.i("WebDAV uploaded: $path")
                    true
                }
            }
        } catch (e: Exception) {
            Log.w("WebDAV upload failed: $e", e)
            false
        }
    }

    /** Download a remote file to local path. */
    fun download(path: String, target: File): Boolean {
        return try {
            val response = client.newCall(request(path, "GET").build()).execute()
            response.use {
                if (it.code !in 200..299) {
                    Log.w("WebDAV download HTTP ${it.code} for $path")
                    false
                } else {
                    val body = it.body ?: return false
                    BufferedOutputStream(FileOutputStream(target)).use { out ->
                        body.byteStream().use { input -> input.copyTo(out) }
                    }
                    true
                }
            }
        } catch (e: Exception) {
            Log.w("WebDAV download failed: $e", e)
            false
        }
    }

    fun delete(path: String): Boolean {
        return try {
            val response = client.newCall(request(path, "DELETE").build()).execute()
            response.use { it.code in 200..299 }
        } catch (e: Exception) {
            Log.w("WebDAV DELETE failed: $e", e)
            false
        }
    }

    /** List .zip files directly inside a single WebDAV collection (depth 1). */
    fun list(path: String, dirLabel: String = path.trim('/')): List<RemoteFile> {
        return try {
            // PROPFIND requires an XML request body (may be empty).
            val body = "".toRequestBody("application/xml; charset=utf-8".toMediaType())
            val req = request(path, "PROPFIND", body)
                .header("Depth", "1")
                .build()
            val response = client.newCall(req).execute()
            response.use {
                if (it.code !in 200..299) {
                    throw IOException("WebDAV PROPFIND HTTP ${it.code}")
                }
                val xml = it.body?.string().orEmpty()
                parsePropfind(xml, dirLabel)
            }
        } catch (e: Exception) {
            Log.w("WebDAV list failed: $e", e)
            throw e
        }
    }

    /**
     * List backups from every known directory (CMFA + clash-verge-rev + dev),
     * de-duplicated by name. Failures in one directory don't affect the others.
     */
    fun listAll(): List<RemoteFile> {
        val result = LinkedHashMap<String, RemoteFile>()
        for (dir in ALL_BACKUP_DIRS) {
            try {
                for (file in list(dir, dir.trim('/'))) {
                    // prefer the first directory that contains a given filename
                    result.putIfAbsent(file.name, file)
                }
            } catch (e: Exception) {
                Log.w("WebDAV listAll skip $dir: $e", e)
            }
        }
        return result.values.toList()
    }

    /** Result of a connection test: HTTP code (0 when no response) and detail. */
    data class ConnectionResult(val success: Boolean, val code: Int, val detail: String)

    /** Verify credentials / connectivity against the actual backup directory. */
    fun checkConnection(): Boolean = checkConnectionDetailed().success

    /**
     * Connectivity test with details so the UI can surface the HTTP error code.
     *
     * Probes the real backup directory (UPLOAD_DIR) rather than the server root:
     * many providers (e.g. jianguoyun) answer 2xx on "/" even when the configured
     * base path is wrong (e.g. missing "/dav/"), which would falsely report
     * success while actual backups fail. PROPFIND on the backup directory returns
     * the true result (207 when reachable, e.g. 410/404 when the path is wrong).
     *
     * A 2xx response means success; otherwise the HTTP status code is returned.
     * Network/parse failures return code 0 with the exception message.
     */
    fun checkConnectionDetailed(): ConnectionResult {
        return try {
            val body = "".toRequestBody("application/xml; charset=utf-8".toMediaType())
            val req = request(UPLOAD_DIR, "PROPFIND", body)
                .header("Depth", "0")
                .build()
            client.newCall(req).execute().use { response ->
                val code = response.code
                when {
                    code in 200..299 -> ConnectionResult(true, code, "HTTP $code")
                    // 404/409: directory not created yet. Try to create it, just
                    // like a real backup does, so a fresh-but-correct config passes.
                    code == 404 || code == 409 -> {
                        val mkcol = client.newCall(request(UPLOAD_DIR, "MKCOL").build()).execute()
                        mkcol.use {
                            val mkCode = it.code
                            val ok = mkCode == 201 || mkCode == 200 || mkCode == 207 || mkCode == 405
                            ConnectionResult(ok, mkCode, "HTTP $mkCode")
                        }
                    }
                    // 410 Gone / 401 / 403 / 5xx etc.: real failure, surface the code.
                    else -> ConnectionResult(false, code, "HTTP $code")
                }
            }
        } catch (e: Exception) {
            Log.w("WebDAV check connection failed: $e", e)
            ConnectionResult(false, 0, e.message ?: e.javaClass.simpleName)
        }
    }

    private fun parsePropfind(xml: String, dirLabel: String): List<RemoteFile> {
        val result = mutableListOf<RemoteFile>()
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        // Harden XML parsing where supported. Android's built-in parser does not
        // implement this feature and throws ParserConfigurationException, which
        // would otherwise break every PROPFIND listing. Ignore it on those devices.
        try {
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        } catch (e: Exception) {
            Log.d("WebDAV XML hardening not supported: $e")
        }
        val doc = factory.newDocumentBuilder()
            .parse(xml.byteInputStream(StandardCharsets.UTF_8))
        val responses = doc.getElementsByTagNameNS("DAV:", "response")

        for (i in 0 until responses.length) {
            val response = responses.item(i)
            var href = ""
            var size = 0L
            var modified = ""
            // href is a direct child of response.
            val children = response.childNodes
            for (j in 0 until children.length) {
                val node = children.item(j)
                if (node is org.w3c.dom.Element && node.localName == "href") {
                    href = node.textContent
                }
            }
            // WebDAV properties live in response/propstat/prop, i.e. nested two
            // levels down. Scanning only direct children always yielded size=0
            // and empty modified. Match by localName across ALL descendants so
            // namespace-prefix differences between servers don't matter. Some
            // servers send several propstat blocks (200 + 404), so pick the
            // first non-empty value.
            val descendants = (response as org.w3c.dom.Element).getElementsByTagName("*")
            for (k in 0 until descendants.length) {
                val node = descendants.item(k)
                if (node !is org.w3c.dom.Element) continue
                when (node.localName ?: node.nodeName) {
                    "getcontentlength" -> {
                        if (size == 0L) size = safeSize(node.textContent)
                    }
                    "getlastmodified" -> {
                        if (modified.isBlank()) {
                            modified = node.textContent?.trim().orEmpty()
                        }
                    }
                }
            }
            if (href.isBlank()) continue
            val decoded = try {
                URLDecoder.decode(href, "UTF-8")
            } catch (e: Exception) {
                href
            }
            val name = decoded.trim().substringAfterLast('/')
            if (name.isBlank()) continue
            if (!name.endsWith(BackupManager.BACKUP_EXTENSION)) continue
            result.add(RemoteFile(name, size, modified, dirLabel))
        }
        return result
    }

    private fun safeSize(text: String): Long = try {
        text.trim().toLong()
    } catch (e: Exception) {
        0L
    }

    companion object {
        /** CMFA's own directory (kept for backwards compatibility / reading old backups). */
        const val WEBDAV_DIR = "/clash-backups"
        /** clash-verge-rev directories (upload here so Verge can see our backups). */
        const val VERGE_DIR = "clash-verge-rev-backup"
        const val VERGE_DEV_DIR = "clash-verge-rev-backup-dev"

        /** Upload target: the Verge directory. */
        const val UPLOAD_DIR = "/$VERGE_DIR"

        val ALL_BACKUP_DIRS = listOf(VERGE_DIR, VERGE_DEV_DIR, WEBDAV_DIR.trim('/'))

        fun isConfigured(url: String, username: String, password: String): Boolean =
            url.isNotBlank() && username.isNotBlank() && password.isNotBlank()
    }
}
