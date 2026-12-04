package com.aula.hub.bridge

import com.aula.hub.hidraw.HidInputReportEvent
import com.aula.hub.hidraw.HidParsedDescriptor
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootHidTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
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
}
