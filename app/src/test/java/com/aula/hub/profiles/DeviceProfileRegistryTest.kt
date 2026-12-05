package com.aula.hub.profiles

import com.aula.hub.hidraw.HidCollectionNode
import com.aula.hub.hidraw.HidParsedDescriptor
import com.aula.hub.hidraw.HidReportSummary
import com.aula.hub.hidraw.HidReportType
import com.aula.hub.hidraw.HidrawDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfileRegistryTest {

    private val registry = BuiltInDeviceProfiles.defaultRegistry()

    @Test
    fun `exact profile matching for S75 Pro USB 0xFF13 64B feature`() {
        val device = sampleDevice(
            vendorId = 0x0C45,
            productId = 0x800A,
            interfaceNumber = 3,
            usbProductName = "AULA-S75Pro",
            parsedDescriptor = descriptor(
                usagePage = 0xFF13,
                usage = 0x0001,
                featureBytes = 64
            )
        )

        val resolution = registry.resolve(device)
        assertTrue(resolution is DeviceProfileResolution.Matched)
        val matched = (resolution as DeviceProfileResolution.Matched).match
        assertEquals("aula_s75_pro", matched.profile.profileId)
        assertEquals(ProfileMatchConfidence.EXACT, matched.confidence)
        assertEquals("USB Config 0xFF13", matched.matchedIdentity.interfaceRoleLabel)
    }

    @Test
    fun `probable profile matching when descriptorShape is absent`() {
        val device = sampleDevice(
            vendorId = 0x320F,
            productId = 0x22BA,
            interfaceNumber = 9,
            parsedDescriptor = null
        )

        val resolution = registry.resolve(device)
        assertTrue(resolution is DeviceProfileResolution.Matched)
        val matched = (resolution as DeviceProfileResolution.Matched).match
        assertEquals("aula_v9_pro_plus", matched.profile.profileId)
        assertEquals(ProfileMatchConfidence.PROBABLE, matched.confidence)
    }

    @Test
    fun `unknown device falls back to Generic HID and is retained in resolveAll`() {
        val unknown = sampleDevice(
            deviceId = "hidraw99",
            vendorId = 0x258A,
            productId = 0x010C,
            hidName = "AULA F75",
            interfaceNumber = 1,
            parsedDescriptor = descriptor(usagePage = 0xFF00, usage = 0x0001, featureBytes = 519)
        )

        val resolution = registry.resolve(unknown)
        assertTrue(resolution is DeviceProfileResolution.GenericFallback)
        assertEquals(ProfileMatchConfidence.GENERIC_ONLY, resolution.confidence)
        assertEquals("AULA F75", resolution.displayLabel)

        val all = registry.resolveAll(listOf(unknown))
        assertEquals(1, all.size)
        assertEquals(unknown.deviceId, all.single().first.deviceId)
        assertTrue(all.single().second is DeviceProfileResolution.GenericFallback)
    }

    @Test
    fun `VID PID collision on standard boot interface does not match S75 Pro config`() {
        val bootKeyboardWithSameVidPid = sampleDevice(
            vendorId = 0x0C45,
            productId = 0x800A,
            interfaceNumber = 0,
            hidName = "SONiX USB Keyboard",
            parsedDescriptor = descriptor(usagePage = 0x0001, usage = 0x0006, inputBytes = 8)
        )

        val resolution = registry.resolve(bootKeyboardWithSameVidPid)
        assertTrue(resolution is DeviceProfileResolution.GenericFallback)
        assertEquals(ProfileMatchConfidence.GENERIC_ONLY, resolution.confidence)
    }

    @Test
    fun `descriptor evidence identifies hardware without promoting unverified capabilities`() {
        val s75Screen = sampleDevice(
            vendorId = 0x0C45,
            productId = 0x800A,
            interfaceNumber = 2,
            parsedDescriptor = descriptor(usagePage = 0xFF68, usage = 0x0061, outputBytes = 4096)
        )

        val resolution = registry.resolve(s75Screen)
        assertTrue(resolution is DeviceProfileResolution.Matched)
        val matched = (resolution as DeviceProfileResolution.Matched).match
        assertEquals("USB Screen 0xFF68", matched.matchedIdentity.interfaceRoleLabel)
        // Unverified command capabilities remain INFERRED, not VERIFIED, despite exact descriptor match.
        assertEquals(VerificationLevel.INFERRED, matched.profile.capabilities.readOnlyProbe)
        assertEquals(VerificationLevel.INFERRED, matched.profile.capabilities.batteryRead)
        assertEquals(VerificationLevel.INFERRED, matched.profile.capabilities.screenUpload)
    }

    @Test
    fun `multiple candidate profiles represent ambiguity explicitly without firstOrNull`() {
        val profileA = BuiltInDeviceProfiles.S75_PRO
        val profileB = BuiltInDeviceProfiles.S75_PRO.copy(
            profileId = "aula_l99_candidate",
            displayName = "AULA L99",
            evidenceRef = "docs/architecture/aula-protocol-family-matrix.md"
        )
        val sharedRegistry = DefaultDeviceProfileRegistry(listOf(profileA, profileB))

        val dongle = sampleDevice(
            vendorId = 0x05AC,
            productId = 0x024F,
            interfaceNumber = 3,
            parsedDescriptor = descriptor(
                usagePage = 0xFF60,
                usage = 0x0061,
                inputBytes = 32,
                outputBytes = 32
            )
        )

        val resolution = sharedRegistry.resolve(dongle)
        assertTrue(resolution is DeviceProfileResolution.Ambiguous)
        val ambiguous = resolution as DeviceProfileResolution.Ambiguous
        assertEquals(ProfileMatchConfidence.PROBABLE, ambiguous.confidence)
        assertEquals(2, ambiguous.candidates.size)
        assertTrue(ambiguous.candidates.all { it.confidence == ProfileMatchConfidence.PROBABLE })
        assertTrue(ambiguous.displayLabel.contains("AULA S75 Pro"))
        assertTrue(ambiguous.displayLabel.contains("AULA L99"))
    }

    @Test
    fun `empty or incomplete device identity safely falls back to Generic HID`() {
        val incomplete = sampleDevice(
            vendorId = 0,
            productId = 0,
            hidName = "",
            usbProductName = "",
            interfaceNumber = null,
            parsedDescriptor = null
        )

        val resolution = registry.resolve(incomplete)
        assertTrue(resolution is DeviceProfileResolution.GenericFallback)
        assertEquals(ProfileMatchConfidence.GENERIC_ONLY, resolution.confidence)
        assertNull(registry.findById("non_existent"))
    }

    @Test
    fun `regression coverage for V9 Pro+ and S75 Pro USB and 2_4G identities`() {
        val v9Vendor = sampleDevice(
            vendorId = 0x320F,
            productId = 0x22BA,
            interfaceNumber = 1,
            parsedDescriptor = descriptor(usagePage = 0xFF1C, usage = 0x0092, inputBytes = 64)
        )
        val v9Res = registry.resolve(v9Vendor) as DeviceProfileResolution.Matched
        assertEquals("aula_v9_pro_plus", v9Res.match.profile.profileId)
        assertEquals(ProfileMatchConfidence.EXACT, v9Res.match.confidence)
        assertNull(v9Res.match.profile.declaredProtocolFamily)

        val s75Dongle = sampleDevice(
            vendorId = 0x05AC,
            productId = 0x024F,
            interfaceNumber = 3,
            parsedDescriptor = descriptor(
                usagePage = 0xFF60,
                usage = 0x0061,
                inputBytes = 32,
                outputBytes = 32
            )
        )
        val s75Res = registry.resolve(s75Dongle) as DeviceProfileResolution.Matched
        assertEquals("aula_s75_pro", s75Res.match.profile.profileId)
        assertEquals(ProfileMatchConfidence.EXACT, s75Res.match.confidence)
        assertEquals("2.4G Dongle Config 0xFF60", s75Res.match.matchedIdentity.interfaceRoleLabel)
    }

    private fun sampleDevice(
        deviceId: String = "hidraw1",
        vendorId: Int,
        productId: Int,
        hidName: String = "Test HID Device",
        usbProductName: String = "",
        interfaceNumber: Int? = 0,
        parsedDescriptor: HidParsedDescriptor? = null
    ): HidrawDeviceInfo = HidrawDeviceInfo(
        deviceId = deviceId,
        nodeName = deviceId,
        nodePath = "/dev/$deviceId",
        busType = 0x03,
        vendorId = vendorId,
        productId = productId,
        hidName = hidName,
        usbProductName = usbProductName,
        hidPhys = "usb-0000:00:00.0-1/input0",
        interfaceNumber = interfaceNumber,
        sysfsPath = "/sys/class/hidraw/$deviceId",
        parsedDescriptor = parsedDescriptor
    )

    private fun descriptor(
        usagePage: Int,
        usage: Int,
        inputBytes: Int? = null,
        outputBytes: Int? = null,
        featureBytes: Int? = null
    ): HidParsedDescriptor {
        val summaries = buildList {
            if (inputBytes != null) {
                add(HidReportSummary(HidReportType.INPUT, 0, inputBytes * 8L, emptyList()))
            }
            if (outputBytes != null) {
                add(HidReportSummary(HidReportType.OUTPUT, 0, outputBytes * 8L, emptyList()))
            }
            if (featureBytes != null) {
                add(HidReportSummary(HidReportType.FEATURE, 0, featureBytes * 8L, emptyList()))
            }
        }
        return HidParsedDescriptor(
            rawBytes = byteArrayOf(0x05, 0x01),
            collections = listOf(
                HidCollectionNode(
                    collectionType = 0x01,
                    usagePage = usagePage,
                    usage = usage,
                    children = emptyList(),
                    reports = summaries
                )
            ),
            reportSummaries = summaries,
            warnings = emptyList()
        )
    }
}
