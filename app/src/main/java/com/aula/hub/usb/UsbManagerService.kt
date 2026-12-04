package com.aula.hub.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class UsbManagerService(
    private val context: Context,
    val registry: UsbDeviceRegistry = UsbDeviceRegistry()
) {
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
    private var isRegistered = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    val device = getUsbDeviceExtra(intent)
                    registry.setStatus("USB attached: ${device?.productName ?: device?.deviceName ?: "Unknown"}")
                    refreshDevices()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val device = getUsbDeviceExtra(intent)
                    registry.setStatus("USB detached: ${device?.productName ?: device?.deviceName ?: "Unknown"}")
                    refreshDevices()
                }
                ACTION_USB_PERMISSION -> {
                    val device = getUsbDeviceExtra(intent)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    val name = device?.productName ?: device?.deviceName ?: "Unknown device"
                    registry.setStatus(
                        if (granted) "USB permission granted for $name"
                        else "USB permission denied for $name"
                    )
                    refreshDevices()
                }
            }
        }
    }

    fun register() {
        if (isRegistered) return
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_USB_PERMISSION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(usbReceiver, filter)
        }
        isRegistered = true
        refreshDevices()
    }

    fun unregister() {
        if (!isRegistered) return
        runCatching { context.unregisterReceiver(usbReceiver) }
        isRegistered = false
    }

    fun isUsbHostSupported(): Boolean = usbManager != null

    fun refreshDevices() {
        val manager = usbManager
        if (manager == null) {
            registry.updateDevices(emptyList())
            registry.setStatus("Android UsbManager service is unavailable on this device.")
            return
        }

        val existingMap = registry.devices.value.associateBy { it.deviceName }
        val updated = manager.deviceList.values.map { usbDevice ->
            val hasPerm = manager.hasPermission(usbDevice)
            val prevInspections = if (hasPerm) {
                existingMap[usbDevice.deviceName]?.hidInspections ?: emptyMap()
            } else {
                emptyMap()
            }
            UsbDeviceInfo.from(
                device = usbDevice,
                hasPermission = hasPerm,
                existingInspections = prevInspections
            )
        }
        registry.updateDevices(updated)
    }

    fun requestPermission(deviceName: String) {
        val manager = usbManager ?: run {
            registry.setStatus("UsbManager unavailable.")
            return
        }
        val device = manager.deviceList[deviceName] ?: run {
            registry.setStatus("Device $deviceName is no longer connected.")
            refreshDevices()
            return
        }
        if (manager.hasPermission(device)) {
            registry.setStatus("Permission already granted for ${device.productName ?: device.deviceName}.")
            refreshDevices()
            return
        }

        val permissionIntent = Intent(ACTION_USB_PERMISSION).apply {
            setPackage(context.packageName)
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pendingIntent = PendingIntent.getBroadcast(context, device.deviceId, permissionIntent, flags)
        manager.requestPermission(device, pendingIntent)
    }

    suspend fun inspectHidDescriptors(deviceName: String) = withContext(Dispatchers.IO) {
        val manager = usbManager ?: run {
            registry.setStatus("UsbManager unavailable.")
            return@withContext
        }
        val device = manager.deviceList[deviceName] ?: run {
            registry.setStatus("Device $deviceName is not connected.")
            refreshDevices()
            return@withContext
        }
        if (!manager.hasPermission(device)) {
            registry.setStatus("USB permission is required before reading HID descriptors.")
            return@withContext
        }

        val connection = manager.openDevice(device)
        if (connection == null) {
            registry.setStatus("Failed to open UsbDeviceConnection for ${device.deviceName}.")
            return@withContext
        }

        val inspections = mutableMapOf<UsbInterfaceKey, HidInterfaceInspection>()
        try {
            val rawParseResult = UsbRawDescriptorParser.parse(connection.rawDescriptors)
            for (i in 0 until device.interfaceCount) {
                val intf = device.getInterface(i)
                if (intf.interfaceClass == android.hardware.usb.UsbConstants.USB_CLASS_HID) {
                    val key = UsbInterfaceKey(
                        interfaceNumber = intf.id,
                        alternateSetting = intf.alternateSetting
                    )
                    inspections[key] = HidDescriptorReader.readAndParse(
                        connection = connection,
                        usbInterface = intf,
                        rawDescriptorResult = rawParseResult
                    )
                }
            }
        } finally {
            connection.close()
        }

        registry.updateDeviceInspections(deviceName, inspections)
        if (inspections.isEmpty()) {
            registry.setStatus("No HID interfaces found on ${device.productName ?: device.deviceName}.")
        } else {
            registry.setStatus("Completed HID descriptor inspection (${inspections.size} HID interface(s)).")
        }
    }

    @Suppress("DEPRECATION")
    private fun getUsbDeviceExtra(intent: Intent): UsbDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
    }

    companion object {
        const val ACTION_USB_PERMISSION = "com.aula.hub.USB_PERMISSION"
    }
}
