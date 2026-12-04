package com.v2ray.ang.util

import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.handler.SubscriptionMetaApplier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ProfileDaysCountdownTest {

    @Test
    fun daysFromExpireUnix_countsCalendarDays() {
        val zone = ZoneId.systemDefault()
        val target = LocalDate.now(zone).plusDays(23)
        val expire = target.atStartOfDay(zone).toEpochSecond()
        assertEquals(23, ProfileDaysCountdown.daysFromExpireUnix(expire))
    }

    @Test
    fun daysFromExpireUnix_negativeWhenExpired() {
        val zone = ZoneId.systemDefault()
        val target = LocalDate.now(zone).minusDays(2)
        val expire = target.atStartOfDay(zone).toEpochSecond()
        assertEquals(-2, ProfileDaysCountdown.daysFromExpireUnix(expire))
    }

    @Test
    fun daysFromExpireUnix_nullWhenMissing() {
        assertNull(ProfileDaysCountdown.daysFromExpireUnix(0L))
        assertNull(ProfileDaysCountdown.daysFromExpireUnix(-1L))
    }

    @Test
    fun metaApplier_parsesUserinfoFromHeader() {
        val sub = SubscriptionItem()
        SubscriptionMetaApplier.apply(
            subItem = sub,
            headers = mapOf(
                "subscription-userinfo" to "upload=10; download=20; total=600; expire=1790951622",
            ),
        )
        assertEquals(1790951622L, sub.expire)
        assertEquals(30L, sub.bytesUsed)
        assertEquals(600L, sub.bytesTotal)
    }

    @Test
    fun metaApplier_parsesUserinfoFromBody() {
        val sub = SubscriptionItem()
        SubscriptionMetaApplier.apply(
            subItem = sub,
            headers = emptyMap(),
            body = """
                #subscription-userinfo: upload=0; download=100; total=0; expire=1790951622
                vless://example
            """.trimIndent(),
        )
        assertEquals(1790951622L, sub.expire)
        assertEquals(100L, sub.bytesUsed)
    }

    @Test
    fun remarkParser_readsRabotaetDays() {
        assertEquals(23, ProfileRemarkParser.parseRemainingDays("M-Pulse Работает 23 дн"))
        assertEquals(7, ProfileRemarkParser.parseRemainingDays("Works 7 days"))
    }
}
