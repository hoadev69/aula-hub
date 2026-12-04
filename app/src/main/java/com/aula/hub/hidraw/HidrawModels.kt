package com.aula.hub.hidraw

data class HidrawDeviceInfo(
    val deviceId: String,
    val nodeName: String,
    val nodePath: String,
    val busType: Int,
    val vendorId: Int,
    val productId: Int,
    val hidName: String,
    val usbProductName: String = "",
    val hidPhys: String,
    val interfaceNumber: Int?,
    val sysfsPath: String,
    val isOpened: Boolean = false,
    val parsedDescriptor: HidParsedDescriptor? = null,
    val descriptorError: String? = null,
    val matchedProfileLabel: String? = null
) {
    val vidHex: String
        get() = "0x%04X".format(vendorId)

    val pidHex: String
        get() = "0x%04X".format(productId)

    val busTypeLabel: String
        get() = when (busType) {
            0x03 -> "USB"
            0x05 -> "Bluetooth"
            0x18 -> "I2C"
            0x06 -> "Virtual"
            else -> "0x%04X".format(busType)
        }

    val displayTitle: String
        get() = hidName.takeIf { it.isNotBlank() } ?: "HIDRAW $vidHex:$pidHex ($nodeName)"
}

data class HidInputReportEvent(
    val deviceId: String,
    val reportId: Int,
    val data: ByteArray,
    val timestampMs: Long = System.currentTimeMillis()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HidInputReportEvent) return false
        return deviceId == other.deviceId &&
            reportId == other.reportId &&
            timestampMs == other.timestampMs &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = deviceId.hashCode()
        result = 31 * result + reportId
        result = 31 * result + data.contentHashCode()
        result = 31 * result + timestampMs.hashCode()
        return result
    }
}

enum class RootDaemonState {
    DISCONNECTED,
    STARTING,
    CONNECTED,
    ROOT_BINARY_NOT_FOUND,
    ROOT_TIMEOUT,
    ROOT_DENIED,
    ERROR
}
