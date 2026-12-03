package com.v2ray.ang.util

import android.content.Context
import android.content.pm.PackageManager
import com.v2ray.ang.AppConfig
import java.io.File

object ApkPackageVerifier {

    /** Returns true when APK [packageName] matches [expectedPackageName] (typically current app). */
    fun matchesPackage(context: Context, apkFile: File, expectedPackageName: String = context.packageName): Boolean {
        if (!apkFile.isFile || apkFile.length() <= 0L) return false
        val archive = context.packageManager.getPackageArchiveInfo(
            apkFile.absolutePath,
            PackageManager.GET_ACTIVITIES,
        )
        if (archive == null) {
            LogUtil.w(AppConfig.TAG, "ApkPackageVerifier: unreadable APK ${apkFile.name}")
            return false
        }
        archive.applicationInfo?.let { info ->
            info.sourceDir = apkFile.absolutePath
            info.publicSourceDir = apkFile.absolutePath
        }
        if (archive.packageName != expectedPackageName) {
            LogUtil.w(
                AppConfig.TAG,
                "ApkPackageVerifier: reject ${archive.packageName}, expected $expectedPackageName",
            )
            return false
        }
        return true
    }
}