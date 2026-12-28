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
import androidx.compose.material3.Button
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun LogsScreen(vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val lang = state.prefs.language
    var query by remember { mutableStateOf("") }
    var selectedTag by remember { mutableStateOf<LogTag?>(null) }

    val saveLogs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) vm.exportLogsToUri(uri)
    }

    val filtered = remember(state.logs, query, selectedTag, state.devToolsEnabled) {
        val q = query.trim().lowercase()
        state.logs.filter { entry ->
            val rawVisible = state.devToolsEnabled || (entry.tag != LogTag.TX && entry.tag != LogTag.RX)
            val tagMatch = selectedTag == null || entry.tag == selectedTag
            val textMatch = q.isEmpty() || entry.message.lowercase().contains(q) || entry.tag.name.lowercase().contains(q)
            rawVisible && tagMatch && textMatch
        }.asReversed()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${AppStrings.logsTitle(lang)} (${filtered.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { saveLogs.launch("ferrite_console_logs.txt") }) {
                    Text(AppStrings.export(lang), fontSize = 11.sp)
                }
                OutlinedButton(onClick = vm::clearLogs) {
                    Text(AppStrings.clear(lang), fontSize = 11.sp)
                }
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(AppStrings.searchLogs(lang)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        val availableTags = if (state.devToolsEnabled) {
            listOf(null) + LogTag.entries
        } else {
            listOf(null, LogTag.SYS, LogTag.BLE, LogTag.ERR)
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            availableTags.forEach { tag ->
                val sel = selectedTag == tag
                Box(
                    modifier = Modifier
                        .background(
                            if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(8.dp),
                        )
                        .clickable { selectedTag = tag }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = tag?.name ?: AppStrings.all(lang),
                        fontSize = 11.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                        color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        if (!state.devToolsEnabled) {
            Text(
                text = lang.tr(
                    "Surowe ramki TX/RX hex są ukryte. Możesz je włączyć w Ustawieniach → Narzędzia deweloperskie.",
                    "Raw TX/RX hex frames are hidden. Enable them in Settings → Developer tools.",
                ),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                Text(
                    AppStrings.noMatchingLogs(lang),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(filtered, key = { it.id }) { e ->
                    val color = when (e.tag) {
                        LogTag.ERR -> FerriteColors.Red
                        LogTag.TX -> FerriteColors.Blue
                        LogTag.RX -> FerriteColors.Green
                        LogTag.BLE -> FerriteColors.Amber
                        LogTag.SYS -> MaterialTheme.colorScheme.onSurface
                    }
                    Text(
                        text = "${e.timestamp} [${e.tag}] ${e.message}",
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        fontFamily = FontFamily.Monospace,
                        color = color,
                    )
                }
            }
        }
    }
}
