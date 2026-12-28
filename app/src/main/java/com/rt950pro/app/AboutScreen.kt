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
                        "Nieoficjalna aplikacja towarzysząca na Androida dla Radtel RT-950 Pro z firmware Ferrite (https://ferritefw.dev/).",
                        "Unofficial native Android companion app for the Radtel RT-950 Pro running Ferrite firmware (https://ferritefw.dev/).",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = lang.tr(
                        "Protokół: Ferrite Link v1 po natywnym Bluetooth LE (GATT FFE0/FFE1). To jest natywna aplikacja APK — działa offline bez przeglądarki, Web Serial ani PWA.",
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
                        "• Odsłuch audio RX (0x56–0x58) wymaga kabla USB (moduł BT513 nie przenosi strumienia 12 kHz).",
                        "• Receive audio streaming (0x56–0x58) requires a USB cable (BT513 cannot carry 12 kHz audio).",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = lang.tr(
                        "• Przywracanie oryginalnego firmware STOCK_RESTORE (0x60) jest zablokowane na BLE ze względów bezpieczeństwa.",
                        "• STOCK_RESTORE (0x60) is blocked over BLE for safety and requires a USB cable.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = lang.tr(
                        "• Live View używa kompaktowego strumienia SUB_UI (słownik DICT_VERSION=1) z odnawianiem co 5 s oraz fallbackiem UI (0x33).",
                        "• Live View uses the compact SUB_UI stream (DICT_VERSION=1) renewed every 5 s with UI (0x33) fallback.",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = lang.tr(
                        "• Kompresja LZ (wantLz) pozostaje wyłączona (wantLz=false).",
                        "• LZ compression (wantLz) remains disabled (wantLz=false).",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        OutlinedButton(onClick = vm::replayOnboarding, modifier = Modifier.fillMaxWidth()) {
            Text(lang.tr("Pokaż samouczek startowy ponownie", "Replay first-launch tutorial"))
        }
    }
}
