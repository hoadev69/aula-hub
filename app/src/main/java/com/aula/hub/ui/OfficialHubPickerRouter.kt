package com.aula.hub.ui

import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.s75pro.S75ProDeviceSelector

sealed interface OfficialHubPickerDecision {
    data class RouteToNativeS75Usb(val device: HidrawDeviceInfo) : OfficialHubPickerDecision
    data class PassThroughToWebHid(val device: HidrawDeviceInfo) : OfficialHubPickerDecision
}

/**
 * Routes a user-selected HIDRAW device from the Official Hub WebHID picker.
 * S75 Pro USB configuration interfaces (0x0C45:0x800A, 0xFF13:0x0001, 64B Feature)
 * are routed to the native [com.aula.hub.s75pro.S75ProUsbConnectionManager] flow,
 * while V9 Pro+ and all generic WebHID devices pass through unchanged.
 */
object OfficialHubPickerRouter {
    fun decide(device: HidrawDeviceInfo): OfficialHubPickerDecision =
        if (S75ProDeviceSelector.isUsbConfigCandidate(device)) {
            OfficialHubPickerDecision.RouteToNativeS75Usb(device)
        } else {
            OfficialHubPickerDecision.PassThroughToWebHid(device)
        }

    /**
     * Returns true when [device] uses a shared Sonix/dongle VID:PID that spans multiple AULA models
     * (e.g., S75 Pro, L99, F75 Max/S75 Max) and therefore must not be auto-authorized blindly
     * to hub.aulacn.com without explicit user selection.
     */
    fun isSharedModelAmbiguousVidPid(device: HidrawDeviceInfo): Boolean =
        (device.vendorId == S75ProDeviceSelector.DONGLE_VID && device.productId == S75ProDeviceSelector.DONGLE_PID) ||
            (device.vendorId == S75ProDeviceSelector.DONGLE_ALT_VID && device.productId == S75ProDeviceSelector.DONGLE_ALT_PID) ||
            (device.vendorId == S75ProDeviceSelector.USB_VID && device.productId == S75ProDeviceSelector.USB_PID)
}
