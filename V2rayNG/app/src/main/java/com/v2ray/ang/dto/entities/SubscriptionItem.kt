package com.v2ray.ang.dto.entities

data class SubscriptionItem(
    var remarks: String = "",
    var url: String = "",
    var enabled: Boolean = true,
    val addedTime: Long = System.currentTimeMillis(),
    var lastUpdated: Long = -1,
    var autoUpdate: Boolean = true,
    var updateInterval: Long = 20, // in minutes, default to 20 minutes
    var prevProfile: String? = null,
    var nextProfile: String? = null,
    var filter: String? = null,
    var allowInsecureUrl: Boolean = false,
    var userAgent: String? = null,

    /** null = inherit global [AppConfig.PREF_PING_TYPE] */
    var pingType: String? = null,
    /** null = inherit global auto-connect type */
    var autoConnectType: String? = null,
    /** null = inherit; false disables auto pick for this subscription */
    var autoConnect: Boolean? = null,
    var pingOnOpen: Boolean? = null,

    var fragmentEnabled: Boolean? = null,
    var fragmentPackets: String? = null,
    var fragmentLength: String? = null,
    var fragmentInterval: String? = null,

    var muxEnabled: Boolean? = null,
    var muxConcurrency: String? = null,
    var muxXudpConcurrency: String? = null,

    var noiseEnabled: Boolean? = null,
    var noiseRand: String? = null,
    var noiseDelay: String? = null,

    /**
     * Subscription expiry from `subscription-userinfo` (`expire=`), Unix seconds.
     * 0 = unknown / not provided by the provider.
     */
    var expire: Long = 0L,
    /** Used traffic bytes (`upload` + `download`) from `subscription-userinfo`, -1 if unknown. */
    var bytesUsed: Long = -1L,
    /** Traffic limit bytes (`total`) from `subscription-userinfo`, -1 if unknown / unlimited. */
    var bytesTotal: Long = -1L,

    /** Raw days from profile remarks when countdown started. */
    var daysRawAtCapture: Int? = null,
    /** Remaining days at capture time. */
    var daysBaseline: Int? = null,
    /** Local start-of-day millis when [daysBaseline] was captured. */
    var daysCapturedAt: Long = 0L,
)
