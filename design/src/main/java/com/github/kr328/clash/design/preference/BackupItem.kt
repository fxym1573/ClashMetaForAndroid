package com.github.kr328.clash.design.preference

import android.view.View
import android.widget.LinearLayout
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.databinding.PreferenceBackupItemBinding
import com.github.kr328.clash.design.util.layoutInflater

/**
 * A compact backup-history row: name + "source · time" on the left, and
 * restore / delete / export icon buttons on the right.
 */
interface BackupItemPreference : Preference {
    var title: CharSequence
    var summary: CharSequence
    var showExport: Boolean

    fun restored(clicked: () -> Unit)
    fun deleted(clicked: () -> Unit)
    fun exported(clicked: () -> Unit)
}

fun PreferenceScreen.backupItem(configure: BackupItemPreference.() -> Unit) {
    val binding = PreferenceBackupItemBinding
        .inflate(context.layoutInflater, root, false)

    val impl = object : BackupItemPreference {
        override var title: CharSequence
            get() = binding.titleView.text
            set(value) { binding.titleView.text = value }
        override var summary: CharSequence
            get() = binding.summaryView.text
            set(value) { binding.summaryView.text = value }
        override var showExport: Boolean
            get() = binding.exportView.visibility == View.VISIBLE
            set(value) { binding.exportView.visibility = if (value) View.VISIBLE else View.GONE }
        override val view: View
            get() = binding.root

        override fun restored(clicked: () -> Unit) {
            binding.restoreView.setOnClickListener { clicked() }
        }
        override fun deleted(clicked: () -> Unit) {
            binding.deleteView.setOnClickListener { clicked() }
        }
        override fun exported(clicked: () -> Unit) {
            binding.exportView.setOnClickListener { clicked() }
        }
    }

    impl.showExport = false
    impl.configure()
    // addElement() would replace the card's XML layout params (and thus its
    // margins), gluing every card into one block. Add with our own params so
    // each backup entry renders as a separate, spaced card.
    val marginH = context.resources.getDimensionPixelSize(R.dimen.item_tailing_margin)
    val marginV = context.resources.getDimensionPixelSize(R.dimen.item_midden_margin) / 2
    root.addView(
        binding.root,
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            setMargins(marginH, marginV, marginH, marginV)
        }
    )
}
