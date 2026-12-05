package com.aula.hub.s75pro

import android.util.Log
import com.aula.hub.hidraw.HidReportType
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootHidTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class S75ProUsbConnectionStatus {
    DISCONNECTED,
    DISCOVERED,
    AMBIGUOUS,
    OPENING,
    READING_FEATURE,
    CONNECTED,
    ERROR
}

enum class FeatureResponseKind {
    NONE,
    READ_OK_NO_CMD,
    SUCCESS_ACK,
    MALFORMED_RESPONSE,
    NATIVE_IOCTL_ERROR
}

data class S75ProUsbConnectionUiState(
    val status: S75ProUsbConnectionStatus = S75ProUsbConnectionStatus.DISCONNECTED,
    val selectedDevice: HidrawDeviceInfo? = null,
    val ambiguousCandidates: List<HidrawDeviceInfo> = emptyList(),
    val ownedDeviceId: String? = null,
    val requestedFeatureLength: Int? = null,
    val actualResponseLength: Int? = null,
    val responseHex: String? = null,
    val responseKind: FeatureResponseKind = FeatureResponseKind.NONE,
    val decodedStatusSummary: String? = null,
    val errorMessage: String? = null
)

/**
 * Manages the native Root HIDRAW USB connection lifecycle for AULA S75 Pro.
 *
 * Completely independent of the Official Hub WebView / WebHID catalog.
 * Selects the configuration interface strictly via [S75ProDeviceSelector.isUsbConfigCandidate]
 * (0x0C45:0x800A, 0xFF13:0x0001, 64-byte Feature Report ID 0) and performs only
 * read-only open + GET_FEATURE(0) validation.
 */
class S75ProUsbConnectionManager(
    private val transport: RootHidTransport,
    private val logSink: (level: String, message: String) -> Unit = { level, msg ->
        when (level) {
            "E" -> runCatching { Log.e(TAG, msg) }
            "W" -> runCatching { Log.w(TAG, msg) }
            else -> runCatching { Log.i(TAG, msg) }
        }
    }
) {
    private val connectionMutex = Mutex()
    private val _state = MutableStateFlow(S75ProUsbConnectionUiState())
    val state: StateFlow<S75ProUsbConnectionUiState> = _state.asStateFlow()

    /**
     * Synchronizes connection state with the latest discovered HIDRAW device list.
     * Cleans up stale ownership if an owned device is unplugged or replaced.
     */
    suspend fun onDevicesUpdated(devices: List<HidrawDeviceInfo>) {
        val candidates = devices.filter(S75ProDeviceSelector::isUsbConfigCandidate)
        val current = _state.value
        val ownedId = current.ownedDeviceId

        if (ownedId != null) {
            val stillPresent = devices.firstOrNull { it.deviceId == ownedId }
            if (stillPresent == null) {
                log("W", "Owned S75 Pro USB device disconnected: deviceId=$ownedId; cleaning up stale handle.")
                withContext(NonCancellable) {
                    runCatching { transport.close(ownedId) }
                }
                transitionToDiscoveryState(candidates, priorError = "S75 Pro USB device disconnected.")
                return
            }
            if (current.status == S75ProUsbConnectionStatus.CONNECTED) {
                _state.value = current.copy(selectedDevice = stillPresent)
                return
            }
        } else if (current.status == S75ProUsbConnectionStatus.CONNECTED) {
            val selectedId = current.selectedDevice?.deviceId
            val stillPresent = selectedId?.let { id -> devices.firstOrNull { it.deviceId == id } }
            if (stillPresent == null) {
                log("W", "Externally opened S75 Pro USB device disconnected: deviceId=$selectedId; no manager handle to close.")
                transitionToDiscoveryState(candidates, priorError = "S75 Pro USB device disconnected.")
                return
            }
            _state.value = current.copy(selectedDevice = stillPresent)
            return
        }

        if (current.status == S75ProUsbConnectionStatus.OPENING ||
            current.status == S75ProUsbConnectionStatus.READING_FEATURE
        ) {
            if (current.selectedDevice != null && devices.none { it.deviceId == current.selectedDevice.deviceId }) {
                log("W", "S75 Pro USB device vanished during handshake: deviceId=${current.selectedDevice.deviceId}")
            }
            return
        }

        transitionToDiscoveryState(candidates, priorError = if (current.status == S75ProUsbConnectionStatus.ERROR) current.errorMessage else null)
    }

    /**
     * Connects to the unambiguously discovered S75 Pro USB configuration interface,
     * opens HIDRAW, performs read-only GET_FEATURE(0), and validates the Aula04 response.
     */
    suspend fun connect(devices: List<HidrawDeviceInfo>): S75ProUsbConnectionUiState {
        if (!connectionMutex.tryLock()) {
            log("W", "Duplicate concurrent S75 Pro USB connect() rejected while handshake is in flight.")
            return _state.value
        }

        var openedByThisAttempt = false
        var targetDeviceId: String? = null

        try {
            val candidates = devices.filter(S75ProDeviceSelector::isUsbConfigCandidate)
            if (candidates.isEmpty()) {
                val err = "No S75 Pro USB configuration interface (0x0C45:0x800A, 0xFF13:0x0001, 64B Feature) found."
                log("W", err)
                val next = S75ProUsbConnectionUiState(
                    status = S75ProUsbConnectionStatus.DISCONNECTED,
                    errorMessage = err
                )
                _state.value = next
                return next
            }

            if (candidates.size > 1) {
                val summary = candidates.joinToString { "${it.nodePath} (IF #${it.interfaceNumber ?: "?"})" }
                val err = "Ambiguous S75 Pro USB configuration interfaces detected: $summary"
                log("W", err)
                val next = S75ProUsbConnectionUiState(
                    status = S75ProUsbConnectionStatus.AMBIGUOUS,
                    ambiguousCandidates = candidates,
                    errorMessage = err
                )
                _state.value = next
                return next
            }

            val target = candidates.single()
            targetDeviceId = target.deviceId
            val expectedPayloadBytes = target.parsedDescriptor
                ?.expectedReportBytes(HidReportType.FEATURE, 0)
                ?: Aula04Protocol.USB_REPORT_SIZE
            val requestedIoctlBytes = expectedPayloadBytes + 1 // Leading Report ID 0 byte for HIDIOCGFEATURE

            log(
                "I",
                "Transition -> OPENING: vid=${target.vidHex} pid=${target.pidHex} " +
                    "product='${target.usbProductName.ifBlank { target.hidName }}' " +
                    "node=${target.nodePath} if=#${target.interfaceNumber ?: "?"} deviceId=${target.deviceId}"
            )
            _state.value = S75ProUsbConnectionUiState(
                status = S75ProUsbConnectionStatus.OPENING,
                selectedDevice = target,
                requestedFeatureLength = requestedIoctlBytes
            )

            if (!target.isOpened) {
                val openRes = transport.open(target.deviceId)
                if (openRes.isFailure) {
                    val err = openRes.exceptionOrNull()?.message ?: "Failed to open ${target.nodePath}"
                    log("E", "HIDRAW open failed for deviceId=${target.deviceId}: $err")
                    val next = S75ProUsbConnectionUiState(
                        status = S75ProUsbConnectionStatus.ERROR,
                        selectedDevice = target,
                        requestedFeatureLength = requestedIoctlBytes,
                        errorMessage = "HIDRAW open failed: $err"
                    )
                    _state.value = next
                    return next
                }
                openedByThisAttempt = true
            }
            log("I", "HIDRAW open succeeded: deviceId=${target.deviceId} node=${target.nodePath}")

            // Verify device was not unplugged during open()
            val refreshed = transport.getDeviceInfo(target.deviceId).getOrNull()
            if (refreshed == null) {
                val err = "Device ${target.nodePath} disconnected during open."
                log("E", err)
                closeSafely(target.deviceId, openedByThisAttempt)
                val next = S75ProUsbConnectionUiState(
                    status = S75ProUsbConnectionStatus.ERROR,
                    selectedDevice = target,
                    errorMessage = err
                )
                _state.value = next
                return next
            }

            log(
                "I",
                "Transition -> READING_FEATURE: reportId=0 requestedIoctlBytes=$requestedIoctlBytes deviceId=${target.deviceId}"
            )
            _state.value = _state.value.copy(
                status = S75ProUsbConnectionStatus.READING_FEATURE,
                selectedDevice = refreshed
            )

            val adapter = S75ProUsbFeatureTransport(transport, refreshed)
            val featureRes = adapter.getFeatureReport(0)
            if (featureRes.isFailure) {
                val rawErr = featureRes.exceptionOrNull()?.message ?: "HIDIOCGFEATURE failed"
                log("E", "GET_FEATURE(0) ioctl failed for deviceId=${target.deviceId}: $rawErr")
                closeSafely(target.deviceId, openedByThisAttempt)
                val next = S75ProUsbConnectionUiState(
                    status = S75ProUsbConnectionStatus.ERROR,
                    selectedDevice = refreshed,
                    requestedFeatureLength = requestedIoctlBytes,
                    responseKind = FeatureResponseKind.NATIVE_IOCTL_ERROR,
                    errorMessage = "GET_FEATURE(0) failed: $rawErr"
                )
                _state.value = next
                return next
            }

            val raw = featureRes.getOrThrow()
            val rawHex = Aula04Protocol.toHex(raw)
            log("I", "GET_FEATURE(0) returned ${raw.size} bytes: hex=[$rawHex]")

            val ack = try {
                Aula04Protocol.decodeUsbFeatureResponse(raw)
            } catch (t: Throwable) {
                val err = "Malformed Feature Report (${raw.size}B): ${t.message}"
                log("E", err)
                closeSafely(target.deviceId, openedByThisAttempt)
                val next = S75ProUsbConnectionUiState(
                    status = S75ProUsbConnectionStatus.ERROR,
                    selectedDevice = refreshed,
                    requestedFeatureLength = requestedIoctlBytes,
                    actualResponseLength = raw.size,
                    responseHex = rawHex,
                    responseKind = FeatureResponseKind.MALFORMED_RESPONSE,
                    errorMessage = err
                )
                _state.value = next
                return next
            }

            val summary = "header=0x%02X op=0x%02X b2=0x%02X status=0x%02X"
                .format(ack.header, ack.op, ack.b2, ack.status)
            val responseKind = if (ack.isSuccessAck) {
                FeatureResponseKind.SUCCESS_ACK
            } else {
                FeatureResponseKind.READ_OK_NO_CMD
            }

            log(
                "I",
                "Transition -> CONNECTED (read-only handshake): deviceId=${target.deviceId} " +
                    "kind=$responseKind owned=$openedByThisAttempt $summary"
            )
            val next = S75ProUsbConnectionUiState(
                status = S75ProUsbConnectionStatus.CONNECTED,
                selectedDevice = refreshed.copy(isOpened = true),
                ownedDeviceId = if (openedByThisAttempt) target.deviceId else null,
                requestedFeatureLength = requestedIoctlBytes,
                actualResponseLength = raw.size,
                responseHex = rawHex,
                responseKind = responseKind,
                decodedStatusSummary = summary
            )
            _state.value = next
            return next
        } catch (ce: CancellationException) {
            closeSafely(targetDeviceId, openedByThisAttempt)
            throw ce
        } finally {
            connectionMutex.unlock()
        }
    }

    /**
     * Explicitly closes any owned HIDRAW file descriptor and resets state.
     */
    suspend fun disconnect(devices: List<HidrawDeviceInfo> = emptyList()) {
        connectionMutex.withLock {
            val ownedId = _state.value.ownedDeviceId
            if (ownedId != null) {
                log("I", "Disconnecting manager-owned S75 Pro USB session: deviceId=$ownedId")
                withContext(NonCancellable) {
                    runCatching { transport.close(ownedId) }
                }
            } else if (_state.value.selectedDevice != null) {
                log("I", "Disconnecting UI state only; external HIDRAW handle is not owned by this manager.")
            }
            val candidates = devices.filter(S75ProDeviceSelector::isUsbConfigCandidate)
            transitionToDiscoveryState(candidates, priorError = null)
        }
    }

    private fun transitionToDiscoveryState(
        candidates: List<HidrawDeviceInfo>,
        priorError: String?
    ) {
        _state.value = when (candidates.size) {
            0 -> S75ProUsbConnectionUiState(
                status = if (priorError != null) S75ProUsbConnectionStatus.ERROR else S75ProUsbConnectionStatus.DISCONNECTED,
                errorMessage = priorError
            )
            1 -> S75ProUsbConnectionUiState(
                status = if (priorError != null) S75ProUsbConnectionStatus.ERROR else S75ProUsbConnectionStatus.DISCOVERED,
                selectedDevice = candidates.single(),
                errorMessage = priorError
            )
            else -> S75ProUsbConnectionUiState(
                status = S75ProUsbConnectionStatus.AMBIGUOUS,
                ambiguousCandidates = candidates,
                errorMessage = priorError ?: "Multiple S75 Pro USB configuration interfaces detected."
            )
        }
    }

    private suspend fun closeSafely(deviceId: String?, shouldClose: Boolean) {
        if (shouldClose && deviceId != null) {
            withContext(NonCancellable) {
                runCatching { transport.close(deviceId) }
            }
        }
    }

    private fun log(level: String, message: String) {
        logSink(level, message)
    }

    companion object {
        const val TAG = "S75ProUsbConn"
    }
}
