package com.v2ray.ang.util

import android.content.Context
import com.v2ray.ang.R
import com.v2ray.ang.dto.entities.ServerAffiliationInfo
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.handler.MmkvManager
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Remaining-day counters for the home UI.
 *
 * Priority (like Happ):
 * 1. Subscription `expire` from `subscription-userinfo`
 * 2. Fallback: day counters embedded in profile remarks (e.g. "Работает 23 дн")
 */
object ProfileDaysCountdown {

    fun daysFromExpireUnix(expireUnixSec: Long): Int? {
        if (expireUnixSec <= 0L) return null
        val zone = ZoneId.systemDefault()
        val expiryDate = Instant.ofEpochSecond(expireUnixSec).atZone(zone).toLocalDate()
        val today = LocalDate.now(zone)
        return ChronoUnit.DAYS.between(today, expiryDate).toInt()
    }

    fun daysFromSubscription(sub: SubscriptionItem?): Int? {
        if (sub == null) return null
        return daysFromExpireUnix(sub.expire)
    }

    /**
     * Remaining days for a subscription group: provider expire first, then profile remarks.
     */
    fun resolveForSubscription(subscriptionId: String): Int? {
        if (subscriptionId.isBlank()) return null
        val sub = MmkvManager.decodeSubscription(subscriptionId)
        daysFromSubscription(sub)?.let { return it }
        for (guid in MmkvManager.decodeServerList(subscriptionId)) {
            val profile = MmkvManager.decodeServerConfig(guid) ?: continue
            resolve(profile.remarks, subscriptionId, guid)?.let { return it }
        }
        return null
    }

    fun resolve(remarks: String?, subscriptionId: String? = null, guid: String? = null): Int? {
        val raw = ProfileRemarkParser.parseRemainingDays(remarks) ?: return null
        val now = System.currentTimeMillis()

        val subId = subscriptionId?.takeIf { it.isNotBlank() }
            ?: guid?.takeIf { it.isNotBlank() }?.let { MmkvManager.decodeServerConfig(it)?.subscriptionId }
                ?.takeIf { it.isNotBlank() }

        if (!subId.isNullOrBlank()) {
            val sub = MmkvManager.decodeSubscription(subId) ?: return raw
            // Prefer absolute expire from the subscription itself when present.
            daysFromSubscription(sub)?.let { return it }
            return persistAndCompute(
                raw = raw,
                baseline = sub.daysBaseline,
                rawAtCapture = sub.daysRawAtCapture,
                capturedAt = sub.daysCapturedAt,
                now = now,
                save = { baseline, rawCap, captured ->
                    sub.daysBaseline = baseline
                    sub.daysRawAtCapture = rawCap
                    sub.daysCapturedAt = captured
                    MmkvManager.encodeSubscription(subId, sub)
                }
            )
        }

        if (!guid.isNullOrBlank()) {
            val aff = MmkvManager.decodeServerAffiliationInfo(guid) ?: ServerAffiliationInfo()
            return persistAndCompute(
                raw = raw,
                baseline = aff.daysBaseline,
                rawAtCapture = aff.daysRawAtCapture,
                capturedAt = aff.daysCapturedAt,
                now = now,
                save = { baseline, rawCap, captured ->
                    aff.daysBaseline = baseline
                    aff.daysRawAtCapture = rawCap
                    aff.daysCapturedAt = captured
                    MmkvManager.encodeServerAffiliationInfo(guid, aff)
                }
            )
        }

        return raw
    }

    private fun persistAndCompute(
        raw: Int,
        baseline: Int?,
        rawAtCapture: Int?,
        capturedAt: Long,
        now: Long,
        save: (baseline: Int, rawAtCapture: Int, capturedAt: Long) -> Unit
    ): Int {
        val needReset = baseline == null ||
            rawAtCapture == null ||
            capturedAt <= 0L ||
            rawAtCapture != raw

        if (needReset) {
            val start = startOfLocalDay(now)
            save(raw, raw, start)
            return raw
        }

        val elapsed = daysElapsed(capturedAt, now)
        return (baseline - elapsed).coerceAtLeast(0)
    }

    private fun startOfLocalDay(epochMs: Long): Long {
        val zone = ZoneId.systemDefault()
        return Instant.ofEpochMilli(epochMs)
            .atZone(zone)
            .toLocalDate()
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli()
    }

    fun estimateExpiryDateForSubscription(subscriptionId: String?): LocalDate? {
        if (subscriptionId.isNullOrBlank()) return null
        val sub = MmkvManager.decodeSubscription(subscriptionId)
        if (sub != null && sub.expire > 0L) {
            return Instant.ofEpochSecond(sub.expire)
                .atZone(ZoneId.systemDefault())
                .toLocalDate()
        }
        for (guid in MmkvManager.decodeServerList(subscriptionId)) {
            val profile = MmkvManager.decodeServerConfig(guid) ?: continue
            estimateExpiryDate(profile.remarks, subscriptionId, guid)?.let { return it }
        }
        return null
    }

    /** Rough calendar expiry from live remaining days (for UI hints). */
    fun estimateExpiryDate(
        remarks: String?,
        subscriptionId: String? = null,
        guid: String? = null,
    ): LocalDate? {
        subscriptionId?.takeIf { it.isNotBlank() }?.let { subId ->
            val sub = MmkvManager.decodeSubscription(subId)
            if (sub != null && sub.expire > 0L) {
                return Instant.ofEpochSecond(sub.expire)
                    .atZone(ZoneId.systemDefault())
                    .toLocalDate()
            }
        }
        val remaining = resolve(remarks, subscriptionId, guid) ?: return null
        return LocalDate.now(ZoneId.systemDefault()).plusDays(remaining.toLong())
    }

    fun formatExpiryDate(date: LocalDate): String {
        return date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
    }

    fun formatDaysLabel(context: Context, days: Int): String {
        return when {
            days < 0 -> context.getString(R.string.sumrax_subscription_expired)
            days == 0 -> context.getString(R.string.sumrax_subscription_expires_today)
            else -> context.getString(R.string.sumrax_group_days_left, days)
        }
    }

    fun groupDaysLabel(context: Context, subscriptionId: String): String? {
        val days = resolveForSubscription(subscriptionId) ?: return null
        return formatDaysLabel(context, days)
    }

    private fun daysElapsed(fromEpochMs: Long, toEpochMs: Long): Int {
        val zone = ZoneId.systemDefault()
        val start = Instant.ofEpochMilli(fromEpochMs).atZone(zone).toLocalDate()
        val end = Instant.ofEpochMilli(toEpochMs).atZone(zone).toLocalDate()
        return ChronoUnit.DAYS.between(start, end).toInt().coerceAtLeast(0)
    }
}
