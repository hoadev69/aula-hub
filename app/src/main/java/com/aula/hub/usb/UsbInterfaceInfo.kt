package com.aula.hub.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbInterface

data class UsbInterfaceInfo(
    val id: Int,
    val alternateSetting: Int,
    val name: String?,
    val interfaceClass: Int,
    val interfaceSubclass: Int,
    val interfaceProtocol: Int,
    val endpoints: List<UsbEndpointInfo>
) {
    val isHid: Boolean
        get() = interfaceClass == UsbConstants.USB_CLASS_HID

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
