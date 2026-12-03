package com.sumrax.app.redesign

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun SettingsScreen(
    state: VpnUiState,
    actions: VpnUiActions,
    openImport: () -> Unit,
) {
    val editable = state.session == SessionUi.Idle || state.session is SessionUi.Failed

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Настройки", style = MaterialTheme.typography.headlineMedium)

        GlassPanel {
            Text("Режим подключения", fontWeight = FontWeight.Bold)
            ModePicker(
                options = TrafficMode.entries.toList(),
                selected = state.trafficMode,
                enabled = editable,
                label = { if (it == TrafficMode.VPN) "VPN" else "Прокси" },
                onSelect = actions::setTrafficMode,
            )
            Text(
                if (!editable) {
                    "Для изменения режима отключите соединение."
                } else if (state.trafficMode == TrafficMode.VPN) {
                    "Маршрутизация через системный VPN."
                } else {
                    "Локальный прокси для настроенных приложений."
                },
                color = Muted,
            )
        }

        GlassPanel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Резервный сервер", fontWeight = FontWeight.Bold)
                    Text("Переключаться при сбое в режиме «Авто».", color = Muted)
                }
                Switch(
                    checked = state.smartFallback,
                    onCheckedChange = actions::setSmartFallback,
                    enabled = editable && state.serverMode == ServerMode.AUTO,
                )
            }
        }

        GlassPanel {
            Text("Подписка", fontWeight = FontWeight.Bold)
            state.subscription?.let {
                Text(it.name)
                SubscriptionDates(it)
                OutlinedButton(
                    onClick = actions::refreshSubscription,
                    enabled = !state.refreshing,
                ) {
                    Text(if (state.refreshing) "Обновление…" else "Обновить сейчас")
                }
            }
            state.refreshMessage?.let { Text(it, color = Muted) }
            TextButton(onClick = openImport) { Text("Добавить подписку") }
        }
    }
}

@Composable
internal fun ImportScreen(
    result: ImportUi,
    actions: VpnUiActions,
    back: () -> Unit,
) {
    // Ссылка может содержать токен. Не сохраняем ввод в Bundle.
    var input by remember { mutableStateOf("") }
    val busy = result == ImportUi.Busy

    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        TextButton(onClick = back) { Text("‹ Назад") }
        Text("Импорт", style = MaterialTheme.typography.headlineMedium)
        Text("Вставьте ссылку на подписку или список конфигураций.", color = Muted)

        OutlinedTextField(
            value = input,
            onValueChange = {
                input = it
                if (result != ImportUi.Ready) actions.resetImportResult()
            },
            enabled = !busy,
            label = { Text("Ссылка или конфигурации") },
            minLines = 3,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth(),
        )

        Button(
            enabled = input.isNotBlank() && !busy && result !is ImportUi.Done,
            onClick = { actions.importSubscription(input.trim()) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (busy) "Идёт импорт…" else "Импортировать")
        }

        when (result) {
            ImportUi.Ready -> Unit
            ImportUi.Busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
            is ImportUi.Failed -> GlassPanel {
                Text("Ошибка импорта", color = Danger)
                Text(result.reason)
            }
            is ImportUi.Done -> GlassPanel {
                Text("Добавлено ${result.added} из ${result.total}", color = Gold)
                if (result.added < result.total) {
                    Text("Пропущено записей · ${result.total - result.added}", color = Muted)
                }
                TextButton(onClick = back) { Text("Готово") }
            }
        }
    }
}