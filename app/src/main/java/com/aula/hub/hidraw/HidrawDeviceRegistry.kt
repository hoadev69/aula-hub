package com.aula.hub.hidraw

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class HidrawDeviceRegistry {
    private val _devices = MutableStateFlow<List<HidrawDeviceInfo>>(emptyList())
    val devices: StateFlow<List<HidrawDeviceInfo>> = _devices.asStateFlow()

    private val _rootState = MutableStateFlow(RootDaemonState.DISCONNECTED)
    val rootState: StateFlow<RootDaemonState> = _rootState.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    fun updateDevices(newDevices: List<HidrawDeviceInfo>) {
        _devices.update { newDevices }
    }

    fun setOpened(deviceId: String, opened: Boolean) {
        _devices.update { list ->
            list.map { if (it.deviceId == deviceId) it.copy(isOpened = opened) else it }
        }
    }

    fun getDevice(deviceId: String): HidrawDeviceInfo? =
        _devices.value.firstOrNull { it.deviceId == deviceId }

    fun setRootState(state: RootDaemonState) {
        _rootState.update { state }
    }

    fun setStatus(message: String?) {
        _statusMessage.update { message }
    }
}
