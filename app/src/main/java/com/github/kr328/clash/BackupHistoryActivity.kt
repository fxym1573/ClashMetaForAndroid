package com.github.kr328.clash

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import com.github.kr328.clash.backup.BackupManager
import com.github.kr328.clash.backup.VergeCompat
import com.github.kr328.clash.backup.VergeRestore
import com.github.kr328.clash.backup.WebDavClient
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.design.BackupHistoryDesign
import com.github.kr328.clash.design.R as DesignR
import com.github.kr328.clash.design.store.BackupStore
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.util.stopClashService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

class BackupHistoryActivity : BaseActivity<BackupHistoryDesign>() {
    companion object {
        const val EXTRA_SOURCE = "source" // "local" or "webdav"
    }

    override suspend fun main() {
        val sourceName = intent.getStringExtra(EXTRA_SOURCE) ?: "local"
        val source = if (sourceName == "webdav")
            BackupHistoryDesign.Source.WebDav
        else
            BackupHistoryDesign.Source.Local

        val store = BackupStore(this)

        // Load history off the main thread.
        val items = withContext(Dispatchers.IO) {
            loadItems(source, store)
        }

        val design = BackupHistoryDesign(this, source, items)
        setContentDesign(design)

        while (isActive) {
            select<Unit> {
                events.onReceive { /* ignore lifecycle events here */ }
                design.requests.onReceive { action ->
                    when (action.type) {
                        BackupHistoryDesign.ActionType.SwitchSource ->
                            reloadAndRender(design, action.source, store)
                        BackupHistoryDesign.ActionType.Refresh ->
                            reloadAndRender(design, action.source, store)
                        BackupHistoryDesign.ActionType.Restore ->
                            confirmRestore(design, action.source, store, action.id)
                        BackupHistoryDesign.ActionType.Delete ->
                            confirmDelete(design, action.source, store, action.id)
                        BackupHistoryDesign.ActionType.Export ->
                            exportBackup(action.id)
                    }
                }
            }
        }
    }

    /** Reload a source's items off-thread and hand them back to the design. */
    private suspend fun reloadAndRender(
        design: BackupHistoryDesign,
        source: BackupHistoryDesign.Source,
        store: BackupStore,
    ) {
        val items = withContext(Dispatchers.IO) { loadItems(source, store) }
        design.updateItems(source, items)
    }

    private fun loadItems(
        source: BackupHistoryDesign.Source,
        store: BackupStore,
    ): List<BackupHistoryDesign.Item> = try {
        when (source) {
            BackupHistoryDesign.Source.Local ->
                BackupManager.listBackups(this).map {
                    BackupHistoryDesign.Item(it.filename, it.displayName, it.timeMillis, it.sizeBytes)
                }
            BackupHistoryDesign.Source.WebDav -> {
                if (!WebDavClient.isConfigured(store.webdavUrl, store.webdavUsername, store.webdavPassword))
                    emptyList()
                else {
                    val client = WebDavClient(store.webdavUrl, store.webdavUsername, store.webdavPassword)
                    // Scan all known dirs (Verge + dev + CMFA) so both apps' backups show up.
                    client.listAll()
                        .map {
                            val time = parseHttpDate(it.modified, it.name)
                            BackupHistoryDesign.Item(it.name, it.name, time, it.size)
                        }
                        .sortedByDescending { it.timeMillis }
                }
            }
        }
    } catch (e: Exception) {
        Log.w("Load backup history failed: $e", e)
        emptyList()
    }

    private fun confirmRestore(
        design: BackupHistoryDesign,
        source: BackupHistoryDesign.Source,
        store: BackupStore,
        id: String,
    ) {
        AlertDialog.Builder(this)
            .setTitle(DesignR.string.backup_restore)
            .setMessage(DesignR.string.backup_restore_confirm)
            .setPositiveButton(DesignR.string.ok) { _, _ ->
                launch {
                    // Outcome: null = failed, true = full restore (needs restart),
                    // a positive int = number of Verge configs imported (no restart).
                    val outcome: Any? = withContext(Dispatchers.IO) {
                        try {
                            // Obtain the archive as a local file first.
                            val archive: File = when (source) {
                                BackupHistoryDesign.Source.Local ->
                                    BackupManager.getBackupFile(this@BackupHistoryActivity, id)
                                BackupHistoryDesign.Source.WebDav -> {
                                    val client = WebDavClient(store.webdavUrl, store.webdavUsername, store.webdavPassword)
                                    val found = client.listAll().firstOrNull { it.name == id }
                                        ?: throw Exception("Backup not found on WebDAV")
                                    val tmp = File(cacheDir, "restore-$id")
                                    if (!client.download("${found.dir}/$id", tmp))
                                        throw Exception("Download failed")
                                    tmp
                                }
                            }

                            val format = ZipFile(archive).use { VergeCompat.detectFormat(it) }
                            when (format) {
                                VergeCompat.Format.CMFA -> {
                                    BackupManager.restoreBackup(this@BackupHistoryActivity, archive.name)
                                    true
                                }
                                VergeCompat.Format.VERGE -> {
                                    val result = VergeRestore.importVergeConfigs(
                                        this@BackupHistoryActivity, archive
                                    )
                                    result.imported
                                }
                                VergeCompat.Format.UNKNOWN ->
                                    throw Exception("Unrecognized backup format")
                            }
                        } catch (e: Exception) {
                            Log.w("Restore failed: $e", e)
                            null
                        }
                    }

                    when (outcome) {
                        is Int -> {
                            design.showToast(
                                this@BackupHistoryActivity.getString(DesignR.string.backup_restore_verge_success, outcome),
                                ToastDuration.Long
                            )
                        }
                        true -> {
                            stopClashService()
                            design.showToast(DesignR.string.backup_restore_success, ToastDuration.Long)
                            restartApp()
                        }
                        else -> {
                            design.showToast(DesignR.string.backup_restore_failed, ToastDuration.Long)
                        }
                    }
                }
            }
            .setNegativeButton(DesignR.string.cancel, null)
            .show()
    }

    private fun confirmDelete(
        design: BackupHistoryDesign,
        source: BackupHistoryDesign.Source,
        store: BackupStore,
        id: String,
    ) {
        AlertDialog.Builder(this)
            .setTitle(DesignR.string.backup_delete)
            .setMessage(DesignR.string.backup_delete_confirm)
            .setPositiveButton(DesignR.string.ok) { _, _ ->
                launch {
                    val ok = withContext(Dispatchers.IO) {
                        try {
                            when (source) {
                                BackupHistoryDesign.Source.Local ->
                                    BackupManager.deleteBackup(this@BackupHistoryActivity, id)
                                BackupHistoryDesign.Source.WebDav -> {
                                    val client = WebDavClient(store.webdavUrl, store.webdavUsername, store.webdavPassword)
                                    val found = client.listAll().firstOrNull { it.name == id }
                                        ?: throw Exception("Backup not found on WebDAV")
                                    client.delete("${found.dir}/$id")
                                }
                            }
                            true
                        } catch (e: Exception) {
                            Log.w("Delete failed: $e", e)
                            false
                        }
                    }
                    design.showToast(
                        if (ok) DesignR.string.backup_delete_success else DesignR.string.backup_delete_failed,
                        ToastDuration.Short
                    )
                    if (ok) reloadAndRender(design, source, store)
                }
            }
            .setNegativeButton(DesignR.string.cancel, null)
            .show()
    }

    private fun exportBackup(filename: String) {
        val createDocument = ActivityResultContracts.CreateDocument("application/zip")
        launch {
            val uri: Uri? = startActivityForResult(createDocument, filename)
            if (uri == null) return@launch
            val ok = withContext(Dispatchers.IO) {
                try {
                    BackupManager.exportBackup(this@BackupHistoryActivity, filename, uri)
                    true
                } catch (e: Exception) {
                    Log.w("Export failed: $e", e)
                    false
                }
            }
            design?.showToast(
                if (ok) DesignR.string.backup_export_success else DesignR.string.backup_export_failed,
                ToastDuration.Short
            )
        }
    }

    /**
     * Resolve a backup's timestamp. Backup file names embed a local-time stamp
     * (cmfa-YYYY-MM-DD_HH-mm-ss.zip / windows-backup-YYYY-MM-DD_HH-MM-SS.zip),
     * so prefer that and parse it in the LOCAL timezone. Only fall back to the
     * WebDAV getlastmodified header (an HTTP date in GMT) when the name has no
     parseable timestamp.
     */
    private fun parseHttpDate(text: String, name: String): Long {
        // 1) Timestamp embedded in the file name (generated in local time).
        val stamp = Regex("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}")
            .find(name)?.value
        if (stamp != null) {
            try {
                val sdf = java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", java.util.Locale.US)
                sdf.timeZone = java.util.TimeZone.getDefault()
                sdf.isLenient = false
                return sdf.parse(stamp)?.time ?: 0L
            } catch (e: Exception) {
                // fall through to header-based parse
            }
        }
        // 2) WebDAV getlastmodified is an HTTPdate in GMT.
        if (text.isNotBlank()) {
            val formats = listOf(
                "EEE, dd MMM yyyy HH:mm:ss 'GMT'",
                "EEE, dd-MMM-yy HH:mm:ss 'GMT'",
                "yyyy-MM-dd'T'HH:mm:ss'Z'"
            )
            for (pattern in formats) {
                try {
                    val sdf = java.text.SimpleDateFormat(pattern, java.util.Locale.US)
                    sdf.timeZone = java.util.TimeZone.getTimeZone("GMT")
                    sdf.parse(text.trim())?.let { return it.time }
                } catch (e: Exception) {
                    // try next
                }
            }
        }
        return 0L
    }

    private fun restartApp() {
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return
        val mainIntent = Intent.makeRestartActivityTask(intent.component)
        startActivity(mainIntent)
        Runtime.getRuntime().exit(0)
    }
}
