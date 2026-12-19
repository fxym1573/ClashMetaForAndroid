package com.github.kr328.clash.common.constants

/**
 * Sentinel used as a profile name to request that the name be derived from
 * the subscription itself (HTTP Content-Disposition / URL path).
 *
 * The app layer writes this value when the user leaves the profile name at
 * its default ("New Profile"). The service layer replaces it with the name
 * reported by the subscription fetch, falling back to a generic label when
 * the subscription provides no name.
 */
object ProfileNames {
    const val USE_SUBSCRIPTION = "\u0000use_subscription_name"
    const val FALLBACK = "Subscription"
}
