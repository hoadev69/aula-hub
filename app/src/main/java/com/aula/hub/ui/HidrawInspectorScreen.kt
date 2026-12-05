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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aula.hub.core.AppDependencies
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.profiles.DeviceProfileRegistry

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HidrawInspectorScreen(
    devices: List<HidrawDeviceInfo>,
    statusMessage: String?,
    profileRegistry: DeviceProfileRegistry = AppDependencies.profileRegistry,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSelectDevice: (String) -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Root HIDRAW Inspector") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!statusMessage.isNullOrBlank()) {
                item {
                    Card(
                        modifier = Modifier.widthIn(max = 840.dp).fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Text(
                            text = statusMessage,
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            if (devices.isEmpty()) {
                item {
                    Card(modifier = Modifier.widthIn(max = 840.dp).fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "No HIDRAW nodes discovered",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Tap Refresh to scan /sys/class/hidraw with root privileges.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(onClick = onRefresh) {
                                Text("Scan /sys/class/hidraw")
                            }
                        }
                    }
                }
            } else {
                items(devices, key = { it.deviceId }) { device ->
                    ElevatedCard(
                        modifier = Modifier.widthIn(max = 840.dp).fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            val resolution = profileRegistry.resolve(device)
                            Text(
                                text = resolution.displayLabel,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Node: ${device.nodePath}  |  VID: ${device.vidHex}  |  PID: ${device.pidHex}",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = "Interface: #${device.interfaceNumber ?: "?"}  •  Bus: ${device.busTypeLabel}  •  Name: ${device.hidName}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Phys: ${device.hidPhys.ifBlank { "N/A" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedButton(onClick = { onSelectDevice(device.deviceId) }) {
                                    Text("Inspect & Test HIDRAW")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
