package com.aula.hub.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbEndpoint

data class UsbEndpointInfo(
    val address: Int,
    val direction: Int,
    val type: Int,
    val maxPacketSize: Int,
    val interval: Int
) {
    val addressHex: String
        get() = "0x%02X".format(address)

    val directionLabel: String
        get() = when (direction) {
            UsbConstants.USB_DIR_IN -> "IN (Device -> Host)"
            UsbConstants.USB_DIR_OUT -> "OUT (Host -> Device)"
            else -> "UNKNOWN ($direction)"
        }

    val typeLabel: String
        get() = when (type) {
            UsbConstants.USB_ENDPOINT_XFER_CONTROL -> "CONTROL"
            UsbConstants.USB_ENDPOINT_XFER_ISOC -> "ISOCHRONOUS"
            UsbConstants.USB_ENDPOINT_XFER_BULK -> "BULK"
            UsbConstants.USB_ENDPOINT_XFER_INT -> "INTERRUPT"
            else -> "UNKNOWN ($type)"
        }

    companion object {
        fun from(endpoint: UsbEndpoint): UsbEndpointInfo = UsbEndpointInfo(
            address = endpoint.address,
            direction = endpoint.direction,
            type = endpoint.type,
            maxPacketSize = endpoint.maxPacketSize,
            interval = endpoint.interval
        )
    }
}
