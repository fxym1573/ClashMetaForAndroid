package com.github.kr328.clash

import com.github.kr328.clash.common.log.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Resolves the upstream release version for a Geo database when the source
 * actually publishes one. Currently only alecthw/mmdb_china_ip_list carries
 * a plain-text `version` file (e.g. "202612180638") on its `release` branch.
 *
 * Sources without a version file (Hackl0us, Loyalsoldier, xishang, custom)
 * return null here; the UI then shows the local download time instead — the
 * same "current version = last update time" approach OpenClash uses.
 *
 * Also formats that local update time stored after a successful download.
 */
object GeoDatabaseVersion {
    private const val TAG = "GeoDatabaseVersion"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /** jsdelivr style: https://<cdn>/gh/alecthw/mmdb_china_ip_list@<ref>/<path> */
    private val jsdelivrAlecthw = Regex(
        """(https?://[^/]+/gh/alecthw/mmdb_china_ip_list@[^/]+)/"""
    )

    /** raw.githubusercontent style: https://raw.githubusercontent.com/alecthw/mmdb_china_ip_list/<ref>/<path> */
    private val rawAlecthw = Regex(
        """(https?://raw\.githubusercontent\.com/alecthw/mmdb_china_ip_list/[^/]+)/"""
    )

    /** Local download date shown on the cards (date only, no time). */
    fun nowTime(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

    /**
     * Return the URL of the upstream `version` file for [dbUrl], or null when
     * the source publishes no version (caller falls back to local update time).
     */
    fun resolveVersionUrl(dbUrl: String): String? {
        jsdelivrAlecthw.find(dbUrl)?.let { return "${it.groupValues[1]}/version" }
        rawAlecthw.find(dbUrl)?.let { return "${it.groupValues[1]}/version" }
        return null
    }

    /**
     * Download [versionUrl] and return the trimmed version string, or null on
     * any failure so version lookup can never break the database update.
     */
    suspend fun fetch(versionUrl: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(versionUrl).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val body = response.body?.string()?.trim()
                if (body.isNullOrBlank() || body.length > 64) {
                    throw IOException("Unexpected version content")
                }
                if (body.contains("<!doctype", ignoreCase = true) ||
                    body.contains("<html", ignoreCase = true)
                ) {
                    throw IOException("Server returned an HTML page")
                }
                Log.i("$TAG: version = $body")
                body
            }
        }.getOrElse { e ->
            Log.w("$TAG: failed to fetch version from $versionUrl: ${e.message}")
            null
        }
    }
}
