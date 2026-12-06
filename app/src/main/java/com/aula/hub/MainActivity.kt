package com.aula.hub

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.aula.hub.core.AppScreen
import com.aula.hub.hidraw.HidInputReportEvent
import com.aula.hub.hidraw.RootHidService
import com.aula.hub.s75pro.S75ProUsbConnectionManager
import com.aula.hub.ui.HidrawDeviceDetailScreen
import com.aula.hub.ui.HidrawInspectorScreen
import com.aula.hub.ui.OfficialHubScreen
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var rootHidService: RootHidService

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        rootHidService = RootHidService(applicationContext)

        setContent {
            val colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colorScheme) {
                AulaHubApp(rootHidService = rootHidService)
            }
        }
    }

    override fun onDestroy() {
        rootHidService.shutdown()
        super.onDestroy()
    }
}

@Composable
private fun AulaHubApp(rootHidService: RootHidService) {
    val context = LocalContext.current
    val devices by rootHidService.registry.devices.collectAsState()
    val statusMessage by rootHidService.registry.statusMessage.collectAsState()
    val s75UsbManager = remember(rootHidService) { S75ProUsbConnectionManager(rootHidService) }
    val s75UsbState by s75UsbManager.state.collectAsState()
    val scope = rememberCoroutineScope()

    var currentScreen by remember { mutableStateOf<AppScreen>(AppScreen.OfficialHub) }
    var recentInputReports by remember { mutableStateOf<List<HidInputReportEvent>>(emptyList()) }
    var lastFeatureResult by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        rootHidService.enumerateDevices()
    }

    LaunchedEffect(devices) {
        s75UsbManager.onDevicesUpdated(devices)
    }

    DisposableEffect(context, rootHidService) {
        var hotplugJob: Job? = null
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                if (action == UsbManager.ACTION_USB_DEVICE_ATTACHED ||
                    action == UsbManager.ACTION_USB_DEVICE_DETACHED
                ) {
                    hotplugJob?.cancel()
                    hotplugJob = scope.launch {
                        if (action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
                            // Allow kernel hidraw sysfs node and report_descriptor to settle.
                            delay(350L)
                        }
                        rootHidService.enumerateDevices()
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        onDispose {
            hotplugJob?.cancel()
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    val selectedDetailId = (currentScreen as? AppScreen.DeviceDetail)?.deviceId
    LaunchedEffect(selectedDetailId) {
        recentInputReports = emptyList()
        lastFeatureResult = null
        if (selectedDetailId != null) {
            rootHidService.observeInputReports(selectedDetailId).collect { evt ->
                recentInputReports = (listOf(evt) + recentInputReports).take(20)
            }
        }
    }

    when (val screen = currentScreen) {
        AppScreen.Home,
        AppScreen.OfficialHub -> {
            OfficialHubScreen(
                transport = rootHidService,
                s75UsbState = s75UsbState,
                onRouteS75UsbToNative = { selected ->
                    scope.launch {
                        val currentDevices = rootHidService.registry.devices.value
                        s75UsbManager.connectDevice(selected.deviceId, currentDevices)
                    }
                },
                onDisconnectS75Usb = {
                    scope.launch {
                        s75UsbManager.disconnect(rootHidService.registry.devices.value)
                    }
                },
                onOpenHidrawInspector = {
                    scope.launch { rootHidService.enumerateDevices() }
                    currentScreen = AppScreen.HidrawInspector
                }
            )
        }

        AppScreen.HidrawInspector -> {
            BackHandler {
                currentScreen = AppScreen.OfficialHub
            }
            HidrawInspectorScreen(
                devices = devices,
                statusMessage = statusMessage,
                onBack = { currentScreen = AppScreen.OfficialHub },
                onRefresh = {
                    scope.launch { rootHidService.enumerateDevices() }
                },
                onSelectDevice = { deviceId ->
                    currentScreen = AppScreen.DeviceDetail(deviceId)
                }
            )
        }

        is AppScreen.DeviceDetail -> {
            BackHandler {
                currentScreen = AppScreen.HidrawInspector
            }
            val device = devices.firstOrNull { it.deviceId == screen.deviceId }
            HidrawDeviceDetailScreen(
                device = device,
                transport = rootHidService,
                statusMessage = statusMessage,
                recentInputReports = recentInputReports,
                lastFeatureResult = lastFeatureResult,
                onBack = { currentScreen = AppScreen.HidrawInspector },
                onOpen = { deviceId ->
                    scope.launch { rootHidService.open(deviceId) }
                },
                onClose = { deviceId ->
                    scope.launch { rootHidService.close(deviceId) }
                },
                onReadFeatureReport = { deviceId, reportId ->
                    scope.launch {
                        lastFeatureResult = rootHidService.receiveFeatureReport(deviceId, reportId)
                            .fold(
                                onSuccess = { bytes ->
                                    val hex = bytes.joinToString(" ") { "%02X".format(it) }
                                    "Feature(0x%02X) [%dB]: %s".format(reportId, bytes.size, hex)
                                },
                                onFailure = { err ->
                                    "Error: ${err.message ?: err.javaClass.simpleName}"
                                }
                            )
                    }
                }
            )
        }
    }
}
