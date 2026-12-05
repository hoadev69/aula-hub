package com.aula.hub.s75pro

import com.aula.hub.bridge.WebHidBridge
import com.aula.hub.bridge.WebHidFilter
import com.aula.hub.hidraw.HidCollectionNode
import com.aula.hub.hidraw.HidInputReportEvent
import com.aula.hub.hidraw.HidParsedDescriptor
import com.aula.hub.hidraw.HidReportSummary
import com.aula.hub.hidraw.HidReportType
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootHidTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class S75ProUsbConnectionManagerTest {

    @Test
    fun `selects S75 Pro USB configuration interface and rejects boot consumer and TFT interfaces`() = runBlocking {
        val bootKeyboard = s75Interface("dev-boot", "hidraw9", 0, 0x0001, 0x0006, inputBytes = 8)
        val consumerNkro = s75Interface("dev-nkro", "hidraw10", 1, 0x000C, 0x0001, inputBytes = 8)
        val tftScreen = s75Interface("dev-tft", "hidraw11", 2, 0xFF68, 0x0061, outputBytes = 4096)
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64, inputBytes = 64, outputBytes = 64)

        val transport = FakeUsbTransport(listOf(bootKeyboard, consumerNkro, tftScreen, usbConfig))
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        manager.onDevicesUpdated(transport.devices)
        assertEquals(S75ProUsbConnectionStatus.DISCOVERED, manager.state.value.status)
        assertEquals("dev-cfg", manager.state.value.selectedDevice?.deviceId)

        val res = manager.connect(transport.devices)
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, res.status)
        assertEquals("dev-cfg", res.ownedDeviceId)
        assertEquals(FeatureResponseKind.READ_OK_NO_CMD, res.responseKind)
        assertEquals(listOf("dev-cfg"), transport.openedIds)
        assertEquals(listOf("dev-cfg"), transport.featureRequestedIds)
    }

    @Test
    fun `rejects non-config interfaces when config interface is absent`() = runBlocking {
        val bootKeyboard = s75Interface("dev-boot", "hidraw9", 0, 0x0001, 0x0006, inputBytes = 8)
        val consumerNkro = s75Interface("dev-nkro", "hidraw10", 1, 0x000C, 0x0001, inputBytes = 8)
        val tftScreen = s75Interface("dev-tft", "hidraw11", 2, 0xFF68, 0x0061, outputBytes = 4096)

        val transport = FakeUsbTransport(listOf(bootKeyboard, consumerNkro, tftScreen))
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        val res = manager.connect(transport.devices)
        assertEquals(S75ProUsbConnectionStatus.DISCONNECTED, res.status)
        assertTrue(transport.openedIds.isEmpty())
    }

    @Test
    fun `valid 64-byte idle Feature Report with status 0x00 transitions to CONNECTED`() = runBlocking {
        val usbConfig = s75Interface("exact-s75-id-12", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val transport = FakeUsbTransport(listOf(usbConfig)) // Default is 64 zero bytes (status 0x00)
        val logs = mutableListOf<String>()
        val manager = S75ProUsbConnectionManager(transport) { _, msg -> logs += msg }

        val res = manager.connect(listOf(usbConfig))
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, res.status)
        assertEquals("exact-s75-id-12", res.ownedDeviceId)
        assertEquals(65, res.requestedFeatureLength)
        assertEquals(64, res.actualResponseLength)
        assertEquals(FeatureResponseKind.READ_OK_NO_CMD, res.responseKind)
        assertTrue(logs.any { it.contains("exact-s75-id-12") })
        assertTrue(logs.any { it.contains("CONNECTED") })
    }

    @Test
    fun `valid 64-byte response with status 0x01 is recorded as SUCCESS_ACK without requiring SET_FEATURE`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val transport = FakeUsbTransport(listOf(usbConfig)).apply {
            featureResponse = ByteArray(64).apply {
                this[0] = 0x04
                this[1] = 0x18
                this[2] = 0x00
                this[3] = 0x01
            }
        }
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        val res = manager.connect(listOf(usbConfig))
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, res.status)
        assertEquals(FeatureResponseKind.SUCCESS_ACK, res.responseKind)
    }

    @Test
    fun `valid 65-byte response with leading Report ID 0x00 transitions to CONNECTED`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val transport = FakeUsbTransport(listOf(usbConfig)).apply {
            featureResponse = ByteArray(65) // Leading 0x00 reportId + 64 zero payload bytes
        }
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        val res = manager.connect(listOf(usbConfig))
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, res.status)
        assertEquals(65, res.actualResponseLength)
        assertEquals(FeatureResponseKind.READ_OK_NO_CMD, res.responseKind)
    }

    @Test
    fun `standalone status 0xFF is not classified as BUSY and transitions to CONNECTED as READ_OK_NO_CMD`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val transport = FakeUsbTransport(listOf(usbConfig)).apply {
            featureResponse = ByteArray(64).apply {
                this[3] = 0xFF.toByte()
            }
        }
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        val res = manager.connect(listOf(usbConfig))
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, res.status)
        assertEquals(FeatureResponseKind.READ_OK_NO_CMD, res.responseKind)
        assertTrue(transport.closedIds.isEmpty())
    }

    @Test
    fun `open failure transitions to ERROR and preserves native errno`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val transport = FakeUsbTransport(listOf(usbConfig)).apply {
            openError = IllegalStateException("open(/dev/hidraw12) failed: Permission denied (-13)")
        }
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        val res = manager.connect(listOf(usbConfig))
        assertEquals(S75ProUsbConnectionStatus.ERROR, res.status)
        assertNull(res.ownedDeviceId)
        assertTrue(res.errorMessage?.contains("-13") == true)
        assertTrue(transport.featureRequestedIds.isEmpty())
    }

    @Test
    fun `feature ioctl failure preserves errno and closes manager-owned handle`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val transport = FakeUsbTransport(listOf(usbConfig)).apply {
            featureError = IllegalStateException("HIDIOCGFEATURE(/dev/hidraw12, id=0x00) failed: Broken pipe (-32)")
        }
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        val res = manager.connect(listOf(usbConfig))
        assertEquals(S75ProUsbConnectionStatus.ERROR, res.status)
        assertEquals(FeatureResponseKind.NATIVE_IOCTL_ERROR, res.responseKind)
        assertTrue(res.errorMessage?.contains("-32") == true)
        assertEquals(listOf("dev-cfg"), transport.closedIds)
    }

    @Test
    fun `invalid response length remains MALFORMED_RESPONSE and closes manager-owned handle`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val transport = FakeUsbTransport(listOf(usbConfig)).apply {
            featureResponse = byteArrayOf(0x04, 0x18, 0x00) // Invalid short length
        }
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        val res = manager.connect(listOf(usbConfig))
        assertEquals(S75ProUsbConnectionStatus.ERROR, res.status)
        assertEquals(FeatureResponseKind.MALFORMED_RESPONSE, res.responseKind)
        assertEquals(listOf("dev-cfg"), transport.closedIds)
    }

    @Test
    fun `incorrect leading Report ID in 65-byte response is rejected as MALFORMED_RESPONSE`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val transport = FakeUsbTransport(listOf(usbConfig)).apply {
            featureResponse = ByteArray(65).apply {
                this[0] = 0x05 // Unexpected Report ID; expected 0x00
            }
        }
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        val res = manager.connect(listOf(usbConfig))
        assertEquals(S75ProUsbConnectionStatus.ERROR, res.status)
        assertEquals(FeatureResponseKind.MALFORMED_RESPONSE, res.responseKind)
        assertEquals(listOf("dev-cfg"), transport.closedIds)
    }

    @Test
    fun `device disconnect during connection cleans up and reports error`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val transport = FakeUsbTransport(listOf(usbConfig)).apply {
            dropDeviceAfterOpen = true
        }
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        val res = manager.connect(listOf(usbConfig))
        assertEquals(S75ProUsbConnectionStatus.ERROR, res.status)
        assertEquals(listOf("dev-cfg"), transport.closedIds)
    }

    @Test
    fun `duplicate concurrent connection attempts are protected`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val transport = FakeUsbTransport(listOf(usbConfig)).apply {
            onOpenEntered = {
                started.complete(Unit)
                gate.await()
            }
        }
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        val first = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        started.await()

        val second = manager.connect(listOf(usbConfig))
        assertEquals(S75ProUsbConnectionStatus.OPENING, second.status)
        assertEquals(1, transport.openedIds.size)

        gate.complete(Unit)
        val firstRes = first.await()
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, firstRes.status)
    }

    @Test
    fun `manager-owned handle is closed on disconnect and unplug`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val transport = FakeUsbTransport(listOf(usbConfig))
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        val res = manager.connect(listOf(usbConfig))
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, res.status)
        assertEquals("dev-cfg", res.ownedDeviceId)

        manager.disconnect(listOf(usbConfig))
        assertEquals(S75ProUsbConnectionStatus.DISCOVERED, manager.state.value.status)
        assertNull(manager.state.value.ownedDeviceId)
        assertEquals(listOf("dev-cfg"), transport.closedIds)

        // Connect again then unplug
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, manager.connect(listOf(usbConfig)).status)
        manager.onDevicesUpdated(emptyList())
        assertEquals(S75ProUsbConnectionStatus.ERROR, manager.state.value.status)
        assertNull(manager.state.value.ownedDeviceId)
        assertEquals(2, transport.closedIds.size)
    }

    @Test
    fun `externally opened handle is never closed on disconnect or unplug`() = runBlocking {
        val externallyOpened = s75Interface("dev-ext", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
            .copy(isOpened = true)
        val transport = FakeUsbTransport(listOf(externallyOpened))
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        val res = manager.connect(listOf(externallyOpened))
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, res.status)
        assertNull(res.ownedDeviceId)
        assertTrue(transport.openedIds.isEmpty())

        manager.disconnect(listOf(externallyOpened))
        assertTrue(transport.closedIds.isEmpty())
        assertEquals(S75ProUsbConnectionStatus.DISCOVERED, manager.state.value.status)

        // Connect again while externally opened, then unplug
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, manager.connect(listOf(externallyOpened)).status)
        manager.onDevicesUpdated(emptyList())
        assertTrue(transport.closedIds.isEmpty())
        assertEquals(S75ProUsbConnectionStatus.ERROR, manager.state.value.status)
    }

    @Test
    fun `ambiguous configuration interfaces do not auto-select first candidate`() = runBlocking {
        val cfg1 = s75Interface("dev-cfg-1", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val cfg2 = s75Interface("dev-cfg-2", "hidraw16", 3, 0xFF13, 0x0001, featureBytes = 64)
        val transport = FakeUsbTransport(listOf(cfg1, cfg2))
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        val res = manager.connect(listOf(cfg1, cfg2))
        assertEquals(S75ProUsbConnectionStatus.AMBIGUOUS, res.status)
        assertEquals(2, res.ambiguousCandidates.size)
        assertTrue(transport.openedIds.isEmpty())
    }

    @Test
    fun `V9 Pro+ WebHID filter matching and productName resolution remain unchanged`() {
        val v9Device = HidrawDeviceInfo(
            deviceId = "v9-if1",
            nodeName = "hidraw1",
            nodePath = "/dev/hidraw1",
            busType = 0x03,
            vendorId = 0x320F,
            productId = 0x22BA,
            hidName = "AULA V9 Pro+",
            usbProductName = "AULA V9 Pro+",
            hidPhys = "usb-1/input1",
            interfaceNumber = 1,
            sysfsPath = "/sys/class/hidraw/hidraw1",
            parsedDescriptor = descriptor(0xFF1C, 0x0092, inputBytes = 64, outputBytes = 64)
        )
        val filter = WebHidFilter(vendorId = 0x320F, productId = 0x22BA, usagePage = 0xFF1C, usage = 0x0092)
        assertTrue(filter.matches(v9Device))
        assertEquals(0x320F, v9Device.vendorId)
        assertEquals(0x22BA, v9Device.productId)
        assertEquals("AULA V9 Pro+", WebHidBridge.resolveWebHidProductName(v9Device))
        val collections = v9Device.parsedDescriptor?.collections.orEmpty()
        assertEquals(1, collections.size)
        assertEquals(0xFF1C, collections.single().usagePage)
        assertEquals(0x0092, collections.single().usage)
    }

    private fun s75Interface(
        deviceId: String,
        nodeName: String,
        interfaceNumber: Int,
        usagePage: Int,
        usage: Int,
        inputBytes: Int? = null,
        outputBytes: Int? = null,
        featureBytes: Int? = null
    ): HidrawDeviceInfo = HidrawDeviceInfo(
        deviceId = deviceId,
        nodeName = nodeName,
        nodePath = "/dev/$nodeName",
        busType = 0x03,
        vendorId = 0x0C45,
        productId = 0x800A,
        hidName = "AULA-S75Pro",
        usbProductName = "AULA-S75Pro",
        hidPhys = "usb-0000:00:00.0-1/input$interfaceNumber",
        interfaceNumber = interfaceNumber,
        sysfsPath = "/sys/class/hidraw/$nodeName",
        parsedDescriptor = descriptor(usagePage, usage, inputBytes, outputBytes, featureBytes)
    )

    private fun descriptor(
        usagePage: Int,
        usage: Int,
        inputBytes: Int? = null,
        outputBytes: Int? = null,
        featureBytes: Int? = null
    ): HidParsedDescriptor {
        val summaries = buildList {
            if (inputBytes != null) add(HidReportSummary(HidReportType.INPUT, 0, inputBytes * 8L, emptyList()))
            if (outputBytes != null) add(HidReportSummary(HidReportType.OUTPUT, 0, outputBytes * 8L, emptyList()))
            if (featureBytes != null) add(HidReportSummary(HidReportType.FEATURE, 0, featureBytes * 8L, emptyList()))
        }
        return HidParsedDescriptor(
            rawBytes = byteArrayOf(0x05, 0x01),
            collections = listOf(
                HidCollectionNode(0x01, usagePage, usage, emptyList(), summaries)
            ),
            reportSummaries = summaries,
            warnings = emptyList()
        )
    }

    private class FakeUsbTransport(
        var devices: List<HidrawDeviceInfo>
    ) : RootHidTransport {
        val openedIds = mutableListOf<String>()
        val closedIds = mutableListOf<String>()
        val featureRequestedIds = mutableListOf<String>()
        var openError: Throwable? = null
        var featureError: Throwable? = null
        var dropDeviceAfterOpen = false
        var onOpenEntered: (suspend () -> Unit)? = null
        var featureResponse: ByteArray = ByteArray(64) // Default realistic idle buffer (all 0x00)

        override val connectionEvents: Flow<Pair<HidrawDeviceInfo, Boolean>> = MutableSharedFlow()

        override suspend fun enumerateDevices(): Result<List<HidrawDeviceInfo>> = Result.success(devices)

        override suspend fun getDeviceInfo(deviceId: String): Result<HidrawDeviceInfo> {
            val found = devices.firstOrNull { it.deviceId == deviceId }
                ?: return Result.failure(NoSuchElementException("Not found: $deviceId"))
            return Result.success(found)
        }

        override suspend fun getReportDescriptor(deviceId: String): Result<HidParsedDescriptor> =
            getDeviceInfo(deviceId).mapCatching { it.parsedDescriptor!! }

        override suspend fun open(deviceId: String): Result<Unit> {
            openedIds += deviceId
            onOpenEntered?.invoke()
            openError?.let { return Result.failure(it) }
            if (dropDeviceAfterOpen) {
                devices = devices.filterNot { it.deviceId == deviceId }
            }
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

        override suspend fun receiveFeatureReport(deviceId: String, reportId: Int): Result<ByteArray> {
            featureRequestedIds += deviceId
            featureError?.let { return Result.failure(it) }
            return Result.success(featureResponse)
        }

        override fun observeInputReports(deviceId: String): Flow<HidInputReportEvent> = emptyFlow()
    }
}
