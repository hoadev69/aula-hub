package com.aula.hub.profiles

/**
 * Seed built-in profiles corresponding to currently observed hardware in AULA-Hub.
 * Additional models should only be added with verified descriptor/hardware evidence
 * per docs/architecture/device-profile-standard.md.
 */
object BuiltInDeviceProfiles {

    val V9_PRO_PLUS = DeviceProfile(
        profileId = "aula_v9_pro_plus",
        displayName = "AULA V9 Pro+",
        declaredProtocolFamily = null, // Generic WebHID passthrough; internal protocol unknown
        identities = listOf(
            DeviceIdentity(
                vendorId = 0x320F,
                productId = 0x22BA,
                linkRole = TransportLinkRole.DONGLE_24G,
                interfaceRoleLabel = "Mouse",
                descriptorShape = DescriptorShapeRule(usagePage = 0x0001, usage = 0x0002),
                interfaceNumberHint = 0
            ),
            DeviceIdentity(
                vendorId = 0x320F,
                productId = 0x22BA,
                linkRole = TransportLinkRole.DONGLE_24G,
                interfaceRoleLabel = "Keyboard + Vendor Reports",
                descriptorShape = DescriptorShapeRule(usagePage = 0xFF1C, usage = 0x0092),
                interfaceNumberHint = 1
            ),
            DeviceIdentity(
                vendorId = 0x320F,
                productId = 0x22BA,
                linkRole = TransportLinkRole.DONGLE_24G,
                interfaceRoleLabel = "Vendor-Defined Reports",
                descriptorShape = null,
                interfaceNumberHint = 2
            ),
            DeviceIdentity(
                vendorId = 0x320F,
                productId = 0x22BA,
                linkRole = TransportLinkRole.DONGLE_24G,
                interfaceRoleLabel = "HID Interface",
                descriptorShape = null
            )
        ),
        capabilities = DeviceCapabilities(
            webHidPassthrough = VerificationLevel.VERIFIED,
            readOnlyProbe = VerificationLevel.UNKNOWN
        ),
        evidenceRef = "docs/audit/generic-hid-hardcoding-audit.md"
    )

    val S75_PRO = DeviceProfile(
        profileId = "aula_s75_pro",
        displayName = "AULA S75 Pro",
        declaredProtocolFamily = "aula04",
        identities = listOf(
            DeviceIdentity(
                vendorId = 0x0C45,
                productId = 0x800A,
                linkRole = TransportLinkRole.USB_WIRED,
                interfaceRoleLabel = "USB Config 0xFF13",
                descriptorShape = DescriptorShapeRule(
                    usagePage = 0xFF13,
                    usage = 0x0001,
                    featureReportId = 0,
                    featureReportBytes = 64
                )
            ),
            DeviceIdentity(
                vendorId = 0x0C45,
                productId = 0x800A,
                linkRole = TransportLinkRole.USB_WIRED,
                interfaceRoleLabel = "USB Screen 0xFF68",
                descriptorShape = DescriptorShapeRule(
                    usagePage = 0xFF68,
                    usage = 0x0061,
                    outputReportId = 0,
                    minOutputReportBytes = 4096
                )
            ),
            DeviceIdentity(
                vendorId = 0x05AC,
                productId = 0x024F,
                linkRole = TransportLinkRole.DONGLE_24G,
                interfaceRoleLabel = "2.4G Dongle Config 0xFF60",
                descriptorShape = DescriptorShapeRule(
                    usagePage = 0xFF60,
                    usage = 0x0061,
                    inputReportId = 0,
                    inputReportBytes = 32,
                    outputReportId = 0,
                    outputReportBytes = 32
                ),
                interfaceNumberHint = 3
            ),
            DeviceIdentity(
                vendorId = 0x0C45,
                productId = 0xFEFE,
                linkRole = TransportLinkRole.DONGLE_24G,
                interfaceRoleLabel = "2.4G Dongle Config 0xFF60",
                descriptorShape = DescriptorShapeRule(
                    usagePage = 0xFF60,
                    usage = 0x0061,
                    inputReportId = 0,
                    inputReportBytes = 32,
                    outputReportId = 0,
                    outputReportBytes = 32
                ),
                interfaceNumberHint = 3
            )
        ),
        capabilities = DeviceCapabilities(
            webHidPassthrough = VerificationLevel.VERIFIED,
            readOnlyProbe = VerificationLevel.INFERRED,
            batteryRead = VerificationLevel.INFERRED,
            lightingRead = VerificationLevel.INFERRED,
            lightingWrite = VerificationLevel.INFERRED,
            keymapWrite = VerificationLevel.INFERRED,
            screenUpload = VerificationLevel.INFERRED
        ),
        evidenceRef = "docs/devices/AULA-S75-PRO-2.4G-DONGLE.md"
    )

    fun defaultRegistry(): DeviceProfileRegistry =
        DefaultDeviceProfileRegistry(
            profiles = listOf(V9_PRO_PLUS, S75_PRO)
        )
}
