package com.github.kr328.clash

import android.os.Build
import com.github.kr328.clash.common.log.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Checks the fork's GitHub Releases for a newer app version.
 *
 * Uses the GitHub REST API (/releases/latest) which returns the latest
 * non-prerelease, non-draft release. The tag name is expected to be "vX.Y.Z"
 * as produced by the Build Release workflow.
 */
object UpdateChecker {
    private const val TAG = "UpdateChecker"
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/fxym1573/ClashMetaForAndroid/releases/latest"

    data class Result(
        val tag: String,
        val version: String,
        val url: String,
        val body: String,
        val changes: String,
        val downloadUrl: String,
        val downloadName: String,
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun checkLatest(): Result = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(LATEST_RELEASE_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "CMFA-UpdateChecker")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw Exception("HTTP ${response.code}")
            }
            val text = response.body?.string()
                ?: throw Exception("Empty response")
            val json = JSONObject(text)
            val tag = json.optString("tag_name").orEmpty()
            if (tag.isEmpty()) throw Exception("Missing tag_name")

            val rawBody = json.optString("body").orEmpty()
            val cleaned = cleanBody(rawBody)
            val changes = extractChanges(rawBody).ifBlank { cleaned }

            val apk = pickApk(json.optJSONArray("assets"))

            Result(
                tag = tag,
                version = tag.removePrefix("v").removePrefix("V"),
                url = json.optString("html_url").orEmpty(),
                body = cleaned,
                changes = changes,
                downloadUrl = apk?.first.orEmpty(),
                downloadName = apk?.second.orEmpty(),
            )
        }.also {
            Log.i("$TAG: latest=${it.tag}")
        }
    }

    /**
     * Compare two dotted numeric versions (e.g. 2.11.38 vs 2.11.39).
     * Returns true only when [remote] is strictly newer than [local].
     * Flavor suffixes appended to versionName (".Meta" / ".Alpha" / ".debug")
     * and pre-release tags ("-rc1") are ignored; equal versions return false.
     * If either version cannot be parsed, returns false to avoid false alarms.
     */
    fun isNewer(remote: String, local: String): Boolean {
        val r = parse(remote) ?: return false
        val l = parse(local) ?: return false
        for (i in 0 until maxOf(r.size, l.size)) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv > lv) return true
            if (rv < lv) return false
        }
        return false
    }

    /** Drop GitHub's auto-generated "**Full Changelog**: <url>" line(s). */
    private fun cleanBody(body: String): String {
        return body.lineSequence()
            .filterNot { it.trimStart().startsWith("**Full Changelog**") }
            .joinToString("\n")
            .trim()
    }

    /**
     * Pick up only the "What's Changed" / "发生了什么变化" section from the
     * release body, without the markdown heading and bullet markers.
     */
    private fun extractChanges(body: String): String {
        val result = mutableListOf<String>()
        var inSection = false

        for (rawLine in body.lineSequence()) {
            val line = rawLine.trim()
            if (line.startsWith("## ")) {
                if (inSection) break
                val heading = line.removePrefix("## ").trim()
                inSection = heading.equals("What's Changed", ignoreCase = true) ||
                        heading == "发生了什么变化"
                continue
            }
            if (!inSection || line.isEmpty()) continue

            val text = if (line.startsWith("* ")) line.removePrefix("* ").trim() else line
            // Keep only the change title. Drop the trailing author/link part,
            // e.g. "xxx，作者：@user，刊载于 https://..." or "xxx by @user in https://...".
            val title = text.substringBefore("作者：")
                .substringBefore(" by @")
                .trim()
                .trimEnd('，', ',')
            result.add("• $title")
        }

        return result.joinToString("\n").trim()
    }

    /**
     * Pick the release APK matching this device's ABI.
     * Order: exact ABI in SUPPORTED_ABIS -> universal fallback -> any meta APK.
     * Returns Pair(downloadUrl, fileName).
     */
    private fun pickApk(assets: org.json.JSONArray?): Pair<String, String>? {
        if (assets == null) return null
        val apks = mutableListOf<Pair<String, String>>()
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name").orEmpty()
            val url = asset.optString("browser_download_url").orEmpty()
            if (name.endsWith(".apk", ignoreCase = true) && url.isNotEmpty()) {
                apks.add(url to name)
            }
        }
        if (apks.isEmpty()) return null

        // Prefer an exact ABI match, following the device's supported ABI order.
        for (abi in Build.SUPPORTED_ABIS) {
            apks.firstOrNull { it.second.contains(abi, ignoreCase = true) }?.let { return it }
        }
        // Fall back to the universal build.
        apks.firstOrNull { it.second.contains("universal", ignoreCase = true) }?.let { return it }
        // Last resort: any meta APK (prefer non-v7a).
        return apks.firstOrNull { !it.second.contains("armeabi-v7a", ignoreCase = true) }
            ?: apks.first()
    }

    /**
     * Parse the leading numeric segments of a version string.
     *
     * Release tags are plain "2.11.38", but the installed app's versionName
     * carries a flavor suffix from build.gradle.kts (e.g. "2.11.38.Meta",
     * "2.11.38.Alpha", "2.11.38.Meta.debug"). Parsing stops at the first
     * non-numeric segment so both forms reduce to the same numeric core.
     */
    private fun parse(version: String): List<Int>? {
        val core = version.trim().substringBefore('-')
        if (core.isEmpty()) return null
        val parts = mutableListOf<Int>()
        for (segment in core.split('.')) {
            val number = segment.toIntOrNull() ?: break
            parts.add(number)
        }
        return if (parts.isEmpty()) null else parts
    }
}
