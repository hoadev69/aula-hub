package com.aula.hub.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aula.hub.core.AppDependencies
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootDaemonState
import com.aula.hub.profiles.DeviceProfileRegistry
import com.aula.hub.s75pro.S75ProUsbConnectionStatus
import com.aula.hub.s75pro.S75ProUsbConnectionUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    devices: List<HidrawDeviceInfo>,
    rootState: RootDaemonState,
    statusMessage: String?,
    rootDiagnosticsReport: String? = null,
    isRunningDiagnostics: Boolean = false,
    profileRegistry: DeviceProfileRegistry = AppDependencies.profileRegistry,
    s75UsbState: S75ProUsbConnectionUiState = S75ProUsbConnectionUiState(),
    onConnectS75Usb: () -> Unit = {},
    onDisconnectS75Usb: () -> Unit = {},
    onRefresh: () -> Unit,
    onRunRootDiagnostics: () -> Unit = {},
    onOpenInspector: () -> Unit,
    onOpenOfficialHub: () -> Unit,
    onSelectDevice: (String) -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AULA Hub Android") },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh HIDRAW nodes")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier.widthIn(max = 840.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "AULA Hub Android — Root HIDRAW",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Linux HIDRAW backend with native root ioctl support and WebHID compatibility bridge for hub.aulacn.com.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = when (rootState) {
                            RootDaemonState.CONNECTED -> MaterialTheme.colorScheme.secondaryContainer
                            RootDaemonState.ROOT_BINARY_NOT_FOUND,
                            RootDaemonState.ROOT_DENIED,
                            RootDaemonState.ROOT_TIMEOUT,
                            RootDaemonState.ERROR -> MaterialTheme.colorScheme.errorContainer
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        }
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Root HIDRAW Status: $rootState",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "${devices.size} HIDRAW node(s) discovered in /sys/class/hidraw",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (!statusMessage.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = statusMessage,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }

                if (s75UsbState.status != S75ProUsbConnectionStatus.DISCONNECTED) {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Native S75 Pro USB Connection",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Direct Root HIDRAW • Independent of Official Hub WebView",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "State: ${s75UsbState.status}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (s75UsbState.status == S75ProUsbConnectionStatus.OPENING ||
                                s75UsbState.status == S75ProUsbConnectionStatus.READING_FEATURE
                            ) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                            s75UsbState.selectedDevice?.let { dev ->
                                Text(
                                    text = "${dev.vidHex}:${dev.pidHex} • ${dev.nodePath} • IF #${dev.interfaceNumber ?: "?"}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    text = "DeviceId: ${dev.deviceId}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (s75UsbState.ambiguousCandidates.isNotEmpty()) {
                                Text(
                                    text = "Ambiguous candidates: " +
                                        s75UsbState.ambiguousCandidates.joinToString { "${it.nodePath} (IF #${it.interfaceNumber ?: "?"})" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            s75UsbState.decodedStatusSummary?.let { summary ->
                                Text(
                                    text = "Feature(0): $summary (${s75UsbState.actualResponseLength ?: 0}B)",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            s75UsbState.errorMessage?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (s75UsbState.status == S75ProUsbConnectionStatus.CONNECTED) {
                                    OutlinedButton(onClick = onDisconnectS75Usb) {
                                        Text("Disconnect")
                                    }
                                } else if (s75UsbState.selectedDevice != null &&
                                    (s75UsbState.status == S75ProUsbConnectionStatus.DISCOVERED ||
                                        s75UsbState.status == S75ProUsbConnectionStatus.ERROR)
                                ) {
                                    Button(onClick = onConnectS75Usb) {
                                        Text("Connect S75 Pro USB")
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = onOpenInspector,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Memory, contentDescription = null)
                        Spacer(modifier = Modifier.padding(4.dp))
                        Text("HIDRAW Inspector")
                    }
                    OutlinedButton(
                        onClick = onOpenOfficialHub,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Language, contentDescription = null)
                        Spacer(modifier = Modifier.padding(4.dp))
                        Text("Official AULA Hub")
                    }
                }

                OutlinedButton(
                    onClick = onRunRootDiagnostics,
                    enabled = !isRunningDiagnostics,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isRunningDiagnostics) "Running Root Diagnostics..." else "Run Root Diagnostics")
                }

                if (!rootDiagnosticsReport.isNullOrBlank()) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Text(
                            text = rootDiagnosticsReport,
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                Text(
                    text = "Discovered HIDRAW Nodes (${devices.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )

                if (devices.isEmpty()) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "No HIDRAW nodes listed yet. Connect an AULA device and tap Refresh to scan /sys/class/hidraw with root.",
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    devices.forEach { device ->
                        ElevatedCard(
                            onClick = { onSelectDevice(device.deviceId) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                val resolution = profileRegistry.resolve(device)
                                Text(
                                    text = resolution.displayLabel,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${device.nodePath} • VID ${device.vidHex} • PID ${device.pidHex} • IF #${device.interfaceNumber ?: "?"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = if (device.isOpened) "State: Opened" else "State: Closed (Dynamic node)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (device.isOpened) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
