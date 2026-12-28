package com.rt950pro.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rt950pro.repo.PowerLevel
import com.rt950pro.repo.formatMhz
import com.rt950pro.session.SessionState

/**
 * Full Ferrite Console internal radio settings screen inside Tools.
 * Settings are stored in the local profile & JSON backups and auto-refreshed on connect.
 */
@Composable
fun RadioSettingsScreen(vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val s = state.settings
    val ready = state.isConnected && state.sessionState == SessionState.READY

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Radio Settings", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "All Ferrite Console internal settings · auto-read on connect",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = vm::readAllOnConnect, enabled = ready && !state.isBusy) {
                Text("Read All", fontSize = 11.sp)
            }
        }

        // Live Radio State & Clock
        SettingsGroup("Live State & Clock") {
            state.radioState?.let { snap ->
                Text(
                    "Battery: ${snap.batteryPct}% (${snap.batteryMv} mV) · GPS: ${snap.gpsLabel} · TX=${snap.isTx} · DryTX=${snap.isDryTx}",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
                snap.slots.forEach { sl ->
                    Text(
                        "Slot ${sl.label}: ${formatMhz(sl.freqHz)} MHz ${sl.modeName}/${sl.powerName} ${sl.name}",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } ?: Text("Connect to read live radio state.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            state.radioClock?.let { clk ->
                Text("Clock: ${clk.utcSeconds} s UTC (${clk.sourceName})", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = vm::readRadioStateAndClock, enabled = ready && !state.isBusy, modifier = Modifier.weight(1f)) {
                    Text("Read State", fontSize = 12.sp)
                }
                OutlinedButton(onClick = vm::syncRadioClock, enabled = ready && !state.isBusy, modifier = Modifier.weight(1f)) {
                    Text("Sync Clock", fontSize = 12.sp)
                }
            }
        }

        // Squelch (FerriteFW Chip vs Software + Level)
        SettingsGroup("Squelch (FerriteFW)") {
            OptionStrip(
                label = "Squelch Mode",
                options = listOf("CHIP" to "Chip (default)", "SOFTWARE" to "Software"),
                selected = s.squelchMode,
                onSelect = { vm.updateSettings(s.copy(squelchMode = it)) },
            )
            StepperRow(
                label = "Squelch Level (SQL)",
                valueText = "${s.defaultSquelch}",
                onDec = { vm.updateSettings(s.copy(defaultSquelch = (s.defaultSquelch - 1).coerceAtLeast(0))) },
                onInc = { vm.updateSettings(s.copy(defaultSquelch = (s.defaultSquelch + 1).coerceAtMost(9))) },
            )
            ToggleRow("Tail Elimination (STE)", s.tailElimination) {
                vm.updateSettings(s.copy(tailElimination = it))
            }
        }

        // TX & Audio
        SettingsGroup("TX & Audio") {
            OptionStrip(
                label = "Default TX Power",
                options = PowerLevel.entries.map { it.name to it.name },
                selected = s.defaultPower.name,
                onSelect = { name -> vm.updateSettings(s.copy(defaultPower = PowerLevel.valueOf(name))) },
            )
            OptionStrip(
                label = "Timeout Timer (TOT)",
                options = listOf("0" to "Off", "30" to "30s", "60" to "60s", "120" to "120s", "180" to "180s"),
                selected = s.totSeconds.toString(),
                onSelect = { vm.updateSettings(s.copy(totSeconds = it.toInt())) },
            )
            StepperRow(
                label = "Mic Gain",
                valueText = "${s.micGain}",
                onDec = { vm.updateSettings(s.copy(micGain = (s.micGain - 1).coerceAtLeast(0))) },
                onInc = { vm.updateSettings(s.copy(micGain = (s.micGain + 1).coerceAtMost(9))) },
            )
            ToggleRow("Busy Channel Lockout (BCL)", s.busyChannelLockout) {
                vm.updateSettings(s.copy(busyChannelLockout = it))
            }
            ToggleRow("End Tone (Roger Beep)", s.endToneEnabled) {
                vm.updateSettings(s.copy(endToneEnabled = it))
            }
            OptionStrip(
                label = "Roger Tone Style",
                options = (0..3).map { it.toString() to if (it == 0) "Off" else "Tone $it" },
                selected = s.rogerToneIndex.coerceIn(0, 3).toString(),
                onSelect = { vm.updateSettings(s.copy(rogerToneIndex = it.toInt())) },
            )
            ToggleRow("Voice Compander", s.compander) {
                vm.updateSettings(s.copy(compander = it))
            }
            ToggleRow("Keypad Beep", s.beepEnabled) {
                vm.updateSettings(s.copy(beepEnabled = it))
            }
        }

        // VOX
        SettingsGroup("VOX") {
            ToggleRow("VOX Enabled", s.voxEnabled) {
                vm.updateSettings(s.copy(voxEnabled = it))
            }
            StepperRow(
                label = "VOX Sensitivity",
                valueText = "${s.voxLevel}",
                onDec = { vm.updateSettings(s.copy(voxLevel = (s.voxLevel - 1).coerceAtLeast(1))) },
                onInc = { vm.updateSettings(s.copy(voxLevel = (s.voxLevel + 1).coerceAtMost(9))) },
            )
            OptionStrip(
                label = "VOX Delay",
                options = listOf("500" to "0.5s", "1000" to "1.0s", "1500" to "1.5s", "2000" to "2.0s"),
                selected = s.voxDelayMs.toString(),
                onSelect = { vm.updateSettings(s.copy(voxDelayMs = it.toInt())) },
            )
        }

        // Display, Scan & Power
        SettingsGroup("Display, Scan & Power") {
            OptionStrip(
                label = "Channel Display Mode",
                options = listOf("NAME" to "Name", "FREQ" to "Frequency", "CH" to "Number"),
                selected = s.displayMode,
                onSelect = { vm.updateSettings(s.copy(displayMode = it)) },
            )
            OptionStrip(
                label = "Backlight Timeout",
                options = listOf("0" to "Always", "10" to "10s", "15" to "15s", "30" to "30s", "60" to "60s"),
                selected = s.backlightSeconds.toString(),
                onSelect = { vm.updateSettings(s.copy(backlightSeconds = it.toInt())) },
            )
            StepperRow(
                label = "Backlight Brightness",
                valueText = "${s.backlightLevel}/10",
                onDec = { vm.updateSettings(s.copy(backlightLevel = (s.backlightLevel - 1).coerceAtLeast(1))) },
                onInc = { vm.updateSettings(s.copy(backlightLevel = (s.backlightLevel + 1).coerceAtMost(10))) },
            )
            OptionStrip(
                label = "Scan Resume Mode",
                options = listOf("TO" to "Time (TO)", "CO" to "Carrier (CO)", "SE" to "Search (SE)"),
                selected = s.scanMode,
                onSelect = { vm.updateSettings(s.copy(scanMode = it)) },
            )
            OptionStrip(
                label = "Battery Save",
                options = listOf("OFF" to "Off", "AUTO" to "Auto", "1:2" to "1:2", "1:4" to "1:4"),
                selected = s.batterySaveMode,
                onSelect = { vm.updateSettings(s.copy(batterySaveMode = it)) },
            )
            ToggleRow("Dual Watch", s.dualWatch) {
                vm.updateSettings(s.copy(dualWatch = it))
            }
        }
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun OptionStrip(
    label: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEach { (value, text) ->
                val sel = selected == value
                Box(
                    modifier = Modifier
                        .background(
                            if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            RoundedCornerShape(8.dp),
                        )
                        .clickable { onSelect(value) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text,
                        fontSize = 11.sp,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun StepperRow(
    label: String,
    valueText: String,
    onDec: () -> Unit,
    onInc: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onDec) { Text("−") }
            Text(valueText, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = onInc) { Text("+") }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
