package com.aula.hub.profiles

import com.aula.hub.hidraw.HidrawDeviceInfo

/**
 * Evidence level for a declared device capability.
 * Unknown or inferred capabilities must never be treated as hardware-verified.
 */
enum class VerificationLevel {
    VERIFIED,
    INFERRED,
    UNSUPPORTED,
    UNKNOWN
}

/**
 * Confidence of matching a physical HIDRAW interface to a [DeviceProfile].
 */
enum class ProfileMatchConfidence {
    EXACT,
    PROBABLE,
    GENERIC_ONLY
}

/**
 * Physical transport role of a HIDRAW interface.
 */
enum class TransportLinkRole {
    USB_WIRED,
    DONGLE_24G,
    BLUETOOTH_HID,
    UNKNOWN
}

/**
 * Declarative HID report descriptor constraints for matching an interface
 * without hardcoding /dev/hidrawN paths or assuming a fixed interface number.
 */
data class DescriptorShapeRule(
    val usagePage: Int,
    val usage: Int? = null,
    val featureReportId: Int? = null,
    val featureReportBytes: Int? = null,
    val minFeatureReportBytes: Int? = null,
    val outputReportId: Int? = null,
    val outputReportBytes: Int? = null,
    val minOutputReportBytes: Int? = null,
    val inputReportId: Int? = null,
    val inputReportBytes: Int? = null
)

/**
 * Hardware identity rule for one interface/link of a device.
 *
 * [interfaceNumberHint] is informational only and never used as a sole selector.
 * [productNamePattern] is an optional disambiguation hint and never sole proof.
 */
data class DeviceIdentity(
    val vendorId: Int,
    val productId: Int,
    val linkRole: TransportLinkRole,
    val interfaceRoleLabel: String,
    val descriptorShape: DescriptorShapeRule? = null,
    val interfaceNumberHint: Int? = null,
    val productNamePattern: Regex? = null
)

/**
 * Evidence-bounded capability declarations for a [DeviceProfile].
 * Identity matching alone does not promote any capability to [VerificationLevel.VERIFIED].
 */
data class DeviceCapabilities(
    val webHidPassthrough: VerificationLevel = VerificationLevel.VERIFIED,
    val readOnlyProbe: VerificationLevel = VerificationLevel.UNKNOWN,
    val batteryRead: VerificationLevel = VerificationLevel.UNKNOWN,
    val lightingRead: VerificationLevel = VerificationLevel.UNKNOWN,
    val lightingWrite: VerificationLevel = VerificationLevel.UNKNOWN,
    val keymapWrite: VerificationLevel = VerificationLevel.UNKNOWN,
    val screenUpload: VerificationLevel = VerificationLevel.UNKNOWN
)

/**
 * Declarative hardware profile metadata.
 * Kept separate from protocol drivers so unknown or unverified devices
 * remain discoverable as Generic HID without assuming protocol compatibility.
 */
data class DeviceProfile(
    val profileId: String,
    val displayName: String,
    val declaredProtocolFamily: String? = null,
    val identities: List<DeviceIdentity>,
    val capabilities: DeviceCapabilities = DeviceCapabilities(),
    val evidenceRef: String
)

/**
 * Single candidate match between a [HidrawDeviceInfo] and a [DeviceProfile].
 */
data class DeviceProfileMatch(
    val profile: DeviceProfile,
    val matchedIdentity: DeviceIdentity,
    val confidence: ProfileMatchConfidence,
    val displayLabel: String
)

/**
 * Explicit, non-lossy result of resolving a [HidrawDeviceInfo] against [DeviceProfileRegistry].
 * Ambiguity and unknown-device Generic HID fallback are represented as distinct types
 * rather than arbitrarily picking a candidate with firstOrNull().
 */
sealed interface DeviceProfileResolution {
    val confidence: ProfileMatchConfidence
    val displayLabel: String

    data class Matched(
        val match: DeviceProfileMatch
    ) : DeviceProfileResolution {
        override val confidence: ProfileMatchConfidence get() = match.confidence
        override val displayLabel: String get() = match.displayLabel
    }

    data class Ambiguous(
        val candidates: List<DeviceProfileMatch>,
        override val displayLabel: String
    ) : DeviceProfileResolution {
        override val confidence: ProfileMatchConfidence = ProfileMatchConfidence.PROBABLE
    }

    data class GenericFallback(
        val device: HidrawDeviceInfo,
        override val displayLabel: String
    ) : DeviceProfileResolution {
        override val confidence: ProfileMatchConfidence = ProfileMatchConfidence.GENERIC_ONLY
    }
}
