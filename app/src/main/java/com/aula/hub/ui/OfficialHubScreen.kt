package com.aula.hub.ui

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.aula.hub.bridge.WebHidBridge
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootHidTransport

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun OfficialHubScreen(
    transport: RootHidTransport,
    onBack: () -> Unit
) {
    var pickerCandidates by remember { mutableStateOf<List<HidrawDeviceInfo>?>(null) }
    var pickerCallback by remember { mutableStateOf<((List<HidrawDeviceInfo>) -> Unit)?>(null) }

    val bridge = remember(transport) {
        WebHidBridge(
            transport = transport,
            onRequestDevicePicker = { candidates, onSelected ->
                pickerCandidates = candidates
                pickerCallback = onSelected
            }
        )
    }

    DisposableEffect(bridge) {
        onDispose {
            bridge.detach()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AULA Hub (WebHID → Root HIDRAW)") },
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
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Text(
                    text = "WebHID compatibility layer active (backed by Root HIDRAW).",
                    modifier = Modifier.padding(8.dp),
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
                        bridge.attach(this)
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

    val candidates = pickerCandidates
    if (candidates != null) {
        AlertDialog(
            onDismissRequest = {
                pickerCallback?.invoke(emptyList())
                pickerCandidates = null
                pickerCallback = null
            },
            title = { Text("Select HIDRAW Device") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (candidates.isEmpty()) {
                        Text("No matching HIDRAW devices found.")
                    } else {
                        candidates.forEach { dev ->
                            OutlinedButton(
                                onClick = {
                                    pickerCallback?.invoke(listOf(dev))
                                    pickerCandidates = null
                                    pickerCallback = null
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        text = "${dev.matchedProfileLabel ?: dev.displayTitle} (${dev.nodePath}, IF #${dev.interfaceNumber ?: "?"})"
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerCallback?.invoke(emptyList())
                        pickerCandidates = null
                        pickerCallback = null
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}
