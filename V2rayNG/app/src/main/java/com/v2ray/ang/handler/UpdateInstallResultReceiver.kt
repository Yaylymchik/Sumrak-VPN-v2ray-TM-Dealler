package com.v2ray.ang.handler

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.annotation.RequiresApi
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.enums.NotificationChannelType
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.NotificationHelper
import java.io.File

class UpdateInstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val version = intent.getStringExtra(VERSION) ?: return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_SUCCESS ->
                NotificationHelper.cancel(NotificationChannelType.APP_UPDATE, context)

            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm == null) {
                    offerCachedApk(context, version)
                    return
                }
                val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, 0)
                val tap = PendingIntent.getActivity(
                    context,
                    sessionId,
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                NotificationHelper.notifyWithAction(
                    NotificationChannelType.APP_UPDATE,
                    context,
                    context.getString(R.string.notification_app_update_ready_title, version),
                    context.getString(R.string.notification_app_update_ready_body),
                    context.getString(R.string.notification_app_update_install),
                    tap,
                )
            }
            else -> {
                LogUtil.w(AppConfig.TAG, "Update install ended with status $status")
                offerCachedApk(context, version)
            }
        }
    }

    private fun offerCachedApk(context: Context, version: String) {
        val apk = AppUpdateRunner.apkFileForVersion(context, version)
        if (apk.isFile) AppUpdateRunner.notifyInstallReady(context, version, apk)
    }

    companion object {
        private const val VERSION = "release_version"

        @RequiresApi(Build.VERSION_CODES.S)
        internal fun submit(context: Context, apk: File, version: String): Boolean {
            val installer = context.packageManager.packageInstaller
            var id: Int? = null
            return try {
                if (installer.mySessions.any { it.appPackageName == context.packageName && it.isSealed }) {
                    return true
                }
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(context.packageName)
                params.setSize(apk.length())
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                val sessionId = installer.createSession(params)
                id = sessionId
                installer.openSession(sessionId).use { session ->
                    session.openWrite("base.apk", 0, apk.length()).use { output ->
                        apk.inputStream().use { input -> input.copyTo(output) }
                        session.fsync(output)
                    }
                    val result = Intent(context, UpdateInstallResultReceiver::class.java)
                        .putExtra(VERSION, version)
                    val callback = PendingIntent.getBroadcast(
                        context,
                        sessionId,
                        result,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                    )
                    session.commit(callback.intentSender)
                }
                true
            } catch (e: Exception) {
                id?.let { runCatching { installer.abandonSession(it) } }
                LogUtil.e(AppConfig.TAG, "Could not submit APK to PackageInstaller", e)
                false
            }
        }
    }
}