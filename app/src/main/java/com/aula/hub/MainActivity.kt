package com.aula.hub

import android.os.Bundle
import androidx.activity.ComponentActivity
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.aula.hub.hidraw.RootHidService
import com.aula.hub.s75pro.S75ProUsbConnectionManager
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
    val devices by rootHidService.registry.devices.collectAsState()
    val s75UsbManager = remember(rootHidService) { S75ProUsbConnectionManager(rootHidService) }
    val s75UsbState by s75UsbManager.state.collectAsState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        rootHidService.enumerateDevices()
    }

    LaunchedEffect(devices) {
        s75UsbManager.onDevicesUpdated(devices)
    }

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
        }
    )
}
