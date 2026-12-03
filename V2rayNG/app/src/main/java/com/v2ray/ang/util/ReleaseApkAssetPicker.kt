package com.v2ray.ang.util

import android.os.Build
import com.v2ray.ang.BuildConfig

/**
 * Picks a GitHub release APK asset matching this app distribution (playstore vs F-Droid).
 */
object ReleaseApkAssetPicker {

    fun isPlaystoreDistribution(): Boolean =
        isPlaystoreDistribution(BuildConfig.FLAVOR, BuildConfig.APPLICATION_ID)

    fun isPlaystoreDistribution(flavor: String, applicationId: String): Boolean =
        when (flavor.lowercase()) {
            "playstore" -> true
            "fdroid" -> false
            else -> !applicationId.endsWith(".fdroid", ignoreCase = true)
        }

    fun isFdroidAssetName(assetName: String): Boolean {
        val lower = assetName.lowercase()
        return lower.contains("-fdroid") || lower.contains("_fdroid_") || lower.contains("_fdroid.")
    }

    /**
     * @param assetNames release asset file names ending with .apk
     * @return chosen asset name or null if none match this distribution
     */
    fun pick(playstoreDistribution: Boolean, assetNames: List<String>): String? {
        val apks = assetNames.filter { it.endsWith(".apk", ignoreCase = true) }
        if (apks.isEmpty()) return null

        val pool = apks.filter { isFdroidAssetName(it) == !playstoreDistribution }
        if (pool.isEmpty()) return null

        val abi = preferredAbiSuffix()
        if (abi != null) {
            pool.firstOrNull { it.contains(abi, ignoreCase = true) }?.let { return it }
        }
        return pool.firstOrNull { it.contains("universal", ignoreCase = true) }
            ?: pool.firstOrNull { it.contains("arm64-v8a", ignoreCase = true) }
            ?: pool.firstOrNull { it.contains("arm64", ignoreCase = true) }
            ?: pool.firstOrNull()
    }

    private fun preferredAbiSuffix(): String? {
        val abis = Build.SUPPORTED_ABIS ?: return null
        return when {
            abis.any { it.equals("arm64-v8a", ignoreCase = true) } -> "arm64-v8a"
            abis.any { it.equals("armeabi-v7a", ignoreCase = true) } -> "armeabi-v7a"
            abis.any { it.equals("x86_64", ignoreCase = true) } -> "x86_64"
            abis.any { it.equals("x86", ignoreCase = true) } -> "x86"
            else -> null
        }
    }
}