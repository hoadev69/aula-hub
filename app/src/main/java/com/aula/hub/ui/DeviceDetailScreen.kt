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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aula.hub.usb.HidCollectionNode
import com.aula.hub.usb.HidInspectionResult
import com.aula.hub.usb.HidInterfaceInspection
import com.aula.hub.usb.UsbDeviceInfo
import com.aula.hub.usb.UsbInterfaceInfo

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceDetailScreen(
    device: UsbDeviceInfo?,
    isInspecting: Boolean,
    statusMessage: String?,
    onBack: () -> Unit,
    onRequestPermission: (String) -> Unit,
    onInspectHid: (String) -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(device?.displayTitle ?: "Device Details") },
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
                Text("Device is no longer connected.")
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
                            text = "Device Metadata",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        DetailRow("Product Name", device.productName ?: "N/A")
                        DetailRow("Manufacturer", device.manufacturerName ?: "N/A")
                        DetailRow("VID / PID", "${device.vidHex} / ${device.pidHex}")
                        DetailRow("Device Class", device.classLabel)
                        DetailRow("Subclass / Protocol", "${device.deviceSubclass} / ${device.deviceProtocol}")
                        DetailRow("Interfaces", "${device.interfaces.size}")
                        DetailRow("System Path", device.deviceName)
                        DetailRow("USB Permission", if (device.hasPermission) "Granted" else "Not Granted")

                        Spacer(modifier = Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!device.hasPermission) {
                                Button(onClick = { onRequestPermission(device.deviceName) }) {
                                    Text("Request USB Permission")
                                }
                            } else if (device.hasHidInterface) {
                                Button(
                                    onClick = { onInspectHid(device.deviceName) },
                                    enabled = !isInspecting
                                ) {
                                    Text(if (isInspecting) "Reading HID..." else "Read HID Descriptors")
                                }
                            }
                        }
                    }
                }
            }

            items(device.interfaces, key = { "${it.id}_${it.alternateSetting}" }) { intf ->
                InterfaceCard(
                    intf = intf,
                    hidInspection = device.hidInspections[intf.key]
                )
            }
        }
    }
}

@Composable
private fun InterfaceCard(
    intf: UsbInterfaceInfo,
    hidInspection: HidInterfaceInspection?
) {
    ElevatedCard(modifier = Modifier.widthIn(max = 840.dp).fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Interface #${intf.id} (Alt ${intf.alternateSetting}) — ${intf.classLabel}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            DetailRow("Interface Number / Alt", "#${intf.id} / ${intf.alternateSetting}")
            DetailRow("Subclass / Protocol", "${intf.interfaceSubclass} / ${intf.interfaceProtocol}")
            intf.hidClassificationLabel?.let { classification ->
                DetailRow("HID Classification", classification)
            }
            DetailRow("Endpoint Count", "${intf.endpoints.size}")

            if (intf.endpoints.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Endpoints",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                intf.endpoints.forEach { ep ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "• ${ep.addressHex} | ${ep.directionLabel} | ${ep.typeLabel} | MaxPacket=${ep.maxPacketSize}B | Interval=${ep.interval}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            if (hidInspection != null) {
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(10.dp))
                HidInspectionSection(hidInspection)
            }
        }
    }
}

@Composable
private fun HidInspectionSection(inspection: HidInterfaceInspection) {
    Text(
        text = "HID Class & Report Descriptor",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold
    )
    Spacer(modifier = Modifier.height(4.dp))
    DetailRow("Read Status", inspection.outcome.label)
    DetailRow(
        "HID Version (bcdHID)",
        inspection.hidClassInfo?.bcdHidFormatted ?: "Unavailable"
    )
    DetailRow(
        "Expected Descriptor Length",
        inspection.expectedReportLength?.let { "$it bytes" } ?: "Unavailable"
    )
    DetailRow("Claimed Temporarily", "${inspection.claimedTemporarily}")

    if (inspection.metadataNotes.isNotEmpty()) {
        Spacer(modifier = Modifier.height(4.dp))
        inspection.metadataNotes.forEach { note ->
            Text(
                text = "Note: $note",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    Spacer(modifier = Modifier.height(6.dp))

    when (val res = inspection.result) {
        is HidInspectionResult.Error -> {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = res.reason,
                    modifier = Modifier.padding(10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }
        is HidInspectionResult.Success -> {
            val desc = res.descriptor
            DetailRow("Actual Bytes Received", "${desc.rawBytes.size} bytes")
            if (desc.warnings.isNotEmpty()) {
                desc.warnings.forEach { warn ->
                    Text(
                        text = "Warning: $warn",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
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
                    text = "• ${summary.reportType} | ReportID=${summary.reportId} | ${summary.totalBits} bits (${summary.totalBytes} bytes) | ${summary.fields.size} field(s)",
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
