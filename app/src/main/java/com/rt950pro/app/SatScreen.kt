package com.rt950pro.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rt950pro.repo.formatMhz
import com.rt950pro.sat.ObserverLocation
import com.rt950pro.sat.OfflineSatCatalog
import com.rt950pro.sat.SatCalculator
import com.rt950pro.session.SessionState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SatScreen(vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val lang = state.prefs.language
    val ctx = LocalContext.current
    var latText by remember(state.settings.observerLat) { mutableStateOf(state.settings.observerLat.toString()) }
    var lonText by remember(state.settings.observerLon) { mutableStateOf(state.settings.observerLon.toString()) }
    var showTleEditor by remember { mutableStateOf(false) }
    var satSearch by remember { mutableStateOf("") }
    var tleInput by remember(state.tleText) { mutableStateOf(state.tleText) }
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.US) }

    val openTle = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val txt = ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: return@rememberLauncherForActivityResult
        tleInput = txt
        vm.importTleText(txt)
    }

    val obs = ObserverLocation(
        latDeg = latText.replace(',', '.').toDoubleOrNull() ?: state.settings.observerLat,
        lonDeg = lonText.replace(',', '.').toDoubleOrNull() ?: state.settings.observerLon,
    )
    val nowMs = System.currentTimeMillis()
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
            lang.tr("Satelity (TLE offline + Doppler)", "Satellites (offline TLE + Doppler)", "Спутники (TLE офлайн + Доплер)"),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )

        OutlinedTextField(
            value = satSearch,
            onValueChange = { satSearch = it },
            label = { Text(AppStrings.search(lang) + " (ISS, SO-50, AO-91, NORAD)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = latText,
                onValueChange = { latText = it },
                label = { Text("Lat") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = lonText,
                onValueChange = { lonText = it },
                label = { Text("Lon") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { vm.updateObserverLocation(obs.latDeg, obs.lonDeg) }) {
                Text("OK")
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = vm::recomputeSatPasses, modifier = Modifier.weight(1f)) {
                Text(lang.tr("Licz przeloty", "Predict passes", "Расчёт пролётов"), fontSize = 12.sp)
            }
            OutlinedButton(onClick = { showTleEditor = !showTleEditor }, modifier = Modifier.weight(1f)) {
                Text(lang.tr("Zarządzaj TLE", "Manage TLE", "TLE"), fontSize = 12.sp)
            }
            OutlinedButton(onClick = { openTle.launch(arrayOf("text/*", "application/octet-stream")) }) {
                Text(lang.tr("Plik", "File", "Файл"), fontSize = 12.sp)
            }
        }

        if (showTleEditor) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = tleInput,
                        onValueChange = { tleInput = it },
                        label = { Text(lang.tr("Wklej TLE (2 lub 3 linie)", "Paste TLE (2 or 3 lines)", "Вставьте TLE (2 или 3 строки)")) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 180.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.importTleText(tleInput) }, modifier = Modifier.weight(1f)) { Text(lang.tr("Waliduj i zapisz", "Validate & Save", "Проверить")) }
                        OutlinedButton(onClick = vm::loadFallbackTles, modifier = Modifier.weight(1f)) { Text("Offline fallback") }
                    }
                }
            }
        }

        state.satBanner?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }

        val satQuery = satSearch.trim().lowercase(Locale.US)
        val filteredPasses = state.satPasses.filter {
            satQuery.isEmpty() || it.satelliteName.lowercase(Locale.US).contains(satQuery) || it.noradId.toString().contains(satQuery)
        }
        Text(lang.tr("Przeloty (najbliższe 24 h):", "Passes (next 24 h):", "Пролёты (следующие 24 ч):"), style = MaterialTheme.typography.titleSmall)
        if (filteredPasses.isEmpty()) {
            Text(
                lang.tr("Kliknij „Licz przeloty” dla wczytanych TLE (${state.tleElements.size}).", "Tap \"Predict passes\" for loaded TLEs (${state.tleElements.size}).", "Нажмите «Расчёт пролётов» (${state.tleElements.size} TLE)."),
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            filteredPasses.take(10).forEach { p ->
                val isStale = state.tleElements.firstOrNull { it.noradId == p.noradId }?.isStale(nowMs) == true
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${p.satelliteName} (#${p.noradId})", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "max ${String.format(Locale.US, "%.0f°", p.maxElevationDeg)} · ${p.durationSec / 60}m${p.durationSec % 60}s",
                                color = if (p.maxElevationDeg >= 30) Color(0xFF81C784) else Color(0xFFFFB74D),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                            )
                        }
                        Text(
                            text = "AOS ${fmt.format(Date(p.aosMs))} (${p.aosAzimuthDeg.toInt()}°) → LOS ${fmt.format(Date(p.losMs))} (${p.losAzimuthDeg.toInt()}°) · ${p.minRangeKm.toInt()} km",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (isStale) {
                            Text(
                                lang.tr("⚠ TLE starsze niż 14 dni (fallback offline).", "⚠ TLE older than 14 days (offline fallback).", "⚠ TLE старше 14 дней (офлайн)."),
                                fontSize = 10.sp,
                                color = Color(0xFFFFB74D),
                            )
                        }
                    }
                }
            }
        }

        Text(lang.tr("Kanały satelitarne i Doppler (teraz):", "Satellite presets & live Doppler:", "Спутниковые частоты и Доплер:"), style = MaterialTheme.typography.titleSmall)
        OfflineSatCatalog.PRESET_CHANNELS
            .filter { satQuery.isEmpty() || it.name.lowercase(Locale.US).contains(satQuery) || it.noradId.toString().contains(satQuery) }
            .forEach { preset ->
            val tle = state.tleElements.firstOrNull { it.noradId == preset.noradId }
            val look = tle?.let { SatCalculator.lookAngle(it, obs, nowMs) }
            val doppler = look?.dopplerHz(preset.downlinkHz)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${preset.name} (${preset.mode})", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "DL ${formatMhz(preset.downlinkHz)} MHz" +
                                (preset.uplinkHz?.let { " · UL ${formatMhz(it)}" } ?: "") +
                                (if (preset.toneNote.isNotEmpty()) " · ${preset.toneNote}" else ""),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (doppler != null) {
                            Text(
                                text = "El ${look.elevationDeg.toInt()}° · Δf=${if (doppler >= 0) "+" else ""}${doppler} Hz → ${formatMhz(look.dopplerAdjustedHz(preset.downlinkHz))} MHz",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFF64B5F6),
                            )
                        }
                    }
                    OutlinedButton(onClick = { vm.notifySatPresetSelected(preset.name, preset.downlinkHz) }, enabled = ready || true) {
                        Text("Podgląd", fontSize = 11.sp)
                    }
                }
            }
        }
    }
}
