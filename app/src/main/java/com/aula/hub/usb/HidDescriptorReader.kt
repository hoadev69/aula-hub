package com.aula.hub.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface

enum class HidReportType {
    INPUT,
    OUTPUT,
    FEATURE
}

data class HidReportField(
    val reportType: HidReportType,
    val reportId: Int,
    val usagePage: Int,
    val usages: List<Int>,
    val usageMin: Int?,
    val usageMax: Int?,
    val reportSizeBits: Int,
    val reportCount: Int,
    val flags: Int
) {
    val totalBits: Long
        get() = reportSizeBits.toLong() * reportCount.toLong()
}

data class HidReportSummary(
    val reportType: HidReportType,
    val reportId: Int,
    val totalBits: Long,
    val fields: List<HidReportField>
) {
    val totalBytes: Long
        get() = (totalBits + 7L) / 8L
}

data class HidCollectionNode(
    val collectionType: Int,
    val usagePage: Int,
    val usage: Int,
    val children: List<HidCollectionNode>,
    val reports: List<HidReportSummary>
) {
    val collectionTypeName: String
        get() = when (collectionType) {
            0x00 -> "Physical"
            0x01 -> "Application"
            0x02 -> "Logical"
            0x03 -> "Report"
            0x04 -> "Named Array"
            0x05 -> "Usage Switch"
            0x06 -> "Usage Modifier"
            in 0x80..0xFF -> "Vendor Defined (0x%02X)".format(collectionType)
            else -> "Reserved (0x%02X)".format(collectionType)
        }
}

data class HidParsedDescriptor(
    val rawBytes: ByteArray,
    val collections: List<HidCollectionNode>,
    val reportSummaries: List<HidReportSummary>,
    val warnings: List<String>
) {
    val rawHexPreview: String
        get() = rawBytes.joinToString(" ") { "%02X".format(it) }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HidParsedDescriptor) return false
        return rawBytes.contentEquals(other.rawBytes) &&
            collections == other.collections &&
            reportSummaries == other.reportSummaries &&
            warnings == other.warnings
    }

    override fun hashCode(): Int {
        var result = rawBytes.contentHashCode()
        result = 31 * result + collections.hashCode()
        result = 31 * result + reportSummaries.hashCode()
        result = 31 * result + warnings.hashCode()
        return result
    }
}

sealed interface HidInspectionResult {
    data class Success(val descriptor: HidParsedDescriptor) : HidInspectionResult
    data class Error(val reason: String) : HidInspectionResult
}

enum class HidReadOutcome(val label: String) {
    RAW_METADATA_UNAVAILABLE("Raw descriptor metadata unavailable"),
    HID_CLASS_DESCRIPTOR_NOT_FOUND("HID class descriptor not found"),
    REPORT_DESCRIPTOR_TRANSFER_FAILED("Report descriptor transfer failed"),
    REPORT_DESCRIPTOR_READ_SUCCESS("Report descriptor successfully read"),
    INTERFACE_CLAIM_FAILED("Interface claim failed")
}

data class HidInterfaceInspection(
    val interfaceId: Int,
    val alternateSetting: Int,
    val hidClassInfo: HidClassDescriptorInfo?,
    val expectedReportLength: Int?,
    val outcome: HidReadOutcome,
    val claimedTemporarily: Boolean,
    val metadataNotes: List<String> = emptyList(),
    val result: HidInspectionResult
)

/**
 * Reads and parses USB HID Report Descriptors according to USB HID 1.11 specification.
 * Supports both short items (0/1/2/4-byte payloads) and long items (0xFE).
 * Never uses force=true when claiming interfaces.
 */
object HidDescriptorReader {

    private const val USB_DIR_IN = 0x80
    private const val USB_TYPE_STANDARD = 0x00
    private const val USB_RECIP_INTERFACE = 0x01
    private const val REQ_GET_DESCRIPTOR = 0x06
    private const val HID_DESC_TYPE_REPORT = 0x22
    private const val MAX_DESCRIPTOR_SIZE = 16384
    private const val FALLBACK_DESCRIPTOR_SIZE = 4096
    private const val CONTROL_TIMEOUT_MS = 1500
    private const val MAX_REPORT_SIZE_BITS = 65536L
    private const val MAX_REPORT_COUNT = 65536L

    fun readAndParse(
        connection: UsbDeviceConnection,
        usbInterface: UsbInterface,
        rawDescriptorResult: UsbRawDescriptorParseResult = UsbRawDescriptorParser.parse(connection.rawDescriptors)
    ): HidInterfaceInspection {
        if (usbInterface.interfaceClass != UsbConstants.USB_CLASS_HID) {
            return HidInterfaceInspection(
                interfaceId = usbInterface.id,
                alternateSetting = usbInterface.alternateSetting,
                hidClassInfo = null,
                expectedReportLength = null,
                outcome = HidReadOutcome.HID_CLASS_DESCRIPTOR_NOT_FOUND,
                claimedTemporarily = false,
                result = HidInspectionResult.Error(
                    "Interface ${usbInterface.id} is not HID (class=0x%02X)".format(usbInterface.interfaceClass)
                )
            )
        }

        val metadataNotes = mutableListOf<String>()
        val hidClassInfo = if (rawDescriptorResult.isAvailable) {
            rawDescriptorResult.findHidDescriptor(usbInterface.id, usbInterface.alternateSetting)
        } else {
            null
        }

        val expectedLength = hidClassInfo?.reportDescriptorLength
        val requestLength: Int = when {
            !rawDescriptorResult.isAvailable -> {
                metadataNotes.add(
                    "Raw USB descriptor metadata unavailable; using bounded fallback buffer ($FALLBACK_DESCRIPTOR_SIZE bytes, does not guarantee retrieval)."
                )
                FALLBACK_DESCRIPTOR_SIZE
            }
            hidClassInfo == null && rawDescriptorResult.isComplete -> {
                return HidInterfaceInspection(
                    interfaceId = usbInterface.id,
                    alternateSetting = usbInterface.alternateSetting,
                    hidClassInfo = null,
                    expectedReportLength = null,
                    outcome = HidReadOutcome.HID_CLASS_DESCRIPTOR_NOT_FOUND,
                    claimedTemporarily = false,
                    metadataNotes = listOf(
                        "Complete raw configuration descriptors contain no HID class descriptor (0x21) for interface #${usbInterface.id} alt ${usbInterface.alternateSetting}; skipped GET_DESCRIPTOR(0x22)."
                    ),
                    result = HidInspectionResult.Error(
                        "No HID class descriptor (0x21) found in complete raw descriptors for interface #${usbInterface.id} (alt ${usbInterface.alternateSetting})."
                    )
                )
            }
            hidClassInfo == null -> {
                metadataNotes.add(
                    "Raw USB descriptors were incomplete and no HID class descriptor (0x21) was found for interface #${usbInterface.id} alt ${usbInterface.alternateSetting}; " +
                        "using bounded fallback buffer ($FALLBACK_DESCRIPTOR_SIZE bytes, does not guarantee retrieval)."
                )
                FALLBACK_DESCRIPTOR_SIZE
            }
            expectedLength == null -> {
                metadataNotes.add(
                    "HID class descriptor (0x21) found (bcdHID=${hidClassInfo.bcdHidFormatted}), but no Report Descriptor (0x22) entry was listed; " +
                        "using bounded fallback buffer ($FALLBACK_DESCRIPTOR_SIZE bytes, does not guarantee retrieval)."
                )
                FALLBACK_DESCRIPTOR_SIZE
            }
            else -> {
                val lengthError = validateExpectedReportLength(expectedLength)
                if (lengthError != null) {
                    return HidInterfaceInspection(
                        interfaceId = usbInterface.id,
                        alternateSetting = usbInterface.alternateSetting,
                        hidClassInfo = hidClassInfo,
                        expectedReportLength = expectedLength,
                        outcome = HidReadOutcome.REPORT_DESCRIPTOR_TRANSFER_FAILED,
                        claimedTemporarily = false,
                        metadataNotes = metadataNotes,
                        result = HidInspectionResult.Error(lengthError)
                    )
                }
                expectedLength
            }
        }

        // First try standard EP0 GET_DESCRIPTOR without claiming the interface,
        // so normal keyboard/mouse input is untouched.
        val buffer = ByteArray(requestLength)
        val directRead = controlGetReportDescriptor(connection, usbInterface.id, buffer)
        if (directRead > 0) {
            val raw = buffer.copyOf(directRead)
            metadataNotes.addAll(evaluateReportReadLength(raw.size, expectedLength))
            return HidInterfaceInspection(
                interfaceId = usbInterface.id,
                alternateSetting = usbInterface.alternateSetting,
                hidClassInfo = hidClassInfo,
                expectedReportLength = expectedLength,
                outcome = HidReadOutcome.REPORT_DESCRIPTOR_READ_SUCCESS,
                claimedTemporarily = false,
                metadataNotes = metadataNotes,
                result = HidInspectionResult.Success(parseReportDescriptor(raw))
            )
        }

        // Fallback: explicitly claim with force=false and always release afterward.
        val claimed = connection.claimInterface(usbInterface, false)
        if (!claimed) {
            val outcome = when {
                !rawDescriptorResult.isAvailable -> HidReadOutcome.RAW_METADATA_UNAVAILABLE
                hidClassInfo == null -> HidReadOutcome.HID_CLASS_DESCRIPTOR_NOT_FOUND
                else -> HidReadOutcome.INTERFACE_CLAIM_FAILED
            }
            return HidInterfaceInspection(
                interfaceId = usbInterface.id,
                alternateSetting = usbInterface.alternateSetting,
                hidClassInfo = hidClassInfo,
                expectedReportLength = expectedLength,
                outcome = outcome,
                claimedTemporarily = false,
                metadataNotes = metadataNotes,
                result = HidInspectionResult.Error(
                    "Direct GET_DESCRIPTOR(0x22, len=$requestLength) returned $directRead and claimInterface(force=false) returned false " +
                        "(interface #${usbInterface.id} may be in use by another driver or subsystem)."
                )
            )
        }

        return try {
            val claimedRead = controlGetReportDescriptor(connection, usbInterface.id, buffer)
            if (claimedRead > 0) {
                val raw = buffer.copyOf(claimedRead)
                metadataNotes.addAll(evaluateReportReadLength(raw.size, expectedLength))
                HidInterfaceInspection(
                    interfaceId = usbInterface.id,
                    alternateSetting = usbInterface.alternateSetting,
                    hidClassInfo = hidClassInfo,
                    expectedReportLength = expectedLength,
                    outcome = HidReadOutcome.REPORT_DESCRIPTOR_READ_SUCCESS,
                    claimedTemporarily = true,
                    metadataNotes = metadataNotes,
                    result = HidInspectionResult.Success(parseReportDescriptor(raw))
                )
            } else {
                HidInterfaceInspection(
                    interfaceId = usbInterface.id,
                    alternateSetting = usbInterface.alternateSetting,
                    hidClassInfo = hidClassInfo,
                    expectedReportLength = expectedLength,
                    outcome = HidReadOutcome.REPORT_DESCRIPTOR_TRANSFER_FAILED,
                    claimedTemporarily = true,
                    metadataNotes = metadataNotes,
                    result = HidInspectionResult.Error(
                        "GET_DESCRIPTOR(0x22, len=$requestLength) failed on interface #${usbInterface.id} with status $claimedRead."
                    )
                )
            }
        } finally {
            connection.releaseInterface(usbInterface)
        }
    }

    internal fun validateExpectedReportLength(expectedLength: Int): String? {
        return if (expectedLength <= 0 || expectedLength > MAX_DESCRIPTOR_SIZE) {
            "Invalid wDescriptorLength=$expectedLength in HID descriptor (must be 1..$MAX_DESCRIPTOR_SIZE bytes)."
        } else {
            null
        }
    }

    internal fun evaluateReportReadLength(actualBytes: Int, expectedLength: Int?): List<String> {
        if (expectedLength == null || actualBytes == expectedLength) return emptyList()
        return listOf(
            if (actualBytes < expectedLength) {
                "Short Report Descriptor read: received $actualBytes bytes, expected $expectedLength bytes from wDescriptorLength."
            } else {
                "Report Descriptor read length mismatch: received $actualBytes bytes, expected $expectedLength bytes from wDescriptorLength."
            }
        )
    }

    private fun controlGetReportDescriptor(
        connection: UsbDeviceConnection,
        interfaceId: Int,
        buffer: ByteArray
    ): Int {
        val requestType = USB_DIR_IN or USB_TYPE_STANDARD or USB_RECIP_INTERFACE
        val value = (HID_DESC_TYPE_REPORT shl 8) or 0x00
        return connection.controlTransfer(
            requestType,
            REQ_GET_DESCRIPTOR,
            value,
            interfaceId,
            buffer,
            buffer.size,
            CONTROL_TIMEOUT_MS
        )
    }

    private data class GlobalState(
        var usagePage: Int = 0,
        var reportSize: Int = 0,
        var reportCount: Int = 0,
        var reportId: Int = 0
    )

    private data class LocalUsage(
        val extendedUsagePage: Int?,
        val usageId: Int
    )

    private data class LocalState(
        val usages: MutableList<LocalUsage> = mutableListOf(),
        var usageMin: LocalUsage? = null,
        var usageMax: LocalUsage? = null
    ) {
        fun clear() {
            usages.clear()
            usageMin = null
            usageMax = null
        }
    }

    private class MutableCollectionBuilder(
        val collectionType: Int,
        val usagePage: Int,
        val usage: Int
    ) {
        val children = mutableListOf<MutableCollectionBuilder>()
        val fields = mutableListOf<HidReportField>()

        fun build(): HidCollectionNode = HidCollectionNode(
            collectionType = collectionType,
            usagePage = usagePage,
            usage = usage,
            children = children.map { it.build() },
            reports = summarizeFields(fields)
        )
    }

    fun parseReportDescriptor(bytes: ByteArray): HidParsedDescriptor {
        val warnings = mutableListOf<String>()
        var global = GlobalState()
        val globalStack = ArrayDeque<GlobalState>()
        val local = LocalState()

        val rootCollections = mutableListOf<MutableCollectionBuilder>()
        val collectionStack = ArrayDeque<MutableCollectionBuilder>()
        val allFields = mutableListOf<HidReportField>()

        var offset = 0
        while (offset < bytes.size) {
            val prefix = bytes[offset].toInt() and 0xFF
            offset++

            // Long item (HID 1.11 Section 6.2.2.3)
            if (prefix == 0xFE) {
                if (offset + 1 >= bytes.size) {
                    warnings.add("Truncated HID long item at byte ${offset - 1}.")
                    break
                }
                val dataSize = bytes[offset].toInt() and 0xFF
                // bytes[offset + 1] is bLongItemTag
                offset += 2
                if (offset + dataSize > bytes.size) {
                    warnings.add("Truncated HID long item payload at byte $offset (expected $dataSize bytes).")
                    break
                }
                offset += dataSize
                continue
            }

            // Short item (HID 1.11 Section 6.2.2.2)
            val bSizeCode = prefix and 0x03
            val bType = (prefix ushr 2) and 0x03
            val bTag = (prefix ushr 4) and 0x0F
            val dataLen = when (bSizeCode) {
                0 -> 0
                1 -> 1
                2 -> 2
                3 -> 4
                else -> 0
            }

            if (offset + dataLen > bytes.size) {
                warnings.add("Truncated HID short item at byte ${offset - 1} (needed $dataLen bytes).")
                break
            }

            val rawUnsigned = readUnsignedLittleEndianLong(bytes, offset, dataLen)
            val value = rawUnsigned.toInt()
            offset += dataLen

            when (bType) {
                0 -> { // Main item
                    when (bTag) {
                        0x08 -> { // Input
                            val field = createField(HidReportType.INPUT, global, local, value)
                            allFields.add(field)
                            collectionStack.lastOrNull()?.fields?.add(field)
                        }
                        0x09 -> { // Output
                            val field = createField(HidReportType.OUTPUT, global, local, value)
                            allFields.add(field)
                            collectionStack.lastOrNull()?.fields?.add(field)
                        }
                        0x0B -> { // Feature
                            val field = createField(HidReportType.FEATURE, global, local, value)
                            allFields.add(field)
                            collectionStack.lastOrNull()?.fields?.add(field)
                        }
                        0x0A -> { // Collection
                            val primary = local.usages.firstOrNull() ?: local.usageMin
                            val node = MutableCollectionBuilder(
                                collectionType = value,
                                usagePage = primary?.extendedUsagePage ?: global.usagePage,
                                usage = primary?.usageId ?: 0
                            )
                            val parent = collectionStack.lastOrNull()
                            if (parent != null) {
                                parent.children.add(node)
                            } else {
                                rootCollections.add(node)
                            }
                            collectionStack.addLast(node)
                        }
                        0x0C -> { // End Collection
                            if (collectionStack.isNotEmpty()) {
                                collectionStack.removeLast()
                            } else {
                                warnings.add("Unmatched End Collection at byte $offset.")
                            }
                        }
                    }
                    local.clear()
                }
                1 -> { // Global item
                    when (bTag) {
                        0x00 -> global.usagePage = (rawUnsigned and 0xFFFFL).toInt()
                        0x07 -> { // Report Size
                            if (rawUnsigned > MAX_REPORT_SIZE_BITS) {
                                warnings.add("Excessive Report Size ($rawUnsigned bits) at byte $offset; clamped to $MAX_REPORT_SIZE_BITS.")
                                global.reportSize = MAX_REPORT_SIZE_BITS.toInt()
                            } else {
                                global.reportSize = rawUnsigned.toInt()
                            }
                        }
                        0x08 -> global.reportId = (rawUnsigned and 0xFFL).toInt()
                        0x09 -> { // Report Count
                            if (rawUnsigned > MAX_REPORT_COUNT) {
                                warnings.add("Excessive Report Count ($rawUnsigned) at byte $offset; clamped to $MAX_REPORT_COUNT.")
                                global.reportCount = MAX_REPORT_COUNT.toInt()
                            } else {
                                global.reportCount = rawUnsigned.toInt()
                            }
                        }
                        0x0A -> globalStack.addLast(global.copy()) // Push
                        0x0B -> { // Pop
                            if (globalStack.isNotEmpty()) {
                                global = globalStack.removeLast()
                            } else {
                                warnings.add("Unmatched Global Pop at byte $offset.")
                            }
                        }
                    }
                }
                2 -> { // Local item
                    when (bTag) {
                        0x00 -> local.usages.add(decodeLocalUsage(rawUnsigned, dataLen))
                        0x01 -> local.usageMin = decodeLocalUsage(rawUnsigned, dataLen)
                        0x02 -> local.usageMax = decodeLocalUsage(rawUnsigned, dataLen)
                    }
                }
                else -> {
                    warnings.add("Reserved HID item type $bType at byte ${offset - dataLen - 1}.")
                }
            }
        }

        if (collectionStack.isNotEmpty()) {
            warnings.add("${collectionStack.size} unclosed HID Collection(s) at end of descriptor.")
        }

        return HidParsedDescriptor(
            rawBytes = bytes,
            collections = rootCollections.map { it.build() },
            reportSummaries = summarizeFields(allFields),
            warnings = warnings
        )
    }

    private fun decodeLocalUsage(rawUnsigned: Long, dataLen: Int): LocalUsage {
        return if (dataLen == 4) {
            val upperPage = ((rawUnsigned ushr 16) and 0xFFFFL).toInt()
            val usageId = (rawUnsigned and 0xFFFFL).toInt()
            LocalUsage(
                extendedUsagePage = if (upperPage != 0) upperPage else null,
                usageId = usageId
            )
        } else {
            LocalUsage(
                extendedUsagePage = null,
                usageId = (rawUnsigned and 0xFFFFL).toInt()
            )
        }
    }

    private fun createField(
        type: HidReportType,
        global: GlobalState,
        local: LocalState,
        flags: Int
    ): HidReportField {
        val effectiveUsagePage = local.usages.firstOrNull()?.extendedUsagePage
            ?: local.usageMin?.extendedUsagePage
            ?: global.usagePage
        return HidReportField(
            reportType = type,
            reportId = global.reportId,
            usagePage = effectiveUsagePage,
            usages = local.usages.map { it.usageId },
            usageMin = local.usageMin?.usageId,
            usageMax = local.usageMax?.usageId,
            reportSizeBits = global.reportSize,
            reportCount = global.reportCount,
            flags = flags
        )
    }

    private fun readUnsignedLittleEndianLong(bytes: ByteArray, offset: Int, len: Int): Long {
        var result = 0L
        for (i in 0 until len) {
            result = result or ((bytes[offset + i].toLong() and 0xFFL) shl (8 * i))
        }
        return result
    }

    private fun summarizeFields(fields: List<HidReportField>): List<HidReportSummary> {
        return fields
            .groupBy { it.reportType to it.reportId }
            .entries
            .sortedWith(compareBy({ it.key.first.ordinal }, { it.key.second }))
            .map { (key, groupFields) ->
                HidReportSummary(
                    reportType = key.first,
                    reportId = key.second,
                    totalBits = groupFields.sumOf { it.totalBits },
                    fields = groupFields
                )
            }
    }
}
