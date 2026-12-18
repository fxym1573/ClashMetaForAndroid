package com.github.kr328.clash

import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.doOnTextChanged
import com.github.kr328.clash.backup.BackupManager
import com.github.kr328.clash.backup.WebDavClient
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.design.BackupSettingsDesign
import com.github.kr328.clash.design.R as DesignR
import com.github.kr328.clash.design.databinding.DialogWebdavBinding
import com.github.kr328.clash.design.store.BackupStore
import com.github.kr328.clash.design.ui.ToastDuration
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.io.File

class BackupSettingsActivity : BaseActivity<BackupSettingsDesign>() {
    private lateinit var store: BackupStore

    override suspend fun main() {
        store = BackupStore(this)

        val design = BackupSettingsDesign(this)
        setContentDesign(design)

        while (isActive) {
            select<Unit> {
                events.onReceive { /* no-op */ }
                design.requests.onReceive { request ->
                    when (request) {
                        BackupSettingsDesign.Request.CreateLocalBackup ->
                            createLocalBackup(design)

                        BackupSettingsDesign.Request.ViewLocalHistory ->
                            startHistory("local")

                        BackupSettingsDesign.Request.ImportBackup ->
                            importBackup(design)

                        BackupSettingsDesign.Request.CreateWebdavBackup ->
                            createWebdavBackup(design)

                        BackupSettingsDesign.Request.ViewWebdavHistory ->
                            startHistory("webdav")

                        BackupSettingsDesign.Request.ConfigureWebdav ->
                            showWebdavDialog(design)
                    }
                }
            }
        }
    }

    private suspend fun createLocalBackup(design: BackupSettingsDesign) {
        val result = withContext(Dispatchers.IO) {
            try {
                BackupManager.createBackup(this@BackupSettingsActivity)
            } catch (e: Exception) {
                Log.w("Local backup failed: $e", e)
                null
            }
        }
        design.showToast(
            if (result != null) DesignR.string.backup_create_success
            else DesignR.string.backup_create_failed,
            ToastDuration.Short
        )
    }

    private suspend fun importBackup(design: BackupSettingsDesign) {
        val getContent = ActivityResultContracts.GetContent()
        val uri: Uri? = startActivityForResult(getContent, "application/zip")
        if (uri == null) return

        val result = withContext(Dispatchers.IO) {
            try {
                BackupManager.importBackup(this@BackupSettingsActivity, uri)
            } catch (e: Exception) {
                Log.w("Import backup failed: $e", e)
                null
            }
        }
        design.showToast(
            if (result != null) DesignR.string.backup_import_success
            else DesignR.string.backup_import_failed,
            ToastDuration.Short
        )
        if (result != null) {
            // refresh the screen to update local backup count
            recreate()
        }
    }

    private suspend fun createWebdavBackup(design: BackupSettingsDesign) {
        if (!WebDavClient.isConfigured(store.webdavUrl, store.webdavUsername, store.webdavPassword)) {
            design.showToast(DesignR.string.backup_webdav_not_configured, ToastDuration.Short)
            return
        }

        val ok = withContext(Dispatchers.IO) {
            try {
                val filename = BackupManager.createBackup(this@BackupSettingsActivity)
                val client = WebDavClient(store.webdavUrl, store.webdavUsername, store.webdavPassword)
                if (!client.ensureDirectory(WebDavClient.UPLOAD_DIR)) {
                    throw Exception("Cannot access WebDAV directory")
                }
                val file = File(BackupManager.backupsDir(this@BackupSettingsActivity), filename)
                // Upload to the Verge-visible directory so clash-verge-rev can restore it.
                client.upload("${WebDavClient.UPLOAD_DIR}/$filename", file)
            } catch (e: Exception) {
                Log.w("WebDAV backup failed: $e", e)
                false
            }
        }
        design.showToast(
            if (ok) DesignR.string.backup_create_success
            else DesignR.string.backup_create_failed,
            ToastDuration.Short
        )
    }

    /**
     * Show an in-place WebDAV settings dialog (title + URL / username / password
     * fields + Backup/Save / Test / Close buttons), matching the reference UI.
     *
     * The primary button mirrors user intent: while any field differs from the
     * saved value it becomes "Save" (persist only); once unchanged it becomes
     * "Backup" (persist then upload a backup). Test connection surfaces the
     * HTTP error code on failure.
     */
    private fun showWebdavDialog(design: BackupSettingsDesign) {
        val binding = DialogWebdavBinding.inflate(layoutInflater, null, false)
        binding.webdavUrl.setText(store.webdavUrl)
        binding.webdavUsername.setText(store.webdavUsername)
        binding.webdavPassword.setText(store.webdavPassword)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(DesignR.string.backup_webdav_dialog_title)
            .setView(binding.root)
            .setCancelable(true)
            .create()

        fun currentUrl() = binding.webdavUrl.text?.toString()?.trim().orEmpty()
        fun currentUsername() = binding.webdavUsername.text?.toString()?.trim().orEmpty()
        fun currentPassword() = binding.webdavPassword.text?.toString().orEmpty()

        // Dirty = any field differs from what is currently persisted.
        fun isDirty(): Boolean =
            currentUrl() != store.webdavUrl ||
                currentUsername() != store.webdavUsername ||
                currentPassword() != store.webdavPassword

        fun updatePrimaryButton() {
            binding.webdavBackup.setText(
                if (isDirty()) DesignR.string.backup_webdav_save
                else DesignR.string.backup_now
            )
        }

        fun persist(): Boolean {
            val url = currentUrl()
            val username = currentUsername()
            val password = currentPassword()
            store.webdavUrl = url
            store.webdavUsername = username
            store.webdavPassword = password
            return WebDavClient.isConfigured(url, username, password)
        }

        // Track edits so the primary button flips between Save and Backup.
        listOf(binding.webdavUrl, binding.webdavUsername, binding.webdavPassword)
            .forEach { field ->
                field.doOnTextChanged { _, _, _, _ -> updatePrimaryButton() }
            }
        updatePrimaryButton()

        binding.webdavBackup.setOnClickListener {
            val wasDirty = isDirty()
            if (!persist()) {
                launch {
                    design.showToast(DesignR.string.backup_webdav_not_configured, ToastDuration.Short)
                }
                return@setOnClickListener
            }
            if (wasDirty) {
                // Save-only: just persist and refresh the button state.
                updatePrimaryButton()
                launch {
                    design.showToast(DesignR.string.backup_webdav_saved, ToastDuration.Short)
                }
            } else {
                // Nothing changed: run a backup with the saved config.
                dialog.dismiss()
                launch { createWebdavBackup(design) }
            }
        }

        binding.webdavRefresh.setOnClickListener {
            // Test uses whatever is typed, but does not implicitly save it.
            val url = currentUrl()
            val username = currentUsername()
            val password = currentPassword()
            if (!WebDavClient.isConfigured(url, username, password)) {
                launch {
                    design.showToast(DesignR.string.backup_webdav_not_configured, ToastDuration.Short)
                }
                return@setOnClickListener
            }
            launch {
                val result = withContext(Dispatchers.IO) {
                    WebDavClient(url, username, password).checkConnectionDetailed()
                }
                val message = if (result.success) {
                    getString(DesignR.string.backup_webdav_connect_success)
                } else {
                    getString(DesignR.string.backup_webdav_connect_failed_code, result.detail)
                }
                design.showToast(message, ToastDuration.Long)
            }
        }

        binding.webdavClose.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun startHistory(source: String) {
        startActivity(
            Intent(this, BackupHistoryActivity::class.java)
                .putExtra(BackupHistoryActivity.EXTRA_SOURCE, source)
        )
    }

}
