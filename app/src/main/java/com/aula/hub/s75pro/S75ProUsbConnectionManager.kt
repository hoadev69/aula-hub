package com.aula.hub.s75pro

import android.util.Log
import com.aula.hub.hidraw.HidReportType
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootHidTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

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

private data class OwnedHandle(
    val deviceId: String,
    val generation: Long
)

/**
 * Manages the native Root HIDRAW USB connection lifecycle for AULA S75 Pro.
 *
 * Enforces a Single-Flight Cleanup Gate alongside monotonic generation IDs:
 * - disconnect() immediately invalidates the active generation and updates UI without blocking on I/O.
 * - A subsequent connect() awaits the previous invalidated attempt's cleanup completion signal
 *   before re-reading device state and calling open(), preventing stale CMD_CLOSE from closing
 *   a shared daemon handle in use by the new attempt.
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
    private val stateLock = Any()
    private val generationCounter = AtomicLong(0L)
    private var activeGeneration: Long = 0L
    private var activeInFlight: Boolean = false
    private var activeJob: Job? = null
    private var activeCleanup: CompletableDeferred<Unit>? = null
    private var ownedHandle: OwnedHandle? = null

    private val _state = MutableStateFlow(S75ProUsbConnectionUiState())
    val state: StateFlow<S75ProUsbConnectionUiState> = _state.asStateFlow()

    /**
     * Synchronizes connection state with the latest authoritative HIDRAW device list.
     * Cleans up stale ownership if an owned device is unplugged or replaced.
     */
    suspend fun onDevicesUpdated(devices: List<HidrawDeviceInfo>) {
        val candidates = devices.filter(S75ProDeviceSelector::isUsbConfigCandidate)
        var handleToClose: OwnedHandle? = null

        synchronized(stateLock) {
            val current = _state.value
            val owned = ownedHandle

            if (owned != null) {
                val stillPresent = devices.firstOrNull { it.deviceId == owned.deviceId }
                if (stillPresent == null) {
                    log("W", "Owned S75 Pro USB device disconnected: deviceId=${owned.deviceId}; cleaning up stale handle.")
                    ownedHandle = null
                    activeGeneration = generationCounter.incrementAndGet()
                    activeInFlight = false
                    activeJob = null
                    handleToClose = owned
                    transitionToDiscoveryLocked(candidates, priorError = "S75 Pro USB device disconnected. Please reconnect the keyboard.")
                } else if (current.status == S75ProUsbConnectionStatus.CONNECTED) {
                    _state.value = current.copy(selectedDevice = stillPresent)
                    return
                }
            } else if (current.status == S75ProUsbConnectionStatus.CONNECTED) {
                val selectedId = current.selectedDevice?.deviceId
                val stillPresent = selectedId?.let { id -> devices.firstOrNull { it.deviceId == id } }
                if (stillPresent == null) {
                    log("W", "Externally opened S75 Pro USB device disconnected: deviceId=$selectedId; no manager handle to close.")
                    activeGeneration = generationCounter.incrementAndGet()
                    transitionToDiscoveryLocked(candidates, priorError = "S75 Pro USB device disconnected. Please reconnect the keyboard.")
                } else {
                    _state.value = current.copy(selectedDevice = stillPresent)
                }
                return
            } else if (activeInFlight) {
                val inFlightId = current.selectedDevice?.deviceId
                if (inFlightId != null && devices.none { it.deviceId == inFlightId }) {
                    log("W", "S75 Pro USB device vanished during handshake: deviceId=$inFlightId")
                    activeGeneration = generationCounter.incrementAndGet()
                    activeInFlight = false
                    val job = activeJob
                    activeJob = null
                    job?.cancel()
                    transitionToDiscoveryLocked(candidates, priorError = "S75 Pro USB device disconnected during handshake.")
                }
                return
            } else {
                val keepError = if (current.status == S75ProUsbConnectionStatus.ERROR && candidates.isEmpty()) {
                    current.errorMessage
                } else {
                    null
                }
                transitionToDiscoveryLocked(candidates, priorError = keepError)
            }
        }

        if (handleToClose != null) {
            withContext(NonCancellable) {
                runCatching { transport.close(handleToClose!!.deviceId) }
            }
        }
    }

    /**
     * Connects to a specific [targetDeviceId] from the authoritative [devices] list.
     * Rejects stale snapshots: if [targetDeviceId] is not present in [devices] or no longer
     * matches [S75ProDeviceSelector.isUsbConfigCandidate], no open() is attempted.
     */
    suspend fun connectDevice(
        targetDeviceId: String,
        devices: List<HidrawDeviceInfo>
    ): S75ProUsbConnectionUiState {
        val currentMatch = devices.firstOrNull { it.deviceId == targetDeviceId }
        if (currentMatch == null) {
            val err = "S75 Pro USB device is no longer connected. Please reconnect the keyboard."
            log("W", "Refusing stale connect/retry for missing deviceId=$targetDeviceId")
            synchronized(stateLock) {
                val candidates = devices.filter(S75ProDeviceSelector::isUsbConfigCandidate)
                if (candidates.isEmpty()) {
                    val next = S75ProUsbConnectionUiState(
                        status = S75ProUsbConnectionStatus.DISCONNECTED,
                        errorMessage = err
                    )
                    _state.value = next
                    return next
                }
                transitionToDiscoveryLocked(candidates, priorError = err)
                return _state.value
            }
        }
        if (!S75ProDeviceSelector.isUsbConfigCandidate(currentMatch)) {
            val err = "Selected interface ${currentMatch.nodePath} does not match S75 Pro USB Config (0xFF13:0x0001, 64B Feature)."
            log("W", err)
            synchronized(stateLock) {
                val next = S75ProUsbConnectionUiState(
                    status = S75ProUsbConnectionStatus.ERROR,
                    selectedDevice = currentMatch,
                    errorMessage = err
                )
                _state.value = next
                return next
            }
        }
        return connectInternal(listOf(currentMatch), explicitTargetId = currentMatch.deviceId)
    }

    /**
     * Connects to the unambiguously discovered S75 Pro USB configuration interface,
     * opens HIDRAW, performs read-only GET_FEATURE(0), and validates the Aula04 response.
     */
    suspend fun connect(devices: List<HidrawDeviceInfo>): S75ProUsbConnectionUiState =
        connectInternal(devices, explicitTargetId = null)

    private suspend fun connectInternal(
        devices: List<HidrawDeviceInfo>,
        explicitTargetId: String?
    ): S75ProUsbConnectionUiState {
        val callerJob = coroutineContext[Job]
        val myGeneration: Long
        val priorCleanup: CompletableDeferred<Unit>?
        val myCleanup = CompletableDeferred<Unit>()
        val initialCandidateId: String

        synchronized(stateLock) {
            // A cancelled attempt (job no longer active) is only draining its cleanup gate and
            // must not block a new attempt; the new attempt will await its cleanup signal instead.
            if (activeInFlight && activeJob?.isActive != false) {
                log("W", "Duplicate concurrent S75 Pro USB connect() rejected while handshake is in flight.")
                return _state.value
            }
            val candidates = devices.filter(S75ProDeviceSelector::isUsbConfigCandidate)
            if (candidates.isEmpty()) {
                val err = "No S75 Pro USB configuration interface (0x0C45:0x800A, 0xFF13:0x0001, 64B Feature) found. Please reconnect the keyboard."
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

            initialCandidateId = explicitTargetId ?: candidates.single().deviceId
            priorCleanup = activeCleanup
            myGeneration = generationCounter.incrementAndGet()
            activeGeneration = myGeneration
            activeInFlight = true
            activeJob = callerJob
            activeCleanup = myCleanup
        }

        val openedByAttempt = AtomicBoolean(false)
        val closedByAttempt = AtomicBoolean(false)
        var targetDeviceId: String = initialCandidateId

        suspend fun closeAttemptHandleOnce() {
            if (openedByAttempt.get() && closedByAttempt.compareAndSet(false, true)) {
                withContext(NonCancellable) {
                    runCatching { transport.close(targetDeviceId) }
                }
            }
        }

        // An attempt is live only while it owns the latest generation AND its caller job is active,
        // so a directly-cancelled attempt can never publish CONNECTED or ownership.
        fun isCurrentGeneration(): Boolean = synchronized(stateLock) {
            activeGeneration == myGeneration
        } && callerJob?.isActive != false

        fun publishIfCurrent(next: S75ProUsbConnectionUiState, keepOwned: Boolean = false): S75ProUsbConnectionUiState? {
            return synchronized(stateLock) {
                if (activeGeneration != myGeneration || callerJob?.isActive == false) {
                    null
                } else {
                    activeInFlight = false
                    activeJob = null
                    ownedHandle = if (keepOwned && openedByAttempt.get()) {
                        // Ownership transfers to the manager (closed by disconnect/unplug),
                        // so this attempt must never close the handle again in its finally.
                        closedByAttempt.set(true)
                        OwnedHandle(targetDeviceId, myGeneration)
                    } else {
                        null
                    }
                    _state.value = next
                    next
                }
            }
        }

        try {
            // Wait for any prior invalidated attempt's cleanup (including CMD_CLOSE) before
            // reading live isOpened state or opening the shared daemon nodePath.
            if (priorCleanup != null) {
                log("I", "Attempt gen=$myGeneration waiting for prior attempt cleanup...")
                priorCleanup.await()
            }

            if (!isCurrentGeneration()) {
                log("I", "Attempt gen=$myGeneration invalidated while awaiting prior cleanup.")
                return _state.value
            }

            // Re-read authoritative device state after prior cleanup has completed.
            val target = transport.getDeviceInfo(initialCandidateId).getOrNull()
            if (target == null) {
                val err = "S75 Pro USB device is no longer connected. Please reconnect the keyboard."
                log("W", "Target deviceId=$initialCandidateId absent after cleanup wait.")
                val published = publishIfCurrent(
                    S75ProUsbConnectionUiState(
                        status = S75ProUsbConnectionStatus.DISCONNECTED,
                        errorMessage = err
                    )
                )
                return published ?: _state.value
            }
            if (!S75ProDeviceSelector.isUsbConfigCandidate(target)) {
                val err = "Device ${target.nodePath} no longer matches S75 Pro USB Config (0xFF13:0x0001, 64B Feature)."
                log("W", err)
                val published = publishIfCurrent(
                    S75ProUsbConnectionUiState(
                        status = S75ProUsbConnectionStatus.ERROR,
                        selectedDevice = target,
                        errorMessage = err
                    )
                )
                return published ?: _state.value
            }
            targetDeviceId = target.deviceId

            val expectedPayloadBytes = target.parsedDescriptor
                ?.expectedReportBytes(HidReportType.FEATURE, 0)
                ?: Aula04Protocol.USB_REPORT_SIZE
            val requestedIoctlBytes = expectedPayloadBytes + 1

            log(
                "I",
                "Transition -> OPENING (gen=$myGeneration): vid=${target.vidHex} pid=${target.pidHex} " +
                    "node=${target.nodePath} if=#${target.interfaceNumber ?: "?"} deviceId=${target.deviceId} isOpened=${target.isOpened}"
            )
            synchronized(stateLock) {
                if (activeGeneration != myGeneration) {
                    return _state.value
                }
                _state.value = S75ProUsbConnectionUiState(
                    status = S75ProUsbConnectionStatus.OPENING,
                    selectedDevice = target,
                    requestedFeatureLength = requestedIoctlBytes
                )
            }

            if (!target.isOpened) {
                // Narrow non-cancellable section (bounded by RootHidService's 5s IPC timeout):
                // RootHidService.open() sends CMD_OPEN, and the daemon executes it even if the caller is
                // cancelled mid-flight; cancellation would also discard the Result, leaving a daemon fd
                // and registry isOpened=true that no one owns or closes. Ownership is therefore
                // registered atomically inside the same section, before any cancellation point.
                val openRes = withContext(NonCancellable) {
                    transport.open(target.deviceId).also { res ->
                        if (res.isSuccess) openedByAttempt.set(true)
                    }
                }
                if (openRes.isFailure) {
                    val err = openRes.exceptionOrNull()?.message ?: "Failed to open ${target.nodePath}"
                    log("E", "HIDRAW open failed (gen=$myGeneration) for deviceId=${target.deviceId}: $err")
                    val published = publishIfCurrent(
                        S75ProUsbConnectionUiState(
                            status = S75ProUsbConnectionStatus.ERROR,
                            selectedDevice = target,
                            requestedFeatureLength = requestedIoctlBytes,
                            errorMessage = "HIDRAW open failed: $err"
                        )
                    )
                    return published ?: _state.value
                }
            }

            // If the caller was cancelled during open, surface it now so the catch block closes
            // the handle this attempt just opened (exactly once) and rethrows.
            coroutineContext.ensureActive()

            if (!isCurrentGeneration()) {
                log("I", "Attempt gen=$myGeneration invalidated after open(); closing own handle.")
                closeAttemptHandleOnce()
                return _state.value
            }

            val refreshed = transport.getDeviceInfo(target.deviceId).getOrNull()
            if (refreshed == null) {
                val err = "Device ${target.nodePath} disconnected during open."
                log("E", err)
                closeAttemptHandleOnce()
                val published = publishIfCurrent(
                    S75ProUsbConnectionUiState(
                        status = S75ProUsbConnectionStatus.ERROR,
                        selectedDevice = target,
                        errorMessage = err
                    )
                )
                return published ?: _state.value
            }

            log(
                "I",
                "Transition -> READING_FEATURE (gen=$myGeneration): reportId=0 requestedIoctlBytes=$requestedIoctlBytes deviceId=${target.deviceId}"
            )
            synchronized(stateLock) {
                if (activeGeneration == myGeneration) {
                    _state.value = _state.value.copy(
                        status = S75ProUsbConnectionStatus.READING_FEATURE,
                        selectedDevice = refreshed
                    )
                }
            }
            if (!isCurrentGeneration()) {
                log("I", "Attempt gen=$myGeneration invalidated before GET_FEATURE; closing own handle.")
                closeAttemptHandleOnce()
                return _state.value
            }

            val adapter = S75ProUsbFeatureTransport(transport, refreshed)
            val featureRes = adapter.getFeatureReport(0)

            if (!isCurrentGeneration()) {
                log("I", "Attempt gen=$myGeneration invalidated during GET_FEATURE; discarding result and closing own handle.")
                closeAttemptHandleOnce()
                return _state.value
            }

            if (featureRes.isFailure) {
                val rawErr = featureRes.exceptionOrNull()?.message ?: "HIDIOCGFEATURE failed"
                log("E", "GET_FEATURE(0) ioctl failed (gen=$myGeneration) for deviceId=${target.deviceId}: $rawErr")
                closeAttemptHandleOnce()
                val published = publishIfCurrent(
                    S75ProUsbConnectionUiState(
                        status = S75ProUsbConnectionStatus.ERROR,
                        selectedDevice = refreshed,
                        requestedFeatureLength = requestedIoctlBytes,
                        responseKind = FeatureResponseKind.NATIVE_IOCTL_ERROR,
                        errorMessage = "GET_FEATURE(0) failed: $rawErr"
                    )
                )
                return published ?: _state.value
            }

            val raw = featureRes.getOrThrow()
            val rawHex = Aula04Protocol.toHex(raw)
            log("I", "GET_FEATURE(0) returned ${raw.size} bytes (gen=$myGeneration): hex=[$rawHex]")

            val ack = try {
                Aula04Protocol.decodeUsbFeatureResponse(raw)
            } catch (t: Throwable) {
                val err = "Malformed Feature Report (${raw.size}B): ${t.message}"
                log("E", err)
                closeAttemptHandleOnce()
                val published = publishIfCurrent(
                    S75ProUsbConnectionUiState(
                        status = S75ProUsbConnectionStatus.ERROR,
                        selectedDevice = refreshed,
                        requestedFeatureLength = requestedIoctlBytes,
                        actualResponseLength = raw.size,
                        responseHex = rawHex,
                        responseKind = FeatureResponseKind.MALFORMED_RESPONSE,
                        errorMessage = err
                    )
                )
                return published ?: _state.value
            }

            val summary = "header=0x%02X op=0x%02X b2=0x%02X status=0x%02X"
                .format(ack.header, ack.op, ack.b2, ack.status)
            val responseKind = if (ack.isSuccessAck) {
                FeatureResponseKind.SUCCESS_ACK
            } else {
                FeatureResponseKind.READ_OK_NO_CMD
            }

            val next = S75ProUsbConnectionUiState(
                status = S75ProUsbConnectionStatus.CONNECTED,
                selectedDevice = refreshed.copy(isOpened = true),
                ownedDeviceId = if (openedByAttempt.get()) target.deviceId else null,
                requestedFeatureLength = requestedIoctlBytes,
                actualResponseLength = raw.size,
                responseHex = rawHex,
                responseKind = responseKind,
                decodedStatusSummary = summary
            )
            val published = publishIfCurrent(next, keepOwned = true)
            if (published == null) {
                log("I", "Attempt gen=$myGeneration became stale before CONNECTED commit; closing own handle.")
                closeAttemptHandleOnce()
                return _state.value
            }
            log("I", "Transition -> CONNECTED (gen=$myGeneration, owned=${openedByAttempt.get()}): deviceId=${target.deviceId} $summary")
            return published
        } catch (ce: CancellationException) {
            closeAttemptHandleOnce()
            throw ce
        } finally {
            // 1) Release in-flight state immediately (only if this attempt still owns the generation)
            //    so a cancelled attempt never blocks a newer attempt while draining cleanup.
            synchronized(stateLock) {
                if (activeGeneration == myGeneration) {
                    activeInFlight = false
                    activeJob = null
                }
            }
            withContext(NonCancellable) {
                try {
                    // 2) Transitive gate invariant: never release myCleanup before priorCleanup finished,
                    //    even if this attempt was cancelled while waiting on priorCleanup.
                    priorCleanup?.await()
                    // 3) Close the handle this attempt opened (no-op if never opened, already closed,
                    //    or ownership was transferred to the manager on CONNECTED).
                    closeAttemptHandleOnce()
                } finally {
                    // 4) Clear the gate only if it still points at this attempt, then always signal.
                    synchronized(stateLock) {
                        if (activeCleanup === myCleanup) {
                            activeCleanup = null
                        }
                    }
                    myCleanup.complete(Unit)
                }
            }
        }
    }

    /**
     * Immediately invalidates any in-flight connection attempt and closes ONLY
     * a handle currently owned by this manager.
     */
    suspend fun disconnect(devices: List<HidrawDeviceInfo> = emptyList()) {
        val jobToCancel: Job?
        val handleToClose: OwnedHandle?

        synchronized(stateLock) {
            activeGeneration = generationCounter.incrementAndGet()
            activeInFlight = false
            jobToCancel = activeJob
            activeJob = null
            handleToClose = ownedHandle
            ownedHandle = null
            val candidates = devices.filter(S75ProDeviceSelector::isUsbConfigCandidate)
            transitionToDiscoveryLocked(candidates, priorError = null)
        }

        jobToCancel?.cancel()
        if (handleToClose != null) {
            log("I", "Disconnecting manager-owned S75 Pro USB session (gen=${handleToClose.generation}): deviceId=${handleToClose.deviceId}")
            withContext(NonCancellable) {
                runCatching { transport.close(handleToClose.deviceId) }
            }
        }
    }

    private fun transitionToDiscoveryLocked(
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

    private fun log(level: String, message: String) {
        logSink(level, message)
    }

    companion object {
        const val TAG = "S75ProUsbConn"
    }
}
