package com.rt950pro.app

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rt950pro.repo.ChannelRecord
import com.rt950pro.repo.CodeplugIo
import com.rt950pro.repo.RadioCodeplug
import com.rt950pro.repo.ZoneCap
import com.rt950pro.repo.ZoneRecord
import com.rt950pro.repo.formatMhz
import java.util.Locale

/**
 * Dynamic Zones Manager supporting Ferrite zones (hard-limited to 100 zones, 100 channels/zone).
 * Uses a single global channel collection referenced by channel index (no duplicated channel records).
 */
@Composable
fun ZonesScreen(vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val lang = state.prefs.language
    var openZoneId by remember { mutableStateOf<Int?>(null) }

    val activeZone = openZoneId?.let { id -> state.zones.firstOrNull { it.id == id } }
    if (activeZone != null) {
        ZoneDetailsScreen(
            zone = activeZone,
            vm = vm,
            onBack = { openZoneId = null },
        )
        return
    }

    var zoneQuery by remember { mutableStateOf("") }
    var showCreateDialog by remember { mutableStateOf(false) }
    var createDraft by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<ZoneRecord?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<ZoneRecord?>(null) }

    // O(C) precomputed channel counts per zone for smooth 100+ zones & 1000+ channels rendering
    val countsByZone = remember(state.channels) {
        val map = HashMap<Int, Int>()
        for (ch in state.channels) {
            for (zId in ch.zoneIds) {
                map[zId] = (map[zId] ?: 0) + 1
            }
        }
        map
    }
    val overCapZones = remember(state.zones, countsByZone) {
        state.zones.filter { (countsByZone[it.id] ?: 0) > ZoneCap.MAX_CHANNELS_PER_ZONE }
    }
    val filteredZones = remember(state.zones, zoneQuery) {
        val q = zoneQuery.trim().lowercase(Locale.US)
        state.zones
            .filter { z ->
                q.isEmpty() || z.name.lowercase(Locale.US).contains(q) || z.id.toString().contains(q)
            }
            .sortedBy { it.id }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = lang.tr(
                        "Strefy (${state.zones.size} / ${ZoneRecord.MAX_ID})",
                        "Zones (${state.zones.size} / ${ZoneRecord.MAX_ID})",
                        "Зоны (${state.zones.size} / ${ZoneRecord.MAX_ID})",
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = lang.tr(
                        "Do ${ZoneCap.MAX_CHANNELS_PER_ZONE} kanałów na strefę (limit firmware).",
                        "Up to ${ZoneCap.MAX_CHANNELS_PER_ZONE} channels per zone (firmware limit).",
                        "До ${ZoneCap.MAX_CHANNELS_PER_ZONE} каналов в зоне (лимит прошивки).",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(
                onClick = { createDraft = ""; showCreateDialog = true },
                enabled = state.zones.size < ZoneRecord.MAX_ID,
            ) {
                Text(lang.tr("+ Strefa", "+ Zone", "+ Зона"), fontSize = 12.sp)
            }
        }

        if (overCapZones.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = lang.tr(
                            "${overCapZones.size} stref przekracza ${ZoneCap.MAX_CHANNELS_PER_ZONE} ch.",
                            "${overCapZones.size} zone(s) exceed ${ZoneCap.MAX_CHANNELS_PER_ZONE} ch.",
                            "${overCapZones.size} зон превышают ${ZoneCap.MAX_CHANNELS_PER_ZONE} каналов.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = FerriteColors.Amber,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = vm::splitOverCapZones) {
                        Text(lang.tr("Podziel", "Split", "Раздел."), fontSize = 11.sp)
                    }
                }
            }
        }

        OutlinedTextField(
            value = zoneQuery,
            onValueChange = { zoneQuery = it },
            label = { Text(AppStrings.search(lang) + " (ID, name)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        if (filteredZones.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (state.zones.isEmpty()) {
                        lang.tr(
                            "Brak stref. Odczytaj z radia lub kliknij „+ Strefa”.",
                            "No zones yet. Read from radio or tap \"+ Zone\".",
                            "Зон пока нет. Считайте с радио или нажмите «+ Зона».",
                        )
                    } else {
                        lang.tr("Brak stref pasujących do wyszukiwania.", "No zones match your search.", "Нет зон по запросу.")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filteredZones, key = { it.id }) { z ->
                    ZoneCard(
                        zone = z,
                        channelCount = countsByZone[z.id] ?: 0,
                        lang = lang,
                        onOpen = { openZoneId = z.id },
                        onRename = { renameTarget = z; renameDraft = z.name },
                        onDelete = { deleteTarget = z },
                    )
                }
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text(lang.tr("Nowa strefa", "New Zone", "Новая зона")) },
            text = {
                OutlinedTextField(
                    value = createDraft,
                    onValueChange = { createDraft = it.take(ZoneRecord.MAX_NAME_LEN) },
                    label = { Text("Zone name (max ${ZoneRecord.MAX_NAME_LEN} chars)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.addZone(createDraft)
                        showCreateDialog = false
                    },
                    enabled = createDraft.isNotBlank(),
                ) { Text(lang.tr("Dodaj", "Create", "Создать")) }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text(AppStrings.cancel(lang)) }
            },
        )
    }

    renameTarget?.let { z ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("${AppStrings.rename(lang)} — Zone #${z.id}") },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it.take(ZoneRecord.MAX_NAME_LEN) },
                    label = { Text("Zone name (max ${ZoneRecord.MAX_NAME_LEN} chars)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.renameZone(z.id, renameDraft)
                        renameTarget = null
                    },
                    enabled = renameDraft.isNotBlank(),
                ) { Text(lang.tr("Zapisz", "Save", "Сохр.")) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text(AppStrings.cancel(lang)) }
            },
        )
    }

    deleteTarget?.let { z ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("${AppStrings.delete(lang)} — ${z.name}") },
            text = {
                Text(
                    lang.tr(
                        "Usunąć strefę \"${z.name}\" (#${z.id})? Globalne rekordy kanałów nie zostaną usunięte (zostaną tylko odpięte).",
                        "Delete zone \"${z.name}\" (#${z.id})? Global channel records will NOT be deleted (only unassigned).",
                        "Удалить зону \"${z.name}\" (#${z.id})? Глобальные каналы НЕ будут удалены (только отвязаны).",
                    ),
                )
            },
            confirmButton = {
                Button(onClick = {
                    vm.deleteStandardZone(z.id)
                    deleteTarget = null
                }) { Text(AppStrings.delete(lang)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(AppStrings.cancel(lang)) }
            },
        )
    }
}

@Composable
private fun ZoneCard(
    zone: ZoneRecord,
    channelCount: Int,
    lang: AppLanguage,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val over = channelCount > ZoneCap.MAX_CHANNELS_PER_ZONE
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(12.dp)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(zone.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "#${zone.id} · $channelCount / ${ZoneCap.MAX_CHANNELS_PER_ZONE} ch",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = if (over) FerriteColors.Amber else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text("→", fontSize = 18.sp, color = MaterialTheme.colorScheme.primary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = onOpen, modifier = Modifier.weight(1f)) {
                    Text(lang.tr("Kanały", "Channels", "Каналы"), fontSize = 11.sp)
                }
                OutlinedButton(onClick = onRename) {
                    Text(AppStrings.rename(lang), fontSize = 11.sp)
                }
                TextButton(onClick = onDelete) {
                    Text(AppStrings.delete(lang), fontSize = 11.sp, color = FerriteColors.Red)
                }
            }
        }
    }
}

@Composable
private fun ZoneDetailsScreen(
    zone: ZoneRecord,
    vm: ConnectionViewModel,
    onBack: () -> Unit,
) {
    val state by vm.ui.collectAsState()
    val lang = state.prefs.language
    val ctx = LocalContext.current
    BackHandler { onBack() }

    var query by remember { mutableStateOf("") }
    var showAddModal by remember { mutableStateOf(false) }
    var moveTargetIndices by remember { mutableStateOf<Set<Int>?>(null) }
    var selectedIds by remember { mutableStateOf(setOf<Int>()) }
    var editingChannel by remember { mutableStateOf<ChannelRecord?>(null) }

    val saveZoneCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val assigned = state.channels.filter { zone.id in it.zoneIds }
        val csv = CodeplugIo.exportCsv(RadioCodeplug(assigned, listOf(zone)))
        ctx.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(csv) }
        vm.showToast("Exported ${zone.name} (${assigned.size} ch)")
    }

    val assigned = remember(state.channels, zone.id, query) {
        val q = query.trim().lowercase(Locale.US)
        state.channels
            .filter { zone.id in it.zoneIds }
            .filter { ch ->
                q.isEmpty() || ch.name.lowercase(Locale.US).contains(q) || ch.index.toString().contains(q) || formatMhz(ch.rxHz).contains(q)
            }
            .sortedBy { it.index }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onBack, modifier = Modifier.heightIn(min = 44.dp)) {
                    Text(lang.tr("← Strefy", "← Zones", "← Зоны"), fontSize = 12.sp)
                }
                Column {
                    Text(zone.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("#${zone.id} · ${assigned.size} / ${ZoneCap.MAX_CHANNELS_PER_ZONE} ch", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            OutlinedButton(onClick = { saveZoneCsv.launch("zone_${zone.id}.csv") }) {
                Text("CSV", fontSize = 11.sp)
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { showAddModal = true }, modifier = Modifier.weight(1f)) {
                Text(lang.tr("+ Dodaj istniejące kanały", "+ Add Channels", "+ Добавить каналы"), fontSize = 12.sp)
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(lang.tr("Szukaj w strefie", "Search assigned channels", "Поиск в зоне")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        if (selectedIds.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${selectedIds.size} sel", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                OutlinedButton(onClick = { moveTargetIndices = selectedIds }) {
                    Text(lang.tr("Przenieś…", "Move…", "Перем.…"), fontSize = 11.sp)
                }
                OutlinedButton(onClick = {
                    vm.bulkRemoveChannelsFromZone(selectedIds, zone.id)
                    selectedIds = emptySet()
                }) { Text(lang.tr("Odepnij", "Remove", "Убрать"), fontSize = 11.sp, color = FerriteColors.Red) }
                TextButton(onClick = { selectedIds = emptySet() }) { Text(AppStrings.clear(lang), fontSize = 11.sp) }
            }
        }

        if (assigned.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    lang.tr(
                        "Ta strefa nie ma przypisanych kanałów. Użyj „+ Dodaj istniejące kanały”.",
                        "No channels assigned to this zone. Tap \"+ Add Channels\" to link existing records.",
                        "В этой зоне нет каналов. Нажмите «+ Добавить каналы».",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(assigned, key = { _, it -> it.index }) { pos, ch ->
                    val sel = ch.index in selectedIds
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (sel) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surface,
                                RoundedCornerShape(10.dp),
                            )
                            .clickable { selectedIds = if (sel) selectedIds - ch.index else selectedIds + ch.index }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                (if (sel) "☑ " else "☐ ") + "#${ch.index} ${ch.name}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                            Text(formatMhz(ch.rxHz) + " MHz", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            TextButton(onClick = { editingChannel = ch }) { Text(lang.tr("Edytuj", "Edit", "Ред."), fontSize = 10.sp) }
                            if (pos > 0) {
                                TextButton(onClick = { vm.swapChannelIndices(ch.index, assigned[pos - 1].index) }) { Text("▲", fontSize = 10.sp) }
                            }
                            if (pos in 0 until assigned.lastIndex) {
                                TextButton(onClick = { vm.swapChannelIndices(ch.index, assigned[pos + 1].index) }) { Text("▼", fontSize = 10.sp) }
                            }
                            TextButton(onClick = { moveTargetIndices = setOf(ch.index) }) { Text(lang.tr("Przenieś…", "Move…", "Перем.…"), fontSize = 10.sp) }
                            TextButton(onClick = { vm.moveChannelBetweenZones(ch.index, null) }) { Text(lang.tr("Odepnij", "Remove", "Убрать"), fontSize = 10.sp, color = FerriteColors.Red) }
                        }
                    }
                }
            }
        }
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

    moveTargetIndices?.let { indices ->
        var zQuery by remember { mutableStateOf("") }
        val targets = remember(state.zones, zone.id, zQuery) {
            val q = zQuery.trim().lowercase(Locale.US)
            state.zones
                .filter { it.id != zone.id }
                .filter { q.isEmpty() || it.name.lowercase(Locale.US).contains(q) || it.id.toString().contains(q) }
                .sortedBy { it.id }
        }
        AlertDialog(
            onDismissRequest = { moveTargetIndices = null },
            title = { Text(lang.tr("Przenieś ${indices.size} kanał(ów) do…", "Move ${indices.size} channel(s) to…", "Переместить (${indices.size}) в…")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = zQuery,
                        onValueChange = { zQuery = it },
                        label = { Text(AppStrings.search(lang) + " (ID, name)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LazyColumn(modifier = Modifier.heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(targets, key = { it.id }) { z ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                    .clickable {
                                        vm.assignMultipleChannelsToZone(indices, z.id)
                                        selectedIds = emptySet()
                                        moveTargetIndices = null
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(z.name, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text("#${z.id}", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { moveTargetIndices = null }) { Text(AppStrings.cancel(lang)) }
            },
        )
    }

    if (showAddModal) {
        var modalQuery by remember { mutableStateOf("") }
        var picked by remember { mutableStateOf(setOf<Int>()) }
        val available = remember(state.channels, zone.id, modalQuery) {
            val q = modalQuery.trim().lowercase(Locale.US)
            state.channels
                .filter { zone.id !in it.zoneIds }
                .filter { ch ->
                    q.isEmpty() || ch.name.lowercase(Locale.US).contains(q) || ch.index.toString().contains(q) || formatMhz(ch.rxHz).contains(q)
                }
                .sortedBy { it.index }
        }
        AlertDialog(
            onDismissRequest = { showAddModal = false },
            title = { Text("Add channels to ${zone.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = modalQuery,
                        onValueChange = { modalQuery = it },
                        label = { Text("Search global channels") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (available.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = { picked = available.map { it.index }.toSet() }) { Text(AppStrings.all(lang), fontSize = 11.sp) }
                            OutlinedButton(onClick = { picked = emptySet() }) { Text(AppStrings.clear(lang), fontSize = 11.sp) }
                        }
                    }
                    if (available.isEmpty()) {
                        Text("No unassigned channels available.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(available, key = { it.index }) { ch ->
                                val isSel = ch.index in picked
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            if (isSel) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                            RoundedCornerShape(8.dp),
                                        )
                                        .clickable { picked = if (isSel) picked - ch.index else picked + ch.index }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text((if (isSel) "☑ " else "☐ ") + "#${ch.index} ${ch.name}", fontSize = 12.sp)
                                    Text(formatMhz(ch.rxHz), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.assignMultipleChannelsToZone(picked, zone.id)
                        showAddModal = false
                    },
                    enabled = picked.isNotEmpty(),
                ) { Text("Assign (${picked.size})") }
            },
            dismissButton = {
                TextButton(onClick = { showAddModal = false }) { Text(AppStrings.cancel(lang)) }
            },
        )
    }
}
