package com.github.kr328.clash.design

import android.content.Context
import android.view.View
import com.github.kr328.clash.design.databinding.DesignBackupCardBinding
import com.github.kr328.clash.design.databinding.DesignSettingsCommonBinding
import com.github.kr328.clash.design.util.applyFrom
import com.github.kr328.clash.design.util.bindAppBarElevation
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.root

/**
 * Backup & restore settings screen. Shows a single manual-backup card with
 * local and WebDAV sections, each offering Backup / View records / Import or
 * Configure buttons.
 */
class BackupSettingsDesign(
    context: Context,
) : Design<BackupSettingsDesign.Request>(context) {
    enum class Request {
        CreateLocalBackup,
        ViewLocalHistory,
        ImportBackup,
        CreateWebdavBackup,
        ViewWebdavHistory,
        ConfigureWebdav,
    }

    private val binding = DesignSettingsCommonBinding
        .inflate(context.layoutInflater, context.root, false)

    override val root: View
        get() = binding.root

    init {
        binding.surface = surface

        binding.activityBarLayout.applyFrom(context)
        binding.scrollRoot.bindAppBarElevation(binding.activityBarLayout)

        val card = DesignBackupCardBinding.inflate(context.layoutInflater, binding.content, false)
        card.localBackup.setOnClickListener { requests.trySend(Request.CreateLocalBackup) }
        card.localHistory.setOnClickListener { requests.trySend(Request.ViewLocalHistory) }
        card.localImport.setOnClickListener { requests.trySend(Request.ImportBackup) }
        card.webdavBackup.setOnClickListener { requests.trySend(Request.CreateWebdavBackup) }
        card.webdavHistory.setOnClickListener { requests.trySend(Request.ViewWebdavHistory) }
        card.webdavConfigure.setOnClickListener { requests.trySend(Request.ConfigureWebdav) }
        binding.content.addView(card.root)
    }

    fun request(request: Request) {
        requests.trySend(request)
    }
}
