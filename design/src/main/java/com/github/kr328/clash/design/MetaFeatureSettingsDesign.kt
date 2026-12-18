package com.github.kr328.clash.design

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import android.widget.RadioButton
import androidx.core.content.getSystemService
import androidx.core.widget.doOnTextChanged
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.core.model.ConfigurationOverride
import com.github.kr328.clash.design.databinding.DesignSettingsMetaFeatureBinding
import com.github.kr328.clash.design.databinding.DialogAgeKeyHelperBinding
import com.github.kr328.clash.design.databinding.DialogGeoUpdateBinding
import com.github.kr328.clash.design.databinding.DialogGeoUpdateItemBinding
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.github.kr328.clash.design.preference.*
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.design.util.*
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class MetaFeatureSettingsDesign(
    context: Context,
    configuration: ConfigurationOverride
) : Design<MetaFeatureSettingsDesign.Request>(context) {
    sealed class Request {
        object ResetOverride : Request()
        object ImportGeoIp : Request()
        object ImportGeoSite : Request()
        object ImportCountry : Request()
        object ImportASN : Request()

        /** Request an online database update from the chosen source URL. */
        data class UpdateGeo(val key: String, val url: String, val displayName: String) : Request()
    }

    /** A preset update source: display label resource + its download URL. */
    data class GeoSource(val labelRes: Int, val url: String)

    private val binding = DesignSettingsMetaFeatureBinding
        .inflate(context.layoutInflater, context.root, false)

    override val root: View
        get() = binding.root

    suspend fun requestResetConfirm(): Boolean {
        return suspendCancellableCoroutine { ctx ->
            val dialog = MaterialAlertDialogBuilder(context)
                .setTitle(R.string.reset_override_settings)
                .setMessage(R.string.reset_override_settings_message)
                .setPositiveButton(R.string.ok) { _, _ -> ctx.resume(true) }
                .setNegativeButton(R.string.cancel) { _, _ -> }
                .show()

            dialog.setOnDismissListener {
                if (!ctx.isCompleted)
                    ctx.resume(false)
            }

            ctx.invokeOnCancellation {
                dialog.dismiss()
            }
        }
    }

    init {
        binding.self = this

        binding.activityBarLayout.applyFrom(context)

        binding.scrollRoot.bindAppBarElevation(binding.activityBarLayout)

        val booleanValues: Array<Boolean?> = arrayOf(
            null,
            true,
            false
        )
        val booleanValuesText: Array<Int> = arrayOf(
            R.string.dont_modify,
            R.string.enabled,
            R.string.disabled
        )

        val screen = preferenceScreen(context) {
            category(R.string.age_key_category, collapsible = true)

            clickable(
                title = R.string.age_key_type_x25519,
                summary = R.string.age_key_generate_summary,
            ) {
                clicked {
                    requestAgeKeyHelper(hybrid = false)
                }
            }

            clickable(
                title = R.string.age_key_type_hybrid,
                summary = R.string.age_key_generate_summary,
            ) {
                clicked {
                    requestAgeKeyHelper(hybrid = true)
                }
            }

            category(R.string.settings, collapsible = true)

            selectableList(
                value = configuration::unifiedDelay,
                values = booleanValues,
                valuesText = booleanValuesText,
                title = R.string.unified_delay,
            )

            selectableList(
                value = configuration::geodataMode,
                values = booleanValues,
                valuesText = booleanValuesText,
                title = R.string.geodata_mode,
            )

            selectableList(
                value = configuration::tcpConcurrent,
                values = booleanValues,
                valuesText = booleanValuesText,
                title = R.string.tcp_concurrent,
            )

            selectableList(
                value = configuration::findProcessMode,
                values = arrayOf(
                    null,
                    ConfigurationOverride.FindProcessMode.Off,
                    ConfigurationOverride.FindProcessMode.Strict,
                    ConfigurationOverride.FindProcessMode.Always
                ),
                valuesText = arrayOf(
                    R.string.dont_modify,
                    R.string.off,
                    R.string.strict,
                    R.string.always,
                ),
                title = R.string.find_process_mode,
            ) {

            }

            category(R.string.sniffer_setting, collapsible = true)

            val snifferDependencies: MutableList<Preference> = mutableListOf()

            val sniffer = selectableList(
                value = configuration.sniffer::enable,
                values = arrayOf(
                    null,
                    true,
                    false
                ),
                valuesText = arrayOf(
                    R.string.dont_modify,
                    R.string.enabled,
                    R.string.disabled
                ),
                title = R.string.strategy
            ) {
                listener = OnChangedListener {
                    if (configuration.sniffer.enable == false) {
                        snifferDependencies.forEach {
                            it.enabled = false
                        }
                    } else {
                        snifferDependencies.forEach {
                            it.enabled = true
                        }
                    }
                }
            }

            editableTextList(
                value = configuration.sniffer.sniff.http::ports,
                adapter = TextAdapter.String,
                title = R.string.sniff_http_ports,
                placeholder = R.string.dont_modify,
                configure = snifferDependencies::add,
            )

            selectableList(
                value = configuration.sniffer.sniff.http::overrideDestination,
                values = booleanValues,
                valuesText = booleanValuesText,
                title = R.string.sniff_http_override_destination,
                configure = snifferDependencies::add,
            )

            editableTextList(
                value = configuration.sniffer.sniff.tls::ports,
                adapter = TextAdapter.String,
                title = R.string.sniff_tls_ports,
                placeholder = R.string.dont_modify,
                configure = snifferDependencies::add,
            )

            selectableList(
                value = configuration.sniffer.sniff.tls::overrideDestination,
                values = booleanValues,
                valuesText = booleanValuesText,
                title = R.string.sniff_tls_override_destination,
                configure = snifferDependencies::add,
            )

            editableTextList(
                value = configuration.sniffer.sniff.quic::ports,
                adapter = TextAdapter.String,
                title = R.string.sniff_quic_ports,
                placeholder = R.string.dont_modify,
                configure = snifferDependencies::add,
            )

            selectableList(
                value = configuration.sniffer.sniff.quic::overrideDestination,
                values = booleanValues,
                valuesText = booleanValuesText,
                title = R.string.sniff_quic_override_destination,
                configure = snifferDependencies::add,
            )

            selectableList(
                value = configuration.sniffer::forceDnsMapping,
                values = booleanValues,
                valuesText = booleanValuesText,
                title = R.string.force_dns_mapping,
                configure = snifferDependencies::add,
            )

            selectableList(
                value = configuration.sniffer::parsePureIp,
                values = booleanValues,
                valuesText = booleanValuesText,
                title = R.string.parse_pure_ip,
                configure = snifferDependencies::add,
            )

            selectableList(
                value = configuration.sniffer::overrideDestination,
                values = booleanValues,
                valuesText = booleanValuesText,
                title = R.string.override_destination,
                configure = snifferDependencies::add,
            )

            editableTextList(
                value = configuration.sniffer::forceDomain,
                adapter = TextAdapter.String,
                title = R.string.force_domain,
                placeholder = R.string.dont_modify,
                configure = snifferDependencies::add,
            )

            editableTextList(
                value = configuration.sniffer::skipDomain,
                adapter = TextAdapter.String,
                title = R.string.skip_domain,
                placeholder = R.string.dont_modify,
                configure = snifferDependencies::add,
            )

            editableTextList(
                value = configuration.sniffer::skipSrcAddress,
                adapter = TextAdapter.String,
                title = R.string.skip_src_address,
                placeholder = R.string.dont_modify,
                configure = snifferDependencies::add,
            )

            editableTextList(
                value = configuration.sniffer::skipDstAddress,
                adapter = TextAdapter.String,
                title = R.string.skip_dst_address,
                placeholder = R.string.dont_modify,
                configure = snifferDependencies::add,
            )

            sniffer.listener?.onChanged()

            /*
            category(R.string.geox_url_setting)

            val geoxUrlDependencies: MutableList<Preference> = mutableListOf()

            editableText(
                value = configuration.geoxurl::geoip,
                adapter = NullableTextAdapter.String,
                title = R.string.geox_geoip,
                placeholder = R.string.dont_modify,
                empty = R.string.geoip_url,
                configure = geoxUrlDependencies::add,
            )

            editableText(
                value = configuration.geoxurl::mmdb,
                adapter = NullableTextAdapter.String,
                title = R.string.geox_mmdb,
                placeholder = R.string.dont_modify,
                empty = R.string.mmdb_url,
                configure = geoxUrlDependencies::add,
            )

            editableText(
                value = configuration.geoxurl::geosite,
                adapter = NullableTextAdapter.String,
                title = R.string.geox_geosite,
                placeholder = R.string.dont_modify,
                empty = R.string.geosite_url,
                configure = geoxUrlDependencies::add,
            )
            */

            category(R.string.geox_files, collapsible = true)

            // Show the upstream version when the source publishes one;
            // otherwise show the local update time (OpenClash-style), so every
            // online-updated database has a meaningful "current version".
            fun versionText(key: String): CharSequence? {
                val upstream = GeoVersionStore.getVersion(context, key)
                // Upstream version (e.g. "202612180638") is kept as-is; the
                // local update time may still be a legacy "yyyy-MM-dd HH:mm:ss"
                // value, so cut off the time part and show the date only.
                val value = if (!upstream.isNullOrBlank()) upstream
                    else GeoVersionStore.getTime(context, key)?.substringBefore(' ')
                return if (value.isNullOrBlank()) null
                    else context.getString(R.string.geo_current_version, value)
            }

            geoDbItem {
                title = context.getString(R.string.import_geoip_file)
                version = versionText("geoip")
                updateOnline {
                    requestGeoUpdate("geoip", title, listOf(
                        GeoSource(R.string.geo_source_alecthw_lite,
                            "https://testingcf.jsdelivr.net/gh/alecthw/mmdb_china_ip_list@release/lite/Country.mmdb"),
                        GeoSource(R.string.geo_source_alecthw,
                            "https://testingcf.jsdelivr.net/gh/alecthw/mmdb_china_ip_list@release/Country.mmdb"),
                        GeoSource(R.string.geo_source_hackl0us,
                            "https://testingcf.jsdelivr.net/gh/Hackl0us/GeoIP2-CN@release/Country.mmdb"),
                    ))
                }
                importLocal {
                    requests.trySend(Request.ImportGeoIp)
                }
            }

            geoDbItem {
                title = context.getString(R.string.import_geosite_file)
                version = versionText("geosite")
                updateOnline {
                    requestGeoUpdate("geosite", title, listOf(
                        GeoSource(R.string.geo_source_geosite_loyalsoldier,
                            "https://testingcf.jsdelivr.net/gh/Loyalsoldier/v2ray-rules-dat@release/geosite.dat"),
                    ))
                }
                importLocal {
                    requests.trySend(Request.ImportGeoSite)
                }
            }

            geoDbItem {
                title = context.getString(R.string.import_country_file)
                version = versionText("country")
                updateOnline { requestGeoUpdate("country", title, emptyList()) }
                importLocal {
                    requests.trySend(Request.ImportCountry)
                }
            }

            geoDbItem {
                title = context.getString(R.string.import_asn_file)
                version = versionText("asn")
                updateOnline {
                    requestGeoUpdate("asn", title, listOf(
                        GeoSource(R.string.geo_source_asn_xishang,
                            "https://testingcf.jsdelivr.net/gh/xishang0128/geoip@release/GeoLite2-ASN.mmdb"),
                    ))
                }
                importLocal {
                    requests.trySend(Request.ImportASN)
                }
            }
        }

        binding.content.addView(screen.root)
    }

    /**
     * Show the online-update source picker for a Geo database.
     *
     * Each source is a standalone card containing one radio button. The
     * "-- Custom --" card additionally shows an inline URL field on the same
     * row (always visible, editable only while that card is selected).
     * Selecting a card and pressing Update sends [Request.UpdateGeo] carrying
     * the download URL to the hosting activity.
     */
    private fun requestGeoUpdate(key: String, dbName: CharSequence, sources: List<GeoSource>) {
        launch(Dispatchers.Main) {
            val binding = DialogGeoUpdateBinding
                .inflate(context.layoutInflater, context.root, false)

            binding.geoUpdateTitle.text =
                context.getString(R.string.geo_update_url_title, dbName)

            // The built-in URL is always offered first and is the fallback when
            // no other source has been remembered for this database.
            val builtinUrl = GeoBuiltinUrls.defaultFor(key)
            val effectiveUrl = GeoVersionStore.getUrl(context, key) ?: builtinUrl

            // Each card owns a radio; keep references to enforce single-select.
            val radios = mutableListOf<RadioButton>()
            var customInputLayout: TextInputLayout? = null
            var customInputEdit: TextInputEditText? = null
            // Maps a radio to the URL it represents. Custom reads its input field.
            val urlOf = mutableMapOf<RadioButton, () -> String?>()
            // Remembered radio to pre-select when the dialog opens.
            var defaultRadio: RadioButton? = null

            fun addCard(labelRes: Int, url: String?, isCustom: Boolean) {
                val item = DialogGeoUpdateItemBinding
                    .inflate(context.layoutInflater, binding.geoSourceContainer, false)
                if (isCustom) {
                    item.geoSourceRadio.text = ""
                    item.geoCustomUrlLayout.visibility = View.VISIBLE
                    item.geoCustomUrlLayout.hint =
                        context.getString(R.string.geo_source_custom)
                    item.geoCustomUrlLayout.isEnabled = false
                    item.geoCustomUrl.isEnabled = false
                    customInputLayout = item.geoCustomUrlLayout
                    customInputEdit = item.geoCustomUrl
                    urlOf[item.geoSourceRadio] = { item.geoCustomUrl.text?.toString()?.trim() }
                } else {
                    item.geoSourceRadio.text = context.getString(labelRes)
                    item.geoCustomUrlLayout.visibility = View.GONE
                    urlOf[item.geoSourceRadio] = { url }
                }

                item.geoSourceRadio.setOnCheckedChangeListener { button, checked ->
                    if (!checked) return@setOnCheckedChangeListener
                    radios.forEach { other ->
                        if (other !== button) other.isChecked = false
                    }
                    val editable = isCustom
                    customInputLayout?.isEnabled = editable
                    customInputEdit?.isEnabled = editable
                }

                radios.add(item.geoSourceRadio)
                binding.geoSourceContainer.addView(item.root)
            }

            // Built-in card first, followed by the source-specific presets.
            if (builtinUrl != null) {
                addCard(R.string.geo_source_builtin, builtinUrl, false)
                radios.lastOrNull()?.let { radio ->
                    if (defaultRadio == null && effectiveUrl == builtinUrl) defaultRadio = radio
                }
            }
            sources.forEach { source ->
                addCard(source.labelRes, source.url, false)
                if (effectiveUrl == source.url && defaultRadio == null) {
                    defaultRadio = radios.lastOrNull()
                }
            }
            addCard(R.string.geo_source_custom, null, true)

            // A remembered custom URL (not matching any preset) pre-selects the
            // custom card and fills it in; otherwise nothing is pre-selected.
            if (defaultRadio == null && effectiveUrl != null && builtinUrl != effectiveUrl &&
                sources.none { it.url == effectiveUrl }
            ) {
                customInputEdit?.setText(effectiveUrl)
                radios.lastOrNull()?.let { it.isChecked = true }
            }

            val dialog = MaterialAlertDialogBuilder(context)
                .setView(binding.root)
                .create()

            binding.geoUpdateCancel.setOnClickListener {
                dialog.dismiss()
            }
            binding.geoUpdateConfirm.setOnClickListener {
                val selected = radios.firstOrNull { it.isChecked }
                val url = selected?.let { urlOf[it]?.invoke() }
                if (url.isNullOrBlank()) {
                    launch { showToast(R.string.geo_update_select_source, ToastDuration.Short) }
                    return@setOnClickListener
                }
                requests.trySend(Request.UpdateGeo(key, url, dbName.toString()))
                dialog.dismiss()
            }

            // Pre-select the remembered (or built-in) source once all cards exist.
            defaultRadio?.isChecked = true

            dialog.show()
        }
    }

    private fun requestAgeKeyHelper(hybrid: Boolean) {
        launch(Dispatchers.Main) {
            val binding = DialogAgeKeyHelperBinding
                .inflate(context.layoutInflater, context.root, false)
            val dialog = MaterialAlertDialogBuilder(context)
                .setTitle(if (hybrid) R.string.age_key_type_hybrid else R.string.age_key_type_x25519)
                .setView(binding.root)
                .create()

            fun copy(label: String, value: String) {
                if (value.isBlank())
                    return

                val data = ClipData.newPlainText(label, value)
                context.getSystemService<ClipboardManager>()?.setPrimaryClip(data)

                launch { showToast(R.string.copied, ToastDuration.Short) }
            }

            fun patchSecretKeyState() {
                val secretKey = binding.secretKeyView.text?.toString() ?: ""
                val valid = secretKey.isBlank() || Clash.veritySecretKeys(secretKey)

                binding.secretKeyLayout.error = if (valid) null else context.getText(R.string.age_secret_key_error)
            }

            fun patchPublicKeyState() {
                val publicKey = binding.publicKeyView.text?.toString() ?: ""
                val valid = publicKey.isBlank() || Clash.verityPublicKeys(publicKey)

                binding.publicKeyLayout.error = if (valid) null else context.getText(R.string.age_public_key_error)
            }

            dialog.setOnShowListener {
                binding.secretKeyView.doOnTextChanged { _, _, _, _ -> patchSecretKeyState() }
                binding.publicKeyView.doOnTextChanged { _, _, _, _ -> patchPublicKeyState() }

                binding.generateView.setOnClickListener {
                    val keyPair = if (hybrid) {
                        Clash.genHybridKeyPair()
                    } else {
                        Clash.genX25519KeyPair()
                    }

                    binding.secretKeyView.setText(keyPair.secretKey)
                    binding.publicKeyView.setText(keyPair.publicKey)
                }

                binding.toPublicKeyView.setOnClickListener {
                    val publicKey = Clash.toPublicKeys(binding.secretKeyView.text?.toString() ?: "")
                        .firstOrNull()
                        ?: ""

                    binding.publicKeyView.setText(publicKey)
                }

                binding.copySecretKeyView.setOnClickListener {
                    copy("age_secret_key", binding.secretKeyView.text?.toString() ?: "")
                }

                binding.copyPublicKeyView.setOnClickListener {
                    copy("age_public_key", binding.publicKeyView.text?.toString() ?: "")
                }
            }

            dialog.show()
        }
    }

    fun requestClear() {
        requests.trySend(Request.ResetOverride)
    }
}
