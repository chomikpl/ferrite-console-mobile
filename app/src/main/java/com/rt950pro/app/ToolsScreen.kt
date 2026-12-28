package com.rt950pro.app

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rt950pro.repo.BandProfiles
import com.rt950pro.repo.RfTools
import com.rt950pro.repo.formatMhz
import com.rt950pro.repo.parseMhzToHz
import com.rt950pro.session.SessionState
import java.util.Locale

@Composable
fun ToolsScreen(vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val lang = state.prefs.language
    val ready = state.isConnected && state.sessionState == SessionState.READY

    var rptRxInput by remember { mutableStateOf("145.6750") }
    var freqA by remember { mutableStateOf("145.6750") }
    var freqB by remember { mutableStateOf("145.0750") }
    var spacingStart by remember { mutableStateOf("446.00625") }
    var spacingEnd by remember { mutableStateOf("446.09375") }
    var spacingStepKhz by remember { mutableStateOf("12.5") }
    var convMhz by remember { mutableStateOf("145.5000") }
    var scanStart by remember { mutableStateOf("145.5000") }
    var scanEnd by remember { mutableStateOf("145.7000") }
    var scanStepKhz by remember { mutableStateOf("25") }
    var showDcs by remember { mutableStateOf(false) }
    var toneSearch by remember { mutableStateOf("") }
    var selectedRegion by remember { mutableStateOf("All") }
    var showFindReplace by remember { mutableStateOf(false) }
    var showMoveRange by remember { mutableStateOf(false) }
    var showDiff by remember { mutableStateOf(false) }
    var findText by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }
    var rangeFrom by remember { mutableStateOf("1") }
    var rangeTo by remember { mutableStateOf("10") }
    var rangeDest by remember { mutableStateOf("100") }

    val openCsvPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) vm.importFromUri(uri, isJson = false) }

    val rptSuggestion = remember(rptRxInput) {
        parseMhzToHz(rptRxInput).getOrNull()?.let { RfTools.suggestRepeaterShift(it) }
    }
    val txCount = state.logs.count { it.tag == LogTag.TX }
    val rxCount = state.logs.count { it.tag == LogTag.RX }
    val errCount = state.logs.count { it.tag == LogTag.ERR }
    val discCount = state.logs.count { it.tag == LogTag.BLE && it.message.contains("Closed", true) }
    val health = RfTools.BleLinkHealth(state.selectedRssi, txCount, rxCount, errCount, errCount, discCount)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            lang.tr("Narzędzia radiowe i kalkulatory RF", "Radio Tools & RF Calculators", "Радиоинструменты и RF-калькуляторы"),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    lang.tr("Narzędzia programowania radia", "Radio Programming Utilities", "Утилиты программирования"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "One-tap cleanup and templates for your local codeplug (all actions support Undo & auto-backup).",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = vm::compactChannelIndices, modifier = Modifier.weight(1f)) {
                        Text("Compact 1..N", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = vm::sortChannelsByFrequency, modifier = Modifier.weight(1f)) {
                        Text("Sort by Freq", fontSize = 11.sp)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = vm::removeDuplicateFrequencies, modifier = Modifier.weight(1f)) {
                        Text("Remove Dupes", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = vm::addStandardTemplates, modifier = Modifier.weight(1f)) {
                        Text("+ Templates", fontSize = 11.sp)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { showFindReplace = true }, modifier = Modifier.weight(1f)) {
                        Text("Find/Replace", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = { showMoveRange = true }, modifier = Modifier.weight(1f)) {
                        Text("Move Range", fontSize = 11.sp)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { showDiff = true }, modifier = Modifier.weight(1f)) {
                        Text("Local vs Radio Diff", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = { openCsvPicker.launch(arrayOf("text/*", "application/octet-stream")) }, modifier = Modifier.weight(1f)) {
                        Text("Import CSV", fontSize = 11.sp)
                    }
                }
            }
        }

        if (showFindReplace) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showFindReplace = false },
                title = { Text("Find & Replace Channel Names") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = findText, onValueChange = { findText = it }, label = { Text("Find") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = replaceText, onValueChange = { replaceText = it }, label = { Text("Replace with") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                },
                confirmButton = {
                    Button(onClick = { vm.findAndReplaceChannelNames(findText, replaceText); showFindReplace = false }) { Text("Apply") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { showFindReplace = false }) { Text("Cancel") }
                },
            )
        }
        if (showMoveRange) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showMoveRange = false },
                title = { Text("Move / Renumber Channel Range") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = rangeFrom, onValueChange = { rangeFrom = it.filter(Char::isDigit) }, label = { Text("From channel #") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = rangeTo, onValueChange = { rangeTo = it.filter(Char::isDigit) }, label = { Text("To channel #") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = rangeDest, onValueChange = { rangeDest = it.filter(Char::isDigit) }, label = { Text("Destination start #") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        vm.moveChannelRange(rangeFrom.toIntOrNull() ?: 1, rangeTo.toIntOrNull() ?: 1, rangeDest.toIntOrNull() ?: 1)
                        showMoveRange = false
                    }) { Text("Move") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { showMoveRange = false }) { Text("Cancel") }
                },
            )
        }
        if (showDiff) {
            val diff = vm.computeLocalVsBaselineDiff()
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showDiff = false },
                title = { Text("Local vs Radio Baseline Diff") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (!diff.hasChanges) {
                            Text("No changes compared to the last read/write baseline.")
                        } else {
                            diff.details.forEach { d ->
                                Text("• $d", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = { showDiff = false }) { Text("Close") }
                },
            )
        }

        // BLE Link health card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val gradeColor = when (health.grade) {
                    RfTools.LinkGrade.DOSKONALA, RfTools.LinkGrade.DOBRA -> Color(0xFF81C784)
                    RfTools.LinkGrade.SLABA -> Color(0xFFFFB74D)
                    else -> Color(0xFFE57373)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(lang.tr("Kondycja linku BLE", "BLE Link Health", "Качество связи BLE"), style = MaterialTheme.typography.titleSmall)
                    Text(health.grade.name, color = gradeColor, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Text(
                    text = "RSSI: ${health.rssiDbm?.let { "$it dBm" } ?: "n/a"} · TX: $txCount · RX: $rxCount · Err: $errCount · Disconn: $discCount",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Repeater offset calculator
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(lang.tr("Kalkulator offsetu przemiennika (IARU R1)", "Repeater Offset Calculator (IARU R1)", "Калькулятор сдвига ретранслятора"), style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = rptRxInput,
                    onValueChange = { rptRxInput = it },
                    label = { Text("RX (MHz)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                rptSuggestion?.let { s ->
                    Text(
                        text = "${s.bandLabel}\nRX: ${formatMhz(s.rxHz)} MHz  →  TX: ${formatMhz(s.txHz)} MHz (${s.duplex.name})",
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        // Frequency difference, spacing & unit converter
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(lang.tr("Różnica częstotliwości / krok / jednostki", "Frequency Difference, Spacing & Units", "Разность частот, шаг и единицы"), style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = freqA, onValueChange = { freqA = it }, label = { Text("F1 MHz") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = freqB, onValueChange = { freqB = it }, label = { Text("F2 MHz") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                val hzA = parseMhzToHz(freqA).getOrNull()
                val hzB = parseMhzToHz(freqB).getOrNull()
                if (hzA != null && hzB != null) {
                    val diffHz = hzA - hzB
                    Text(
                        text = "ΔF = ${String.format(Locale.US, "%.4f", diffHz / 1e6)} MHz (${diffHz / 1000.0} kHz / $diffHz Hz)",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                HorizontalDivider()
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = spacingStart, onValueChange = { spacingStart = it }, label = { Text("Start MHz") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = spacingEnd, onValueChange = { spacingEnd = it }, label = { Text("End MHz") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = spacingStepKhz, onValueChange = { spacingStepKhz = it }, label = { Text("Step kHz") }, singleLine = true, modifier = Modifier.weight(0.75f))
                }
                val sHz = parseMhzToHz(spacingStart).getOrNull()
                val eHz = parseMhzToHz(spacingEnd).getOrNull()
                val stHz = ((spacingStepKhz.replace(',', '.').toDoubleOrNull() ?: 12.5) * 1000.0).toLong()
                if (sHz != null && eHz != null && eHz >= sHz && stHz > 0) {
                    val count = ((eHz - sHz) / stHz) + 1
                    Text("Channels in range: $count (step ${stHz / 1000.0} kHz)", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider()
                OutlinedTextField(value = convMhz, onValueChange = { convMhz = it }, label = { Text("Unit Converter (enter MHz)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                parseMhzToHz(convMhz).getOrNull()?.let { hz ->
                    Text(
                        text = "$hz Hz  |  ${String.format(Locale.US, "%.3f", hz / 1e3)} kHz  |  ${String.format(Locale.US, "%.6f", hz / 1e6)} MHz  |  ${String.format(Locale.US, "%.6f", hz / 1e9)} GHz",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Quick VFO range scanner
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(lang.tr("Szybki skaner zakresu (VFO)", "Quick Range Scanner (VFO)", "Быстрый сканер диапазона"), style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = scanStart, onValueChange = { scanStart = it }, label = { Text("From MHz") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = scanEnd, onValueChange = { scanEnd = it }, label = { Text("To MHz") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = scanStepKhz, onValueChange = { scanStepKhz = it.filter(Char::isDigit) }, label = { Text("kHz") }, singleLine = true, modifier = Modifier.weight(0.6f))
                }
                val startHz = parseMhzToHz(scanStart).getOrNull() ?: 0L
                val endHz = parseMhzToHz(scanEnd).getOrNull() ?: 0L
                val stepHz = (scanStepKhz.toLongOrNull() ?: 25L) * 1000L
                val freqCount = RfTools.buildScanFrequencies(startHz, endHz, stepHz).size
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { vm.startRangeQuickScan(startHz, endHz, stepHz) },
                        enabled = ready && freqCount > 0 && !state.isBusy,
                        modifier = Modifier.weight(1f),
                    ) { Text("Scan ($freqCount steps)", fontSize = 12.sp) }
                    OutlinedButton(onClick = { vm.toggleSlotScan(false) }, enabled = ready) { Text("Stop") }
                }
            }
        }

        // Regional Band Plan Explorer
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(lang.tr("Eksplorator planów pasm (informacyjny)", "Regional Band Plan Explorer", "Справочник диапазонов"), style = MaterialTheme.typography.titleSmall)
                Text(
                    lang.tr(
                        "Dane referencyjne — zawsze weryfikuj lokalne przepisy przed nadawaniem.",
                        "Informational reference only — always verify local regulations before transmitting.",
                        "Справочные данные — проверяйте местные правила перед передачей.",
                    ),
                    fontSize = 10.sp,
                    color = FerriteColors.Amber,
                )
                val regions = remember { listOf("All") + BandProfiles.REGIONAL_PLANS.map { it.region }.distinct() }
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    regions.forEach { r -> ZoneChip(r, selectedRegion == r) { selectedRegion = r } }
                }
                BandProfiles.REGIONAL_PLANS
                    .filter { selectedRegion == "All" || it.region == selectedRegion }
                    .forEach { e ->
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${e.band} (${e.region})", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                Text(e.mode, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = FerriteColors.Blue)
                            }
                            Text("${e.rangeMhz} MHz · ${e.license} · ${e.note}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                    }
            }
        }

        // CTCSS / DCS lookup with search and polarity info
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        if (showDcs) "DCS Reference (104 codes · N/I polarity)" else "CTCSS Reference (50 standard tones)",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    OutlinedButton(onClick = { showDcs = !showDcs }) {
                        Text(if (showDcs) "CTCSS" else "DCS", fontSize = 11.sp)
                    }
                }
                OutlinedTextField(
                    value = toneSearch,
                    onValueChange = { toneSearch = it },
                    label = { Text(AppStrings.search(lang) + " (e.g. 88.5 / 023)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                val q = toneSearch.trim()
                val text = if (showDcs) {
                    RfTools.COMMON_DCS_CODES
                        .map { String.format(Locale.US, "D%03dN/I", it) }
                        .filter { q.isEmpty() || it.contains(q, ignoreCase = true) }
                        .joinToString("  ")
                } else {
                    RfTools.CTCSS_TENTHS
                        .map { String.format(Locale.US, "%d.%d", it / 10, it % 10) }
                        .filter { q.isEmpty() || it.contains(q, ignoreCase = true) }
                        .joinToString("  ")
                }
                Text(text.ifEmpty { "No matching tones." }, fontSize = 10.sp, lineHeight = 15.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
