package com.rt950pro.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rt950pro.repo.LiveCard
import com.rt950pro.repo.LiveRow
import com.rt950pro.repo.LiveViewSnapshot
import com.rt950pro.repo.RadioControlCodec.KeyAction
import com.rt950pro.repo.RadioControlCodec.RadioKey
import com.rt950pro.repo.ScreenItem
import com.rt950pro.repo.rgb565ToArgb
import com.rt950pro.session.SessionState
import kotlin.math.roundToInt

/**
 * Real RT-950 Pro Live View mirroring Ferrite Console's `ReadbackScreen.svelte`
 * (`SUBSCRIBE SUB_UI | SUB_STATE` with `TEXTS` flag + `UI 0x33` fallback readback).
 *
 * Keeps full keypad and side buttons (`PTT` with 30 s watchdog, `S1`, `S2`, `Mute`) underneath.
 * Never shows raw hex or protocol diagnostics on the main display.
 */
@Composable
fun LiveViewScreen(vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val lang = state.prefs.language
    val ready = state.isConnected && state.sessionState == SessionState.READY
    val txCapable = (state.lastHello?.build?.and(0x03) ?: 0) != 0

    // Subscribe only while this screen is active (saves BLE bandwidth & battery)
    LaunchedEffect(ready, state.livePollingEnabled) {
        if (ready && state.livePollingEnabled) {
            vm.startLiveViewStream()
        } else {
            vm.stopLiveViewStream()
        }
    }
    DisposableEffect(Unit) {
        onDispose { vm.stopLiveViewStream() }
    }

    val snap = state.liveViewSnapshot
    val isTx = state.remotePttActive || snap?.keyed == true || state.radioState?.isTx == true

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Header + clean play/pause + refresh
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = AppStrings.liveTitle(lang),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = when (state.liveViewStatus) {
                        LiveViewStatus.STREAMING -> AppStrings.liveStreaming(lang)
                        LiveViewStatus.FALLBACK_POLL -> AppStrings.liveFallback(lang)
                        LiveViewStatus.CONNECTING -> AppStrings.liveConnecting(lang)
                        LiveViewStatus.RECONNECTING -> AppStrings.liveReconnecting(lang)
                        LiveViewStatus.PAUSED -> AppStrings.livePaused(lang)
                        LiveViewStatus.ERROR -> state.liveViewError ?: "Error"
                        LiveViewStatus.DISCONNECTED -> AppStrings.liveNotConnected(lang)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = when (state.liveViewStatus) {
                        LiveViewStatus.STREAMING, LiveViewStatus.FALLBACK_POLL -> FerriteColors.Green
                        LiveViewStatus.CONNECTING, LiveViewStatus.RECONNECTING -> FerriteColors.Amber
                        LiveViewStatus.ERROR -> FerriteColors.Red
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = vm::refreshLiveViewFallback,
                    enabled = ready,
                ) { Text(AppStrings.refresh(lang), fontSize = 11.sp) }
                OutlinedButton(
                    onClick = vm::toggleLivePolling,
                    enabled = ready,
                ) { Text(if (state.livePollingEnabled) AppStrings.pause(lang) else AppStrings.resume(lang), fontSize = 11.sp) }
            }
        }

        // ---- Authentic 240x320 RT-950 Pro Display Frame ----
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .aspectRatio(240f / 320f)
                    .border(
                        width = if (isTx) 3.dp else 2.dp,
                        color = if (isTx) Color(0xFFE53935) else Color(0xFF2B3A48),
                        shape = RoundedCornerShape(14.dp),
                    ),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF070C12)),
                shape = RoundedCornerShape(14.dp),
            ) {
                if (snap != null) {
                    RadioMirrorDisplay(
                        snap = snap,
                        onSlotTap = { letter ->
                            val idx = when (letter) {
                                "B" -> 1
                                "C" -> 2
                                else -> 0
                            }
                            if (ready) vm.switchActiveSlot(idx)
                        },
                    )
                } else {
                    WaitingScreenState(ready = ready, hasRadioState = state.radioState != null)
                }
            }
        }

        // ---- Side Keys Row: PTT (watchdog 30 s) + S1 / S2 / Mute ----
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (txCapable) {
                Button(
                    onClick = vm::toggleRemotePtt,
                    enabled = ready,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.remotePttActive) Color(0xFFD32F2F) else Color(0xFF37474F),
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1.6f).height(48.dp),
                ) {
                    Text(
                        text = if (state.remotePttActive) "■ PTT ${state.remotePttElapsedSec}/30s" else "● PTT (TX)",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1,
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .weight(1.6f)
                        .height(48.dp)
                        .background(Color(0xFF2B2118), RoundedCornerShape(10.dp))
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("PTT niedostępne", fontSize = 11.sp, color = Color(0xFFFFB74D), maxLines = 1)
                }
            }
            KeypadButton("S1", ready, Modifier.weight(0.75f)) { vm.pressRadioKey(RadioKey.SIDE1) }
            KeypadButton("S2", ready, Modifier.weight(0.75f)) { vm.pressRadioKey(RadioKey.SIDE2) }
            KeypadButton("Mute", ready, Modifier.weight(0.8f)) { vm.setActiveSlotQuiet(1) }
        }

        // ---- Function & Navigation Keys ----
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            KeypadButton("MENU", ready, Modifier.weight(1f), accent = Color(0xFF1565C0)) { vm.pressRadioKey(RadioKey.MENU) }
            KeypadButton("▲", ready, Modifier.weight(0.8f)) { vm.pressRadioKey(RadioKey.UP) }
            KeypadButton("EXIT", ready, Modifier.weight(1f), accent = Color(0xFF6A1B1A)) { vm.pressRadioKey(RadioKey.EXIT) }
            KeypadButton("V/M", ready, Modifier.weight(0.85f)) { vm.pressRadioKey(RadioKey.VM) }
            KeypadButton("A/B", ready, Modifier.weight(0.85f)) { vm.pressRadioKey(RadioKey.SLOT) }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            KeypadButton("◀", ready, Modifier.weight(1f)) { vm.pressRadioKey(RadioKey.LEFT) }
            KeypadButton("▼", ready, Modifier.weight(1f)) { vm.pressRadioKey(RadioKey.DOWN) }
            KeypadButton("▶", ready, Modifier.weight(1f)) { vm.pressRadioKey(RadioKey.RIGHT) }
            KeypadButton("↺ -1", ready, Modifier.weight(1f)) { vm.turnRadioKnob(-1) }
            KeypadButton("↻ +1", ready, Modifier.weight(1f)) { vm.turnRadioKnob(+1) }
        }

        // ---- Full Numeric Keypad (0–9, *, #) ----
        val keyRows = listOf(
            listOf(RadioKey.D1, RadioKey.D2, RadioKey.D3),
            listOf(RadioKey.D4, RadioKey.D5, RadioKey.D6),
            listOf(RadioKey.D7, RadioKey.D8, RadioKey.D9),
            listOf(RadioKey.STAR, RadioKey.D0, RadioKey.HASH),
        )
        keyRows.forEach { keyRow ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                keyRow.forEach { k ->
                    KeypadButton(
                        label = k.label,
                        enabled = ready,
                        modifier = Modifier.weight(1f),
                        heightDp = 44,
                    ) { vm.pressRadioKey(k, KeyAction.SHORT) }
                }
            }
        }

        state.liveBanner?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        Text(
            text = AppStrings.liveNote(lang),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WaitingScreenState(ready: Boolean, hasRadioState: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070C12))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = if (ready) "Oczekiwanie na ekran radia…" else "Radio niepołączone",
            color = Color(0xFFCFD8DC),
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = when {
                !ready -> "Połącz się z radiem w zakładce BLE, aby zobaczyć prawdziwy podgląd ekranu."
                hasRadioState -> "Odbieranie pierwszej ramki ekranu po Bluetooth…"
                else -> "Subskrypcja ekranu aktywna — radio wyśle obraz za chwilę."
            },
            color = Color(0xFF78909C),
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

private data class RadioPalette(
    val bg: Color,
    val surface: Color,
    val surfaceActive: Color,
    val line: Color,
    val text: Color,
    val sub: Color,
    val blue: Color,
    val amber: Color,
    val violet: Color,
    val green: Color,
    val red: Color,
)

private fun paletteFor(daylight: Boolean): RadioPalette = if (daylight) {
    RadioPalette(
        bg = Color(0xFFF3F5F8),
        surface = Color(0xFFFFFFFF),
        surfaceActive = Color(0xFFE3EEF9),
        line = Color(0xFFB9C4CF),
        text = Color(0xFF101820),
        sub = Color(0xFF4F5D6B),
        blue = Color(0xFF0D6EFD),
        amber = Color(0xFFD97706),
        violet = Color(0xFF7C3AED),
        green = Color(0xFF15803D),
        red = Color(0xFFDC2626),
    )
} else {
    RadioPalette(
        bg = Color(0xFF070C12),
        surface = Color(0xFF0D151E),
        surfaceActive = Color(0xFF102333),
        line = Color(0xFF22313F),
        text = Color(0xFFEAF2F8),
        sub = Color(0xFF8AA0B2),
        blue = Color(0xFF4FC3F7),
        amber = Color(0xFFFFB74D),
        violet = Color(0xFFB39DDB),
        green = Color(0xFF66BB6A),
        red = Color(0xFFEF5350),
    )
}

@Composable
private fun RadioMirrorDisplay(
    snap: LiveViewSnapshot,
    onSlotTap: (String) -> Unit,
) {
    val pal = paletteFor(snap.isDaylight)
    val title = snap.title.ifEmpty {
        if (snap.screenId == "Home") snap.bar["call"].orEmpty() else snap.screenName
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pal.bg),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Status Bar (matches ReadbackScreen.svelte)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(pal.surface)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = pal.sub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = snap.clockText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = pal.text,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (snap.bar["dry"] == "1") TinyTag("DRY", pal.amber)
                    if (snap.bar["lock"] == "1") Text("🔒", fontSize = 10.sp)
                    if (snap.bar["scan"] == "1") TinyTag("SCN", pal.blue)
                    val watch = snap.bar["watch"]?.toIntOrNull() ?: 0
                    if (watch >= 2) TinyTag(if (watch >= 3) "TW" else "DW", pal.sub)
                    if (snap.bar["bt_on"] == "1") {
                        Text("ᛒ", fontSize = 11.sp, color = if (snap.bar["bt"] == "1") pal.blue else pal.sub)
                    }
                    val battLow = snap.bar["low"] == "1"
                    Box(
                        modifier = Modifier
                            .border(1.dp, if (battLow) pal.red else pal.text, RoundedCornerShape(3.dp))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = "${snap.batteryPct}%",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = if (battLow) pal.red else pal.text,
                        )
                    }
                }
            }
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(pal.line))

            // Main Body: drawn items (t) > home cards > menu/list rows
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    snap.items.isNotEmpty() -> DrawnItemsLayer(snap, pal)
                    snap.cards.isNotEmpty() -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        snap.cards.forEach { card ->
                            HomeCardView(
                                card = card,
                                pal = pal,
                                aprsCard = snap.aprsCard,
                                modifier = if (card.active) Modifier.weight(1.45f) else Modifier.weight(0.9f),
                                onClick = { onSlotTap(card.slot) },
                            )
                        }
                    }
                    snap.rows.isNotEmpty() -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        val selIdx = snap.rows.indexOfFirst { it.selected }.coerceAtLeast(0)
                        val fit = 10
                        val start = (selIdx - fit / 2).coerceIn(0, maxOf(0, snap.rows.size - fit))
                        snap.rows.drop(start).take(fit).forEach { r ->
                            MenuRowView(r, pal)
                        }
                    }
                    else -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = snap.screenName.ifEmpty { "Ekran radia" },
                            color = pal.sub,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 14.sp,
                        )
                    }
                }
            }

            // Bottom Hint Bar
            if (snap.hints.isNotEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(pal.line))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(pal.surface)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    snap.hints.forEach { (k, label) ->
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(k, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = pal.blue, fontFamily = FontFamily.Monospace)
                            Text(label, fontSize = 10.sp, color = pal.sub, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }

        // Overlay: Quick menu / popup / toast
        if (snap.qmenu.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth(0.86f)
                    .background(pal.surface.copy(alpha = 0.96f), RoundedCornerShape(10.dp))
                    .border(1.dp, pal.blue, RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                snap.qmenu.forEach { q ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${q.key} ${q.label}", fontSize = 12.sp, color = pal.text, fontFamily = FontFamily.Monospace)
                        Text(q.value, fontSize = 12.sp, color = pal.blue, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
        (snap.popup ?: snap.toast)?.let { p ->
            Column(
                modifier = Modifier
                    .align(if (snap.popup != null) Alignment.Center else Alignment.BottomCenter)
                    .padding(horizontal = 14.dp, vertical = 28.dp)
                    .fillMaxWidth(0.88f)
                    .background(pal.surface.copy(alpha = 0.97f), RoundedCornerShape(10.dp))
                    .border(1.dp, if (snap.popup != null) pal.amber else pal.line, RoundedCornerShape(10.dp))
                    .padding(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (p.head.isNotBlank()) {
                    Text(p.head, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = pal.text, fontFamily = FontFamily.Monospace)
                }
                if (p.body.isNotBlank()) {
                    Text(p.body, fontSize = 11.sp, color = pal.sub, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

@Composable
private fun DrawnItemsLayer(snap: LiveViewSnapshot, pal: RadioPalette) {
    val barOffsetPx = 20f
    val bodyH = (snap.height - 42f).coerceAtLeast(1f)
    val density = LocalDensity.current
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val scaleX = with(density) { maxWidth.toPx() } / snap.width.toFloat()
        val scaleY = with(density) { maxHeight.toPx() } / bodyH
        snap.items.forEach { it ->
            val leftPx = (it.x * scaleX).roundToInt()
            val topPx = ((it.y - barOffsetPx) * scaleY).roundToInt()
            val widthDp = with(density) { (it.w * scaleX).toDp() }
            val heightDp = with(density) { (it.h * scaleY).toDp() }
            when (it) {
                is ScreenItem.FillRect -> Box(
                    modifier = Modifier
                        .offset { IntOffset(leftPx, topPx) }
                        .width(widthDp)
                        .height(heightDp)
                        .background(Color(rgb565ToArgb(it.rgb565))),
                )
                is ScreenItem.IconDot -> Box(
                    modifier = Modifier
                        .offset { IntOffset(leftPx, topPx) }
                        .size(widthDp, heightDp)
                        .clip(CircleShape)
                        .background(Color(rgb565ToArgb(it.rgb565))),
                )
                is ScreenItem.DrawnText -> {
                    val baseSize = when (it.fontId) {
                        0, 1 -> 12f
                        2 -> 15f
                        3 -> 22f
                        4 -> 26f
                        5 -> 17f
                        6 -> 26f
                        7 -> 28f
                        8 -> 46f
                        9 -> 40f
                        else -> 13f
                    }
                    val weight = if (it.fontId == 0) FontWeight.Medium else FontWeight.Bold
                    val scaledSp = (baseSize * scaleX / density.density * 0.92f).coerceIn(7f, 44f).sp
                    val bgColor = it.bg565?.let { c -> Color(rgb565ToArgb(c)) } ?: Color.Transparent
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(leftPx, topPx) }
                            .width(widthDp)
                            .height(heightDp)
                            .background(bgColor),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = it.text,
                            fontSize = scaledSp,
                            fontWeight = weight,
                            fontFamily = FontFamily.Monospace,
                            color = Color(rgb565ToArgb(it.fg565)).takeIf { c -> c.alpha > 0f } ?: pal.text,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeCardView(
    card: LiveCard,
    pal: RadioPalette,
    aprsCard: Map<String, String>,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val slotColor = when (card.slot) {
        "B" -> pal.amber
        "C" -> pal.violet
        else -> pal.blue
    }
    val stateColor = when {
        card.state == "TX" -> pal.red
        card.state.startsWith("RX") || card.state == "MON" -> pal.green
        card.state == "heard" || card.state == "SCN" -> pal.amber
        else -> pal.sub
    }
    val (freqBig, freqSmall) = splitFreqParts(card.freq)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(if (card.active) pal.surfaceActive else pal.surface, RoundedCornerShape(8.dp))
            .border(1.dp, if (card.active) slotColor.copy(alpha = 0.65f) else pal.line, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Card header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .background(if (card.active) slotColor else Color.Transparent, RoundedCornerShape(4.dp))
                        .border(1.dp, slotColor, RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = card.slot,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (card.active) pal.bg else slotColor,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Text(
                    text = card.head,
                    fontSize = 10.sp,
                    color = pal.sub,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val stateLabel = card.hint.ifEmpty { card.state }
            if (stateLabel.isNotEmpty() && stateLabel != "idle") {
                Text(
                    text = stateLabel,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = stateColor,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }

        // Card name & frequency
        if (card.active) {
            Column {
                if (card.name.isNotBlank()) {
                    Text(
                        text = card.name,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = pal.amber,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                    )
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = freqBig,
                        fontSize = 27.sp,
                        fontWeight = FontWeight.Bold,
                        color = pal.text,
                        fontFamily = FontFamily.Monospace,
                    )
                    if (freqSmall.isNotEmpty()) {
                        Text(
                            text = freqSmall,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = pal.sub,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(bottom = 3.dp, start = 1.dp),
                        )
                    }
                    if (card.place.isNotBlank()) {
                        Text(
                            text = " ${card.place}",
                            fontSize = 10.sp,
                            color = pal.sub,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                }
                val chips = listOf(card.mode, card.tone, card.shift, card.power).filter { it.isNotBlank() }
                if (chips.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        chips.forEach { chip ->
                            Box(
                                modifier = Modifier
                                    .background(pal.bg.copy(alpha = 0.65f), RoundedCornerShape(4.dp))
                                    .border(1.dp, pal.line, RoundedCornerShape(4.dp))
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            ) {
                                Text(chip, fontSize = 9.sp, color = pal.sub, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            }
            // 20-segment S-meter (matches ReadbackScreen.svelte)
            if (card.kind != "aprs") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (i in 0 until 20) {
                        val lit = i < card.meter
                        val segColor = when {
                            !lit -> pal.line.copy(alpha = 0.5f)
                            i >= 17 -> pal.red
                            i >= 12 -> pal.amber
                            else -> pal.green
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(6.dp)
                                .background(segColor, RoundedCornerShape(1.dp)),
                        )
                    }
                    Text(
                        text = card.sLabel.ifEmpty { "S0" },
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = pal.text,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            } else {
                val summary = aprsCard["bottom"].orEmpty().ifEmpty { card.rawKv["last"] ?: "Brak stacji" }
                Text(summary, fontSize = 10.sp, color = pal.sub, fontFamily = FontFamily.Monospace, maxLines = 1)
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = card.name.ifEmpty { freqBig },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = pal.text,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
                Text(
                    text = if (card.name.isNotEmpty()) freqBig else listOf(card.mode, card.power).filter { it.isNotBlank() }.joinToString(" "),
                    fontSize = 12.sp,
                    color = pal.sub,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

@Composable
private fun MenuRowView(row: LiveRow, pal: RadioPalette) {
    val bg = if (row.selected) pal.blue.copy(alpha = 0.25f) else Color.Transparent
    val textColor = when {
        row.grey -> pal.sub.copy(alpha = 0.55f)
        row.selected -> pal.text
        else -> pal.text.copy(alpha = 0.9f)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg, RoundedCornerShape(5.dp))
            .then(if (row.selected) Modifier.border(1.dp, pal.blue.copy(alpha = 0.7f), RoundedCornerShape(5.dp)) else Modifier)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (row.num.isNotBlank()) {
                Text(row.num, fontSize = 11.sp, color = pal.sub, fontFamily = FontFamily.Monospace)
            }
            Text(row.name, fontSize = 12.sp, fontWeight = if (row.selected) FontWeight.Bold else FontWeight.Normal, color = textColor, fontFamily = FontFamily.Monospace)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (row.value.isNotBlank()) {
                Text(row.value, fontSize = 12.sp, color = if (row.selected) pal.blue else pal.sub, fontFamily = FontFamily.Monospace)
            }
            if (row.dot) Text("•", color = pal.amber, fontSize = 13.sp)
        }
    }
}

@Composable
private fun TinyTag(text: String, color: Color) {
    Box(
        modifier = Modifier
            .border(1.dp, color, RoundedCornerShape(2.dp))
            .padding(horizontal = 3.dp, vertical = 0.5.dp),
    ) {
        Text(text, fontSize = 8.sp, fontWeight = FontWeight.Bold, color = color, fontFamily = FontFamily.Monospace)
    }
}

private fun splitFreqParts(freq: String): Pair<String, String> {
    val m = Regex("^(\\d+\\.\\d{3})(\\d{2})$").find(freq.trim())
    return if (m != null) m.groupValues[1] to m.groupValues[2] else freq to ""
}

@Composable
private fun KeypadButton(
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    heightDp: Int = 44,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    Button(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = accent ?: MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            contentColor = if (accent != null) Color.White else MaterialTheme.colorScheme.onSurface,
        ),
        shape = RoundedCornerShape(8.dp),
        modifier = modifier.height(heightDp.dp),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
    }
}
