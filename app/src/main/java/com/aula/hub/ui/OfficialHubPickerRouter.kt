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
}
