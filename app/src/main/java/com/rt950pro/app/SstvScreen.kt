package com.rt950pro.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rt950pro.sstv.SstvAudioCodec
import com.rt950pro.sstv.SstvFrame
import com.rt950pro.sstv.SstvMode

/**
 * SSTV TX-only screen: image picker + center-crop, mode preview, WAV/PCM export.
 * Live RX/audio streaming over BLE is intentionally disabled in this setup.
 */
@Composable
fun SstvScreen(vm: ConnectionViewModel) {
    val state by vm.ui.collectAsState()
    val ctx = LocalContext.current
    var mode by remember { mutableStateOf(SstvMode.MARTIN_M1) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val src = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return@rememberLauncherForActivityResult
        val scaled = centerCropScale(src, mode.width, mode.height)
        previewBitmap = scaled
        val pixels = IntArray(mode.width * mode.height)
        scaled.getPixels(pixels, 0, mode.width, 0, 0, mode.width, mode.height)
        vm.setSstvDraftFrame(SstvFrame(mode.width, mode.height, mode, pixels))
    }

    val saveWav = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        vm.exportSstvWavToUri(uri, mode)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("SSTV — Transmit Only (TX / WAV)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2118)),
        ) {
            Text(
                text = "TX-only mode (no live RX audio decoding). BLE cannot stream audio — " +
                    "generate a WAV/PCM file (Martin M1) and play it via an audio cable or mic input.",
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFFFB74D),
                modifier = Modifier.padding(10.dp),
            )
        }

        // Mode selector
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SstvMode.entries.forEach { m ->
                val sel = mode == m
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(
                            if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            RoundedCornerShape(8.dp),
                        )
                        .clickable { mode = m }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "${m.displayName}\n${m.approxDurationSec}s",
                        fontSize = 11.sp,
                        lineHeight = 13.sp,
                        color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        // Preview canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(mode.width.toFloat() / mode.height.toFloat())
                .background(Color(0xFF0A0C10), RoundedCornerShape(10.dp))
                .border(1.dp, Color(0xFF262C36), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = previewBitmap ?: state.sstvFrame?.let { frameToBitmap(it) }
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "SSTV transmit preview",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text("Wybierz obraz z galerii lub wygeneruj test pattern.", style = MaterialTheme.typography.bodySmall)
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { pickImage.launch("image/*") }, modifier = Modifier.weight(1f)) {
                Text("Galeria (kadrowanie)", fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = {
                    val pat = SstvAudioCodec.generateTestPattern(mode)
                    vm.setSstvDraftFrame(pat)
                    previewBitmap = frameToBitmap(pat)
                },
                modifier = Modifier.weight(1f),
            ) {
                Text("Test bars", fontSize = 12.sp)
            }
        }

        Button(
            onClick = { saveWav.launch("sstv_tx_${mode.name.lowercase()}.wav") },
            enabled = state.sstvFrame != null && !state.isBusy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Generuj i eksportuj WAV (${mode.displayName}, 11025 Hz)", fontSize = 12.sp)
        }

        state.sstvBanner?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }

        Text("Transmit export history (${state.sstvHistory.size})", style = MaterialTheme.typography.titleSmall)
        if (state.sstvHistory.isEmpty()) {
            Text("No saved transmit files.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            state.sstvHistory.forEach { entry ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
                ) {
                    Text(
                        text = entry,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
        }
    }
}

private fun centerCropScale(src: Bitmap, targetW: Int, targetH: Int): Bitmap {
    val srcRatio = src.width.toFloat() / src.height.toFloat()
    val tgtRatio = targetW.toFloat() / targetH.toFloat()
    val cropW: Int
    val cropH: Int
    val x: Int
    val y: Int
    if (srcRatio > tgtRatio) {
        cropH = src.height
        cropW = (src.height * tgtRatio).toInt()
        x = (src.width - cropW) / 2
        y = 0
    } else {
        cropW = src.width
        cropH = (src.width / tgtRatio).toInt()
        x = 0
        y = (src.height - cropH) / 2
    }
    val cropped = Bitmap.createBitmap(src, x.coerceAtLeast(0), y.coerceAtLeast(0), cropW.coerceAtLeast(1), cropH.coerceAtLeast(1))
    return Bitmap.createScaledBitmap(cropped, targetW, targetH, true)
}

private fun frameToBitmap(frame: SstvFrame): Bitmap =
    Bitmap.createBitmap(frame.argbPixels, frame.width, frame.height, Bitmap.Config.ARGB_8888)
