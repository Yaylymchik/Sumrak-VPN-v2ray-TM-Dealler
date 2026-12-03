package com.sumrax.app.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun ServersScreen(
    state: VpnUiState,
    actions: VpnUiActions,
    openImport: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf<String?>(null) }

    val groups = remember(state.servers) {
        state.servers.map { it.group }.filter { it.isNotBlank() }.distinct().sorted()
    }
    val activeGroup = group?.takeIf { it in groups }
    val visible = remember(state.servers, query, activeGroup) {
        val needle = query.trim()
        state.servers.filter {
            (activeGroup == null || it.group == activeGroup) &&
                (
                    it.name.contains(needle, ignoreCase = true) ||
                        it.group.contains(needle, ignoreCase = true)
                    )
        }
    }
    val selectable = state.session == SessionUi.Idle || state.session is SessionUi.Failed

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Серверы",
                Modifier.weight(1f),
                style = MaterialTheme.typography.headlineMedium,
            )
            TextButton(onClick = openImport) { Text("Импорт") }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Поиск по серверу или группе") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        if (groups.isNotEmpty()) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = activeGroup == null,
                    onClick = { group = null },
                    label = { Text("Все") },
                )
                groups.forEach { name ->
                    FilterChip(
                        selected = activeGroup == name,
                        onClick = { group = name },
                        label = { Text(name) },
                    )
                }
            }
        }

        if (!selectable) {
            Text("Для смены сервера отключите текущее соединение.", color = Muted)
        }
        when {
            state.servers.isEmpty() -> GlassPanel {
                Text("Пока нет серверов", fontWeight = FontWeight.Bold)
                androidx.compose.material3.Button(onClick = openImport) { Text("Добавить подписку") }
            }
            visible.isEmpty() -> GlassPanel {
                Text("Совпадений нет")
                TextButton(onClick = { query = ""; group = null }) {
                    Text("Сбросить фильтры")
                }
            }
            else -> LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 20.dp),
            ) {
                items(visible, key = { it.id }) { server ->
                    val selected = server.id == state.selectedServerId
                    GlassPanel(
                        Modifier.clickable(enabled = selectable) {
                            actions.selectServer(server.id)
                        },
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(3.dp, 38.dp)
                                    .background(
                                        if (selected) Gold else Color.Transparent,
                                        RoundedCornerShape(2.dp),
                                    ),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(server.name, fontWeight = FontWeight.SemiBold)
                                if (server.group.isNotBlank()) Text(server.group, color = Muted)
                                if (selected) Text("Выбран", color = Gold)
                            }
                            server.latencyMs?.let { Text("$it мс", color = Muted) }
                        }
                    }
                }
            }
        }
    }
}