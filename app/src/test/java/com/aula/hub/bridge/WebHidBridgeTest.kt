package com.aula.hub.bridge

import com.aula.hub.hidraw.HidCollectionNode
import com.aula.hub.hidraw.HidInputReportEvent
import com.aula.hub.hidraw.HidParsedDescriptor
import com.aula.hub.hidraw.HidReportSummary
import com.aula.hub.hidraw.HidReportType
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootHidTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WebHidBridgeTest {

    private class FakeTransport : RootHidTransport {
        val opened = mutableListOf<String>()
        val closed = mutableListOf<String>()
        override val connectionEvents: Flow<Pair<HidrawDeviceInfo, Boolean>> = MutableSharedFlow()

        override suspend fun enumerateDevices(): Result<List<HidrawDeviceInfo>> = Result.success(emptyList())
        override suspend fun getDeviceInfo(deviceId: String): Result<HidrawDeviceInfo> =
            Result.failure(UnsupportedOperationException())
        override suspend fun getReportDescriptor(deviceId: String): Result<HidParsedDescriptor> =
            Result.failure(UnsupportedOperationException())
        override suspend fun open(deviceId: String): Result<Unit> {
            opened.add(deviceId)
            return Result.success(Unit)
        }
        override suspend fun close(deviceId: String): Result<Unit> {
            closed.add(deviceId)
            return Result.success(Unit)
        }
        override suspend fun sendReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> =
            Result.success(data.size)
        override suspend fun sendFeatureReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> =
            Result.success(data.size)
        override suspend fun receiveFeatureReport(deviceId: String, reportId: Int): Result<ByteArray> =
            Result.success(ByteArray(0))
        override fun observeInputReports(deviceId: String): Flow<HidInputReportEvent> = emptyFlow()
    }

    @Test
    fun `detach closes only bridge-opened handles and is idempotent`() {
        runBlocking {
            val fake = FakeTransport()
            val bridge = WebHidBridge(
                transport = fake,
                onRequestDevicePicker = { _, cb -> cb(emptyList()) },
                mainDispatcher = Dispatchers.Unconfined
            )

            bridge.openDeviceForBridge("dev-bridge-1") {}
            assertEquals(listOf("dev-bridge-1"), fake.opened)

            bridge.detach()
            // Wait briefly for IO cleanup coroutine
            Thread.sleep(100)
            // Second detach should be a no-op
            bridge.detach()
            Thread.sleep(50)

            assertEquals(listOf("dev-bridge-1"), fake.closed)

            assertThrows(IllegalStateException::class.java) {
                runBlocking { bridge.openDeviceForBridge("dev-bridge-2") {} }
            }
        }
    }

    @Test
    fun `diagnostic summary and filter rejection reasons identify VID PID and usagePage`() {
        val keyboard = HidrawDeviceInfo(
            deviceId = "kbd",
            nodeName = "hidraw7",
            nodePath = "/dev/hidraw7",
            busType = 0x03,
            vendorId = 0x05AC,
            productId = 0x024F,
            hidName = "AULA S75 Pro",
            hidPhys = "usb-1",
            interfaceNumber = 4,
            sysfsPath = "/sys/class/hidraw/hidraw7",
            parsedDescriptor = HidParsedDescriptor(
                rawBytes = ByteArray(0),
                collections = listOf(
                    HidCollectionNode(
                        collectionType = 0x01,
                        usagePage = 0xFF59,
                        usage = 0x0061,
                        children = emptyList(),
                        reports = emptyList()
                    )
                ),
                reportSummaries = emptyList(),
                warnings = emptyList()
            )
        )

        val summary = WebHidBridge.describeDeviceSummary(keyboard)
        assertTrue(summary.contains("0x05AC:0x024F"))
        assertTrue(summary.contains("if=#4"))
        assertTrue(summary.contains("0xFF59:0x0061"))

        val reason = WebHidBridge.explainFilterRejection(
            keyboard,
            listOf(WebHidFilter(vendorId = 0x320F, productId = 0x22BA, usagePage = 0xFF00, usage = null))
        )
        assertTrue(reason.contains("vendorId 0x05AC != 0x320F"))
    }

    @Test
    fun `resolveWebHidProductName prefers usbProductName over Linux HID_NAME without altering identity`() {
        val v9ProPlus = HidrawDeviceInfo(
            deviceId = "hidraw:320F:22BA:if1:1234",
            nodeName = "hidraw1",
            nodePath = "/dev/hidraw1",
            busType = 0x03,
            vendorId = 0x320F,
            productId = 0x22BA,
            hidName = "RealTek AULA-V9Pro+",
            usbProductName = "AULA-V9Pro+",
            hidPhys = "usb-xhci-hcd.2.auto-1.2/input1",
            interfaceNumber = 1,
            sysfsPath = "/sys/class/hidraw/hidraw1"
        )

        assertEquals("AULA-V9Pro+", WebHidBridge.resolveWebHidProductName(v9ProPlus))
        assertEquals(0x320F, v9ProPlus.vendorId)
        assertEquals(0x22BA, v9ProPlus.productId)
        assertEquals("hidraw:320F:22BA:if1:1234", v9ProPlus.deviceId)
        assertEquals("RealTek AULA-V9Pro+", v9ProPlus.hidName)
    }

    @Test
    fun `resolveWebHidProductName falls back to hidName when usbProductName is empty`() {
        val device = HidrawDeviceInfo(
            deviceId = "hidraw:05AC:024F:if0:abcd",
            nodeName = "hidraw3",
            nodePath = "/dev/hidraw3",
            busType = 0x05,
            vendorId = 0x05AC,
            productId = 0x024F,
            hidName = "AULA S75 Pro",
            usbProductName = "",
            hidPhys = "",
            interfaceNumber = 0,
            sysfsPath = "/sys/class/hidraw/hidraw3"
        )

        assertEquals("AULA S75 Pro", WebHidBridge.resolveWebHidProductName(device))
    }

    @Test
    fun `resolveWebHidProductName falls back to hidName when usbProductName is whitespace`() {
        val device = HidrawDeviceInfo(
            deviceId = "hidraw:05AC:024F:if0:ef01",
            nodeName = "hidraw3",
            nodePath = "/dev/hidraw3",
            busType = 0x05,
            vendorId = 0x05AC,
            productId = 0x024F,
            hidName = "AULA S75 Pro",
            usbProductName = "   \t\n ",
            hidPhys = "",
            interfaceNumber = 0,
            sysfsPath = "/sys/class/hidraw/hidraw3"
        )

        assertEquals("AULA S75 Pro", WebHidBridge.resolveWebHidProductName(device))
    }

    @Test
    fun `requestDevice does not auto-authorize when S75 Pro USB config or shared VID PID is present`() {
        runBlocking {
            val s75Boot = HidrawDeviceInfo(
                deviceId = "s75-if0",
                nodeName = "hidraw9",
                nodePath = "/dev/hidraw9",
                busType = 0x03,
                vendorId = 0x0C45,
                productId = 0x800A,
                hidName = "AULA-S75Pro",
                usbProductName = "AULA-S75Pro",
                hidPhys = "usb-1/input0",
                interfaceNumber = 0,
                sysfsPath = "/sys/class/hidraw/hidraw9",
                parsedDescriptor = HidParsedDescriptor(
                    rawBytes = ByteArray(0),
                    collections = listOf(HidCollectionNode(0x01, 0x0001, 0x0006, emptyList(), emptyList())),
                    reportSummaries = emptyList(),
                    warnings = emptyList()
                )
            )
            val s75Config = HidrawDeviceInfo(
                deviceId = "s75-if3",
                nodeName = "hidraw12",
                nodePath = "/dev/hidraw12",
                busType = 0x03,
                vendorId = 0x0C45,
                productId = 0x800A,
                hidName = "AULA-S75Pro",
                usbProductName = "AULA-S75Pro",
                hidPhys = "usb-1/input3",
                interfaceNumber = 3,
                sysfsPath = "/sys/class/hidraw/hidraw12",
                parsedDescriptor = HidParsedDescriptor(
                    rawBytes = ByteArray(0),
                    collections = listOf(HidCollectionNode(0x01, 0xFF13, 0x0001, emptyList(), emptyList())),
                    reportSummaries = listOf(HidReportSummary(HidReportType.FEATURE, 0, 512L, emptyList())),
                    warnings = emptyList()
                )
            )
            val v9ProPlus = HidrawDeviceInfo(
                deviceId = "v9-if1",
                nodeName = "hidraw1",
                nodePath = "/dev/hidraw1",
                busType = 0x03,
                vendorId = 0x320F,
                productId = 0x22BA,
                hidName = "AULA V9 Pro+",
                usbProductName = "AULA V9 Pro+",
                hidPhys = "usb-2/input1",
                interfaceNumber = 1,
                sysfsPath = "/sys/class/hidraw/hidraw1",
                parsedDescriptor = HidParsedDescriptor(
                    rawBytes = ByteArray(0),
                    collections = listOf(HidCollectionNode(0x01, 0xFF1C, 0x0092, emptyList(), emptyList())),
                    reportSummaries = emptyList(),
                    warnings = emptyList()
                )
            )

            var enumerated = listOf(s75Boot, s75Config)
            val transport = object : RootHidTransport {
                override val connectionEvents: Flow<Pair<HidrawDeviceInfo, Boolean>> = MutableSharedFlow()
                override suspend fun enumerateDevices(): Result<List<HidrawDeviceInfo>> = Result.success(enumerated)
                override suspend fun getDeviceInfo(deviceId: String): Result<HidrawDeviceInfo> = Result.failure(UnsupportedOperationException())
                override suspend fun getReportDescriptor(deviceId: String): Result<HidParsedDescriptor> = Result.failure(UnsupportedOperationException())
                override suspend fun open(deviceId: String): Result<Unit> = Result.success(Unit)
                override suspend fun close(deviceId: String): Result<Unit> = Result.success(Unit)
                override suspend fun sendReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> = Result.success(data.size)
                override suspend fun sendFeatureReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> = Result.success(data.size)
                override suspend fun receiveFeatureReport(deviceId: String, reportId: Int): Result<ByteArray> = Result.success(ByteArray(0))
                override fun observeInputReports(deviceId: String): Flow<HidInputReportEvent> = emptyFlow()
            }

            var pickerCalled = false
            val bridge = WebHidBridge(
                transport = transport,
                onRequestDevicePicker = { candidates, cb ->
                    pickerCalled = true
                    cb(emptyList())
                },
                mainDispatcher = Dispatchers.Unconfined,
                autoAuthorize = true
            )

            val usbRes = bridge.handleRequestDevice(JSONObject().put("filters", JSONArray()))
            assertTrue(pickerCalled)
            assertEquals(0, usbRes.getJSONArray("devices").length())

            // V9 Pro+ continues to auto-authorize without picker
            pickerCalled = false
            enumerated = listOf(v9ProPlus)
            val v9Res = bridge.handleRequestDevice(JSONObject().put("filters", JSONArray()))
            assertFalse(pickerCalled)
            assertEquals(1, v9Res.getJSONArray("devices").length())
        }
    }
}
