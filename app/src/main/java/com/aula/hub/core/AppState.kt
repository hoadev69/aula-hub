package com.aula.hub.core

import com.aula.hub.profiles.BuiltInDeviceProfiles
import com.aula.hub.profiles.DeviceProfileRegistry

sealed interface AppScreen {
    data object Home : AppScreen
    data object HidrawInspector : AppScreen
    data class DeviceDetail(val deviceId: String) : AppScreen
    data object OfficialHub : AppScreen
}

object AppDependencies {
    val profileRegistry: DeviceProfileRegistry by lazy {
        BuiltInDeviceProfiles.defaultRegistry()
    }
}
