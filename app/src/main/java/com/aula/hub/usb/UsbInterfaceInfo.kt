package com.aula.hub.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbInterface

data class UsbInterfaceKey(
    val interfaceNumber: Int,
    val alternateSetting: Int
)

data class UsbInterfaceInfo(
    val id: Int,
    val alternateSetting: Int,
    val name: String?,
    val interfaceClass: Int,
    val interfaceSubclass: Int,
    val interfaceProtocol: Int,
    val endpoints: List<UsbEndpointInfo>
) {
    val key: UsbInterfaceKey
        get() = UsbInterfaceKey(interfaceNumber = id, alternateSetting = alternateSetting)

    val isHid: Boolean
        get() = interfaceClass == UsbConstants.USB_CLASS_HID

    val hidClassificationLabel: String?
        get() = if (!isHid) {
            null
        } else {
            when {
                interfaceSubclass == 1 && interfaceProtocol == 1 -> "Boot Keyboard"
                interfaceSubclass == 1 && interfaceProtocol == 2 -> "Boot Mouse"
                interfaceSubclass == 1 -> "Boot HID (Protocol=$interfaceProtocol)"
                else -> "Non-Boot HID"
            }
        }

    val classLabel: String
        get() = when (interfaceClass) {
            UsbConstants.USB_CLASS_HID -> "HID (0x03)"
            UsbConstants.USB_CLASS_AUDIO -> "Audio (0x01)"
            UsbConstants.USB_CLASS_COMM -> "CDC (0x02)"
            UsbConstants.USB_CLASS_MASS_STORAGE -> "Mass Storage (0x08)"
            UsbConstants.USB_CLASS_HUB -> "Hub (0x09)"
            UsbConstants.USB_CLASS_VENDOR_SPEC -> "Vendor Specific (0xFF)"
            else -> "0x%02X".format(interfaceClass)
        }

    companion object {
        fun from(intf: UsbInterface): UsbInterfaceInfo {
            val eps = (0 until intf.endpointCount).map { idx ->
                UsbEndpointInfo.from(intf.getEndpoint(idx))
            }
            return UsbInterfaceInfo(
                id = intf.id,
                alternateSetting = intf.alternateSetting,
                name = intf.name,
                interfaceClass = intf.interfaceClass,
                interfaceSubclass = intf.interfaceSubclass,
                interfaceProtocol = intf.interfaceProtocol,
                endpoints = eps
            )
        }
    }
}
