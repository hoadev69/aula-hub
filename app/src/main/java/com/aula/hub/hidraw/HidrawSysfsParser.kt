package com.aula.hub.hidraw

import java.io.File

data class HidrawUeventData(
    val busType: Int,
    val vendorId: Int,
    val productId: Int,
    val hidName: String,
    val hidPhys: String
)

object HidrawSysfsParser {

    fun parseUevent(content: String): HidrawUeventData? {
        var busType = 0
        var vendorId = 0
        var productId = 0
        var hidName = ""
        var hidPhys = ""
        var hasHidId = false

        content.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            val eqIdx = line.indexOf('=')
            if (eqIdx <= 0) return@forEach
            val key = line.substring(0, eqIdx)
            val value = line.substring(eqIdx + 1)

            when (key) {
                "HID_ID" -> {
                    val parts = value.split(':')
                    if (parts.size == 3) {
                        busType = parts[0].toIntOrNull(16) ?: 0
                        vendorId = parts[1].toIntOrNull(16) ?: 0
                        productId = parts[2].toIntOrNull(16) ?: 0
                        hasHidId = true
                    }
                }
                "HID_NAME" -> hidName = value
                "HID_PHYS" -> hidPhys = value
            }
        }

        if (!hasHidId) return null
        return HidrawUeventData(
            busType = busType,
            vendorId = vendorId,
            productId = productId,
            hidName = hidName,
            hidPhys = hidPhys
        )
    }

    fun parseInterfaceNumber(rawHex: String?): Int? {
        val trimmed = rawHex?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return trimmed.toIntOrNull(16)
    }

    /**
     * Builds a stable logical device identifier independent of transient /dev/hidrawN numbering.
     * Uses HID_PHYS when present, or the parent sysfs device directory (excluding /hidraw/hidrawN)
     * so two identical VID/PID devices on different ports never collide.
     */
    fun buildLogicalDeviceId(
        vendorId: Int,
        productId: Int,
        interfaceNumber: Int?,
        hidPhys: String,
        sysfsPath: String
    ): String {
        val ifPart = interfaceNumber?.toString() ?: "unknown"
        val stableLocation = hidPhys.trim().ifEmpty {
            sysfsPath.substringBeforeLast("/hidraw/", missingDelimiterValue = sysfsPath).trim()
        }
        val locHash = stableLocation.hashCode().toUInt().toString(16)
        return "hidraw:%04X:%04X:if%s:%s".format(vendorId, productId, ifPart, locHash)
    }

    fun matchKnownProfileLabel(
        vendorId: Int,
        productId: Int,
        interfaceNumber: Int?,
        descriptor: HidParsedDescriptor?
    ): String? {
        return when {
            vendorId == 0x320F && productId == 0x22BA -> when (interfaceNumber) {
                0 -> "AULA V9 Pro+ (Mouse)"
                1 -> "AULA V9 Pro+ (Keyboard + Vendor Reports)"
                2 -> "AULA V9 Pro+ (Vendor-Defined Reports)"
                else -> "AULA V9 Pro+ (Interface ${interfaceNumber ?: "?"})"
            }
            vendorId == 0x05AC && productId == 0x024F -> when (interfaceNumber) {
                0 -> "AULA S75 Pro 2.4G Dongle (Keyboard)"
                1 -> "AULA S75 Pro 2.4G Dongle (Mouse)"
                2 -> "AULA S75 Pro 2.4G Dongle (Consumer/Keyboard/System)"
                3 -> {
                    val hasFf60 = descriptor?.collections?.any {
                        it.usagePage == 0xFF60 && it.usage == 0x0061
                    } == true
                    if (hasFf60) "AULA S75 Pro 2.4G Dongle (Config 0xFF60)" else "AULA S75 Pro 2.4G Dongle"
                }
                4 -> "AULA S75 Pro 2.4G Dongle (Vendor-Defined)"
                else -> {
                    val hasFf59 = descriptor?.collections?.any { it.usagePage == 0xFF59 } == true
                    if (hasFf59) "AULA S75 Pro 2.4G Dongle (Vendor 0xFF59)" else "AULA S75 Pro 2.4G Dongle"
                }
            }
            vendorId == 0x0C45 && productId == 0x800A -> {
                val hasFf13Feature = descriptor?.collections?.any {
                    it.usagePage == 0xFF13 && it.usage == 0x0001
                } == true && descriptor.expectedReportBytes(HidReportType.FEATURE, 0) == 64
                val hasFf68Screen = descriptor?.collections?.any {
                    it.usagePage == 0xFF68 && it.usage == 0x0061
                } == true
                when {
                    hasFf13Feature -> "AULA S75 Pro USB (Config 0xFF13)"
                    hasFf68Screen -> "AULA S75 Pro USB (Screen 0xFF68)"
                    interfaceNumber == 0 -> "AULA S75 Pro USB (Keyboard)"
                    interfaceNumber == 1 -> "AULA S75 Pro USB (Consumer/NKRO/Mouse)"
                    else -> "AULA S75 Pro USB"
                }
            }
            else -> null
        }
    }

    /**
     * Walks up sysfs from a hidraw `device` directory to locate the nearest USB device node
     * (identified by `idVendor` + `idProduct`) and reads its `product` string.
     */
    fun findUsbProductName(hidrawDeviceDir: File): String {
        var current: File? = runCatching { hidrawDeviceDir.canonicalFile }.getOrNull()
        repeat(6) {
            if (current == null) return ""
            val hasVidPid = File(current, "idVendor").isFile && File(current, "idProduct").isFile
            if (hasVidPid) {
                val productFile = File(current, "product")
                if (!productFile.isFile) return ""
                return runCatching { productFile.readText().trim() }.getOrElse { "" }
            }
            current = current?.parentFile
        }
        return ""
    }
}
