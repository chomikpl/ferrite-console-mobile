package com.rt950pro.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rt950pro.protocol.Link
import com.rt950pro.session.SessionState
import com.rt950pro.transport.ble.BleDeviceInfo
import com.rt950pro.transport.ble.BleLinkState
import com.rt950pro.transport.ble.requiredBlePermissions

@Composable
fun ConnectionScreen(vm: ConnectionViewModel = viewModel()) {
    val state by vm.ui.collectAsState()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        vm.refreshEnvironment()
        if (vm.ui.value.hasBlePermission && vm.ui.value.mode == TransportMode.BLE) {
            vm.startScan()
        }
    }

    LaunchedEffect(Unit) {
        vm.refreshEnvironment()
    }

    val scrollState = rememberScrollState()

    // Proper insets for tall edge-to-edge displays (1224x2720, Nothing Phone 4a):
    // statusBars + displayCutout on top, navigationBars + IME on bottom.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HeaderSection()

        ModeAndBleSection(
            state = state,
            onModeChange = vm::setMode,
            onRequestPermissions = { permissionLauncher.launch(requiredBlePermissions()) },
            onToggleScan = {
                if (state.isScanning) {
                    vm.stopScan()
                } else if (!state.hasBlePermission) {
                    permissionLauncher.launch(requiredBlePermissions())
                } else {
                    vm.startScan()
                }
            },
            onSelectDevice = vm::selectDevice,
            onToggleShowAllBle = vm::setShowAllBleDevices,
            onToggleFf31 = vm::setFf31Unlock,
            onToggleMockPin = vm::setMockRequirePin,
            onToggleMockMismatch = vm::setMockSimulateMismatch,
            onConnect = vm::connect,
            onDisconnect = vm::disconnect,
        )

        SessionDiagnosticsSection(
            state = state,
            onHello = vm::sendHello,
            onPinChange = vm::setPinInput,
            onAuth = vm::sendAuth,
            onBaud = vm::requestBaud,
            onOpenLive = { vm.navigateTo(AppRoute.ZONES) },
            onOpenChannels = { vm.navigateTo(AppRoute.CHANNELS) },
            onOpenAprs = { vm.selectToolsTab(ToolsTab.APRS) },
            onBleReadCheck = vm::runBleReadCheck,
        )

        MvpLimitsSection(
            onUnsupportedClick = vm::notifyUnsupportedBtFeature,
        )

        if (state.prefs.history.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Connection history", style = MaterialTheme.typography.titleSmall)
                        TextButton(onClick = vm::clearConnectionHistory) { Text("Clear", fontSize = 11.sp) }
                    }
                    state.prefs.history.take(5).forEach { h ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (h.mode == "BLE") {
                                        vm.setMode(TransportMode.BLE)
                                        vm.selectDevice(h.address)
                                    } else {
                                        vm.setMode(TransportMode.MOCK)
                                    }
                                }
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text(h.name ?: h.address, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                Text(
                                    "${h.mode} · ${h.firmware ?: "Ferrite"}" + (h.rssi?.let { " · $it dBm" } ?: ""),
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                h.address.takeLast(8),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        if (state.devToolsEnabled) {
            RawLogSection(
                logs = state.logs,
                onClear = vm::clearLogs,
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun HeaderSection() {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = "RT-950 Pro · Ferrite",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "Bluetooth LE connection to Radtel RT-950 Pro (FerriteFW)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ModeAndBleSection(
    state: ConnectionUiState,
    onModeChange: (TransportMode) -> Unit,
    onRequestPermissions: () -> Unit,
    onToggleScan: () -> Unit,
    onSelectDevice: (String) -> Unit,
    onToggleShowAllBle: (Boolean) -> Unit,
    onToggleFf31: (Boolean) -> Unit,
    onToggleMockPin: (Boolean) -> Unit,
    onToggleMockMismatch: (Boolean) -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Transport:",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                ModePill(
                    label = "Mock",
                    selected = state.mode == TransportMode.MOCK,
                    onClick = { onModeChange(TransportMode.MOCK) },
                )
                ModePill(
                    label = "BLE",
                    selected = state.mode == TransportMode.BLE,
                    onClick = { onModeChange(TransportMode.BLE) },
                )
            }

            if (state.mode == TransportMode.MOCK) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Simulate PIN lock (AUTH)", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Mock PIN: 1234",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = state.mockRequirePin,
                        onCheckedChange = onToggleMockPin,
                        enabled = !state.isConnected,
                    )
                }
                if (state.devToolsEnabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Simulate read-back verify mismatch", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Test mismatch dialog (1x power change)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = state.mockSimulateMismatch,
                            onCheckedChange = onToggleMockMismatch,
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (state.hasBlePermission) "BLE Permissions: OK" else "Missing BLE permissions",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.hasBlePermission) Color(0xFF81C784) else Color(0xFFE57373),
                        modifier = Modifier.weight(1f),
                    )
                    if (!state.hasBlePermission) {
                        OutlinedButton(onClick = onRequestPermissions) {
                            Text("Grant")
                        }
                    }
                    OutlinedButton(onClick = onToggleScan, enabled = !state.isBusy) {
                        Text(if (state.isScanning) "Stop Scan" else "Scan BLE")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Show all BLE devices", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Default filter: WALKIE-TALKIE only",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = state.showAllBleDevices,
                        onCheckedChange = onToggleShowAllBle,
                    )
                }

                val visibleDevices = if (state.showAllBleDevices) {
                    state.devices
                } else {
                    state.devices.filter { it.isRadioCandidate }
                }
                val hiddenCount = (state.devices.size - visibleDevices.size).coerceAtLeast(0)

                if (visibleDevices.isEmpty()) {
                    Text(
                        text = when {
                            state.isScanning && hiddenCount > 0 ->
                                "No WALKIE-TALKIE found ($hiddenCount other BLE hidden). Enable \"Show all BLE\" to inspect advertised names."
                            state.isScanning -> "Scanning for BLE radios..."
                            hiddenCount > 0 -> "$hiddenCount other BLE devices hidden. Enable \"Show all BLE\" or scan again."
                            else -> "No devices found. Tap \"Scan BLE\"."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        visibleDevices.take(10).forEach { dev ->
                            DeviceRow(
                                device = dev,
                                selected = dev.address == state.selectedAddress,
                                onClick = { onSelectDevice(dev.address) },
                            )
                        }
                        if (hiddenCount > 0) {
                            Text(
                                text = "Ukryto $hiddenCount innych urządzeń BLE.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (state.devToolsEnabled) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("FF31 115200 bps fast mode (optional)", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Default OFF (uses reliable 9600 bps). Enable only if your radio supports FF31.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = state.enableFf31Unlock,
                            onCheckedChange = onToggleFf31,
                            enabled = !state.isConnected,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onConnect,
                    enabled = !state.isBusy && !state.isConnected &&
                        (state.mode == TransportMode.MOCK || state.selectedAddress != null),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (state.mode == TransportMode.MOCK) "Connect Mock" else "Connect BLE")
                }
                OutlinedButton(
                    onClick = onDisconnect,
                    enabled = state.isConnected || state.bleLinkState == BleLinkState.RECONNECTING,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Disconnect")
                }
            }

            state.statusBanner?.let { banner ->
                Text(
                    text = banner,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun ModePill(label: String, selected: Boolean, onClick: () -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(10.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 7.dp),
    ) {
        Text(text = label, color = fg, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun DeviceRow(device: BleDeviceInfo, selected: Boolean, onClick: () -> Unit) {
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
    val bgColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bgColor, RoundedCornerShape(10.dp))
            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = device.name ?: "(bez nazwy)",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (device.isRadioCandidate) {
                    val badge = if (device.serviceUuids.any { it.startsWith("0000ffe0-") || it.startsWith("0000ffe1-") }) {
                        "FFE0"
                    } else if (device.serviceUuids.any { it.startsWith("0000ff31-") }) {
                        "FF31"
                    } else {
                        "RADIO"
                    }
                    Text(
                        text = badge,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF81C784),
                        modifier = Modifier
                            .background(Color(0xFF1A3320), RoundedCornerShape(4.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            Text(
                text = device.address,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "${device.rssi} dBm",
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SessionDiagnosticsSection(
    state: ConnectionUiState,
    onHello: () -> Unit,
    onPinChange: (String) -> Unit,
    onAuth: () -> Unit,
    onBaud: (Int) -> Unit,
    onOpenLive: () -> Unit,
    onOpenChannels: () -> Unit,
    onOpenAprs: () -> Unit,
    onBleReadCheck: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Session Status (HELLO / AUTH / PIN)", style = MaterialTheme.typography.titleSmall)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusBadge(
                    label = "BLE",
                    value = state.bleLinkState.name,
                    accent = when (state.bleLinkState) {
                        BleLinkState.CONNECTED -> Color(0xFF81C784)
                        BleLinkState.CONNECTING, BleLinkState.RECONNECTING -> Color(0xFFFFB74D)
                        BleLinkState.DISCONNECTED, BleLinkState.CLOSED -> Color(0xFF90A4AE)
                    },
                    modifier = Modifier.weight(1f),
                )
                StatusBadge(
                    label = "SESSION",
                    value = state.sessionState.name,
                    accent = when (state.sessionState) {
                        SessionState.READY -> Color(0xFF81C784)
                        SessionState.NEEDS_AUTH -> Color(0xFFFFB74D)
                        SessionState.IDLE -> Color(0xFF64B5F6)
                        SessionState.CLOSED -> Color(0xFF90A4AE)
                    },
                    modifier = Modifier.weight(1f),
                )
                StatusBadge(
                    label = "BT RATE",
                    value = "${state.currentRate}",
                    accent = Color(0xFF64B5F6),
                    modifier = Modifier.weight(1f),
                )
            }

            state.lastHello?.let { h ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Firmware: ${h.version ?: h.name ?: "Ferrite"}" +
                            if (h.authorised == false) " · wymaga PIN" else " · gotowy",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (state.devToolsEnabled) {
                        Text(
                            text = "HELLO: ${h.status} | wantLz=false | build=${h.build?.let { "0x${it.toString(16)}" } ?: "-"} caps=0x${h.caps.toString(16)} layout=${h.layoutOwn ?: "?"}/${h.layoutFound ?: "?"} gen=${h.listsGen ?: "-"}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onHello,
                    enabled = state.isConnected && !state.isBusy,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Handshake (HELLO)")
                }
                if (state.devToolsEnabled) {
                    OutlinedButton(
                        onClick = { onBaud(Link.BT_BAUD_DEFAULT) },
                        enabled = state.isConnected && !state.isBusy,
                    ) {
                        Text("9600")
                    }
                    OutlinedButton(
                        onClick = { onBaud(Link.BT_BAUD_FAST) },
                        enabled = state.isConnected && !state.isBusy,
                    ) {
                        Text("115200")
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = state.pinInput,
                    onValueChange = onPinChange,
                    label = { Text("PIN (4–6 cyfr)") },
                    singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = onAuth,
                    enabled = state.isConnected && !state.isBusy && state.pinInput.length in 4..6,
                    colors = if (state.sessionState == SessionState.NEEDS_AUTH) {
                        ButtonDefaults.buttonColors(containerColor = Color(0xFFF57C00))
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                ) {
                    Text("AUTH")
                }
            }

            if (state.isWeakRssi) {
                Text(
                    text = "⚠ Słaby sygnał BLE (${state.selectedRssi} dBm) — nie zaleca się zapisu.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFFFB74D),
                )
            }

            if (state.mode == TransportMode.BLE) {
                OutlinedButton(
                    onClick = onBleReadCheck,
                    enabled = state.isConnected && state.sessionState == SessionState.READY && !state.isBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (state.bleReadCheckStatus == BleReadCheckStatus.RUNNING) "Checking BLE read…" else "Quick BLE read check")
                }
                state.bleReadCheckMessage?.let { message ->
                    val color = when (state.bleReadCheckStatus) {
                        BleReadCheckStatus.OK -> Color(0xFF81C784)
                        BleReadCheckStatus.DEGRADED -> Color(0xFFFFB74D)
                        BleReadCheckStatus.FAILED -> Color(0xFFEF9A9A)
                        BleReadCheckStatus.IDLE, BleReadCheckStatus.RUNNING -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(message, style = MaterialTheme.typography.bodySmall, color = color)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Button(
                    onClick = onOpenLive,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Zones", fontSize = 12.sp, maxLines = 1)
                }
                OutlinedButton(
                    onClick = onOpenChannels,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Channels (${state.channels.size})", fontSize = 12.sp, maxLines = 1)
                }
                OutlinedButton(
                    onClick = onOpenAprs,
                ) {
                    Text("APRS", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MvpLimitsSection(onUnsupportedClick: (String) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2118)),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "BLE Transport Capabilities & Limits",
                style = MaterialTheme.typography.titleSmall,
                color = Color(0xFFFFB74D),
            )
            Text(
                text = "• Native BLE GATT (BT513: 9600 bps default / 115200 bps via FF31 unlock). USB cable (CH340/PL2303 @ 115200 bps) is not active in this BLE build.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFE0CFC0),
            )
            Text(
                text = "• RX audio streaming (AUDIO 0x56–0x58) is disabled over BLE.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFE0CFC0),
            )
            Text(
                text = "• STOCK_RESTORE (0x60) is blocked over BLE for safety (requires USB cable).",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFE0CFC0),
            )
            OutlinedButton(onClick = { onUnsupportedClick("STOCK_RESTORE") }) {
                Text("STOCK_RESTORE (USB required)")
            }
        }
    }
}

@Composable
private fun RawLogSection(
    logs: List<RawLogEntry>,
    onClear: () -> Unit,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            listState.animateScrollToItem(logs.lastIndex)
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF101318)),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Logi RAW (${logs.size})",
                    style = MaterialTheme.typography.titleSmall,
                )
                TextButton(onClick = onClear) {
                    Text("Wyczyść")
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 160.dp, max = 280.dp)
                    .background(Color(0xFF0A0C10), RoundedCornerShape(8.dp))
                    .border(1.dp, Color(0xFF262C36), RoundedCornerShape(8.dp))
                    .padding(8.dp),
            ) {
                if (logs.isEmpty()) {
                    Text(
                        text = "Brak wpisów.",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFF6B7280),
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        items(logs, key = { it.id }) { entry ->
                            val tagColor = when (entry.tag) {
                                LogTag.TX -> Color(0xFF64B5F6)
                                LogTag.RX -> Color(0xFF81C784)
                                LogTag.BLE -> Color(0xFFBA68C8)
                                LogTag.SYS -> Color(0xFFE0E0E0)
                                LogTag.ERR -> Color(0xFFE57373)
                            }
                            Text(
                                text = "${entry.timestamp} [${entry.tag}] ${entry.message}",
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                fontFamily = FontFamily.Monospace,
                                color = tagColor,
                            )
                        }
                    }
                }
            }
        }
    }
}
