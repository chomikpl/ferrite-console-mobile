package com.rt950pro.repo

import com.rt950pro.protocol.Link
import com.rt950pro.protocol.Status
import com.rt950pro.session.FerriteException
import com.rt950pro.session.FerriteSession
import com.rt950pro.session.NotAuthorisedException

data class SlotStateInfo(
    val slotIndex: Int,
    val flags: Int,
    val channelWireIndex: Int?,
    val zoneWireIndex: Int?,
    val freqHz: Long,
    val modeId: Int,
    val powerId: Int,
    val signalDbm: Int?,
    val name: String,
) {
    val label: String get() = when (slotIndex) { 0 -> "A"; 1 -> "B"; 2 -> "C"; else -> "$slotIndex" }
    val modeName: String get() = when (modeId) { 0 -> "FM"; 1 -> "NFM"; 2 -> "AM"; 3 -> "USB"; 4 -> "LSB"; 5 -> "CW"; 6 -> "WFM"; 7 -> "NAM"; else -> "M$modeId" }
    val powerName: String get() = when (powerId) { 0 -> "LOW"; 1 -> "MID"; 2 -> "HIGH"; else -> "P$powerId" }
    val isOpen: Boolean get() = (flags and 4) != 0
    val isTx: Boolean get() = (flags and 8) != 0
    val isAprs: Boolean get() = (flags and 16) != 0
}

data class RadioStateSnapshot(
    val activeSlot: Int,
    val flags: Int,
    val batteryPct: Int,
    val batteryMv: Int,
    val gpsState: Int,
    val satsCount: Int,
    val latDeg: Double?,
    val lonDeg: Double?,
    val slots: List<SlotStateInfo>,
) {
    val isTx: Boolean get() = (flags and 1) != 0
    val isDryTx: Boolean get() = (flags and 2) != 0
    val isLocked: Boolean get() = (flags and 4) != 0
    val isBatteryLow: Boolean get() = (flags and 8) != 0
    val gpsLabel: String get() = when (gpsState) { 1 -> "Szukanie"; 2 -> "FIX ($satsCount sat)"; else -> "OFF" }
}

data class RadioClockInfo(
    val utcSeconds: Long,
    val source: Int,
) {
    val sourceName: String get() = when (source) { 1 -> "GPS"; 2 -> "Ustawiony (link/ręcznie)"; else -> "Brak" }
}

/**
 * Exact Ferrite `INFO` (0x02) response mirrored from `ferrite-app/src/link.rs::info`.
 * Only fields genuinely returned by the radio are populated; never fabricated.
 */
data class RadioInfo(
    val version: String,
    val channelCount: Int,
    val zoneCount: Int,
    val presetCount: Int,
    val settingsLen: Int,
    val region: Int,
    val callsign: String,
    val build: Int,
    val uidHex: String? = null,
    val layoutOwn: Int? = null,
    val layoutFound: Int? = null,
    val listsGen: ULong? = null,
) {
    val buildName: String
        get() = when (build and 0x3F) {
            0 -> "receive"
            1 -> "tx"
            2 -> "tx-dry"
            3 -> "tx+dry"
            else -> "unknown"
        }
    val isTxBuild: Boolean get() = (build and 0x03) != 0
    val isDryTxBuild: Boolean get() = (build and 0x3F) == 2 || (build and 0x3F) == 3
    val isBenchBuild: Boolean get() = (build and 0x80) != 0
    val isUnofficialBuild: Boolean get() = (build and 0x40) != 0
}

/** Exact Ferrite v1 codecs for `STATE` (0x34), `CLOCK` (0x63), and `TUNE` (0x35). */
object RadioControlCodec {
    const val STATE_RADIO_LEN = 16
    const val STATE_SLOT_LEN = 29
    const val STATE_TOTAL_LEN = STATE_RADIO_LEN + 3 * STATE_SLOT_LEN // 103 B
    private const val NO_POS = Int.MAX_VALUE
    private const val NO_SIGNAL = Short.MIN_VALUE.toInt()

    /**
     * Exact partial delta merge for `EVENT` kind `STATE (6)` mirrored 1:1 from
     * `console-main/core/src/state.rs::merge` (LINK-67.1).
     * Bit 0 = radio header (16 B), bits 1..3 = slots A/B/C (29 B each).
     * Returns null when the full record is needed (no prior record and not `PART_ALL`, or truncated).
     */
    fun mergeStateDelta(prevRaw: ByteArray?, bodyAfterKind: ByteArray): ByteArray? {
        if (bodyAfterKind.isEmpty()) return null
        val parts = bodyAfterKind[0].toInt() and 0xFF
        val rec = when {
            prevRaw != null && prevRaw.size == STATE_TOTAL_LEN -> prevRaw.copyOf()
            parts == 0x0F -> ByteArray(STATE_TOTAL_LEN)
            else -> return null
        }
        var off = 1
        for (i in 0 until 4) {
            if ((parts and (1 shl i)) == 0) continue
            val (at, len) = if (i == 0) 0 to STATE_RADIO_LEN else (STATE_RADIO_LEN + (i - 1) * STATE_SLOT_LEN) to STATE_SLOT_LEN
            if (off + len > bodyAfterKind.size) return null
            bodyAfterKind.copyInto(rec, destinationOffset = at, startIndex = off, endIndex = off + len)
            off += len
        }
        return if (off == bodyAfterKind.size) rec else null
    }

    fun decodeState(rest: ByteArray): RadioStateSnapshot {
        require(rest.size >= STATE_TOTAL_LEN) { "STATE too short: ${rest.size} (expected $STATE_TOTAL_LEN)" }
        val activeSlot = rest[1].toInt() and 0xFF
        val flags = rest[2].toInt() and 0xFF
        val battPct = rest[3].toInt() and 0xFF
        val battMv = (rest[4].toInt() and 0xFF) or ((rest[5].toInt() and 0xFF) shl 8)
        val gps = rest[6].toInt() and 0xFF
        val sats = rest[7].toInt() and 0xFF
        val latRaw = readI32Le(rest, 8)
        val lonRaw = readI32Le(rest, 12)
        val hasPos = latRaw != NO_POS && lonRaw != NO_POS

        val slots = (0 until 3).map { s ->
            val off = STATE_RADIO_LEN + s * STATE_SLOT_LEN
            val sf = rest[off].toInt() and 0xFF
            val ch = readU16Le(rest, off + 1).takeIf { it != 0xFFFF }
            val zn = readU16Le(rest, off + 3).takeIf { it != 0xFFFE && it != 0xFFFF }
            val freq10 = readU32Le(rest, off + 5)
            val mode = rest[off + 9].toInt() and 0xFF
            val power = rest[off + 10].toInt() and 0xFF
            val sigRaw = readI16Le(rest, off + 11)
            var nameEnd = off + 13
            while (nameEnd < off + 29 && rest[nameEnd].toInt() != 0) nameEnd++
            val name = rest.copyOfRange(off + 13, nameEnd).decodeToString()
            SlotStateInfo(
                slotIndex = s,
                flags = sf,
                channelWireIndex = ch,
                zoneWireIndex = zn,
                freqHz = freq10 * 10L,
                modeId = mode,
                powerId = power,
                signalDbm = if (sigRaw == NO_SIGNAL) null else sigRaw,
                name = name,
            )
        }
        return RadioStateSnapshot(
            activeSlot = activeSlot,
            flags = flags,
            batteryPct = battPct,
            batteryMv = battMv,
            gpsState = gps,
            satsCount = sats,
            latDeg = if (hasPos) latRaw / 10_000_000.0 else null,
            lonDeg = if (hasPos) lonRaw / 10_000_000.0 else null,
            slots = slots,
        )
    }

    fun encodeState(snap: RadioStateSnapshot): ByteArray {
        val out = ByteArray(STATE_TOTAL_LEN)
        out[0] = 1 // VERSION
        out[1] = snap.activeSlot.toByte()
        out[2] = snap.flags.toByte()
        out[3] = snap.batteryPct.toByte()
        out[4] = (snap.batteryMv and 0xFF).toByte()
        out[5] = ((snap.batteryMv ushr 8) and 0xFF).toByte()
        out[6] = snap.gpsState.toByte()
        out[7] = snap.satsCount.toByte()
        val latRaw = snap.latDeg?.let { (it * 10_000_000.0).toInt() } ?: NO_POS
        val lonRaw = snap.lonDeg?.let { (it * 10_000_000.0).toInt() } ?: NO_POS
        writeI32Le(out, 8, latRaw)
        writeI32Le(out, 12, lonRaw)

        for (s in 0 until 3) {
            val slot = snap.slots.getOrNull(s) ?: continue
            val off = STATE_RADIO_LEN + s * STATE_SLOT_LEN
            out[off] = slot.flags.toByte()
            val ch = slot.channelWireIndex ?: 0xFFFF
            val zn = slot.zoneWireIndex ?: 0xFFFF
            out[off + 1] = (ch and 0xFF).toByte()
            out[off + 2] = ((ch ushr 8) and 0xFF).toByte()
            out[off + 3] = (zn and 0xFF).toByte()
            out[off + 4] = ((zn ushr 8) and 0xFF).toByte()
            val f10 = slot.freqHz / 10L
            out[off + 5] = (f10 and 0xFFL).toByte()
            out[off + 6] = ((f10 ushr 8) and 0xFFL).toByte()
            out[off + 7] = ((f10 ushr 16) and 0xFFL).toByte()
            out[off + 8] = ((f10 ushr 24) and 0xFFL).toByte()
            out[off + 9] = slot.modeId.toByte()
            out[off + 10] = slot.powerId.toByte()
            val sig = slot.signalDbm ?: NO_SIGNAL
            out[off + 11] = (sig and 0xFF).toByte()
            out[off + 12] = ((sig ushr 8) and 0xFF).toByte()
            val nb = slot.name.encodeToByteArray().take(16).toByteArray()
            nb.copyInto(out, off + 13)
        }
        return out
    }

    fun decodeClock(rest: ByteArray): RadioClockInfo {
        if (rest.size < 5) return RadioClockInfo(0, 0)
        val sec = readU32Le(rest, 0)
        val src = rest[4].toInt() and 0xFF
        return RadioClockInfo(sec, src)
    }

    fun encodeInfo(info: RadioInfo): ByteArray {
        val ver = info.version.encodeToByteArray().take(32).toByteArray()
        val call = info.callsign.encodeToByteArray().take(16).toByteArray()
        val out = java.io.ByteArrayOutputStream()
        out.write(ver.size)
        out.write(ver)
        out.write(info.channelCount and 0xFF)
        out.write((info.channelCount ushr 8) and 0xFF)
        out.write(info.zoneCount and 0xFF)
        out.write((info.zoneCount ushr 8) and 0xFF)
        out.write(info.presetCount and 0xFF)
        out.write(info.settingsLen and 0xFF)
        out.write((info.settingsLen ushr 8) and 0xFF)
        out.write(info.region and 0xFF)
        out.write(call.size)
        out.write(call)
        out.write(info.build and 0xFF)
        val uidBytes = ByteArray(8)
        if (!info.uidHex.isNullOrBlank()) {
            val clean = info.uidHex.replace(":", "").replace(" ", "")
            for (i in 0 until minOf(8, clean.length / 2)) {
                uidBytes[i] = clean.substring(i * 2, i * 2 + 2).toIntOrNull(16)?.toByte() ?: 0
            }
        }
        out.write(uidBytes)
        if (info.layoutOwn != null && info.layoutFound != null) {
            out.write(info.layoutOwn and 0xFF)
            out.write(info.layoutFound and 0xFF)
            val gen = info.listsGen ?: 0uL
            for (i in 0 until 4) out.write(((gen shr (8 * i)) and 0xFFuL).toInt())
        }
        return out.toByteArray()
    }

    fun decodeInfo(rest: ByteArray): RadioInfo {
        require(rest.isNotEmpty()) { "INFO too short: ${rest.size}" }
        var p = 0
        val verLen = rest[p++].toInt() and 0xFF
        require(p + verLen <= rest.size) { "INFO version truncated" }
        val version = rest.copyOfRange(p, p + verLen).decodeToString()
        p += verLen
        require(p + 8 <= rest.size) { "INFO counts truncated" }
        val chCount = readU16Le(rest, p); p += 2
        val zCount = readU16Le(rest, p); p += 2
        val presets = rest[p++].toInt() and 0xFF
        val settingsLen = readU16Le(rest, p); p += 2
        val region = rest[p++].toInt() and 0xFF
        var callsign = ""
        if (p < rest.size) {
            val callLen = rest[p++].toInt() and 0xFF
            if (p + callLen <= rest.size) {
                callsign = rest.copyOfRange(p, p + callLen).decodeToString()
                p += callLen
            }
        }
        val build = if (p < rest.size) rest[p++].toInt() and 0xFF else 0
        val uidHex = if (p + 8 <= rest.size) {
            val uid = rest.copyOfRange(p, p + 8)
            p += 8
            if (uid.any { it.toInt() != 0 }) {
                uid.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
            } else null
        } else null
        val layoutOwn = if (p + 2 <= rest.size) rest[p++].toInt() and 0xFF else null
        val layoutFound = if (layoutOwn != null && p < rest.size) rest[p++].toInt() and 0xFF else null
        val listsGen = if (p + 4 <= rest.size) {
            var g = 0uL
            for (i in 0 until 4) g = g or ((rest[p + i].toULong() and 0xFFuL) shl (8 * i))
            g
        } else null
        return RadioInfo(
            version = version,
            channelCount = chCount,
            zoneCount = zCount,
            presetCount = presets,
            settingsLen = settingsLen,
            region = region,
            callsign = callsign,
            build = build,
            uidHex = uidHex,
            layoutOwn = layoutOwn,
            layoutFound = layoutFound,
            listsGen = listsGen,
        )
    }

    fun encodeClockSet(utcSeconds: Long): ByteArray = byteArrayOf(
        (utcSeconds and 0xFFL).toByte(),
        ((utcSeconds ushr 8) and 0xFFL).toByte(),
        ((utcSeconds ushr 16) and 0xFFL).toByte(),
        ((utcSeconds ushr 24) and 0xFFL).toByte(),
    )

    /** `SLOT` mask bits mirrored 1:1 from `ferrite-core/src/link.rs::slot`. */
    object SlotMask {
        const val FREQ: Int = 0x01
        const val MODE: Int = 0x02
        const val POWER: Int = 0x04
        const val RX_TONE: Int = 0x08
        const val TX_TONE: Int = 0x10
        const val VFO: Int = 0x20
        const val ACTIVE: Int = 0x40
        const val OFFSET: Int = 0x80
    }

    /** `TUNE` op codes mirrored 1:1 from `ferrite-core/src/link.rs::tune`. */
    object TuneOp {
        const val CHANNEL: Int = 1
        const val STEP: Int = 2
        const val GROUP: Int = 3
        const val ZONE: Int = 4
        const val SCAN: Int = 5
        const val QUIET: Int = 6
    }

    /** `KEY` remote PTT constants mirrored 1:1 from `ferrite-core/src/link.rs::key`. */
    object KeyPtt {
        const val PTT_CODE: Int = 0x80
        const val OFF: Int = 0
        const val ON: Int = 1
        const val ALIVE: Int = 2
        const val ACTIVE_SLOT: Int = 0xFF
        const val KNOB_CODE: Int = 0x81
        const val KNOB_MAX: Int = 20
        const val KEEPALIVE_MS: Long = 500L
        /** Client-side safety watchdog: auto-unkey after 30 s continuous TX. */
        const val MAX_TX_WATCHDOG_MS: Long = 30_000L
    }

    /** Keypad & side-key press actions (`ferrite-core/src/link.rs::key`). */
    enum class KeyAction(val code: Int) {
        UP(0), DOWN(1), SHORT(2), LONG(3),
    }

    /** Exact stock RT-950 Pro keypad & side-key codes (`tools/ferrite_link.py::KEY_CODES`). */
    enum class RadioKey(val code: Int, val label: String) {
        SIDE1(0, "Side1 / PF1"),
        SIDE2(1, "Side2 / PF2"),
        VM(2, "V/M"),
        SLOT(3, "A/B"),
        LEFT(4, "◀"),
        RIGHT(5, "▶"),
        MENU(6, "MENU"),
        UP(7, "▲"),
        DOWN(8, "▼"),
        EXIT(9, "EXIT"),
        D1(10, "1"),
        D2(11, "2"),
        D3(12, "3"),
        STAR(13, "*"),
        D4(14, "4"),
        D5(15, "5"),
        D6(16, "6"),
        D0(17, "0"),
        D7(18, "7"),
        D8(19, "8"),
        D9(20, "9"),
        HASH(21, "#"),
    }

    /** `KEY` keypad/side button frame: `[keyCode, action]`. */
    fun encodeKey(key: RadioKey, action: KeyAction = KeyAction.SHORT): ByteArray =
        byteArrayOf(key.code.toByte(), action.code.toByte())

    /** `KEY` knob step frame: `[0x81, steps: i8]` (-20..20). */
    fun encodeKnob(steps: Int): ByteArray =
        byteArrayOf(KeyPtt.KNOB_CODE.toByte(), steps.coerceIn(-KeyPtt.KNOB_MAX, KeyPtt.KNOB_MAX).toByte())

    /** Human-friendly Polish hints for Ferrite link status codes (avoid exposing raw codes alone). */
    fun humanizeStatus(status: Status?, context: String = ""): String {
        val base = when (status) {
            Status.OK -> "OK"
            Status.BAD_FRAME -> "Uszkodzona ramka danych — sprawdź zasięg BLE i spróbuj ponownie."
            Status.UNKNOWN_TYPE -> "Ta wersja firmware radia nie obsługuje tej komendy."
            Status.BAD_ARG -> "Nieprawidłowe parametry zapytania (BAD_ARG) — sprawdź format lub zakres."
            Status.REFUSED -> "Radio odrzuciło żądanie (np. blokada pasma, zły PIN lub tryb kablowy)."
            Status.NOT_AUTHORISED -> "Wymagana autoryzacja PIN (AUTH) na ekranie BLE."
            Status.PENDING -> "Radio czeka na potwierdzenie na własnym ekranie."
            Status.BUSY -> "Radio jest zajęte (zapis/menu/TX) — odczekaj chwilę."
            Status.NOT_FOUND -> "Nie znaleziono rekordu w pamięci radia."
            Status.INVALID -> "Wartość odrzucona przez walidator radia."
            Status.CANCELLED -> "Operacja anulowana przez użytkownika."
            null -> "Nieoczekiwana odpowiedź z radia."
        }
        return if (context.isNotBlank() && status != Status.OK) "$context: $base" else base
    }

    /** `TUNE` op=1 (channel): `[slot, 1, wireIdxLo, wireIdxHi]`. */
    fun encodeTuneChannel(slotIndex: Int, uiChannelIndex: Int): ByteArray {
        val w = (uiChannelIndex - 1).coerceIn(0, RadioWireCodec.MAX_CHANNELS - 1)
        return byteArrayOf(slotIndex.coerceIn(0, 2).toByte(), TuneOp.CHANNEL.toByte(), (w and 0xFF).toByte(), ((w ushr 8) and 0xFF).toByte())
    }

    /** `TUNE` op=2 (step): `[slot, 2, steps: i8]` (-100..100, non-zero). */
    fun encodeTuneStep(slotIndex: Int, steps: Int): ByteArray {
        val clamped = steps.coerceIn(-100, 100).let { if (it == 0) 1 else it }
        return byteArrayOf(slotIndex.coerceIn(0, 2).toByte(), TuneOp.STEP.toByte(), clamped.toByte())
    }

    /** `TUNE` op=5 (scan): `[slot, 5, 1=start / 0=stop]`. */
    fun encodeTuneScan(slotIndex: Int, enable: Boolean): ByteArray =
        byteArrayOf(slotIndex.coerceIn(0, 2).toByte(), TuneOp.SCAN.toByte(), if (enable) 1 else 0)

    /** `SLOT` switch active slot: `[slot, ACTIVE]`. */
    fun encodeSlotActive(slotIndex: Int): ByteArray =
        byteArrayOf(slotIndex.coerceIn(0, 2).toByte(), SlotMask.ACTIVE.toByte())

    /** `SLOT` frequency update (`VFO | FREQ = 0x21`): `[slot, 0x21, freq10 u32 LE]`. */
    fun encodeSlotFreq(slotIndex: Int, freqHz: Long): ByteArray {
        val f10 = (freqHz / 10L).coerceAtLeast(0L)
        return byteArrayOf(
            slotIndex.coerceIn(0, 2).toByte(),
            (SlotMask.VFO or SlotMask.FREQ).toByte(),
            (f10 and 0xFFL).toByte(),
            ((f10 ushr 8) and 0xFFL).toByte(),
            ((f10 ushr 16) and 0xFFL).toByte(),
            ((f10 ushr 24) and 0xFFL).toByte(),
        )
    }

    /** `SLOT` power update: `[slot, POWER, 0=LOW / 1=MID / 2=HIGH]`. */
    fun encodeSlotPower(slotIndex: Int, power: PowerLevel): ByteArray =
        byteArrayOf(slotIndex.coerceIn(0, 2).toByte(), SlotMask.POWER.toByte(), power.ordinal.coerceIn(0, 2).toByte())

    /** `SLOT` mode update: `[slot, MODE, wireId]`. */
    fun encodeSlotMode(slotIndex: Int, mode: Modulation): ByteArray =
        byteArrayOf(slotIndex.coerceIn(0, 2).toByte(), SlotMask.MODE.toByte(), mode.wireId.toByte())

    /** `KEY` remote PTT ON: `[0x80, 0x01, slot (0..2 or 0xFF active)]`. */
    fun encodePttOn(slotIndex: Int = KeyPtt.ACTIVE_SLOT): ByteArray =
        byteArrayOf(KeyPtt.PTT_CODE.toByte(), KeyPtt.ON.toByte(), slotIndex.toByte())

    /** `KEY` remote PTT keepalive: `[0x80, 0x02]`. */
    fun encodePttAlive(): ByteArray =
        byteArrayOf(KeyPtt.PTT_CODE.toByte(), KeyPtt.ALIVE.toByte())

    /** `KEY` remote PTT OFF (always safe / OK): `[0x80, 0x00]`. */
    fun encodePttOff(): ByteArray =
        byteArrayOf(KeyPtt.PTT_CODE.toByte(), KeyPtt.OFF.toByte())

    private fun readU16Le(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun readI16Le(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) or (b[off + 1].toInt() shl 8)).toShort().toInt()

    private fun readU32Le(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFFL) or
            ((b[off + 1].toLong() and 0xFFL) shl 8) or
            ((b[off + 2].toLong() and 0xFFL) shl 16) or
            ((b[off + 3].toLong() and 0xFFL) shl 24)

    private fun readI32Le(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun writeI32Le(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v ushr 8) and 0xFF).toByte()
        b[off + 2] = ((v ushr 16) and 0xFF).toByte()
        b[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }
}

class RadioControlClient(
    private val session: FerriteSession,
    private val timeoutMs: Long = 2_500,
) {
    suspend fun readState(): RadioStateSnapshot {
        val resp = session.request(Link.Msg.STATE, ByteArray(0), timeoutMs, idempotent = true)
        return when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> RadioControlCodec.decodeState(resp.rest)
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            else -> throw FerriteException(st, "STATE zwróciło $st")
        }
    }

    suspend fun readInfo(): RadioInfo {
        val resp = session.request(Link.Msg.INFO, ByteArray(0), timeoutMs, idempotent = true)
        return when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> RadioControlCodec.decodeInfo(resp.rest)
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            else -> throw FerriteException(st, "INFO zwróciło $st")
        }
    }

    suspend fun readClock(): RadioClockInfo {
        val resp = session.request(Link.Msg.CLOCK, ByteArray(0), timeoutMs, idempotent = true)
        return when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> RadioControlCodec.decodeClock(resp.rest)
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            else -> throw FerriteException(st, "CLOCK zwróciło $st")
        }
    }

    suspend fun syncClockUtc(utcSeconds: Long = System.currentTimeMillis() / 1000L): RadioClockInfo {
        val resp = session.request(Link.Msg.CLOCK, RadioControlCodec.encodeClockSet(utcSeconds), timeoutMs, idempotent = false)
        return when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> RadioControlCodec.decodeClock(resp.rest)
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            else -> throw FerriteException(st, "CLOCK(set) zwróciło $st")
        }
    }

    suspend fun tuneChannel(slotIndex: Int, uiChannelIndex: Int) {
        val resp = session.request(Link.Msg.TUNE, RadioControlCodec.encodeTuneChannel(slotIndex, uiChannelIndex), timeoutMs, idempotent = false)
        when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> Unit
            Status.INVALID -> throw FerriteException(st, resp.rest.decodeToString().ifBlank { "TUNE INVALID" })
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            else -> throw FerriteException(st, "TUNE zwróciło $st")
        }
    }

    suspend fun stepSlot(slotIndex: Int, steps: Int) {
        val resp = session.request(Link.Msg.TUNE, RadioControlCodec.encodeTuneStep(slotIndex, steps), timeoutMs, idempotent = false)
        when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> Unit
            Status.INVALID -> throw FerriteException(st, resp.rest.decodeToString().ifBlank { "TUNE STEP INVALID" })
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            else -> throw FerriteException(st, "TUNE STEP zwróciło $st")
        }
    }

    suspend fun setScan(slotIndex: Int, enable: Boolean) {
        val resp = session.request(Link.Msg.TUNE, RadioControlCodec.encodeTuneScan(slotIndex, enable), timeoutMs, idempotent = false)
        when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> Unit
            Status.INVALID -> throw FerriteException(st, resp.rest.decodeToString().ifBlank { "TUNE SCAN INVALID" })
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            else -> throw FerriteException(st, "TUNE SCAN zwróciło $st")
        }
    }

    suspend fun setSlotActive(slotIndex: Int) {
        sendSlotCommand(RadioControlCodec.encodeSlotActive(slotIndex), "SLOT(ACTIVE)")
    }

    suspend fun setSlotFreq(slotIndex: Int, freqHz: Long) {
        sendSlotCommand(RadioControlCodec.encodeSlotFreq(slotIndex, freqHz), "SLOT(FREQ)")
    }

    suspend fun setSlotPower(slotIndex: Int, power: PowerLevel) {
        sendSlotCommand(RadioControlCodec.encodeSlotPower(slotIndex, power), "SLOT(POWER)")
    }

    suspend fun setSlotMode(slotIndex: Int, mode: Modulation) {
        sendSlotCommand(RadioControlCodec.encodeSlotMode(slotIndex, mode), "SLOT(MODE)")
    }

    suspend fun pttOn(slotIndex: Int = RadioControlCodec.KeyPtt.ACTIVE_SLOT) {
        val resp = session.request(Link.Msg.KEY, RadioControlCodec.encodePttOn(slotIndex), timeoutMs, idempotent = false)
        when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> Unit
            Status.INVALID -> throw FerriteException(st, resp.rest.decodeToString().ifBlank { "PTT odmówione przez radio" })
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            else -> throw FerriteException(st, "PTT ON zwróciło $st")
        }
    }

    suspend fun pttAlive() {
        val resp = session.request(Link.Msg.KEY, RadioControlCodec.encodePttAlive(), timeoutMs, idempotent = false)
        when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> Unit
            Status.INVALID -> throw FerriteException(st, resp.rest.decodeToString().ifBlank { "PTT keepalive zakończony" })
            else -> throw FerriteException(st, "PTT ALIVE zwróciło $st")
        }
    }

    suspend fun pttOff() {
        session.request(Link.Msg.KEY, RadioControlCodec.encodePttOff(), timeoutMs, idempotent = false)
    }

    suspend fun pressKey(key: RadioControlCodec.RadioKey, action: RadioControlCodec.KeyAction = RadioControlCodec.KeyAction.SHORT) {
        val resp = session.request(Link.Msg.KEY, RadioControlCodec.encodeKey(key, action), timeoutMs, idempotent = false)
        when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> Unit
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            else -> throw FerriteException(st, RadioControlCodec.humanizeStatus(st, key.label))
        }
    }

    suspend fun turnKnob(steps: Int) {
        val resp = session.request(Link.Msg.KEY, RadioControlCodec.encodeKnob(steps), timeoutMs, idempotent = false)
        when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> Unit
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            else -> throw FerriteException(st, RadioControlCodec.humanizeStatus(st, "Pokrętło"))
        }
    }

    suspend fun setSlotQuiet(slotIndex: Int, mode: Int) {
        // mode: 0 = on, 1 = muted, 2 = off (TUNE QUIET=6)
        val clamped = mode.coerceIn(0, 2)
        val payload = byteArrayOf(slotIndex.coerceIn(0, 2).toByte(), RadioControlCodec.TuneOp.QUIET.toByte(), clamped.toByte())
        val resp = session.request(Link.Msg.TUNE, payload, timeoutMs, idempotent = false)
        when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> Unit
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            else -> throw FerriteException(st, RadioControlCodec.humanizeStatus(st, "Wyciszenie slotu"))
        }
    }

    private suspend fun sendSlotCommand(payload: ByteArray, label: String) {
        val resp = session.request(Link.Msg.SLOT, payload, timeoutMs, idempotent = false)
        when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> Unit
            Status.INVALID -> throw FerriteException(st, resp.rest.decodeToString().ifBlank { RadioControlCodec.humanizeStatus(st, label) })
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            else -> throw FerriteException(st, RadioControlCodec.humanizeStatus(st, label))
        }
    }
}
