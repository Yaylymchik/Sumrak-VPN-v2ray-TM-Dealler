package com.v2ray.ang.handler

import android.net.Uri
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.UrlContentRequest
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.LogUtil

/**
 * Happ-style routing profile import ([happ://routing/...](https://www.happ.su/main/dev-docs/routing)).
 */
object HappRoutingImporter {

    fun matches(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "happ" && scheme != "sumrax") return false
        return uri.host?.lowercase() == "routing"
    }

  /**
     * Handles happ://routing/add?url=... (and /onadd). Returns true when handled.
     */
    fun importFromUri(uri: Uri): Boolean {
        if (!matches(uri)) return false
        val action = uri.path?.trim('/')?.lowercase().orEmpty().ifBlank { "add" }
        if (action !in setOf("add", "onadd", "on")) return false
        val rulesetUrl = uri.getQueryParameter("url")?.trim().orEmpty()
        if (rulesetUrl.isEmpty()) {
            LogUtil.w(AppConfig.TAG, "Happ routing deeplink missing url parameter")
            return false
        }
        return importRulesetsFromUrl(rulesetUrl)
    }

    fun importRulesetsFromUrl(url: String): Boolean {
        return try {
            val body = HttpUtil.getUrlContent(
                UrlContentRequest(
                    url = url,
                    userAgent = AppConfig.DEFAULT_USER_AGENT,
                    timeout = 15_000,
                ),
            ) ?: return false
            SettingsManager.resetRoutingRulesets(body)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to import Happ routing profile from $url", e)
            false
        }
    }
}