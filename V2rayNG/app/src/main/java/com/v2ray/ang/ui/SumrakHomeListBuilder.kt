package com.v2ray.ang.ui

import com.v2ray.ang.AngApplication
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.dto.entities.ServersCache
import com.v2ray.ang.dto.entities.SubscriptionCache
import com.v2ray.ang.extension.isGroupType
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.util.ProfileDaysCountdown
import com.v2ray.ang.util.SubscriptionDisplayNames
import com.v2ray.ang.util.ServerDisplayName
import com.v2ray.ang.util.SumrakServerProtocol
import com.v2ray.ang.util.Utils

sealed class SumrakHomeRow {
    data class GroupHeader(
        val subscriptionId: String,
        val title: String,
        val subtitle: String,
        val expanded: Boolean,
    ) : SumrakHomeRow()

    data class Server(
        val subscriptionId: String,
        val cache: ServersCache,
        val isLastInGroup: Boolean,
    ) : SumrakHomeRow()
}

object SumrakHomeListBuilder {

    internal fun subscriptionSortComparator(pinOrder: Map<String, Int>): Comparator<SubscriptionCache> =
        compareBy<SubscriptionCache> { pinOrder[it.guid] ?: Int.MAX_VALUE }
            .thenBy { it.subscription.remarks.lowercase() }
            .thenBy { it.guid }

    internal fun serverDelayComparator(): Comparator<ServersCache> =
        compareBy<ServersCache> { sc ->
            val delay = MmkvManager.decodeServerAffiliationInfo(sc.guid)?.testDelayMillis ?: Long.MAX_VALUE
            if (delay < 0L) Long.MAX_VALUE else delay
        }.thenBy { it.guid }

    fun build(expandedSubscriptionIds: Set<String>): List<SumrakHomeRow> {
        val pinnedIds = loadPinnedSubscriptionIds()
        val pinOrder = pinnedIds.withIndex().associate { (index, id) -> id to index }
        val subs = MmkvManager.decodeSubscriptions()
            .filter { it.subscription.enabled }
            .sortedWith(subscriptionSortComparator(pinOrder))
        if (subs.isEmpty()) {
            return flatUncategorized(expandedSubscriptionIds)
        }
        val rows = mutableListOf<SumrakHomeRow>()
        val autoSort = MmkvManager.decodeSettingsBool(AppConfig.PREF_AUTO_SORT_AFTER_TEST, true)
        for (sub in subs) {
            val id = sub.guid
            val item = sub.subscription
            val expanded = id in expandedSubscriptionIds
            val ctx = AngApplication.application
            val subtitleParts = mutableListOf<String>()
            if (MmkvManager.decodeSettingsBool("${AppConfig.PREF_SUB_UPDATE_FAILED_PREFIX}$id", false)) {
                subtitleParts.add(ctx.getString(R.string.sumrax_group_update_failed))
            }
            ProfileDaysCountdown.groupDaysLabel(ctx, id)?.let { subtitleParts.add(it) }
            if (item.lastUpdated > 0) {
                subtitleParts.add(
                    ctx.getString(
                        R.string.sumrax_group_last_updated,
                        Utils.formatTimestamp(item.lastUpdated, "dd.MM.yyyy HH:mm"),
                    ),
                )
            }
            val subtitle = subtitleParts.joinToString(" · ")
            val title = SubscriptionDisplayNames.title(
                AngApplication.application,
                id,
                item.remarks,
            )
            rows += SumrakHomeRow.GroupHeader(
                subscriptionId = id,
                title = title,
                subtitle = subtitle,
                expanded = expanded,
            )
            if (!expanded) continue
            var servers = serversForSubscription(id)
            if (autoSort) {
                servers = servers.sortedWith(serverDelayComparator())
            }
            servers.forEachIndexed { index, sc ->
                rows += SumrakHomeRow.Server(
                    subscriptionId = id,
                    cache = sc,
                    isLastInGroup = index == servers.lastIndex,
                )
            }
        }
        return rows
    }

    private fun flatUncategorized(expandedSubscriptionIds: Set<String>): List<SumrakHomeRow> {
        val id = AppConfig.DEFAULT_SUBSCRIPTION_ID
        val expanded = id in expandedSubscriptionIds
        val guids = MmkvManager.decodeAllServerList()
        val servers = guids.mapNotNull { guid ->
            val profile = MmkvManager.decodeServerConfig(guid) ?: return@mapNotNull null
            if (profile.configType.isGroupType()) return@mapNotNull null
            ServersCache(guid, profile)
        }
        if (servers.isEmpty()) return emptyList()
        val rows = mutableListOf<SumrakHomeRow>(
            SumrakHomeRow.GroupHeader(id, id, "", expanded)
        )
        if (expanded) {
            servers.forEachIndexed { index, sc ->
                rows += SumrakHomeRow.Server(id, sc, index == servers.lastIndex)
            }
        }
        return rows
    }

    private fun serversForSubscription(subscriptionId: String): List<ServersCache> {
        return MmkvManager.decodeServerList(subscriptionId).mapNotNull { guid ->
            val profile = MmkvManager.decodeServerConfig(guid) ?: return@mapNotNull null
            if (profile.configType.isGroupType()) return@mapNotNull null
            ServersCache(guid, profile)
        }
    }

    fun loadPinnedSubscriptionIds(): List<String> {
        val raw = MmkvManager.decodeSettingsString(AppConfig.PREF_HOME_PINNED_SUBS, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split(',').filter { it.isNotBlank() }
    }

    fun defaultExpandedIds(): Set<String> {
        val subs = MmkvManager.decodeSubscriptions().map { it.guid }
        return if (subs.isNotEmpty()) subs.toSet() else setOf(AppConfig.DEFAULT_SUBSCRIPTION_ID)
    }

    fun filter(rows: List<SumrakHomeRow>, query: String): List<SumrakHomeRow> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return rows
        val out = mutableListOf<SumrakHomeRow>()
        var i = 0
        while (i < rows.size) {
            when (val row = rows[i]) {
                is SumrakHomeRow.GroupHeader -> {
                    val servers = mutableListOf<SumrakHomeRow.Server>()
                    var j = i + 1
                    while (j < rows.size) {
                        val next = rows[j]
                        if (next is SumrakHomeRow.Server && next.subscriptionId == row.subscriptionId) {
                            servers.add(next)
                            j++
                        } else {
                            break
                        }
                    }
                    val matching = servers.filter { serverRow ->
                        val profile = serverRow.cache.profile
                        val name = ServerDisplayName.fromProfile(profile.remarks, profile.server).lowercase()
                        val protocol = SumrakServerProtocol.format(profile).lowercase()
                        name.contains(q) || protocol.contains(q)
                    }
                    if (matching.isNotEmpty() || row.title.lowercase().contains(q)) {
                        out += row.copy(expanded = true)
                        matching.forEachIndexed { index, serverRow ->
                            out += serverRow.copy(isLastInGroup = index == matching.lastIndex)
                        }
                    }
                    i = j
                }
                else -> i++
            }
        }
        return out
    }
}