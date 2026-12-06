package com.aula.hub.s75pro

import com.aula.hub.hidraw.HidCollectionNode
import com.aula.hub.hidraw.HidReportType
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootHidTransport
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

enum class S75ProLink {
    USB_WIRED,
    DONGLE_24G
}

data class S75ProProbeResult(
    val link: S75ProLink,
    val device: HidrawDeviceInfo,
    val reportId: Int,
    val requestBytes: ByteArray?,
    val responseBytes: ByteArray?,
    val batteryPercent: Int? = null
)

/**
 * Selects S75 Pro HIDRAW interfaces dynamically using VID/PID, collections,
 * and report descriptor capabilities (never hardcoding /dev/hidrawN or interface numbers).
 */
object S75ProDeviceSelector {

    const val USB_VID = 0x0C45
    const val USB_PID = 0x800A
    const val USB_CONFIG_USAGE_PAGE = 0xFF13
    const val USB_CONFIG_USAGE = 0x0001
    const val USB_SCREEN_USAGE_PAGE = 0xFF68
    const val USB_SCREEN_USAGE = 0x0061

    const val DONGLE_VID = 0x05AC
    const val DONGLE_PID = 0x024F
    const val DONGLE_ALT_VID = 0x0C45
    const val DONGLE_ALT_PID = 0xFEFE
    const val DONGLE_CONFIG_USAGE_PAGE = 0xFF60
    const val DONGLE_CONFIG_USAGE = 0x0061

    private fun flattenCollections(nodes: List<HidCollectionNode>): List<HidCollectionNode> {
        if (nodes.isEmpty()) return emptyList()
        val out = mutableListOf<HidCollectionNode>()
        for (node in nodes) {
            out += node
            if (node.children.isNotEmpty()) {
                out += flattenCollections(node.children)
            }
        }
        return out
    }

    private fun hasCollectionRecursive(
        nodes: List<HidCollectionNode>,
        predicate: (HidCollectionNode) -> Boolean
    ): Boolean = nodes.any { node ->
        predicate(node) || hasCollectionRecursive(node.children, predicate)
    }

    fun isUsbConfigCandidate(device: HidrawDeviceInfo): Boolean {
        if (device.vendorId != USB_VID || device.productId != USB_PID) return false
        val desc = device.parsedDescriptor ?: return false
        val hasVendorCollection = hasCollectionRecursive(desc.collections) {
            it.usagePage == USB_CONFIG_USAGE_PAGE && it.usage == USB_CONFIG_USAGE
        }
        val has64ByteFeatureZero = desc.expectedReportBytes(HidReportType.FEATURE, 0) == Aula04Protocol.USB_REPORT_SIZE
        return hasVendorCollection && has64ByteFeatureZero
    }

    fun isUsbScreenCandidate(device: HidrawDeviceInfo): Boolean {
        if (device.vendorId != USB_VID || device.productId != USB_PID) return false
        val desc = device.parsedDescriptor ?: return false
        val hasScreenCollection = hasCollectionRecursive(desc.collections) {
            it.usagePage == USB_SCREEN_USAGE_PAGE && it.usage == USB_SCREEN_USAGE
        }
        val outLen = desc.expectedReportBytes(HidReportType.OUTPUT, 0) ?: 0
        return hasScreenCollection && outLen >= 4096
    }

    fun isDongleConfigCandidate(device: HidrawDeviceInfo): Boolean {
        val isDongleIds = (device.vendorId == DONGLE_VID && device.productId == DONGLE_PID) ||
            (device.vendorId == DONGLE_ALT_VID && device.productId == DONGLE_ALT_PID)
        if (!isDongleIds) return false
        val desc = device.parsedDescriptor ?: return false
        val hasVendorCollection = hasCollectionRecursive(desc.collections) {
            it.usagePage == DONGLE_CONFIG_USAGE_PAGE && it.usage == DONGLE_CONFIG_USAGE
        }
        val has32ByteInput = desc.expectedReportBytes(HidReportType.INPUT, 0) == Aula04Protocol.DONGLE_REPORT_SIZE
        val has32ByteOutput = desc.expectedReportBytes(HidReportType.OUTPUT, 0) == Aula04Protocol.DONGLE_REPORT_SIZE
        return hasVendorCollection && has32ByteInput && has32ByteOutput
    }

    /**
     * Explains why [device] matches or fails S75 Pro USB Config matching, including
     * nested collections and report sizes, for comparison against HIDRAW Inspector.
     */
    fun describeUsbConfigMatchDiagnostics(device: HidrawDeviceInfo): String {
        val reasons = mutableListOf<String>()
        if (device.vendorId != USB_VID || device.productId != USB_PID) {
            reasons += "VID:PID=${device.vidHex}:${device.pidHex} (expected 0x0C45:0x800A)"
        }
        val desc = device.parsedDescriptor
        if (desc == null) {
            reasons += "parsedDescriptor=null (${device.descriptorError ?: "missing"})"
            return "No match: ${reasons.joinToString("; ")}"
        }
        val allCollections = flattenCollections(desc.collections)
        val colList = if (allCollections.isEmpty()) {
            "none"
        } else {
            allCollections.joinToString(",") { "0x%04X:0x%04X".format(it.usagePage, it.usage) }
        }
        val hasVendorCollection = allCollections.any {
            it.usagePage == USB_CONFIG_USAGE_PAGE && it.usage == USB_CONFIG_USAGE
        }
        if (!hasVendorCollection) {
            reasons += "collections=[$colList] missing 0xFF13:0x0001"
        }
        val feature0Bytes = desc.expectedReportBytes(HidReportType.FEATURE, 0)
        if (feature0Bytes != Aula04Protocol.USB_REPORT_SIZE) {
            val summaries = desc.reportSummaries.joinToString(",") {
                "${it.reportType}(id=0x%02X,${it.totalBytes}B)".format(it.reportId)
            }.ifEmpty { "none" }
            reasons += "Feature(0)=${feature0Bytes ?: "missing"}B (expected 64B; reports=[$summaries])"
        }
        return if (reasons.isEmpty()) {
            "Matched S75 Pro USB Config (0x0C45:0x800A, collections=[$colList], Feature(0)=64B)"
        } else {
            "No match: ${reasons.joinToString("; ")}"
        }
    }

    fun selectUsbConfigDevice(devices: List<HidrawDeviceInfo>): HidrawDeviceInfo? =
        devices.firstOrNull(::isUsbConfigCandidate)

    fun selectUsbScreenDevice(devices: List<HidrawDeviceInfo>): HidrawDeviceInfo? =
        devices.firstOrNull(::isUsbScreenCandidate)

    fun selectDongleConfigDevice(devices: List<HidrawDeviceInfo>): HidrawDeviceInfo? =
        devices.firstOrNull(::isDongleConfigCandidate)
}

/**
 * Transport abstraction separating USB Wired (64-byte Feature Reports)
 * from 2.4G Receiver (32-byte Input/Output Reports) beneath the shared Aula04Protocol.
 */
sealed interface S75ProTransport {
    val link: S75ProLink
    val device: HidrawDeviceInfo

    suspend fun open(): Result<Unit>
    suspend fun close(): Result<Unit>
    suspend fun probeReadOnly(): Result<S75ProProbeResult>
}

class S75ProUsbFeatureTransport(
    private val transport: RootHidTransport,
    override val device: HidrawDeviceInfo
) : S75ProTransport {

    override val link: S75ProLink = S75ProLink.USB_WIRED

    override suspend fun open(): Result<Unit> = transport.open(device.deviceId)

    override suspend fun close(): Result<Unit> = transport.close(device.deviceId)

    suspend fun getFeatureReport(reportId: Int = 0): Result<ByteArray> =
        transport.receiveFeatureReport(device.deviceId, reportId)

    suspend fun sendFeatureReport(reportId: Int = 0, data: ByteArray): Result<Int> {
        require(data.size == Aula04Protocol.USB_REPORT_SIZE) {
            "USB Feature report must be ${Aula04Protocol.USB_REPORT_SIZE} bytes, got ${data.size}"
        }
        return transport.sendFeatureReport(device.deviceId, reportId, data)
    }

    override suspend fun probeReadOnly(): Result<S75ProProbeResult> = runCatching {
        val raw = getFeatureReport(0).getOrThrow()
        S75ProProbeResult(
            link = link,
            device = device,
            reportId = 0,
            requestBytes = null,
            responseBytes = raw
        )
    }
}

class S75ProDongle24gTransport(
    private val transport: RootHidTransport,
    override val device: HidrawDeviceInfo
) : S75ProTransport {

    override val link: S75ProLink = S75ProLink.DONGLE_24G

    override suspend fun open(): Result<Unit> = transport.open(device.deviceId)

    override suspend fun close(): Result<Unit> = transport.close(device.deviceId)

    suspend fun exchangeFrame(
        requestFrame: ByteArray,
        timeoutMs: Long = Aula04Protocol.DONGLE_RESPONSE_TIMEOUT_MS
    ): Result<ByteArray?> = runCatching {
        require(requestFrame.size == Aula04Protocol.DONGLE_REPORT_SIZE) {
            "2.4G Output report must be ${Aula04Protocol.DONGLE_REPORT_SIZE} bytes, got ${requestFrame.size}"
        }
        coroutineScope {
            // Subscribe before sendReport() because _inputReports has replay=0 and a fast dongle reply could be missed.
            val responseDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeoutOrNull(timeoutMs) {
                    transport.observeInputReports(device.deviceId)
                        .filter { evt ->
                            evt.reportId == 0 && Aula04Protocol.matchesDongleRequest(requestFrame, evt.data)
                        }
                        .first()
                        .data
                }
            }
            try {
                transport.sendReport(device.deviceId, 0, requestFrame).getOrThrow()
            } catch (t: Throwable) {
                responseDeferred.cancel()
                throw t
            }
            responseDeferred.await()
        }
    }

    override suspend fun probeReadOnly(): Result<S75ProProbeResult> = runCatching {
        val req = Aula04Protocol.encodeDongleBatteryRequest(seq = 0)
        val raw = exchangeFrame(req).getOrThrow()
        val battery = raw?.let {
            val decoded = Aula04Protocol.decodeDongleFrame(it)
            Aula04Protocol.decodeBatteryPercent(decoded)
        }
        S75ProProbeResult(
            link = link,
            device = device,
            reportId = 0,
            requestBytes = req,
            responseBytes = raw,
            batteryPercent = battery
        )
    }
}
