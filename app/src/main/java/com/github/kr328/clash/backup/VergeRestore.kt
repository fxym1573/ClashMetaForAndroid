package com.github.kr328.clash.backup

import android.content.Context
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.service.model.Profile
import com.github.kr328.clash.util.withProfile
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

/**
 * Imports Clash configs from a clash-verge-rev formatted backup into CMFA.
 *
 * Each complete Verge config is created via the service's create/commit
 * pipeline. remote profiles keep their Url + subscription url (so they remain
 * updatable), local ones become File profiles. The saved config content is
 * used offline; no preferences or databases are overwritten. Enhancement
 * fragments are skipped by [VergeCompat.extractVergeProfiles]. This only
 * restores Clash configs, matching the user's choice.
 */
object VergeRestore {
    data class Result(val imported: Int)

    suspend fun importVergeConfigs(context: Context, archive: File): Result {
        val profiles = ZipFile(archive).use { VergeCompat.extractVergeProfiles(it) }

        // Remove leftovers from any previous Verge import so re-restoring is idempotent:
        // unsaved profiles, random-uid-named profiles, and any existing profile whose
        // name matches one we are about to import.
        cleanupPreviousVergeProfiles(profiles.map { it.name }.toSet())

        var count = 0
        var currentUuid: UUID? = null

        for (profile in profiles) {
            try {
                // Use Verge's friendly name and url (e.g. "泡泡Dog" + subscription url),
                // not the random file uid. remote profiles keep their Url type so the
                // subscription can be updated later; local ones stay File type.
                val type = if (profile.url.isNotBlank()) Profile.Type.Url else Profile.Type.File
                val uuid: UUID = withProfile { create(type, profile.name, profile.url) }

                // service and app share filesDir, so write the pending config directly.
                // ProfileProcessor detects this non-empty config and skips the forced
                // network fetch, so restore works with the saved content offline.
                val pendingDir = File(context.filesDir, "pending/$uuid")
                pendingDir.mkdirs()
                File(pendingDir, "config.yaml").writeText(profile.content, Charsets.UTF_8)

                withProfile { commit(uuid) }
                count++
                Log.i("Verge config imported: ${profile.name} ($type) -> $uuid")
                if (profile.current) currentUuid = uuid
            } catch (e: Exception) {
                Log.w("Import Verge config ${profile.name} failed: $e", e)
            }
        }

        // Activate the config that was current in Verge so it is usable right away.
        if (currentUuid != null) {
            try {
                val active = withProfile { queryAll() }.firstOrNull { it.uuid == currentUuid }
                if (active != null) {
                    withProfile { setActive(active) }
                    Log.i("Verge current profile activated: ${active.name}")
                }
            } catch (e: Exception) {
                Log.w("Activate Verge current profile failed: $e", e)
            }
        }

        return Result(count)
    }

    /**
     * Delete leftovers from previous Verge imports so re-restoring stays idempotent:
     * pending profiles, random-uid-named files from the old broken importer, and any
     * existing profile whose name matches one in this backup.
     */
    private suspend fun cleanupPreviousVergeProfiles(incomingNames: Set<String>) {
        val uidLikeName = Regex("^[A-Za-z0-9]{6,16}$")
        try {
            val stale = withProfile { queryAll() }.filter {
                it.pending ||
                    (it.type == Profile.Type.File && it.source.isEmpty() && uidLikeName.matches(it.name)) ||
                    it.name in incomingNames
            }
            for (profile in stale) {
                try {
                    withProfile { delete(profile.uuid) }
                    Log.i("Removed stale profile: ${profile.name}")
                } catch (e: Exception) {
                    Log.w("Remove stale profile ${profile.name} failed: $e", e)
                }
            }
        } catch (e: Exception) {
            Log.w("Cleanup stale profiles failed: $e", e)
        }
    }
}
