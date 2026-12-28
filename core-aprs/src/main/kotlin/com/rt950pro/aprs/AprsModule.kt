package com.rt950pro.aprs

import com.rt950pro.protocol.Link
import com.rt950pro.protocol.Status
import com.rt950pro.session.FerriteException
import com.rt950pro.session.FerriteSession
import com.rt950pro.session.NotAuthorisedException
import java.io.ByteArrayOutputStream
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class AprsMsgState(val code: Int) {
    UNREAD(0),
    READ(1),
    PENDING(2),
    ACKED(3),
    RETRYING(4),
    FAILED(5),
    REJECTED(6),
    CANCELLED(7),
    UNKNOWN(255);

    companion object {
        fun fromCode(code: Int): AprsMsgState = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

enum class AprsSortMode { RECENT, DISTANCE, CALLSIGN, TIMES_HEARD }

data class HeardStation(
    val call: String,
    val symKind: Int = 0,
    val symTable: Char? = null,
    val symCode: Char? = null,
    val agoSeconds: Long = 0,
    val timesHeard: Int = 1,
    val lat: Double? = null,
    val lon: Double? = null,
    val courseDeg: Int? = null,
    val speedKmh: Int? = null,
    val altM: Int? = null,
    val path: String = "",
    val comment: String = "",
) {
    val hasPosition: Boolean get() = lat != null && lon != null
}

data class AprsMessage(
    val inbound: Boolean,
    val state: AprsMsgState,
    val tries: Int,
    val agoSeconds: Long,
    val peer: String,
    val text: String,
)

data class AprsBeaconConfig(
    val callsign: String = "",
    val ssid: Int = 7,
    val path: String = "WIDE1-1,WIDE2-1",
    val intervalMinutes: Int = 15,
    val comment: String = "RT-950 Pro Ferrite BLE",
    val sendPhonePosition: Boolean = false,
)

object AprsGeo {
    private const val EARTH_RADIUS_KM = 6371.0

    fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * atan2(sqrt(a), sqrt((1 - a).coerceAtLeast(0.0)))
        return EARTH_RADIUS_KM * c
    }

    fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dl = Math.toRadians(lon2 - lon1)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    fun maidenhead(lat: Double, lon: Double): String {
        val adjLon = (lon + 180.0).coerceIn(0.0, 359.9999)
        val adjLat = (lat + 90.0).coerceIn(0.0, 179.9999)
        val f1 = ('A'.code + (adjLon / 20.0).toInt()).toChar()
        val f2 = ('A'.code + (adjLat / 10.0).toInt()).toChar()
        val s1 = ((adjLon % 20.0) / 2.0).toInt()
        val s2 = ((adjLat % 10.0) / 1.0).toInt()
        val sub1 = ('a'.code + (((adjLon % 2.0) / (2.0 / 24.0)).toInt()).coerceIn(0, 23)).toChar()
        val sub2 = ('a'.code + (((adjLat % 1.0) / (1.0 / 24.0)).toInt()).coerceIn(0, 23)).toChar()
        return "$f1$f2$s1$s2$sub1$sub2"
    }

    fun formatAge(seconds: Long): String = when {
        seconds < 0 || seconds >= 0xFFFFFFF0L -> "?"
        seconds < 60 -> "${seconds}s"
        seconds < 3600 -> "${seconds / 60}m ${seconds % 60}s"
        else -> "${seconds / 3600}h ${(seconds % 3600) / 60}m"
    }

    /** Unused helper guard kept for clarity in distance checks. */
    fun clampLat(lat: Double): Double = Math.toDegrees(asin(sin(Math.toRadians(lat.coerceIn(-90.0, 90.0)))))
}

/**
 * Exact Ferrite Link Protocol v1 codecs for APRS commands (`crates/ferrite-app/src/link/sub.rs`).
 */
object AprsWireCodec {
    private const val FLAG_POS = 1
    private const val FLAG_COURSE = 2
    private const val FLAG_ALT = 4
    private const val FLAG_SYMBOL = 8
    const val HEARD_SYMBOLS_FLAG: Int = 1
    const val PHONE_POS_SEND_FLAG: Int = 1

    fun encodeHeardRequest(fromIndex: Int = 0, maxAgeMinutes: Int = 0, includeSymbols: Boolean = true): ByteArray =
        byteArrayOf(
            fromIndex.coerceIn(0, 255).toByte(),
            (maxAgeMinutes and 0xFF).toByte(),
            ((maxAgeMinutes ushr 8) and 0xFF).toByte(),
            if (includeSymbols) HEARD_SYMBOLS_FLAG.toByte() else 0,
        )

    fun decodeHeardAnswer(rest: ByteArray): Pair<Int, List<HeardStation>> {
        if (rest.isEmpty()) return 0 to emptyList()
        val total = rest[0].toInt() and 0xFF
        var pos = 1
        val out = mutableListOf<HeardStation>()
        while (pos < rest.size) {
            val flags = rest[pos++].toInt() and 0xFF
            val (call, p1) = readText(rest, pos) ?: break
            pos = p1
            if (pos >= rest.size) break
            val symKind = rest[pos++].toInt() and 0xFF
            var symTable: Char? = null
            var symCode: Char? = null
            if ((flags and FLAG_SYMBOL) != 0) {
                if (pos + 2 > rest.size) break
                symTable = (rest[pos].toInt() and 0xFF).toChar()
                symCode = (rest[pos + 1].toInt() and 0xFF).toChar()
                pos += 2
            }
            if (pos + 6 > rest.size) break
            val ago = readU32Le(rest, pos)
            val times = readU16Le(rest, pos + 4)
            pos += 6

            var lat: Double? = null
            var lon: Double? = null
            if ((flags and FLAG_POS) != 0) {
                if (pos + 8 > rest.size) break
                lat = readI32Le(rest, pos) / 10_000_000.0
                lon = readI32Le(rest, pos + 4) / 10_000_000.0
                pos += 8
            }
            var course: Int? = null
            var speed: Int? = null
            if ((flags and FLAG_COURSE) != 0) {
                if (pos + 4 > rest.size) break
                course = readU16Le(rest, pos)
                speed = readU16Le(rest, pos + 2)
                pos += 4
            }
            var altM: Int? = null
            if ((flags and FLAG_ALT) != 0) {
                if (pos + 4 > rest.size) break
                altM = readI32Le(rest, pos)
                pos += 4
            }
            val (via, p2) = readText(rest, pos) ?: break
            pos = p2
            val (comment, p3) = readText(rest, pos) ?: break
            pos = p3

            out.add(
                HeardStation(
                    call = call,
                    symKind = symKind,
                    symTable = symTable,
                    symCode = symCode,
                    agoSeconds = ago,
                    timesHeard = times,
                    lat = lat,
                    lon = lon,
                    courseDeg = course,
                    speedKmh = speed,
                    altM = altM,
                    path = via,
                    comment = comment,
                ),
            )
        }
        return total to out
    }

    fun encodeMsgsRequest(fromIndex: Int = 0): ByteArray = byteArrayOf(
        (fromIndex and 0xFF).toByte(),
        ((fromIndex ushr 8) and 0xFF).toByte(),
    )

    fun decodeMsgsAnswer(rest: ByteArray): Pair<Int, List<AprsMessage>> {
        if (rest.size < 2) return 0 to emptyList()
        val total = readU16Le(rest, 0)
        var pos = 2
        val out = mutableListOf<AprsMessage>()
        while (pos + 7 <= rest.size) {
            val inbound = rest[pos].toInt() != 0
            val state = AprsMsgState.fromCode(rest[pos + 1].toInt() and 0xFF)
            val tries = rest[pos + 2].toInt() and 0xFF
            val ago = readU32Le(rest, pos + 3)
            pos += 7
            val (peer, p1) = readText(rest, pos) ?: break
            pos = p1
            val (text, p2) = readText(rest, pos) ?: break
            pos = p2
            out.add(AprsMessage(inbound, state, tries, ago, peer, text))
        }
        return total to out
    }

    fun encodeMsgSend(to: String, text: String): ByteArray {
        val cleanTo = to.trim().uppercase()
        require(cleanTo.length in 1..9 && cleanTo.all { it in 'A'..'Z' || it in '0'..'9' || it == '-' }) {
            "Znak wywoławczy musi mieć 1–9 znaków (A-Z, 0-9, -)."
        }
        val cleanText = text.trim()
        require(cleanText.length in 1..67 && cleanText.all { it.code in 0x20..0x7E && it !in "|~{" }) {
            "Wiadomość APRS: 1–67 znaków ASCII bez | ~ {."
        }
        return encodeTwoTexts(cleanTo, cleanText)
    }

    fun encodeMsgRead(peer: String = ""): ByteArray {
        val b = peer.trim().uppercase().encodeToByteArray()
        require(b.size <= 9) { "Znak za długi: ${b.size}" }
        return byteArrayOf(b.size.toByte()) + b
    }

    fun encodePhonePos(
        latDeg: Double,
        lonDeg: Double,
        altM: Int? = null,
        accuracyM: Int = 10,
        ageSec: Int = 0,
        sendInBeacon: Boolean = false,
    ): ByteArray {
        require(latDeg in -90.0..90.0 && lonDeg in -180.0..180.0) { "Współrzędne poza zakresem" }
        val out = ByteArrayOutputStream(15)
        writeI32Le(out, (latDeg * 10_000_000.0).roundToInt())
        writeI32Le(out, (lonDeg * 10_000_000.0).roundToInt())
        val alt = (altM ?: 0x7FFF).coerceIn(-32768, 32767)
        writeU16Le(out, alt and 0xFFFF)
        writeU16Le(out, accuracyM.coerceIn(0, 65535))
        writeU16Le(out, ageSec.coerceIn(0, 65535))
        out.write(if (sendInBeacon) PHONE_POS_SEND_FLAG else 0)
        return out.toByteArray()
    }

    fun encodeHeardStation(s: HeardStation, includeSymbol: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        val flags = (if (s.hasPosition) FLAG_POS else 0) or
            (if (s.courseDeg != null && s.speedKmh != null) FLAG_COURSE else 0) or
            (if (s.altM != null) FLAG_ALT else 0) or
            (if (includeSymbol) FLAG_SYMBOL else 0)
        out.write(flags)
        writeText(out, s.call)
        out.write(s.symKind and 0xFF)
        if (includeSymbol) {
            out.write((s.symTable ?: '/').code and 0xFF)
            out.write((s.symCode ?: '>').code and 0xFF)
        }
        writeU32Le(out, s.agoSeconds)
        writeU16Le(out, s.timesHeard)
        if (s.hasPosition) {
            writeI32Le(out, (s.lat!! * 10_000_000.0).roundToInt())
            writeI32Le(out, (s.lon!! * 10_000_000.0).roundToInt())
        }
        if (s.courseDeg != null && s.speedKmh != null) {
            writeU16Le(out, s.courseDeg)
            writeU16Le(out, s.speedKmh)
        }
        if (s.altM != null) {
            writeI32Le(out, s.altM)
        }
        writeText(out, s.path)
        writeText(out, s.comment)
        return out.toByteArray()
    }

    fun encodeMessage(m: AprsMessage): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(if (m.inbound) 1 else 0)
        out.write(m.state.code and 0xFF)
        out.write(m.tries and 0xFF)
        writeU32Le(out, m.agoSeconds)
        writeText(out, m.peer)
        writeText(out, m.text)
        return out.toByteArray()
    }

    private fun encodeTwoTexts(a: String, b: String): ByteArray {
        val ab = a.encodeToByteArray()
        val bb = b.encodeToByteArray()
        val out = ByteArrayOutputStream(2 + ab.size + bb.size)
        out.write(ab.size)
        out.write(ab)
        out.write(bb.size)
        out.write(bb)
        return out.toByteArray()
    }

    private fun writeText(out: ByteArrayOutputStream, text: String) {
        val b = text.encodeToByteArray()
        val len = minOf(b.size, 255)
        out.write(len)
        out.write(b, 0, len)
    }

    private fun readText(src: ByteArray, off: Int): Pair<String, Int>? {
        if (off >= src.size) return null
        val len = src[off].toInt() and 0xFF
        val start = off + 1
        if (start + len > src.size) return null
        return src.copyOfRange(start, start + len).decodeToString() to (start + len)
    }

    private fun readU16Le(src: ByteArray, off: Int): Int =
        (src[off].toInt() and 0xFF) or ((src[off + 1].toInt() and 0xFF) shl 8)

    private fun readU32Le(src: ByteArray, off: Int): Long =
        (src[off].toLong() and 0xFFL) or
            ((src[off + 1].toLong() and 0xFFL) shl 8) or
            ((src[off + 2].toLong() and 0xFFL) shl 16) or
            ((src[off + 3].toLong() and 0xFFL) shl 24)

    private fun readI32Le(src: ByteArray, off: Int): Int =
        (src[off].toInt() and 0xFF) or
            ((src[off + 1].toInt() and 0xFF) shl 8) or
            ((src[off + 2].toInt() and 0xFF) shl 16) or
            ((src[off + 3].toInt() and 0xFF) shl 24)

    private fun writeU16Le(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }

    private fun writeU32Le(out: ByteArrayOutputStream, v: Long) {
        out.write((v and 0xFFL).toInt())
        out.write(((v ushr 8) and 0xFFL).toInt())
        out.write(((v ushr 16) and 0xFFL).toInt())
        out.write(((v ushr 24) and 0xFFL).toInt())
    }

    private fun writeI32Le(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }
}

/** High-level BLE APRS client wired directly to Ferrite Link Protocol v1. */
class AprsClient(
    private val session: FerriteSession,
    private val timeoutMs: Long = 3_000,
) {
    suspend fun readHeard(maxPages: Int = 8): List<HeardStation> {
        val all = mutableListOf<HeardStation>()
        var from = 0
        var pages = 0
        while (pages < maxPages) {
            val resp = session.request(
                type = Link.Msg.HEARD,
                payload = AprsWireCodec.encodeHeardRequest(fromIndex = from, includeSymbols = true),
                timeoutMs = timeoutMs,
                idempotent = true,
            )
            when (val st = resp.status ?: Status.BAD_FRAME) {
                Status.OK -> {
                    val (total, chunk) = AprsWireCodec.decodeHeardAnswer(resp.rest)
                    if (chunk.isEmpty()) break
                    all.addAll(chunk)
                    from += chunk.size
                    pages++
                    if (from >= total) break
                }
                Status.NOT_AUTHORISED -> throw NotAuthorisedException()
                else -> throw FerriteException(st, "HEARD zwróciło $st")
            }
        }
        return all
    }

    suspend fun readMessages(maxPages: Int = 8): List<AprsMessage> {
        val all = mutableListOf<AprsMessage>()
        var from = 0
        var pages = 0
        while (pages < maxPages) {
            val resp = session.request(
                type = Link.Msg.MSGS,
                payload = AprsWireCodec.encodeMsgsRequest(from),
                timeoutMs = timeoutMs,
                idempotent = true,
            )
            when (val st = resp.status ?: Status.BAD_FRAME) {
                Status.OK -> {
                    val (total, chunk) = AprsWireCodec.decodeMsgsAnswer(resp.rest)
                    if (chunk.isEmpty()) break
                    all.addAll(chunk)
                    from += chunk.size
                    pages++
                    if (from >= total) break
                }
                Status.NOT_AUTHORISED -> throw NotAuthorisedException()
                else -> throw FerriteException(st, "MSGS zwróciło $st")
            }
        }
        return all
    }

    /** Returns `true` if APRS mode is currently active (sent right away), `false` if queued until APRS turns on. */
    suspend fun sendMessage(to: String, text: String): Boolean {
        val resp = session.request(
            type = Link.Msg.MSG_SEND,
            payload = AprsWireCodec.encodeMsgSend(to, text),
            timeoutMs = timeoutMs,
            idempotent = false, // never blind-retry TX
        )
        return when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> (resp.rest.getOrNull(0)?.toInt() ?: 0) != 0
            Status.INVALID -> throw FerriteException(st, resp.rest.decodeToString().ifBlank { "MSG_SEND INVALID" })
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            else -> throw FerriteException(st, "MSG_SEND zwróciło $st")
        }
    }

    suspend fun markAllRead(): Int {
        val resp = session.request(
            type = Link.Msg.MSG_READ,
            payload = AprsWireCodec.encodeMsgRead(""),
            timeoutMs = timeoutMs,
            idempotent = false,
        )
        return when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> resp.rest.getOrNull(0)?.toInt()?.and(0xFF) ?: 0
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            else -> throw FerriteException(st, "MSG_READ zwróciło $st")
        }
    }

    suspend fun triggerBeacon() {
        val resp = session.request(
            type = Link.Msg.BEACON,
            payload = ByteArray(0),
            timeoutMs = timeoutMs,
            idempotent = false,
        )
        when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> Unit
            Status.INVALID -> throw FerriteException(st, resp.rest.decodeToString().ifBlank { "BEACON INVALID" })
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            else -> throw FerriteException(st, "BEACON zwróciło $st")
        }
    }

    suspend fun sendPhonePosition(
        latDeg: Double,
        lonDeg: Double,
        altM: Int? = null,
        accuracyM: Int = 10,
        sendInBeacon: Boolean = false,
    ) {
        val resp = session.request(
            type = Link.Msg.PHONE_POS,
            payload = AprsWireCodec.encodePhonePos(latDeg, lonDeg, altM, accuracyM, 0, sendInBeacon),
            timeoutMs = timeoutMs,
            idempotent = false,
        )
        when (val st = resp.status ?: Status.BAD_FRAME) {
            Status.OK -> Unit
            Status.INVALID -> throw FerriteException(st, resp.rest.decodeToString().ifBlank { "PHONE_POS INVALID" })
            Status.NOT_AUTHORISED -> throw NotAuthorisedException()
            else -> throw FerriteException(st, "PHONE_POS zwróciło $st")
        }
    }
}
