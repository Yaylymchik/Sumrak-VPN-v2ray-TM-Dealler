package com.v2ray.ang.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseApkAssetPickerTest {

    @Test
    fun playstore_prefers_non_fdroid_universal_when_both_present() {
        val assets = listOf(
            "SumrakVPN_2.2.23-fdroid_universal.apk",
            "SumrakVPN_2.2.23_universal.apk",
        )
        assertEquals(
            "SumrakVPN_2.2.23_universal.apk",
            ReleaseApkAssetPicker.pick(playstoreDistribution = true, assets),
        )
    }

    @Test
    fun playstore_does_not_fallback_to_fdroid_only_release() {
        val assets = listOf(
            "SumrakVPN_2.2.23-fdroid_universal.apk",
            "SumrakVPN_2.2.23-fdroid_arm64-v8a.apk",
        )
        assertNull(ReleaseApkAssetPicker.pick(playstoreDistribution = true, assets))
    }

    @Test
    fun fdroid_picks_fdroid_assets() {
        val assets = listOf(
            "SumrakVPN_2.2.23_universal.apk",
            "SumrakVPN_2.2.23-fdroid_universal.apk",
        )
        assertEquals(
            "SumrakVPN_2.2.23-fdroid_universal.apk",
            ReleaseApkAssetPicker.pick(playstoreDistribution = false, assets),
        )
    }

    @Test
    fun detects_distribution_from_flavor_and_application_id() {
        assertEquals(true, ReleaseApkAssetPicker.isPlaystoreDistribution("playstore", "com.sumrax.app"))
        assertEquals(false, ReleaseApkAssetPicker.isPlaystoreDistribution("fdroid", "com.sumrax.app.fdroid"))
    }
}