package com.github.kr328.clash.design

import android.content.Context
import android.view.View
import com.github.kr328.clash.design.databinding.DesignSettingsCommonBinding
import com.github.kr328.clash.design.preference.NullableTextAdapter
import com.github.kr328.clash.design.preference.category
import com.github.kr328.clash.design.preference.editableText
import com.github.kr328.clash.design.preference.preferenceScreen
import com.github.kr328.clash.design.preference.tips
import com.github.kr328.clash.design.store.BackupStore
import com.github.kr328.clash.design.util.applyFrom
import com.github.kr328.clash.design.util.bindAppBarElevation
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.root

/** WebDAV server configuration screen. Values bind directly to BackupStore. */
class BackupWebdavDesign(
    context: Context,
    private val store: BackupStore,
) : Design<Unit>(context) {
    private val binding = DesignSettingsCommonBinding
        .inflate(context.layoutInflater, context.root, false)

    override val root: View
        get() = binding.root

    init {
        binding.surface = surface

        binding.activityBarLayout.applyFrom(context)
        binding.scrollRoot.bindAppBarElevation(binding.activityBarLayout)

        val stringAdapter = object : NullableTextAdapter<String> {
            override fun from(value: String): String? = value
            override fun to(text: String?): String = text ?: ""
        }

        val screen = preferenceScreen(context) {
            tips(R.string.backup_webdav_tips)

            category(R.string.backup_webdav_title)

            editableText(
                value = store::webdavUrl,
                adapter = stringAdapter,
                icon = R.drawable.ic_baseline_domain,
                title = R.string.backup_webdav_url,
            ) {
                summary = context.getString(R.string.backup_webdav_url_summary)
            }

            editableText(
                value = store::webdavUsername,
                adapter = stringAdapter,
                icon = R.drawable.ic_baseline_edit,
                title = R.string.backup_webdav_username,
            )

            editableText(
                value = store::webdavPassword,
                adapter = stringAdapter,
                icon = R.drawable.ic_baseline_key,
                title = R.string.backup_webdav_password,
            )
        }

        binding.content.addView(screen.root)
    }
}
