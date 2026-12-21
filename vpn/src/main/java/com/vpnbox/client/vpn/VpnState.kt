package com.vpnbox.client.vpn

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-wide VPN state (like v2rayNG's AppState / Happ's connection state). */
object VpnState {
    enum class Status { DISCONNECTED, CONNECTING, CONNECTED, DISCONNECTING, ERROR }

    data class UiState(
        val status: Status = Status.DISCONNECTED,
        val serverName: String = "",
        val serverAddress: String = "",
        val upBytes: Long = 0L,
        val downBytes: Long = 0L,
        val upSpeed: Long = 0L,
        val downSpeed: Long = 0L,
        val error: String = "",
        val publicIp: String = "",
        val logLines: List<String> = emptyList(),
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    fun setStatus(status: Status, error: String = "") {
        _state.value = _state.value.copy(status = status, error = error)
    }

    fun setServer(name: String, address: String) {
        _state.value = _state.value.copy(serverName = name, serverAddress = address)
    }

    fun setTraffic(up: Long, down: Long, upSpeed: Long, downSpeed: Long) {
        _state.value = _state.value.copy(upBytes = up, downBytes = down, upSpeed = upSpeed, downSpeed = downSpeed)
    }

    fun setPublicIp(ip: String) {
        _state.value = _state.value.copy(publicIp = ip)
    }

    fun appendLog(line: String) {
        val lines = (_state.value.logLines + line).takeLast(500)
        _state.value = _state.value.copy(logLines = lines)
    }

    fun clearLogs() {
        _state.value = _state.value.copy(logLines = emptyList())
    }
}
