package com.github.kr328.clash

import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.design.MetaFeatureSettingsDesign
import com.github.kr328.clash.design.util.GeoVersionStore
import com.github.kr328.clash.util.clashDir
import com.github.kr328.clash.util.withClash
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import com.github.kr328.clash.design.R


class MetaFeatureSettingsActivity : BaseActivity<MetaFeatureSettingsDesign>() {
    override suspend fun main() {
        val configuration = withClash { queryOverride(Clash.OverrideSlot.Persist) }

        defer {
            withClash {
                patchOverride(Clash.OverrideSlot.Persist, configuration)
            }
        }

        val design = MetaFeatureSettingsDesign(
            this,
            configuration
        )

        setContentDesign(design)

        while (isActive) {
            select<Unit> {
                events.onReceive {

                }
                design.requests.onReceive {
                    when (it) {
                        MetaFeatureSettingsDesign.Request.ResetOverride -> {
                            if (design.requestResetConfirm()) {
                                defer {
                                    withClash {
                                        clearOverride(Clash.OverrideSlot.Persist)
                                    }
                                }
                                finish()
                            }
                        }
                        MetaFeatureSettingsDesign.Request.ImportGeoIp -> {
                            val uri = startActivityForResult(
                                ActivityResultContracts.GetContent(),
                                "*/*")
                            importGeoFile(uri, MetaFeatureSettingsDesign.Request.ImportGeoIp)
                        }
                        MetaFeatureSettingsDesign.Request.ImportGeoSite -> {
                            val uri = startActivityForResult(
                                ActivityResultContracts.GetContent(),
                                "*/*")
                            importGeoFile(uri, MetaFeatureSettingsDesign.Request.ImportGeoSite)
                        }
                        MetaFeatureSettingsDesign.Request.ImportCountry -> {
                            val uri = startActivityForResult(
                                ActivityResultContracts.GetContent(),
                                "*/*")
                            importGeoFile(uri, MetaFeatureSettingsDesign.Request.ImportCountry)
                        }
                        MetaFeatureSettingsDesign.Request.ImportASN -> {
                            val uri = startActivityForResult(
                                ActivityResultContracts.GetContent(),
                                "*/*")
                            importGeoFile(uri, MetaFeatureSettingsDesign.Request.ImportASN)
                        }
                        is MetaFeatureSettingsDesign.Request.UpdateGeo -> {
                            updateGeoDatabase(it.key, it.url, it.displayName)
                        }
                    }
                }
            }
        }
    }

    /** Map a database key to the file name the kernel actually loads. */
    private fun geoTargetFile(key: String): File? {
        val name = when (key) {
            "geoip" -> "geoip.metadb"
            "geosite" -> "geosite.dat"
            "asn" -> "ASN.mmdb"
            "country" -> "country.mmdb"
            else -> return null
        }
        return File(clashDir, name)
    }

    private suspend fun updateGeoDatabase(key: String, url: String, displayName: String) {
        val target = geoTargetFile(key)
        if (target == null) {
            Toast.makeText(this, getString(R.string.geo_update_failed, displayName, "unknown database"),
                Toast.LENGTH_LONG).show()
            return
        }

        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.geo_update_downloading, displayName))
            .setView(bar)
            .setCancelable(false)
            .show()

        val cachedEtag = GeoVersionStore.getEtag(this, key)
        val result = runCatching {
            GeoDatabaseUpdater.update(url, target, onProgress = { p ->
                bar.post {
                    if (p.percent >= 0) {
                        bar.isIndeterminate = false
                        bar.max = 100
                        bar.progress = p.percent
                    }
                }
            }, cachedEtag = cachedEtag)
        }
        dialog.dismiss()

        result.onSuccess { update ->
            // Remember the chosen source so the next dialog / auto update can
            // default to it. Falls back to the built-in URL when none is set.
            GeoVersionStore.putUrl(this@MetaFeatureSettingsActivity, key, url)

            if (update.notModified) {
                // HTTP 304: remote content is unchanged. Don't touch the file,
                // the update time, or offer a restart (OpenClash behaviour).
                Toast.makeText(this, getString(R.string.geo_update_not_modified, displayName),
                    Toast.LENGTH_LONG).show()
                return@onSuccess
            }

            // HTTP 200: remember the ETag for next time's conditional request
            // and the local download time (shown when no upstream version exists).
            GeoVersionStore.saveDownloadMeta(
                this@MetaFeatureSettingsActivity, key, update.etag, GeoDatabaseVersion.nowTime())

            // Best-effort upstream version. Only sources that publish a real
            // version (alecthw) get one; others fall back to the local time above.
            val versionUrl = GeoDatabaseVersion.resolveVersionUrl(url)
            val version = versionUrl?.let { GeoDatabaseVersion.fetch(it) }
            if (!version.isNullOrBlank()) {
                GeoVersionStore.putVersion(this@MetaFeatureSettingsActivity, key, version)
            } else {
                // Clear a stale upstream version left from a previously used
                // source so the card shows the local time instead.
                GeoVersionStore.clearVersion(this@MetaFeatureSettingsActivity, key)
            }

            Toast.makeText(this, getString(R.string.geo_update_success, displayName),
                Toast.LENGTH_LONG).show()
            MaterialAlertDialogBuilder(this)
                .setTitle(displayName)
                .setMessage(R.string.geo_update_restart_hint)
                .setPositiveButton(R.string.geo_update_restart_now) { _, _ -> restartApp() }
                .setNegativeButton(R.string.geo_update_restart_later, null)
                .show()
        }.onFailure { e ->
            Toast.makeText(this,
                getString(R.string.geo_update_failed, displayName, e.message ?: "unknown error"),
                Toast.LENGTH_LONG).show()
        }
    }

    private fun restartApp() {
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return
        val mainIntent = Intent.makeRestartActivityTask(intent.component)
        startActivity(mainIntent)
        Runtime.getRuntime().exit(0)
    }

    private val validDatabaseExtensions = listOf(
        ".metadb", ".db", ".dat", ".mmdb"
    )

    private suspend fun importGeoFile(uri: Uri?, importType: MetaFeatureSettingsDesign.Request) {
        val cursor: Cursor? = uri?.let {
            contentResolver.query(it, null, null, null, null, null)
        }
        cursor?.use {
            if (it.moveToFirst()) {
                val columnIndex = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val displayName: String =
                    if (columnIndex != -1) it.getString(columnIndex) else "";
                val ext = "." + displayName.substringAfterLast(".")

                if (!validDatabaseExtensions.contains(ext)) {
                    MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.geofile_unknown_db_format)
                        .setMessage(getString(R.string.geofile_unknown_db_format_message,
                            validDatabaseExtensions.joinToString("/")))
                        .setPositiveButton("OK") { _, _ -> }
                        .show()
                    return
                }
                val outputFileName = when (importType) {
                    MetaFeatureSettingsDesign.Request.ImportGeoIp ->
                        "geoip$ext"
                    MetaFeatureSettingsDesign.Request.ImportGeoSite ->
                        "geosite$ext"
                    MetaFeatureSettingsDesign.Request.ImportCountry ->
                        "country$ext"
                    MetaFeatureSettingsDesign.Request.ImportASN ->
                        "ASN$ext"
                    else -> ""
                }

                withContext(Dispatchers.IO) {
                    val outputFile = File(clashDir, outputFileName);
                    contentResolver.openInputStream(uri).use { ins ->
                        FileOutputStream(outputFile).use { outs ->
                            ins?.copyTo(outs)
                        }
                    }
                }
                // A locally imported file has no tracked upstream version.
                val dbKey = when (importType) {
                    MetaFeatureSettingsDesign.Request.ImportGeoIp -> "geoip"
                    MetaFeatureSettingsDesign.Request.ImportGeoSite -> "geosite"
                    MetaFeatureSettingsDesign.Request.ImportCountry -> "country"
                    MetaFeatureSettingsDesign.Request.ImportASN -> "asn"
                    else -> null
                }
                if (dbKey != null) GeoVersionStore.remove(this@MetaFeatureSettingsActivity, dbKey)
                Toast.makeText(this, getString(R.string.geofile_imported, displayName),
                    Toast.LENGTH_LONG).show()
                return
            }
        }
        Toast.makeText(this, R.string.geofile_import_failed, Toast.LENGTH_LONG).show()
    }
}