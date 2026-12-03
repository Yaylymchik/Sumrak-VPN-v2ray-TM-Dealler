package com.v2ray.ang.util

import android.content.Context
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R

object SubscriptionDisplayNames {
    fun title(context: Context, subscriptionId: String, remarks: String): String {
        return when {
            subscriptionId == AppConfig.DEFAULT_SUBSCRIPTION_ID ->
                context.getString(R.string.sumrax_group_my_servers)
            remarks.trim().equals(AppConfig.SUBSCRIPTION_IMPORT_SUB_REMARKS, ignoreCase = true) ->
                context.getString(R.string.sumrax_group_subscription)
            remarks.isBlank() -> context.getString(R.string.sumrax_group_subscription)
            else -> remarks
        }
    }
}