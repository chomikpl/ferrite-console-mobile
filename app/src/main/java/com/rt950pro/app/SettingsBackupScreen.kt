package com.rt950pro.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rt950pro.protocol.Link
import com.rt950pro.repo.PowerLevel
import com.rt950pro.repo.formatMhz
import com.rt950pro.session.SessionState

@Composable
fun SettingsBackupScreen(vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val lang = state.prefs.language
    val ready = state.isConnected && state.sessionState == SessionState.READY
    var search by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    val q = search.trim().lowercase()

    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportFullBackupToUri(uri)
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.previewBackupImportFromUri(uri)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(AppStrings.settingsTitle(lang), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))) {
            Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("App updates", style = MaterialTheme.typography.titleSmall)
                    Text("Checks ${state.updateChannel.name.lowercase()} releases. Downloads start only after you press UPDATE.", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(UpdateChannel.BETA, UpdateChannel.STABLE).forEach { channel ->
                            val selected = state.updateChannel == channel
                            OutlinedButton(onClick = { vm.setUpdateChannel(channel) }) {
                                Text(if (selected) "✓ ${channel.name}" else channel.name)
                            }
                        }
                    }
                }
                OutlinedButton(onClick = { vm.checkForUpdate(manual = true) }) { Text("CHECK") }
            }
        }

        androidx.compose.material3.OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            label = { Text(AppStrings.searchSettings(lang)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        // App Preferences (Theme, Density, Language PL/EN/RU, Auto-reconnect)
        if (q.isEmpty() || "wygląd theme jasny ciemny density language język язык polski english русский auto reconnect".contains(q)) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(AppStrings.appearanceTitle(lang), style = MaterialTheme.typography.titleSmall)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(AppThemeMode.DARK to AppStrings.dark(lang), AppThemeMode.LIGHT to AppStrings.light(lang)).forEach { (mode, lbl) ->
                        val sel = state.prefs.themeMode == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                                .clickable { vm.setThemeMode(mode) }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(lbl, fontSize = 12.sp, color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface) }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(AppDensity.COMFORTABLE to AppStrings.comfortable(lang), AppDensity.COMPACT to AppStrings.compact(lang)).forEach { (d, lbl) ->
                        val sel = state.prefs.density == d
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                                .clickable { vm.setDensity(d) }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(lbl, fontSize = 12.sp, color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface) }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Language", style = MaterialTheme.typography.bodyMedium)
                    Text("English", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(AppStrings.autoReconnect(lang), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = state.prefs.autoReconnectEnabled, onCheckedChange = vm::setAutoReconnectEnabled)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = vm::replayOnboarding, modifier = Modifier.weight(1f)) {
                        Text(AppStrings.tutorial(lang), fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = vm::resetAppPreferences, modifier = Modifier.weight(1f)) {
                        Text(AppStrings.resetPrefs(lang), fontSize = 12.sp)
                    }
                }
            }
        }
        }

        // Live Ferrite STATE & CLOCK
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(lang.tr("Stan radia (STATE 0x34 / CLOCK 0x63)", "Radio State (STATE 0x34 / CLOCK 0x63)", "Состояние радио (STATE / CLOCK)"), style = MaterialTheme.typography.titleSmall)
                state.radioState?.let { snap ->
                    Text(
                        text = lang.tr(
                            "Bateria: ${snap.batteryPct}% (${snap.batteryMv} mV) · GPS: ${snap.gpsLabel} · TX=${snap.isTx} · DryTX=${snap.isDryTx}",
                            "Battery: ${snap.batteryPct}% (${snap.batteryMv} mV) · GPS: ${snap.gpsLabel} · TX=${snap.isTx} · DryTX=${snap.isDryTx}",
                            "Батарея: ${snap.batteryPct}% (${snap.batteryMv} mV) · GPS: ${snap.gpsLabel} · TX=${snap.isTx} · DryTX=${snap.isDryTx}",
                        ),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    snap.slots.forEach { sl ->
                        Text(
                            text = "Slot ${sl.label}: ${formatMhz(sl.freqHz)} MHz ${sl.modeName}/${sl.powerName} ${sl.name}",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } ?: Text(
                    lang.tr("Brak odczytanego stanu. Kliknij „Odczytaj STATE”.", "No state read yet. Tap \"Read STATE\".", "Состояние не считано. Нажмите «Читать STATE»."),
                    style = MaterialTheme.typography.bodySmall,
                )
                state.radioClock?.let { clk ->
                    Text(lang.tr("Zegar radia", "Radio clock", "Часы радио") + ": ${clk.utcSeconds} s UTC (${clk.sourceName})", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::readRadioStateAndClock, enabled = ready && !state.isBusy, modifier = Modifier.weight(1f)) {
                        Text(lang.tr("Odczytaj STATE", "Read STATE", "Читать STATE"), fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = vm::syncRadioClock, enabled = ready && !state.isBusy, modifier = Modifier.weight(1f)) {
                        Text(lang.tr("Synchronizuj zegar", "Sync Clock", "Синхр. часы"), fontSize = 12.sp)
                    }
                }
            }
        }

        // Editable internal radio parameters (FerriteFW profile / backup)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Radio Settings moved to Tools → Radio Settings", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { vm.selectToolsTab(ToolsTab.RADIO_SETTINGS) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Open Radio Settings", fontSize = 12.sp)
                }
                Text(lang.tr("Moc domyślna", "Default TX power", "Мощность TX"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PowerLevel.entries.forEach { p ->
                        val sel = state.settings.defaultPower == p
                        Box(
                            modifier = Modifier
                                .background(
                                    if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable { vm.updateSettings(state.settings.copy(defaultPower = p)) }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(p.name, fontSize = 12.sp, color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
                Text(lang.tr("Tryb blokady szumów (FerriteFW)", "Squelch mode (FerriteFW)", "Режим шумоподавления"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("CHIP" to "Chip (default)", "SOFTWARE" to "Software").forEach { (mode, label) ->
                        val sel = state.settings.squelchMode == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(
                                    if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable { vm.updateSettings(state.settings.copy(squelchMode = mode)) }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(label, fontSize = 11.sp, color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(lang.tr("Poziom SQL", "Squelch level", "Уровень SQL"), style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { vm.updateSettings(state.settings.copy(defaultSquelch = (state.settings.defaultSquelch - 1).coerceAtLeast(0))) }) { Text("−") }
                        Text("${state.settings.defaultSquelch}", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                        OutlinedButton(onClick = { vm.updateSettings(state.settings.copy(defaultSquelch = (state.settings.defaultSquelch + 1).coerceAtMost(9))) }) { Text("+") }
                    }
                }
                Text("TOT (timeout timer)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(0 to "Off", 30 to "30s", 60 to "60s", 120 to "120s", 180 to "180s").forEach { (sec, label) ->
                        val sel = state.settings.totSeconds == sec
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(
                                    if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                    RoundedCornerShape(6.dp),
                                )
                                .clickable { vm.updateSettings(state.settings.copy(totSeconds = sec)) }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(label, fontSize = 10.sp, color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Dual watch", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = state.settings.dualWatch, onCheckedChange = { vm.updateSettings(state.settings.copy(dualWatch = it)) })
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Keypad beep", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = state.settings.beepEnabled, onCheckedChange = { vm.updateSettings(state.settings.copy(beepEnabled = it)) })
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("End tone (Roger beep)", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = state.settings.endToneEnabled, onCheckedChange = { vm.updateSettings(state.settings.copy(endToneEnabled = it)) })
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Tail elimination", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = state.settings.tailElimination, onCheckedChange = { vm.updateSettings(state.settings.copy(tailElimination = it)) })
                }
            }
        }

        // Full backup JSON with diff preview
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(lang.tr("Pełny backup JSON (kanały, strefy, APRS, TLE, ustawienia)", "Full JSON backup (channels, zones, APRS, TLE, settings)", "Полная резервная копия JSON"), style = MaterialTheme.typography.titleSmall)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { saveBackup.launch("rt950pro_full_backup.json") }, modifier = Modifier.weight(1f)) {
                        Text(lang.tr("Eksport backupu", "Export Backup", "Экспорт"), fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { openBackup.launch(arrayOf("application/json", "text/*")) }, modifier = Modifier.weight(1f)) {
                        Text(lang.tr("Import + diff", "Import + Diff", "Импорт + diff"), fontSize = 12.sp)
                    }
                }
            }
        }

        // Separate Settings subsection named exactly "Dev Tools"
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { vm.selectMoreTab(MoreTab.DEVICE) },
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Dev Tools", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        AppStrings.devToolsSubtitle(lang),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text("→", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // Explicit MVP blocks
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2118)),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(lang.tr("Blokady MVP na Bluetooth LE", "Bluetooth LE Limitations", "Ограничения Bluetooth LE"), style = MaterialTheme.typography.titleSmall, color = Color(0xFFFFB74D))
                Text(lang.tr("• wantLz=false (kompresja LZ wyłączona).", "• wantLz=false (LZ compression disabled).", "• wantLz=false (сжатие LZ отключено)."), style = MaterialTheme.typography.bodySmall, color = Color(0xFFE0CFC0))
                Text(lang.tr("• Podsłuch / audio RX po BT są wyłączone (wymagany kabel USB).", "• RX audio streaming over BT is disabled (requires USB cable).", "• Приём аудио по BT отключён (нужен кабель USB)."), style = MaterialTheme.typography.bodySmall, color = Color(0xFFE0CFC0))
                Text(lang.tr("• STOCK_RESTORE (0x60) jest zablokowane na Bluetooth LE (wymaga kabla USB).", "• STOCK_RESTORE (0x60) is blocked over BLE (requires USB cable).", "• STOCK_RESTORE (0x60) заблокирован по BLE (нужен кабель USB)."), style = MaterialTheme.typography.bodySmall, color = Color(0xFFE0CFC0))
                OutlinedButton(onClick = { vm.notifyUnsupportedBtFeature("STOCK_RESTORE") }) { Text(lang.tr("STOCK_RESTORE (wymaga USB)", "STOCK_RESTORE (USB only)", "STOCK_RESTORE (только USB)")) }
            }
        }

        state.settingsBanner?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }

    // Diff preview modal before applying imported backup
    val pending = state.pendingBackupImport
    val diff = state.pendingBackupDiff
    if (pending != null && diff != null) {
        AlertDialog(
            onDismissRequest = vm::dismissBackupDiff,
            title = { Text(lang.tr("Podgląd zmian (Backup JSON)", "Backup Import Preview", "Предпросмотр импорта")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (diff.hasChanges) lang.tr("Wykryto różnice przed zastosowaniem:", "Changes detected before applying:", "Обнаружены изменения:")
                        else lang.tr("Backup jest identyczny z bieżącym stanem.", "Backup matches the current configuration.", "Копия совпадает с текущей конфигурацией."),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    HorizontalDivider()
                    if (diff.details.isEmpty()) {
                        Text(lang.tr("Brak zmian.", "No changes.", "Изменений нет."), style = MaterialTheme.typography.bodySmall)
                    } else {
                        diff.details.forEach { d ->
                            Text("• $d", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = vm::applyPendingBackup) {
                    Text(lang.tr("Zastosuj backup", "Apply Backup", "Применить"))
                }
            },
            dismissButton = {
                TextButton(onClick = vm::dismissBackupDiff) { Text(AppStrings.cancel(lang)) }
            },
        )
    }
}
