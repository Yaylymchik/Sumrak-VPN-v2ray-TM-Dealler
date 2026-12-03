package com.sumrax.app.redesign

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview

private object PreviewActions : VpnUiActions {
    override fun connect() = Unit

    override fun disconnect() = Unit

    override fun selectServer(id: String) = Unit

    override fun setServerMode(mode: ServerMode) = Unit

    override fun setTrafficMode(mode: TrafficMode) = Unit

    override fun setSmartFallback(enabled: Boolean) = Unit

    override fun refreshSubscription() = Unit

    override fun importSubscription(input: String) = Unit

    override fun resetImportResult() = Unit
}

@Preview(showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun ConnectedHomePreview() {
    val servers = listOf(
        ServerUi("de-1", "Франкфурт", "Европа", 48),
        ServerUi("fi-1", "Хельсинки", "Европа", 64),
        ServerUi("sg-1", "Сингапур", "Азия", 112),
    )
    SumrakApp(
        state = VpnUiState(
            servers = servers,
            selectedServerId = "de-1",
            subscription = SubscriptionUi(
                name = "Sumrak Personal",
                expiresText = "31 декабря",
                updatedText = "сегодня, 14:30",
            ),
            session = SessionUi.Active(
                serverName = "Франкфурт",
                trafficMode = TrafficMode.VPN,
                startedAtElapsedMs = SystemClock.elapsedRealtime() - 83_000,
            ),
        ),
        actions = PreviewActions,
    )
}

@Preview(showBackground = true, widthDp = 360, heightDp = 740)
@Composable
private fun FirstLaunchPreview() {
    SumrakApp(VpnUiState(), PreviewActions)
}