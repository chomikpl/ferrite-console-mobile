package com.rt950pro.repo

import com.rt950pro.protocol.Link
import java.io.ByteArrayOutputStream

/**
 * Exact Ferrite Link Protocol v1 binary wire codec mirrored 1:1 from:
 * - `ferrite-main/crates/ferrite-core/src/link.rs`
 * - `ferrite-main/crates/ferrite-app/src/link.rs`
 * - `ferrite-main/crates/ferrite-app/src/persist.rs`
 *
 * Key wire facts confirmed on RT-950 Pro hardware (probe: USED len=240, READ_MANY5 len=47):
 * - `USED` (0x15): req `[what, first: u16 LE]` -> answer (after status) `[total: u16 LE, first: u16 LE, bitmap...]`
 * - `READ_MANY` (0x17): req **5 bytes** `[what, first: u16 LE, count: u16 LE]` ->
 *   answer (after status) `[nextIndex: u16 LE, (index: u16 LE, len: u8, record[len])...]`
 * - `WRITE_MANY` (0x18): req `[what, (index: u16 LE, len: u8, record[len])...]` (NO count byte!) ->
 *   answer (after status) `[appliedCount: u8]`
 * - `BEGIN` (0x13): req **2 bytes** `[totalRecords: u16 LE]`
 * - `END` (0x14): req empty `[]`
 * - `CHANNEL` wire record: **41 bytes** (`channel_save`), `num` 0..3999 (UI 1..4000), `zone` 0..511 or `0xFFFF`, `rx`/`offset` in 10 Hz units!
 * - `ZONE` wire record: **26 bytes** (`zone_save`), `id` 0..511 (UI 1..512).
 */
object RadioWireCodec {
    const val CHANNEL_WIRE_LEN = 41
    const val ZONE_WIRE_LEN = 26
    const val NO_ZONE: Int = 0xFFFF
    const val MAX_CHANNELS: Int = 4000
    const val MAX_ZONES: Int = 512

    private const val NAME_WIRE_LEN = 16
    private const val DCS_FLAG = 1 shl 15
    private const val DCS_INV = 1 shl 14
    private const val FLAG_SKIP = 1
    private const val FLAG_PRIORITY = 0x80

    data class UsedPage(
        val totalIndexes: Int,
        val firstIndex: Int,
        val presentIndices: List<Int>,
        val nextIndex: Int,
    )

    data class ReadManyPage(
        val nextIndex: Int,
        val entries: List<Pair<Int, ByteArray>>,
    )

    data class WriteBatch(
        val payload: ByteArray,
        /** 0-based wire indices packed into this batch in wire order. */
        val wireIndices: List<Int>,
    )

    fun encodeBegin(totalRecords: Int): ByteArray {
        val n = totalRecords.coerceIn(0, 0xFFFF)
        return byteArrayOf(
            (n and 0xFF).toByte(),
            ((n ushr 8) and 0xFF).toByte(),
        )
    }

    fun encodeEnd(): ByteArray = ByteArray(0)

    fun encodeDelete(what: Int, wireIndex: Int): ByteArray = byteArrayOf(
        what.toByte(),
        (wireIndex and 0xFF).toByte(),
        ((wireIndex ushr 8) and 0xFF).toByte(),
    )

    fun encodeUsed(what: Int, firstIndex: Int = 0): ByteArray = byteArrayOf(
        what.toByte(),
        (firstIndex and 0xFF).toByte(),
        ((firstIndex ushr 8) and 0xFF).toByte(),
    )

    /** Decodes `USED` answer (after status byte): `[total: u16 LE, first: u16 LE, bitmap...]`. */
    fun decodeUsed(rest: ByteArray): UsedPage {
        require(rest.size >= 4) { "USED response too short: ${rest.size}" }
        val total = readU16Le(rest, 0)
        val first = readU16Le(rest, 2)
        val bitBytes = rest.size - 4
        val mapped = minOf(maxOf(total - first, 0), bitBytes * 8)
        val present = ArrayList<Int>()
        for (k in 0 until mapped) {
            val b = rest[4 + (k / 8)].toInt() and 0xFF
            if ((b and (1 shl (k % 8))) != 0) {
                present.add(first + k)
            }
        }
        val next = first + maxOf(mapped, 1)
        return UsedPage(
            totalIndexes = total,
            firstIndex = first,
            presentIndices = present,
            nextIndex = next,
        )
    }

    /** Encodes 5-byte `READ_MANY` request: `<BHH` `[what, first: u16 LE, count: u16 LE]`. */
    fun encodeReadMany(what: Int, firstIndex: Int, count: Int): ByteArray {
        val c = count.coerceIn(1, 0xFFFF)
        return byteArrayOf(
            what.toByte(),
            (firstIndex and 0xFF).toByte(),
            ((firstIndex ushr 8) and 0xFF).toByte(),
            (c and 0xFF).toByte(),
            ((c ushr 8) and 0xFF).toByte(),
        )
    }

    /**
     * Decodes `READ_MANY` answer payload (after status byte):
     * `[nextIndex: u16 LE, (index: u16 LE, len: u8, record[len])...]`.
     */
    fun decodeReadMany(rest: ByteArray): ReadManyPage {
        require(rest.size >= 2) { "READ_MANY response too short: ${rest.size}" }
        val nextIndex = readU16Le(rest, 0)
        var pos = 2
        val entries = mutableListOf<Pair<Int, ByteArray>>()
        while (pos < rest.size) {
            if (pos + 3 > rest.size) {
                throw IllegalArgumentException("READ_MANY truncated entry header at $pos/${rest.size}")
            }
            val index = readU16Le(rest, pos)
            val len = rest[pos + 2].toInt() and 0xFF
            pos += 3
            if (pos + len > rest.size) {
                throw IllegalArgumentException("READ_MANY truncated entry body at $pos len=$len total=${rest.size}")
            }
            entries.add(index to rest.copyOfRange(pos, pos + len))
            pos += len
        }
        return ReadManyPage(nextIndex = nextIndex, entries = entries)
    }

    /**
     * Packs `(wireIndex, recordBytes)` entries into Ferrite `WRITE_MANY` payloads (NO count byte!):
     * `[what, (index: u16 LE, len: u8, record[len])...]`, each strictly `<= Link.MAX_PAYLOAD` (240 B).
     */
    fun packWriteMany(
        what: Int,
        entries: List<Pair<Int, ByteArray>>,
        maxPayload: Int = Link.MAX_PAYLOAD,
    ): List<ByteArray> = packWriteManyWithMeta(what, entries, maxPayload).map { it.payload }

    /**
     * Same as [packWriteMany] but also preserves the exact wire indices packed into each batch
     * so error reporting can pinpoint which records failed on rejection or partial apply.
     */
    fun packWriteManyWithMeta(
        what: Int,
        entries: List<Pair<Int, ByteArray>>,
        maxPayload: Int = Link.MAX_PAYLOAD,
    ): List<WriteBatch> {
        if (entries.isEmpty()) return emptyList()
        val limit = minOf(maxPayload, Link.MAX_PAYLOAD)
        val batches = mutableListOf<WriteBatch>()
        var current = ByteArrayOutputStream(limit)
        var currentIndices = mutableListOf<Int>()
        current.write(what and 0xFF)

        for ((wireIdx, data) in entries) {
            require(data.size in 0..0xFF) { "entry length out of range: ${data.size}" }
            val entrySize = 3 + data.size
            require(1 + entrySize <= limit) { "single entry ($entrySize B) exceeds max payload ($limit B)" }
            if (current.size() > 1 && current.size() + entrySize > limit) {
                batches.add(WriteBatch(current.toByteArray(), currentIndices))
                current = ByteArrayOutputStream(limit)
                currentIndices = mutableListOf()
                current.write(what and 0xFF)
            }
            current.write(wireIdx and 0xFF)
            current.write((wireIdx ushr 8) and 0xFF)
            current.write(data.size and 0xFF)
            current.write(data)
            currentIndices.add(wireIdx)
        }
        if (current.size() > 1) {
            batches.add(WriteBatch(current.toByteArray(), currentIndices))
        }
        return batches
    }

    /**
     * Encodes a Ferrite v1 `CHANNEL` wire record (41 bytes, `channel_save`).
     * Converts UI 1-based `index` (`1..4000`) -> wire 0-based `num` (`0..3999`),
     * UI 1-based `zoneId` (`1..512`) -> wire 0-based `zone` (`0..511`, or `0xFFFF` for none),
     * and Hz -> 10 Hz (`Freq10`) units.
     */
    fun encodeChannel(record: ChannelRecord): ByteArray {
        val ch = record.normalized()
        val out = ByteArray(CHANNEL_WIRE_LEN)
        val wireNum = (ch.index - 1).coerceIn(0, MAX_CHANNELS - 1)
        val wireZone = ch.zoneIds.minOrNull()?.let { (it - 1).coerceIn(0, MAX_ZONES - 1) } ?: NO_ZONE
        val rx10 = (ch.rxHz / 10L).coerceAtLeast(0L)

        writeU16Le(out, 0, wireNum)
        writeU16Le(out, 2, wireZone)
        writeU32Le(out, 4, rx10)

        // Ferrite requires printable ASCII without trailing space in name[16], zero-padded
        val nameAscii = ch.name.trimEnd(' ').map { c ->
            if (c.code in 0x20..0x7E) c.code.toByte() else '-'.code.toByte()
        }.take(NAME_WIRE_LEN).toByteArray()
        nameAscii.copyInto(out, destinationOffset = 8)

        val modeId = when (ch.modulation) {
            Modulation.FM -> 0
            Modulation.NFM -> 1
            Modulation.AM -> 2
        }
        val narrow = if (ch.modulation == Modulation.NFM) 1 else 0
        val rxToneWord = encodeToneWord(ch.rxTone)
        val txToneWord = encodeToneWord(ch.txTone)
        val isSplit = ch.duplex == Duplex.SPLIT
        val offset10: Long = when (ch.duplex) {
            Duplex.NONE -> 0L
            Duplex.PLUS -> ch.offsetHz / 10L
            Duplex.MINUS -> -(ch.offsetHz / 10L)
            Duplex.SPLIT -> ch.txHz / 10L
        }

        out[24] = modeId.toByte()
        out[25] = narrow.toByte()
        writeU16Le(out, 26, rxToneWord)
        writeU16Le(out, 28, txToneWord)
        writeI32Le(out, 30, offset10.toInt())
        out[34] = ch.power.ordinal.coerceIn(0, 2).toByte()
        out[35] = ch.step.coerceIn(0, 13).toByte()
        out[36] = ch.squelch.coerceIn(0, ChannelRecord.SQ_GLOBAL).toByte()
        out[37] = if (ch.busyLockout) 1 else 0
        out[38] = ((if (ch.reverse) 1 else 0) or (if (isSplit) 2 else 0)).toByte()

        val flags = (ch.rawFlags and FLAG_SKIP.inv()) or (if (ch.scanSkip) FLAG_SKIP else 0)
        out[39] = (flags and 0xFF).toByte()
        out[40] = (ch.tonesByte and 0x1F).toByte()
        return out
    }

    /**
     * Decodes a Ferrite v1 `CHANNEL` wire record (40 or 41 bytes; older writers omitted `tones` byte 40).
     */
    fun decodeChannel(wireIndex: Int, data: ByteArray): ChannelRecord {
        require(data.size >= 40) { "channel wire length too short: ${data.size} (expected 40–41)" }
        val wireZone = readU16Le(data, 2)
        val rx10 = readU32Le(data, 4)
        val rxHz = rx10 * 10L

        var nameEnd = 8
        while (nameEnd < 24 && data[nameEnd].toInt() != 0) nameEnd++
        val name = data.copyOfRange(8, nameEnd).decodeToString().trimEnd(' ')

        val modeId = data[24].toInt() and 0xFF
        val narrow = data[25].toInt() != 0
        val modulation = when {
            modeId == 2 || modeId == 7 -> Modulation.AM
            modeId == 1 || (modeId == 0 && narrow) -> Modulation.NFM
            else -> Modulation.FM
        }
        val rxTone = decodeToneWord(readU16Le(data, 26))
        val txTone = decodeToneWord(readU16Le(data, 28))
        val offset10 = readI32Le(data, 30).toLong()
        val powerRaw = data[34].toInt() and 0xFF
        val power = PowerLevel.entries.getOrElse(powerRaw.coerceIn(0, 2)) { PowerLevel.HIGH }
        val step = data[35].toInt() and 0xFF
        val squelch = data[36].toInt() and 0xFF
        val busyLockout = data[37].toInt() != 0
        val revSplit = data[38].toInt() and 0xFF
        val reverse = (revSplit and 1) != 0
        val split = (revSplit and 2) != 0

        val flags = data[39].toInt() and 0xFF
        val scanSkip = (flags and FLAG_SKIP) != 0
        val tonesByte = if (data.size >= 41) data[40].toInt() and 0x1F else 0

        val (duplex, txHz, offsetHz) = when {
            split && offset10 > 0L -> Triple(Duplex.SPLIT, offset10 * 10L, kotlin.math.abs(offset10 * 10L - rxHz))
            offset10 > 0L -> Triple(Duplex.PLUS, rxHz + offset10 * 10L, offset10 * 10L)
            offset10 < 0L -> Triple(Duplex.MINUS, (rxHz + offset10 * 10L).coerceAtLeast(0L), -offset10 * 10L)
            else -> Triple(Duplex.NONE, rxHz, 0L)
        }

        val zoneIds = if (wireZone != NO_ZONE && wireZone < MAX_ZONES) setOf(wireZone + 1) else emptySet()
        return ChannelRecord(
            index = wireIndex + 1,
            name = name,
            rxHz = rxHz,
            txHz = txHz,
            duplex = duplex,
            offsetHz = offsetHz,
            power = power,
            modulation = modulation,
            rxTone = rxTone,
            txTone = txTone,
            zoneIds = zoneIds,
            scanSkip = scanSkip,
            step = step,
            squelch = squelch,
            busyLockout = busyLockout,
            reverse = reverse,
            rawFlags = flags,
            tonesByte = tonesByte,
        )
    }

    /** Encodes a Ferrite v1 `ZONE` wire record (26 bytes, `zone_save`). */
    fun encodeZone(record: ZoneRecord): ByteArray {
        val z = record.normalized()
        val out = ByteArray(ZONE_WIRE_LEN)
        val nameAscii = z.name.map { c ->
            if (c.code in 0x20..0x7E) c.code.toByte() else '-'.code.toByte()
        }.take(NAME_WIRE_LEN).toByteArray()
        nameAscii.copyInto(out, destinationOffset = 0)
        out[16] = if (z.scanAll) 1 else 0
        out[17] = if (z.shown) 1 else 0
        out[18] = if (z.byDistance) 1 else 0
        out[19] = z.resume.coerceIn(0, 12).toByte()
        out[20] = z.dwell.coerceIn(0, 255).toByte()
        out[21] = 0 // reserved
        val p0 = z.priorityChannels.getOrNull(0)?.let { (it - 1).coerceIn(0, MAX_CHANNELS - 1) } ?: 0xFFFF
        val p1 = z.priorityChannels.getOrNull(1)?.let { (it - 1).coerceIn(0, MAX_CHANNELS - 1) } ?: 0xFFFF
        writeU16Le(out, 22, p0)
        writeU16Le(out, 24, p1)
        return out
    }

    /** Decodes a Ferrite v1 `ZONE` wire record (26 bytes, `zone_save`). */
    fun decodeZone(wireIndex: Int, data: ByteArray): ZoneRecord {
        require(data.size >= ZONE_WIRE_LEN) { "zone wire length too short: ${data.size} (expected $ZONE_WIRE_LEN)" }
        var nameEnd = 0
        while (nameEnd < 16 && data[nameEnd].toInt() != 0) nameEnd++
        val name = data.copyOfRange(0, nameEnd).decodeToString()
        val scanAll = data[16].toInt() != 0
        val shown = data[17].toInt() != 0
        val byDistance = data[18].toInt() != 0
        val resume = data[19].toInt() and 0xFF
        val dwell = data[20].toInt() and 0xFF
        val p0Raw = readU16Le(data, 22)
        val p1Raw = readU16Le(data, 24)
        val p0 = if (p0Raw != 0xFFFF) p0Raw + 1 else null
        val p1 = if (p1Raw != 0xFFFF) p1Raw + 1 else null
        return ZoneRecord(
            id = wireIndex + 1,
            name = name,
            scanAll = scanAll,
            shown = shown,
            byDistance = byDistance,
            resume = resume,
            dwell = dwell,
            priorityChannels = listOf(p0, p1),
        )
    }

    private fun encodeToneWord(tone: SquelchTone): Int = when (tone) {
        SquelchTone.None -> 0
        is SquelchTone.Ctcss -> tone.tenthsHz and 0x3FFF
        is SquelchTone.Dcs -> {
            val oct = dcsDigitsToOctal(tone.code)
            DCS_FLAG or (if (tone.inverted) DCS_INV else 0) or (oct and 0x1FF)
        }
    }

    private fun decodeToneWord(word: Int): SquelchTone = when {
        word == 0 -> SquelchTone.None
        (word and DCS_FLAG) != 0 -> {
            val oct = word and 0x1FF
            val decDigits = octalToDcsDigits(oct).coerceIn(1, 777)
            SquelchTone.Dcs(decDigits, inverted = (word and DCS_INV) != 0)
        }
        word in 600..2600 -> SquelchTone.Ctcss(word)
        else -> SquelchTone.None
    }

    /** Converts decimal-typed DCS code digits (e.g. `23` for `D023N`) to Ferrite octal value (`0o023` = 19). */
    private fun dcsDigitsToOctal(digits: Int): Int {
        val h = (digits / 100) % 10
        val t = (digits / 10) % 10
        val o = digits % 10
        return (h.coerceIn(0, 7) shl 6) or (t.coerceIn(0, 7) shl 3) or o.coerceIn(0, 7)
    }

    /** Converts Ferrite octal DCS value (`0o023` = 19) to decimal display digits (`23` for `D023N`). */
    private fun octalToDcsDigits(oct: Int): Int {
        val h = (oct ushr 6) and 7
        val t = (oct ushr 3) and 7
        val o = oct and 7
        return h * 100 + t * 10 + o
    }

    private fun writeU16Le(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun readU16Le(src: ByteArray, offset: Int): Int =
        (src[offset].toInt() and 0xFF) or ((src[offset + 1].toInt() and 0xFF) shl 8)

    private fun writeU32Le(out: ByteArray, offset: Int, value: Long) {
        out[offset] = (value and 0xFFL).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFFL).toByte()
        out[offset + 2] = ((value ushr 16) and 0xFFL).toByte()
        out[offset + 3] = ((value ushr 24) and 0xFFL).toByte()
    }

    private fun readU32Le(src: ByteArray, offset: Int): Long =
        (src[offset].toLong() and 0xFFL) or
            ((src[offset + 1].toLong() and 0xFFL) shl 8) or
            ((src[offset + 2].toLong() and 0xFFL) shl 16) or
            ((src[offset + 3].toLong() and 0xFFL) shl 24)

    private fun writeI32Le(out: ByteArray, offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        out[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        out[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun readI32Le(src: ByteArray, offset: Int): Int =
        (src[offset].toInt() and 0xFF) or
            ((src[offset + 1].toInt() and 0xFF) shl 8) or
            ((src[offset + 2].toInt() and 0xFF) shl 16) or
            ((src[offset + 3].toInt() and 0xFF) shl 24)
}
