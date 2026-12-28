package com.rt950pro.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rt950pro.protocol.Link
import com.rt950pro.session.SessionState

/**
 * Dedicated Settings subsection named exactly **Dev Tools**.
 * Keeps developer diagnostics separate from normal user settings.
 * Displays ONLY real measurements — never fabricated data.
 */
@Composable
fun DevToolsScreen(vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val ctx = LocalContext.current
    val lang = state.prefs.language
    val ready = state.isConnected && state.sessionState == SessionState.READY

    BackHandler { vm.selectMoreTab(MoreTab.SETTINGS) }

    var dashOpen by remember { mutableStateOf(true) }
    var commOpen by remember { mutableStateOf(false) }
    var liveDbgOpen by remember { mutableStateOf(false) }
    var perfOpen by remember { mutableStateOf(false) }
    var utilsOpen by remember { mutableStateOf(false) }
    var monitorFilter by remember { mutableStateOf<LogTag?>(null) }

    val saveReport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) vm.exportDebugReportToUri(uri)
    }
    val saveLogs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) vm.exportLogsToUri(uri)
    }

    val pkgInfo = remember(ctx) {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
    }
    val rt = Runtime.getRuntime()
    val heapUsedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
    val heapMaxMb = rt.maxMemory() / (1024 * 1024)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Header with clear Back action
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = { vm.selectMoreTab(MoreTab.SETTINGS) },
                    modifier = Modifier.heightIn(min = 44.dp),
                ) {
                    Text(AppStrings.backToSettings(lang), fontSize = 12.sp)
                }
                Text("Dev Tools", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
        }

        // Toggle exposing raw TX/RX hex across Logs/Connection/Channels
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        lang.tr("Pokaż surowe dane HEX w aplikacji", "Show raw HEX diagnostics across app"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        lang.tr("Domyślnie wyłączone dla zwykłego użytkownika", "Off by default for normal users"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = state.devToolsEnabled,
                    onCheckedChange = vm::setDevToolsEnabled,
                    modifier = Modifier.semantics { contentDescription = "Toggle raw hex diagnostics" },
                )
            }
        }

        // 1. Dev Tools Dashboard
        ExpandableSection(
            title = "Dev Tools Dashboard",
            expanded = dashOpen,
            onToggle = { dashOpen = !dashOpen },
        ) {
            DevRow("App version", pkgInfo?.versionName ?: "0.1.0")
            DevRow("Platform", "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            DevRow("Device", "${Build.MANUFACTURER} ${Build.MODEL}")
            DevRow("Transport API", "Android BLE GATT (FFE0/FFE1)")
            DevRow("BLE permission", if (state.hasBlePermission) "GRANTED" else "MISSING")
            DevRow("Bluetooth", if (state.bluetoothEnabled) "ON" else "OFF")
            DevRow("Link / Session", "${state.bleLinkState} / ${state.sessionState}")
            DevRow("Firmware", state.radioInfo?.version ?: state.lastHello?.version ?: "n/a")
            DevRow("Build", state.radioInfo?.buildName ?: "n/a")
            DevRow("Compression", "wantLz=false")
            DevRow("Web Serial / PWA", "N/A (native Android APK)")
        }

        // 2. Live Communication Monitor
        ExpandableSection(
            title = "Live Communication Monitor",
            expanded = commOpen,
            onToggle = { commOpen = !commOpen },
        ) {
            val m = state.commMetrics
            val sm = m.sessionMetrics
            DevRow("Active BT baud", "${state.currentRate} bps (FF31=${state.enableFf31Unlock})")
            DevRow("Negotiated MTU", m.negotiatedMtu?.let { "$it B (chunk=${m.currentChunkSize ?: 20} B)" } ?: "23 B (default)")
            DevRow("BLE conn priority", if (m.highPriorityActive) "HIGH (bulk)" else "BALANCED")
            DevRow("TX volume", "${m.txBytes} B (${m.txFrames} frames)")
            DevRow("RX volume", "${m.rxBytes} B (${m.rxFrames} frames)")
            DevRow("Requests / Retries", "${sm.requestCount} / ${sm.retryCount}")
            DevRow("Timeouts / Bad CRC", "${sm.timeoutCount} / ${sm.badFrameCount}")
            DevRow("RTT (last/avg/max)", if (sm.requestCount > 0) "${"%.1f".format(sm.lastRttMs)} / ${"%.1f".format(sm.avgRttMs)} / ${"%.1f".format(sm.maxRttMs)} ms" else "—")
            DevRow("Comm errors", "${m.errorCount}")
            DevRow("BLE pacing", m.currentBlePaceMs?.let { "$it ms" } ?: "n/a (not BLE)")
            DevRow("Last TX", if (m.lastWriteAtMs > 0) "${(System.currentTimeMillis() - m.lastWriteAtMs)} ms ago" else "—")
            DevRow("Last RX", if (m.lastReadAtMs > 0) "${(System.currentTimeMillis() - m.lastReadAtMs)} ms ago" else "—")
            DevRow("USB-serial cable", "unavailable (BLE-only build; HW CH340=115200)")

            Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = vm::toggleDevMonitorPaused, modifier = Modifier.weight(1f)) {
                    Text(if (state.devMonitorPaused) "Resume" else "Pause", fontSize = 11.sp)
                }
                OutlinedButton(onClick = vm::clearLogs, modifier = Modifier.weight(1f)) {
                    Text("Clear", fontSize = 11.sp)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(null, LogTag.TX, LogTag.RX, LogTag.BLE, LogTag.ERR).forEach { tag ->
                    val sel = monitorFilter == tag
                    Box(
                        modifier = Modifier
                            .background(
                                if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                RoundedCornerShape(6.dp),
                            )
                            .clickable { monitorFilter = tag }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            tag?.name ?: "ALL",
                            fontSize = 10.sp,
                            color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
            if (!state.devMonitorPaused) {
                val recent = state.logs
                    .filter { monitorFilter == null || it.tag == monitorFilter }
                    .takeLast(14)
                    .asReversed()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background, RoundedCornerShape(8.dp))
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    if (recent.isEmpty()) {
                        Text("No messages captured.", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        recent.forEach { e ->
                            val c = when (e.tag) {
                                LogTag.ERR -> FerriteColors.Red
                                LogTag.TX -> FerriteColors.Blue
                                LogTag.RX -> FerriteColors.Green
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Text("${e.timestamp} [${e.tag}] ${e.message}", fontSize = 9.sp, lineHeight = 12.sp, fontFamily = FontFamily.Monospace, color = c)
                        }
                    }
                }
            } else {
                Text("Monitor paused.", fontSize = 11.sp, color = FerriteColors.Amber)
            }
        }

        // 3. Live View Debugger
        ExpandableSection(
            title = "Live View Debugger",
            expanded = liveDbgOpen,
            onToggle = { liveDbgOpen = !liveDbgOpen },
        ) {
            val age = if (state.liveViewLastUpdateMs > 0L) {
                "${(System.currentTimeMillis() - state.liveViewLastUpdateMs) / 1000.0} s ago"
            } else "never"
            DevRow("Update state", state.liveViewStatus.name)
            DevRow("Subscribed", if (state.liveViewSubscribed) "YES (SUB_UI|SUB_STATE)" else "NO")
            DevRow("Last update", age)
            DevRow("Total updates", "${state.liveViewUpdates}")
            DevRow("Resyncs", "${state.liveViewResyncs}")
            DevRow("Screen ID", state.liveViewSnapshot?.screenId?.ifEmpty { "—" } ?: "—")
            DevRow("Elements", state.liveViewSnapshot?.let { "cards=${it.cards.size} rows=${it.rows.size} items=${it.items.size}" } ?: "—")
            state.liveViewError?.let { DevRow("Last error", it) }
            Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = vm::refreshLiveViewFallback, enabled = ready, modifier = Modifier.weight(1f)) {
                    Text("Refresh UI (0x33)", fontSize = 11.sp)
                }
                OutlinedButton(onClick = vm::startLiveViewStream, enabled = ready, modifier = Modifier.weight(1f)) {
                    Text("Re-subscribe", fontSize = 11.sp)
                }
            }
        }

        // 4. Performance Monitor
        ExpandableSection(
            title = "Performance Monitor",
            expanded = perfOpen,
            onToggle = { perfOpen = !perfOpen },
        ) {
            val rs = state.commMetrics.lastReadStats
            val ws = state.commMetrics.lastWriteStats
            DevRow("JVM heap used", "$heapUsedMb MB / $heapMaxMb MB")
            DevRow("Local / Radio / Written", "${state.channels.size} / ${state.radioInfo?.channelCount ?: "—"} / ${state.lastWrittenConfirmedCount}")
            DevRow("Zones (local / radio / max)", "${state.zones.size} / ${state.radioInfo?.zoneCount ?: "—"} / ${com.rt950pro.repo.ZoneRecord.MAX_ID}")
            DevRow("Read speed (target 15/s)", rs?.let { "${"%.1f".format(it.avgChPerSec)} ch/s avg · ${"%.1f".format(it.peakChPerSec)} peak" } ?: "not measured yet")
            DevRow("Last read stats", rs?.let { "${it.succeededCount} ch in ${it.durationMs} ms · ${it.bytesTransferred} B · ${it.errorCount} err" } ?: "—")
            DevRow("Write speed", ws?.let { "${"%.1f".format(it.avgChPerSec)} ch/s (${it.succeededCount} ok, ${it.failedCount} fail)" } ?: "not measured yet")
            DevRow("Last write duration", if (state.commMetrics.lastWriteDurationMs > 0) "${state.commMetrics.lastWriteDurationMs} ms" else "—")
            DevRow("Last import duration", if (state.commMetrics.lastImportDurationMs > 0) "${state.commMetrics.lastImportDurationMs} ms" else "—")
            DevRow("BLE adaptive pace", state.commMetrics.currentBlePaceMs?.let { "$it ms" } ?: "unavailable")
            DevRow("Log buffer", "${state.logs.size} / 300 entries")
            DevRow("Error history count", "${state.logs.count { it.tag == LogTag.ERR }}")
            DevRow("Frame rate (UI)", "not exposed by Compose runtime")
        }

        // 5. Logging & Developer Utilities
        ExpandableSection(
            title = "Developer Utilities",
            expanded = utilsOpen,
            onToggle = { utilsOpen = !utilsOpen },
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Ferrite Device Info", vm.buildDeviceSummaryText()))
                        vm.showToast(lang.tr("Skopiowano informacje o urządzeniu", "Device info copied"))
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Copy info", fontSize = 11.sp) }
                OutlinedButton(
                    onClick = { saveReport.launch("ferrite_debug_report.txt") },
                    modifier = Modifier.weight(1f),
                ) { Text("Debug report", fontSize = 11.sp) }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = vm::validateCurrentConfiguration,
                    modifier = Modifier.weight(1f),
                ) { Text("Validate config", fontSize = 11.sp) }
                OutlinedButton(
                    onClick = { saveLogs.launch("ferrite_logs.txt") },
                    modifier = Modifier.weight(1f),
                ) { Text("Export logs", fontSize = 11.sp) }
            }
            state.lastConfigValidation?.let {
                Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
            }
            Button(
                onClick = vm::runReadFormatProbe,
                enabled = ready && !state.isBusy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Run non-destructive format probe", fontSize = 12.sp) }

            if (state.lastProbeLines.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background, RoundedCornerShape(8.dp))
                        .padding(8.dp),
                ) {
                    state.lastProbeLines.forEach { line ->
                        Text(line, fontSize = 9.sp, fontFamily = FontFamily.Monospace, color = FerriteColors.Amber)
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Automatic 115200 bps when FF31 is available", style = MaterialTheme.typography.bodySmall)
                    Text("Experimental — requires reconnect", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = state.enableFf31Unlock, onCheckedChange = vm::setFf31Unlock, enabled = !state.isConnected)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.requestBaud(Link.BT_BAUD_DEFAULT) }, enabled = state.isConnected, modifier = Modifier.weight(1f)) {
                    Text("BT 9600", fontSize = 11.sp)
                }
                OutlinedButton(onClick = { vm.requestBaud(Link.BT_BAUD_FAST) }, enabled = state.isConnected, modifier = Modifier.weight(1f)) {
                    Text("BT 115200", fontSize = 11.sp)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Mock: simulate verify mismatch", style = MaterialTheme.typography.bodySmall)
                Switch(checked = state.mockSimulateMismatch, onCheckedChange = vm::setMockSimulateMismatch)
            }
        }
    }
}

@Composable
private fun ExpandableSection(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(if (expanded) "▲" else "▼", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (expanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun DevRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
    }
}
