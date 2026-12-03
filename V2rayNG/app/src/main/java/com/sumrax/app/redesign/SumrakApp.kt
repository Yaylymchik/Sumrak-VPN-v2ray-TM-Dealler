package com.sumrax.app.redesign

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.util.Locale

private enum class Tab(val title: String, val symbol: String) {
    HOME("Главная", "⌂"),
    SERVERS("Серверы", "☷"),
    SETTINGS("Настройки", "⚙"),
}

@Composable
fun SumrakApp(state: VpnUiState, actions: VpnUiActions) {
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var importing by rememberSaveable { mutableStateOf(false) }

    fun openImport() {
        if (state.importState != ImportUi.Busy) actions.resetImportResult()
        importing = true
    }

    BackHandler(enabled = importing || tab != Tab.HOME) {
        if (importing) {
            importing = false
        } else {
            tab = Tab.HOME
        }
    }

    SumrakTheme {
        Scaffold(
            containerColor = Night,
            bottomBar = {
                if (!importing) {
                    NavigationBar(containerColor = Panel) {
                        Tab.entries.forEach { item ->
                            NavigationBarItem(
                                selected = tab == item,
                                onClick = { tab = item },
                                icon = { Text(item.symbol) },
                                label = { Text(item.title) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = Gold,
                                    selectedTextColor = Gold,
                                    indicatorColor = Gold.copy(alpha = 0.11f),
                                    unselectedIconColor = Muted,
                                    unselectedTextColor = Muted,
                                ),
                            )
                        }
                    }
                }
            },
        ) { padding ->
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
            ) {
                when {
                    importing -> ImportScreen(state.importState, actions) {
                        importing = false
                    }
                    tab == Tab.HOME -> HomeScreen(
                        state,
                        actions,
                        ::openImport,
                        showServers = { tab = Tab.SERVERS },
                    )
                    tab == Tab.SERVERS -> ServersScreen(state, actions, ::openImport)
                    else -> SettingsScreen(state, actions, ::openImport)
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(
    state: VpnUiState,
    actions: VpnUiActions,
    openImport: () -> Unit,
    showServers: () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val session = state.session
    val active = session as? SessionUi.Active
    val selected = state.servers.find { it.id == state.selectedServerId }
    val busy = session == SessionUi.Connecting ||
        session == SessionUi.Reconnecting ||
        session == SessionUi.Disconnecting

    val status = when (session) {
        SessionUi.Idle -> "Отключено"
        SessionUi.Connecting -> "Подключение…"
        SessionUi.Reconnecting -> "Переподключение…"
        SessionUi.Disconnecting -> "Отключение…"
        is SessionUi.Failed -> "Ошибка подключения"
        is SessionUi.Active ->
            if (session.trafficMode == TrafficMode.VPN) "VPN подключён"
            else "Прокси запущен"
    }

    val actionLabel = when {
        active != null -> "Отключить"
        busy -> status
        state.servers.isEmpty() -> "Добавить подписку"
        state.serverMode == ServerMode.MANUAL && selected == null -> "Выбрать сервер"
        session is SessionUi.Failed -> "Повторить"
        else -> "Подключить"
    }

    val primaryAction: () -> Unit = {
        when {
            active != null -> actions.disconnect()
            state.servers.isEmpty() -> openImport()
            state.serverMode == ServerMode.MANUAL && selected == null -> showServers()
            else -> actions.connect()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "Sumrak VPN",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        PowerButton(session, !busy, actionLabel, primaryAction)
        Text(status, style = MaterialTheme.typography.headlineSmall)
        if (active != null) {
            Text(active.serverName, color = Muted, textAlign = TextAlign.Center)
            SessionTimer(active.startedAtElapsedMs)
        } else if (session is SessionUi.Failed) {
            Text(session.reason, color = Danger, textAlign = TextAlign.Center)
        }

        TextButton(onClick = primaryAction, enabled = !busy) { Text(actionLabel) }

        ModePicker(
            options = ServerMode.entries.toList(),
            selected = state.serverMode,
            enabled = active == null && !busy,
            label = { if (it == ServerMode.AUTO) "Авто" else "Вручную" },
            onSelect = actions::setServerMode,
        )

        if (active == null && selected != null && state.serverMode == ServerMode.MANUAL) {
            TextButton(onClick = showServers) { Text(selected.name) }
        }

        val sub = state.subscription
        if (sub == null) {
            GlassPanel {
                Text("Моя подписка", fontWeight = FontWeight.Bold)
                Text("Подписка ещё не добавлена", color = Muted)
                Button(onClick = openImport) { Text("Добавить подписку") }
            }
        } else {
            GlassPanel {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded }
                        .heightIn(min = 52.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Моя подписка", fontWeight = FontWeight.Bold)
                        Text(sub.name, color = Muted)
                    }
                    Text(if (expanded) "Свернуть" else "Раскрыть", color = Gold)
                }
                SubscriptionDates(sub)
                if (expanded) {
                    HorizontalDivider(color = Line)
                    state.servers.take(3).forEach { server ->
                        Text(server.name, color = Ink)
                    }
                    if (state.servers.isEmpty()) Text("Список серверов пуст", color = Muted)
                    TextButton(onClick = showServers) {
                        Text("Все серверы · ${state.servers.size}")
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionTimer(startedAt: Long) {
    val seconds by produceState(0L, startedAt) {
        while (true) {
            val elapsed = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0)
            value = elapsed / 1000
            delay(1000 - elapsed % 1000)
        }
    }
    Text(
        String.format(
            Locale.ROOT,
            "%02d:%02d:%02d",
            seconds / 3600,
            seconds / 60 % 60,
            seconds % 60,
        ),
        color = Gold,
        style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
internal fun SubscriptionDates(sub: SubscriptionUi) {
    if (sub.expired) Text("Срок подписки истёк", color = Danger)
    sub.expiresText?.let { Text("Срок действия · $it", color = Muted) }
    sub.updatedText?.let { Text("Обновлено · $it", color = Muted) }
}

@Composable
internal fun <T> ModePicker(
    options: List<T>,
    selected: T,
    enabled: Boolean,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { item ->
            FilterChip(
                selected = item == selected,
                onClick = { onSelect(item) },
                enabled = enabled,
                label = { Text(label(item)) },
            )
        }
    }
}