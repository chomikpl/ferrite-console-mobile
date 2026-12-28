package com.rt950pro.repo.ultimate

import java.io.ByteArrayOutputStream
import java.util.Locale

enum class EventLogSource(val code: Int) {
    APRS(0), PAGER(1), SAME(2), DSC(3), AIS(4), DTMF(5), SELCALL(6), GPS(7), UNKNOWN(-1);

    companion object {
        fun fromCode(code: Int): EventLogSource = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

/** Real Ferrite event-log record (LOG_READ 0x40 / EVENT kind 5). No fabricated data. */
data class EventLogEntry(
    val seq: Long,
    val ageSec: Long,
    val sourceCode: Int,
    val slot: Int,
    val flags: Int,
    val freq10: Long,
    val id: Long,
    val x: Int,
    val y: Int,
    val lat: Double? = null,
    val lon: Double? = null,
    val name: String = "",
    val text: String = "",
    /** Absolute epoch ms estimated from ageSec when decoded, if provided. */
    val estimatedTimeMs: Long? = null,
) {
    val source: EventLogSource get() = EventLogSource.fromCode(sourceCode)
    val unread: Boolean get() = flags and 1 != 0
    val hasPosition: Boolean get() = flags and 2 != 0
    val freqHz: Long? get() = if (freq10 > 0L) freq10 * 10L else null

    fun sourceLabel(langCode: String = "en"): String {
        val labelsEn = mapOf(
            EventLogSource.APRS to "APRS", EventLogSource.PAGER to "Pager",
            EventLogSource.SAME to "SAME (Weather Alert)", EventLogSource.DSC to "DSC",
            EventLogSource.AIS to "AIS", EventLogSource.DTMF to "DTMF",
            EventLogSource.SELCALL to "Selcall", EventLogSource.GPS to "GPS",
        )
        if (langCode == "en") return labelsEn[source] ?: "Unknown ($sourceCode)"
        val labelsPl = mapOf(
            EventLogSource.APRS to "APRS", EventLogSource.PAGER to "Pager",
            EventLogSource.SAME to "SAME (Alert)", EventLogSource.DSC to "DSC",
            EventLogSource.AIS to "AIS", EventLogSource.DTMF to "DTMF",
            EventLogSource.SELCALL to "Selcall", EventLogSource.GPS to "GPS",
        )
        val labelsRu = mapOf(
            EventLogSource.APRS to "APRS", EventLogSource.PAGER to "Пейджер",
            EventLogSource.SAME to "SAME (Оповещение)", EventLogSource.DSC to "ЦВК (DSC)",
            EventLogSource.AIS to "АИС (AIS)", EventLogSource.DTMF to "DTMF",
            EventLogSource.SELCALL to "Селективный вызов", EventLogSource.GPS to "GPS",
        )
        return (when (langCode) { "pl" -> labelsPl[source]; "ru" -> labelsRu[source]; else -> null }) ?: labelsEn[source] ?: "Unknown ($sourceCode)"
    }

    fun categoryLabel(): String? = when (source) {
        EventLogSource.DSC -> when (x) {
            0 -> "Routine"
            1 -> "Safety"
            2 -> "Urgency"
            3 -> "Distress"
            else -> "Category $x"
        }
        else -> null
    }

    /** Decoded structured fields for the inspector view. */
    fun decodedFields(): List<Pair<String, String>> = buildList {
        add("seq" to seq.toString())
        add("age" to "${ageSec}s")
        add("source" to "${sourceLabel()} ($sourceCode)")
        add("slot" to slot.toString())
        add("flags" to "0x%02X (unread=$unread, pos=$hasPosition)".format(Locale.US, flags))
        freqHz?.let { add("frequency" to formatMhz5(it)) }
        when (source) {
            EventLogSource.APRS -> {
                add("from" to name)
                add("message" to text)
            }
            EventLogSource.PAGER -> {
                add("capcode" to id.toString())
                add("baud" to x.toString())
                add("function" to y.toString())
                add("message" to text)
            }
            EventLogSource.SAME -> add("header" to text)
            EventLogSource.DSC -> {
                add("mmsi" to id.toString())
                add("category" to "${categoryLabel()} ($x)")
                add("nature/call" to text)
            }
            EventLogSource.AIS -> {
                add("mmsi" to id.toString())
                add("course" to "${x}°")
                add("speed" to String.format(Locale.US, "%.1f kn", y / 10.0))
                add("vessel" to name)
            }
            EventLogSource.DTMF -> add("sequence" to text)
            EventLogSource.SELCALL -> {
                add("unitId" to id.toString())
                add("format" to name)
                add("sent" to text)
            }
            EventLogSource.GPS -> {
                if (text.isNotEmpty()) add("info" to text)
            }
            EventLogSource.UNKNOWN -> {
                add("id" to id.toString())
                add("x" to x.toString())
                add("y" to y.toString())
                if (name.isNotEmpty()) add("name" to name)
                if (text.isNotEmpty()) add("text" to text)
            }
        }
        if (lat != null && lon != null) add("position" to String.format(Locale.US, "%.7f, %.7f", lat, lon))
    }

    fun summaryLine(): String = buildString {
        append("[${sourceLabel()}] ")
        when (source) {
            EventLogSource.APRS -> append("$name: $text")
            EventLogSource.PAGER -> append("cap=$id ($x baud) $text")
            EventLogSource.SAME -> append(text)
            EventLogSource.DSC -> append("MMSI $id ${categoryLabel()}: $text")
            EventLogSource.AIS -> append("$name (MMSI $id) ${x}° ${y / 10.0}kn")
            EventLogSource.DTMF -> append(text)
            EventLogSource.SELCALL -> append("$name #$id: $text")
            else -> append(if (text.isNotEmpty()) text else if (name.isNotEmpty()) name else "id=$id")
        }
        freqHz?.let { append(" @ ${formatMhz5(it)} MHz") }
    }

    fun toMap(): Map<String, Any?> = linkedMapOf(
        "seq" to seq, "ageSec" to ageSec, "source" to sourceCode, "slot" to slot, "flags" to flags,
        "freq10" to freq10, "id" to id, "x" to x, "y" to y,
        "lat" to lat, "lon" to lon, "name" to name, "text" to text, "estimatedTimeMs" to estimatedTimeMs,
    )

    companion object {
        fun fromMap(m: Map<String, Any?>): EventLogEntry = EventLogEntry(
            seq = m.long("seq"), ageSec = m.long("ageSec"), sourceCode = m.int("source"),
            slot = m.int("slot"), flags = m.int("flags"), freq10 = m.long("freq10"),
            id = m.long("id"), x = m.int("x"), y = m.int("y"),
            lat = (m["lat"] as? Number)?.toDouble(), lon = (m["lon"] as? Number)?.toDouble(),
            name = m.str("name"), text = m.str("text"),
            estimatedTimeMs = (m["estimatedTimeMs"] as? Number)?.toLong(),
        )
    }
}

data class EventLogPage(
    val nextSeq: Long,
    val held: Int,
    val records: List<EventLogEntry>,
    val parseWarning: String? = null,
) {
    val oldestSeq: Long? get() = records.minOfOrNull { it.seq }
}

object EventLogCodec {
    const val FIXED_LEN: Int = 23
    const val MAX_RECORD_LEN: Int = 117

    fun encodeRecord(e: EventLogEntry): ByteArray {
        val nameBytes = e.name.encodeToByteArray().take(20).toByteArray()
        val textBytes = e.text.encodeToByteArray().take(64).toByteArray()
        require(nameBytes.size <= 255 && textBytes.size <= 255)
        val out = ByteArrayOutputStream(MAX_RECORD_LEN)
        writeU32Le(out, e.seq)
        writeU32Le(out, e.ageSec)
        out.write(e.sourceCode and 0xFF)
        out.write(e.slot and 0xFF)
        out.write(e.flags and 0xFF)
        writeU32Le(out, e.freq10)
        writeU32Le(out, e.id)
        writeU16Le(out, e.x)
        writeU16Le(out, e.y)
        if (e.flags and 2 != 0) {
            writeI32Le(out, Math.round((e.lat ?: 0.0) * 1e7).toInt())
            writeI32Le(out, Math.round((e.lon ?: 0.0) * 1e7).toInt())
        }
        out.write(nameBytes.size)
        out.write(nameBytes, 0, nameBytes.size)
        out.write(textBytes.size)
        out.write(textBytes, 0, textBytes.size)
        return out.toByteArray()
    }

    fun decodeOne(buf: ByteArray, offset: Int, nowMs: Long = System.currentTimeMillis()): Pair<EventLogEntry, Int>? {
        if (offset < 0 || offset + FIXED_LEN > buf.size) return null
        val flags = buf[offset + 10].toInt() and 0xFF
        var pos = offset + FIXED_LEN
        var lat: Double? = null
        var lon: Double? = null
        if (flags and 2 != 0) {
            if (pos + 8 > buf.size) return null
            lat = readI32Le(buf, pos) / 1e7
            lon = readI32Le(buf, pos + 4) / 1e7
            pos += 8
        }
        if (pos >= buf.size) return null
        val nameLen = buf[pos].toInt() and 0xFF
        pos++
        if (pos + nameLen > buf.size) return null
        val name = buf.copyOfRange(pos, pos + nameLen).decodeToString()
        pos += nameLen
        if (pos >= buf.size) return null
        val textLen = buf[pos].toInt() and 0xFF
        pos++
        if (pos + textLen > buf.size) return null
        val text = buf.copyOfRange(pos, pos + textLen).decodeToString()
        pos += textLen
        val age = readU32Le(buf, offset + 4)
        val entry = EventLogEntry(
            seq = readU32Le(buf, offset),
            ageSec = age,
            sourceCode = buf[offset + 8].toInt() and 0xFF,
            slot = buf[offset + 9].toInt() and 0xFF,
            flags = flags,
            freq10 = readU32Le(buf, offset + 11),
            id = readU32Le(buf, offset + 15),
            x = readU16Le(buf, offset + 19),
            y = readU16Le(buf, offset + 21),
            lat = lat, lon = lon, name = name, text = text,
            estimatedTimeMs = nowMs - age * 1000L,
        )
        return entry to pos
    }

    /** Decodes `LOG_READ` answer `rest` (bytes AFTER status): nextSeq u32, held u16, howMany u8, records... */
    fun decodePage(rest: ByteArray, nowMs: Long = System.currentTimeMillis()): EventLogPage {
        require(rest.size >= 7) { "LOG_READ answer too short: ${rest.size} (expected >= 7)" }
        val nextSeq = readU32Le(rest, 0)
        val held = readU16Le(rest, 4)
        val howMany = rest[6].toInt() and 0xFF
        var pos = 7
        val out = ArrayList<EventLogEntry>(howMany)
        var warning: String? = null
        repeat(howMany) {
            val decoded = decodeOne(rest, pos, nowMs)
            if (decoded == null) {
                if (warning == null) warning = "Stopped at record ${out.size + 1}/$howMany: truncated bytes at offset $pos/${rest.size}"
            } else {
                out.add(decoded.first)
                pos = decoded.second
            }
        }
        return EventLogPage(nextSeq = nextSeq, held = held, records = out, parseWarning = warning)
    }

    private fun readU16Le(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
    private fun readU32Le(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFFL) or ((b[o + 1].toLong() and 0xFFL) shl 8) or
            ((b[o + 2].toLong() and 0xFFL) shl 16) or ((b[o + 3].toLong() and 0xFFL) shl 24)
    private fun readI32Le(b: ByteArray, o: Int): Int = readU32Le(b, o).toInt()

    private fun writeU16Le(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF); out.write((v ushr 8) and 0xFF)
    }
    private fun writeU32Le(out: ByteArrayOutputStream, v: Long) {
        out.write((v and 0xFFL).toInt()); out.write(((v ushr 8) and 0xFFL).toInt())
        out.write(((v ushr 16) and 0xFFL).toInt()); out.write(((v ushr 24) and 0xFFL).toInt())
    }
    private fun writeI32Le(out: ByteArrayOutputStream, v: Int) = writeU32Le(out, v.toLong() and 0xFFFFFFFFL)
}

private fun formatMhz5(hz: Long): String = String.format(Locale.US, "%.5f MHz", hz / 1_000_000.0)
