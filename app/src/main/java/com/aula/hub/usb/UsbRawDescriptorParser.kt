package com.aula.hub.usb

data class HidSubordinateDescriptor(
    val descriptorType: Int,
    val descriptorLength: Int
)

data class HidClassDescriptorInfo(
    val configurationValue: Int,
    val interfaceNumber: Int,
    val alternateSetting: Int,
    val interfaceSubclass: Int,
    val interfaceProtocol: Int,
    val bcdHid: Int,
    val countryCode: Int,
    val numDescriptors: Int,
    val subordinateDescriptors: List<HidSubordinateDescriptor>
) {
    val bcdHidFormatted: String
        get() {
            val major = (bcdHid ushr 8) and 0xFF
            val minor = bcdHid and 0xFF
            return "%d.%02x".format(major, minor)
        }

    val reportDescriptorLength: Int?
        get() = subordinateDescriptors.firstOrNull { it.descriptorType == 0x22 }?.descriptorLength
}

data class UsbRawDescriptorParseResult(
    val isAvailable: Boolean,
    val isComplete: Boolean,
    val configurationCount: Int,
    val interfaceCount: Int,
    val endpointCount: Int,
    val hidDescriptors: List<HidClassDescriptorInfo>,
    val unknownDescriptorTypes: List<Int>,
    val warnings: List<String>
) {
    fun findHidDescriptor(interfaceNumber: Int, alternateSetting: Int): HidClassDescriptorInfo? =
        hidDescriptors.firstOrNull {
            it.interfaceNumber == interfaceNumber && it.alternateSetting == alternateSetting
        }
}

/**
 * Safely parses raw USB descriptor byte streams (from UsbDeviceConnection.getRawDescriptors())
 * using descriptor bLength and bDescriptorType fields with strict bounds validation.
 */
object UsbRawDescriptorParser {

    private const val DESC_TYPE_DEVICE = 0x01
    private const val DESC_TYPE_CONFIGURATION = 0x02
    private const val DESC_TYPE_INTERFACE = 0x04
    private const val DESC_TYPE_ENDPOINT = 0x05
    private const val DESC_TYPE_HID = 0x21
    private const val DESC_CLASS_HID = 0x03

    private const val MIN_CONFIG_DESC_LEN = 9
    private const val MIN_INTERFACE_DESC_LEN = 9
    private const val MIN_ENDPOINT_DESC_LEN = 7
    private const val MIN_HID_DESC_LEN = 6

    private data class InterfaceContext(
        val configurationValue: Int,
        val interfaceNumber: Int,
        val alternateSetting: Int,
        val interfaceClass: Int,
        val interfaceSubclass: Int,
        val interfaceProtocol: Int
    )

    fun parse(rawDescriptors: ByteArray?): UsbRawDescriptorParseResult {
        if (rawDescriptors == null || rawDescriptors.isEmpty()) {
            return UsbRawDescriptorParseResult(
                isAvailable = false,
                isComplete = false,
                configurationCount = 0,
                interfaceCount = 0,
                endpointCount = 0,
                hidDescriptors = emptyList(),
                unknownDescriptorTypes = emptyList(),
                warnings = listOf("Raw USB descriptors are null or empty.")
            )
        }

        val warnings = mutableListOf<String>()
        val hidDescriptors = mutableListOf<HidClassDescriptorInfo>()
        val unknownTypes = mutableListOf<Int>()

        var configCount = 0
        var interfaceCount = 0
        var endpointCount = 0
        var isComplete = true

        var currentConfigValue = 0
        var currentInterface: InterfaceContext? = null
        var activeConfigValue: Int? = null
        var activeConfigExpectedEnd: Int? = null

        var offset = 0
        while (offset < rawDescriptors.size) {
            if (offset + 2 > rawDescriptors.size) {
                warnings.add("Truncated descriptor header at offset $offset (remaining=${rawDescriptors.size - offset}).")
                isComplete = false
                break
            }

            val bLength = rawDescriptors[offset].toInt() and 0xFF
            val bDescriptorType = rawDescriptors[offset + 1].toInt() and 0xFF

            if (bLength < 2) {
                warnings.add("Invalid descriptor bLength=$bLength at offset $offset (must be >= 2).")
                isComplete = false
                break
            }

            if (offset + bLength > rawDescriptors.size) {
                warnings.add(
                    "Truncated descriptor type=0x%02X at offset $offset (bLength=$bLength, remaining=${rawDescriptors.size - offset})."
                        .format(bDescriptorType)
                )
                isComplete = false
                break
            }

            when (bDescriptorType) {
                DESC_TYPE_DEVICE -> {
                    // Device descriptor; no configuration/interface state change needed.
                }

                DESC_TYPE_CONFIGURATION -> {
                    if (activeConfigExpectedEnd != null && offset != activeConfigExpectedEnd) {
                        warnings.add(
                            "Configuration ${activeConfigValue ?: currentConfigValue} ended at offset $offset, expected $activeConfigExpectedEnd."
                        )
                        isComplete = false
                    }
                    configCount++
                    currentInterface = null
                    if (bLength < MIN_CONFIG_DESC_LEN) {
                        warnings.add("Configuration descriptor at offset $offset too short (bLength=$bLength < $MIN_CONFIG_DESC_LEN).")
                        isComplete = false
                        activeConfigExpectedEnd = null
                        activeConfigValue = null
                    } else {
                        val wTotalLength = readUInt16LE(rawDescriptors, offset + 2)
                        currentConfigValue = rawDescriptors[offset + 5].toInt() and 0xFF
                        activeConfigValue = currentConfigValue
                        if (wTotalLength < bLength) {
                            warnings.add(
                                "Configuration $currentConfigValue wTotalLength=$wTotalLength is smaller than bLength=$bLength."
                            )
                            isComplete = false
                            activeConfigExpectedEnd = null
                        } else {
                            activeConfigExpectedEnd = offset + wTotalLength
                            if (offset + wTotalLength > rawDescriptors.size) {
                                warnings.add(
                                    "Configuration $currentConfigValue wTotalLength=$wTotalLength exceeds available bytes (${rawDescriptors.size - offset})."
                                )
                                isComplete = false
                            }
                        }
                    }
                }

                DESC_TYPE_INTERFACE -> {
                    interfaceCount++
                    if (bLength < MIN_INTERFACE_DESC_LEN) {
                        warnings.add("Interface descriptor at offset $offset too short (bLength=$bLength < $MIN_INTERFACE_DESC_LEN).")
                        currentInterface = null
                        isComplete = false
                    } else {
                        currentInterface = InterfaceContext(
                            configurationValue = currentConfigValue,
                            interfaceNumber = rawDescriptors[offset + 2].toInt() and 0xFF,
                            alternateSetting = rawDescriptors[offset + 3].toInt() and 0xFF,
                            interfaceClass = rawDescriptors[offset + 5].toInt() and 0xFF,
                            interfaceSubclass = rawDescriptors[offset + 6].toInt() and 0xFF,
                            interfaceProtocol = rawDescriptors[offset + 7].toInt() and 0xFF
                        )
                    }
                }

                DESC_TYPE_HID -> {
                    val intf = currentInterface
                    if (intf == null) {
                        warnings.add("HID class descriptor (0x21) at offset $offset appeared without a preceding Interface descriptor.")
                        isComplete = false
                    } else if (intf.interfaceClass != DESC_CLASS_HID) {
                        warnings.add(
                            "HID class descriptor (0x21) at offset $offset appeared under non-HID interface #${intf.interfaceNumber} " +
                                "(class=0x%02X); ignoring malformed association.".format(intf.interfaceClass)
                        )
                        isComplete = false
                    } else if (bLength < MIN_HID_DESC_LEN) {
                        warnings.add("HID class descriptor at offset $offset too short (bLength=$bLength < $MIN_HID_DESC_LEN).")
                        isComplete = false
                    } else {
                        val bcdHid = readUInt16LE(rawDescriptors, offset + 2)
                        val countryCode = rawDescriptors[offset + 4].toInt() and 0xFF
                        val numDescriptors = rawDescriptors[offset + 5].toInt() and 0xFF

                        val subordinates = mutableListOf<HidSubordinateDescriptor>()
                        val availableSubBytes = bLength - MIN_HID_DESC_LEN
                        val maxEntriesByLen = availableSubBytes / 3
                        if (numDescriptors > maxEntriesByLen) {
                            warnings.add(
                                "HID descriptor on interface #${intf.interfaceNumber} (alt ${intf.alternateSetting}) " +
                                    "declares bNumDescriptors=$numDescriptors, but bLength=$bLength only holds $maxEntriesByLen."
                            )
                            isComplete = false
                        }

                        val entriesToRead = minOf(numDescriptors, maxEntriesByLen)
                        for (i in 0 until entriesToRead) {
                            val subOffset = offset + MIN_HID_DESC_LEN + (i * 3)
                            val subType = rawDescriptors[subOffset].toInt() and 0xFF
                            val subLen = readUInt16LE(rawDescriptors, subOffset + 1)
                            subordinates.add(
                                HidSubordinateDescriptor(
                                    descriptorType = subType,
                                    descriptorLength = subLen
                                )
                            )
                        }

                        hidDescriptors.add(
                            HidClassDescriptorInfo(
                                configurationValue = intf.configurationValue,
                                interfaceNumber = intf.interfaceNumber,
                                alternateSetting = intf.alternateSetting,
                                interfaceSubclass = intf.interfaceSubclass,
                                interfaceProtocol = intf.interfaceProtocol,
                                bcdHid = bcdHid,
                                countryCode = countryCode,
                                numDescriptors = numDescriptors,
                                subordinateDescriptors = subordinates
                            )
                        )
                    }
                }

                DESC_TYPE_ENDPOINT -> {
                    endpointCount++
                    if (bLength < MIN_ENDPOINT_DESC_LEN) {
                        warnings.add("Endpoint descriptor at offset $offset too short (bLength=$bLength < $MIN_ENDPOINT_DESC_LEN).")
                        isComplete = false
                    }
                }

                else -> {
                    if (bDescriptorType !in unknownTypes) {
                        unknownTypes.add(bDescriptorType)
                    }
                }
            }

            offset += bLength
        }

        if (activeConfigExpectedEnd != null && offset != activeConfigExpectedEnd) {
            warnings.add(
                "Configuration ${activeConfigValue ?: currentConfigValue} ended at offset $offset, expected $activeConfigExpectedEnd."
            )
            isComplete = false
        }

        return UsbRawDescriptorParseResult(
            isAvailable = true,
            isComplete = isComplete,
            configurationCount = configCount,
            interfaceCount = interfaceCount,
            endpointCount = endpointCount,
            hidDescriptors = hidDescriptors,
            unknownDescriptorTypes = unknownTypes,
            warnings = warnings
        )
    }

    private fun readUInt16LE(bytes: ByteArray, offset: Int): Int {
        val lo = bytes[offset].toInt() and 0xFF
        val hi = bytes[offset + 1].toInt() and 0xFF
        return lo or (hi shl 8)
    }
}
