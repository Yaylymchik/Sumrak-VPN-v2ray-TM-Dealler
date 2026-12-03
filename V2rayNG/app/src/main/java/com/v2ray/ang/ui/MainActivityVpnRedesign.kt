package com.v2ray.ang.ui

import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.isVisible
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.sumrax.app.redesign.SumrakApp
import com.sumrax.app.redesign.VpnRedesignHost
import com.sumrax.app.redesign.VpnSessionOverlay
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.handler.MmkvManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun MainActivity.setupComposeRedesignIfEnabled() {
    if (!MmkvManager.decodeSettingsBool(AppConfig.PREF_COMPOSE_REDESIGN, false)) return
    binding.jumpjumpHomeInclude.root.isVisible = false
    binding.composeRedesignRoot.isVisible = true
    binding.composeRedesignRoot.setViewCompositionStrategy(
        ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed,
    )
    binding.composeRedesignRoot.setContent {
        val state by vpnRedesignViewModel.uiState.collectAsStateWithLifecycle()
        SumrakApp(state, vpnRedesignViewModel)
    }
    attachVpnRedesignHost()
    syncVpnRedesignOverlay()
}

internal fun MainActivity.attachVpnRedesignHost() {
    vpnRedesignViewModel.attach(
        object : VpnRedesignHost {
            override fun connect() {
                val running = CoreServiceManager.isRunning()
                if (!running) handleFabAction()
            }

            override fun disconnect() {
                if (CoreServiceManager.isRunning()) handleFabAction()
            }

            override fun refreshAllSubscriptions(onFinished: (String?) -> Unit) {
                lifecycleScope.launch(Dispatchers.IO) {
                    val result = mainViewModel.updateConfigViaSubAll()
                    delay(300L)
                    withContext(Dispatchers.Main) {
                        val message = when {
                            result.successCount + result.failureCount + result.skipCount == 0 ->
                                getString(R.string.title_update_subscription_no_subscription)
                            result.configCount > 0 ->
                                getString(R.string.result_subscription_updated, result.configCount)
                            else -> getString(
                                R.string.title_update_subscription_result,
                                result.configCount,
                                result.successCount,
                                result.failureCount,
                                result.skipCount,
                            )
                        }
                        if (result.configCount > 0) {
                            mainViewModel.reloadServerList()
                            refreshGroupTabTitles()
                            refreshPickerList()
                        }
                        onFinished(message)
                    }
                }
            }
        },
    )
}

internal fun MainActivity.syncVpnRedesignOverlay() {
    if (!MmkvManager.decodeSettingsBool(AppConfig.PREF_COMPOSE_REDESIGN, false)) return
    val overlay = VpnSessionOverlay(
        connecting = connectionUiState == MainActivity.ConnectionUiState.CONNECTING,
        failedReason = if (connectionUiState == MainActivity.ConnectionUiState.ERROR) {
            connectionErrorMessage
        } else {
            null
        },
    )
    vpnRedesignViewModel.pushOverlay(overlay)
    vpnRedesignViewModel.refresh()
}