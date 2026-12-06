package com.aula.hub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aula.hub.hidraw.HidrawDeviceInfo
import com.aula.hub.hidraw.RootHidTransport
import com.aula.hub.s75pro.Aula04Protocol
import com.aula.hub.s75pro.PacketLogEntry
import com.aula.hub.s75pro.S75ProUsbConnectionStatus
import com.aula.hub.s75pro.S75ProUsbConnectionUiState
import com.aula.hub.s75pro.S75ProUsbFeatureTransport
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private enum class S75ControlTab(val title: String) {
    LIGHTING("Đèn LED"),
    KEYS_MACRO("Phím & Macro"),
    SCREEN_SETTINGS("Màn hình & Cài đặt"),
    SYSTEM_DEBUG("Hệ thống & Log")
}

private enum class RemapActionKind(val label: String) {
    KEY("Phím chuẩn"),
    MEDIA("Media"),
    MACRO("Macro"),
    DISABLE("Vô hiệu hóa"),
    DEFAULT("Mặc định")
}

private data class MediaPreset(val label: String, val usage: Int)

private val MEDIA_PRESETS = listOf(
    MediaPreset("Mute", 0x00E2),
    MediaPreset("Vol+", 0x00E9),
    MediaPreset("Vol-", 0x00EA),
    MediaPreset("Play/Pause", 0x00CD),
    MediaPreset("Next", 0x00B5),
    MediaPreset("Prev", 0x00B6)
)

private val COLOR_PRESETS = listOf(
    "Trắng" to Triple(255, 255, 255),
    "Đỏ" to Triple(255, 0, 0),
    "Xanh lá" to Triple(0, 255, 0),
    "Xanh dương" to Triple(0, 110, 255),
    "Cyan" to Triple(0, 255, 255),
    "Tím" to Triple(190, 0, 255),
    "Vàng" to Triple(255, 210, 0),
    "Cam" to Triple(255, 95, 0)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun S75ProControlPanelDialog(
    transport: RootHidTransport,
    s75UsbState: S75ProUsbConnectionUiState,
    onRetryConnect: (HidrawDeviceInfo) -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val device = s75UsbState.selectedDevice
    val usbTransport = remember(transport, device?.deviceId) {
        device?.let { S75ProUsbFeatureTransport(transport, it) }
    }

    var selectedTab by remember { mutableStateOf(S75ControlTab.LIGHTING) }
    var isCommandBusy by remember { mutableStateOf(false) }
    var actionFeedback by remember { mutableStateOf<String?>(null) }
    var packetLogs by remember { mutableStateOf<List<PacketLogEntry>>(emptyList()) }

    val appendLog: (PacketLogEntry) -> Unit = remember {
        { entry ->
            packetLogs = (listOf(entry) + packetLogs).take(60)
        }
    }

    fun runUsbAction(label: String, block: suspend (S75ProUsbFeatureTransport) -> Result<Unit>) {
        val adapter = usbTransport
        if (adapter == null) {
            actionFeedback = "Chưa tìm thấy thiết bị S75 Pro USB."
            return
        }
        if (s75UsbState.status != S75ProUsbConnectionStatus.CONNECTED) {
            actionFeedback = "Thiết bị chưa ở trạng thái Đã kết nối."
            return
        }
        if (isCommandBusy) return
        scope.launch {
            isCommandBusy = true
            actionFeedback = "Đang gửi: $label..."
            val result = block(adapter)
            isCommandBusy = false
            result.fold(
                onSuccess = { actionFeedback = "Đã áp dụng: $label" },
                onFailure = { err ->
                    val msg = err.message ?: err.javaClass.simpleName
                    actionFeedback = "Lỗi $label: $msg"
                    appendLog(
                        PacketLogEntry(
                            timestampMs = System.currentTimeMillis(),
                            direction = "ERR",
                            opName = label,
                            hex = msg
                        )
                    )
                }
            )
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(max = 1040.dp)
                    .fillMaxSize(),
                shape = RoundedCornerShape(16.dp),
                tonalElevation = 2.dp
            ) {
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = {
                                Column {
                                    Text(
                                        text = "AULA S75 Pro (USB Native)",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    val devDesc = device?.let {
                                        "${it.vidHex}:${it.pidHex} · ${it.nodePath} · IF #${it.interfaceNumber ?: "?"}"
                                    } ?: "Chưa gắn thiết bị"
                                    Text(
                                        text = devDesc,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            actions = {
                                if (s75UsbState.status == S75ProUsbConnectionStatus.CONNECTED) {
                                    TextButton(onClick = onDisconnect) {
                                        Text("Ngắt kết nối")
                                    }
                                } else if (device != null &&
                                    (s75UsbState.status == S75ProUsbConnectionStatus.DISCOVERED ||
                                        s75UsbState.status == S75ProUsbConnectionStatus.ERROR)
                                ) {
                                    TextButton(onClick = { onRetryConnect(device) }) {
                                        Text("Kết nối lại")
                                    }
                                }
                                TextButton(onClick = onDismiss) {
                                    Text("Quay lại Web Hub")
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
                        StatusBanner(
                            s75UsbState = s75UsbState,
                            isCommandBusy = isCommandBusy,
                            actionFeedback = actionFeedback
                        )

                        TabRow(selectedTabIndex = selectedTab.ordinal) {
                            S75ControlTab.entries.forEach { tab ->
                                Tab(
                                    selected = selectedTab == tab,
                                    onClick = { selectedTab = tab },
                                    text = { Text(tab.title) }
                                )
                            }
                        }

                        val isConnected = s75UsbState.status == S75ProUsbConnectionStatus.CONNECTED && !isCommandBusy
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(16.dp)
                        ) {
                            when (selectedTab) {
                                S75ControlTab.LIGHTING -> LightingControlTab(
                                    enabled = isConnected,
                                    onApplyLighting = { mode, r, g, b, colorful, brightness, speed ->
                                        runUsbAction("Đèn LED (mode=$mode)") { adapter ->
                                            adapter.applyLighting(
                                                mode = mode,
                                                red = r,
                                                green = g,
                                                blue = b,
                                                colorful = colorful,
                                                brightness = brightness,
                                                speed = speed,
                                                onLog = appendLog
                                            )
                                        }
                                    },
                                    onApplyBarMode = { barMode ->
                                        runUsbAction("Side Bar (0x%02X)".format(barMode)) { adapter ->
                                            adapter.applyBarLight(barMode, onLog = appendLog)
                                        }
                                    }
                                )

                                S75ControlTab.KEYS_MACRO -> KeysMacroControlTab(
                                    enabled = isConnected,
                                    onApplyLayer = { isFn, actions ->
                                        val layerLabel = if (isFn) "Layer Fn (0x27)" else "Layer mặc định (0x11)"
                                        runUsbAction("Gán phím $layerLabel") { adapter ->
                                            adapter.applyKeymap(isFn, actions, onLog = appendLog)
                                        }
                                    },
                                    onResetMacrosAndKeymaps = {
                                        runUsbAction("Xóa Macro & Keymap") { adapter ->
                                            adapter.resetMacrosAndKeymaps(onLog = appendLog)
                                        }
                                    }
                                )

                                S75ControlTab.SCREEN_SETTINGS -> ScreenSettingsControlTab(
                                    enabled = isConnected,
                                    onSyncClock = {
                                        runUsbAction("Đồng bộ giờ (OP 0x28)") { adapter ->
                                            adapter.syncTime(slot = 1, onLog = appendLog)
                                        }
                                    },
                                    onApplySettings = { winLock, altF4, altTab, fnToggle, sleep ->
                                        runUsbAction("Cài đặt bàn phím (OP 0x17)") { adapter ->
                                            adapter.applySettings(
                                                winLock = winLock,
                                                altF4 = altF4,
                                                altTab = altTab,
                                                fnSwitch = if (fnToggle) 1 else 0,
                                                sleep = sleep,
                                                onLog = appendLog
                                            )
                                        }
                                    }
                                )

                                S75ControlTab.SYSTEM_DEBUG -> SystemDebugTab(
                                    enabled = isConnected,
                                    s75UsbState = s75UsbState,
                                    packetLogs = packetLogs,
                                    onReadFeatureZero = {
                                        runUsbAction("GET_FEATURE(0)") { adapter ->
                                            adapter.probeReadOnly().map { res ->
                                                val raw = res.responseBytes ?: ByteArray(0)
                                                appendLog(
                                                    PacketLogEntry(
                                                        timestampMs = System.currentTimeMillis(),
                                                        direction = "RX",
                                                        opName = "GET_FEATURE(0)",
                                                        hex = Aula04Protocol.toHex(raw.copyOf(minOf(24, raw.size))),
                                                        note = "${raw.size}B"
                                                    )
                                                )
                                            }
                                        }
                                    },
                                    onReadPerKeyLed = {
                                        runUsbAction("Đọc LED (OP 0xF5)") { adapter ->
                                            adapter.readLivePerKeyBlock(onLog = appendLog).map { Unit }
                                        }
                                    },
                                    onClearLogs = { packetLogs = emptyList() },
                                    onDisconnect = onDisconnect,
                                    onBackToWebHub = onDismiss
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBanner(
    s75UsbState: S75ProUsbConnectionUiState,
    isCommandBusy: Boolean,
    actionFeedback: String?
) {
    val statusLabel = when (s75UsbState.status) {
        S75ProUsbConnectionStatus.DISCONNECTED -> "Đã ngắt kết nối"
        S75ProUsbConnectionStatus.DISCOVERED -> "Đã phát hiện thiết bị"
        S75ProUsbConnectionStatus.AMBIGUOUS -> "Nhiều interface trùng khớp"
        S75ProUsbConnectionStatus.OPENING -> "Đang mở hidraw..."
        S75ProUsbConnectionStatus.READING_FEATURE -> "Đang đọc Feature(0)..."
        S75ProUsbConnectionStatus.CONNECTED -> "Đã kết nối USB (64B Feature)"
        S75ProUsbConnectionStatus.ERROR -> "Lỗi kết nối"
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Trạng thái: $statusLabel",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            if (actionFeedback != null) {
                Text(
                    text = actionFeedback,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        if (s75UsbState.status == S75ProUsbConnectionStatus.OPENING ||
            s75UsbState.status == S75ProUsbConnectionStatus.READING_FEATURE ||
            isCommandBusy
        ) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        s75UsbState.errorMessage?.let { err ->
            Text(
                text = err,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LightingControlTab(
    enabled: Boolean,
    onApplyLighting: (mode: Int, r: Int, g: Int, b: Int, colorful: Boolean, brightness: Int, speed: Int) -> Unit,
    onApplyBarMode: (Int) -> Unit
) {
    var selectedMode by remember { mutableIntStateOf(11) }
    var red by remember { mutableIntStateOf(0) }
    var green by remember { mutableIntStateOf(180) }
    var blue by remember { mutableIntStateOf(255) }
    var colorful by remember { mutableStateOf(true) }
    var brightness by remember { mutableIntStateOf(5) }
    var speed by remember { mutableIntStateOf(3) }
    var selectedBarMode by remember { mutableIntStateOf(0x20) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Hiệu ứng LED RGB (OP 0x13)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Aula04Protocol.LIGHT_MODES.forEach { m ->
                        FilterChip(
                            selected = selectedMode == m.mode,
                            onClick = { selectedMode = m.mode },
                            label = { Text(m.name) }
                        )
                    }
                }

                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(Color(red, green, blue))
                        )
                        Text("Màu đơn sắc: R=$red G=$green B=$blue", style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Đa sắc (Colorful)", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = colorful, onCheckedChange = { colorful = it })
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    COLOR_PRESETS.forEach { (name, rgb) ->
                        FilterChip(
                            selected = !colorful && red == rgb.first && green == rgb.second && blue == rgb.third,
                            onClick = {
                                colorful = false
                                red = rgb.first
                                green = rgb.second
                                blue = rgb.third
                            },
                            label = { Text(name) }
                        )
                    }
                }

                if (!colorful) {
                    Text("Đỏ (R): $red", style = MaterialTheme.typography.labelMedium)
                    Slider(value = red.toFloat(), onValueChange = { red = it.roundToInt() }, valueRange = 0f..255f)
                    Text("Xanh lá (G): $green", style = MaterialTheme.typography.labelMedium)
                    Slider(value = green.toFloat(), onValueChange = { green = it.roundToInt() }, valueRange = 0f..255f)
                    Text("Xanh dương (B): $blue", style = MaterialTheme.typography.labelMedium)
                    Slider(value = blue.toFloat(), onValueChange = { blue = it.roundToInt() }, valueRange = 0f..255f)
                }

                Text("Độ sáng: $brightness / 5", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = brightness.toFloat(),
                    onValueChange = { brightness = it.roundToInt() },
                    valueRange = 0f..5f,
                    steps = 4
                )

                Text("Tốc độ hiệu ứng: $speed / 5", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = speed.toFloat(),
                    onValueChange = { speed = it.roundToInt() },
                    valueRange = 0f..5f,
                    steps = 4
                )

                Button(
                    enabled = enabled,
                    onClick = { onApplyLighting(selectedMode, red, green, blue, colorful, brightness, speed) }
                ) {
                    Text("Áp dụng đèn LED")
                }
            }
        }

        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Đèn viền Side Bar", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Aula04Protocol.BAR_MODES.forEach { bar ->
                        FilterChip(
                            selected = selectedBarMode == bar.mode,
                            onClick = { selectedBarMode = bar.mode },
                            label = { Text(bar.name) }
                        )
                    }
                }
                OutlinedButton(
                    enabled = enabled,
                    onClick = { onApplyBarMode(selectedBarMode) }
                ) {
                    Text("Áp dụng Side Bar")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeysMacroControlTab(
    enabled: Boolean,
    onApplyLayer: (isFnLayer: Boolean, actions: Map<Int, Aula04Protocol.KeyAction>) -> Unit,
    onResetMacrosAndKeymaps: () -> Unit
) {
    var isFnLayer by remember { mutableStateOf(false) }
    var selectedSourceKeyCode by remember { mutableIntStateOf(Aula04Protocol.LAYOUT.first().code) }
    var selectedKind by remember { mutableStateOf(RemapActionKind.KEY) }
    var targetKeyCode by remember { mutableIntStateOf(0x2C) }
    var targetMediaUsage by remember { mutableIntStateOf(MEDIA_PRESETS.first().usage) }
    var targetMacroIndex by remember { mutableIntStateOf(0) }

    val baseActions = remember { mutableStateMapOf<Int, Aula04Protocol.KeyAction>() }
    val fnActions = remember { mutableStateMapOf<Int, Aula04Protocol.KeyAction>() }
    val activeMap = if (isFnLayer) fnActions else baseActions

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Chọn Layer & Phím nguồn", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !isFnLayer,
                        onClick = { isFnLayer = false },
                        label = { Text("Layer mặc định (0x11)") }
                    )
                    FilterChip(
                        selected = isFnLayer,
                        onClick = { isFnLayer = true },
                        label = { Text("Layer Fn (0x27)") }
                    )
                }

                Text("Phím nguồn (S75 Pro):", style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Aula04Protocol.LAYOUT.forEach { key ->
                        val hasCustom = activeMap.containsKey(key.code)
                        FilterChip(
                            selected = selectedSourceKeyCode == key.code,
                            onClick = { selectedSourceKeyCode = key.code },
                            label = { Text(if (hasCustom) "${key.name} *" else key.name) }
                        )
                    }
                }
            }
        }

        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val srcName = Aula04Protocol.LAYOUT.firstOrNull { it.code == selectedSourceKeyCode }?.name ?: "?"
                Text("Gán chức năng cho phím [$srcName]", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RemapActionKind.entries.forEach { kind ->
                        FilterChip(
                            selected = selectedKind == kind,
                            onClick = { selectedKind = kind },
                            label = { Text(kind.label) }
                        )
                    }
                }

                when (selectedKind) {
                    RemapActionKind.KEY -> {
                        Text("Chọn phím đích:", style = MaterialTheme.typography.labelMedium)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Aula04Protocol.LAYOUT.filter { it.code != 0xAF }.take(32).forEach { target ->
                                FilterChip(
                                    selected = targetKeyCode == target.code,
                                    onClick = { targetKeyCode = target.code },
                                    label = { Text(target.name) }
                                )
                            }
                        }
                    }
                    RemapActionKind.MEDIA -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MEDIA_PRESETS.forEach { preset ->
                                FilterChip(
                                    selected = targetMediaUsage == preset.usage,
                                    onClick = { targetMediaUsage = preset.usage },
                                    label = { Text(preset.label) }
                                )
                            }
                        }
                    }
                    RemapActionKind.MACRO -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            (0..3).forEach { slot ->
                                FilterChip(
                                    selected = targetMacroIndex == slot,
                                    onClick = { targetMacroIndex = slot },
                                    label = { Text("Macro #$slot") }
                                )
                            }
                        }
                    }
                    RemapActionKind.DISABLE, RemapActionKind.DEFAULT -> Unit
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            when (selectedKind) {
                                RemapActionKind.DEFAULT -> activeMap.remove(selectedSourceKeyCode)
                                RemapActionKind.DISABLE -> activeMap[selectedSourceKeyCode] = Aula04Protocol.KeyAction.Disable
                                RemapActionKind.KEY -> activeMap[selectedSourceKeyCode] = Aula04Protocol.KeyAction.Key(targetKeyCode)
                                RemapActionKind.MEDIA -> activeMap[selectedSourceKeyCode] = Aula04Protocol.KeyAction.Media(targetMediaUsage)
                                RemapActionKind.MACRO -> activeMap[selectedSourceKeyCode] = Aula04Protocol.KeyAction.Macro(targetMacroIndex)
                            }
                        }
                    ) {
                        Text("Lưu vào danh sách")
                    }
                    Button(
                        enabled = enabled,
                        onClick = { onApplyLayer(isFnLayer, activeMap.toMap()) }
                    ) {
                        Text("Áp dụng Layer xuống bàn phím")
                    }
                    OutlinedButton(
                        enabled = enabled,
                        onClick = {
                            baseActions.clear()
                            fnActions.clear()
                            onResetMacrosAndKeymaps()
                        }
                    ) {
                        Text("Xóa Macro & Keymap")
                    }
                }

                if (activeMap.isNotEmpty()) {
                    HorizontalDivider()
                    Text("Các phím đã chỉnh sửa (${activeMap.size}):", style = MaterialTheme.typography.labelMedium)
                    activeMap.forEach { (code, act) ->
                        val keyName = Aula04Protocol.LAYOUT.firstOrNull { it.code == code }?.name ?: "0x%02X".format(code)
                        Text(
                            text = "• $keyName -> $act",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScreenSettingsControlTab(
    enabled: Boolean,
    onSyncClock: () -> Unit,
    onApplySettings: (winLock: Boolean, altF4: Boolean, altTab: Boolean, fnToggle: Boolean, sleep: Int) -> Unit
) {
    var winLock by remember { mutableStateOf(false) }
    var altF4 by remember { mutableStateOf(false) }
    var altTab by remember { mutableStateOf(false) }
    var fnToggle by remember { mutableStateOf(false) }
    var sleepMode by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Màn hình TFT 1.14\" (OP 0x28)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    text = "Đồng bộ ngày giờ hệ thống Android xuống màn hình phụ TFT trên S75 Pro.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(enabled = enabled, onClick = onSyncClock) {
                    Text("Đồng bộ giờ ngay (OP 0x28)")
                }
            }
        }

        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Cài đặt hệ thống bàn phím (OP 0x17)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                SettingSwitchRow("Khóa phím Windows (WinLock)", winLock) { winLock = it }
                SettingSwitchRow("Khóa tổ hợp Alt + F4", altF4) { altF4 = it }
                SettingSwitchRow("Khóa tổ hợp Alt + Tab", altTab) { altTab = it }
                SettingSwitchRow("Chế độ Fn Toggle", fnToggle) { fnToggle = it }

                Text("Thời gian tự ngủ / tắt màn hình:", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "Không tắt", 1 to "1 phút", 2 to "5 phút", 3 to "30 phút").forEach { (value, label) ->
                        FilterChip(
                            selected = sleepMode == value,
                            onClick = { sleepMode = value },
                            label = { Text(label) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Button(
                    enabled = enabled,
                    onClick = { onApplySettings(winLock, altF4, altTab, fnToggle, sleepMode) }
                ) {
                    Text("Áp dụng cài đặt")
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SystemDebugTab(
    enabled: Boolean,
    s75UsbState: S75ProUsbConnectionUiState,
    packetLogs: List<PacketLogEntry>,
    onReadFeatureZero: () -> Unit,
    onReadPerKeyLed: () -> Unit,
    onClearLogs: () -> Unit,
    onDisconnect: () -> Unit,
    onBackToWebHub: () -> Unit
) {
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Button(enabled = enabled, onClick = onReadFeatureZero) {
                Text("Đọc GET_FEATURE(0)")
            }
            OutlinedButton(enabled = enabled, onClick = onReadPerKeyLed) {
                Text("Đọc LED OP 0xF5")
            }
            OutlinedButton(onClick = onClearLogs) {
                Text("Xóa log")
            }
            OutlinedButton(onClick = onDisconnect) {
                Text("Ngắt kết nối")
            }
            OutlinedButton(onClick = onBackToWebHub) {
                Text("Quay lại Web Hub")
            }
        }

        s75UsbState.decodedStatusSummary?.let { summary ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Text(
                    text = "Handshake Feature(0) (${s75UsbState.actualResponseLength ?: 0}B): $summary",
                    modifier = Modifier.padding(10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        Text("Packet Hex Log (${packetLogs.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(packetLogs) { entry ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        Text(
                            text = "[${timeFmt.format(Date(entry.timestampMs))}] ${entry.direction} ${entry.opName}" +
                                (entry.note?.let { " ($it)" } ?: ""),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (entry.direction == "ERR") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = entry.hex,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}
