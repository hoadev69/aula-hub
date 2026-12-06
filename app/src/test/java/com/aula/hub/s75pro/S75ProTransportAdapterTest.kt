package com.aula.hub.s75pro

import com.aula.hub.hidraw.HidCollectionNode
import com.aula.hub.hidraw.HidInputReportEvent
import com.aula.hub.hidraw.HidParsedDescriptor
import com.aula.hub.hidraw.HidReportDescriptorParser
import com.aula.hub.hidraw.HidReportSummary
import com.aula.hub.hidraw.HidReportType
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.HidrawSysfsParser
import com.aula.hub.hidraw.RootHidTransport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class S75ProTransportAdapterTest {

    private fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }

    private fun dev(
        id: String,
        vid: Int,
        pid: Int,
        ifNum: Int,
        rdescHex: String,
        product: String
    ): HidrawDeviceInfo = HidrawDeviceInfo(
        deviceId = id,
        nodeName = id,
        nodePath = "/dev/$id",
        busType = 0x03,
        vendorId = vid,
        productId = pid,
        hidName = product,
        usbProductName = product,
        hidPhys = "usb-test/input$ifNum",
        interfaceNumber = ifNum,
        sysfsPath = "/sys/class/hidraw/$id",
        parsedDescriptor = HidReportDescriptorParser.parse(hexToBytes(rdescHex))
    )

    @Test
    fun `S75ProDeviceSelector picks verified USB IF3 FF13 and 24G IF3 FF60 without touching V9 Pro Plus`() {
        // Exact report descriptors captured from Fold4 in Phase 2A
        val usbIf0 = dev(
            "hidraw9", 0x0C45, 0x800A, 0,
            "05010906a101050719e029e71500250175019508810295017508810195057501050819012905910295017503910195067508150026ff00050719002a65008100c0",
            "AULA-S75Pro"
        )
        val usbIf2Screen = dev(
            "hidraw11", 0x0C45, 0x800A, 2,
            "0668ff0961a1010962150026ff009540750881020963150026ff0096001075089102c0",
            "AULA-S75Pro"
        )
        val usbIf3Config = dev(
            "hidraw12", 0x0C45, 0x800A, 3,
            "0613ff0901a101150026ff007508954009028102090391020a00ffb102c0",
            "AULA-S75Pro"
        )
        val dongleIf3Ff60 = dev(
            "hidraw6", 0x05AC, 0x024F, 3,
            "0660ff0961a1010962150026ff009520750881020963150026ff00952075089102c0",
            "2.4G Dongle"
        )
        val dongleIf4Ff59 = dev(
            "hidraw7", 0x05AC, 0x024F, 4,
            "0659ff0961a1010962150026ff009540750881020963150026ff00954075089102c0",
            "2.4G Dongle"
        )
        val v9ProPlus = dev(
            "hidraw1", 0x320F, 0x22BA, 1,
            "061cff0992a101850419002aff00150026ff007508953f910019002aff008100c0",
            "AULA-V9Pro+"
        )

        val all = listOf(v9ProPlus, usbIf0, usbIf2Screen, usbIf3Config, dongleIf4Ff59, dongleIf3Ff60)

        assertEquals(usbIf3Config, S75ProDeviceSelector.selectUsbConfigDevice(all))
        assertEquals(usbIf2Screen, S75ProDeviceSelector.selectUsbScreenDevice(all))
        assertEquals(dongleIf3Ff60, S75ProDeviceSelector.selectDongleConfigDevice(all))

        assertEquals(
            "AULA S75 Pro USB (Config 0xFF13)",
            HidrawSysfsParser.matchKnownProfileLabel(0x0C45, 0x800A, 3, usbIf3Config.parsedDescriptor)
        )
        assertEquals(
            "AULA S75 Pro USB (Screen 0xFF68)",
            HidrawSysfsParser.matchKnownProfileLabel(0x0C45, 0x800A, 2, usbIf2Screen.parsedDescriptor)
        )
        assertEquals(
            "AULA S75 Pro 2.4G Dongle (Config 0xFF60)",
            HidrawSysfsParser.matchKnownProfileLabel(0x05AC, 0x024F, 3, dongleIf3Ff60.parsedDescriptor)
        )
        assertEquals(
            "AULA V9 Pro+ (Keyboard + Vendor Reports)",
            HidrawSysfsParser.matchKnownProfileLabel(0x320F, 0x22BA, 1, v9ProPlus.parsedDescriptor)
        )
    }

    @Test
    fun `USB Feature transport uses receiveFeatureReport and 24G transport uses sendReport plus inputReports`() {
        runBlocking {
        val usbDevice = dev(
            "hidraw12", 0x0C45, 0x800A, 3,
            "0613ff0901a101150026ff007508954009028102090391020a00ffb102c0",
            "AULA-S75Pro"
        )
        val dongleDevice = dev(
            "hidraw6", 0x05AC, 0x024F, 3,
            "0660ff0961a1010962150026ff009520750881020963150026ff00952075089102c0",
            "2.4G Dongle"
        )

        val inputFlow = MutableSharedFlow<HidInputReportEvent>(extraBufferCapacity = 4)
        var featureReadCalled = false
        var outputSent: ByteArray? = null

        val fakeTransport = object : RootHidTransport {
            override val connectionEvents: Flow<Pair<HidrawDeviceInfo, Boolean>> = emptyFlow()
            override suspend fun enumerateDevices(): Result<List<HidrawDeviceInfo>> = Result.success(emptyList())
            override suspend fun getDeviceInfo(deviceId: String): Result<HidrawDeviceInfo> = Result.failure(UnsupportedOperationException())
            override suspend fun getReportDescriptor(deviceId: String): Result<HidParsedDescriptor> = Result.failure(UnsupportedOperationException())
            override suspend fun open(deviceId: String): Result<Unit> = Result.success(Unit)
            override suspend fun close(deviceId: String): Result<Unit> = Result.success(Unit)
            override suspend fun sendReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> {
                outputSent = data
                val rsp = Aula04Protocol.encodeDongleFrame(Aula04Protocol.DongleCmd.BATTERY, 0x01, 0x00, byteArrayOf(77))
                inputFlow.tryEmit(HidInputReportEvent(deviceId, 0, rsp))
                return Result.success(data.size)
            }
            override suspend fun sendFeatureReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> =
                Result.failure(AssertionError("sendFeatureReport must not be called in read-only probe"))
            override suspend fun receiveFeatureReport(deviceId: String, reportId: Int): Result<ByteArray> {
                featureReadCalled = true
                // RootHidService preserves the leading 0x00 reportId byte for unnumbered Feature reports (65 bytes total).
                val raw = ByteArray(65)
                raw[1] = 0x04
                raw[2] = Aula04Protocol.UsbOp.BEGIN.toByte()
                raw[4] = Aula04Protocol.USB_ACK_OK.toByte()
                return Result.success(raw)
            }
            override fun observeInputReports(deviceId: String): Flow<HidInputReportEvent> = inputFlow
        }

        val usbAdapter = S75ProUsbFeatureTransport(fakeTransport, usbDevice)
        val usbProbe = usbAdapter.probeReadOnly().getOrThrow()
        assertEquals(true, featureReadCalled)
        assertNull(usbProbe.requestBytes)
        assertEquals(65, usbProbe.responseBytes?.size)
        val decodedAck = Aula04Protocol.decodeUsbFeatureResponse(usbProbe.responseBytes!!)
        assertEquals(Aula04Protocol.UsbOp.BEGIN, decodedAck.op)
        assertEquals(true, decodedAck.isSuccessAck)

        val dongleAdapter = S75ProDongle24gTransport(fakeTransport, dongleDevice)
        val dongleProbe = dongleAdapter.probeReadOnly().getOrThrow()
        assertNotNull(outputSent)
        assertArrayEquals(Aula04Protocol.encodeDongleBatteryRequest(0), outputSent)
        assertEquals(77, dongleProbe.batteryPercent)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { usbAdapter.sendFeatureReport(0, ByteArray(32)) }
        }
        }
    }

    @Test
    fun `isUsbConfigCandidate matches nested 0xFF13 collection and diagnostics explain mismatches`() {
        val nested = HidrawDeviceInfo(
            deviceId = "nested-usb",
            nodeName = "hidraw12",
            nodePath = "/dev/hidraw12",
            busType = 0x03,
            vendorId = 0x0C45,
            productId = 0x800A,
            hidName = "AULA-S75Pro",
            usbProductName = "AULA-S75Pro",
            hidPhys = "usb-test/input3",
            interfaceNumber = 3,
            sysfsPath = "/sys/class/hidraw/hidraw12",
            parsedDescriptor = HidParsedDescriptor(
                rawBytes = ByteArray(0),
                collections = listOf(
                    HidCollectionNode(
                        collectionType = 0x01,
                        usagePage = 0x0001,
                        usage = 0x0006,
                        children = listOf(
                            HidCollectionNode(
                                collectionType = 0x02,
                                usagePage = 0xFF13,
                                usage = 0x0001,
                                children = emptyList(),
                                reports = emptyList()
                            )
                        ),
                        reports = emptyList()
                    )
                ),
                reportSummaries = listOf(
                    HidReportSummary(
                        reportType = HidReportType.FEATURE,
                        reportId = 0,
                        totalBits = 512L,
                        fields = emptyList()
                    )
                ),
                warnings = emptyList()
            )
        )

        assertEquals(true, S75ProDeviceSelector.isUsbConfigCandidate(nested))
        val okDiag = S75ProDeviceSelector.describeUsbConfigMatchDiagnostics(nested)
        assertEquals(true, okDiag.startsWith("Matched S75 Pro USB Config"))

        val wrongSize = nested.copy(
            parsedDescriptor = nested.parsedDescriptor!!.copy(
                reportSummaries = listOf(
                    HidReportSummary(
                        reportType = HidReportType.FEATURE,
                        reportId = 0,
                        totalBits = 256L,
                        fields = emptyList()
                    )
                )
            )
        )
        assertEquals(false, S75ProDeviceSelector.isUsbConfigCandidate(wrongSize))
        val failDiag = S75ProDeviceSelector.describeUsbConfigMatchDiagnostics(wrongSize)
        assertEquals(true, failDiag.contains("Feature(0)=32B (expected 64B"))
    }

    @Test
    fun `keymap block and USB control sequence send 64B feature reports with BEGIN OP DATA END APPLY`() {
        runBlocking {
            val usbDevice = dev(
                "hidraw12", 0x0C45, 0x800A, 3,
                "0613ff0901a101150026ff007508954009028102090391020a00ffb102c0",
                "AULA-S75Pro"
            )
            val sentFeatures = mutableListOf<ByteArray>()
            val fakeTransport = object : RootHidTransport {
                override val connectionEvents: Flow<Pair<HidrawDeviceInfo, Boolean>> = emptyFlow()
                override suspend fun enumerateDevices(): Result<List<HidrawDeviceInfo>> = Result.success(emptyList())
                override suspend fun getDeviceInfo(deviceId: String): Result<HidrawDeviceInfo> = Result.failure(UnsupportedOperationException())
                override suspend fun getReportDescriptor(deviceId: String): Result<HidParsedDescriptor> = Result.failure(UnsupportedOperationException())
                override suspend fun open(deviceId: String): Result<Unit> = Result.success(Unit)
                override suspend fun close(deviceId: String): Result<Unit> = Result.success(Unit)
                override suspend fun sendReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> = Result.success(data.size)
                override suspend fun sendFeatureReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> {
                    sentFeatures += data.copyOf()
                    return Result.success(data.size)
                }
                override suspend fun receiveFeatureReport(deviceId: String, reportId: Int): Result<ByteArray> {
                    val lastOp = sentFeatures.lastOrNull()?.getOrNull(1) ?: 0
                    val ack = ByteArray(65)
                    ack[1] = 0x04
                    ack[2] = lastOp
                    ack[4] = Aula04Protocol.USB_ACK_OK.toByte()
                    return Result.success(ack)
                }
                override fun observeInputReports(deviceId: String): Flow<HidInputReportEvent> = emptyFlow()
            }

            val adapter = S75ProUsbFeatureTransport(fakeTransport, usbDevice)
            val logs = mutableListOf<PacketLogEntry>()
            adapter.applyLighting(mode = 1, red = 10, green = 20, blue = 30, onLog = { logs += it }).getOrThrow()

            // BEGIN -> LIGHT -> DATA -> END -> APPLY
            assertEquals(5, sentFeatures.size)
            assertEquals(Aula04Protocol.UsbOp.BEGIN, sentFeatures[0][1].toInt() and 0xFF)
            assertEquals(Aula04Protocol.UsbOp.LIGHT, sentFeatures[1][1].toInt() and 0xFF)
            assertEquals(1, sentFeatures[2][0].toInt() and 0xFF)
            assertEquals(10, sentFeatures[2][1].toInt() and 0xFF)
            assertEquals(Aula04Protocol.UsbOp.END, sentFeatures[3][1].toInt() and 0xFF)
            assertEquals(Aula04Protocol.UsbOp.APPLY, sentFeatures[4][1].toInt() and 0xFF)
            assertEquals(true, logs.isNotEmpty())

            val keymapBlock = Aula04Protocol.encodeUsbKeymapBlock(
                mapOf(0x29 to Aula04Protocol.KeyAction.Key(0x2C)) // Esc (idx=1) -> Space (0x2C)
            )
            assertEquals(Aula04Protocol.BLOCK_SIZE, keymapBlock.size)
            assertEquals(0x02, keymapBlock[4].toInt() and 0xFF)
            assertEquals(0x2C, keymapBlock[6].toInt() and 0xFF)
            assertEquals(0xAA, keymapBlock[Aula04Protocol.BLOCK_SIZE - 2].toInt() and 0xFF)
            assertEquals(0x55, keymapBlock[Aula04Protocol.BLOCK_SIZE - 1].toInt() and 0xFF)
        }
    }
}
