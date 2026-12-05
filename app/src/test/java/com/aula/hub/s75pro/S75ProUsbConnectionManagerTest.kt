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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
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
        val transport = FakeUsbTransport(listOf(externallyOpened)).apply {
            seedExternalOpen("dev-ext")
        }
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
    fun `retry after unplug refuses stale deviceId and does not attempt open`() = runBlocking {
        val usbConfig = s75Interface("s75-unplugged", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val transport = FakeUsbTransport(listOf(usbConfig))
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        manager.onDevicesUpdated(listOf(usbConfig))
        assertEquals(S75ProUsbConnectionStatus.DISCOVERED, manager.state.value.status)

        // Device unplugged from authoritative registry before Retry
        val authoritativeDevices = emptyList<HidrawDeviceInfo>()
        val retryRes = manager.connectDevice("s75-unplugged", authoritativeDevices)

        assertEquals(S75ProUsbConnectionStatus.DISCONNECTED, retryRes.status)
        assertNull(retryRes.selectedDevice)
        assertNull(retryRes.ownedDeviceId)
        assertTrue(transport.openedIds.isEmpty())
        assertTrue(retryRes.errorMessage?.contains("reconnect", ignoreCase = true) == true)
    }

    @Test
    fun `connect and disconnect race isolates stale attempt A from newer attempt B`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val featureEnteredA = CompletableDeferred<Unit>()
        val featureGateA = CompletableDeferred<Unit>()
        var callCount = 0

        val transport = FakeUsbTransport(listOf(usbConfig)).apply {
            onFeatureEntered = {
                callCount++
                if (callCount == 1) {
                    featureEnteredA.complete(Unit)
                    // Real Linux HIDIOCGFEATURE ioctl is synchronous/non-cancellable until it returns.
                    withContext(NonCancellable) {
                        featureGateA.await()
                    }
                }
            }
        }
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        // Start attempt A and suspend inside Feature(0)
        val attemptA = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        featureEnteredA.await()

        // Disconnect invalidates A immediately without waiting for native I/O
        manager.disconnect(listOf(usbConfig))
        assertEquals(S75ProUsbConnectionStatus.DISCOVERED, manager.state.value.status)
        assertTrue(transport.closedIds.isEmpty()) // A has not exited Feature(0) yet

        // Start attempt B while A is still suspended in Feature(0); B must wait for A's cleanup.
        val jobB = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }

        // Resume A so A exits Feature(0), closes its own handle, and releases the cleanup gate.
        featureGateA.complete(Unit)
        assertTrue(
            runCatching { attemptA.await() }
                .exceptionOrNull() is CancellationException
        )
        val resB = jobB.await()

        // Verify exact operation order: A opens -> A gets feature -> A closes -> B opens -> B gets feature!
        assertEquals(
            listOf(
                "OPEN:dev-cfg",
                "GET_FEATURE:dev-cfg",
                "CLOSE:dev-cfg",
                "OPEN:dev-cfg",
                "GET_FEATURE:dev-cfg"
            ),
            transport.operationLog
        )

        // B must be CONNECTED with its own owned handle still open on the shared daemon.
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, resB.status)
        assertEquals("dev-cfg", resB.ownedDeviceId)
        assertTrue(transport.isHandleOpen("dev-cfg"))

        // Disconnecting B closes B's handle once (total 2 closes for 2 opens)
        manager.disconnect(listOf(usbConfig))
        assertEquals(2, transport.closedIds.size)
        assertTrue(!transport.isHandleOpen("dev-cfg"))

        // Repeated disconnect does not close again
        manager.disconnect(listOf(usbConfig))
        assertEquals(2, transport.closedIds.size)
    }

    @Test
    fun `cleanup failure on attempt A still releases gate so attempt B does not hang`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val featureEnteredA = CompletableDeferred<Unit>()
        val featureGateA = CompletableDeferred<Unit>()
        var featureCalls = 0
        val transport = FakeUsbTransport(listOf(usbConfig)).apply {
            onFeatureEntered = {
                featureCalls++
                if (featureCalls == 1) {
                    featureEnteredA.complete(Unit)
                    featureGateA.await()
                }
            }
            closeErrorOnce = IllegalStateException("close(/dev/hidraw12) failed: EIO (-5)")
        }
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        val attemptA = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        featureEnteredA.await()
        manager.disconnect(listOf(usbConfig))

        val attemptB = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        featureGateA.complete(Unit)
        assertTrue(runCatching { attemptA.await() }.exceptionOrNull() is CancellationException)
        val resB = attemptB.await()

        // Even though A's close() threw, gate was released and B completed without hanging.
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, resB.status)
    }

    @Test
    fun `cancelling attempt B while waiting for A cleanup releases B gate and allows attempt C`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val featureEnteredA = CompletableDeferred<Unit>()
        val featureGateA = CompletableDeferred<Unit>()
        val bWaitingOnGate = CompletableDeferred<Unit>()
        var featureCalls = 0
        val transport = FakeUsbTransport(listOf(usbConfig)).apply {
            onFeatureEntered = {
                featureCalls++
                if (featureCalls == 1) {
                    featureEnteredA.complete(Unit)
                    featureGateA.await()
                }
            }
        }
        val manager = S75ProUsbConnectionManager(transport) { _, msg ->
            if (msg.contains("waiting for prior attempt cleanup")) {
                bWaitingOnGate.complete(Unit)
            }
        }

        val attemptA = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        featureEnteredA.await()
        manager.disconnect(listOf(usbConfig))

        val attemptB = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        bWaitingOnGate.await()

        // Cancel B while B is waiting on A's cleanup gate, then release A before awaiting B
        attemptB.cancel()
        featureGateA.complete(Unit)

        assertTrue(runCatching { attemptA.await() }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { attemptB.await() }.exceptionOrNull() is CancellationException)

        // A subsequent attempt C must not be blocked by B's gate and must connect cleanly
        val resC = manager.connect(listOf(usbConfig))
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, resC.status)
        assertTrue(transport.isHandleOpen("dev-cfg"))
    }

    @Test
    fun `C must wait for A CLOSE to finish even when B is cancelled while waiting on A`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val featureEnteredA = CompletableDeferred<Unit>()
        val featureGateA = CompletableDeferred<Unit>()
        val closeEnteredA = CompletableDeferred<Unit>()
        val closeGateA = CompletableDeferred<Unit>()
        val bWaitingOnGate = CompletableDeferred<Unit>()
        val cWaitingOnGate = CompletableDeferred<Unit>()
        var featureCalls = 0
        var closeCalls = 0
        var gateWaitSignals = 0

        val transport = FakeUsbTransport(listOf(usbConfig)).apply {
            onFeatureEntered = {
                featureCalls++
                if (featureCalls == 1) {
                    featureEnteredA.complete(Unit)
                    featureGateA.await()
                }
            }
            onCloseEntered = {
                closeCalls++
                if (closeCalls == 1) {
                    closeEnteredA.complete(Unit)
                    closeGateA.await()
                }
            }
        }
        val manager = S75ProUsbConnectionManager(transport) { _, msg ->
            if (msg.contains("waiting for prior attempt cleanup")) {
                gateWaitSignals++
                when (gateWaitSignals) {
                    1 -> bWaitingOnGate.complete(Unit)
                    2 -> cWaitingOnGate.complete(Unit)
                }
            }
        }

        // A starts and suspends in Feature(0)
        val attemptA = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        featureEnteredA.await()

        // Disconnect invalidates A; B starts and deterministically reaches priorCleanup.await()
        manager.disconnect(listOf(usbConfig))
        val attemptB = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        bWaitingOnGate.await()

        // Release Feature(0) so A enters CLOSE and pauses on closeGateA
        featureGateA.complete(Unit)
        closeEnteredA.await()

        // Cancel B strictly while B is awaiting cleanupA and A is held in CLOSE
        attemptB.cancel()

        // C starts while A is STILL inside CLOSE and deterministically reaches priorCleanup.await()
        val attemptC = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        cWaitingOnGate.await()

        // C must NOT have called OPEN while closeGateA is still held (only A's 1 OPEN exists)
        assertEquals(1, transport.openedIds.size)

        // Now let A finish CLOSE
        closeGateA.complete(Unit)
        assertTrue(runCatching { attemptA.await() }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { attemptB.await() }.exceptionOrNull() is CancellationException)
        val resC = attemptC.await()

        // C must have opened only AFTER A's CLOSE completed, and C's handle remains open
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, resC.status)
        assertTrue(transport.isHandleOpen("dev-cfg"))
        assertEquals(
            listOf(
                "OPEN:dev-cfg",
                "GET_FEATURE:dev-cfg",
                "CLOSE:dev-cfg",
                "OPEN:dev-cfg",
                "GET_FEATURE:dev-cfg"
            ),
            transport.operationLog
        )
    }

    @Test
    fun `cancelling both B and C while A is in CLOSE still blocks D until A finishes CLOSE`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val featureEnteredA = CompletableDeferred<Unit>()
        val featureGateA = CompletableDeferred<Unit>()
        val closeEnteredA = CompletableDeferred<Unit>()
        val closeGateA = CompletableDeferred<Unit>()
        val bWaitingOnGate = CompletableDeferred<Unit>()
        val cWaitingOnGate = CompletableDeferred<Unit>()
        val dWaitingOnGate = CompletableDeferred<Unit>()
        var featureCalls = 0
        var closeCalls = 0
        var gateWaitSignals = 0

        val transport = FakeUsbTransport(listOf(usbConfig)).apply {
            onFeatureEntered = {
                featureCalls++
                if (featureCalls == 1) {
                    featureEnteredA.complete(Unit)
                    featureGateA.await()
                }
            }
            onCloseEntered = {
                closeCalls++
                if (closeCalls == 1) {
                    closeEnteredA.complete(Unit)
                    closeGateA.await()
                }
            }
        }
        val manager = S75ProUsbConnectionManager(transport) { _, msg ->
            if (msg.contains("waiting for prior attempt cleanup")) {
                gateWaitSignals++
                when (gateWaitSignals) {
                    1 -> bWaitingOnGate.complete(Unit)
                    2 -> cWaitingOnGate.complete(Unit)
                    3 -> dWaitingOnGate.complete(Unit)
                }
            }
        }

        val attemptA = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        featureEnteredA.await()
        manager.disconnect(listOf(usbConfig))

        val attemptB = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        bWaitingOnGate.await()

        featureGateA.complete(Unit)
        closeEnteredA.await()

        attemptB.cancel()
        val attemptC = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        cWaitingOnGate.await()
        attemptC.cancel()

        val attemptD = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        dWaitingOnGate.await()
        assertEquals(1, transport.openedIds.size)

        closeGateA.complete(Unit)
        assertTrue(runCatching { attemptA.await() }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { attemptB.await() }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { attemptC.await() }.exceptionOrNull() is CancellationException)
        val resD = attemptD.await()

        assertEquals(S75ProUsbConnectionStatus.CONNECTED, resD.status)
        assertTrue(transport.isHandleOpen("dev-cfg"))
        assertEquals(2, transport.openedIds.size)
        assertEquals(1, transport.closedIds.size)
    }

    @Test
    fun `stale finally of cancelled B does not reset in-flight state or gate of newer attempt C`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val featureEnteredA = CompletableDeferred<Unit>()
        val featureGateA = CompletableDeferred<Unit>()
        val closeEnteredA = CompletableDeferred<Unit>()
        val closeGateA = CompletableDeferred<Unit>()
        val openEnteredC = CompletableDeferred<Unit>()
        val openGateC = CompletableDeferred<Unit>()
        val bWaitingOnGate = CompletableDeferred<Unit>()
        val cWaitingOnGate = CompletableDeferred<Unit>()
        var featureCalls = 0
        var closeCalls = 0
        var openCalls = 0
        var gateWaitSignals = 0

        val transport = FakeUsbTransport(listOf(usbConfig)).apply {
            onFeatureEntered = {
                featureCalls++
                if (featureCalls == 1) {
                    featureEnteredA.complete(Unit)
                    featureGateA.await()
                }
            }
            onCloseEntered = {
                closeCalls++
                if (closeCalls == 1) {
                    closeEnteredA.complete(Unit)
                    closeGateA.await()
                }
            }
            onOpenEntered = {
                openCalls++
                if (openCalls == 2) {
                    openEnteredC.complete(Unit)
                    openGateC.await()
                }
            }
        }
        val manager = S75ProUsbConnectionManager(transport) { _, msg ->
            if (msg.contains("waiting for prior attempt cleanup")) {
                gateWaitSignals++
                when (gateWaitSignals) {
                    1 -> bWaitingOnGate.complete(Unit)
                    2 -> cWaitingOnGate.complete(Unit)
                }
            }
        }

        val attemptA = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        featureEnteredA.await()
        manager.disconnect(listOf(usbConfig))

        val attemptB = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        bWaitingOnGate.await()

        featureGateA.complete(Unit)
        closeEnteredA.await()

        // Cancel B while A is held in CLOSE; C must still register on the gate (not be rejected
        // as a duplicate in-flight attempt) and wait for the whole predecessor chain.
        attemptB.cancel()
        val attemptC = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        cWaitingOnGate.await()
        assertEquals(1, transport.openedIds.size)

        // Let A finish CLOSE; B's stale finally completes, then C proceeds and is held inside OPEN.
        closeGateA.complete(Unit)
        assertTrue(runCatching { attemptA.await() }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { attemptB.await() }.exceptionOrNull() is CancellationException)
        openEnteredC.await()

        // B's finally has fully completed. It must not have cleared C's in-flight state:
        // a duplicate connect while C is mid-OPEN is still rejected and performs no OPEN.
        val duplicate = manager.connect(listOf(usbConfig))
        assertEquals(S75ProUsbConnectionStatus.OPENING, duplicate.status)
        assertEquals(2, transport.openedIds.size)

        openGateC.complete(Unit)
        val resC = attemptC.await()
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, resC.status)
        assertEquals("dev-cfg", resC.ownedDeviceId)
        assertTrue(transport.isHandleOpen("dev-cfg"))
        // Only A's handle was closed; C's handle stays open and owned.
        assertEquals(1, transport.closedIds.size)
        assertEquals("dev-cfg", manager.state.value.ownedDeviceId)
    }

    @Test
    fun `disconnect while OPENING closes self-opened handle once without marking CONNECTED`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val openEntered = CompletableDeferred<Unit>()
        val openGate = CompletableDeferred<Unit>()
        val transport = FakeUsbTransport(listOf(usbConfig)).apply {
            onOpenEntered = {
                openEntered.complete(Unit)
                openGate.await()
            }
        }
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        val attempt = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        openEntered.await()

        manager.disconnect(listOf(usbConfig))
        openGate.complete(Unit)
        assertTrue(runCatching { attempt.await() }.exceptionOrNull() is CancellationException)

        assertEquals(S75ProUsbConnectionStatus.DISCOVERED, manager.state.value.status)
        assertNull(manager.state.value.ownedDeviceId)
        assertEquals(1, transport.openedIds.size)
        assertEquals(1, transport.closedIds.size)
        assertTrue(transport.featureRequestedIds.isEmpty())
        assertTrue(!transport.isHandleOpen("dev-cfg"))
    }

    @Test
    fun `direct cancellation while open is pending closes opened handle once without publishing CONNECTED`() = runBlocking {
        val usbConfig = s75Interface("dev-cfg", "hidraw12", 3, 0xFF13, 0x0001, featureBytes = 64)
        val openEntered = CompletableDeferred<Unit>()
        val openGate = CompletableDeferred<Unit>()
        val transport = FakeUsbTransport(listOf(usbConfig)).apply {
            onOpenEntered = {
                openEntered.complete(Unit)
                openGate.await()
            }
        }
        val manager = S75ProUsbConnectionManager(transport) { _, _ -> }

        val attempt = async(Dispatchers.Default) { manager.connect(listOf(usbConfig)) }
        openEntered.await()

        // Cancel coroutine directly (without calling disconnect) while open() is still pending
        attempt.cancel()
        openGate.complete(Unit)
        assertTrue(runCatching { attempt.await() }.exceptionOrNull() is CancellationException)

        // Open succeeded after cancellation, so ownership must have been recorded and closed once.
        assertEquals(1, transport.openedIds.size)
        assertEquals(1, transport.closedIds.size)
        assertTrue(transport.featureRequestedIds.isEmpty())
        assertTrue(!transport.isHandleOpen("dev-cfg"))
        assertNull(manager.state.value.ownedDeviceId)
        assertTrue(manager.state.value.status != S75ProUsbConnectionStatus.CONNECTED)

        // Subsequent connect must succeed cleanly.
        val nextRes = manager.connect(listOf(usbConfig))
        assertEquals(S75ProUsbConnectionStatus.CONNECTED, nextRes.status)
        assertTrue(transport.isHandleOpen("dev-cfg"))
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
        val operationLog = mutableListOf<String>()
        private val openNodeHandles = mutableSetOf<String>()
        var openError: Throwable? = null
        var featureError: Throwable? = null
        var closeErrorOnce: Throwable? = null
        var dropDeviceAfterOpen = false
        var onOpenEntered: (suspend () -> Unit)? = null
        var onFeatureEntered: (suspend () -> Unit)? = null
        var onCloseEntered: (suspend () -> Unit)? = null
        var featureResponse: ByteArray = ByteArray(64) // Default realistic idle buffer (all 0x00)

        fun seedExternalOpen(deviceId: String) {
            openNodeHandles.add(deviceId)
        }

        fun isHandleOpen(deviceId: String): Boolean = deviceId in openNodeHandles

        override val connectionEvents: Flow<Pair<HidrawDeviceInfo, Boolean>> = MutableSharedFlow()

        override suspend fun enumerateDevices(): Result<List<HidrawDeviceInfo>> =
            Result.success(devices.map { it.copy(isOpened = it.deviceId in openNodeHandles) })

        override suspend fun getDeviceInfo(deviceId: String): Result<HidrawDeviceInfo> {
            val found = devices.firstOrNull { it.deviceId == deviceId }
                ?: return Result.failure(NoSuchElementException("Not found: $deviceId"))
            return Result.success(found.copy(isOpened = found.deviceId in openNodeHandles))
        }

        override suspend fun getReportDescriptor(deviceId: String): Result<HidParsedDescriptor> =
            getDeviceInfo(deviceId).mapCatching { it.parsedDescriptor!! }

        override suspend fun open(deviceId: String): Result<Unit> {
            openedIds += deviceId
            operationLog += "OPEN:$deviceId"
            onOpenEntered?.invoke()
            openError?.let { return Result.failure(it) }
            // Mirrors RootDaemonMain.openNode: shared handle by nodePath/deviceId
            openNodeHandles.add(deviceId)
            if (dropDeviceAfterOpen) {
                devices = devices.filterNot { it.deviceId == deviceId }
            }
            return Result.success(Unit)
        }

        override suspend fun close(deviceId: String): Result<Unit> {
            closedIds += deviceId
            operationLog += "CLOSE:$deviceId"
            onCloseEntered?.invoke()
            openNodeHandles.remove(deviceId)
            closeErrorOnce?.let { err ->
                closeErrorOnce = null
                return Result.failure(err)
            }
            return Result.success(Unit)
        }

        override suspend fun sendReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> =
            Result.success(data.size)

        override suspend fun sendFeatureReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> =
            Result.success(data.size)

        override suspend fun receiveFeatureReport(deviceId: String, reportId: Int): Result<ByteArray> {
            featureRequestedIds += deviceId
            operationLog += "GET_FEATURE:$deviceId"
            onFeatureEntered?.invoke()
            if (deviceId !in openNodeHandles) {
                return Result.failure(IllegalStateException("HIDRAW device not opened: $deviceId"))
            }
            featureError?.let { return Result.failure(it) }
            return Result.success(featureResponse)
        }

        override fun observeInputReports(deviceId: String): Flow<HidInputReportEvent> = emptyFlow()
    }
}
