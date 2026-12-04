package com.aula.hub

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.aula.hub.core.AppScreen
import com.aula.hub.ui.DeviceDetailScreen
import com.aula.hub.ui.HomeScreen
import com.aula.hub.ui.UsbInspectorScreen
import com.aula.hub.usb.UsbManagerService
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var usbService: UsbManagerService

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        usbService = UsbManagerService(applicationContext)
        usbService.register()

        setContent {
            val colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = colorScheme) {
                AulaHubApp(usbService = usbService)
            }
        }
    }

    override fun onDestroy() {
        usbService.unregister()
        super.onDestroy()
    }
}

@Composable
private fun AulaHubApp(usbService: UsbManagerService) {
    val devices by usbService.registry.devices.collectAsState()
    val statusMessage by usbService.registry.statusMessage.collectAsState()
    var currentScreen by remember { mutableStateOf<AppScreen>(AppScreen.Home) }
    var isInspecting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    BackHandler(enabled = currentScreen != AppScreen.Home) {
        currentScreen = when (currentScreen) {
            is AppScreen.DeviceDetail -> AppScreen.UsbInspector
            else -> AppScreen.Home
        }
    }

    when (val screen = currentScreen) {
        AppScreen.Home -> {
            HomeScreen(
                devices = devices,
                usbHostSupported = usbService.isUsbHostSupported(),
                statusMessage = statusMessage,
                onRefresh = { usbService.refreshDevices() },
                onOpenInspector = { currentScreen = AppScreen.UsbInspector },
                onOpenOfficialHub = { currentScreen = AppScreen.OfficialHubPreview },
                onSelectDevice = { deviceName ->
                    currentScreen = AppScreen.DeviceDetail(deviceName)
                }
            )
        }

        AppScreen.UsbInspector -> {
            UsbInspectorScreen(
                devices = devices,
                usbHostSupported = usbService.isUsbHostSupported(),
                statusMessage = statusMessage,
                onBack = { currentScreen = AppScreen.Home },
                onRefresh = { usbService.refreshDevices() },
                onRequestPermission = { usbService.requestPermission(it) },
                onSelectDevice = { deviceName ->
                    currentScreen = AppScreen.DeviceDetail(deviceName)
                }
            )
        }

        is AppScreen.DeviceDetail -> {
            val selected = devices.firstOrNull { it.deviceName == screen.deviceName }
            DeviceDetailScreen(
                device = selected,
                isInspecting = isInspecting,
                statusMessage = statusMessage,
                onBack = { currentScreen = AppScreen.UsbInspector },
                onRequestPermission = { usbService.requestPermission(it) },
                onInspectHid = { name ->
                    scope.launch {
                        isInspecting = true
                        try {
                            usbService.inspectHidDescriptors(name)
                        } finally {
                            isInspecting = false
                        }
                    }
                }
            )
        }

        AppScreen.OfficialHubPreview -> {
            OfficialHubPreviewScreen(
                onBack = { currentScreen = AppScreen.Home }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OfficialHubPreviewScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Official AULA Hub (Preview)") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Text(
                    text = "Phase 1 Preview: Plain Android WebView without WebHID bridge. " +
                        "hub.aulacn.com requires WebHID (planned for Phase 3).",
                    modifier = Modifier.padding(10.dp),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean = false
                        }
                        loadUrl("https://hub.aulacn.com/")
                    }
                },
                onRelease = { webView ->
                    webView.stopLoading()
                    webView.destroy()
                }
            )
        }
    }
}
