package com.aula.hub.s75pro

import android.util.Log
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootHidTransport
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

enum class ProbeStatus {
    IDLE,
    RUNNING,
    SUCCESS,
    FAILED,
    TIMEOUT
}

data class S75ProProbeUiState(
    val status: ProbeStatus = ProbeStatus.IDLE,
    val modeLabel: String = "",
    val deviceId: String? = null,
    val deviceIdentity: String = "",
    val interfaceNumber: Int? = null,
    val reportId: Int = 0,
    val requestHex: String? = null,
    val responseLength: Int? = null,
    val responseHex: String? = null,
    val checksumValid: Boolean? = null,
    val parsedStatus: String? = null,
    val batteryPercent: Int? = null,
    val errorMessage: String? = null
)

/**
 * Manual read-only probe runner for S75 Pro USB Wired (GET_FEATURE_REPORT 0)
 * and 2.4G Receiver (BATTERY 0x20). Enforces single in-flight probe per deviceId.
 */
class S75ProReadOnlyProbeRunner {

    private val activeDevices = ConcurrentHashMap.newKeySet<String>()

    fun isRunning(deviceId: String): Boolean = deviceId in activeDevices

    suspend fun probeUsbFeatureZero(
        transport: RootHidTransport,
        device: HidrawDeviceInfo
    ): S75ProProbeUiState {
        val identity = "${device.vidHex}:${device.pidHex} (${device.nodePath})"
        if (!S75ProDeviceSelector.isUsbConfigCandidate(device)) {
            return S75ProProbeUiState(
                status = ProbeStatus.FAILED,
                modeLabel = "USB GET_FEATURE_REPORT(0)",
                deviceId = device.deviceId,
                deviceIdentity = identity,
                interfaceNumber = device.interfaceNumber,
                reportId = 0,
                errorMessage = "Device does not match S75 Pro USB Config (0xFF13:0x0001, 64B Feature)."
            )
        }
        if (!activeDevices.add(device.deviceId)) {
            return S75ProProbeUiState(
                status = ProbeStatus.RUNNING,
                modeLabel = "USB GET_FEATURE_REPORT(0)",
                deviceId = device.deviceId,
                deviceIdentity = identity,
                interfaceNumber = device.interfaceNumber,
                reportId = 0,
                errorMessage = "Probe already running for this device."
            )
        }

        var openedByProbe = false
        val adapter = S75ProUsbFeatureTransport(transport, device)
        return try {
            if (!device.isOpened) {
                adapter.open().getOrThrow()
                openedByProbe = true
            }
            val result = adapter.probeReadOnly().getOrThrow()
            val raw = result.responseBytes ?: ByteArray(0)
            val rawHex = Aula04Protocol.toHex(raw)

            val parsedSummary = runCatching {
                val ack = Aula04Protocol.decodeUsbFeatureResponse(raw)
                "header=0x%02X op=0x%02X b2=0x%02X status=0x%02X (ok=%s, busy=%s)"
                    .format(ack.header, ack.op, ack.b2, ack.status, ack.isSuccessAck, ack.isRetryableBusy)
            }.getOrElse { parseErr ->
                "Unparsed (${parseErr.message})"
            }

            logInfo(
                "USB GET_FEATURE(0) ok: dev=$identity if=#${device.interfaceNumber} " +
                    "len=${raw.size} parsed=[$parsedSummary] hex=[$rawHex]"
            )

            S75ProProbeUiState(
                status = ProbeStatus.SUCCESS,
                modeLabel = "USB GET_FEATURE_REPORT(0)",
                deviceId = device.deviceId,
                deviceIdentity = identity,
                interfaceNumber = device.interfaceNumber,
                reportId = 0,
                responseLength = raw.size,
                responseHex = rawHex,
                parsedStatus = parsedSummary
            )
        } catch (t: Throwable) {
            logError("USB GET_FEATURE(0) failed: dev=$identity err=${t.message}")
            S75ProProbeUiState(
                status = ProbeStatus.FAILED,
                modeLabel = "USB GET_FEATURE_REPORT(0)",
                deviceId = device.deviceId,
                deviceIdentity = identity,
                interfaceNumber = device.interfaceNumber,
                reportId = 0,
                errorMessage = t.message ?: t.javaClass.simpleName
            )
        } finally {
            if (openedByProbe) {
                withContext(NonCancellable) {
                    runCatching { adapter.close() }
                }
            }
            activeDevices.remove(device.deviceId)
        }
    }

    suspend fun probeDongleBattery(
        transport: RootHidTransport,
        device: HidrawDeviceInfo,
        timeoutMs: Long = Aula04Protocol.DONGLE_RESPONSE_TIMEOUT_MS
    ): S75ProProbeUiState {
        val identity = "${device.vidHex}:${device.pidHex} (${device.nodePath})"
        val reqBytes = Aula04Protocol.encodeDongleBatteryRequest(seq = 0)
        val reqHex = Aula04Protocol.toHex(reqBytes)

        if (!S75ProDeviceSelector.isDongleConfigCandidate(device)) {
            return S75ProProbeUiState(
                status = ProbeStatus.FAILED,
                modeLabel = "2.4G BATTERY (0x20)",
                deviceId = device.deviceId,
                deviceIdentity = identity,
                interfaceNumber = device.interfaceNumber,
                reportId = 0,
                requestHex = reqHex,
                errorMessage = "Device does not match S75 Pro 2.4G Config (0xFF60:0x0061, 32B I/O)."
            )
        }
        if (!activeDevices.add(device.deviceId)) {
            return S75ProProbeUiState(
                status = ProbeStatus.RUNNING,
                modeLabel = "2.4G BATTERY (0x20)",
                deviceId = device.deviceId,
                deviceIdentity = identity,
                interfaceNumber = device.interfaceNumber,
                reportId = 0,
                requestHex = reqHex,
                errorMessage = "Probe already running for this device."
            )
        }

        var openedByProbe = false
        val adapter = S75ProDongle24gTransport(transport, device)
        return try {
            if (!device.isOpened) {
                adapter.open().getOrThrow()
                openedByProbe = true
            }
            val rawRsp = adapter.exchangeFrame(reqBytes, timeoutMs = timeoutMs).getOrThrow()
            if (rawRsp == null) {
                logInfo("2.4G BATTERY timeout (${timeoutMs}ms): dev=$identity req=[$reqHex]")
                return S75ProProbeUiState(
                    status = ProbeStatus.TIMEOUT,
                    modeLabel = "2.4G BATTERY (0x20)",
                    deviceId = device.deviceId,
                    deviceIdentity = identity,
                    interfaceNumber = device.interfaceNumber,
                    reportId = 0,
                    requestHex = reqHex,
                    errorMessage = "Timed out after ${timeoutMs}ms waiting for 2.4G BATTERY response."
                )
            }

            val rspHex = Aula04Protocol.toHex(rawRsp)
            val decoded = try {
                Aula04Protocol.decodeDongleFrame(rawRsp, requireValidChecksum = false)
            } catch (e: IllegalArgumentException) {
                logError("2.4G BATTERY invalid length: dev=$identity len=${rawRsp.size} rsp=[$rspHex]")
                return S75ProProbeUiState(
                    status = ProbeStatus.FAILED,
                    modeLabel = "2.4G BATTERY (0x20)",
                    deviceId = device.deviceId,
                    deviceIdentity = identity,
                    interfaceNumber = device.interfaceNumber,
                    reportId = 0,
                    requestHex = reqHex,
                    responseLength = rawRsp.size,
                    responseHex = rspHex,
                    errorMessage = e.message ?: "Invalid 2.4G response frame length."
                )
            }

            if (!decoded.checksumValid) {
                logError("2.4G BATTERY invalid checksum: dev=$identity rsp=[$rspHex]")
                return S75ProProbeUiState(
                    status = ProbeStatus.FAILED,
                    modeLabel = "2.4G BATTERY (0x20)",
                    deviceId = device.deviceId,
                    deviceIdentity = identity,
                    interfaceNumber = device.interfaceNumber,
                    reportId = 0,
                    requestHex = reqHex,
                    responseLength = rawRsp.size,
                    responseHex = rspHex,
                    checksumValid = false,
                    errorMessage = "Invalid 2.4G checksum (0x%02X).".format(decoded.checksum)
                )
            }

            val battery = Aula04Protocol.decodeBatteryPercent(decoded)
            val statusText = if (battery != null) {
                "cmd=0x%02X len=0x%02X seq=0x%02X battery=%d%%".format(decoded.cmd, decoded.len, decoded.seq, battery)
            } else {
                "cmd=0x%02X len=0x%02X seq=0x%02X battery=unavailable (0x00 / asleep)"
                    .format(decoded.cmd, decoded.len, decoded.seq)
            }
            logInfo("2.4G BATTERY ok: dev=$identity $statusText req=[$reqHex] rsp=[$rspHex]")

            S75ProProbeUiState(
                status = ProbeStatus.SUCCESS,
                modeLabel = "2.4G BATTERY (0x20)",
                deviceId = device.deviceId,
                deviceIdentity = identity,
                interfaceNumber = device.interfaceNumber,
                reportId = 0,
                requestHex = reqHex,
                responseLength = rawRsp.size,
                responseHex = rspHex,
                checksumValid = true,
                parsedStatus = statusText,
                batteryPercent = battery
            )
        } catch (t: Throwable) {
            logError("2.4G BATTERY failed: dev=$identity err=${t.message}")
            S75ProProbeUiState(
                status = ProbeStatus.FAILED,
                modeLabel = "2.4G BATTERY (0x20)",
                deviceId = device.deviceId,
                deviceIdentity = identity,
                interfaceNumber = device.interfaceNumber,
                reportId = 0,
                requestHex = reqHex,
                errorMessage = t.message ?: t.javaClass.simpleName
            )
        } finally {
            if (openedByProbe) {
                withContext(NonCancellable) {
                    runCatching { adapter.close() }
                }
            }
            activeDevices.remove(device.deviceId)
        }
    }

    private fun logInfo(msg: String) {
        runCatching { Log.i(TAG, msg) }
    }

    private fun logError(msg: String) {
        runCatching { Log.e(TAG, msg) }
    }

    companion object {
        const val TAG = "S75ProProbe"
    }
}
