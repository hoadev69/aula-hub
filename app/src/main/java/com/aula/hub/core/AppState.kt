package com.aula.hub.core

sealed interface AppScreen {
    data object Home : AppScreen
    data object HidrawInspector : AppScreen
    data class DeviceDetail(val deviceId: String) : AppScreen
    data object OfficialHub : AppScreen
}
