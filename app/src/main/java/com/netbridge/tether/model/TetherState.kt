package com.netbridge.tether.model

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class TetherMode {
    WIFI_DIRECT,
    USB_ADB
}

data class TetherUiState(
    val isRunning: Boolean = false,
    val isStarting: Boolean = false,
    val mode: TetherMode = TetherMode.WIFI_DIRECT,
    val proxyPort: Int = 8080,
    val wifiDirectSsid: String? = null,
    val wifiDirectPassword: String? = null,
    val wifiDirectIp: String = "192.168.49.1",
    val bytesReceived: Long = 0L,
    val bytesSent: Long = 0L,
    val downloadSpeedBps: Long = 0L,
    val uploadSpeedBps: Long = 0L,
    val activeConnections: Int = 0,
    val elapsedSeconds: Long = 0L,
    val errorMessage: String? = null
)

object TetherRepository {
    private val _state = MutableStateFlow(TetherUiState())
    val state: StateFlow<TetherUiState> = _state.asStateFlow()

    fun update(transform: (TetherUiState) -> TetherUiState) {
        _state.update(transform)
    }
}
