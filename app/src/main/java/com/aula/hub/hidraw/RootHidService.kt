package com.aula.hub.hidraw

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal object HidrawReportCodec {

    fun validateOutgoingReport(
        descriptor: HidParsedDescriptor?,
        type: HidReportType,
        reportId: Int,
        payloadSize: Int
    ) {
        if (descriptor == null) return
        val hasMatchingSummary = descriptor.hasReportId(type, reportId)
        if (!hasMatchingSummary && descriptor.reportSummaries.any { it.reportType == type }) {
            throw IllegalArgumentException(
                "Report ID 0x%02X is not declared for $type in descriptor.".format(reportId)
            )
        }
        val expectedBytes = descriptor.expectedReportBytes(type, reportId)
        if (expectedBytes != null && expectedBytes > 0) {
            if (payloadSize > expectedBytes) {
                throw IllegalArgumentException(
                    "Payload size ($payloadSize bytes) exceeds declared $type report size ($expectedBytes bytes) for Report ID 0x%02X."
                        .format(reportId)
                )
            }
            if (type != HidReportType.OUTPUT && payloadSize < expectedBytes) {
                throw IllegalArgumentException(
                    "Payload size ($payloadSize bytes) is shorter than declared $type report size ($expectedBytes bytes) for Report ID 0x%02X; exact-length payload required."
                        .format(reportId)
                )
            }
        }
    }

    /**
     * Builds the Linux hidraw write() frame for an Output report:
     * `[reportId] + [originalPayload] + [0x00 padding to expectedBytes if shorter]`.
     * Never mutates [data] and rejects oversized payloads or undeclared Report IDs.
     */
    fun buildOutgoingOutputFrame(
        descriptor: HidParsedDescriptor?,
        reportId: Int,
        data: ByteArray
    ): ByteArray {
        validateOutgoingReport(descriptor, HidReportType.OUTPUT, reportId, data.size)
        val expectedBytes = descriptor?.expectedReportBytes(HidReportType.OUTPUT, reportId)
        val targetPayloadLen = if (expectedBytes != null && expectedBytes > 0) expectedBytes else data.size
        val frameBytes = ByteArray(1 + targetPayloadLen)
        frameBytes[0] = (reportId and 0xFF).toByte()
        data.copyInto(frameBytes, destinationOffset = 1)
        return frameBytes
    }

    fun unwrapFeatureReportPayload(
        raw: ByteArray,
        reportId: Int,
        usesNumberedFeatureReports: Boolean
    ): ByteArray {
        return if (usesNumberedFeatureReports && raw.isNotEmpty() && (raw[0].toInt() and 0xFF) == (reportId and 0xFF)) {
            raw.copyOfRange(1, raw.size)
        } else {
            raw
        }
    }

    fun unwrapInputReportPayload(
        raw: ByteArray,
        usesNumberedInputReports: Boolean
    ): Pair<Int, ByteArray> {
        return if (usesNumberedInputReports && raw.isNotEmpty()) {
            (raw[0].toInt() and 0xFF) to raw.copyOfRange(1, raw.size)
        } else {
            0 to raw
        }
    }

    fun shellSingleQuote(value: String): String =
        "'" + value.replace("'", "'\"'\"'") + "'"
}

/**
 * Authoritative Root HIDRAW implementation of RootHidTransport.
 * Launches a single persistent root helper process via `su` + `app_process`
 * and communicates over binary stdin/stdout frames (no shell commands per report).
 */
class RootHidService(
    private val context: Context,
    val registry: HidrawDeviceRegistry = HidrawDeviceRegistry(),
    private val rootLauncher: RootLauncher = RootLauncher()
) : RootHidTransport {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val daemonMutex = Mutex()
    private val nextRequestId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<RootDaemonProtocol.Frame>>()

    private val _inputReports = MutableSharedFlow<HidInputReportEvent>(
        replay = 0,
        extraBufferCapacity = 128,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    private val _connectionEvents = MutableSharedFlow<Pair<HidrawDeviceInfo, Boolean>>(
        replay = 0,
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val connectionEvents: Flow<Pair<HidrawDeviceInfo, Boolean>> = _connectionEvents.asSharedFlow()

    @Volatile
    private var process: Process? = null

    @Volatile
    private var readerThread: Thread? = null

    override suspend fun enumerateDevices(): Result<List<HidrawDeviceInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val rsp = sendCommand(RootDaemonProtocol.CMD_ENUMERATE, ByteArray(0))
            val parsed = decodeEnumeratedDevices(rsp.payload)

            val previous = registry.devices.value.associateBy { it.deviceId }
            val merged = parsed.map { item ->
                val prev = previous[item.deviceId]
                if (prev != null && prev.isOpened && prev.nodePath == item.nodePath) {
                    item.copy(isOpened = true)
                } else {
                    item
                }
            }

            // Emit connect/disconnect notifications
            val mergedIds = merged.map { it.deviceId }.toSet()
            previous.values.filter { it.deviceId !in mergedIds }.forEach { removed ->
                _connectionEvents.tryEmit(removed to false)
            }
            merged.filter { it.deviceId !in previous.keys }.forEach { added ->
                _connectionEvents.tryEmit(added to true)
            }

            registry.updateDevices(merged)
            registry.setStatus("Discovered ${merged.size} HIDRAW node(s) via /sys/class/hidraw.")
            merged
        }.onFailure { err ->
            registry.setStatus("HIDRAW enumeration failed: ${err.message}")
        }
    }

    override suspend fun getDeviceInfo(deviceId: String): Result<HidrawDeviceInfo> = withContext(Dispatchers.IO) {
        val current = registry.getDevice(deviceId)
        if (current != null) return@withContext Result.success(current)
        enumerateDevices().mapCatching { list ->
            list.firstOrNull { it.deviceId == deviceId }
                ?: throw NoSuchElementException("HIDRAW device not found: $deviceId")
        }
    }

    override suspend fun getReportDescriptor(deviceId: String): Result<HidParsedDescriptor> = withContext(Dispatchers.IO) {
        getDeviceInfo(deviceId).mapCatching { info ->
            info.parsedDescriptor
                ?: throw IllegalStateException(info.descriptorError ?: "No HID Report Descriptor available for ${info.nodePath}")
        }
    }

    override suspend fun open(deviceId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val info = getDeviceInfo(deviceId).getOrThrow()
            if (!info.isOpened) {
                sendCommand(RootDaemonProtocol.CMD_OPEN, info.nodePath.toByteArray(Charsets.UTF_8))
                registry.setOpened(deviceId, true)
                registry.setStatus("Opened ${info.nodePath} (${info.vidHex}:${info.pidHex})")
            }
        }.onFailure { err ->
            registry.setStatus("Failed to open $deviceId: ${err.message}")
        }
    }

    override suspend fun close(deviceId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val info = registry.getDevice(deviceId) ?: return@runCatching
            if (info.isOpened) {
                sendCommand(RootDaemonProtocol.CMD_CLOSE, info.nodePath.toByteArray(Charsets.UTF_8))
                registry.setOpened(deviceId, false)
                registry.setStatus("Closed ${info.nodePath}")
            }
        }
    }

    override suspend fun sendReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                val info = getDeviceInfo(deviceId).getOrThrow()
                require(info.isOpened) { "Device ${info.nodePath} is not opened." }
                val frameBytes = HidrawReportCodec.buildOutgoingOutputFrame(info.parsedDescriptor, reportId, data)

                val payload = RootDaemonProtocol.encodeStringAndBytes(info.nodePath, frameBytes)
                val rsp = sendCommand(RootDaemonProtocol.CMD_SEND_OUTPUT, payload)
                DataInputStream(ByteArrayInputStream(rsp.payload)).readInt()
            }
        }

    override suspend fun sendFeatureReport(deviceId: String, reportId: Int, data: ByteArray): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                val info = getDeviceInfo(deviceId).getOrThrow()
                require(info.isOpened) { "Device ${info.nodePath} is not opened." }
                HidrawReportCodec.validateOutgoingReport(info.parsedDescriptor, HidReportType.FEATURE, reportId, data.size)

                val frameBytes = ByteArray(1 + data.size)
                frameBytes[0] = (reportId and 0xFF).toByte()
                data.copyInto(frameBytes, 1)

                val payload = RootDaemonProtocol.encodeStringAndBytes(info.nodePath, frameBytes)
                val rsp = sendCommand(RootDaemonProtocol.CMD_SEND_FEATURE, payload)
                DataInputStream(ByteArrayInputStream(rsp.payload)).readInt()
            }
        }

    override suspend fun receiveFeatureReport(deviceId: String, reportId: Int): Result<ByteArray> =
        withContext(Dispatchers.IO) {
            runCatching {
                val info = getDeviceInfo(deviceId).getOrThrow()
                require(info.isOpened) { "Device ${info.nodePath} is not opened." }
                val expectedBytes = info.parsedDescriptor?.expectedReportBytes(HidReportType.FEATURE, reportId)
                    ?: info.parsedDescriptor?.maxReportBytes(HidReportType.FEATURE)
                    ?: 64
                val requestLen = (expectedBytes + 1).coerceIn(2, 4096)

                val payload = RootDaemonProtocol.encodeFeatureRequest(info.nodePath, reportId, requestLen)
                val rsp = sendCommand(RootDaemonProtocol.CMD_GET_FEATURE, payload)
                val numbered = info.parsedDescriptor?.usesNumberedReports(HidReportType.FEATURE) == true
                HidrawReportCodec.unwrapFeatureReportPayload(rsp.payload, reportId, numbered)
            }
        }

    override fun observeInputReports(deviceId: String): Flow<HidInputReportEvent> =
        _inputReports.asSharedFlow().filter { it.deviceId == deviceId }

    fun shutdown() {
        scope.launch {
            runCatching {
                if (process != null) {
                    sendCommand(RootDaemonProtocol.CMD_SHUTDOWN, ByteArray(0), timeoutMs = 1500)
                }
            }
            cleanupProcess("Root HIDRAW service shut down.")
        }
    }

    private suspend fun ensureDaemonStarted() = daemonMutex.withLock {
        val current = process
        if (current != null && current.isAlive) return@withLock

        registry.setRootState(RootDaemonState.STARTING)
        val apkPath = context.applicationInfo.sourceDir
        val libPath = File(context.applicationInfo.nativeLibraryDir, "libhidraw_jni.so").absolutePath

        val started = try {
            rootLauncher.launchDaemonProcess(apkPath, libPath)
        } catch (e: RootLaunchException) {
            val state = when (e.code) {
                RootErrorCode.ROOT_BINARY_NOT_FOUND -> RootDaemonState.ROOT_BINARY_NOT_FOUND
                RootErrorCode.ROOT_PERMISSION_DENIED -> RootDaemonState.ROOT_DENIED
                RootErrorCode.ROOT_START_TIMEOUT -> RootDaemonState.ROOT_TIMEOUT
                RootErrorCode.ROOT_DAEMON_START_FAILED -> RootDaemonState.ERROR
            }
            registry.setRootState(state)
            throw e
        }
        process = started

        val stderrTail = StringBuilder()
        Thread({
            runCatching {
                started.errorStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (stderrTail.length < 1024) {
                            stderrTail.append(line).append('\n')
                        }
                    }
                }
            }
        }, "root-hid-stderr").apply {
            isDaemon = true
            start()
        }

        val thread = Thread({
            try {
                val input = started.inputStream
                while (true) {
                    val frame = RootDaemonProtocol.readFrame(input) ?: break
                    when (frame.opcode) {
                        RootDaemonProtocol.EVT_INPUT_REPORT -> handleAsyncInputReport(frame.payload)
                        RootDaemonProtocol.EVT_DEVICE_DISCONNECTED -> {
                            val nodePath = String(frame.payload, Charsets.UTF_8)
                            registry.devices.value
                                .filter { it.nodePath == nodePath }
                                .forEach { dev ->
                                    registry.setOpened(dev.deviceId, false)
                                    _connectionEvents.tryEmit(dev.copy(isOpened = false) to false)
                                }
                        }
                        else -> {
                            pending.remove(frame.requestId)?.complete(frame)
                        }
                    }
                }
            } catch (t: Throwable) {
                failAllPending(t)
            } finally {
                cleanupProcess("Root daemon stream closed.")
            }
        }, "root-hid-ipc").apply {
            isDaemon = true
            start()
        }
        readerThread = thread

        val pingId = nextRequestId.getAndIncrement()
        val deferred = CompletableDeferred<RootDaemonProtocol.Frame>()
        pending[pingId] = deferred
        RootDaemonProtocol.writeFrame(
            started.outputStream,
            RootDaemonProtocol.Frame(pingId, RootDaemonProtocol.CMD_PING, ByteArray(0))
        )
        try {
            withTimeout(STARTUP_PING_TIMEOUT_MS) { deferred.await() }
            registry.setRootState(RootDaemonState.CONNECTED)
        } catch (t: TimeoutCancellationException) {
            pending.remove(pingId)
            val stillAlive = started.isAlive
            if (stillAlive) {
                registry.setRootState(RootDaemonState.ROOT_TIMEOUT)
                cleanupProcess("Root daemon startup timed out after ${STARTUP_PING_TIMEOUT_MS}ms (su prompt pending or slow daemon).")
                throw RootLaunchException(
                    RootErrorCode.ROOT_START_TIMEOUT,
                    "Root daemon startup timed out waiting for su/PING after ${STARTUP_PING_TIMEOUT_MS}ms.",
                    t
                )
            } else {
                val exitCode = runCatching { started.exitValue() }.getOrNull()
                val errText = stderrTail.toString().trim()
                val code = RootLauncher.classifyEarlyExitError(exitCode, errText)
                registry.setRootState(
                    if (code == RootErrorCode.ROOT_PERMISSION_DENIED) RootDaemonState.ROOT_DENIED else RootDaemonState.ERROR
                )
                cleanupProcess("su exited with code $exitCode: $errText")
                throw RootLaunchException(
                    code,
                    "Root process exited early (code=$exitCode${if (errText.isNotEmpty()) ": $errText" else ""}).",
                    t
                )
            }
        } catch (t: Throwable) {
            pending.remove(pingId)
            val errText = stderrTail.toString().trim()
            val exitCode = if (!started.isAlive) runCatching { started.exitValue() }.getOrNull() else null
            val code = if (!started.isAlive) {
                RootLauncher.classifyEarlyExitError(exitCode, errText)
            } else {
                RootErrorCode.ROOT_DAEMON_START_FAILED
            }
            registry.setRootState(
                if (code == RootErrorCode.ROOT_PERMISSION_DENIED) RootDaemonState.ROOT_DENIED else RootDaemonState.ERROR
            )
            cleanupProcess("Root daemon startup failed: ${t.message}")
            throw RootLaunchException(
                code,
                "Root daemon startup failed: ${t.message ?: errText}",
                t
            )
        }
    }

    private fun handleAsyncInputReport(payload: ByteArray) {
        val (nodePath, rawBytes) = RootDaemonProtocol.decodeStringAndBytes(payload)
        val device = registry.devices.value.firstOrNull { it.nodePath == nodePath } ?: return
        val numbered = device.parsedDescriptor?.usesNumberedReports(HidReportType.INPUT) == true
        val (reportId, reportData) = HidrawReportCodec.unwrapInputReportPayload(rawBytes, numbered)
        _inputReports.tryEmit(
            HidInputReportEvent(
                deviceId = device.deviceId,
                reportId = reportId,
                data = reportData
            )
        )
    }

    private suspend fun sendCommand(
        opcode: Byte,
        payload: ByteArray,
        timeoutMs: Long = 5000
    ): RootDaemonProtocol.Frame {
        ensureDaemonStarted()
        val proc = process ?: throw IllegalStateException("Root daemon is not running.")
        val reqId = nextRequestId.getAndIncrement()
        val deferred = CompletableDeferred<RootDaemonProtocol.Frame>()
        pending[reqId] = deferred

        RootDaemonProtocol.writeFrame(proc.outputStream, RootDaemonProtocol.Frame(reqId, opcode, payload))
        val rsp = try {
            withTimeout(timeoutMs) { deferred.await() }
        } catch (t: Throwable) {
            pending.remove(reqId)
            throw t
        }
        if (rsp.opcode == RootDaemonProtocol.RSP_ERROR) {
            val errMsg = String(rsp.payload, Charsets.UTF_8)
            throw IllegalStateException(errMsg)
        }
        return rsp
    }

    private fun decodeEnumeratedDevices(payload: ByteArray): List<HidrawDeviceInfo> {
        val dis = DataInputStream(ByteArrayInputStream(payload))
        val count = dis.readInt()
        val list = ArrayList<HidrawDeviceInfo>(count.coerceAtLeast(0))
        repeat(count) {
            val nodeName = dis.readUTF()
            val nodePath = dis.readUTF()
            val sysfsPath = dis.readUTF()
            val ueventText = dis.readUTF()
            val interfaceHex = dis.readUTF()
            val usbProductName = dis.readUTF()
            val descLen = dis.readInt()
            val descBytes = ByteArray(descLen.coerceAtLeast(0))
            if (descLen > 0) dis.readFully(descBytes)

            val uevent = HidrawSysfsParser.parseUevent(ueventText)
            val interfaceNumber = HidrawSysfsParser.parseInterfaceNumber(interfaceHex)
            val parsedDesc = if (descBytes.isNotEmpty()) HidReportDescriptorParser.parse(descBytes) else null
            val descErr = if (descBytes.isEmpty()) "Report descriptor not readable from sysfs." else null

            val bus = uevent?.busType ?: 0
            val vid = uevent?.vendorId ?: 0
            val pid = uevent?.productId ?: 0
            val name = uevent?.hidName ?: ""
            val phys = uevent?.hidPhys ?: ""
            val deviceId = HidrawSysfsParser.buildLogicalDeviceId(vid, pid, interfaceNumber, phys, sysfsPath)
            val profileLabel = HidrawSysfsParser.matchKnownProfileLabel(vid, pid, interfaceNumber, parsedDesc)

            list.add(
                HidrawDeviceInfo(
                    deviceId = deviceId,
                    nodeName = nodeName,
                    nodePath = nodePath,
                    busType = bus,
                    vendorId = vid,
                    productId = pid,
                    hidName = name,
                    usbProductName = usbProductName,
                    hidPhys = phys,
                    interfaceNumber = interfaceNumber,
                    sysfsPath = sysfsPath,
                    parsedDescriptor = parsedDesc,
                    descriptorError = descErr,
                    matchedProfileLabel = profileLabel
                )
            )
        }
        return list
    }

    private fun failAllPending(cause: Throwable) {
        pending.keys.toList().forEach { key ->
            pending.remove(key)?.completeExceptionally(cause)
        }
    }

    private fun cleanupProcess(reason: String) {
        val proc = process
        process = null
        readerThread = null
        runCatching { proc?.destroy() }
        failAllPending(IllegalStateException(reason))
        if (registry.rootState.value == RootDaemonState.CONNECTED) {
            registry.setRootState(RootDaemonState.DISCONNECTED)
        }
    }

    companion object {
        const val STARTUP_PING_TIMEOUT_MS = 20000L
    }
}
