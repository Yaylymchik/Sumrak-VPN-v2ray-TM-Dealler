package com.sumrax.app.redesign

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Отдельная точка входа для предпросмотра Compose UI (без launcher).
 * Запуск: adb shell am start -n com.sumrax.app/.redesign.SumrakRedesignActivity
 */
class SumrakRedesignActivity : ComponentActivity() {

    private val viewModel: VpnRedesignViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel.refresh()
        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            SumrakApp(state, viewModel)
        }
    }
}