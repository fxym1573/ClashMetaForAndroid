package com.github.kr328.clash.backup

import android.content.Context
import com.github.kr328.clash.common.log.Log
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Compatibility bridge between the CMFA backup format and clash-verge-rev's
 * backup format, so both apps can share one WebDAV repository.
 *
 * Verge backup zip layout:
 *   config.yaml        - active Clash config (mihomo yaml)
 *   profiles.yaml      - metadata: current + items[] (uid/type/name/file/url)
 *   profiles/<file>    - each profile's config body
 *   verge.yaml         - verge settings (webdav creds stripped)
 *
 * CMFA native layout:
 *   shared_prefs/, databases/, files/imported/<uuid>/config.yaml, ...
 *
 * A CMFA backup carries BOTH layouts. When restoring a Verge archive, only
 * complete Clash configs are imported: Verge enhancement fragments
 * (merge/script/rules/proxies/groups) are templates, not valid standalone
 * configs, so importing them leaves broken "unsaved" profiles.
 */
object VergeCompat {
    enum class Format { CMFA, VERGE, UNKNOWN }

    /**
     * Top-level entries that exist only for clash-verge-rev compatibility.
     * A CMFA backup embeds them alongside its native entries so Verge can
     * restore from the same archive; a native restore must skip them.
     */
    fun isVergeOnlyEntry(name: String): Boolean =
        name == "config.yaml" || name == "profiles.yaml" || name == "verge.yaml" ||
            name.startsWith("profiles/")

    data class VergeProfile(
        val name: String,
        val content: String,
        val uid: String = "",
        val url: String = "",
        val current: Boolean = false,
    )

    private data class Meta(
        val uid: String,
        val type: String,
        val name: String,
        val file: String,
        val url: String,
    )

    /** Detect archive format by its entry names. */
    fun detectFormat(zip: ZipFile): Format {
        val names = zip.entries().asSequence().map { it.name }.toList()
        // CMFA native markers take priority (our own backups also carry Verge entries).
        if (names.any {
                it.startsWith("files/imported/") || it.startsWith("shared_prefs/") || it.startsWith("databases/")
            }) {
            return Format.CMFA
        }
        if (names.any { it == "config.yaml" || it == "profiles.yaml" || it.startsWith("profiles/") }) {
            return Format.VERGE
        }
        return Format.UNKNOWN
    }

    /**
     * Build Verge-format entries (entry name -> file content) from CMFA data.
     * Reads every imported profile's config.yaml plus the active profile uuid.
     */
    fun buildVergeEntries(context: Context): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        val importedDir = File(context.filesDir, "imported")

        val configs = importedDir.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { dir ->
                val config = File(dir, "config.yaml")
                if (config.exists()) {
                    try {
                        dir.name to config.readText(Charsets.UTF_8)
                    } catch (e: Exception) {
                        Log.w("Read imported config ${dir.name} failed: $e", e)
                        null
                    }
                } else null
            }
            .orEmpty()

        if (configs.isEmpty()) return result

        val activeUuid = readActiveProfileUuid(context)
        val current = activeUuid?.takeIf { uuid -> configs.any { it.first == uuid } }
            ?: configs.first().first

        // profiles/<name>.yaml — one entry per CMFA profile
        for ((uuid, content) in configs) {
            result["profiles/$uuid.yaml"] = content
        }

        // config.yaml — active config body
        result["config.yaml"] = configs.first { it.first == current }.second

        // profiles.yaml — Verge metadata ("type" is the field name Verge reads).
        val items = configs.joinToString("\n") { (uuid, _) ->
            "  - uid: $uuid\n    name: $uuid\n    file: $uuid.yaml\n    type: local"
        }
        result["profiles.yaml"] = "current: $current\nitems:\n$items\n"

        // verge.yaml — minimal valid Verge config; restore merges current WebDAV creds back.
        result["verge.yaml"] = "{}\n"

        return result
    }

    /**
     * Extract Clash configs from a Verge-formatted archive.
     *
     * Reads profiles.yaml so each config keeps its friendly name (e.g. "泡泡Dog")
     * and skips Verge enhancement fragments (merge/script/rules/proxies/groups),
     * which are partial templates and cannot be used as standalone configs.
     */
    fun extractVergeProfiles(zip: ZipFile): List<VergeProfile> {
        val entries = zip.entries().asSequence().toList()
        val byName = entries.associateBy { it.name }
        val (current, metas) = parseProfiles(zip, byName["profiles.yaml"])
        val result = mutableListOf<VergeProfile>()

        for (meta in metas) {
            // Only remote/local are complete Clash configs; the rest are enhancement templates.
            if (meta.type != "remote" && meta.type != "local") continue
            if (meta.name.isBlank() || meta.file.isBlank()) continue
            val entry = byName["profiles/${meta.file}"] ?: continue
            val content = readEntry(zip, entry)
            if (!isCompleteConfig(content)) continue
            result.add(VergeProfile(meta.name, content, meta.uid, meta.url, meta.uid == current))
        }

        // Fallback: no usable profiles.yaml metadata. Scan config bodies but still
        // filter out fragments by requiring proxies / proxy-groups / proxy-providers.
        if (result.isEmpty()) {
            for (entry in entries) {
                if (entry.isDirectory || !entry.name.startsWith("profiles/") || !entry.name.endsWith(".yaml")) continue
                val content = readEntry(zip, entry)
                if (!isCompleteConfig(content)) continue
                val file = entry.name.removePrefix("profiles/")
                val name = metas.firstOrNull { it.file == file }?.name?.takeIf { it.isNotBlank() }
                    ?: file.removeSuffix(".yaml")
                result.add(VergeProfile(name, content))
            }
        }

        // Last resort: import the active config.yaml as a single profile.
        if (result.isEmpty()) {
            byName["config.yaml"]?.let {
                val content = readEntry(zip, it)
                if (content.isNotBlank()) result.add(VergeProfile("Imported", content))
            }
        }

        Log.i("Verge configs extracted: ${result.size}")
        return result
    }

    /** Parse the simple profiles.yaml item list into metadata. */
    private fun parseProfiles(zip: ZipFile, entry: ZipEntry?): Pair<String, List<Meta>> {
        if (entry == null) return "" to emptyList()
        val text = readEntry(zip, entry)
        var current = ""
        val metas = mutableListOf<Meta>()
        var map: MutableMap<String, String>? = null

        fun flush() {
            val m = map ?: return
            val uid = m["uid"].orEmpty()
            if (uid.isNotBlank()) {
                val type = m["type"]?.takeIf { it.isNotBlank() } ?: m["itype"].orEmpty()
                metas.add(Meta(uid, type, m["name"].orEmpty(), m["file"].orEmpty(), m["url"].orEmpty()))
            }
            map = null
        }

        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            when {
                line.startsWith("current:") && map == null ->
                    current = unquote(line.substringAfter(":"))

                line.startsWith("- uid:") -> {
                    flush()
                    map = mutableMapOf("uid" to unquote(line.substringAfter(":")))
                }

                map == null -> continue

                // Skip nested list items (selected / extra) inside an item.
                line.startsWith("- ") -> continue

                else -> {
                    for (key in listOf("type", "itype", "name", "file", "url")) {
                        if (line.startsWith("$key:")) {
                            map!![key] = unquote(line.substringAfter(":"))
                            break
                        }
                    }
                }
            }
        }
        flush()
        return current to metas
    }

    private fun readEntry(zip: ZipFile, entry: ZipEntry): String =
        zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }

    private fun unquote(raw: String): String {
        var value = raw.trim()
        if (value.length >= 2 &&
            ((value.first() == '"' && value.last() == '"') || (value.first() == '\'' && value.last() == '\''))
        ) {
            value = value.substring(1, value.length - 1)
        }
        return if (value == "null" || value == "~") "" else value
    }

    private val completeConfigPattern =
        Regex("""(?m)^\s*(proxies|proxy-groups|proxy-providers)\s*:""")

    private fun isCompleteConfig(content: String): Boolean =
        content.isNotBlank() && completeConfigPattern.containsMatchIn(content)

    /** Read active_profile uuid from service.xml (SharedPreferences). */
    private fun readActiveProfileUuid(context: Context): String? = try {
        val prefs = File(context.filesDir.parentFile, "shared_prefs/service.xml")
        if (!prefs.exists()) null
        else {
            val text = prefs.readText(Charsets.UTF_8)
            val regex = Regex("""<string name="active_profile">([^<]+)</string>""")
            regex.find(text)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
        }
    } catch (e: Exception) {
        Log.w("Read active profile failed: $e", e)
        null
    }
}
