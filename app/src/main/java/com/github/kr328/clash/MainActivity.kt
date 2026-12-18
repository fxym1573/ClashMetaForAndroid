package com.github.kr328.clash

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.common.util.ticker
import com.github.kr328.clash.design.MainDesign
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.util.startClashService
import com.github.kr328.clash.util.stopClashService
import com.github.kr328.clash.util.withClash
import com.github.kr328.clash.util.withProfile
import com.github.kr328.clash.core.bridge.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import com.github.kr328.clash.design.R as DesignR

class MainActivity : BaseActivity<MainDesign>() {
    override suspend fun main() {
        val design = MainDesign(this)

        setContentDesign(design)

        design.fetch()

        val ticker = ticker(TimeUnit.SECONDS.toMillis(1))

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    when (it) {
                        Event.ActivityStart,
                        Event.ServiceRecreated,
                        Event.ClashStop, Event.ClashStart,
                        Event.ProfileLoaded, Event.ProfileChanged -> design.fetch()
                        else -> Unit
                    }
                }
                design.requests.onReceive {
                    when (it) {
                        MainDesign.Request.ToggleStatus -> {
                            if (clashRunning)
                                stopClashService()
                            else
                                design.startClash()
                        }
                        MainDesign.Request.OpenProxy ->
                            startActivity(ProxyActivity::class.intent)
                        MainDesign.Request.OpenProfiles ->
                            startActivity(ProfilesActivity::class.intent)
                        MainDesign.Request.OpenProviders ->
                            startActivity(ProvidersActivity::class.intent)
                        MainDesign.Request.OpenLogs -> {
                            if (LogcatService.running) {
                                startActivity(LogcatActivity::class.intent)
                            } else {
                                startActivity(LogsActivity::class.intent)
                            }
                        }
                        MainDesign.Request.OpenBackup ->
                            startActivity(BackupSettingsActivity::class.intent)
                        MainDesign.Request.OpenSettings ->
                            startActivity(SettingsActivity::class.intent)
                        MainDesign.Request.OpenHelp ->
                            startActivity(HelpActivity::class.intent)
                        MainDesign.Request.OpenAbout ->
                            design.showAbout(queryAppVersionName()) {
                                launch { checkForUpdate() }
                            }
                    }
                }
                if (clashRunning) {
                    ticker.onReceive {
                        design.fetchTraffic()
                    }
                }
            }
        }
    }

    private suspend fun MainDesign.fetch() {
        setClashRunning(clashRunning)

        val state = withClash {
            queryTunnelState()
        }
        val providers = withClash {
            queryProviders()
        }

        setMode(state.mode)
        setHasProviders(providers.isNotEmpty())

        withProfile {
            setProfileName(queryActive()?.name)
        }
    }

    private suspend fun MainDesign.fetchTraffic() {
        withClash {
            setForwarded(queryTrafficTotal())
        }
    }

    private suspend fun MainDesign.startClash() {
        val active = withProfile { queryActive() }

        if (active == null || !active.imported) {
            showToast(DesignR.string.no_profile_selected, ToastDuration.Long) {
                setAction(DesignR.string.profiles) {
                    startActivity(ProfilesActivity::class.intent)
                }
            }

            return
        }

        val vpnRequest = startClashService()

        try {
            if (vpnRequest != null) {
                val result = startActivityForResult(
                    ActivityResultContracts.StartActivityForResult(),
                    vpnRequest
                )

                if (result.resultCode == RESULT_OK)
                    startClashService()
            }
        } catch (e: Exception) {
            design?.showToast(DesignR.string.unable_to_start_vpn, ToastDuration.Long)
        }
    }

    private suspend fun queryAppVersionName(): String {
        return withContext(Dispatchers.IO) {
            packageManager.getPackageInfo(packageName, 0).versionName + "\n" + Bridge.nativeCoreVersion().replace("_", "-")
        }
    }

    private suspend fun queryVersion(): String {
        return withContext(Dispatchers.IO) {
            packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        }
    }

    private suspend fun checkForUpdate() {
        design?.notifyChecking()
        try {
            val latest = UpdateChecker.checkLatest()
            val current = queryVersion()
            if (UpdateChecker.isNewer(latest.version, current)) {
                design?.showUpdateResult(
                    MainDesign.UpdateInfo(latest.version, latest.url, latest.changes),
                    current
                ) {
                    launch { downloadWithMirrorSelection(latest) }
                }
            } else {
                design?.showToast(DesignR.string.update_up_to_date, ToastDuration.Long)
            }
        } catch (e: Exception) {
            design?.showToast(
                getString(DesignR.string.update_check_failed, e.message ?: e.toString()),
                ToastDuration.Long
            )
        }
    }

    private fun openUrl(url: String) {
        if (url.isBlank()) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            launch { design?.showToast(DesignR.string.update_open_failed, ToastDuration.Long) }
        }
    }

    /**
     * 立即下载入口：先测速并选择下载线路（GitHub 直连 / 加速镜像），
     * 选中后把镜像前缀拼到 APK 地址前，再走下载 → 授权 → 安装流程。
     */
    private suspend fun downloadWithMirrorSelection(latest: UpdateChecker.Result) {
        if (latest.downloadUrl.isBlank()) {
            design?.showToast(getString(DesignR.string.download_failed, "No APK asset"), ToastDuration.Long)
            return
        }

        val mirror = design?.pickMirror { MirrorSelector.probeAll().map { it.url to it.latencyMs } }
        if (mirror == null) return // 用户取消

        val downloadUrl = MirrorSelector.buildUrl(mirror, latest.downloadUrl)
        downloadAndInstall(latest, downloadUrl)
    }

    private suspend fun downloadAndInstall(
        latest: UpdateChecker.Result,
        downloadUrl: String = latest.downloadUrl,
    ) {
        if (downloadUrl.isBlank()) {
            design?.showToast(getString(DesignR.string.download_failed, "No APK asset"), ToastDuration.Long)
            return
        }

        val cancelled = AtomicBoolean(false)
        design?.showDownload(latest.downloadName) { cancelled.set(true) }

        val uri: Uri? = try {
            ApkDownloader.download(
                context = this,
                url = downloadUrl,
                fileName = latest.downloadName,
                onProgress = { p -> design?.updateDownload(p.percent, p.downloaded, p.total) },
                isCancelled = { cancelled.get() },
            )
        } catch (e: CancellationException) {
            design?.dismissDownload()
            return
        } catch (e: Exception) {
            design?.dismissDownload()
            design?.showToast(
                getString(DesignR.string.download_failed, e.message ?: e.toString()),
                ToastDuration.Long,
            )
            return
        }

        design?.dismissDownload()
        if (uri == null) return

        design?.showToast(DesignR.string.download_success, ToastDuration.Short)

        // Need the "install unknown apps" permission on Android 8+.
        if (!ApkInstaller.canInstallUnknownApps(this)) {
            design?.showToast(DesignR.string.install_permission_required, ToastDuration.Long)
            try {
                startActivityForResult(
                    ActivityResultContracts.StartActivityForResult(),
                    ApkInstaller.unknownSourcesSettingsIntent(this),
                )
            } catch (e: Exception) {
                // Settings screen unavailable; continue to attempt the install anyway.
            }
            // After returning from Settings, if still not granted, stop here.
            if (!ApkInstaller.canInstallUnknownApps(this)) return
        }

        try {
            startActivity(ApkInstaller.installIntent(uri))
        } catch (e: Exception) {
            design?.showToast(
                getString(DesignR.string.download_failed, e.message ?: e.toString()),
                ToastDuration.Long,
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val requestPermissionLauncher =
                registerForActivityResult(RequestPermission()
                ) { isGranted: Boolean ->
                }
            if (ContextCompat.checkSelfPermission(
                    this,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED) {
                requestPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        setupShortcuts()
    }

    private fun setupShortcuts() {
        // Skip dynamic shortcut setup when the app icon is hidden.
        if (uiStore.hideAppIcon) return

        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
            Intent.FLAG_ACTIVITY_NO_ANIMATION

        val toggle = ShortcutInfoCompat.Builder(this, "toggle_clash")
            .setShortLabel(getString(DesignR.string.shortcut_toggle_short))
            .setLongLabel(getString(DesignR.string.shortcut_toggle_long))
            .setIcon(IconCompat.createWithResource(this, R.drawable.ic_toggle_all))
            .setIntent(
                Intent(Intents.ACTION_TOGGLE_CLASH)
                    .setClassName(this, ExternalControlActivity::class.java.name)
                    .addFlags(flags)
            )
            .setRank(0)
            .build()

        val start = ShortcutInfoCompat.Builder(this, "start_clash")
            .setShortLabel(getString(DesignR.string.shortcut_start_short))
            .setLongLabel(getString(DesignR.string.shortcut_start_long))
            .setIcon(IconCompat.createWithResource(this, R.drawable.ic_toggle_on))
            .setIntent(
                Intent(Intents.ACTION_START_CLASH)
                    .setClassName(this, ExternalControlActivity::class.java.name)
                    .addFlags(flags)
            )
            .setRank(1)
            .build()

        val stop = ShortcutInfoCompat.Builder(this, "stop_clash")
            .setShortLabel(getString(DesignR.string.shortcut_stop_short))
            .setLongLabel(getString(DesignR.string.shortcut_stop_long))
            .setIcon(IconCompat.createWithResource(this, R.drawable.ic_toggle_off))
            .setIntent(
                Intent(Intents.ACTION_STOP_CLASH)
                    .setClassName(this, ExternalControlActivity::class.java.name)
                    .addFlags(flags)
            )
            .setRank(2)
            .build()

        ShortcutManagerCompat.setDynamicShortcuts(this, listOf(toggle, start, stop))
    }
}
