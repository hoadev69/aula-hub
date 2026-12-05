package com.aula.hub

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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.aula.hub.core.AppDependencies
import com.aula.hub.core.AppScreen
import com.aula.hub.hidraw.HidInputReportEvent
import com.aula.hub.hidraw.RootDiagnostics
import com.aula.hub.hidraw.RootHidService
import com.aula.hub.s75pro.S75ProUsbConnectionManager
import com.aula.hub.ui.HidrawDeviceDetailScreen
import com.aula.hub.ui.HidrawInspectorScreen
import com.aula.hub.ui.HomeScreen
import com.aula.hub.ui.OfficialHubScreen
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
                AulaHubApp(
                    packageName = applicationContext.packageName,
                    rootHidService = rootHidService
                )
            }
        }
    }

    override fun onDestroy() {
        rootHidService.shutdown()
        super.onDestroy()
    }
}

@Composable
private fun AulaHubApp(
    packageName: String,
    rootHidService: RootHidService
) {
    val devices by rootHidService.registry.devices.collectAsState()
    val rootState by rootHidService.registry.rootState.collectAsState()
    val statusMessage by rootHidService.registry.statusMessage.collectAsState()
    val profileRegistry = remember { AppDependencies.profileRegistry }
    val s75UsbManager = remember(rootHidService) { S75ProUsbConnectionManager(rootHidService) }
    val s75UsbState by s75UsbManager.state.collectAsState()
    var currentScreen by remember { mutableStateOf<AppScreen>(AppScreen.Home) }
    var recentInputReports by remember { mutableStateOf<List<HidInputReportEvent>>(emptyList()) }
    var lastFeatureResult by remember { mutableStateOf<String?>(null) }
    var rootDiagnosticsText by remember { mutableStateOf<String?>(null) }
    var isRunningDiagnostics by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        rootHidService.enumerateDevices()
    }

    LaunchedEffect(devices) {
        s75UsbManager.onDevicesUpdated(devices)
    }

    BackHandler(enabled = currentScreen != AppScreen.Home) {
        currentScreen = when (currentScreen) {
            is AppScreen.DeviceDetail -> AppScreen.HidrawInspector
            else -> AppScreen.Home
        }
    }

    when (val screen = currentScreen) {
        AppScreen.Home -> {
            HomeScreen(
                devices = devices,
                rootState = rootState,
                statusMessage = statusMessage,
                rootDiagnosticsReport = rootDiagnosticsText,
                isRunningDiagnostics = isRunningDiagnostics,
                profileRegistry = profileRegistry,
                s75UsbState = s75UsbState,
                onConnectS75Usb = {
                    scope.launch {
                        s75UsbManager.connect(rootHidService.registry.devices.value)
                    }
                },
                onDisconnectS75Usb = {
                    scope.launch {
                        s75UsbManager.disconnect(rootHidService.registry.devices.value)
                    }
                },
                onRefresh = { scope.launch { rootHidService.enumerateDevices() } },
                onRunRootDiagnostics = {
                    scope.launch {
                        isRunningDiagnostics = true
                        try {
                            val report = RootDiagnostics.runFullDiagnostics(packageName = packageName)
                            rootDiagnosticsText = report.formatReport()
                        } finally {
                            isRunningDiagnostics = false
                        }
                    }
                },
                onOpenInspector = { currentScreen = AppScreen.HidrawInspector },
                onOpenOfficialHub = { currentScreen = AppScreen.OfficialHub },
                onSelectDevice = { deviceId ->
                    recentInputReports = emptyList()
                    lastFeatureResult = null
                    currentScreen = AppScreen.DeviceDetail(deviceId)
                }
            )
        }

        AppScreen.HidrawInspector -> {
            HidrawInspectorScreen(
                devices = devices,
                statusMessage = statusMessage,
                profileRegistry = profileRegistry,
                onBack = { currentScreen = AppScreen.Home },
                onRefresh = { scope.launch { rootHidService.enumerateDevices() } },
                onSelectDevice = { deviceId ->
                    recentInputReports = emptyList()
                    lastFeatureResult = null
                    currentScreen = AppScreen.DeviceDetail(deviceId)
                }
            )
        }

        is AppScreen.DeviceDetail -> {
            val selected = devices.firstOrNull { it.deviceId == screen.deviceId }
            LaunchedEffect(screen.deviceId, selected?.isOpened) {
                if (selected?.isOpened == true) {
                    rootHidService.observeInputReports(screen.deviceId).collect { evt ->
                        recentInputReports = (listOf(evt) + recentInputReports).take(20)
                    }
                }
            }
            HidrawDeviceDetailScreen(
                device = selected,
                transport = rootHidService,
                statusMessage = statusMessage,
                recentInputReports = recentInputReports,
                lastFeatureResult = lastFeatureResult,
                onBack = { currentScreen = AppScreen.HidrawInspector },
                onOpen = { id -> scope.launch { rootHidService.open(id) } },
                onClose = { id -> scope.launch { rootHidService.close(id) } },
                onReadFeatureReport = { id, reportId ->
                    scope.launch {
                        val res = rootHidService.receiveFeatureReport(id, reportId)
                        lastFeatureResult = res.fold(
                            onSuccess = { bytes ->
                                val hex = bytes.joinToString(" ") { "%02X".format(it) }
                                "Feature 0x%02X (%dB): %s".format(reportId, bytes.size, hex)
                            },
                            onFailure = { err ->
                                "Feature 0x%02X error: %s".format(reportId, err.message)
                            }
                        )
                    }
                }
            )
        }

        AppScreen.OfficialHub -> {
            OfficialHubScreen(
                transport = rootHidService,
                s75UsbState = s75UsbState,
                onRouteS75UsbToNative = { selected ->
                    scope.launch {
                        // Always use the authoritative current registry list; never reinsert stale snapshots.
                        val currentDevices = rootHidService.registry.devices.value
                        s75UsbManager.connectDevice(selected.deviceId, currentDevices)
                    }
                },
                onDisconnectS75Usb = {
                    scope.launch {
                        s75UsbManager.disconnect(rootHidService.registry.devices.value)
                    }
                },
                onBack = { currentScreen = AppScreen.Home }
            )
        }
    }
}
