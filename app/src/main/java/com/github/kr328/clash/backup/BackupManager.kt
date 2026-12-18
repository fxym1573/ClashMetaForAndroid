package com.github.kr328.clash.backup

import android.content.Context
import android.net.Uri
import com.github.kr328.clash.common.log.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Core backup/restore logic.
 *
 * A backup is a zip archive containing a snapshot of the app's private data
 * that matters for Clash configuration:
 *   - shared_prefs/            (all SharedPreferences)
 *   - databases/               (Room "profiles" + legacy "clash-config")
 *   - files/imported/          (imported profiles)
 *   - files/pending/           (pending profiles)
 *   - files/clash/             (override.json and other clash config, but NOT
 *                              mihomo GeoData caches such as *.mmdb / *.metadb /
 *                              *.dat / *.7z / cache.db — those are re-downloaded)
 *
 * Entries are stored with paths relative to the app data directory so that
 * restore can simply overwrite in place.
 */
object BackupManager {
    const val BACKUP_EXTENSION = ".zip"
    private const val DATE_FORMAT = "yyyy-MM-dd_HH-mm-ss"
    private const val PREFIX = "cmfa-"

    /** Directory where local backups are kept (inside app private filesDir). */
    fun backupsDir(context: Context): File =
        File(context.filesDir, "backups").apply { if (!exists()) mkdirs() }

    /** Relative paths (under filesDir / dataDir) included in a backup. */
    private data class Source(val relativePath: String, val fromFilesDir: Boolean)

    private val SOURCES = listOf(
        Source("shared_prefs", false),
        Source("databases", false),
        Source("files/imported", true),
        Source("files/pending", true),
        Source("files/clash", true),
    )

    data class BackupInfo(
        val filename: String,
        val displayName: String,
        val timeMillis: Long,
        val sizeBytes: Long,
    )

    /** Create a local backup, returning its filename. */
    fun createBackup(context: Context): String {
        val dataDir = context.filesDir.parentFile
            ?: throw IOException("Cannot resolve app data directory")

        val timestamp = SimpleDateFormat(DATE_FORMAT, Locale.US).format(Date())
        val filename = "$PREFIX$timestamp$BACKUP_EXTENSION"
        val outputFile = File(backupsDir(context), filename)

        ZipOutputStream(BufferedOutputStream(FileOutputStream(outputFile))).use { zip ->
            for (source in SOURCES) {
                val base = if (source.fromFilesDir)
                    File(context.filesDir, source.relativePath.removePrefix("files/"))
                else
                    File(dataDir, source.relativePath)

                if (!base.exists()) continue

                val entryRoot = source.relativePath + "/"
                if (base.isFile) {
                    zip.putNextEntry(ZipEntry(entryRoot.trimEnd('/')))
                    base.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                } else {
                    addDirectoryToZip(zip, base, entryRoot)
                }
            }

            // Cross-app compatibility: embed clash-verge-rev format entries so
            // Verge can restore the Clash configs from a CMFA backup.
            for ((entryName, content) in VergeCompat.buildVergeEntries(context)) {
                zip.putNextEntry(ZipEntry(entryName))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }

        Log.i("Backup created: $filename (${outputFile.length()} bytes)")
        return filename
    }

    /**
     * mihomo GeoData caches live under files/clash/ and are re-downloaded
     * automatically on startup. They are large (tens of MB) and contain no
     * user configuration, so exclude them from backups to keep archives small.
     */
    private val CACHE_EXTENSIONS = setOf("mmdb", "metadb", "dat", "7z", "db")

    private fun isSkippedCache(entryRoot: String, file: File): Boolean {
        // Only apply to files/clash/ — never to databases/ or imported/ profiles
        if (entryRoot != "files/clash/") return false
        val ext = file.name.substringAfterLast('.', "").lowercase(Locale.US)
        return ext in CACHE_EXTENSIONS
    }

    private fun addDirectoryToZip(zip: ZipOutputStream, dir: File, entryRoot: String) {
        val files = dir.walkTopDown()
            .filter { it.isFile && !isSkippedCache(entryRoot, it) }
            .toList()
        if (files.isEmpty()) {
            // preserve empty directory
            zip.putNextEntry(ZipEntry(entryRoot))
            zip.closeEntry()
            return
        }
        for (file in files) {
            val relative = file.relativeTo(dir).path.replace(File.separatorChar, '/')
            zip.putNextEntry(ZipEntry(entryRoot + relative))
            BufferedInputStream(FileInputStream(file)).use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }

    /** List local backups, newest first. */
    fun listBackups(context: Context): List<BackupInfo> {
        val parser = SimpleDateFormat(DATE_FORMAT, Locale.US)
        return backupsDir(context)
            .listFiles { f -> f.isFile && f.name.endsWith(BACKUP_EXTENSION) }
            .orEmpty()
            .map { file ->
                val namePart = file.name
                    .removePrefix(PREFIX)
                    .removeSuffix(BACKUP_EXTENSION)
                val time = try {
                    parser.parse(namePart)?.time ?: file.lastModified()
                } catch (e: Exception) {
                    file.lastModified()
                }
                BackupInfo(file.name, namePart, time, file.length())
            }
            .sortedByDescending { it.timeMillis }
    }

    fun getBackupFile(context: Context, filename: String): File =
        File(backupsDir(context), filename)

    /** Copy a backup from an external SAF Uri into the backups dir. Returns filename. */
    fun importBackup(context: Context, uri: Uri): String {
        val timestamp = SimpleDateFormat(DATE_FORMAT, Locale.US).format(Date())
        // Avoid collision by appending a suffix if needed
        var filename = "$PREFIX$timestamp$BACKUP_EXTENSION"
        var index = 1
        while (File(backupsDir(context), filename).exists()) {
            filename = "$PREFIX$timestamp-$index$BACKUP_EXTENSION"
            index++
        }
        val target = File(backupsDir(context), filename)

        context.contentResolver.openInputStream(uri).use { input ->
            if (input == null) throw IOException("Cannot open selected backup")
            FileOutputStream(target).use { output -> input.copyTo(output) }
        }

        if (!isZipFile(target)) {
            target.delete()
            throw IOException("Selected file is not a valid backup archive")
        }

        Log.i("Backup imported: $filename")
        return filename
    }

    /** Export a local backup to an external SAF Uri. */
    fun exportBackup(context: Context, filename: String, target: Uri) {
        val source = getBackupFile(context, filename)
        if (!source.exists()) throw IOException("Backup not found: $filename")

        context.contentResolver.openOutputStream(target).use { output ->
            if (output == null) throw IOException("Cannot open target for export")
            BufferedInputStream(FileInputStream(source)).use { it.copyTo(output) }
        }
    }

    fun deleteBackup(context: Context, filename: String): Boolean =
        getBackupFile(context, filename).delete()

    /**
     * Restore a backup. [archive] is the actual archive file: for local backups
     * it lives in backupsDir, while WebDAV backups are downloaded to cacheDir
     * under a temporary name — resolving by name here would fail for WebDAV.
     * Caller is responsible for stopping Clash service and restarting the app.
     */
    fun restoreBackup(context: Context, archive: File) {
        val dataDir = context.filesDir.parentFile
            ?: throw IOException("Cannot resolve app data directory")
        if (!archive.exists()) throw IOException("Backup not found: ${archive.name}")

        ZipFile(archive).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue

                // CMFA backups embed clash-verge-rev entries for cross-app
                // compatibility. They are not part of CMFA's native data
                // layout and must not be extracted into dataDir on restore.
                if (VergeCompat.isVergeOnlyEntry(entry.name)) continue

                val target = File(dataDir, entry.name)
                // Safety: ensure the resolved target stays inside dataDir
                if (!target.canonicalPath.startsWith(dataDir.canonicalPath)) {
                    throw IOException("Unsafe entry in backup: ${entry.name}")
                }
                target.parentFile?.mkdirs()
                if (target.exists()) target.delete()

                BufferedOutputStream(FileOutputStream(target)).use { out ->
                    zip.getInputStream(entry).use { it.copyTo(out) }
                }
            }
        }

        Log.i("Backup restored: ${archive.name}")
    }

    private fun isZipFile(file: File): Boolean = try {
        ZipFile(file).use { true }
    } catch (e: Exception) {
        false
    }
}
