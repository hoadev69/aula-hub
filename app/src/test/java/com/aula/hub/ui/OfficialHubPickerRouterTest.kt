package com.aula.hub.ui

import com.aula.hub.hidraw.HidCollectionNode
import com.aula.hub.hidraw.HidInputReportEvent
import com.aula.hub.hidraw.HidParsedDescriptor
import com.aula.hub.hidraw.HidReportSummary
import com.aula.hub.hidraw.HidReportType
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootHidTransport
import com.aula.hub.s75pro.S75ProUsbConnectionManager
import com.aula.hub.s75pro.S75ProUsbConnectionStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfficialHubPickerRouterTest {

    @Test
    fun `S75 Pro USB configuration interface routes to native S75 USB flow`() {
        val s75Config = device(
            deviceId = "s75-cfg-12",
            vendorId = 0x0C45,
            productId = 0x800A,
            productName = "AULA-S75Pro",
            interfaceNumber = 3,
            usagePage = 0xFF13,
            usage = 0x0001,
            featureBytes = 64
        )

        val decision = OfficialHubPickerRouter.decide(s75Config)
        assertTrue(decision is OfficialHubPickerDecision.RouteToNativeS75Usb)
        assertEquals("s75-cfg-12", (decision as OfficialHubPickerDecision.RouteToNativeS75Usb).device.deviceId)
    }

    @Test
    fun `V9 Pro+ selection passes through to WebHID unchanged`() {
        val v9ProPlus = device(
            deviceId = "v9-if1",
            vendorId = 0x320F,
            productId = 0x22BA,
            productName = "AULA V9 Pro+",
            interfaceNumber = 1,
            usagePage = 0xFF1C,
            usage = 0x0092,
            inputBytes = 64,
            outputBytes = 64
        )

        val decision = OfficialHubPickerRouter.decide(v9ProPlus)
        assertTrue(decision is OfficialHubPickerDecision.PassThroughToWebHid)
        assertEquals("v9-if1", (decision as OfficialHubPickerDecision.PassThroughToWebHid).device.deviceId)
    }

    @Test
    fun `unknown HID device remains generic WebHID`() {
        val unknown = device(
            deviceId = "unknown-f75",
            vendorId = 0x258A,
            productId = 0x010C,
            productName = "AULA F75",
            interfaceNumber = 1,
            usagePage = 0xFF00,
            usage = 0x0001,
            featureBytes = 519
        )

        val decision = OfficialHubPickerRouter.decide(unknown)
        assertTrue(decision is OfficialHubPickerDecision.PassThroughToWebHid)
    }

    @Test
    fun `wrong S75 Pro interfaces are not routed to native config flow`() {
        val boot = device("boot", 0x0C45, 0x800A, "AULA-S75Pro", 0, 0x0001, 0x0006, inputBytes = 8)
        val consumer = device("nkro", 0x0C45, 0x800A, "AULA-S75Pro", 1, 0x000C, 0x0001, inputBytes = 8)
        val screen = device("tft", 0x0C45, 0x800A, "AULA-S75Pro", 2, 0xFF68, 0x0061, outputBytes = 4096)

        assertTrue(OfficialHubPickerRouter.decide(boot) is OfficialHubPickerDecision.PassThroughToWebHid)
        assertTrue(OfficialHubPickerRouter.decide(consumer) is OfficialHubPickerDecision.PassThroughToWebHid)
        assertTrue(OfficialHubPickerRouter.decide(screen) is OfficialHubPickerDecision.PassThroughToWebHid)
    }

    @Test
    fun `isSharedModelAmbiguousVidPid flags shared AULA VID PIDs but not V9 Pro Plus`() {
        val dongle = device("d1", 0x05AC, 0x024F, "2.4G Dongle", 3, 0xFF60, 0x0061, inputBytes = 32, outputBytes = 32)
        val dongleAlt = device("d2", 0x0C45, 0xFEFE, "2.4G Dongle", 3, 0xFF60, 0x0061, inputBytes = 32, outputBytes = 32)
        val usbBoot = device("u0", 0x0C45, 0x800A, "AULA-S75Pro", 0, 0x0001, 0x0006, inputBytes = 8)
        val v9 = device("v9", 0x320F, 0x22BA, "AULA V9 Pro+", 1, 0xFF1C, 0x0092, inputBytes = 64, outputBytes = 64)

        assertTrue(OfficialHubPickerRouter.isSharedModelAmbiguousVidPid(dongle))
        assertTrue(OfficialHubPickerRouter.isSharedModelAmbiguousVidPid(dongleAlt))
        assertTrue(OfficialHubPickerRouter.isSharedModelAmbiguousVidPid(usbBoot))
        assertTrue(!OfficialHubPickerRouter.isSharedModelAmbiguousVidPid(v9))
    }

    @Test
    fun `native handoff preserves exact deviceId and cleans up cleanly on repeated connect and leave`() = runBlocking {
        val s75Config = device(
            deviceId = "exact-s75-usb-id",
            vendorId = 0x0C45,
            productId = 0x800A,
            productName = "AULA-S75Pro",
            interfaceNumber = 3,
            usagePage = 0xFF13,
            usage = 0x0001,
            featureBytes = 64
        )
        val transport = FakeHandoffTransport(listOf(s75Config))
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        val decision = OfficialHubPickerRouter.decide(s75Config) as OfficialHubPickerDecision.RouteToNativeS75Usb
        val firstRes = manager.connect(listOf(decision.device))
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, firstRes.status)
        assertEquals("exact-s75-usb-id", firstRes.ownedDeviceId)
        assertEquals(listOf("exact-s75-usb-id"), transport.openedIds)

        // Leave native panel -> closes manager-owned handle
        manager.disconnect(listOf(s75Config))
        assertEquals(listOf("exact-s75-usb-id"), transport.closedIds)
        assertNull(manager.state.value.ownedDeviceId)

        // Re-select -> opens cleanly again without leaking
        val secondRes = manager.connect(listOf(decision.device))
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, secondRes.status)
        assertEquals(2, transport.openedIds.size)
        manager.disconnect(listOf(s75Config))
        assertEquals(2, transport.closedIds.size)
    }

    private fun device(
        deviceId: String,
        vendorId: Int,
        productId: Int,
        productName: String,
        interfaceNumber: Int,
        usagePage: Int,
        usage: Int,
        inputBytes: Int? = null,
        outputBytes: Int? = null,
        featureBytes: Int? = null
    ): HidrawDeviceInfo {
        val summaries = buildList {
            if (inputBytes != null) add(HidReportSummary(HidReportType.INPUT, 0, inputBytes * 8L, emptyList()))
            if (outputBytes != null) add(HidReportSummary(HidReportType.OUTPUT, 0, outputBytes * 8L, emptyList()))
            if (featureBytes != null) add(HidReportSummary(HidReportType.FEATURE, 0, featureBytes * 8L, emptyList()))
        }
        return HidrawDeviceInfo(
            deviceId = deviceId,
            nodeName = "hidraw12",
            nodePath = "/dev/hidraw12",
            busType = 0x03,
            vendorId = vendorId,
            productId = productId,
            hidName = productName,
            usbProductName = productName,
            hidPhys = "usb-0/input$interfaceNumber",
            interfaceNumber = interfaceNumber,
            sysfsPath = "/sys/class/hidraw/hidraw12",
            parsedDescriptor = HidParsedDescriptor(
                rawBytes = byteArrayOf(0x05, 0x01),
                collections = listOf(HidCollectionNode(0x01, usagePage, usage, emptyList(), summaries)),
                reportSummaries = summaries,
                warnings = emptyList()
            )
        )
    }

    private class FakeHandoffTransport(
        private val devices: List<HidrawDeviceInfo>
    ) : RootHidTransport {
        val openedIds = mutableListOf<String>()
        val closedIds = mutableListOf<String>()

        override val connectionEvents: Flow<Pair<HidrawDeviceInfo, Boolean>> = MutableSharedFlow()
        override suspend fun enumerateDevices(): Result<List<HidrawDeviceInfo>> = Result.success(devices)
        override suspend fun getDeviceInfo(deviceId: String): Result<HidrawDeviceInfo> =
            Result.success(devices.first { it.deviceId == deviceId })
        override suspend fun getReportDescriptor(deviceId: String): Result<HidParsedDescriptor> =
            Result.success(devices.first { it.deviceId == deviceId }.parsedDescriptor!!)
        override suspend fun open(deviceId: String): Result<Unit> {
            openedIds += deviceId
            return Result.success(Unit)
        }
        override suspend fun close(deviceId: String): Result<Unit> {
            closedIds += deviceId
            return Result.success(Unit)
        }
        override suspend fun sendReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> =
            Result.success(data.size)
        override suspend fun sendFeatureReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> =
            Result.success(data.size)
        override suspend fun receiveFeatureReport(deviceId: String, reportId: Int): Result<ByteArray> =
            Result.success(ByteArray(64))
        override fun observeInputReports(deviceId: String): Flow<HidInputReportEvent> = emptyFlow()
    }
}
