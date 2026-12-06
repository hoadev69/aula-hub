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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aula.hub.hidraw.HidCollectionNode
import com.aula.hub.hidraw.HidInputReportEvent
import com.aula.hub.hidraw.HidReportType
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootHidTransport
import com.aula.hub.s75pro.ProbeStatus
import com.aula.hub.s75pro.S75ProDeviceSelector
import com.aula.hub.s75pro.S75ProProbeUiState
import com.aula.hub.s75pro.S75ProReadOnlyProbeRunner
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HidrawDeviceDetailScreen(
    device: HidrawDeviceInfo?,
    transport: RootHidTransport? = null,
    statusMessage: String?,
    recentInputReports: List<HidInputReportEvent>,
    lastFeatureResult: String?,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onClose: (String) -> Unit,
    onReadFeatureReport: (String, Int) -> Unit
) {
    val scope = rememberCoroutineScope()
    val probeRunner = remember(transport) { S75ProReadOnlyProbeRunner() }
    var probeState by remember(device?.deviceId) { mutableStateOf(S75ProProbeUiState()) }
    var activeProbeJob by remember(device?.deviceId) { mutableStateOf<Job?>(null) }

    DisposableEffect(device?.deviceId) {
        onDispose {
            activeProbeJob?.cancel()
            activeProbeJob = null
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(device?.matchedProfileLabel ?: device?.displayTitle ?: "HIDRAW Details") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { innerPadding ->
        if (device == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("HIDRAW device is no longer present.")
            }
            return@Scaffold
        }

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

            item {
                ElevatedCard(modifier = Modifier.widthIn(max = 840.dp).fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "HIDRAW Node Metadata",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        DetailRow("Device Node (Dynamic)", device.nodePath)
                        DetailRow("HID_NAME", device.hidName.ifBlank { "N/A" })
                        DetailRow("HID_PHYS", device.hidPhys.ifBlank { "N/A" })
                        DetailRow("VID / PID", "${device.vidHex} / ${device.pidHex}")
                        DetailRow("Bus Type", device.busTypeLabel)
                        DetailRow("Interface Number", "#${device.interfaceNumber ?: "Unknown"}")
                        DetailRow("Sysfs Path", device.sysfsPath)
                        DetailRow("Handle State", if (device.isOpened) "Opened (O_RDWR)" else "Closed")

                        Spacer(modifier = Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!device.isOpened) {
                                Button(onClick = { onOpen(device.deviceId) }) {
                                    Text("Open HIDRAW")
                                }
                            } else {
                                OutlinedButton(onClick = { onClose(device.deviceId) }) {
                                    Text("Close HIDRAW")
                                }
                            }
                        }
                    }
                }
            }

            val isS75UsbConfig = S75ProDeviceSelector.isUsbConfigCandidate(device)
            val isS75DongleConfig = S75ProDeviceSelector.isDongleConfigCandidate(device)
            val isS75SharedIds = (device.vendorId == S75ProDeviceSelector.USB_VID && device.productId == S75ProDeviceSelector.USB_PID) ||
                (device.vendorId == S75ProDeviceSelector.DONGLE_VID && device.productId == S75ProDeviceSelector.DONGLE_PID) ||
                (device.vendorId == S75ProDeviceSelector.DONGLE_ALT_VID && device.productId == S75ProDeviceSelector.DONGLE_ALT_PID)
            if (isS75SharedIds) {
                item {
                    Card(
                        modifier = Modifier.widthIn(max = 840.dp).fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "S75 Pro USB Selector Diagnostics",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = S75ProDeviceSelector.describeUsbConfigMatchDiagnostics(device),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
            if (transport != null && (isS75UsbConfig || isS75DongleConfig)) {
                item {
                    ElevatedCard(modifier = Modifier.widthIn(max = 840.dp).fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "S75 Pro Read-Only Probe",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Manual read-only verification (no config write, no APPLY/RESET).",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            val isRunning = probeState.status == ProbeStatus.RUNNING
                            if (isS75UsbConfig) {
                                Button(
                                    enabled = !isRunning && activeProbeJob?.isActive != true,
                                    onClick = {
                                        if (probeRunner.isRunning(device.deviceId)) return@Button
                                        probeState = S75ProProbeUiState(
                                            status = ProbeStatus.RUNNING,
                                            modeLabel = "USB GET_FEATURE_REPORT(0)",
                                            deviceId = device.deviceId,
                                            deviceIdentity = "${device.vidHex}:${device.pidHex} (${device.nodePath})",
                                            interfaceNumber = device.interfaceNumber,
                                            reportId = 0
                                        )
                                        activeProbeJob = scope.launch {
                                            probeState = probeRunner.probeUsbFeatureZero(transport, device)
                                        }
                                    }
                                ) {
                                    Text(if (isRunning) "Probing..." else "Read-Only Probe (GET_FEATURE 0)")
                                }
                            }
                            if (isS75DongleConfig) {
                                Button(
                                    enabled = !isRunning && activeProbeJob?.isActive != true,
                                    onClick = {
                                        if (probeRunner.isRunning(device.deviceId)) return@Button
                                        probeState = S75ProProbeUiState(
                                            status = ProbeStatus.RUNNING,
                                            modeLabel = "2.4G BATTERY (0x20)",
                                            deviceId = device.deviceId,
                                            deviceIdentity = "${device.vidHex}:${device.pidHex} (${device.nodePath})",
                                            interfaceNumber = device.interfaceNumber,
                                            reportId = 0
                                        )
                                        activeProbeJob = scope.launch {
                                            probeState = probeRunner.probeDongleBattery(transport, device)
                                        }
                                    }
                                ) {
                                    Text(if (isRunning) "Probing..." else "Read-Only Probe (2.4G BATTERY)")
                                }
                            }

                            if (probeState.status != ProbeStatus.IDLE) {
                                Spacer(modifier = Modifier.height(10.dp))
                                HorizontalDivider()
                                Spacer(modifier = Modifier.height(8.dp))
                                DetailRow("Probe Status", probeState.status.name)
                                if (probeState.deviceIdentity.isNotBlank()) {
                                    DetailRow("Device Identity", probeState.deviceIdentity)
                                }
                                DetailRow("Interface", "#${probeState.interfaceNumber ?: "?"}")
                                DetailRow("Report ID", "0x%02X".format(probeState.reportId))
                                probeState.requestHex?.let { DetailRow("Request Hex", it) }
                                probeState.responseLength?.let { DetailRow("Response Length", "$it bytes") }
                                probeState.responseHex?.let { DetailRow("Response Hex", it) }
                                probeState.checksumValid?.let { valid ->
                                    DetailRow("Checksum", if (valid) "VALID" else "INVALID")
                                }
                                probeState.batteryPercent?.let { pct ->
                                    DetailRow("Battery", "$pct%")
                                }
                                probeState.parsedStatus?.let { DetailRow("Parsed Status", it) }
                                probeState.errorMessage?.let { err ->
                                    Text(
                                        text = "Error: $err",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                ElevatedCard(modifier = Modifier.widthIn(max = 840.dp).fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "HID Report Descriptor (sysfs)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        val desc = device.parsedDescriptor
                        if (desc == null) {
                            Text(
                                text = device.descriptorError ?: "Descriptor unavailable.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else {
                            Text(
                                text = "Size: ${desc.rawBytes.size} bytes",
                                style = MaterialTheme.typography.bodySmall
                            )
                            desc.warnings.forEach { warn ->
                                Text(
                                    text = "Warning: $warn",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Collections (${desc.collections.size}):",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            desc.collections.forEach { node ->
                                CollectionTreeText(node = node, depth = 0)
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Report Summaries (${desc.reportSummaries.size}):",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            desc.reportSummaries.forEach { summary ->
                                Text(
                                    text = "• ${summary.reportType} | ReportID=0x%02X | ${summary.totalBits} bits (${summary.totalBytes} bytes)"
                                        .format(summary.reportId),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace
                                )
                            }

                            val featureIds = desc.reportSummaries
                                .filter { it.reportType == HidReportType.FEATURE }
                                .map { it.reportId }
                                .distinct()

                            if (device.isOpened && featureIds.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                HorizontalDivider()
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Read Declared Feature Reports (HIDIOCGFEATURE):",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    featureIds.take(4).forEach { rId ->
                                        OutlinedButton(onClick = { onReadFeatureReport(device.deviceId, rId) }) {
                                            Text("Read 0x%02X".format(rId))
                                        }
                                    }
                                }
                            }

                            if (!lastFeatureResult.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = lastFeatureResult,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace
                                )
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Raw Hex: ${desc.rawHexPreview}",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }

            if (recentInputReports.isNotEmpty()) {
                item {
                    ElevatedCard(modifier = Modifier.widthIn(max = 840.dp).fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "Recent Input Reports (${recentInputReports.size})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                    }
                }
                items(recentInputReports.take(10)) { evt ->
                    Card(modifier = Modifier.widthIn(max = 840.dp).fillMaxWidth()) {
                        val hex = evt.data.joinToString(" ") { "%02X".format(it) }
                        Text(
                            text = "ID=0x%02X (${evt.data.size}B): $hex".format(evt.reportId),
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionTreeText(node: HidCollectionNode, depth: Int) {
    val indent = "  ".repeat(depth)
    Text(
        text = "${indent}• ${node.collectionTypeName} (UsagePage=0x%04X, Usage=0x%04X, Reports=${node.reports.size})"
            .format(node.usagePage, node.usage),
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace
    )
    node.children.forEach { child ->
        CollectionTreeText(node = child, depth = depth + 1)
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium
        )
    }
}
