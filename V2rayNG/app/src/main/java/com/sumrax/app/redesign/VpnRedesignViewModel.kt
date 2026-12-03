package com.sumrax.app.redesign

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.handler.AngConfigManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

class VpnRedesignViewModel(application: Application) : AndroidViewModel(application), VpnUiActions {

    private val _uiState = MutableStateFlow(VpnUiState())
    val uiState: StateFlow<VpnUiState> = _uiState.asStateFlow()

    private var hostRef = WeakReference<VpnRedesignHost>(null)
  private var overlay = VpnSessionOverlay()
    private var refreshMessage: String? = null
    private val importInFlight = AtomicBoolean(false)

    fun attach(host: VpnRedesignHost) {
        hostRef = WeakReference(host)
        publish()
    }

    fun pushOverlay(overlay: VpnSessionOverlay) {
        this.overlay = overlay
        publish()
    }

    fun refresh() {
        publish()
    }

    private fun publish() {
        _uiState.value = VpnUiMapper.map(
            getApplication(),
            overlay,
            _uiState.value.importState,
            _uiState.value.refreshing,
            refreshMessage,
        )
    }

    override fun connect() {
        hostRef.get()?.connect() ?: publish()
    }

    override fun disconnect() {
        hostRef.get()?.disconnect() ?: publish()
    }

    override fun selectServer(id: String) {
        MmkvManager.setSelectServer(id)
        SettingsManager.setConnectionMode(false)
        publish()
    }

    override fun setServerMode(mode: ServerMode) {
        SettingsManager.setConnectionMode(mode == ServerMode.AUTO)
        publish()
    }

    override fun setTrafficMode(mode: TrafficMode) {
        SettingsManager.setVpnMode(mode == TrafficMode.VPN)
        publish()
    }

    override fun setSmartFallback(enabled: Boolean) {
        SettingsManager.setSmartFallbackEnabled(enabled)
        publish()
    }

    override fun refreshSubscription() {
        val host = hostRef.get() ?: return
        if (_uiState.value.refreshing) return
        _uiState.value = _uiState.value.copy(refreshing = true)
        host.refreshAllSubscriptions { message ->
            refreshMessage = message
            _uiState.value = _uiState.value.copy(refreshing = false, refreshMessage = message)
            publish()
        }
    }

    override fun importSubscription(input: String) {
        if (input.isBlank() || importInFlight.getAndSet(true)) return
        _uiState.value = _uiState.value.copy(importState = ImportUi.Busy)
        val app = getApplication<Application>()
        viewModelScope.launch {
            val (count, countSub) = withContext(Dispatchers.IO) {
                AngConfigManager.importBatchConfig(
                    input,
                    AppConfig.DEFAULT_SUBSCRIPTION_ID,
                    true,
                )
            }
            importInFlight.set(false)
            val result = when {
                count > 0 -> ImportUi.Done(count, count)
                countSub > 0 -> ImportUi.Done(countSub, countSub)
                else -> ImportUi.Failed(app.getString(R.string.toast_failure))
            }
            _uiState.value = _uiState.value.copy(importState = result)
            publish()
        }
    }

    override fun resetImportResult() {
        _uiState.value = _uiState.value.copy(importState = ImportUi.Ready)
    }
}