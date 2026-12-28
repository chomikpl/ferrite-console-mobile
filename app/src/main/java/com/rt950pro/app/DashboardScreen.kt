package com.rt950pro.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rt950pro.session.SessionState
import com.rt950pro.transport.ble.BleLinkState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Ferrite Console Mobile Dashboard: shows ONLY genuine device telemetry and real app state.
 * Never fabricates battery, RSSI, firmware, or radio state when disconnected.
 */
@Composable
fun DashboardScreen(vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val lang = state.prefs.language
    val compact = state.prefs.density == AppDensity.COMPACT
    val pad = if (compact) 12.dp else 16.dp
    val gap = if (compact) 8.dp else 12.dp
    val ready = state.isConnected && state.sessionState == SessionState.READY
    val timeFmt = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = pad, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        // Brand Header
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Ferrite Console Mobile",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                StatusDot(
                    color = when {
                        ready -> FerriteColors.Green
                        state.bleLinkState == BleLinkState.RECONNECTING || state.isBusy -> FerriteColors.Amber
                        state.sessionState == SessionState.NEEDS_AUTH -> FerriteColors.Amber
                        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    },
                )
            }
            Text(
                text = lang.tr("Radtel RT-950 Pro · towarzysz BLE dla firmware Ferrite", "Radtel RT-950 Pro · BLE companion for Ferrite firmware"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // Primary Connection Status Card
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    1.dp,
                    if (ready) FerriteColors.Green.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                    RoundedCornerShape(14.dp),
                ),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(14.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                ready -> AppStrings.connected(lang)
                                state.bleLinkState == BleLinkState.RECONNECTING -> AppStrings.reconnecting(lang)
                                state.sessionState == SessionState.NEEDS_AUTH -> AppStrings.pinRequired(lang)
                                state.isConnected -> AppStrings.linkOpen(lang)
                                else -> AppStrings.disconnected(lang)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val subtitle = when {
                            ready -> state.radioInfo?.callsign?.takeIf { it.isNotBlank() }?.let { "$it · " }.orEmpty() +
                                (state.radioInfo?.version ?: state.lastHello?.version ?: "Ferrite")
                            state.prefs.lastDeviceName != null -> lang.tr(
                                "Ostatnie: ${state.prefs.lastDeviceName}",
                                "Last: ${state.prefs.lastDeviceName}",
                            )
                            else -> lang.tr("Wybierz radio RT-950 Pro po Bluetooth LE", "Select an RT-950 Pro radio over Bluetooth LE")
                        }
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (state.isConnected) {
                        OutlinedButton(onClick = vm::disconnect) {
                            Text(AppStrings.disconnect(lang), fontSize = 12.sp)
                        }
                    } else if (state.prefs.lastDeviceAddress != null) {
                        Button(onClick = vm::connectLastDevice, enabled = !state.isBusy) {
                            Text(AppStrings.connect(lang), fontSize = 12.sp)
                        }
                    } else {
                        Button(onClick = vm::openConnectionScreen) {
                            Text(AppStrings.connect(lang) + " BLE", fontSize = 12.sp)
                        }
                    }
                }

                // Real telemetry chips ONLY when obtained from radio
                val chips = buildList<Pair<String, String>> {
                    state.radioInfo?.let { info ->
                        add(lang.tr("Kanały", "Channels") to "${info.channelCount}")
                        add(lang.tr("Strefy", "Zones") to "${info.zoneCount}")
                        add(lang.tr("Build", "Build") to info.buildName)
                    }
                    state.radioState?.let { st ->
                        add(lang.tr("Bateria", "Battery") to "${st.batteryPct}%")
                        add("GPS" to st.gpsLabel)
                    }
                    if (state.mode == TransportMode.BLE && state.selectedRssi != null) {
                        add("RSSI" to "${state.selectedRssi} dBm")
                    }
                }
                if (chips.isNotEmpty()) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        chips.take(4).forEach { (k, v) ->
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                            ) {
                                Text(k, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                Text(v, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }

                if (state.isWeakRssi) {
                    Text(
                        text = lang.tr(
                            "⚠ Słaby sygnał BLE (${state.selectedRssi} dBm). Podejdź bliżej radia przed zapisem.",
                            "⚠ Weak BLE signal (${state.selectedRssi} dBm). Move closer before writing.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = FerriteColors.Amber,
                    )
                }

                state.prefs.lastConnectedAtMs?.let { ts ->
                    Text(
                        text = lang.tr("Ostatnie połączenie: ${timeFmt.format(Date(ts))}", "Last connected: ${timeFmt.format(Date(ts))}"),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Quick Actions Grid (mobile-friendly touch targets)
        Text(
            text = AppStrings.quickActions(lang),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickActionCard(
                title = "Live View",
                subtitle = if (ready) lang.tr("Podgląd na żywo", "Live mirror") else lang.tr("Wymaga połączenia", "Connect first"),
                accent = FerriteColors.Blue,
                modifier = Modifier.weight(1f),
                onClick = { vm.navigateTo(AppRoute.ZONES) },
            )
            QuickActionCard(
                title = lang.tr("Kanały", "Channels"),
                subtitle = lang.tr("${state.channels.size} w pamięci aplikacji", "${state.channels.size} loaded"),
                accent = FerriteColors.Green,
                modifier = Modifier.weight(1f),
                onClick = { vm.navigateTo(AppRoute.CHANNELS) },
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickActionCard(
                title = lang.tr("Dev Tools", "Dev Tools", "Dev Tools"),
                subtitle = lang.tr("Diagnostyka i logi", "Diagnostics & logs", "Диагностика и логи"),
                accent = FerriteColors.Amber,
                modifier = Modifier.weight(1f),
                onClick = { vm.selectMoreTab(MoreTab.DEVICE) },
            )
            QuickActionCard(
                title = lang.tr("Połączenie", "Connection"),
                subtitle = lang.tr("Skan BLE / Mock", "BLE scan / Mock"),
                accent = FerriteColors.Violet,
                modifier = Modifier.weight(1f),
                onClick = { vm.selectMoreTab(MoreTab.CONNECTION) },
            )
        }

        // Additional sections shortcut strip
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.selectToolsTab(ToolsTab.APRS) }, modifier = Modifier.weight(1f)) {
                Text("APRS", fontSize = 12.sp)
            }
            OutlinedButton(onClick = { vm.selectToolsTab(ToolsTab.RF) }, modifier = Modifier.weight(1f)) {
                Text(AppStrings.tabRf(lang), fontSize = 12.sp)
            }
            OutlinedButton(onClick = { vm.navigateTo(AppRoute.BACKUPS) }, modifier = Modifier.weight(1f)) {
                Text(AppStrings.navBackups(lang), fontSize = 12.sp)
            }
        }

        // Recent real activity (non-raw-hex summary)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(AppStrings.recentActivity(lang), style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = AppStrings.viewLogs(lang),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { vm.selectMoreTab(MoreTab.LOGS) },
                    )
                }
                val visibleLogs = state.logs
                    .filter { it.tag == LogTag.SYS || it.tag == LogTag.ERR || it.tag == LogTag.BLE }
                    .takeLast(5)
                    .reversed()
                if (visibleLogs.isEmpty()) {
                    Text(
                        text = AppStrings.noEvents(lang),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    visibleLogs.forEach { entry ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = entry.timestamp.substringBefore('.'),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = entry.message,
                                fontSize = 12.sp,
                                color = if (entry.tag == LogTag.ERR) FerriteColors.Red else MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickActionCard(
    title: String,
    subtitle: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Card(
        modifier = modifier
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusDot(accent)
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun StatusDot(color: Color, sizeDp: Int = 9) {
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(color),
    )
}
