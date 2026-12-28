package com.rt950pro.repo.ultimate

import java.io.ByteArrayOutputStream
import java.util.Locale

/** Wire codecs & validation for Ferrite's extra `what` record types (official link-protocol Appendix G). */
object ExtraRecordCodec {
    const val PRESET_LEN = 24
    const val APRS_SHORT_LEN = 25
    const val APRS_FULL_LEN = 72
    const val CONTACT_LEN = 23
    const val POSITION_LEN = 8
    const val WAYPOINT_LEN = 25
    const val RADIO_LEN = 14

    data class PresetRecord(
        val index: Int, // 1..16 (UI number); wire index = index - 1
        val name: String,
        val startHz: Long,
        val endHz: Long,
        val stepIndex: Int,
        val mode: Int, // 0 FM, 1 NFM, 2 AM
        val narrow: Boolean,
        val resume: Int = 0,
        val skipsHz: List<Long> = emptyList(),
    ) {
        val modeLabel: String get() = when (mode) { 0 -> "FM"; 1 -> "NFM"; 2 -> "AM"; else -> "M$mode" }
        fun resumeLabel(): String = when (resume) {
            0 -> "Global"; in 1..10 -> "$resume s"; 11 -> "Carrier drop"; 12 -> "Stop on hit"; else -> "Resume $resume"
        }
        fun validate(): List<String> {
            val errs = mutableListOf<String>()
            if (index !in 1..16) errs.add("Preset number out of range 1..16: $index")
            if (name.isBlank() || name.length > 12) errs.add("Preset name must be 1..12 chars")
            if (stepIndex !in 0..13) errs.add("Preset step index must be 0..13: $stepIndex")
            if (mode !in 0..2) errs.add("Preset mode must be 0 (FM), 1 (NFM) or 2 (AM): $mode")
            if (startHz !in 18_000_000L..1_300_000_000L) errs.add("Preset start outside 18–1300 MHz")
            if (endHz <= startHz || endHz > 1_300_000_000L) errs.add("Preset end must be above start and <= 1300 MHz")
            if (crossesBandCut(startHz, endHz)) errs.add("Preset range must not cross 18 or 64 MHz boundaries (SCAN-14)")
            if (resume !in 0..12) errs.add("Invalid resume mode $resume")
            if (skipsHz.size > 48) errs.add("Too many skipped frequencies (${skipsHz.size} > 48)")
            if (skipsHz.size != skipsHz.distinct().size) errs.add("Duplicate skipped frequencies")
            for (s in skipsHz) {
                if (s !in startHz..endHz) errs.add("Skip ${String.format(Locale.US, "%.5f", s / 1_000_000.0)} MHz outside preset range")
            }
            return errs
        }
        private fun crossesBandCut(a: Long, b: Long): Boolean =
            (a < 18_000_000L && b > 18_000_000L) || (a < 64_000_000L && b > 64_000_000L)
    }

    data class AprsRecord(
        val freq5kHz: Int = 28960, // 144.800 MHz / 5 kHz = 28960 (u16 fits up to 327.675 MHz)
        val beaconMode: Int = 2,
        val power: Int = 0,
        val path: Int = 2,
        val digi: Int = 0,
        val beaconAfterVoice: Int = 0,
        val ssid: Int = 7,
        val customPath: String = "",
        val fx25: Int = 16,
        val msgSound: Int = 0,
        val symbol: Int = 0x10, // default symbol index 16 (matches official fixture)
        val txDelay: Int = 30,
        val txLevel: Int = 1,
        val comment: String = "",
        val ambiguity: Int = 0,
        val micE: Int = 0,
        val telemetry: Int = 0,
    ) {
        val freqHz: Long get() = if (freq5kHz == 0) 0L else freq5kHz * 5_000L

        fun validate(): List<String> {
            val errs = mutableListOf<String>()
            if (freq5kHz !in 0..65535) errs.add("APRS freq5kHz out of u16 range")
            if (ssid !in 0..15) errs.add("SSID must be 0..15")
            if (path !in 0..3) errs.add("APRS path must be 0..3")
            if (fx25 !in setOf(0, 16, 32, 64)) errs.add("FX.25 must be 0, 16, 32 or 64")
            if (comment.length > 40) errs.add("APRS comment max 40 chars")
            if (customPath.length > 16) errs.add("Custom path max 16 chars")
            if (txDelay !in 0..255) errs.add("TX delay out of byte range")
            if (txLevel !in 0..2) errs.add("TX level must be 0..2")
            if (ambiguity !in 0..4) errs.add("Ambiguity must be 0..4")
            if (micE !in 0..7) errs.add("Mic-E must be 0..7")
            return errs
        }

        companion object {
            val REGION_144_800 = 28960 // 144.800 MHz in 5 kHz steps (fits u16: 28960)
            val DEFAULT = AprsRecord(freq5kHz = REGION_144_800)
        }
    }

    data class ContactRecord(val index: Int, val call: String, val name: String = "") {
        fun validate(): List<String> {
            val errs = mutableListOf<String>()
            if (!Regex("^[A-Za-z0-9-]{3,9}$").matches(call)) errs.add("Callsign '$call' must be 3–9 chars A-Z, 0-9, '-'")
            if (name.length > 12) errs.add("Contact name max 12 chars")
            return errs
        }
    }

    data class QuickMessageRecord(val slot: Int, val own: Boolean, val text: String) {
        fun validate(): List<String> = buildList {
            if (slot !in 0..8) add("Quick message slot must be 0..8")
            if (text.length > 67) add("Quick message text max 67 characters")
            if (text.any { it.code < 0x20 || it.code > 0x7E || it == '|' || it == '~' || it == '{' }) {
                add("Quick message text must be printable ASCII without '|', '~', '{'")
            }
        }
    }

    data class WaypointRecord(val name: String, val lat: Double, val lon: Double, val source: Int = 0, val wireIndex: Int? = null) {
        val sourceLabel: String get() = when (source) { 0 -> "marked"; 1 -> "aprs"; 2 -> "link"; 3 -> "grid"; else -> "unknown($source)" }
        fun validate(): List<String> = buildList {
            if (name.isBlank() || name.length > 16) add("Waypoint name must be 1..16 characters")
            if (lat !in -90.0..90.0) add("Latitude out of range ±90°")
            if (lon !in -180.0..180.0) add("Longitude out of range ±180°")
            if (source !in 0..3) add("Waypoint source must be 0..3")
        }
        companion object {
            fun sourceFromLabel(s: String): Int = when (s.trim().lowercase(Locale.US)) {
                "marked", "0" -> 0; "aprs", "1" -> 1; "link", "2" -> 2; "grid", "3" -> 3; else -> 0
            }
        }
    }

    data class DtmfMemoryRecord(val number: Int, val symbols: String, val name: String = "") { // number 1..16
        fun validate(): List<String> = buildList {
            if (number !in 1..16) add("DTMF memory number must be 1..16")
            if (symbols.isEmpty() || symbols.length > 16) add("DTMF symbols must be 1..16 characters")
            val up = symbols.uppercase(Locale.US)
            if (!up.all { it in "0123456789ABCD*#" }) add("DTMF symbols may contain only 0-9, A-D, *, #")
            if (name.length > 10 || name.any { it.code < 0x20 || it.code > 0x7E }) add("DTMF name max 10 printable ASCII characters")
        }
    }

    data class RadioRecordData(
        val watch: Int = 1,
        val batterySave: Int = 1,
        val gpsFix: Int = 0,
        val msgSound: Int = 0,
        val lat: Double? = null,
        val lon: Double? = null,
        val fixAgeSec: Int? = null,
    ) {
        fun validate(): List<String> = buildList {
            if (watch !in 0..2) add("Watch must be 0 (off), 1 (A+B) or 2 (A+B+C)")
            if (batterySave !in 0..3) add("Battery Save must be 0..3")
            if (msgSound !in 0..255) add("Message sound index out of byte range")
        }
    }

    fun encodePreset(p: PresetRecord): ByteArray {
        val out = ByteArray(PRESET_LEN)
        writeAscii(out, 0, 12, p.name)
        writeU32(out, 12, p.startHz / 10L)
        writeU32(out, 16, p.endHz / 10L)
        out[20] = p.stepIndex.coerceIn(0, 255).toByte()
        out[21] = p.mode.coerceIn(0, 2).toByte()
        out[22] = if (p.narrow) 1 else 0
        out[23] = p.resume.coerceIn(0, 12).toByte()
        return out
    }

    fun decodePreset(index: Int, b: ByteArray): PresetRecord {
        require(b.size >= 23) { "Preset record too short: ${b.size}" }
        val start10 = readU32(b, 12)
        val end10 = readU32(b, 16)
        return PresetRecord(
            index = index, name = readAscii(b, 0, 12),
            startHz = start10 * 10L, endHz = end10 * 10L,
            stepIndex = b[20].toInt() and 0xFF, mode = b[21].toInt() and 0xFF,
            narrow = (b[22].toInt() and 0xFF) != 0,
            resume = if (b.size > 23) b[23].toInt() and 0xFF else 0,
        )
    }

    fun encodePresetSkips(hzList: List<Long>): ByteArray {
        require(hzList.size <= 48) { "At most 48 skip frequencies" }
        val out = ByteArray(hzList.size * 4)
        for ((i, hz) in hzList.withIndex()) writeU32(out, i * 4, hz / 10L)
        return out
    }

    fun decodePresetSkips(b: ByteArray): List<Long> {
        require(b.size % 4 == 0) { "Preset skips byte length must be a multiple of 4" }
        require(b.size / 4 <= 48) { "At most 48 skip frequencies" }
        return List(b.size / 4) { readU32(b, it * 4) * 10L }
    }

    fun encodeAprs(a: AprsRecord, fullLength: Int = APRS_FULL_LEN): ByteArray {
        val len = if (fullLength >= APRS_FULL_LEN) APRS_FULL_LEN else if (fullLength >= APRS_SHORT_LEN) APRS_SHORT_LEN else 24
        val out = ByteArray(len)
        writeU16(out, 0, a.freq5kHz)
        out[2] = a.beaconMode.toByte()
        out[3] = a.power.toByte()
        out[4] = a.path.toByte()
        out[5] = a.digi.toByte()
        out[6] = a.beaconAfterVoice.toByte()
        out[7] = a.ssid.toByte()
        writeAscii(out, 8, 16, a.customPath)
        if (len >= APRS_SHORT_LEN) out[24] = a.fx25.toByte()
        if (len >= APRS_FULL_LEN) {
            out[25] = a.msgSound.toByte()
            out[26] = a.symbol.toByte()
            out[27] = a.txDelay.toByte()
            out[28] = a.txLevel.toByte()
            writeAscii(out, 29, 40, a.comment)
            out[69] = a.ambiguity.toByte()
            out[70] = a.micE.toByte()
            out[71] = a.telemetry.toByte()
        }
        return out
    }

    fun decodeAprs(b: ByteArray): AprsRecord {
        require(b.size >= 24) { "APRS record too short: ${b.size}" }
        return AprsRecord(
            freq5kHz = readU16(b, 0),
            beaconMode = b[2].toInt() and 0xFF,
            power = b[3].toInt() and 0xFF,
            path = b[4].toInt() and 0xFF,
            digi = b[5].toInt() and 0xFF,
            beaconAfterVoice = b[6].toInt() and 0xFF,
            ssid = b[7].toInt() and 0xFF,
            customPath = readAscii(b, 8, 16),
            fx25 = if (b.size > 24) b[24].toInt() and 0xFF else 0,
            msgSound = if (b.size > 25) b[25].toInt() and 0xFF else 0,
            symbol = if (b.size > 26) b[26].toInt() and 0xFF else 0x10,
            txDelay = if (b.size > 27) b[27].toInt() and 0xFF else 30,
            txLevel = if (b.size > 28) b[28].toInt() and 0xFF else 1,
            comment = if (b.size > 29) readAscii(b, 29, minOf(40, b.size - 29)) else "",
            ambiguity = if (b.size > 69) b[69].toInt() and 0xFF else 0,
            micE = if (b.size > 70) b[70].toInt() and 0xFF else 0,
            telemetry = if (b.size > 71) b[71].toInt() and 0xFF else 0,
        )
    }

    fun encodeContact(c: ContactRecord, deleted: Boolean = false): ByteArray {
        val out = ByteArray(CONTACT_LEN)
        writeAscii(out, 0, 10, c.call.uppercase(Locale.US))
        writeAscii(out, 10, 12, c.name)
        out[22] = if (deleted) 1 else 0
        return out
    }

    fun decodeContact(wireIndex: Int, b: ByteArray): ContactRecord {
        require(b.size >= 23) { "Contact record too short: ${b.size}" }
        return ContactRecord(wireIndex, readAscii(b, 0, 10), readAscii(b, 10, 12))
    }

    fun encodePosition(lat: Double, lon: Double): ByteArray {
        require(lat in -90.0..90.0 && lon in -180.0..180.0) { "Position out of range" }
        val out = ByteArray(8)
        writeI32(out, 0, Math.round(lat * 1e7).toInt())
        writeI32(out, 4, Math.round(lon * 1e7).toInt())
        return out
    }

    fun decodePosition(b: ByteArray): Pair<Double, Double> {
        require(b.size >= 8) { "Position record must be 8 bytes" }
        return (readI32(b, 0) / 1e7) to (readI32(b, 4) / 1e7)
    }

    fun encodeQuick(q: QuickMessageRecord): ByteArray {
        val raw = q.text.encodeToByteArray()
        val txt = raw.copyOf(minOf(67, raw.size))
        val out = ByteArray(1 + txt.size)
        out[0] = if (q.own) 1 else 0
        txt.copyInto(out, 1)
        return out
    }

    fun decodeQuick(wireSlot: Int, b: ByteArray): QuickMessageRecord {
        require(b.isNotEmpty()) { "Quick record empty" }
        val len = minOf(67, b.size - 1)
        return QuickMessageRecord(wireSlot, (b[0].toInt() and 0xFF) and 1 != 0, b.copyOfRange(1, 1 + len).decodeToString())
    }

    fun encodeWaypoint(w: WaypointRecord): ByteArray {
        val out = ByteArray(WAYPOINT_LEN)
        writeAscii(out, 0, 16, w.name)
        writeI32(out, 16, Math.round(w.lat * 1e7).toInt())
        writeI32(out, 20, Math.round(w.lon * 1e7).toInt())
        out[24] = w.source.toByte()
        return out
    }

    fun decodeWaypoint(wireIndex: Int, b: ByteArray): WaypointRecord {
        require(b.size >= WAYPOINT_LEN) { "Waypoint record must be 25 bytes" }
        return WaypointRecord(
            name = readAscii(b, 0, 16),
            lat = readI32(b, 16) / 1e7,
            lon = readI32(b, 20) / 1e7,
            source = b[24].toInt() and 0xFF,
            wireIndex = wireIndex,
        )
    }

    fun encodeDtmf(d: DtmfMemoryRecord): ByteArray {
        val symRaw = d.symbols.uppercase(Locale.US).encodeToByteArray()
        val sym = symRaw.copyOf(minOf(16, symRaw.size))
        val nmRaw = d.name.encodeToByteArray()
        val nm = nmRaw.copyOf(minOf(10, nmRaw.size))
        val out = ByteArray(1 + sym.size + nm.size)
        out[0] = sym.size.toByte()
        sym.copyInto(out, 1)
        nm.copyInto(out, 1 + sym.size)
        return out
    }

    fun decodeDtmf(wireIndex: Int, b: ByteArray): DtmfMemoryRecord {
        require(b.isNotEmpty()) { "DTMF record empty" }
        val slen = (b[0].toInt() and 0xFF).coerceAtMost(b.size - 1).coerceAtMost(16)
        val symbols = b.copyOfRange(1, 1 + slen).decodeToString()
        val name = if (b.size > 1 + slen) b.copyOfRange(1 + slen, minOf(b.size, 1 + slen + 10)).decodeToString() else ""
        return DtmfMemoryRecord(wireIndex + 1, symbols, name)
    }

    fun encodeRadioRecord(r: RadioRecordData, full14: Boolean = false): ByteArray {
        val out = ByteArray(if (full14) 14 else 4)
        out[0] = r.watch.toByte()
        out[1] = r.batterySave.toByte()
        out[2] = r.gpsFix.toByte()
        out[3] = r.msgSound.toByte()
        if (full14) {
            writeI32(out, 4, Math.round((r.lat ?: 0.0) * 1e7).toInt())
            writeI32(out, 8, Math.round((r.lon ?: 0.0) * 1e7).toInt())
            writeU16(out, 12, r.fixAgeSec ?: 0xFFFF)
        }
        return out
    }

    fun decodeRadioRecord(b: ByteArray): RadioRecordData {
        require(b.size >= 4) { "Radio record too short: ${b.size}" }
        return RadioRecordData(
            watch = b[0].toInt() and 0xFF,
            batterySave = b[1].toInt() and 0xFF,
            gpsFix = b[2].toInt() and 0xFF,
            msgSound = b[3].toInt() and 0xFF,
            lat = if (b.size >= 14) readI32(b, 4) / 1e7 else null,
            lon = if (b.size >= 14) readI32(b, 8) / 1e7 else null,
            fixAgeSec = if (b.size >= 14) (readU16(b, 12).let { if (it == 0xFFFF) null else it }) else null,
        )
    }

    private fun writeAscii(out: ByteArray, off: Int, maxLen: Int, s: String) {
        val bytes = s.encodeToByteArray().map { b ->
            val v = b.toInt() and 0xFF
            if (v in 0x20..0x7E) b else '-'.code.toByte()
        }.take(maxLen)
        for (i in bytes.indices) out[off + i] = bytes[i]
    }

    private fun readAscii(b: ByteArray, off: Int, len: Int): String {
        var end = 0
        while (end < len && off + end < b.size && b[off + end].toInt() != 0) end++
        return b.copyOfRange(off, off + end).decodeToString().trimEnd(' ')
    }

    private fun writeU16(out: ByteArray, off: Int, v: Int) {
        out[off] = (v and 0xFF).toByte(); out[off + 1] = ((v ushr 8) and 0xFF).toByte()
    }
    private fun writeU32(out: ByteArray, off: Int, v: Long) {
        out[off] = (v and 0xFFL).toByte(); out[off + 1] = ((v ushr 8) and 0xFFL).toByte()
        out[off + 2] = ((v ushr 16) and 0xFFL).toByte(); out[off + 3] = ((v ushr 24) and 0xFFL).toByte()
    }
    private fun writeI32(out: ByteArray, off: Int, v: Int) = writeU32(out, off, v.toLong() and 0xFFFFFFFFL)
    private fun readU16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)
    private fun readU32(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFFL) or ((b[off + 1].toLong() and 0xFFL) shl 8) or
            ((b[off + 2].toLong() and 0xFFL) shl 16) or ((b[off + 3].toLong() and 0xFFL) shl 24)
    private fun readI32(b: ByteArray, off: Int): Int = readU32(b, off).toInt()
}
