package com.sumrax.app.redesign

import android.content.Context
import android.os.SystemClock
import com.v2ray.ang.AppConfig
import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.util.ProfileDaysCountdown
import com.v2ray.ang.util.ServerDisplayName
import com.v2ray.ang.util.SubscriptionDisplayNames
import com.v2ray.ang.util.Utils

object VpnUiMapper {

    fun map(
        context: Context,
        overlay: VpnSessionOverlay?,
        importState: ImportUi,
        refreshing: Boolean,
        refreshMessage: String?,
    ): VpnUiState {
        val servers = buildServers(context)
        val selectedId = MmkvManager.getSelectServer()
        val subscription = buildSubscription(context)
        val session = buildSession(context, overlay, selectedId, servers)
        return VpnUiState(
            session = session,
            servers = servers,
            selectedServerId = selectedId,
            subscription = subscription,
            serverMode = if (SettingsManager.isSmartConnectionMode()) ServerMode.AUTO else ServerMode.MANUAL,
            trafficMode = if (SettingsManager.isVpnMode()) TrafficMode.VPN else TrafficMode.PROXY,
            smartFallback = SettingsManager.isSmartFallbackEnabled(),
            refreshing = refreshing,
            refreshMessage = refreshMessage,
            importState = importState,
        )
    }

    private fun buildServers(context: Context): List<ServerUi> {
        val result = mutableListOf<ServerUi>()
        val subs = MmkvManager.decodeSubscriptions().filter { it.subscription.enabled }
        for (sub in subs) {
            val groupName = SubscriptionDisplayNames.title(
                context,
                sub.guid,
                sub.subscription.remarks,
            ).ifBlank { sub.subscription.remarks }
            for (guid in MmkvManager.decodeServerList(sub.guid)) {
                val profile = MmkvManager.decodeServerConfig(guid) ?: continue
                val name = ServerDisplayName.fromProfile(profile.remarks, profile.server)
                val delayMs = MmkvManager.decodeServerAffiliationInfo(guid)?.testDelayMillis ?: 0L
                val latency = delayMs.takeIf { it > 0 }?.toInt()
                result += ServerUi(
                    id = guid,
                    name = name,
                    group = groupName,
                    latencyMs = latency,
                )
            }
        }
        return result
    }

    private fun buildSubscription(context: Context): SubscriptionUi? {
        val subs = MmkvManager.decodeSubscriptions().filter { it.subscription.enabled }
        val primary = subs.firstOrNull { it.subscription.url.isNotBlank() } ?: subs.firstOrNull() ?: return null
        val name = SubscriptionDisplayNames.title(
            context,
            primary.guid,
            primary.subscription.remarks,
        ).ifBlank { primary.subscription.remarks }
        val daysLine = ProfileDaysCountdown.groupDaysLabel(context, primary.guid)
        val firstGuid = MmkvManager.decodeServerList(primary.guid).firstOrNull()
        val remarks = firstGuid?.let { MmkvManager.decodeServerConfig(it)?.remarks }
        val days = remarks?.let { ProfileDaysCountdown.resolve(it, primary.guid, firstGuid) }
        val expired = days != null && days < 0
        val updated = if (primary.subscription.lastUpdated > 0) {
            Utils.formatTimestamp(primary.subscription.lastUpdated, "dd.MM.yyyy HH:mm")
        } else {
            null
        }
        return SubscriptionUi(
            name = name,
            expiresText = daysLine,
            updatedText = updated,
            expired = expired,
        )
    }

    private fun buildSession(
        context: Context,
        overlay: VpnSessionOverlay?,
        selectedId: String?,
        servers: List<ServerUi>,
    ): SessionUi {
        overlay?.failedReason?.let { return SessionUi.Failed(it) }
        if (overlay?.disconnecting == true) return SessionUi.Disconnecting
        if (overlay?.reconnecting == true) return SessionUi.Reconnecting
        if (overlay?.connecting == true) return SessionUi.Connecting

        if (!CoreServiceManager.isRunning()) {
            return SessionUi.Idle
        }

        val guid = selectedId ?: MmkvManager.getSelectServer()
        val profile = guid?.let { MmkvManager.decodeServerConfig(it) }
        val serverName = profile?.let {
            ServerDisplayName.fromProfile(it.remarks, it.server)
        } ?: servers.firstOrNull { it.id == guid }?.name.orEmpty().ifBlank { "—" }

        val startWall = MmkvManager.decodeSettingsLong(AppConfig.PREF_VPN_SESSION_START_MS, 0L)
        val startedAtElapsed = if (startWall > 0L) {
            val delta = System.currentTimeMillis() - startWall
            (SystemClock.elapsedRealtime() - delta).coerceAtLeast(0L)
        } else {
            SystemClock.elapsedRealtime()
        }
        return SessionUi.Active(
            serverName = serverName,
            trafficMode = if (SettingsManager.isVpnMode()) TrafficMode.VPN else TrafficMode.PROXY,
            startedAtElapsedMs = startedAtElapsed,
        )
    }
}