package com.github.kr328.clash.design

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatRadioButton
import androidx.core.widget.NestedScrollView
import com.github.kr328.clash.core.model.TunnelState
import com.github.kr328.clash.core.util.trafficTotal
import com.github.kr328.clash.design.databinding.DesignAboutBinding
import com.github.kr328.clash.design.databinding.DesignMainBinding
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.resolveThemedColor
import com.github.kr328.clash.design.util.root
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainDesign(context: Context) : Design<MainDesign.Request>(context) {
    enum class Request {
        ToggleStatus,
        OpenProxy,
        OpenProfiles,
        OpenProviders,
        OpenLogs,
        OpenBackup,
        OpenSettings,
        OpenHelp,
        OpenAbout,
    }

    private val binding = DesignMainBinding
        .inflate(context.layoutInflater, context.root, false)

    override val root: View
        get() = binding.root

    suspend fun setProfileName(name: String?) {
        withContext(Dispatchers.Main) {
            binding.profileName = name
        }
    }

    suspend fun setClashRunning(running: Boolean) {
        withContext(Dispatchers.Main) {
            binding.clashRunning = running
        }
    }

    suspend fun setForwarded(value: Long) {
        withContext(Dispatchers.Main) {
            binding.forwarded = value.trafficTotal()
        }
    }

    suspend fun setMode(mode: TunnelState.Mode) {
        withContext(Dispatchers.Main) {
            binding.mode = when (mode) {
                TunnelState.Mode.Direct -> context.getString(R.string.direct_mode)
                TunnelState.Mode.Global -> context.getString(R.string.global_mode)
                TunnelState.Mode.Rule -> context.getString(R.string.rule_mode)
                else -> context.getString(R.string.rule_mode)
            }
        }
    }

    suspend fun setHasProviders(has: Boolean) {
        withContext(Dispatchers.Main) {
            binding.hasProviders = has
        }
    }

    suspend fun showAbout(versionName: String, onCheckUpdate: () -> Unit) {
        withContext(Dispatchers.Main) {
            val binding = DesignAboutBinding.inflate(context.layoutInflater).apply {
                this.versionName = versionName
            }

            val dialog = AlertDialog.Builder(context)
                .setView(binding.root)
                .show()

            binding.checkUpdateButton.setOnClickListener {
                dialog.dismiss()
                onCheckUpdate()
            }
        }
    }

    /** Show a brief "checking for updates" message. */
    suspend fun notifyChecking() {
        showToast(R.string.update_checking, ToastDuration.Short)
    }

    data class UpdateInfo(val version: String, val url: String, val changes: String)

    /**
     * Present the result of an update check. [onDownload] opens the release
     * page in the browser. The release notes are shown in a scrollable area.
     */
    suspend fun showUpdateResult(
        info: UpdateInfo,
        currentVersion: String,
        onDownload: () -> Unit,
    ) {
        withContext(Dispatchers.Main) {
            val view = context.layoutInflater.inflate(R.layout.dialog_update_result, null, false)
            view.findViewById<TextView>(R.id.update_version_summary).text = buildString {
                append(context.getString(R.string.update_current_version, currentVersion))
                append('\n')
                append(context.getString(R.string.update_latest_version, info.version))
            }
            view.findViewById<TextView>(R.id.update_changes).text =
                info.changes.ifBlank { context.getString(R.string.update_no_changes) }

            val dialog = AlertDialog.Builder(context)
                .setTitle(R.string.update_available)
                .setView(view)
                .show()
            view.findViewById<View>(R.id.update_later).setOnClickListener { dialog.dismiss() }
            view.findViewById<View>(R.id.update_download).setOnClickListener {
                dialog.dismiss()
                onDownload()
            }
        }
    }

    /**
     * 显示「选择下载方式」弹窗：先测速，列出 GitHub 直连 + 全部加速镜像的延迟，
     * 按延迟升序，默认选中最快节点。用户选择后返回镜像前缀（空串 = 直连）；
     * 取消返回 null。[probe] 在 IO 线程执行，返回 [url, latencyMs] 列表，首项为直连。
     */
    suspend fun pickMirror(
        probe: suspend () -> List<Pair<String, Long?>>,
    ): String? = withContext(Dispatchers.Main) {
        val view = context.layoutInflater.inflate(R.layout.dialog_mirror_picker, null, false)
        val hint = view.findViewById<TextView>(R.id.mirror_hint)
        val listContainer = view.findViewById<LinearLayout>(R.id.mirror_list)
        val scroll = view.findViewById<View>(R.id.mirror_scroll)
        val confirm = view.findViewById<View>(R.id.mirror_confirm) as com.google.android.material.button.MaterialButton
        val cancel = view.findViewById<View>(R.id.mirror_cancel)

        var options: List<Pair<String, Long?>> = emptyList()
        var selected = -1
        val result = CompletableDeferred<String?>()

        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.mirror_title)
            .setView(view)
            .setCancelable(false)
            .show()

        fun render(list: List<Pair<String, Long?>>) {
            options = list
            listContainer.removeAllViews()
            selected = -1
            confirm.isEnabled = false
            for ((index, option) in list.withIndex()) {
                val item = context.layoutInflater.inflate(R.layout.dialog_mirror_item, listContainer, false)
                val urlText = item.findViewById<TextView>(R.id.mirror_url)
                val latency = item.findViewById<TextView>(R.id.mirror_latency)
                val radio = item.findViewById<AppCompatRadioButton>(R.id.mirror_radio)

                val isDirect = option.first.isEmpty()
                urlText.text = if (isDirect) {
                    context.getString(R.string.mirror_direct)
                } else {
                    option.first
                }
                latency.text = if (option.second == null) {
                    context.getString(R.string.mirror_timeout)
                } else {
                    context.getString(R.string.mirror_latency, option.second!!)
                }

                item.setOnClickListener {
                    if (option.second == null) return@setOnClickListener // 超时的不可选
                    selected = index
                    for (i in 0 until listContainer.childCount) {
                        listContainer.getChildAt(i)
                            .findViewById<AppCompatRadioButton>(R.id.mirror_radio).isChecked = i == index
                    }
                    confirm.isEnabled = true
                }
                listContainer.addView(item)
                // 默认选中第一个可用节点（已按延迟升序，即最快节点）
                if (selected < 0 && option.second != null) {
                    selected = index
                    radio.isChecked = true
                    confirm.isEnabled = true
                }
            }
        }

        // 测速中：只显示提示；完成后：标题更新为「可用 X/Y，按延迟升序」，显示列表
        hint.visibility = View.VISIBLE
        scroll.visibility = View.GONE
        confirm.isEnabled = false
        val list = try {
            probe()
        } catch (e: Exception) {
            emptyList()
        }
        val available = list.count { it.second != null }
        dialog.setTitle(context.getString(R.string.mirror_title_stats, available, list.size))
        render(list)
        hint.visibility = View.GONE
        scroll.visibility = View.VISIBLE

        cancel.setOnClickListener {
            dialog.dismiss()
            if (!result.isCompleted) result.complete(null)
        }
        confirm.setOnClickListener {
            val chosen = if (selected in options.indices && options[selected].second != null) {
                options[selected].first
            } else null
            dialog.dismiss()
            if (!result.isCompleted) result.complete(chosen)
        }
        dialog.setOnDismissListener {
            if (!result.isCompleted) result.complete(null)
        }

        result.await()
    }

    private var downloadDialog: AlertDialog? = null
    private var downloadDialogView: View? = null

    /** Show the APK download progress dialog. [onCancel] is invoked when the user cancels. */
    suspend fun showDownload(fileName: String, onCancel: () -> Unit) = withContext(Dispatchers.Main) {
        downloadDialog?.dismiss()
        val view = context.layoutInflater.inflate(R.layout.dialog_download_progress, null, false)
        view.findViewById<TextView>(R.id.download_file_name).text = fileName
        val progress = view.findViewById<LinearProgressIndicator>(R.id.download_progress)
        progress.progress = 0
        view.findViewById<TextView>(R.id.download_percent).text =
            context.getString(R.string.download_progress_text, 0, "-", "-")

        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.download_title)
            .setView(view)
            .setCancelable(false)
            .show()
        downloadDialog = dialog
        downloadDialogView = view

        view.findViewById<View>(R.id.download_cancel).setOnClickListener {
            dialog.dismiss()
            if (downloadDialog === dialog) {
                downloadDialog = null
                downloadDialogView = null
            }
            onCancel()
        }
    }

    /** Update the download progress dialog. Safe to call from any dispatcher. */
    suspend fun updateDownload(percent: Int, downloaded: Long, total: Long) = withContext(Dispatchers.Main) {
        val view = downloadDialogView ?: return@withContext
        val progress = view.findViewById<LinearProgressIndicator>(R.id.download_progress)
        if (percent >= 0) {
            progress.isIndeterminate = false
            progress.progress = percent
        } else {
            progress.isIndeterminate = true
        }
        view.findViewById<TextView>(R.id.download_percent).text = context.getString(
            R.string.download_progress_text,
            if (percent >= 0) percent else 0,
            formatSize(downloaded),
            if (total > 0) formatSize(total) else "-"
        )
    }

    /** Dismiss the download progress dialog if it is showing. */
    suspend fun dismissDownload() = withContext(Dispatchers.Main) {
        downloadDialog?.dismiss()
        downloadDialog = null
        downloadDialogView = null
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0) return "0 KB"
        return when {
            bytes >= 1024 * 1024 * 1024 -> String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024))
            bytes >= 1024 * 1024 -> String.format("%.2f MB", bytes / (1024.0 * 1024))
            else -> String.format("%.0f KB", bytes / 1024.0)
        }
    }

    init {
        binding.self = this

        binding.colorClashStarted = context.resolveThemedColor(com.google.android.material.R.attr.colorPrimary)
        binding.colorClashStopped = context.resolveThemedColor(R.attr.colorClashStopped)
    }

    fun request(request: Request) {
        requests.trySend(request)
    }
}