package com.github.kr328.clash.design.util

/**
 * The built-in Geo database URLs. These mirror the kernel's default
 * geox-url sources (MetaCubeX/meta-rules-dat) and are offered in every
 * database's online-update source list as the default option. When the user
 * has not picked another source, these URLs are used.
 */
object GeoBuiltinUrls {
    const val GEOIP =
        "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/geoip.metadb"
    const val GEOSITE =
        "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/geosite.dat"
    const val ASN =
        "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/GeoLite2-ASN.mmdb"
    const val COUNTRY =
        "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/country.mmdb"

    /** The built-in default URL for a database key, or null if unknown. */
    fun defaultFor(key: String): String? = when (key) {
        "geoip" -> GEOIP
        "geosite" -> GEOSITE
        "asn" -> ASN
        "country" -> COUNTRY
        else -> null
    }

    /** Whether [url] is one of the built-in default URLs. */
    fun isBuiltin(url: String): Boolean =
        url == GEOIP || url == GEOSITE || url == ASN || url == COUNTRY
}
