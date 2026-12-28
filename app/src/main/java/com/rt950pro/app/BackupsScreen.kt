package com.rt950pro.app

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class BackupFilter { ALL, MANUAL, AUTO, PINNED }

/**
 * Upgraded Persistent Backup Manager & Import/Export Center.
 * All backups live on-disk inside `filesDir/backups/` and survive app restarts.
 */
@Composable
fun BackupsScreen(vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val lang = state.prefs.language
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }

    var newBackupName by remember { mutableStateOf("") }
    var newBackupNotes by remember { mutableStateOf("") }
    var showCreateNotes by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(BackupFilter.ALL) }
    var renameTarget by remember { mutableStateOf<SavedBackupMeta?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var notesTarget by remember { mutableStateOf<SavedBackupMeta?>(null) }
    var notesDraft by remember { mutableStateOf("") }
    var restoreConfirm by remember { mutableStateOf<SavedBackupMeta?>(null) }
    var deleteConfirm by remember { mutableStateOf<SavedBackupMeta?>(null) }
    var exportTargetId by remember { mutableStateOf<String?>(null) }

    val saveFullJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportFullBackupToUri(uri)
    }
    val saveSingleBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val id = exportTargetId
        exportTargetId = null
        if (uri != null && id != null) vm.exportSavedBackupToUri(id, uri)
    }
    val openFullJson = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.previewBackupImportFromUri(uri)
    }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) vm.exportToUri(uri, isJson = false)
    }
    val openCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importFromUri(uri, isJson = false)
    }

    val totalBytes = remember(state.savedBackups) { state.savedBackups.sumOf { it.sizeBytes } }
    val manualCount = remember(state.savedBackups) { state.savedBackups.count { !it.isAuto } }
    val autoCount = remember(state.savedBackups) { state.savedBackups.count { it.isAuto } }
    val pinnedCount = remember(state.savedBackups) { state.savedBackups.count { it.pinned } }

    val filtered = remember(state.savedBackups, search, filter) {
        val q = search.trim().lowercase(Locale.US)
        state.savedBackups.filter { b ->
            val matchFilter = when (filter) {
                BackupFilter.ALL -> true
                BackupFilter.MANUAL -> !b.isAuto
                BackupFilter.AUTO -> b.isAuto
                BackupFilter.PINNED -> b.pinned
            }
            val matchQuery = q.isEmpty() ||
                b.name.lowercase(Locale.US).contains(q) ||
                b.notes.lowercase(Locale.US).contains(q) ||
                b.aprsCallsign.lowercase(Locale.US).contains(q)
            matchFilter && matchQuery
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            lang.tr("Kopie zapasowe", "Backups & Snapshots", "Резервные копии"),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )

        // Storage & Health Summary
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
            shape = RoundedCornerShape(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatChip(label = "Total", value = "${state.savedBackups.size}")
                StatChip(label = "Manual", value = "$manualCount")
                StatChip(label = "Auto", value = "$autoCount")
                StatChip(label = "Pinned", value = "$pinnedCount")
                StatChip(label = "Disk", value = formatSize(totalBytes))
            }
        }

        // Create Snapshot Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newBackupName,
                        onValueChange = { newBackupName = it },
                        label = { Text(lang.tr("Nazwa kopii", "Snapshot name", "Имя копии")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = { showCreateNotes = !showCreateNotes }) {
                        Text(if (showCreateNotes) "−" else "+ Note", fontSize = 11.sp)
                    }
                }
                if (showCreateNotes) {
                    OutlinedTextField(
                        value = newBackupNotes,
                        onValueChange = { newBackupNotes = it },
                        label = { Text(lang.tr("Notatka (opcjonalnie)", "Notes (optional)", "Заметка (необязательно)")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Button(
                    onClick = {
                        vm.createNamedBackup(
                            name = newBackupName.ifBlank { "Manual ${fmt.format(Date())}" },
                            notes = newBackupNotes,
                        )
                        newBackupName = ""
                        newBackupNotes = ""
                        showCreateNotes = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(AppStrings.createBackup(lang) + " (${state.channels.size} ch · ${state.zones.size} z)")
                }
            }
        }

        // Import / Export Strip
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedButton(onClick = { saveFullJson.launch("ferrite_backup.json") }) {
                Text("Export JSON", fontSize = 11.sp)
            }
            OutlinedButton(onClick = { openFullJson.launch(arrayOf("application/json", "text/*")) }) {
                Text("Import JSON + Diff", fontSize = 11.sp)
            }
            OutlinedButton(onClick = { saveCsv.launch("ferrite_channels.csv") }) {
                Text("Export CSV", fontSize = 11.sp)
            }
            OutlinedButton(onClick = { openCsv.launch(arrayOf("text/*", "application/octet-stream")) }) {
                Text("Import CSV", fontSize = 11.sp)
            }
        }

        // Search & Filter
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                label = { Text(AppStrings.search(lang) + "…") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                BackupFilter.ALL to "All (${state.savedBackups.size})",
                BackupFilter.MANUAL to "Manual ($manualCount)",
                BackupFilter.AUTO to "Auto ($autoCount)",
                BackupFilter.PINNED to "Pinned ($pinnedCount)",
            ).forEach { (f, label) ->
                val sel = filter == f
                Box(
                    modifier = Modifier
                        .background(
                            if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            RoundedCornerShape(8.dp),
                        )
                        .clickable { filter = f }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        label,
                        fontSize = 11.sp,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    lang.tr(
                        "Brak pasujących kopii zapasowych.",
                        "No backups match the current filter.",
                        "Нет копий по выбранному фильтру.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.id }) { b ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = (if (b.pinned) "📌 " else "") + b.name,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = if (b.isAuto) "AUTO" else "MANUAL",
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (b.isAuto) FerriteColors.Amber else FerriteColors.Green,
                                )
                            }
                            Text(
                                text = "${fmt.format(Date(b.timestampMs))} · ${b.channelCount} ch · ${b.zoneCount} z · ${formatSize(b.sizeBytes)}" +
                                    (if (b.aprsCallsign.isNotBlank()) " · ${b.aprsCallsign}" else ""),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (b.notes.isNotBlank()) {
                                Text(
                                    text = b.notes,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                TextButton(onClick = { restoreConfirm = b }) {
                                    Text(AppStrings.restore(lang), fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                                }
                                TextButton(onClick = { vm.previewSavedBackupDiff(b.id) }) {
                                    Text("Diff", fontSize = 11.sp)
                                }
                                TextButton(onClick = {
                                    exportTargetId = b.id
                                    val safe = b.name.replace(Regex("[^A-Za-z0-9_-]"), "_").take(32)
                                    saveSingleBackup.launch("${safe.ifBlank { "backup" }}.json")
                                }) {
                                    Text("Export", fontSize = 11.sp)
                                }
                                TextButton(onClick = { vm.togglePinSavedBackup(b.id) }) {
                                    Text(if (b.pinned) "Unpin" else "Pin", fontSize = 11.sp)
                                }
                                TextButton(onClick = { vm.duplicateSavedBackup(b.id) }) {
                                    Text("Copy", fontSize = 11.sp)
                                }
                                TextButton(onClick = { renameTarget = b; renameDraft = b.name }) {
                                    Text(AppStrings.rename(lang), fontSize = 11.sp)
                                }
                                TextButton(onClick = { notesTarget = b; notesDraft = b.notes }) {
                                    Text("Note", fontSize = 11.sp)
                                }
                                TextButton(onClick = { deleteConfirm = b }) {
                                    Text(AppStrings.delete(lang), fontSize = 11.sp, color = FerriteColors.Red)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    restoreConfirm?.let { b ->
        AlertDialog(
            onDismissRequest = { restoreConfirm = null },
            title = { Text(AppStrings.restore(lang)) },
            text = {
                Text(
                    "Replace current local channels/zones/APRS/settings with \"${b.name}\" (${b.channelCount} ch, ${b.zoneCount} z)?\n\nA safety auto-backup of your current state will be saved automatically first.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    vm.restoreSavedBackup(b.id)
                    restoreConfirm = null
                }) { Text(AppStrings.restore(lang)) }
            },
            dismissButton = { TextButton(onClick = { restoreConfirm = null }) { Text(AppStrings.cancel(lang)) } },
        )
    }

    deleteConfirm?.let { b ->
        AlertDialog(
            onDismissRequest = { deleteConfirm = null },
            title = { Text(AppStrings.delete(lang)) },
            text = { Text("Permanently delete backup \"${b.name}\"?") },
            confirmButton = {
                Button(onClick = {
                    vm.deleteSavedBackup(b.id)
                    deleteConfirm = null
                }) { Text(AppStrings.delete(lang)) }
            },
            dismissButton = { TextButton(onClick = { deleteConfirm = null }) { Text(AppStrings.cancel(lang)) } },
        )
    }

    renameTarget?.let { b ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(AppStrings.rename(lang)) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(onClick = {
                    vm.renameSavedBackup(b.id, renameDraft)
                    renameTarget = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text(AppStrings.cancel(lang)) } },
        )
    }

    notesTarget?.let { b ->
        AlertDialog(
            onDismissRequest = { notesTarget = null },
            title = { Text("Backup note") },
            text = {
                OutlinedTextField(
                    value = notesDraft,
                    onValueChange = { notesDraft = it },
                    label = { Text("Notes") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(onClick = {
                    vm.updateSavedBackupNotes(b.id, notesDraft)
                    notesTarget = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { notesTarget = null }) { Text(AppStrings.cancel(lang)) } },
        )
    }

    // Diff preview dialog (used for both imported files and saved backup comparison)
    val pending = state.pendingBackupImport
    val diff = state.pendingBackupDiff
    if (pending != null && diff != null) {
        AlertDialog(
            onDismissRequest = vm::dismissBackupDiff,
            title = { Text("Backup diff preview") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(if (diff.hasChanges) "Changes vs current state:" else "Matches current state.")
                    HorizontalDivider()
                    if (diff.details.isEmpty()) {
                        Text("No differences found.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        diff.details.forEach { d ->
                            Text("• $d", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = vm::applyPendingBackup) { Text("Apply") } },
            dismissButton = { TextButton(onClick = vm::dismissBackupDiff) { Text(AppStrings.cancel(lang)) } },
        )
    }
}

@Composable
private fun StatChip(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes <= 0L -> "0 B"
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${"%.1f".format(bytes / 1024.0)} KB"
    else -> "${"%.2f".format(bytes / (1024.0 * 1024.0))} MB"
}
