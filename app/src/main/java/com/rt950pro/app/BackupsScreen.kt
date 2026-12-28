package com.rt950pro.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persistent Backup Manager & Import/Export Center.
 * All backups live on-disk inside `filesDir/backups/` and survive app restarts.
 */
@Composable
fun BackupsScreen(vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val lang = state.prefs.language
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }

    var newBackupName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<SavedBackupMeta?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var restoreConfirm by remember { mutableStateOf<SavedBackupMeta?>(null) }

    val saveFullJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.exportFullBackupToUri(uri)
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            lang.tr("Kopie zapasowe i Import/Eksport", "Backups & Import/Export", "Резервные копии и импорт/экспорт"),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )

        // Create named persistent backup
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = newBackupName,
                    onValueChange = { newBackupName = it },
                    label = { Text(lang.tr("Nazwa kopii", "Backup name", "Имя копии")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        vm.createNamedBackup(newBackupName.ifBlank { "Manual ${fmt.format(Date())}" })
                        newBackupName = ""
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(AppStrings.createBackup(lang) + " (${state.channels.size} ch, ${state.zones.size} z)")
                }
            }
        }

        // Import / Export Center
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(lang.tr("Centrum Import/Eksport", "Import / Export Center", "Центр импорта/экспорта"), style = MaterialTheme.typography.titleSmall)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { saveFullJson.launch("ferrite_backup.json") }, modifier = Modifier.weight(1f)) {
                        Text("Export JSON", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { openFullJson.launch(arrayOf("application/json", "text/*")) }, modifier = Modifier.weight(1f)) {
                        Text("Import + diff", fontSize = 12.sp)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { saveCsv.launch("ferrite_channels.csv") }, modifier = Modifier.weight(1f)) {
                        Text("Export CSV", fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { openCsv.launch(arrayOf("text/*", "application/octet-stream")) }, modifier = Modifier.weight(1f)) {
                        Text("Import CSV", fontSize = 12.sp)
                    }
                }
            }
        }

        Text(
            lang.tr("Zapisane kopie (${state.savedBackups.size})", "Saved backups (${state.savedBackups.size})", "Сохранённые копии (${state.savedBackups.size})"),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (state.savedBackups.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    lang.tr("Brak zapisanych kopii. Utwórz pierwszą powyżej lub zapisz do radia (auto-backup).", "No saved backups yet. Create one above or write to radio for auto-backup.", "Копий пока нет. Создайте первую выше."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(state.savedBackups, key = { it.id }) { b ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(b.name, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                if (b.isAuto) Text("AUTO", fontSize = 10.sp, color = FerriteColors.Amber, fontFamily = FontFamily.Monospace)
                            }
                            Text(
                                "${fmt.format(Date(b.timestampMs))} · ${b.channelCount} ch · ${b.zoneCount} z",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextButton(onClick = { restoreConfirm = b }) { Text(AppStrings.restore(lang), fontSize = 11.sp) }
                                TextButton(onClick = { renameTarget = b; renameDraft = b.name }) { Text(AppStrings.rename(lang), fontSize = 11.sp) }
                                TextButton(onClick = { vm.deleteSavedBackup(b.id) }) { Text(AppStrings.delete(lang), fontSize = 11.sp, color = FerriteColors.Red) }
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
            text = { Text("Replace current local channels/zones with \"${b.name}\" (${b.channelCount} ch, ${b.zoneCount} z)? Undo remains available.") },
            confirmButton = {
                Button(onClick = {
                    vm.restoreSavedBackup(b.id)
                    restoreConfirm = null
                }) { Text(AppStrings.restore(lang)) }
            },
            dismissButton = { TextButton(onClick = { restoreConfirm = null }) { Text(AppStrings.cancel(lang)) } },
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

    // Full JSON backup diff preview dialog (reused from Settings)
    val pending = state.pendingBackupImport
    val diff = state.pendingBackupDiff
    if (pending != null && diff != null) {
        AlertDialog(
            onDismissRequest = vm::dismissBackupDiff,
            title = { Text("Import diff preview") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(if (diff.hasChanges) "Changes detected:" else "Backup matches current state.")
                    HorizontalDivider()
                    diff.details.forEach { d ->
                        Text("• $d", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            },
            confirmButton = { Button(onClick = vm::applyPendingBackup) { Text("Apply") } },
            dismissButton = { TextButton(onClick = vm::dismissBackupDiff) { Text(AppStrings.cancel(lang)) } },
        )
    }
}
