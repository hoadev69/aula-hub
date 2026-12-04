package com.aula.hub.hidraw

import kotlinx.coroutines.flow.Flow

/**
 * Single authoritative HID communication backend for AULA Hub Android (Root HIDRAW).
 */
interface RootHidTransport {
    val connectionEvents: Flow<Pair<HidrawDeviceInfo, Boolean>>

    suspend fun enumerateDevices(): Result<List<HidrawDeviceInfo>>
    suspend fun getDeviceInfo(deviceId: String): Result<HidrawDeviceInfo>
    suspend fun getReportDescriptor(deviceId: String): Result<HidParsedDescriptor>
    suspend fun open(deviceId: String): Result<Unit>
    suspend fun close(deviceId: String): Result<Unit>
    suspend fun sendReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int>
    suspend fun sendFeatureReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int>
    suspend fun receiveFeatureReport(deviceId: String, reportId: Int): Result<ByteArray>
    fun observeInputReports(deviceId: String): Flow<HidInputReportEvent>
}
