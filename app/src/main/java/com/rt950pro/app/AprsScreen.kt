package com.rt950pro.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rt950pro.aprs.AprsGeo
import com.rt950pro.aprs.AprsMessage
import com.rt950pro.aprs.AprsMsgState
import com.rt950pro.aprs.AprsSortMode
import com.rt950pro.aprs.HeardStation
import com.rt950pro.session.SessionState
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

private enum class AprsTab(val label: String) { HEARD("HEARD"), MSGS("MSGS"), BEACON("Beacon"), MAP("Map") }

@Composable
fun AprsScreen(vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    var tab by remember { mutableStateOf(AprsTab.HEARD) }
    val ready = state.isConnected && state.sessionState == SessionState.READY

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
            Column {
                Text("APRS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "BLE live (HEARD/MSGS/MSG_SEND/BEACON/PHONE_POS) · ${state.sessionState}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = vm::refreshAprsAll, enabled = ready && !state.isBusy) {
                Text("Refresh", fontSize = 12.sp)
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AprsTab.entries.forEach { t ->
                val sel = tab == t
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(
                            if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            RoundedCornerShape(10.dp),
                        )
                        .clickable { tab = t }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = t.label,
                        color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        state.aprsBanner?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }

        when (tab) {
            AprsTab.HEARD -> HeardTab(state, vm)
            AprsTab.MSGS -> MsgsTab(state, vm, ready)
            AprsTab.BEACON -> BeaconTab(state, vm, ready)
            AprsTab.MAP -> MapOfflineTab(state)
        }
    }
}

@Composable
private fun HeardTab(state: ConnectionUiState, vm: ConnectionViewModel) {
    val obsLat = state.settings.observerLat
    val obsLon = state.settings.observerLon
    val filtered = remember(state.aprsHeard, state.aprsFilterQuery, state.aprsSortMode, obsLat, obsLon) {
        val q = state.aprsFilterQuery.trim().lowercase()
        val list = state.aprsHeard.filter { s ->
            q.isEmpty() || s.call.lowercase().contains(q) || s.comment.lowercase().contains(q) || s.path.lowercase().contains(q)
        }
        when (state.aprsSortMode) {
            AprsSortMode.RECENT -> list.sortedBy { it.agoSeconds }
            AprsSortMode.DISTANCE -> list.sortedBy { s ->
                if (s.hasPosition) AprsGeo.distanceKm(obsLat, obsLon, s.lat!!, s.lon!!) else Double.MAX_VALUE
            }
            AprsSortMode.CALLSIGN -> list.sortedBy { it.call }
            AprsSortMode.TIMES_HEARD -> list.sortedByDescending { it.timesHeard }
        }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = state.aprsFilterQuery,
            onValueChange = vm::setAprsFilter,
            label = { Text("Filter callsign / path / comment") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AprsSortMode.entries.forEach { m ->
                val sel = state.aprsSortMode == m
                Box(
                    modifier = Modifier
                        .background(
                            if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            RoundedCornerShape(8.dp),
                        )
                        .clickable { vm.setAprsSort(m) }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = when (m) {
                            AprsSortMode.RECENT -> "Age"
                            AprsSortMode.DISTANCE -> "Dist"
                            AprsSortMode.CALLSIGN -> "Call"
                            AprsSortMode.TIMES_HEARD -> "Count"
                        },
                        fontSize = 11.sp,
                        color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No heard stations. Connect and tap Refresh.", style = MaterialTheme.typography.bodySmall)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(filtered) { s ->
                    HeardRow(s, obsLat, obsLon)
                }
            }
        }
    }
}

@Composable
private fun HeardRow(s: HeardStation, obsLat: Double, obsLon: Double) {
    val distText = if (s.hasPosition) {
        String.format(Locale.US, "%.1f km · %.0f°", AprsGeo.distanceKm(obsLat, obsLon, s.lat!!, s.lon!!), AprsGeo.bearingDeg(obsLat, obsLon, s.lat!!, s.lon!!))
    } else "no GPS"
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = "${s.call}  ${s.symTable ?: ""}${s.symCode ?: ""}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "${AprsGeo.formatAge(s.agoSeconds)} · ×${s.timesHeard}",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = "$distText · ${s.path}",
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (s.comment.isNotBlank()) {
                Text(s.comment, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun MsgsTab(state: ConnectionUiState, vm: ConnectionViewModel, ready: Boolean) {
    var to by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = to,
                        onValueChange = { to = it.uppercase().take(9) },
                        label = { Text("To (e.g. W1AW-7)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            vm.sendAprsMessage(to, text)
                            text = ""
                        },
                        enabled = ready && !state.isBusy && to.isNotBlank() && text.isNotBlank(),
                    ) {
                        Text("Send")
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(67) },
                    label = { Text("Message (max 67 ASCII characters; | ~ { not allowed)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf("QRV", "QTH", "73", "TEST").forEach { preset ->
                        OutlinedButton(
                            onClick = { text = preset },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(preset, fontSize = 10.sp)
                        }
                    }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Messages (${state.aprsMessages.size})", style = MaterialTheme.typography.labelLarge)
            OutlinedButton(onClick = vm::markAprsMessagesRead, enabled = ready && !state.isBusy) {
                Text("Mark all read", fontSize = 11.sp)
            }
        }
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(state.aprsMessages) { m -> MsgRow(m) }
        }
    }
}

@Composable
private fun MsgRow(m: AprsMessage) {
    val accent = when (m.state) {
        AprsMsgState.ACKED -> Color(0xFF81C784)
        AprsMsgState.UNREAD -> Color(0xFF64B5F6)
        AprsMsgState.FAILED, AprsMsgState.REJECTED -> Color(0xFFE57373)
        else -> Color(0xFFFFB74D)
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${if (m.inbound) "←" else "→"} ${m.peer}", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                Text("${m.state.name} · ${AprsGeo.formatAge(m.agoSeconds)}", fontSize = 11.sp, color = accent, fontFamily = FontFamily.Monospace)
            }
            Text(m.text, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun BeaconTab(state: ConnectionUiState, vm: ConnectionViewModel, ready: Boolean) {
    val aprs = state.aprsProfile
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = aprs.callsign,
            onValueChange = { vm.updateAprsProfile(aprs.copy(callsign = it.uppercase().take(9))) },
            label = { Text("Callsign") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = aprs.path,
                onValueChange = { vm.updateAprsProfile(aprs.copy(path = it.uppercase().take(16))) },
                label = { Text("Path (for example WIDE1-1,WIDE2-1)") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = aprs.intervalMinutes.toString(),
                onValueChange = { vm.updateAprsProfile(aprs.copy(intervalMinutes = it.filter(Char::isDigit).toIntOrNull()?.coerceIn(1, 120) ?: 15)) },
                label = { Text("Min") },
                singleLine = true,
                modifier = Modifier.weight(0.35f),
            )
        }
        OutlinedTextField(
            value = aprs.comment,
            onValueChange = { vm.updateAprsProfile(aprs.copy(comment = it.take(40))) },
            label = { Text("Comment (max 40 characters)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Use phone GPS for beacon position (PHONE_POS)", style = MaterialTheme.typography.bodySmall)
            Switch(checked = state.aprsSendPhonePosInBeacon, onCheckedChange = vm::setAprsSendPhonePosInBeacon)
        }
        Text(
            text = "Pozycja obserwatora: ${String.format(Locale.US, "%.4f, %.4f", state.settings.observerLat, state.settings.observerLon)} (${AprsGeo.maidenhead(state.settings.observerLat, state.settings.observerLon)})",
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = vm::sendPhonePositionFromGps, enabled = ready && !state.isBusy, modifier = Modifier.weight(1f)) {
                Text("Send PHONE_POS", fontSize = 12.sp)
            }
            Button(onClick = vm::triggerAprsBeacon, enabled = ready && !state.isBusy, modifier = Modifier.weight(1f)) {
                Text("BEACON teraz", fontSize = 12.sp)
            }
        }
        Text(
            text = "The interval and comment are stored in the local profile/JSON backup. BEACON and PHONE_POS are sent directly to Ferrite over BLE.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MapOfflineTab(state: ConnectionUiState) {
    val obsLat = state.settings.observerLat
    val obsLon = state.settings.observerLon
    val withPos = state.aprsHeard.filter { it.hasPosition }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Offline radar view (no network map tiles; works without internet)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .background(Color(0xFF0A1216), RoundedCornerShape(12.dp))
                .border(1.dp, Color(0xFF263842), RoundedCornerShape(12.dp)),
        ) {
            Canvas(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val maxR = minOf(cx, cy) * 0.92f
                listOf(0.33f, 0.66f, 1f).forEach { frac ->
                    drawCircle(color = Color(0xFF1E3A46), radius = maxR * frac, center = Offset(cx, cy), style = Stroke(width = 1.5f))
                }
                drawLine(Color(0xFF1E3A46), Offset(cx - maxR, cy), Offset(cx + maxR, cy), 1f)
                drawLine(Color(0xFF1E3A46), Offset(cx, cy - maxR), Offset(cx, cy + maxR), 1f)
                drawCircle(Color(0xFF64B5F6), radius = 6f, center = Offset(cx, cy))

                val scaleKm = 50.0
                withPos.forEach { st ->
                    val dKm = AprsGeo.distanceKm(obsLat, obsLon, st.lat!!, st.lon!!).coerceAtMost(scaleKm)
                    val brgRad = Math.toRadians(AprsGeo.bearingDeg(obsLat, obsLon, st.lat!!, st.lon!!))
                    val r = (dKm / scaleKm).toFloat() * maxR
                    val px = cx + r * sin(brgRad).toFloat()
                    val py = cy - r * cos(brgRad).toFloat()
                    drawCircle(Color(0xFF81C784), radius = 7f, center = Offset(px, py))
                }
            }
        }
        Text("Coordinate list (radar range: 50 km):", style = MaterialTheme.typography.labelMedium)
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(withPos) { s ->
                val d = AprsGeo.distanceKm(obsLat, obsLon, s.lat!!, s.lon!!)
                val b = AprsGeo.bearingDeg(obsLat, obsLon, s.lat!!, s.lon!!)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(s.call, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    Text(
                        String.format(Locale.US, "%.4f, %.4f  (%.1f km / %.0f°)", s.lat, s.lon, d, b),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.height(2.dp))
    }
}
