package com.rt950pro.app

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rt950pro.repo.BandProfiles
import com.rt950pro.repo.ChannelGenerator
import com.rt950pro.repo.ChannelRecord
import com.rt950pro.repo.Duplex
import com.rt950pro.repo.ImportConflictStrategy
import com.rt950pro.repo.ImportRowError
import com.rt950pro.repo.Modulation
import com.rt950pro.repo.PowerLevel
import com.rt950pro.repo.RadioCodeplug
import com.rt950pro.repo.RfTools
import com.rt950pro.repo.SquelchTone
import com.rt950pro.repo.TxStage
import com.rt950pro.repo.VerifyReport
import com.rt950pro.repo.ZoneCap
import com.rt950pro.repo.ZoneRecord
import com.rt950pro.repo.formatMhz
import com.rt950pro.repo.parseMhzToHz
import com.rt950pro.session.SessionState
import java.util.Locale

private enum class EditorSection { GENERAL, FREQ, MOD, TONES, POWER, SCAN, ADVANCED }

@Composable
fun ChannelsScreen(vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val lang = state.prefs.language

    BackHandler { vm.navigateTo(AppRoute.CHANNELS) }

    var editingChannel by remember { mutableStateOf<ChannelRecord?>(null) }
    var showAddChannel by remember { mutableStateOf(false) }
    var showAddZone by remember { mutableStateOf(false) }
    var showImportExport by remember { mutableStateOf(false) }
    var showColumnsDialog by remember { mutableStateOf(false) }
    var showGenerator by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var showCompare by remember { mutableStateOf(false) }
    var showBulkEdit by remember { mutableStateOf(false) }

    val overCapZones = remember(state.channels, state.zones) {
        ZoneCap.findOverCapZones(RadioCodeplug(state.channels, state.zones))
    }
    val dupFreqs = remember(state.channels) {
        ZoneCap.findDuplicateFrequencies(state.channels)
    }
    val dupFreqSet = remember(dupFreqs) { dupFreqs.map { it.rxHz }.toHashSet() }

    val openCsvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importFromUri(uri, isJson = false)
    }
    val openJsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importFromUri(uri, isJson = true)
    }
    val saveCsvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) vm.exportToUri(uri, isJson = false)
    }
    val saveJsonLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportToUri(uri, isJson = true)
    }

    val filteredChannels = remember(
        state.channels,
        state.selectedZoneId,
        state.searchQuery,
        state.channelSortMode,
        state.channelFilter,
        dupFreqSet,
    ) {
        val q = state.searchQuery.trim().lowercase(Locale.US)
        val list = state.channels.filter { ch ->
            val zoneMatch = state.selectedZoneId == null || state.selectedZoneId in ch.zoneIds
            val queryMatch = q.isEmpty() ||
                ch.name.lowercase(Locale.US).contains(q) ||
                ch.index.toString().contains(q) ||
                formatMhz(ch.rxHz).contains(q) ||
                ch.notes.lowercase(Locale.US).contains(q)
            val flagMatch = when (state.channelFilter) {
                ChannelFilterFlag.ALL -> true
                ChannelFilterFlag.RX_ONLY -> BandProfiles.isRxOnlyRecommended(ch.rxHz)
                ChannelFilterFlag.SCAN_SKIP -> ch.scanSkip
                ChannelFilterFlag.DUPLICATES -> ch.rxHz in dupFreqSet
                ChannelFilterFlag.FM_ONLY -> ch.modulation == Modulation.FM
                ChannelFilterFlag.NFM_ONLY -> ch.modulation == Modulation.NFM
                ChannelFilterFlag.AM_ONLY -> ch.modulation == Modulation.AM
                ChannelFilterFlag.HIGH_POWER -> ch.power == PowerLevel.HIGH
            }
            zoneMatch && queryMatch && flagMatch
        }
        when (state.channelSortMode) {
            ChannelSortMode.INDEX -> list.sortedBy { it.index }
            ChannelSortMode.NAME -> list.sortedBy { it.name.lowercase(Locale.US) }
            ChannelSortMode.FREQ -> list.sortedBy { it.rxHz }
        }
    }
    val zoneNameById = remember(state.zones) { state.zones.associate { it.id to it.name } }
    val ready = state.isConnected && state.sessionState == SessionState.READY

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Header distinguishing Local vs Radio vs Written channels
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                OutlinedButton(onClick = vm::openConnectionScreen) {
                    Text(
                        text = if (ready) "BLE" else lang.tr("Połącz", "Connect", "Подкл."),
                        fontSize = 11.sp,
                        color = if (ready) FerriteColors.Green else MaterialTheme.colorScheme.onSurface,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = AppStrings.channelsTitle(lang),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    val radioCapText = state.radioInfo?.let { "${it.channelCount}" } ?: "—"
                    val writtenText = if (state.lastWrittenConfirmedCount > 0 || state.lastWriteFailedCount > 0) {
                        " · W:${state.lastWrittenConfirmedCount}" + (if (state.lastWriteFailedCount > 0) "/${state.lastWriteFailedCount}!" else "")
                    } else ""
                    Text(
                        text = lang.tr("Lok", "Local", "Лок") + ":${state.channels.size} · " +
                            lang.tr("Radio", "Radio", "Радио") + ":$radioCapText$writtenText" +
                            (if (state.unsavedChannelChanges > 0) " · *${state.unsavedChannelChanges}" else ""),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = if (state.unsavedChannelChanges > 0) FerriteColors.Amber else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            OutlinedButton(onClick = { showAddChannel = true }) {
                Text(lang.tr("+ Kanał", "+ Ch", "+ Канал"), fontSize = 12.sp)
            }
        }

        // Weak RSSI warning
        if (state.isWeakRssi) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF3A2414)),
            ) {
                Text(
                    text = lang.tr(
                        "⚠ Słaby sygnał BLE (${state.selectedRssi} dBm). Podejdź bliżej przed zapisem.",
                        "⚠ Weak BLE signal (${state.selectedRssi} dBm). Move closer before writing.",
                        "⚠ Слабый сигнал BLE (${state.selectedRssi} dBm). Подойдите ближе перед записью.",
                    ),
                    fontSize = 11.sp,
                    color = Color(0xFFFFB74D),
                    modifier = Modifier.padding(8.dp),
                )
            }
        }

        // Primary Read / Write + Import / Generate bar
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(
                onClick = vm::readFromRadio,
                enabled = ready && !state.isBusy,
                modifier = Modifier.weight(1f),
            ) {
                Text(AppStrings.readFromRadio(lang), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Button(
                onClick = vm::writeToRadioWithVerify,
                enabled = ready && !state.isBusy && state.channels.isNotEmpty(),
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
            ) {
                Text(AppStrings.writeAndVerify(lang), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        // Live transfer progress card with REAL speed telemetry
        state.txProgress?.let { prog ->
            if (state.isBusy || prog.stage == TxStage.FAILED || prog.stage == TxStage.CANCELLED) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = prog.message,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            if (state.isBusy) {
                                TextButton(onClick = vm::cancelActiveTransaction) {
                                    Text(AppStrings.cancel(lang), fontSize = 11.sp)
                                }
                            }
                        }
                        if (state.isBusy) {
                            val ratio = if (prog.total > 0) (prog.current.toFloat() / prog.total.toFloat()).coerceIn(0f, 1f) else 0f
                            LinearProgressIndicator(
                                progress = { if (ratio > 0f) ratio else 0.08f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        prog.telemetry?.let { t ->
                            val etaStr = t.etaMs?.let { "${String.format(Locale.US, "%.1f", it / 1000.0)}s" } ?: "—"
                            Text(
                                text = "${t.processed}/${t.total} · " +
                                    "cur ${String.format(Locale.US, "%.1f", t.currentRateChPerSec)} ch/s · " +
                                    "avg ${String.format(Locale.US, "%.1f", t.avgRateChPerSec)} ch/s · " +
                                    "${String.format(Locale.US, "%.1f", t.elapsedMs / 1000.0)}s · " +
                                    "ETA $etaStr · err ${t.errorCount}",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        state.channelsBanner?.let { msg ->
            Text(
                text = msg,
                fontSize = 11.sp,
                color = if (state.lastReadErrorParams != null) FerriteColors.Red else MaterialTheme.colorScheme.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        val countsByZone = remember(state.channels) {
            val map = HashMap<Int, Int>()
            for (ch in state.channels) {
                for (zId in ch.zoneIds) map[zId] = (map[zId] ?: 0) + 1
            }
            map
        }
        // Zone quick filter chips (hard-limited to 100 zones)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ZoneChip(
                label = "${AppStrings.all(lang)} (${state.channels.size})",
                selected = state.selectedZoneId == null,
                onClick = { vm.selectZone(null) },
            )
            state.zones.forEach { z ->
                val count = countsByZone[z.id] ?: 0
                ZoneChip(
                    label = "${z.name} ($count)",
                    selected = state.selectedZoneId == z.id,
                    onClick = { vm.selectZone(z.id) },
                )
            }
            if (state.zones.size < ZoneRecord.MAX_ID) {
                ZoneChip(
                    label = lang.tr("+ Strefa", "+ Zone", "+ Зона"),
                    selected = false,
                    onClick = { showAddZone = true },
                )
            }
        }

        // Search + tool strip
        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = vm::setSearchQuery,
            label = { Text(AppStrings.search(lang) + " (#, name, MHz, note)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(
                ChannelSortMode.INDEX to lang.tr("Nr", "No.", "№"),
                ChannelSortMode.NAME to lang.tr("Nazwa", "Name", "Имя"),
                ChannelSortMode.FREQ to "MHz",
            ).forEach { (m, lbl) ->
                ZoneChip(lbl, state.channelSortMode == m) { vm.setChannelSortMode(m) }
            }
            OutlinedButton(onClick = { showImportExport = true }) { Text("I/O", fontSize = 11.sp) }
            OutlinedButton(onClick = { showColumnsDialog = true }) { Text(lang.tr("Kolumny", "Cols", "Столбцы"), fontSize = 11.sp) }
            OutlinedButton(onClick = { showGenerator = true }) { Text(lang.tr("Generator", "Gen", "Генер."), fontSize = 11.sp) }
            OutlinedButton(onClick = vm::addStandardTemplates) { Text(lang.tr("+ Szablony", "+ Templates", "+ Шабл."), fontSize = 11.sp) }
            if (state.canUndo) {
                OutlinedButton(onClick = vm::undoLastChannelChange) { Text(AppStrings.undo(lang), fontSize = 11.sp) }
            }
            if (state.canRedo) {
                OutlinedButton(onClick = vm::redoLastChannelChange) { Text(AppStrings.redo(lang), fontSize = 11.sp) }
            }
            if (state.undoHistoryLabels.isNotEmpty()) {
                OutlinedButton(onClick = { showHistory = true }) { Text(lang.tr("Historia", "History", "История"), fontSize = 11.sp) }
            }
        }

        // Filter flags row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            listOf(
                ChannelFilterFlag.ALL to AppStrings.all(lang),
                ChannelFilterFlag.RX_ONLY to "RX-only",
                ChannelFilterFlag.SCAN_SKIP to "Skip",
                ChannelFilterFlag.DUPLICATES to lang.tr("Dupl.", "Dups", "Дубл."),
                ChannelFilterFlag.FM_ONLY to "FM",
                ChannelFilterFlag.NFM_ONLY to "NFM",
                ChannelFilterFlag.AM_ONLY to "AM",
                ChannelFilterFlag.HIGH_POWER to "HIGH",
            ).forEach { (f, lbl) ->
                ZoneChip(lbl, state.channelFilter == f) { vm.setChannelFilter(f) }
            }
        }

        // Bulk actions bar
        if (state.selectedChannelIndices.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${state.selectedChannelIndices.size} sel", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    OutlinedButton(onClick = { vm.selectAllChannels(filteredChannels.map { it.index }) }) {
                        Text(AppStrings.all(lang), fontSize = 11.sp)
                    }
                    if (state.selectedChannelIndices.size == 2) {
                        Button(onClick = { showCompare = true }) { Text(AppStrings.compare(lang), fontSize = 11.sp) }
                    }
                    OutlinedButton(onClick = { showBulkEdit = true }) { Text(AppStrings.bulkEdit(lang), fontSize = 11.sp) }
                    if (state.copiedChannelSettings != null) {
                        OutlinedButton(onClick = vm::pasteSettingsToSelected) { Text(lang.tr("Wklej", "Paste", "Встав."), fontSize = 11.sp) }
                    }
                    OutlinedButton(onClick = vm::bulkDeleteSelected) {
                        Text(AppStrings.delete(lang), fontSize = 11.sp, color = FerriteColors.Red)
                    }
                    TextButton(onClick = vm::clearChannelSelection) { Text(AppStrings.clear(lang), fontSize = 11.sp) }
                }
            }
        }

        // Zone capacity & duplicate warnings
        if (overCapZones.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF3A2414)),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = lang.tr(
                            "Przekroczono ${ZoneCap.MAX_CHANNELS_PER_ZONE} ch/strefę: ${overCapZones.joinToString { "${it.name} (${it.count})" }}",
                            "Over ${ZoneCap.MAX_CHANNELS_PER_ZONE} ch/zone: ${overCapZones.joinToString { "${it.name} (${it.count})" }}",
                            "Более ${ZoneCap.MAX_CHANNELS_PER_ZONE} каналов в зоне: ${overCapZones.joinToString { "${it.name} (${it.count})" }}",
                        ),
                        fontSize = 11.sp,
                        color = Color(0xFFFFB74D),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = vm::splitOverCapZones) {
                        Text(lang.tr("Podziel", "Split", "Раздел."), fontSize = 11.sp)
                    }
                }
            }
        } else if (dupFreqs.isNotEmpty()) {
            Text(
                text = lang.tr(
                    "${dupFreqs.size} zduplikowanych częstotliwości RX (np. ${formatMhz(dupFreqs.first().rxHz)} MHz)",
                    "${dupFreqs.size} duplicate RX freq(s) (e.g. ${formatMhz(dupFreqs.first().rxHz)} MHz)",
                    "${dupFreqs.size} дубликатов RX (напр. ${formatMhz(dupFreqs.first().rxHz)} MHz)",
                ),
                fontSize = 10.sp,
                color = FerriteColors.Amber,
            )
        }

        // Verify summary banner
        state.lastVerifyReport?.let { rep ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (rep.isOk) Color(0xFF1A3320) else Color(0xFF3A1D1D), RoundedCornerShape(8.dp))
                    .clickable { vm.openVerifyModal() }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (rep.isOk) {
                        "Verify OK (${rep.matched}/${rep.totalChecked})"
                    } else {
                        "Verify: ${rep.diffs.size} mismatch(es)"
                    },
                    fontSize = 11.sp,
                    color = if (rep.isOk) Color(0xFF81C784) else Color(0xFFE57373),
                )
                if (!rep.isOk) {
                    TextButton(onClick = vm::retryMismatchedRecords) {
                        Text(lang.tr("Ponów", "Retry", "Повтор"), fontSize = 11.sp)
                    }
                }
            }
        }

        // Read error details (with raw hex behind devToolsEnabled)
        state.lastReadErrorParams?.let { params ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF311B1B)),
            ) {
                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = if (state.devToolsEnabled) params else lang.tr(
                            "Błąd odczytu. Sprawdź połączenie BLE lub otwórz Ustawienia → Dev Tools.",
                            "Read failed. Check BLE link or inspect Settings → Dev Tools.",
                            "Ошибка чтения. Проверьте BLE или откройте Настройки → Dev Tools.",
                        ),
                        fontSize = 10.sp,
                        fontFamily = if (state.devToolsEnabled) FontFamily.Monospace else FontFamily.Default,
                        color = Color(0xFFFFAB91),
                    )
                    if (state.devToolsEnabled) {
                        OutlinedButton(onClick = vm::runReadFormatProbe, enabled = ready && !state.isBusy) {
                            Text("Format probe", fontSize = 10.sp)
                        }
                    }
                }
            }
        }

        // Virtualized Channel Table (LazyColumn handles up to 1,000 channels smoothly)
        if (filteredChannels.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (state.isBusy && state.channels.isEmpty()) {
                        lang.tr(
                            "Odczyt kanałów z radia…",
                            "Reading channels from radio…",
                            "Чтение каналов из радиостанции…",
                        )
                    } else if (state.channels.isEmpty()) {
                        lang.tr(
                            "Brak kanałów. Odczytaj z radia, dodaj kanał lub zaimportuj CSV/JSON/CHIRP.",
                            "No channels yet. Read from radio, add a channel, or import CSV/JSON/CHIRP.",
                            "Каналов нет. Считайте с радио, добавьте канал или импортируйте CSV/JSON/CHIRP.",
                        )
                    } else {
                        lang.tr("Brak kanałów pasujących do filtra.", "No channels match current filter.", "Нет каналов по фильтру.")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                itemsIndexed(filteredChannels, key = { _, it -> it.index }) { pos, ch ->
                    val selected = ch.index in state.selectedChannelIndices
                    val band = BandProfiles.detectBand(ch.rxHz)
                    val cols = state.visibleColumns
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surface,
                                RoundedCornerShape(10.dp),
                            )
                            .border(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                                RoundedCornerShape(10.dp),
                            )
                            .clickable { vm.toggleChannelSelection(ch.index) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = (if (selected) "☑ " else "☐ ") + "#${ch.index} ${ch.name}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (band?.rxOnly == true) {
                                Text("RX", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = FerriteColors.Amber, modifier = Modifier.padding(end = 6.dp))
                            }
                            if (ch.rxHz in dupFreqSet) {
                                Text("DUP", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = FerriteColors.Red, modifier = Modifier.padding(end = 6.dp))
                            }
                            Text(
                                text = "${formatMhz(ch.rxHz)} MHz",
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        val metaParts = buildList {
                            if (ChannelColumn.MODE in cols) add(ch.modulation.name + if (ch.modulation == Modulation.NFM) " 12.5k" else "")
                            if (ChannelColumn.POWER in cols) add(ch.power.name)
                            if (ChannelColumn.TX_FREQ in cols && ch.duplex != Duplex.NONE) add("TX:${formatMhz(ch.txHz)}")
                            if (ChannelColumn.TONES in cols) {
                                ch.rxTone.format().takeIf { it.isNotEmpty() }?.let { add("R:$it") }
                                ch.txTone.format().takeIf { it.isNotEmpty() }?.let { add("T:$it") }
                            }
                            if (ChannelColumn.ZONE in cols) {
                                val zn = ch.zoneIds.mapNotNull { zoneNameById[it] }.joinToString(",")
                                if (zn.isNotEmpty()) add("[$zn]")
                            }
                            if (ChannelColumn.SCAN in cols && ch.scanSkip) add("SKIP")
                        }
                        if (metaParts.isNotEmpty()) {
                            Text(
                                text = metaParts.joinToString(" · "),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (ChannelColumn.NOTES in cols && ch.notes.isNotBlank()) {
                            Text(ch.notes, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            TextButton(onClick = { editingChannel = ch }) { Text(lang.tr("Edytuj", "Edit", "Ред."), fontSize = 10.sp) }
                            TextButton(onClick = { vm.copyChannelSettings(ch.index) }) { Text(lang.tr("Kopiuj", "Copy", "Коп."), fontSize = 10.sp) }
                            TextButton(onClick = { vm.duplicateChannel(ch.index) }) { Text(AppStrings.duplicate(lang), fontSize = 10.sp) }
                            if (pos > 0) {
                                TextButton(onClick = { vm.swapChannelIndices(ch.index, filteredChannels[pos - 1].index) }) { Text("▲", fontSize = 10.sp) }
                            }
                            if (pos in 0 until filteredChannels.lastIndex) {
                                TextButton(onClick = { vm.swapChannelIndices(ch.index, filteredChannels[pos + 1].index) }) { Text("▼", fontSize = 10.sp) }
                            }
                            TextButton(onClick = { vm.deleteChannel(ch.index) }) { Text(AppStrings.delete(lang), fontSize = 10.sp, color = FerriteColors.Red) }
                        }
                    }
                }
            }
        }
    }

    // --- Dialogs ---
    if (showAddChannel) {
        val used = state.channels.map { it.index }.toHashSet()
        val nextIdx = (1..ChannelRecord.MAX_INDEX).firstOrNull { it !in used } ?: ChannelRecord.MAX_INDEX
        ChannelEditDialog(
            initial = ChannelRecord(
                index = nextIdx,
                name = "CH-$nextIdx",
                rxHz = 145_500_000L,
                zoneIds = state.selectedZoneId?.let { setOf(it) } ?: emptySet(),
            ),
            zones = state.zones,
            isNew = true,
            lang = lang,
            onDismiss = { showAddChannel = false },
            onSave = {
                vm.addOrUpdateChannel(it)
                showAddChannel = false
            },
        )
    }

    editingChannel?.let { target ->
        ChannelEditDialog(
            initial = target,
            zones = state.zones,
            isNew = false,
            lang = lang,
            onDismiss = { editingChannel = null },
            onSave = {
                vm.addOrUpdateChannel(it)
                editingChannel = null
            },
        )
    }

    if (showAddZone) {
        AddZoneDialog(
            lang = lang,
            onDismiss = { showAddZone = false },
            onCreate = { name ->
                vm.addZone(name)
                showAddZone = false
            },
        )
    }

    if (showColumnsDialog) {
        AlertDialog(
            onDismissRequest = { showColumnsDialog = false },
            title = { Text(lang.tr("Widoczne kolumny", "Visible columns", "Видимые столбцы")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ChannelColumn.entries.forEach { col ->
                        val on = col in state.visibleColumns
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { vm.toggleVisibleColumn(col) }.padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(col.label, style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = on, onCheckedChange = { vm.toggleVisibleColumn(col) })
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showColumnsDialog = false }) { Text("OK") } },
        )
    }

    if (showHistory) {
        AlertDialog(
            onDismissRequest = { showHistory = false },
            title = { Text(lang.tr("Historia zmian (lokalna)", "Change history (local)", "История изменений (лок.)")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        lang.tr(
                            "Cofanie dotyczy lokalnej pamięci. Zmiany w radiu przywracaj z kopii zapasowej.",
                            "Undo/Redo applies to local state only. Hardware writes require restoring a backup.",
                            "Отмена работает для локального списка. Изменения в радио восстанавливайте из копии.",
                        ),
                        fontSize = 11.sp,
                        color = FerriteColors.Amber,
                    )
                    HorizontalDivider()
                    state.undoHistoryLabels.forEachIndexed { idx, lbl ->
                        Text("${idx + 1}. $lbl", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            },
            confirmButton = {
                if (state.canUndo) {
                    Button(onClick = { vm.undoLastChannelChange(); showHistory = false }) { Text(AppStrings.undo(lang)) }
                } else {
                    TextButton(onClick = { showHistory = false }) { Text("OK") }
                }
            },
            dismissButton = {
                TextButton(onClick = { showHistory = false }) { Text(AppStrings.cancel(lang)) }
            },
        )
    }

    if (showGenerator) {
        ChannelGeneratorDialog(
            zones = state.zones,
            lang = lang,
            onGenerate = vm::generateChannels,
            onDismiss = { showGenerator = false },
        )
    }

    if (showImportExport) {
        ImportExportDialog(
            exportCsv = vm::exportCsvString,
            exportJson = vm::exportJsonString,
            exportSelectedCsv = vm::exportSelectedCsvString,
            exportSelectedJson = vm::exportSelectedJsonString,
            selectedCount = state.selectedChannelIndices.size,
            importErrors = state.lastImportErrors,
            lang = lang,
            onImportText = { text, isJson, strategy -> vm.importFromTextWithStrategy(text, isJson, strategy) },
            onPickCsvFile = { openCsvLauncher.launch(arrayOf("text/*", "application/octet-stream")) },
            onPickJsonFile = { openJsonLauncher.launch(arrayOf("application/json", "text/*")) },
            onSaveCsvFile = { saveCsvLauncher.launch("ferrite_channels.csv") },
            onSaveJsonFile = { saveJsonLauncher.launch("ferrite_channels.json") },
            onDismiss = { showImportExport = false },
        )
    }

    if (state.showVerifyModal && state.lastVerifyReport != null) {
        VerifyReportDialog(
            report = state.lastVerifyReport!!,
            lang = lang,
            onRetryMismatched = vm::retryMismatchedRecords,
            onDismiss = vm::dismissVerifyModal,
        )
    }

    if (showCompare && state.selectedChannelIndices.size == 2) {
        val pair = state.selectedChannelIndices.sorted().mapNotNull { idx -> state.channels.firstOrNull { it.index == idx } }
        if (pair.size == 2) {
            val rows = BandProfiles.compareTwoChannels(pair[0], pair[1])
            AlertDialog(
                onDismissRequest = { showCompare = false },
                title = { Text("${AppStrings.compare(lang)} #${pair[0].index} vs #${pair[1].index}") },
                text = {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        rows.forEach { (field, va, vb) ->
                            val diff = va != vb
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(if (diff) FerriteColors.Amber.copy(alpha = 0.14f) else Color.Transparent, RoundedCornerShape(4.dp))
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(field, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(0.9f))
                                Text(va, fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                                Text(vb, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = if (diff) FerriteColors.Amber else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showCompare = false }) { Text("OK") } },
            )
        }
    }

    if (showBulkEdit && state.selectedChannelIndices.isNotEmpty()) {
        var bulkToneText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showBulkEdit = false },
            title = { Text("${AppStrings.bulkEdit(lang)} (${state.selectedChannelIndices.size} ch)") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(lang.tr("Moc", "Power", "Мощность"), style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PowerLevel.entries.forEach { p ->
                            OutlinedButton(onClick = { vm.bulkUpdatePower(p); showBulkEdit = false }, modifier = Modifier.weight(1f)) {
                                Text(p.name, fontSize = 11.sp)
                            }
                        }
                    }
                    Text(lang.tr("Modulacja", "Modulation", "Модуляция"), style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Modulation.entries.forEach { m ->
                            OutlinedButton(onClick = { vm.bulkUpdateModulation(m); showBulkEdit = false }) {
                                Text(m.name, fontSize = 11.sp)
                            }
                        }
                    }
                    Text(lang.tr("Przypisz strefę", "Assign Zone", "Назначить зону"), style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(onClick = { vm.bulkAssignZone(null); showBulkEdit = false }) { Text("None", fontSize = 11.sp) }
                        state.zones.sortedBy { it.id }.forEach { z ->
                            OutlinedButton(onClick = { vm.bulkAssignZone(z.id); showBulkEdit = false }) {
                                Text("#${z.id} ${z.name}", fontSize = 11.sp)
                            }
                        }
                    }
                    Text("Scan Skip", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { vm.bulkUpdateScanSkip(false); showBulkEdit = false }, modifier = Modifier.weight(1f)) { Text("Include", fontSize = 11.sp) }
                        OutlinedButton(onClick = { vm.bulkUpdateScanSkip(true); showBulkEdit = false }, modifier = Modifier.weight(1f)) { Text("Skip", fontSize = 11.sp) }
                    }
                    Text("CTCSS / DCS (TX & RX)", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = bulkToneText,
                            onValueChange = { bulkToneText = it },
                            label = { Text("88.5 / D023N") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = {
                            SquelchTone.parse(bulkToneText).onSuccess { t ->
                                vm.bulkUpdateTones(t, t)
                                showBulkEdit = false
                            }
                        }) { Text("Set", fontSize = 11.sp) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showBulkEdit = false }) { Text(AppStrings.cancel(lang)) } },
        )
    }
}

@Composable
internal fun ZoneChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(10.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(text = label, color = fg, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
internal fun ChannelEditDialog(
    initial: ChannelRecord,
    zones: List<ZoneRecord>,
    isNew: Boolean,
    lang: AppLanguage,
    onDismiss: () -> Unit,
    onSave: (ChannelRecord) -> Unit,
) {
    var section by remember { mutableStateOf(EditorSection.GENERAL) }
    var indexText by remember { mutableStateOf(initial.index.toString()) }
    var name by remember { mutableStateOf(initial.name) }
    var notes by remember { mutableStateOf(initial.notes) }
    var rxText by remember { mutableStateOf(formatMhz(initial.rxHz)) }
    var txText by remember { mutableStateOf(formatMhz(initial.txHz)) }
    var offsetText by remember { mutableStateOf(formatMhz(initial.offsetHz)) }
    var duplex by remember { mutableStateOf(initial.duplex) }
    var power by remember { mutableStateOf(initial.power) }
    var modulation by remember { mutableStateOf(initial.modulation) }
    var stepIdx by remember { mutableStateOf(initial.step.coerceIn(0, ChannelRecord.STEP_KHZ_LABELS.lastIndex)) }
    var squelch by remember { mutableStateOf(initial.squelch.coerceIn(0, ChannelRecord.SQ_GLOBAL)) }
    var rxToneText by remember { mutableStateOf(initial.rxTone.format()) }
    var txToneText by remember { mutableStateOf(initial.txTone.format()) }
    var scanSkip by remember { mutableStateOf(initial.scanSkip) }
    var busyLockout by remember { mutableStateOf(initial.busyLockout) }
    var reverse by remember { mutableStateOf(initial.reverse) }
    var selectedZones by remember { mutableStateOf(initial.zoneIds) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val detectedBand = remember(rxText) { parseMhzToHz(rxText).getOrNull()?.let { BandProfiles.detectBand(it) } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (isNew) lang.tr("Nowy kanał", "New Channel", "Новый канал")
                else lang.tr("Edytuj kanał #${initial.index}", "Edit Channel #${initial.index}", "Канал #${initial.index}"),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Organized section tabs
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf(
                        EditorSection.GENERAL to lang.tr("Ogólne", "General", "Общие"),
                        EditorSection.FREQ to lang.tr("Częst.", "Freq", "Част."),
                        EditorSection.MOD to lang.tr("Mod.", "Mod", "Мод."),
                        EditorSection.TONES to lang.tr("Tony", "Tones", "Тоны"),
                        EditorSection.POWER to lang.tr("Moc", "Power", "Мощн."),
                        EditorSection.SCAN to lang.tr("Skan", "Scan", "Скан"),
                        EditorSection.ADVANCED to lang.tr("Zaaw.", "Adv", "Расш."),
                    ).forEach { (sec, lbl) ->
                        ZoneChip(lbl, section == sec) { section = sec }
                    }
                }
                HorizontalDivider()

                Column(
                    modifier = Modifier.heightIn(min = 170.dp, max = 300.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (section) {
                        EditorSection.GENERAL -> {
                            OutlinedTextField(
                                value = indexText,
                                onValueChange = { indexText = it.filter(Char::isDigit).take(4) },
                                label = { Text("Channel # (1–${ChannelRecord.MAX_INDEX})") },
                                singleLine = true,
                                enabled = isNew,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it.take(ChannelRecord.MAX_NAME_LEN) },
                                label = { Text("Name (max 16 chars)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (zones.isNotEmpty()) {
                                Text("Zone:", style = MaterialTheme.typography.labelMedium)
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    ZoneChip("None", selectedZones.isEmpty()) { selectedZones = emptySet() }
                                    zones.sortedBy { it.id }.forEach { z ->
                                        val sel = z.id in selectedZones
                                        ZoneChip(z.name, sel) { selectedZones = if (sel) emptySet() else setOf(z.id) }
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = notes,
                                onValueChange = { notes = it },
                                label = { Text("Notes (local metadata)") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        EditorSection.FREQ -> {
                            OutlinedTextField(
                                value = rxText,
                                onValueChange = { rxText = it },
                                label = { Text("RX Frequency (MHz)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            detectedBand?.let { b ->
                                Text(
                                    text = "${b.label} (${if (b.rxOnly) "RX-only" else "TX/RX"}) · Step ${b.defaultStepKhz} kHz",
                                    fontSize = 11.sp,
                                    color = if (b.rxOnly) FerriteColors.Amber else FerriteColors.Green,
                                )
                            }
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(
                                    Duplex.NONE to "Simplex",
                                    Duplex.MINUS to "−",
                                    Duplex.PLUS to "+",
                                    Duplex.SPLIT to "Split",
                                ).forEach { (d, lbl) ->
                                    ZoneChip(lbl, duplex == d) { duplex = d }
                                }
                            }
                            if (duplex == Duplex.PLUS || duplex == Duplex.MINUS) {
                                OutlinedTextField(
                                    value = offsetText,
                                    onValueChange = { offsetText = it },
                                    label = { Text("Offset (MHz)") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else if (duplex == Duplex.SPLIT) {
                                OutlinedTextField(
                                    value = txText,
                                    onValueChange = { txText = it },
                                    label = { Text("TX Frequency (MHz)") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            OutlinedButton(onClick = {
                                parseMhzToHz(rxText).onSuccess { rx ->
                                    val sug = RfTools.suggestRepeaterShift(rx)
                                    duplex = sug.duplex
                                    offsetText = formatMhz(sug.offsetHz)
                                    txText = formatMhz(sug.txHz)
                                }
                            }) {
                                Text("Auto IARU R1 Offset", fontSize = 11.sp)
                            }
                        }
                        EditorSection.MOD -> {
                            Text("Modulation (Channel memory format):", style = MaterialTheme.typography.labelMedium)
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Modulation.entries.forEach { m ->
                                    ZoneChip(m.name, modulation == m) { modulation = m }
                                }
                            }
                            Text(
                                text = when (modulation) {
                                    Modulation.FM -> "Wide/standard FM (25 kHz spacing, >= 18 MHz)."
                                    Modulation.NFM -> "Narrowband FM (12.5 kHz spacing, PMR446, >= 18 MHz)."
                                    Modulation.AM -> "Amplitude Modulation (Airband / CB / HF)."
                                    Modulation.USB -> "Upper Sideband (HF / SSB >= 10 MHz)."
                                    Modulation.LSB -> "Lower Sideband (HF / SSB < 10 MHz)."
                                    Modulation.CW -> "Continuous Wave Morse (HF)."
                                    Modulation.WFM -> "Wideband Broadcast FM (>= 18 MHz)."
                                    Modulation.NAM -> "Narrowband AM (8.33 kHz Airband)."
                                },
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text("Frequency Step (kHz):", style = MaterialTheme.typography.labelMedium)
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                ChannelRecord.STEP_KHZ_LABELS.forEachIndexed { idx, lbl ->
                                    ZoneChip(lbl, stepIdx == idx) { stepIdx = idx }
                                }
                            }
                            Text(
                                "Note: WFM and NAM are receive/VFO modes in Ferrite; bands (HF/CB/Airband) are separate from modulation.",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        EditorSection.TONES -> {
                            OutlinedTextField(
                                value = rxToneText,
                                onValueChange = { rxToneText = it },
                                label = { Text("RX Tone (88.5, D023N, or empty)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = txToneText,
                                onValueChange = { txToneText = it },
                                label = { Text("TX Tone (88.5, D023I, or empty)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text("Quick CTCSS (apply to both):", style = MaterialTheme.typography.labelSmall)
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                ZoneChip("None", rxToneText.isBlank() && txToneText.isBlank()) {
                                    rxToneText = ""
                                    txToneText = ""
                                }
                                listOf(670, 719, 885, 948, 1000, 1035, 1109, 1230, 1413, 1462, 1622, 1799).forEach { t ->
                                    val s = String.format(Locale.US, "%d.%d", t / 10, t % 10)
                                    ZoneChip(s, txToneText == s) {
                                        rxToneText = s
                                        txToneText = s
                                    }
                                }
                            }
                            Text("Quick DCS (apply to both):", style = MaterialTheme.typography.labelSmall)
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                listOf(23, 25, 32, 47, 71, 114, 125, 131, 155, 223, 244, 311, 411, 754).forEach { d ->
                                    val s = String.format(Locale.US, "D%03dN", d)
                                    ZoneChip(s, txToneText == s) {
                                        rxToneText = s
                                        txToneText = s
                                    }
                                }
                            }
                        }
                        EditorSection.POWER -> {
                            Text("Transmit Power:", style = MaterialTheme.typography.labelMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PowerLevel.entries.forEach { p ->
                                    ZoneChip(p.name, power == p) { power = p }
                                }
                            }
                            if (detectedBand?.rxOnly == true) {
                                Text(
                                    "⚠ This frequency is in an RX-only band (${detectedBand.label}) on RT-950 Pro hardware.",
                                    fontSize = 11.sp,
                                    color = FerriteColors.Amber,
                                )
                            }
                        }
                        EditorSection.SCAN -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Skip during scan (scanSkip)")
                                Switch(checked = scanSkip, onCheckedChange = { scanSkip = it })
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Busy Channel Lockout (BCL)")
                                Switch(checked = busyLockout, onCheckedChange = { busyLockout = it })
                            }
                        }
                        EditorSection.ADVANCED -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Reverse TX/RX")
                                Switch(checked = reverse, onCheckedChange = { reverse = it })
                            }
                            Text("Per-channel Squelch (${if (squelch == 10) "Global" else squelch}):", style = MaterialTheme.typography.labelMedium)
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                ZoneChip("Global", squelch == 10) { squelch = 10 }
                                (0..9).forEach { sq ->
                                    ZoneChip("$sq", squelch == sq) { squelch = sq }
                                }
                            }
                            Text(
                                "Preserved wire flags: rawFlags=0x${initial.rawFlags.toString(16)}, tonesByte=0x${initial.tonesByte.toString(16)}",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    errorMsg?.let { Text(it, color = FerriteColors.Red, fontSize = 11.sp) }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val idx = indexText.toIntOrNull()
                    if (idx == null || idx !in ChannelRecord.MIN_INDEX..ChannelRecord.MAX_INDEX) {
                        errorMsg = "Channel number must be ${ChannelRecord.MIN_INDEX}–${ChannelRecord.MAX_INDEX}."
                        return@Button
                    }
                    if (name.isBlank()) {
                        errorMsg = "Channel name cannot be empty."
                        return@Button
                    }
                    val rxHz = parseMhzToHz(rxText).getOrElse {
                        errorMsg = it.message
                        return@Button
                    }
                    val offsetHz = if (duplex == Duplex.PLUS || duplex == Duplex.MINUS) {
                        val parsed = offsetText.trim().replace(',', '.').toDoubleOrNull()
                        if (parsed == null || parsed < 0.0) {
                            errorMsg = "Invalid offset (MHz)."
                            return@Button
                        }
                        Math.round(parsed * 1_000_000.0)
                    } else 0L
                    val txHz = if (duplex == Duplex.SPLIT) {
                        parseMhzToHz(txText).getOrElse {
                            errorMsg = it.message
                            return@Button
                        }
                    } else rxHz
                    val rxTone = SquelchTone.parse(rxToneText).getOrElse {
                        errorMsg = it.message
                        return@Button
                    }
                    val txTone = SquelchTone.parse(txToneText).getOrElse {
                        errorMsg = it.message
                        return@Button
                    }
                    onSave(
                        initial.copy(
                            index = idx,
                            name = name.trim(),
                            rxHz = rxHz,
                            txHz = txHz,
                            duplex = duplex,
                            offsetHz = offsetHz,
                            power = power,
                            modulation = modulation,
                            rxTone = rxTone,
                            txTone = txTone,
                            zoneIds = selectedZones,
                            scanSkip = scanSkip,
                            notes = notes,
                            step = stepIdx,
                            squelch = squelch,
                            busyLockout = busyLockout,
                            reverse = reverse,
                        ).normalized(),
                    )
                },
            ) {
                Text(lang.tr("Zapisz", "Save", "Сохр."))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(AppStrings.cancel(lang)) }
        },
    )
}

@Composable
private fun ChannelGeneratorDialog(
    zones: List<ZoneRecord>,
    lang: AppLanguage,
    onGenerate: (ChannelGenerator.Spec) -> String,
    onDismiss: () -> Unit,
) {
    var startText by remember { mutableStateOf("446.00625") }
    var endText by remember { mutableStateOf("446.19375") }
    var stepKhz by remember { mutableStateOf("12.5") }
    var prefix by remember { mutableStateOf("PMR") }
    var mod by remember { mutableStateOf(Modulation.NFM) }
    var power by remember { mutableStateOf(PowerLevel.LOW) }
    var zoneId by remember { mutableStateOf<Int?>(zones.firstOrNull()?.id) }
    var resultMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(lang.tr("Generator kanałów", "Channel Generator", "Генератор каналов")) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = startText, onValueChange = { startText = it }, label = { Text("Start MHz") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = endText, onValueChange = { endText = it }, label = { Text("End MHz") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = stepKhz, onValueChange = { stepKhz = it }, label = { Text("Step kHz") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = prefix, onValueChange = { prefix = it.take(11) }, label = { Text("Prefix") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Modulation.entries.forEach { m -> ZoneChip(m.name, mod == m) { mod = m } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PowerLevel.entries.forEach { p -> ZoneChip(p.name, power == p) { power = p } }
                }
                if (zones.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ZoneChip("No Zone", zoneId == null) { zoneId = null }
                        zones.sortedBy { it.id }.forEach { z -> ZoneChip(z.name, zoneId == z.id) { zoneId = z.id } }
                    }
                }
                resultMsg?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val s = parseMhzToHz(startText).getOrNull() ?: run { resultMsg = "Invalid start MHz"; return@Button }
                val e = parseMhzToHz(endText).getOrNull() ?: run { resultMsg = "Invalid end MHz"; return@Button }
                val st = ((stepKhz.replace(',', '.').toDoubleOrNull() ?: 12.5) * 1000.0).toLong()
                resultMsg = onGenerate(ChannelGenerator.Spec(s, e, st, prefix, mod, power, zoneId))
            }) { Text(lang.tr("Generuj", "Generate", "Создать")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(AppStrings.cancel(lang)) } },
    )
}

@Composable
private fun AddZoneDialog(lang: AppLanguage, onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(lang.tr("Nowa strefa", "New Zone", "Новая зона")) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(ZoneRecord.MAX_NAME_LEN) },
                label = { Text("Zone name (max 16 chars)") },
                singleLine = true,
            )
        },
        confirmButton = {
            Button(onClick = { onCreate(name) }, enabled = name.isNotBlank()) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(AppStrings.cancel(lang)) } },
    )
}

@Composable
private fun ImportExportDialog(
    exportCsv: () -> String,
    exportJson: () -> String,
    exportSelectedCsv: () -> String,
    exportSelectedJson: () -> String,
    selectedCount: Int,
    importErrors: List<ImportRowError>,
    lang: AppLanguage,
    onImportText: (String, Boolean, ImportConflictStrategy?) -> Unit,
    onPickCsvFile: () -> Unit,
    onPickJsonFile: () -> Unit,
    onSaveCsvFile: () -> Unit,
    onSaveJsonFile: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var isJson by remember { mutableStateOf(false) }
    var strategy by remember { mutableStateOf<ImportConflictStrategy?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import / Export (CSV, CHIRP, JSON)") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onPickCsvFile, modifier = Modifier.weight(1f)) { Text("CSV / CHIRP", fontSize = 11.sp) }
                    OutlinedButton(onClick = onPickJsonFile, modifier = Modifier.weight(1f)) { Text("JSON File", fontSize = 11.sp) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onSaveCsvFile, modifier = Modifier.weight(1f)) { Text("Save CSV", fontSize = 11.sp) }
                    OutlinedButton(onClick = onSaveJsonFile, modifier = Modifier.weight(1f)) { Text("Save JSON", fontSize = 11.sp) }
                }
                HorizontalDivider()
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    ZoneChip("CSV", !isJson) { isJson = false }
                    ZoneChip("JSON", isJson) { isJson = true }
                    Spacer(Modifier.width(2.dp))
                    TextButton(onClick = { text = if (isJson) exportJson() else exportCsv() }) { Text("All", fontSize = 11.sp) }
                    if (selectedCount > 0) {
                        TextButton(onClick = { text = if (isJson) exportSelectedJson() else exportSelectedCsv() }) { Text("Sel($selectedCount)", fontSize = 11.sp) }
                    }
                }
                Text("Conflict handling on text import:", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ZoneChip("Replace", strategy == null) { strategy = null }
                    ZoneChip("Overwrite", strategy == ImportConflictStrategy.OVERWRITE) { strategy = ImportConflictStrategy.OVERWRITE }
                    ZoneChip("Skip", strategy == ImportConflictStrategy.SKIP) { strategy = ImportConflictStrategy.SKIP }
                    ZoneChip("Keep Both", strategy == ImportConflictStrategy.KEEP_BOTH) { strategy = ImportConflictStrategy.KEEP_BOTH }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(if (isJson) "Paste JSON" else "Paste CSV or CHIRP CSV") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 160.dp),
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
                if (importErrors.isNotEmpty()) {
                    Text(
                        text = "Last import errors (${importErrors.size}):",
                        color = FerriteColors.Red,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    importErrors.take(6).forEach { e ->
                        Text(
                            text = "L${e.line} [${e.field}]: ${e.reason}",
                            color = FerriteColors.Red,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onImportText(text, isJson, strategy) },
                enabled = text.isNotBlank(),
            ) {
                Text(lang.tr("Importuj", "Import", "Импорт"))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(AppStrings.cancel(lang)) } },
    )
}

@Composable
private fun VerifyReportDialog(
    report: VerifyReport,
    lang: AppLanguage,
    onRetryMismatched: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (report.isOk) "Read-back verify: OK" else "Read-back verify: mismatches",
                color = if (report.isOk) Color(0xFF81C784) else Color(0xFFE57373),
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Matched records: ${report.matched} / ${report.totalChecked}")
                if (report.isOk) {
                    Text("All written channels and zones match the radio memory field by field.")
                } else {
                    report.diffs.forEach { diff ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF2B1B1B), RoundedCornerShape(8.dp))
                                .padding(8.dp),
                        ) {
                            Text("${diff.kind} #${diff.index} (${diff.name})", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            diff.mismatches.forEach { m ->
                                Text(
                                    text = "  ${m.field}: expected '${m.expected}', radio '${m.actual}'",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = Color(0xFFFFAB91),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!report.isOk) {
                Button(onClick = onRetryMismatched) { Text(lang.tr("Ponów niezgodne", "Retry mismatched", "Повторить")) }
            } else {
                Button(onClick = onDismiss) { Text("OK") }
            }
        },
        dismissButton = {
            if (!report.isOk) {
                TextButton(onClick = onDismiss) { Text(AppStrings.cancel(lang)) }
            }
        },
    )
}
