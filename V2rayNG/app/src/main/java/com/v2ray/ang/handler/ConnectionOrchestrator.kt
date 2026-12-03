package com.v2ray.ang.handler

import android.os.SystemClock
import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.ProfileAutoSelector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Single in-flight connect / smart-retry / network reconnect coordinator.
 * [cancelAll] must run when the user explicitly disconnects.
 */
class ConnectionOrchestrator(
    private val scope: CoroutineScope,
) {
    private var sessionGeneration = 0L
    private var reconnectJob: Job? = null
    private var smartJob: Job? = null
    @Volatile
    var connectInFlight: Boolean = false
        private set

    fun currentGeneration(): Long = sessionGeneration

    fun cancelAll() {
        sessionGeneration++
        reconnectJob?.cancel()
        reconnectJob = null
        smartJob?.cancel()
        smartJob = null
        connectInFlight = false
    }

    fun scheduleNetworkReconnect(
        debounceMs: Long = AppConfig.NETWORK_RECONNECT_DEBOUNCE_MS,
        onReconnect: () -> Unit,
    ) {
        if (sessionGeneration < 0) return
        val generation = sessionGeneration
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(debounceMs)
            if (!isActive || generation != sessionGeneration) return@launch
            onReconnect()
        }
    }

    fun markConnectStarted() {
        connectInFlight = true
    }

    fun markConnectFinished() {
        connectInFlight = false
    }

    fun beginConnectIfIdle(start: () -> Unit): Boolean {
        if (connectInFlight) return false
        markConnectStarted()
        start()
        return true
    }

    /**
     * After ping, try up to [maxAttempts] servers sorted by ping within [totalTimeoutMs].
     */
    fun runSmartConnectAttempts(
        subscriptionId: String,
        maxAttempts: Int = AppConfig.SMART_CONNECT_MAX_ATTEMPTS,
        totalTimeoutMs: Long = AppConfig.SMART_CONNECT_TOTAL_TIMEOUT_MS,
        tryServer: suspend (ProfileAutoSelector.ReachableProfile, attemptIndex: Int) -> Boolean,
        onProgress: (ProfileAutoSelector.ReachableProfile, attemptIndex: Int) -> Unit,
        onDone: (ProfileAutoSelector.ReachableProfile?) -> Unit,
        onFatal: (reason: SmartAbortReason) -> Unit,
    ) {
        smartJob?.cancel()
        val generation = sessionGeneration
        val deadline = SystemClock.elapsedRealtime() + totalTimeoutMs
        val ranked = ProfileAutoSelector.rankedReachableProfiles(subscriptionId)
        if (ranked.isEmpty()) {
            onDone(null)
            return
        }
        smartJob = scope.launch {
            val tried = mutableSetOf<String>()
            var attempt = 0
            for (candidate in ranked) {
                if (!isActive || generation != sessionGeneration) {
                    onFatal(SmartAbortReason.CANCELLED)
                    return@launch
                }
                if (attempt >= maxAttempts) break
                if (SystemClock.elapsedRealtime() > deadline) {
                    onFatal(SmartAbortReason.TIMEOUT)
                    return@launch
                }
                if (candidate.guid in tried) continue
                tried.add(candidate.guid)
                attempt++
                onProgress(candidate, attempt)
                val ok = tryServer(candidate, attempt)
                if (ok) {
                    onDone(candidate)
                    return@launch
                }
            }
            onDone(null)
        }
    }

    enum class SmartAbortReason {
        CANCELLED,
        TIMEOUT,
        VPN_PERMISSION_DENIED,
        NO_NETWORK,
    }
}