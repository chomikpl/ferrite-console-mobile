package com.rt950pro.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun AboutScreen(vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val lang = state.prefs.language

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(AppStrings.aboutTitle(lang), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Ferrite Console Mobile (Android BLE)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    text = lang.tr(
                        "Unofficial Android companion app for the Radtel RT-950 Pro running Ferrite firmware (https://ferritefw.dev/).",
                        "Unofficial native Android companion app for the Radtel RT-950 Pro running Ferrite firmware (https://ferritefw.dev/).",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = lang.tr(
                        "Protocol: Ferrite Link v1 over native Bluetooth LE (GATT FFE0/FFE1). This is a native Android app and works offline without a browser, Web Serial, or a PWA.",
                        "Protocol: Ferrite Link v1 over native Bluetooth LE (GATT FFE0/FFE1). This is a native Android APK — runs directly without browser Web Serial or PWA.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(lang.tr("Rzeczywiste ograniczenia Bluetooth LE", "Real Bluetooth LE limitations"), style = MaterialTheme.typography.titleSmall)
                Text(
                    text = lang.tr(
                        "• RX audio monitoring (0x56–0x58) requires USB; the BT513 module cannot carry a 12 kHz stream.",
                        "• Receive audio streaming (0x56–0x58) requires a USB cable (BT513 cannot carry 12 kHz audio).",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = lang.tr(
                        "• STOCK_RESTORE (0x60) is blocked over BLE for safety.",
                        "• STOCK_RESTORE (0x60) is blocked over BLE for safety and requires a USB cable.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = lang.tr(
                        "• Live View uses the compact SUB_UI stream (DICT_VERSION=1), renews every 5 seconds, and falls back to UI readback (0x33).",
                        "• Live View uses the compact SUB_UI stream (DICT_VERSION=1) renewed every 5 s with UI (0x33) fallback.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = lang.tr(
                        "• LZ compression remains disabled (wantLz=false).",
                        "• LZ compression (wantLz) remains disabled (wantLz=false).",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        OutlinedButton(onClick = vm::replayOnboarding, modifier = Modifier.fillMaxWidth()) {
            Text("Replay first-launch tutorial")
        }
    }
}
