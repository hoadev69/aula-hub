package com.aula.hub.s75pro

import com.aula.hub.hidraw.HidInputReportEvent
import com.aula.hub.hidraw.HidParsedDescriptor
import com.aula.hub.hidraw.HidReportDescriptorParser
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootHidTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class S75ProReadOnlyProbeTest {

    private fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }

    private fun usbConfigDevice(id: String = "usb-if3", opened: Boolean = false): HidrawDeviceInfo = HidrawDeviceInfo(
        deviceId = id,
        nodeName = "hidraw12",
        nodePath = "/dev/hidraw12",
        busType = 0x03,
        vendorId = 0x0C45,
        productId = 0x800A,
        hidName = "SONiX AULA-S75Pro",
        usbProductName = "AULA-S75Pro",
        hidPhys = "usb-1/input3",
        interfaceNumber = 3,
        sysfsPath = "/sys/class/hidraw/hidraw12",
        isOpened = opened,
        parsedDescriptor = HidReportDescriptorParser.parse(
            hexToBytes("0613ff0901a101150026ff007508954009028102090391020a00ffb102c0")
        )
    )

    private fun dongleConfigDevice(
        id: String = "dongle-if3",
        nodeName: String = "hidraw6",
        opened: Boolean = false
    ): HidrawDeviceInfo = HidrawDeviceInfo(
        deviceId = id,
        nodeName = nodeName,
        nodePath = "/dev/$nodeName",
        busType = 0x03,
        vendorId = 0x05AC,
        productId = 0x024F,
        hidName = "2.4G Dongle",
        usbProductName = "2.4G Dongle",
        hidPhys = "usb-$nodeName/input3",
        interfaceNumber = 3,
        sysfsPath = "/sys/class/hidraw/$nodeName",
        isOpened = opened,
        parsedDescriptor = HidReportDescriptorParser.parse(
            hexToBytes("0660ff0961a1010962150026ff009520750881020963150026ff00952075089102c0")
        )
    )

    @Test
    fun `USB probe parses 65B response and skips open and close when already opened`() = runBlocking {
        var openCalls = 0
        var closeCalls = 0
        val fake = object : RootHidTransport {
            override val connectionEvents: Flow<Pair<HidrawDeviceInfo, Boolean>> = emptyFlow()
            override suspend fun enumerateDevices(): Result<List<HidrawDeviceInfo>> = Result.success(emptyList())
            override suspend fun getDeviceInfo(deviceId: String): Result<HidrawDeviceInfo> = Result.failure(UnsupportedOperationException())
            override suspend fun getReportDescriptor(deviceId: String): Result<HidParsedDescriptor> = Result.failure(UnsupportedOperationException())
            override suspend fun open(deviceId: String): Result<Unit> { openCalls++; return Result.success(Unit) }
            override suspend fun close(deviceId: String): Result<Unit> { closeCalls++; return Result.success(Unit) }
            override suspend fun sendReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> =
                Result.failure(AssertionError("sendReport must not be called"))
            override suspend fun sendFeatureReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> =
                Result.failure(AssertionError("sendFeatureReport must not be called"))
            override suspend fun receiveFeatureReport(deviceId: String, reportId: Int): Result<ByteArray> {
                val raw = ByteArray(65)
                raw[1] = 0x04
                raw[2] = Aula04Protocol.UsbOp.BEGIN.toByte()
                raw[4] = 0x01
                return Result.success(raw)
            }
            override fun observeInputReports(deviceId: String): Flow<HidInputReportEvent> = emptyFlow()
        }

        val runner = S75ProReadOnlyProbeRunner()
        val state = runner.probeUsbFeatureZero(fake, usbConfigDevice(opened = true))
        assertEquals(0, openCalls)
        assertEquals(0, closeCalls)
        assertEquals(ProbeStatus.SUCCESS, state.status)
        assertEquals(65, state.responseLength)
        assertTrue(state.parsedStatus!!.contains("op=0x18"))
    }

    @Test
    fun `24G probe handles valid battery, timeout, invalid checksum, invalid length, and disconnect`() = runBlocking {
        val inputFlow = MutableSharedFlow<HidInputReportEvent>(extraBufferCapacity = 4)
        var nextRsp: ByteArray? = null
        var failSend: Throwable? = null
        val sentIds = mutableListOf<String>()

        val fake = object : RootHidTransport {
            override val connectionEvents: Flow<Pair<HidrawDeviceInfo, Boolean>> = emptyFlow()
            override suspend fun enumerateDevices(): Result<List<HidrawDeviceInfo>> = Result.success(emptyList())
            override suspend fun getDeviceInfo(deviceId: String): Result<HidrawDeviceInfo> = Result.failure(UnsupportedOperationException())
            override suspend fun getReportDescriptor(deviceId: String): Result<HidParsedDescriptor> = Result.failure(UnsupportedOperationException())
            override suspend fun open(deviceId: String): Result<Unit> = Result.success(Unit)
            override suspend fun close(deviceId: String): Result<Unit> = Result.success(Unit)
            override suspend fun sendReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> {
                failSend?.let { return Result.failure(it) }
                sentIds.add(deviceId)
                nextRsp?.let { inputFlow.tryEmit(HidInputReportEvent(deviceId, 0, it)) }
                return Result.success(data.size)
            }
            override suspend fun sendFeatureReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> =
                Result.failure(AssertionError("sendFeatureReport must not be called"))
            override suspend fun receiveFeatureReport(deviceId: String, reportId: Int): Result<ByteArray> =
                Result.failure(AssertionError("receiveFeatureReport must not be called"))
            override fun observeInputReports(deviceId: String): Flow<HidInputReportEvent> = inputFlow
        }

        val runner = S75ProReadOnlyProbeRunner()
        val dongleA = dongleConfigDevice(id = "dongle-A", nodeName = "hidraw6")
        val dongleB = dongleConfigDevice(id = "dongle-B", nodeName = "hidraw13")

        // 1. Valid battery on dongleA
        nextRsp = Aula04Protocol.encodeDongleFrame(Aula04Protocol.DongleCmd.BATTERY, 0x01, 0x00, byteArrayOf(82))
        val okState = runner.probeDongleBattery(fake, dongleA, timeoutMs = 100)
        assertEquals(ProbeStatus.SUCCESS, okState.status)
        assertEquals(true, okState.checksumValid)
        assertEquals(82, okState.batteryPercent)

        // 2. Multiple devices with same VID/PID target distinct deviceId
        nextRsp = Aula04Protocol.encodeDongleFrame(Aula04Protocol.DongleCmd.BATTERY, 0x01, 0x00, byteArrayOf(64))
        val bState = runner.probeDongleBattery(fake, dongleB, timeoutMs = 100)
        assertEquals(ProbeStatus.SUCCESS, bState.status)
        assertEquals(64, bState.batteryPercent)
        assertEquals(listOf("dongle-A", "dongle-B"), sentIds)

        // 3. Timeout when no response arrives
        nextRsp = null
        val timeoutState = runner.probeDongleBattery(fake, dongleA, timeoutMs = 30)
        assertEquals(ProbeStatus.TIMEOUT, timeoutState.status)

        // 4. Invalid checksum
        val badChecksum = Aula04Protocol.encodeDongleFrame(Aula04Protocol.DongleCmd.BATTERY, 0x01, 0x00, byteArrayOf(50))
        badChecksum[31] = (badChecksum[31].toInt() xor 0xFF).toByte()
        nextRsp = badChecksum
        val badCkState = runner.probeDongleBattery(fake, dongleA, timeoutMs = 100)
        assertEquals(ProbeStatus.FAILED, badCkState.status)
        assertEquals(false, badCkState.checksumValid)

        // 5. Invalid response length
        nextRsp = byteArrayOf(0x20, 0x01, 0x00, 0x32)
        val badLenState = runner.probeDongleBattery(fake, dongleA, timeoutMs = 100)
        assertEquals(ProbeStatus.FAILED, badLenState.status)
        assertEquals(4, badLenState.responseLength)

        // 6. Device disconnect during I/O
        failSend = IllegalStateException("HIDRAW device disconnected: /dev/hidraw6")
        val discState = runner.probeDongleBattery(fake, dongleA, timeoutMs = 100)
        assertEquals(ProbeStatus.FAILED, discState.status)
        assertNotNull(discState.errorMessage)
        assertFalse(runner.isRunning(dongleA.deviceId))
    }

    @Test
    fun `concurrent probe on same deviceId is rejected while in flight`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var openCalls = 0
        var receiveFeatureCalls = 0
        val fake = object : RootHidTransport {
            override val connectionEvents: Flow<Pair<HidrawDeviceInfo, Boolean>> = emptyFlow()
            override suspend fun enumerateDevices(): Result<List<HidrawDeviceInfo>> = Result.success(emptyList())
            override suspend fun getDeviceInfo(deviceId: String): Result<HidrawDeviceInfo> = Result.failure(UnsupportedOperationException())
            override suspend fun getReportDescriptor(deviceId: String): Result<HidParsedDescriptor> = Result.failure(UnsupportedOperationException())
            override suspend fun open(deviceId: String): Result<Unit> { openCalls++; return Result.success(Unit) }
            override suspend fun close(deviceId: String): Result<Unit> = Result.success(Unit)
            override suspend fun sendReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> = Result.success(0)
            override suspend fun sendFeatureReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> = Result.success(0)
            override suspend fun receiveFeatureReport(deviceId: String, reportId: Int): Result<ByteArray> {
                receiveFeatureCalls++
                gate.await()
                return Result.success(ByteArray(65))
            }
            override fun observeInputReports(deviceId: String): Flow<HidInputReportEvent> = emptyFlow()
        }

        val runner = S75ProReadOnlyProbeRunner()
        val dev = usbConfigDevice(opened = true)
        withTimeout(1000) {
            val first = async(start = CoroutineStart.UNDISPATCHED) { runner.probeUsbFeatureZero(fake, dev) }
            assertTrue(runner.isRunning(dev.deviceId))

            val second = runner.probeUsbFeatureZero(fake, dev)
            assertEquals(ProbeStatus.RUNNING, second.status)
            assertEquals(0, openCalls)
            assertEquals(1, receiveFeatureCalls)

            gate.complete(Unit)
            assertEquals(ProbeStatus.SUCCESS, first.await().status)
            assertFalse(runner.isRunning(dev.deviceId))

            val third = runner.probeUsbFeatureZero(fake, dev)
            assertEquals(ProbeStatus.SUCCESS, third.status)
            assertEquals(0, openCalls)
            assertEquals(2, receiveFeatureCalls)
        }
    }

    @Test
    fun `probe closes HIDRAW session when probe itself opened it even on timeout or failure`() = runBlocking {
        var openCalls = 0
        var closeCalls = 0
        val inputFlow = MutableSharedFlow<HidInputReportEvent>()
        val fake = object : RootHidTransport {
            override val connectionEvents: Flow<Pair<HidrawDeviceInfo, Boolean>> = emptyFlow()
            override suspend fun enumerateDevices(): Result<List<HidrawDeviceInfo>> = Result.success(emptyList())
            override suspend fun getDeviceInfo(deviceId: String): Result<HidrawDeviceInfo> = Result.failure(UnsupportedOperationException())
            override suspend fun getReportDescriptor(deviceId: String): Result<HidParsedDescriptor> = Result.failure(UnsupportedOperationException())
            override suspend fun open(deviceId: String): Result<Unit> { openCalls++; return Result.success(Unit) }
            override suspend fun close(deviceId: String): Result<Unit> { closeCalls++; return Result.success(Unit) }
            override suspend fun sendReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> = Result.success(data.size)
            override suspend fun sendFeatureReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> = Result.success(0)
            override suspend fun receiveFeatureReport(deviceId: String, reportId: Int): Result<ByteArray> =
                Result.failure(IllegalStateException("EPIPE"))
            override fun observeInputReports(deviceId: String): Flow<HidInputReportEvent> = inputFlow
        }

        val runner = S75ProReadOnlyProbeRunner()
        val usbErr = runner.probeUsbFeatureZero(fake, usbConfigDevice(opened = false))
        assertEquals(ProbeStatus.FAILED, usbErr.status)
        assertEquals(1, openCalls)
        assertEquals(1, closeCalls)

        val dongleTimeout = runner.probeDongleBattery(fake, dongleConfigDevice(opened = false), timeoutMs = 20)
        assertEquals(ProbeStatus.TIMEOUT, dongleTimeout.status)
        assertEquals(2, openCalls)
        assertEquals(2, closeCalls)
    }
}
