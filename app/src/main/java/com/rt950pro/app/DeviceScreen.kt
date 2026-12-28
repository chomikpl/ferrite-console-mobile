package com.rt950pro.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rt950pro.repo.formatMhz
import com.rt950pro.session.SessionState

/**
 * Dedicated Device Management screen showing ONLY genuine fields read from `HELLO`, `INFO (0x02)`,
 * `STATE (0x34)`, and `CLOCK (0x63)`. Never displays fabricated values.
 */
@Composable
fun DeviceScreen(vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val lang = state.prefs.language
    val ready = state.isConnected && state.sessionState == SessionState.READY

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = AppStrings.deviceTitle(lang),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(lang.tr("Identyfikacja i firmware", "Identification & firmware"), style = MaterialTheme.typography.titleSmall)
                if (!ready) {
                    Text(
                        text = lang.tr(
                            "Brak aktywnej sesji. Połącz się z radiem, aby odczytać rzeczywiste dane INFO / STATE.",
                            "No active session. Connect to a radio to read real INFO / STATE data.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = vm::openConnectionScreen) {
                        Text(lang.tr("Przejdź do połączenia", "Go to Connection"))
                    }
                } else {
                    InfoRow(lang.tr("Interfejs", "Interface"), if (state.mode == TransportMode.BLE) "Bluetooth LE (FFE0/FFE1)" else "Mock")
                    InfoRow(lang.tr("Stan sesji", "Session state"), state.sessionState.name)
                    state.lastHello?.let { h ->
                        InfoRow(lang.tr("Protokół", "Protocol"), h.protocol?.toString() ?: "—")
                        InfoRow(lang.tr("Max ramka", "Max payload"), h.maxPayload?.let { "$it B" } ?: "—")
                        InfoRow(lang.tr("Kompresja LZ", "LZ compression"), "false (wantLz=false)")
                    }
                    state.radioInfo?.let { info ->
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        InfoRow("Firmware", info.version)
                        InfoRow(lang.tr("Znak wywoławczy", "Callsign"), info.callsign.ifBlank { "—" })
                        InfoRow(lang.tr("Wariant buildu", "Build variant"), buildString {
                            append(info.buildName)
                            if (info.isBenchBuild) append(" · bench")
                            if (info.isUnofficialBuild) append(" · unofficial")
                        })
                        InfoRow(lang.tr("Kanały w radiu", "Channels stored"), "${info.channelCount}")
                        InfoRow(lang.tr("Strefy w radiu", "Zones stored"), "${info.zoneCount}")
                        InfoRow(lang.tr("Presety", "Presets"), "${info.presetCount}")
                        InfoRow(lang.tr("Region", "Region"), "${info.region}")
                        if (state.devToolsEnabled) {
                            info.uidHex?.let { InfoRow("UID", it) }
                            InfoRow("Layout", "${info.layoutOwn ?: "?"}/${info.layoutFound ?: "?"} gen=${info.listsGen ?: "-"}")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                vm.refreshDeviceInfo()
                                vm.readRadioStateAndClock()
                            },
                            enabled = !state.isBusy,
                            modifier = Modifier.weight(1f),
                        ) { Text(lang.tr("Odśwież", "Refresh"), fontSize = 12.sp) }
                        OutlinedButton(onClick = vm::disconnect, modifier = Modifier.weight(1f)) {
                            Text(lang.tr("Rozłącz", "Disconnect"), fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // Live state & clock card
        if (ready) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(lang.tr("Stan i zegar (STATE / CLOCK)", "State & clock (STATE / CLOCK)"), style = MaterialTheme.typography.titleSmall)
                    state.radioState?.let { snap ->
                        InfoRow(lang.tr("Bateria", "Battery"), "${snap.batteryPct}% (${snap.batteryMv} mV)")
                        InfoRow("GPS", snap.gpsLabel)
                        InfoRow(lang.tr("Blokada klawiszy", "Key lock"), if (snap.isLocked) "ON" else "OFF")
                        if (snap.isDryTx) InfoRow("Dry TX", "ON (PA = 0)")
                        snap.slots.forEach { sl ->
                            InfoRow(
                                "Slot ${sl.label}",
                                "${formatMhz(sl.freqHz)} MHz · ${sl.modeName}/${sl.powerName}" +
                                    if (sl.name.isNotBlank()) " · ${sl.name}" else "",
                            )
                        }
                    } ?: Text(
                        lang.tr("Brak odczytanego STATE — naciśnij „Odśwież”.", "No STATE read yet — tap Refresh."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    state.radioClock?.let { clk ->
                        InfoRow(lang.tr("Zegar UTC", "Clock UTC"), "${clk.utcSeconds} s (${clk.sourceName})")
                    }
                    OutlinedButton(onClick = vm::syncRadioClock, enabled = !state.isBusy, modifier = Modifier.fillMaxWidth()) {
                        Text(lang.tr("Synchronizuj zegar radia z telefonu", "Sync radio clock from phone"), fontSize = 12.sp)
                    }
                }
            }
        }

        // Real capabilities summary
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(lang.tr("Możliwości po Bluetooth LE", "Capabilities over Bluetooth LE"), style = MaterialTheme.typography.titleSmall)
                InfoRow("Live View", lang.tr("Tak (SUB_UI + fallback UI)", "Yes (SUB_UI + UI fallback)"))
                InfoRow(lang.tr("Kanały / Strefy", "Channels / Zones"), lang.tr("Tak (READ_MANY5 / WRITE_MANY)", "Yes (READ_MANY5 / WRITE_MANY)"))
                InfoRow("APRS", lang.tr("Tak (HEARD / MSGS / BEACON)", "Yes (HEARD / MSGS / BEACON)"))
                InfoRow(lang.tr("Audio RX", "RX Audio"), lang.tr("Nie (wymaga kabla USB)", "No (USB cable required)"))
                InfoRow("STOCK_RESTORE", lang.tr("Nie (wymaga kabla USB)", "No (USB cable required)"))
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)
    }
}
