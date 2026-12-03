package com.sumrax.app.redesign

enum class ServerMode { AUTO, MANUAL }

enum class TrafficMode { VPN, PROXY }

data class ServerUi(
    val id: String,
    val name: String,
    val group: String = "",
    val latencyMs: Int? = null,
)

data class SubscriptionUi(
    val name: String,
    val expiresText: String? = null,
    val updatedText: String? = null,
    val expired: Boolean = false,
)

sealed interface SessionUi {
    data object Idle : SessionUi

    data object Connecting : SessionUi

    data object Reconnecting : SessionUi

    data object Disconnecting : SessionUi

    data class Active(
        val serverName: String,
        val trafficMode: TrafficMode,
        // Время начала сеанса по SystemClock.elapsedRealtime().
        val startedAtElapsedMs: Long,
    ) : SessionUi

    data class Failed(val reason: String) : SessionUi
}

sealed interface ImportUi {
    data object Ready : ImportUi

    data object Busy : ImportUi

    data class Done(val added: Int, val total: Int) : ImportUi

    data class Failed(val reason: String) : ImportUi
}

data class VpnUiState(
    val session: SessionUi = SessionUi.Idle,
    val servers: List<ServerUi> = emptyList(),
    val selectedServerId: String? = null,
    val subscription: SubscriptionUi? = null,
    val serverMode: ServerMode = ServerMode.AUTO,
    val trafficMode: TrafficMode = TrafficMode.VPN,
    val smartFallback: Boolean = true,
    val refreshing: Boolean = false,
    val refreshMessage: String? = null,
    val importState: ImportUi = ImportUi.Ready,
)

// Реализуется в Activity или в адаптере к существующей ViewModel.
// Команды возвращают управление сразу. Результат приходит через VpnUiState.
interface VpnUiActions {
    fun connect()

    fun disconnect()

    fun selectServer(id: String)

    fun setServerMode(mode: ServerMode)

    fun setTrafficMode(mode: TrafficMode)

    fun setSmartFallback(enabled: Boolean)

    fun refreshSubscription()

    fun importSubscription(input: String)

    fun resetImportResult()
}