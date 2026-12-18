package com.github.kr328.clash.design.util

import android.content.Context

/**
 * Per-database metadata for the Geo database cards. Three independent fields
 * are kept for each database key ("geoip" / "geosite" / "asn" / "country"):
 *
 * - version: the upstream release version, when the source publishes one
 *   (e.g. alecthw's `version` file). Displayed with priority.
 * - etag: the ETag of the last successful download, used as If-None-Match on
 *   the next update so an unchanged file is detected via HTTP 304.
 * - time: local date of the last successful download (yyyy-MM-dd),
 *   shown when the source has no upstream version (OpenClash-style display).
 * - url: the source URL last used for an online update, remembered so the app
 *   can periodically re-check it (app-managed auto update).
 *
 * SharedPreferences is used so the design module (which has no access to
 * clashDir) can read the display values directly.
 */
object GeoVersionStore {
    private const val PREF_NAME = "geo_database_versions"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun fieldKey(field: String, key: String) = "$field:$key"

    fun getVersion(context: Context, key: String): String? =
        prefs(context).getString(fieldKey("version", key), null)

    fun getEtag(context: Context, key: String): String? =
        prefs(context).getString(fieldKey("etag", key), null)

    fun getTime(context: Context, key: String): String? =
        prefs(context).getString(fieldKey("time", key), null)

    /** The source URL last used for an online update, or null if never set. */
    fun getUrl(context: Context, key: String): String? =
        prefs(context).getString(fieldKey("url", key), null)

    /** Remember which source URL this database is following for auto update. */
    fun putUrl(context: Context, key: String, url: String) {
        prefs(context).edit().putString(fieldKey("url", key), url).apply()
    }

    /** Persist ETag and local download time after a successful (HTTP 200) download. */
    fun saveDownloadMeta(context: Context, key: String, etag: String?, time: String) {
        prefs(context).edit().apply {
            if (etag.isNullOrBlank()) remove(fieldKey("etag", key))
            else putString(fieldKey("etag", key), etag)
            putString(fieldKey("time", key), time)
        }.apply()
    }

    fun putVersion(context: Context, key: String, version: String) {
        prefs(context).edit().putString(fieldKey("version", key), version).apply()
    }

    /** Remove the version only, keeping ETag/time needed for change detection. */
    fun clearVersion(context: Context, key: String) {
        prefs(context).edit().remove(fieldKey("version", key)).apply()
    }

    /** Clear every tracked field (database reset to bundled / local import). */
    fun remove(context: Context, key: String) {
        prefs(context).edit().apply {
            remove(fieldKey("version", key))
            remove(fieldKey("etag", key))
            remove(fieldKey("time", key))
            remove(fieldKey("url", key))
        }.apply()
    }
}
