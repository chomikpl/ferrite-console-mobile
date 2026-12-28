package com.rt950pro.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rt950pro.repo.ChannelRecord
import com.rt950pro.repo.ZoneCap
import com.rt950pro.repo.ZoneRecord

@Composable
fun AboutScreen(vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val ctx = LocalContext.current
    val lang = state.prefs.language
    val pkgInfo = remember(ctx) {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
    }
    val versionCode = remember(pkgInfo) {
        if (pkgInfo == null) "—"
        else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkgInfo.longVersionCode.toString()
        else @Suppress("DEPRECATION") pkgInfo.versionCode.toString()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            lang.tr("Informacje", "Info", "Информация"),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )

        // App & Platform
        InfoCard(title = "Ferrite Console Mobile") {
            Text(
                text = lang.tr(
                    "Nieoficjalna aplikacja Android dla Radtel RT-950 Pro z oprogramowaniem Ferrite (ferritefw.dev).",
                    "Unofficial native Android companion app for the Radtel RT-950 Pro running Ferrite firmware (https://ferritefw.dev/).",
                    "Неофициальное Android-приложение для Radtel RT-950 Pro с прошивкой Ferrite (https://ferritefw.dev/).",
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
            InfoKvRow(lang.tr("Wersja", "Version", "Версия"), "${pkgInfo?.versionName ?: "—"} ($versionCode)")
            InfoKvRow(lang.tr("Pakiet", "Package", "Пакет"), ctx.packageName)
            InfoKvRow(lang.tr("System", "Platform", "Система"), "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            InfoKvRow(lang.tr("Telefon", "Device", "Устройство"), "${Build.MANUFACTURER} ${Build.MODEL}")
            InfoKvRow(lang.tr("Protokół", "Protocol", "Протокол"), "Ferrite Link v1 (BLE FFE0/FFE1)")
        }

        // Active Workspace & Hard Limits
        InfoCard(title = lang.tr("Limity i bieżące dane", "Workspace & Hard Limits", "Лимиты и данные")) {
            InfoKvRow(
                lang.tr("Kanały lokalne", "Local channels", "Каналы (лок.)"),
                "${state.channels.size} / ${ChannelRecord.MAX_INDEX}",
            )
            InfoKvRow(
                lang.tr("Strefy lokalne", "Local zones", "Зоны (лок.)"),
                "${state.zones.size} / ${ZoneRecord.MAX_ID}",
            )
            InfoKvRow(
                lang.tr("Limit kanałów/strefę", "Max channels / zone", "Макс. каналов / зона"),
                "${ZoneCap.MAX_CHANNELS_PER_ZONE} (hard limit)",
            )
            InfoKvRow(
                lang.tr("Zapisane kopie", "Saved backups", "Сохранённые копии"),
                "${state.savedBackups.size}",
            )
            InfoKvRow(
                lang.tr("Znak APRS", "APRS callsign", "Позывной APRS"),
                state.aprsProfile.callsign.ifBlank { "—" },
            )
        }

        // Live Radio Snapshot
        InfoCard(title = lang.tr("Radio / Sesja", "Radio & Session", "Радио и сессия")) {
            InfoKvRow(lang.tr("Połączenie", "Link state", "Состояние связи"), state.bleLinkState.name)
            InfoKvRow(lang.tr("Sesja", "Session", "Сессия"), state.sessionState.name)
            InfoKvRow("Firmware", state.radioInfo?.version ?: state.lastHello?.version ?: "n/a")
            InfoKvRow(lang.tr("Kompilacja", "Build", "Сборка"), state.radioInfo?.buildName ?: "n/a")
            InfoKvRow(
                lang.tr("Znak wywoławczy", "Callsign", "Позывной"),
                state.radioInfo?.callsign?.ifBlank { "—" } ?: "—",
            )
            InfoKvRow(
                lang.tr("Pamięć radia", "Radio counts", "Память радио"),
                state.radioInfo?.let { "${it.channelCount} ch · ${it.zoneCount} z" } ?: "—",
            )
            InfoKvRow(
                "MTU / Baud",
                "${state.commMetrics.negotiatedMtu ?: 23} B · ${state.currentRate} bps",
            )
            state.radioState?.let { snap ->
                InfoKvRow(
                    lang.tr("Bateria", "Battery", "Батарея"),
                    "${snap.batteryPct}% (${snap.batteryMv} mV)",
                )
            }
        }

        // BLE Limitations
        InfoCard(title = lang.tr("Ograniczenia Bluetooth LE", "Bluetooth LE Notes", "Ограничения Bluetooth LE")) {
            Text(
                text = lang.tr(
                    "• Odsłuch audio RX (0x56–0x58) wymaga kabla USB.\n• STOCK_RESTORE (0x60) jest zablokowane po BLE.\n• Live View używa strumienia SUB_UI (DICT_VERSION=1) z fallbackiem 0x33.\n• Kompresja LZ jest wyłączona (wantLz=false).",
                    "• RX audio streaming (0x56–0x58) requires a USB cable.\n• STOCK_RESTORE (0x60) is blocked over BLE for safety.\n• Live View uses SUB_UI (DICT_VERSION=1) renewed every 5 s with 0x33 fallback.\n• LZ compression remains disabled (wantLz=false).",
                    "• Приём аудио RX (0x56–0x58) требует кабель USB.\n• STOCK_RESTORE (0x60) заблокирован по BLE.\n• Live View использует SUB_UI (DICT_VERSION=1) с fallback 0x33.\n• Сжатие LZ отключено (wantLz=false).",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // Actions
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("Ferrite Info", vm.buildDeviceSummaryText()))
                    vm.showToast(lang.tr("Skopiowano podsumowanie", "Summary copied", "Сводка скопирована"))
                },
                modifier = Modifier.weight(1f),
            ) {
                Text(lang.tr("Kopiuj info", "Copy info", "Копировать"), fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = { vm.selectMoreTab(MoreTab.DEVICE) },
                modifier = Modifier.weight(1f),
            ) {
                Text("Dev Tools", fontSize = 12.sp)
            }
        }
        OutlinedButton(onClick = vm::replayOnboarding, modifier = Modifier.fillMaxWidth()) {
            Text(lang.tr("Pokaż samouczek startowy", "Replay first-launch tutorial", "Повторить обучение"))
        }
    }
}

@Composable
private fun InfoCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun InfoKvRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
    }
}
