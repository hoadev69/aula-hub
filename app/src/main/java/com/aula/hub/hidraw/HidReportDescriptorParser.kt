package com.aula.hub.hidraw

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

    fun usesNumberedReports(type: HidReportType): Boolean =
        reportSummaries.any { it.reportType == type && it.reportId != 0 }

    fun expectedReportBytes(type: HidReportType, reportId: Int): Int? =
        reportSummaries.firstOrNull { it.reportType == type && it.reportId == reportId }
            ?.totalBytes
            ?.toInt()

    fun maxReportBytes(type: HidReportType): Int =
        reportSummaries.filter { it.reportType == type }
            .maxOfOrNull { it.totalBytes.toInt() } ?: 64

    fun hasReportId(type: HidReportType, reportId: Int): Boolean =
        reportSummaries.any { it.reportType == type && it.reportId == reportId }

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

/**
 * Parses USB/HID Report Descriptors according to USB HID 1.11 specification.
 * Pure Kotlin implementation with zero USB Host dependencies.
 */
object HidReportDescriptorParser {

    private const val MAX_REPORT_SIZE_BITS = 65536L
    private const val MAX_REPORT_COUNT = 65536L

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

    fun parse(bytes: ByteArray): HidParsedDescriptor {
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

            if (prefix == 0xFE) {
                if (offset + 1 >= bytes.size) {
                    warnings.add("Truncated HID long item at byte ${offset - 1}.")
                    break
                }
                val dataSize = bytes[offset].toInt() and 0xFF
                offset += 2
                if (offset + dataSize > bytes.size) {
                    warnings.add("Truncated HID long item payload at byte $offset (expected $dataSize bytes).")
                    break
                }
                offset += dataSize
                continue
            }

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
                        0x08 -> {
                            val field = createField(HidReportType.INPUT, global, local, value)
                            allFields.add(field)
                            collectionStack.lastOrNull()?.fields?.add(field)
                        }
                        0x09 -> {
                            val field = createField(HidReportType.OUTPUT, global, local, value)
                            allFields.add(field)
                            collectionStack.lastOrNull()?.fields?.add(field)
                        }
                        0x0B -> {
                            val field = createField(HidReportType.FEATURE, global, local, value)
                            allFields.add(field)
                            collectionStack.lastOrNull()?.fields?.add(field)
                        }
                        0x0A -> {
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
                        0x0C -> {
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
                        0x07 -> {
                            if (rawUnsigned > MAX_REPORT_SIZE_BITS) {
                                warnings.add("Excessive Report Size ($rawUnsigned bits) at byte $offset; clamped to $MAX_REPORT_SIZE_BITS.")
                                global.reportSize = MAX_REPORT_SIZE_BITS.toInt()
                            } else {
                                global.reportSize = rawUnsigned.toInt()
                            }
                        }
                        0x08 -> global.reportId = (rawUnsigned and 0xFFL).toInt()
                        0x09 -> {
                            if (rawUnsigned > MAX_REPORT_COUNT) {
                                warnings.add("Excessive Report Count ($rawUnsigned) at byte $offset; clamped to $MAX_REPORT_COUNT.")
                                global.reportCount = MAX_REPORT_COUNT.toInt()
                            } else {
                                global.reportCount = rawUnsigned.toInt()
                            }
                        }
                        0x0A -> globalStack.addLast(global.copy())
                        0x0B -> {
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
