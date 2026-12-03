package com.sumrax.app.redesign

/**
 * Мост к [com.v2ray.ang.ui.MainActivity] для connect/disconnect и overlay состояния.
 */
data class VpnSessionOverlay(
    val connecting: Boolean = false,
    val disconnecting: Boolean = false,
    val reconnecting: Boolean = false,
    val failedReason: String? = null,
)

interface VpnRedesignHost {
    fun connect()

    fun disconnect()

    fun refreshAllSubscriptions(onFinished: (message: String?) -> Unit)
}