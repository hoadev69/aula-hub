package com.aula.hub.profiles

import com.aula.hub.hidraw.HidrawDeviceInfo

/**
 * Central registry of known [DeviceProfile] definitions.
 * Always retains unknown devices via [DeviceProfileResolution.GenericFallback].
 */
interface DeviceProfileRegistry {
    fun allProfiles(): List<DeviceProfile>
    fun findById(profileId: String): DeviceProfile?
    fun resolve(device: HidrawDeviceInfo): DeviceProfileResolution
    fun resolveAll(devices: List<HidrawDeviceInfo>): List<Pair<HidrawDeviceInfo, DeviceProfileResolution>>
}

class DefaultDeviceProfileRegistry(
    private val profiles: List<DeviceProfile>,
    private val matcher: DeviceProfileMatcher = DefaultDeviceProfileMatcher()
) : DeviceProfileRegistry {

    override fun allProfiles(): List<DeviceProfile> = profiles.toList()

    override fun findById(profileId: String): DeviceProfile? =
        profiles.firstOrNull { it.profileId == profileId }

    override fun resolve(device: HidrawDeviceInfo): DeviceProfileResolution =
        matcher.resolve(device, profiles)

    override fun resolveAll(
        devices: List<HidrawDeviceInfo>
    ): List<Pair<HidrawDeviceInfo, DeviceProfileResolution>> =
        devices.map { device -> device to resolve(device) }
}
