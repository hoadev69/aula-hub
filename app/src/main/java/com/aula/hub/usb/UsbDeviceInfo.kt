package com.aula.hub.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice

data class UsbDeviceInfo(
    val deviceName: String,
    val deviceId: Int,
    val vendorId: Int,
    val productId: Int,
    val manufacturerName: String?,
    val productName: String?,
    val deviceClass: Int,
    val deviceSubclass: Int,
    val deviceProtocol: Int,
    val hasPermission: Boolean,
    val interfaces: List<UsbInterfaceInfo>,
    val hidInspections: Map<UsbInterfaceKey, HidInterfaceInspection> = emptyMap()
) {
    val vidHex: String
        get() = "0x%04X".format(vendorId)

    val pidHex: String
        get() = "0x%04X".format(productId)

    val displayTitle: String
        get() = productName?.takeIf { it.isNotBlank() } ?: "USB Device $vidHex:$pidHex"

    val classLabel: String
        get() = when (deviceClass) {
            UsbConstants.USB_CLASS_PER_INTERFACE -> "Per-Interface (0x00)"
            UsbConstants.USB_CLASS_HID -> "HID (0x03)"
            UsbConstants.USB_CLASS_HUB -> "Hub (0x09)"
            UsbConstants.USB_CLASS_MISC -> "Miscellaneous (0xEF)"
            UsbConstants.USB_CLASS_VENDOR_SPEC -> "Vendor Specific (0xFF)"
            else -> "0x%02X".format(deviceClass)
        }

    val hasHidInterface: Boolean
        get() = interfaces.any { it.isHid }

    companion object {
        fun from(
            device: UsbDevice,
            hasPermission: Boolean,
            existingInspections: Map<UsbInterfaceKey, HidInterfaceInspection> = emptyMap()
        ): UsbDeviceInfo {
            val intfs = (0 until device.interfaceCount).map { idx ->
                UsbInterfaceInfo.from(device.getInterface(idx))
            }
            return UsbDeviceInfo(
                deviceName = device.deviceName,
                deviceId = device.deviceId,
                vendorId = device.vendorId,
                productId = device.productId,
                manufacturerName = device.manufacturerName,
                productName = device.productName,
                deviceClass = device.deviceClass,
                deviceSubclass = device.deviceSubclass,
                deviceProtocol = device.deviceProtocol,
                hasPermission = hasPermission,
                interfaces = intfs,
                hidInspections = existingInspections
            )
        }
    }
}
