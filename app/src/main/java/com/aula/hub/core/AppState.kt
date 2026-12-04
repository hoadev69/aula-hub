package com.aula.hub.core

sealed interface AppScreen {
    data object Home : AppScreen
    data object UsbInspector : AppScreen
    data class DeviceDetail(val deviceName: String) : AppScreen
    data object OfficialHubPreview : AppScreen
}
