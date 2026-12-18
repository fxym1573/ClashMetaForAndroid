package com.github.kr328.clash.design.preference

import android.view.View
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.databinding.PreferenceGeoDbItemBinding
import com.github.kr328.clash.design.util.layoutInflater

/**
 * A standalone card for one Geo database: title plus two themed buttons —
 * "update online" and "import local". The online button is currently a visual
 * placeholder; only the local import button fires [importLocal].
 */
interface GeoDbItemPreference : Preference {
    var title: CharSequence

    /** Upstream database version text. Empty hides the version row. */
    var version: CharSequence?

    fun updateOnline(clicked: () -> Unit)
    fun importLocal(clicked: () -> Unit)
}

fun PreferenceScreen.geoDbItem(configure: GeoDbItemPreference.() -> Unit) {
    val binding = PreferenceGeoDbItemBinding
        .inflate(context.layoutInflater, root, false)

    val impl = object : GeoDbItemPreference {
        override var title: CharSequence
            get() = binding.titleView.text
            set(value) { binding.titleView.text = value }
        override var version: CharSequence?
            get() = binding.versionView.text
            set(value) {
                binding.versionView.text = value
                binding.versionView.visibility =
                    if (value.isNullOrEmpty()) android.view.View.GONE else android.view.View.VISIBLE
            }
        override val view: View
            get() = binding.root

        override fun updateOnline(clicked: () -> Unit) {
            binding.updateOnlineView.setOnClickListener { clicked() }
        }
        override fun importLocal(clicked: () -> Unit) {
            binding.importLocalView.setOnClickListener { clicked() }
        }
    }

    impl.configure()
    val marginH = context.resources.getDimensionPixelSize(R.dimen.item_tailing_margin)
    val marginV = context.resources.getDimensionPixelSize(R.dimen.item_midden_margin) / 2
    addElement(impl) {
        setMargins(marginH, marginV, marginH, marginV)
    }
}
