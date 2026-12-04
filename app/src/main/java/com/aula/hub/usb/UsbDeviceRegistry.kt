package com.aula.hub.usb

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class UsbDeviceRegistry {
    private val _devices = MutableStateFlow<List<UsbDeviceInfo>>(emptyList())
    val devices: StateFlow<List<UsbDeviceInfo>> = _devices.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    fun updateDevices(newDevices: List<UsbDeviceInfo>) {
        _devices.update { current ->
            val existingByName = current.associateBy { it.deviceName }
            newDevices
                .map { incoming ->
                    val existing = existingByName[incoming.deviceName]
                    if (incoming.hasPermission && incoming.hidInspections.isEmpty() && existing != null && existing.hidInspections.isNotEmpty()) {
                        incoming.copy(hidInspections = existing.hidInspections)
                    } else {
                        incoming
                    }
                }
                .sortedBy { it.deviceName }
        }
    }

    fun updateDeviceInspections(deviceName: String, inspections: Map<UsbInterfaceKey, HidInterfaceInspection>) {
        _devices.update { current ->
            current.map { device ->
                if (device.deviceName == deviceName) {
                    device.copy(hidInspections = inspections)
                } else {
                    device
                }
            }
        }
    }

    fun getDevice(deviceName: String): UsbDeviceInfo? =
        _devices.value.firstOrNull { it.deviceName == deviceName }

    fun setStatus(message: String?) {
        _statusMessage.update { message }
    }
}
