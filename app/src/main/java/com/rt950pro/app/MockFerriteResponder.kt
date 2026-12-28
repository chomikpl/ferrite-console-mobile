package com.rt950pro.app

import com.rt950pro.aprs.AprsMessage
import com.rt950pro.aprs.AprsMsgState
import com.rt950pro.aprs.AprsWireCodec
import com.rt950pro.aprs.HeardStation
import com.rt950pro.protocol.FrameCodec
import com.rt950pro.protocol.Link
import com.rt950pro.protocol.Status
import com.rt950pro.repo.ChannelRecord
import com.rt950pro.repo.Duplex
import com.rt950pro.repo.LiveViewCodec
import com.rt950pro.repo.LiveViewEncoder
import com.rt950pro.repo.Modulation
import com.rt950pro.repo.PowerLevel
import com.rt950pro.repo.RadioControlCodec
import com.rt950pro.repo.RadioInfo
import com.rt950pro.repo.RadioStateSnapshot
import com.rt950pro.repo.RadioWireCodec
import com.rt950pro.repo.SlotStateInfo
import com.rt950pro.repo.SquelchTone
import com.rt950pro.repo.ZoneRecord
import java.io.ByteArrayOutputStream

/**
 * In-memory Ferrite Link Protocol v1 responder matching `ferrite-app/src/link.rs` byte-for-byte:
 * - length-prefixed `HELLO` version (`o.text()`) + `layout=3/3`
 * - paginated `USED` (0x15)
 * - 5-byte `READ_MANY` (0x17, `<BHH`) returning `nextIndex` + packed records (41 B channels, 26 B zones)
 * - `BEGIN(u16 LE)` -> `WRITE_MANY` (NO count byte, returning `appliedCount`) -> `END()`
 */
class MockFerriteResponder(
    private val codec: FrameCodec = FrameCodec(),
    private val pinProvider: () -> String = { "1234" },
    private val lockEnabledProvider: () -> Boolean = { false },
    private val simulateMismatchProvider: () -> Boolean = { false },
) {
    @Volatile
    private var authorised: Boolean = false

    private val storedChannels = linkedMapOf<Int, ByteArray>() // wire index 0..3999
    private val storedZones = linkedMapOf<Int, ByteArray>()    // wire index 0..511
    private val mockHeard = mutableListOf(
        HeardStation("SR6DDZ", 1, '/', '#', 42, 12, 50.7289, 16.6512, null, null, 310, "WIDE1-1*", "Dzierzoniow digi"),
        HeardStation("SP6ABC-7", 2, '/', '>', 195, 3, 50.8438, 16.4886, 120, 48, 250, "SR6DDZ*", "Swidnica mobile"),
        HeardStation("SR6DSW", 1, '/', 'r', 420, 7, 50.8490, 16.4950, null, null, 280, "WIDE2-1", "DSW przemiennik"),
        HeardStation("SP6XYZ-9", 2, '/', '[', 980, 1, 50.6710, 16.6120, null, null, 410, "SR6DDZ*", "Bielawa portable"),
    )
    private val mockMessages = mutableListOf(
        AprsMessage(true, AprsMsgState.UNREAD, 0, 55, "SP6ABC-7", "Czesc, slychac Cie dobrze na Sowie!"),
        AprsMessage(false, AprsMsgState.ACKED, 1, 140, "SR6DDZ", "?APRST"),
    )
    private var mockClockUtc: Long = System.currentTimeMillis() / 1000L
    private var mockActiveSlot: Int = 0
    private var mockKeyedSlot: Int? = null
    private var mockScanning: Boolean = false
    private var mockSlotFreq = longArrayOf(145_675_000L, 438_875_000L, 144_800_000L)
    private var mockSlotMode = intArrayOf(0, 1, 1)
    private val mockSlotPower = intArrayOf(2, 1, 2)
    private var mockUiScreen: String = "home"
    private var mockMenuSel: Int = 0
    private var mockSubMask: Int = 0
    private var liveViewEncoder = LiveViewEncoder()
    var onPushEvent: ((ByteArray) -> Unit)? = null
    private var inTransaction = false
    private var injectedMismatchOnce = false

    init {
        seedDefaults()
    }

    fun seedDefaults() {
        storedChannels.clear()
        storedZones.clear()
        val defaults = listOf(
            ChannelRecord(1, "DDZ-SIMP", 145_500_000L, power = PowerLevel.HIGH, modulation = Modulation.FM, zoneIds = setOf(1)),
            ChannelRecord(
                2, "DDZ-RPT", 145_675_000L, duplex = Duplex.MINUS, offsetHz = 600_000L,
                power = PowerLevel.HIGH, modulation = Modulation.FM,
                rxTone = SquelchTone.Ctcss(885), txTone = SquelchTone.Ctcss(885), zoneIds = setOf(1),
            ),
            ChannelRecord(
                3, "DSW-UHF", 438_875_000L, duplex = Duplex.MINUS, offsetHz = 7_600_000L,
                power = PowerLevel.MID, modulation = Modulation.NFM,
                rxTone = SquelchTone.Ctcss(1230), txTone = SquelchTone.Ctcss(1230), zoneIds = setOf(2),
            ),
            ChannelRecord(4, "PMR446-1", 446_006_250L, power = PowerLevel.LOW, modulation = Modulation.NFM, zoneIds = setOf(3)),
        )
        defaults.forEach { storedChannels[it.index - 1] = RadioWireCodec.encodeChannel(it) }
        val defaultZones = listOf(
            ZoneRecord(1, "DDZ"),
            ZoneRecord(2, "DSW"),
            ZoneRecord(3, "PMR446"),
        )
        defaultZones.forEach { storedZones[it.id - 1] = RadioWireCodec.encodeZone(it) }
    }

    fun reset() {
        authorised = !lockEnabledProvider()
        inTransaction = false
        injectedMismatchOnce = false
        mockSubMask = 0
        mockUiScreen = "home"
        mockMenuSel = 0
        liveViewEncoder.restart()
    }

    private fun formatFreqDot(hz: Long): String {
        val mhz = hz / 1_000_000L
        val rem = (hz % 1_000_000L) / 10L
        return String.format(java.util.Locale.US, "%d.%05d", mhz, rem)
    }

    private fun buildLiveViewLines(): List<String> {
        val modeNames = arrayOf("FM", "NFM", "AM")
        val pwrNames = arrayOf("L", "M", "H")
        val txActive = mockKeyedSlot != null
        val bar = "bar lock=0 scan=${if (mockScanning) 1 else 0} watch=2 inbox=${mockMessages.count { it.inbound }} gps=fix bt_on=1 bt=1 battery=86 clock=14:22 utc=0 call=\"SP6TST\""
        val st = "state dark=0 theme=0 keyed=${if (txActive) 1 else 0}"
        if (mockUiScreen == "menu") {
            val menuItems = listOf(
                Triple("01", "Strefy", "DDZ"),
                Triple("02", "Moc TX", pwrNames[mockSlotPower[mockActiveSlot].coerceIn(0, 2)]),
                Triple("03", "Squelch", "4"),
                Triple("04", "Krok VFO", "12.5 kHz"),
                Triple("05", "APRS", "144.800"),
                Triple("06", "Bluetooth", "9600"),
            )
            return buildList {
                add("screen Menu \"Menu\" title=\"Menu radia\"")
                add(bar)
                add(st)
                menuItems.forEachIndexed { i, (num, label, valText) ->
                    val sel = if (i == mockMenuSel) " sel" else ""
                    add("row $num \"$label\" \"$valText\"$sel")
                }
                add("hints \"MENU\" \"OK\" \"EXIT\" \"Wstecz\"")
            }
        }
        val names = arrayOf("DDZ-RPT", "DSW-UHF", "APRS")
        val tones = arrayOf("88.5", "123.0", "")
        val shifts = arrayOf("-0.6", "-7.6", "")
        return buildList {
            add("screen Home \"Home\" title=\"DDZ\"")
            add(bar)
            add(st)
            for (slot in 0..2) {
                val active = if (slot == mockActiveSlot) 1 else 0
                val isTx = mockKeyedSlot == slot
                val stateWord = when {
                    isTx -> "TX"
                    mockScanning && active == 1 -> "SCN"
                    slot == 0 -> "RX"
                    else -> "idle"
                }
                val kind = if (slot == 2) "aprs" else "slot"
                val letter = listOf("A", "B", "C")[slot]
                val sLabel = if (slot == 0) "S7" else "S0"
                val meter = if (isTx) 20 else if (slot == 0) 9 else 0
                val head = if (slot == 2) "APRS 1200" else "CH${slot + 1} · DDZ"
                add(
                    "card $letter active=$active kind=$kind head=\"$head\" state=\"$stateWord\" " +
                        "freq=${formatFreqDot(mockSlotFreq[slot])} name=\"${names[slot]}\" " +
                        "mode=\"${modeNames[mockSlotMode[slot].coerceIn(0, 2)]}\" " +
                        "tone=\"${tones[slot]}\" shift=\"${shifts[slot]}\" " +
                        "power=\"${pwrNames[mockSlotPower[slot].coerceIn(0, 2)]}\" " +
                        "s=\"$sLabel\" meter=$meter rx=${if (slot == 0) 1 else 0} scan=${if (mockScanning && active == 1) 1 else 0}",
                )
            }
            add("hints \"MENU\" \"Menu\" \"A/B\" \"Slot\" \"*\" \"Skan\"")
        }
    }

    private fun pushUiEventIfSubscribed() {
        if ((mockSubMask and Link.Event.SUB_UI) == 0) return
        val body = liveViewEncoder.encodeUpdate(buildLiveViewLines()) ?: return
        val evPayload = byteArrayOf(Link.Event.UI.toByte()) + body
        onPushEvent?.invoke(codec.encode(Link.Msg.EVENT, 0, evPayload))
    }

    fun handle(wire: ByteArray): ByteArray? {
        if (wire.isEmpty() || wire.last().toInt() != 0) return null
        val req = codec.decode(wire.copyOfRange(0, wire.size - 1)).getOrNull() ?: return null
        return when (req.type) {
            Link.Msg.HELLO -> {
                val isLocked = lockEnabledProvider()
                val authNow = !isLocked || authorised
                codec.encode(Link.Msg.HELLO or Link.ANSWER, req.seq, buildHelloPayload(authNow))
            }
            Link.Msg.INFO -> {
                val info = RadioInfo(
                    version = "0.9.0-mock",
                    channelCount = storedChannels.size,
                    zoneCount = storedZones.size,
                    presetCount = 1,
                    settingsLen = 128,
                    region = 1,
                    callsign = "SP6TST",
                    build = 0x81,
                    uidHex = null,
                    layoutOwn = 3,
                    layoutFound = 3,
                    listsGen = 1uL,
                )
                codec.encode(
                    Link.Msg.INFO or Link.ANSWER,
                    req.seq,
                    byteArrayOf(Status.OK.code.toByte()) + RadioControlCodec.encodeInfo(info),
                )
            }
            Link.Msg.AUTH -> {
                val pin = req.payload.decodeToString()
                val ok = pin == pinProvider()
                if (ok) authorised = true
                val status = if (ok) Status.OK else Status.REFUSED
                codec.encode(Link.Msg.AUTH or Link.ANSWER, req.seq, byteArrayOf(status.code.toByte()))
            }
            Link.Msg.USED -> handleUsed(req.seq, req.payload)
            Link.Msg.READ_MANY -> handleReadMany(req.seq, req.payload)
            Link.Msg.BEGIN -> {
                if (req.payload.size < 2) {
                    return codec.encode(Link.Msg.BEGIN or Link.ANSWER, req.seq, byteArrayOf(Status.BAD_ARG.code.toByte()))
                }
                inTransaction = true
                codec.encode(Link.Msg.BEGIN or Link.ANSWER, req.seq, byteArrayOf(Status.OK.code.toByte()))
            }
            Link.Msg.WRITE_MANY -> handleWriteMany(req.seq, req.payload)
            Link.Msg.END -> {
                inTransaction = false
                codec.encode(Link.Msg.END or Link.ANSWER, req.seq, byteArrayOf(Status.OK.code.toByte()))
            }
            Link.Msg.HEARD -> {
                val out = ByteArrayOutputStream()
                out.write(Status.OK.code)
                out.write(mockHeard.size)
                mockHeard.forEach { st ->
                    val b = AprsWireCodec.encodeHeardStation(st, includeSymbol = true)
                    if (out.size() + b.size <= Link.MAX_PAYLOAD) out.write(b)
                }
                codec.encode(Link.Msg.HEARD or Link.ANSWER, req.seq, out.toByteArray())
            }
            Link.Msg.MSGS -> {
                val out = ByteArrayOutputStream()
                out.write(Status.OK.code)
                writeU16Le(out, mockMessages.size)
                mockMessages.forEach { m ->
                    val b = AprsWireCodec.encodeMessage(m)
                    if (out.size() + b.size <= Link.MAX_PAYLOAD) out.write(b)
                }
                codec.encode(Link.Msg.MSGS or Link.ANSWER, req.seq, out.toByteArray())
            }
            Link.Msg.MSG_SEND -> {
                val p = req.payload
                if (p.size >= 2) {
                    val n = p[0].toInt() and 0xFF
                    if (1 + n < p.size) {
                        val to = p.copyOfRange(1, 1 + n).decodeToString()
                        val m = p[1 + n].toInt() and 0xFF
                        val end = minOf(2 + n + m, p.size)
                        val txt = p.copyOfRange(2 + n, end).decodeToString()
                        mockMessages.add(0, AprsMessage(false, AprsMsgState.ACKED, 1, 0, to, txt))
                    }
                }
                codec.encode(Link.Msg.MSG_SEND or Link.ANSWER, req.seq, byteArrayOf(Status.OK.code.toByte(), 1))
            }
            Link.Msg.MSG_READ -> {
                var readCount = 0
                for (i in mockMessages.indices) {
                    if (mockMessages[i].inbound && mockMessages[i].state == AprsMsgState.UNREAD) {
                        mockMessages[i] = mockMessages[i].copy(state = AprsMsgState.READ)
                        readCount++
                    }
                }
                codec.encode(Link.Msg.MSG_READ or Link.ANSWER, req.seq, byteArrayOf(Status.OK.code.toByte(), readCount.toByte()))
            }
            Link.Msg.BEACON, Link.Msg.PHONE_POS -> {
                codec.encode(req.type or Link.ANSWER, req.seq, byteArrayOf(Status.OK.code.toByte()))
            }
            Link.Msg.TUNE -> {
                val p = req.payload
                if (p.size >= 3 && p[1].toInt() == RadioControlCodec.TuneOp.STEP) {
                    val slot = p[0].toInt().coerceIn(0, 2)
                    val delta = p[2].toInt() * 12_500L
                    mockSlotFreq[slot] = (mockSlotFreq[slot] + delta).coerceIn(100_000L, 1_300_000_000L)
                } else if (p.size >= 3 && p[1].toInt() == RadioControlCodec.TuneOp.SCAN) {
                    mockScanning = p[2].toInt() != 0
                } else if (p.size >= 3 && p[1].toInt() == RadioControlCodec.TuneOp.QUIET) {
                    // Accepted quiet/mute toggle (0=on, 1=muted, 2=off)
                }
                codec.encode(Link.Msg.TUNE or Link.ANSWER, req.seq, byteArrayOf(Status.OK.code.toByte())).also {
                    pushUiEventIfSubscribed()
                }
            }
            Link.Msg.SLOT -> {
                val p = req.payload
                if (p.size >= 2) {
                    val slot = p[0].toInt().coerceIn(0, 2)
                    val mask = p[1].toInt() and 0xFF
                    var off = 2
                    if ((mask and RadioControlCodec.SlotMask.FREQ) != 0 && off + 4 <= p.size) {
                        val f10 = (p[off].toLong() and 0xFFL) or
                            ((p[off + 1].toLong() and 0xFFL) shl 8) or
                            ((p[off + 2].toLong() and 0xFFL) shl 16) or
                            ((p[off + 3].toLong() and 0xFFL) shl 24)
                        mockSlotFreq[slot] = f10 * 10L
                        off += 4
                    }
                    if ((mask and RadioControlCodec.SlotMask.MODE) != 0 && off < p.size) {
                        mockSlotMode[slot] = p[off++].toInt() and 0xFF
                    }
                    if ((mask and RadioControlCodec.SlotMask.POWER) != 0 && off < p.size) {
                        mockSlotPower[slot] = p[off].toInt() and 0xFF
                    }
                    if ((mask and RadioControlCodec.SlotMask.ACTIVE) != 0) {
                        mockActiveSlot = slot
                    }
                }
                codec.encode(Link.Msg.SLOT or Link.ANSWER, req.seq, byteArrayOf(Status.OK.code.toByte())).also {
                    pushUiEventIfSubscribed()
                }
            }
            Link.Msg.KEY -> {
                val p = req.payload
                if (p.size >= 2 && (p[0].toInt() and 0xFF) == RadioControlCodec.KeyPtt.PTT_CODE) {
                    when (p[1].toInt() and 0xFF) {
                        RadioControlCodec.KeyPtt.OFF -> {
                            mockKeyedSlot = null
                            codec.encode(Link.Msg.KEY or Link.ANSWER, req.seq, byteArrayOf(Status.OK.code.toByte())).also { pushUiEventIfSubscribed() }
                        }
                        RadioControlCodec.KeyPtt.ON -> {
                            val reqSlot = p.getOrNull(2)?.toInt()?.and(0xFF) ?: 0xFF
                            mockKeyedSlot = if (reqSlot == 0xFF) mockActiveSlot else reqSlot.coerceIn(0, 2)
                            codec.encode(Link.Msg.KEY or Link.ANSWER, req.seq, byteArrayOf(Status.OK.code.toByte(), mockKeyedSlot!!.toByte())).also { pushUiEventIfSubscribed() }
                        }
                        RadioControlCodec.KeyPtt.ALIVE -> {
                            codec.encode(Link.Msg.KEY or Link.ANSWER, req.seq, byteArrayOf(Status.OK.code.toByte()))
                        }
                        else -> codec.encode(Link.Msg.KEY or Link.ANSWER, req.seq, byteArrayOf(Status.BAD_ARG.code.toByte()))
                    }
                } else if (p.size == 2 && (p[0].toInt() and 0xFF) == RadioControlCodec.KeyPtt.KNOB_CODE) {
                    val slot = mockActiveSlot.coerceIn(0, 2)
                    val delta = p[1].toInt() * 12_500L
                    mockSlotFreq[slot] = (mockSlotFreq[slot] + delta).coerceIn(100_000L, 1_300_000_000L)
                    codec.encode(Link.Msg.KEY or Link.ANSWER, req.seq, byteArrayOf(Status.OK.code.toByte())).also { pushUiEventIfSubscribed() }
                } else if (p.size == 2) {
                    when (p[0].toInt() and 0xFF) {
                        RadioControlCodec.RadioKey.SLOT.code -> mockActiveSlot = (mockActiveSlot + 1) % 3
                        RadioControlCodec.RadioKey.MENU.code -> {
                            mockUiScreen = "menu"
                            mockMenuSel = 0
                        }
                        RadioControlCodec.RadioKey.EXIT.code -> mockUiScreen = "home"
                        RadioControlCodec.RadioKey.UP.code -> {
                            if (mockUiScreen == "menu") mockMenuSel = (mockMenuSel + 5) % 6
                            else mockSlotFreq[mockActiveSlot] += 12_500L
                        }
                        RadioControlCodec.RadioKey.DOWN.code -> {
                            if (mockUiScreen == "menu") mockMenuSel = (mockMenuSel + 1) % 6
                            else mockSlotFreq[mockActiveSlot] = (mockSlotFreq[mockActiveSlot] - 12_500L).coerceAtLeast(100_000L)
                        }
                    }
                    codec.encode(Link.Msg.KEY or Link.ANSWER, req.seq, byteArrayOf(Status.OK.code.toByte())).also { pushUiEventIfSubscribed() }
                } else {
                    codec.encode(Link.Msg.KEY or Link.ANSWER, req.seq, byteArrayOf(Status.OK.code.toByte()))
                }
            }
            Link.Msg.SUBSCRIBE -> {
                val mask = req.payload.getOrNull(0)?.toInt()?.and(0xFF) ?: 0
                val flags = req.payload.getOrNull(2)?.toInt()?.and(0xFF) ?: 0
                mockSubMask = mask
                if ((flags and Link.Event.RENEW) == 0 && (mask and Link.Event.SUB_UI) != 0) {
                    liveViewEncoder.restart()
                    pushUiEventIfSubscribed()
                }
                codec.encode(
                    Link.Msg.SUBSCRIBE or Link.ANSWER,
                    req.seq,
                    byteArrayOf(Status.OK.code.toByte(), mask.toByte(), LiveViewCodec.DICT_VERSION.toByte()),
                )
            }
            Link.Msg.UI -> {
                val textBytes = buildLiveViewLines().joinToString("\n").encodeToByteArray()
                val chunk = textBytes.copyOfRange(0, minOf(textBytes.size, Link.MAX_PAYLOAD - 2))
                codec.encode(
                    Link.Msg.UI or Link.ANSWER,
                    req.seq,
                    byteArrayOf(Status.OK.code.toByte(), 0) + chunk,
                )
            }
            Link.Msg.MORE -> {
                codec.encode(Link.Msg.MORE or Link.ANSWER, req.seq, byteArrayOf(Status.OK.code.toByte(), 0))
            }
            Link.Msg.CLOCK -> {
                if (req.payload.size >= 4) {
                    mockClockUtc = (req.payload[0].toLong() and 0xFFL) or
                        ((req.payload[1].toLong() and 0xFFL) shl 8) or
                        ((req.payload[2].toLong() and 0xFFL) shl 16) or
                        ((req.payload[3].toLong() and 0xFFL) shl 24)
                }
                val src: Byte = if (req.payload.size >= 4) 2 else 1
                codec.encode(
                    Link.Msg.CLOCK or Link.ANSWER,
                    req.seq,
                    byteArrayOf(Status.OK.code.toByte()) + RadioControlCodec.encodeClockSet(mockClockUtc) + byteArrayOf(src),
                )
            }
            Link.Msg.STATE -> {
                val txFlag = if (mockKeyedSlot != null) 1 else 0
                val snap = RadioStateSnapshot(
                    activeSlot = mockActiveSlot,
                    flags = txFlag,
                    batteryPct = 86,
                    batteryMv = 7940,
                    gpsState = 2,
                    satsCount = 8,
                    latDeg = 50.7289,
                    lonDeg = 16.6512,
                    slots = listOf(
                        SlotStateInfo(0, (if (mockKeyedSlot == 0) 8 else 0) or (if (mockScanning && mockActiveSlot == 0) 2 else 0) or 5, 0, 0, mockSlotFreq[0], mockSlotMode[0], mockSlotPower[0], -84, "DDZ-RPT"),
                        SlotStateInfo(1, (if (mockKeyedSlot == 1) 8 else 0) or (if (mockScanning && mockActiveSlot == 1) 2 else 0), null, null, mockSlotFreq[1], mockSlotMode[1], mockSlotPower[1], null, "DSW-UHF"),
                        SlotStateInfo(2, 16, null, null, mockSlotFreq[2], mockSlotMode[2], mockSlotPower[2], null, "APRS"),
                    ),
                )
                codec.encode(Link.Msg.STATE or Link.ANSWER, req.seq, byteArrayOf(Status.OK.code.toByte()) + RadioControlCodec.encodeState(snap))
            }
            Link.Msg.BAUD -> {
                val rate = if (req.payload.size >= 4) {
                    (req.payload[0].toInt() and 0xFF) or
                        ((req.payload[1].toInt() and 0xFF) shl 8) or
                        ((req.payload[2].toInt() and 0xFF) shl 16) or
                        ((req.payload[3].toInt() and 0xFF) shl 24)
                } else 0
                val st = if (rate in Link.BT_RATES) Status.OK else Status.REFUSED
                codec.encode(Link.Msg.BAUD or Link.ANSWER, req.seq, byteArrayOf(st.code.toByte()))
            }
            Link.Msg.AUDIO, Link.Msg.AUDIO_DATA, Link.Msg.AUDIO_RAW, Link.Msg.STOCK_RESTORE -> {
                codec.encode(req.type or Link.ANSWER, req.seq, byteArrayOf(Status.REFUSED.code.toByte()))
            }
            else -> codec.encode(req.type or Link.ANSWER, req.seq, byteArrayOf(Status.UNKNOWN_TYPE.code.toByte()))
        }
    }

    private fun handleUsed(seq: Int, payload: ByteArray): ByteArray {
        if (payload.isEmpty()) {
            return codec.encode(Link.Msg.USED or Link.ANSWER, seq, byteArrayOf(Status.BAD_ARG.code.toByte()))
        }
        val what = payload[0].toInt() and 0xFF
        val first = if (payload.size >= 3) readU16Le(payload, 1) else 0
        val (total, map) = when (what) {
            Link.What.CHANNEL -> RadioWireCodec.MAX_CHANNELS to storedChannels
            Link.What.ZONE -> (storedZones.keys.maxOrNull()?.plus(1) ?: 0) to storedZones
            else -> return codec.encode(Link.Msg.USED or Link.ANSWER, seq, byteArrayOf(Status.BAD_ARG.code.toByte()))
        }
        if (first > total) {
            return codec.encode(Link.Msg.USED or Link.ANSWER, seq, byteArrayOf(Status.BAD_ARG.code.toByte()))
        }
        val maxSlots = (Link.MAX_PAYLOAD - 5) * 8
        val end = minOf(first + maxSlots, total)
        val out = ByteArrayOutputStream()
        out.write(Status.OK.code)
        writeU16Le(out, total)
        writeU16Le(out, first)
        var byte = 0
        for (i in first until end) {
            val k = i - first
            if (i in map) byte = byte or (1 shl (k % 8))
            if (k % 8 == 7 || i + 1 == end) {
                out.write(byte)
                byte = 0
            }
        }
        return codec.encode(Link.Msg.USED or Link.ANSWER, seq, out.toByteArray())
    }

    private fun handleReadMany(seq: Int, payload: ByteArray): ByteArray {
        if (payload.size < 5) {
            return codec.encode(Link.Msg.READ_MANY or Link.ANSWER, seq, byteArrayOf(Status.BAD_ARG.code.toByte()))
        }
        val what = payload[0].toInt() and 0xFF
        val first = readU16Le(payload, 1)
        val count = readU16Le(payload, 3)
        val (total, map) = when (what) {
            Link.What.CHANNEL -> RadioWireCodec.MAX_CHANNELS to storedChannels
            Link.What.ZONE -> (storedZones.keys.maxOrNull()?.plus(1) ?: 0) to storedZones
            else -> return codec.encode(Link.Msg.READ_MANY or Link.ANSWER, seq, byteArrayOf(Status.BAD_ARG.code.toByte()))
        }
        val end = minOf(first + count, total)
        val out = ByteArrayOutputStream()
        out.write(Status.OK.code)
        out.write(0)
        out.write(0)
        var i = first
        while (i < end) {
            val rec = map[i]
            if (rec != null) {
                if (out.size() + 3 + rec.size > Link.MAX_PAYLOAD) break
                writeU16Le(out, i)
                out.write(rec.size)
                out.write(rec)
            }
            i++
        }
        val arr = out.toByteArray()
        val next = maxOf(i, first)
        arr[1] = (next and 0xFF).toByte()
        arr[2] = ((next ushr 8) and 0xFF).toByte()
        return codec.encode(Link.Msg.READ_MANY or Link.ANSWER, seq, arr)
    }

    private fun handleWriteMany(seq: Int, payload: ByteArray): ByteArray {
        if (payload.size < 4) {
            return codec.encode(Link.Msg.WRITE_MANY or Link.ANSWER, seq, byteArrayOf(Status.BAD_ARG.code.toByte()))
        }
        val what = payload[0].toInt() and 0xFF
        val target = when (what) {
            Link.What.CHANNEL -> storedChannels
            Link.What.ZONE -> storedZones
            else -> return codec.encode(Link.Msg.WRITE_MANY or Link.ANSWER, seq, byteArrayOf(Status.BAD_ARG.code.toByte()))
        }
        var pos = 1
        var applied = 0
        while (pos < payload.size) {
            if (pos + 3 > payload.size) {
                return codec.encode(Link.Msg.WRITE_MANY or Link.ANSWER, seq, byteArrayOf(Status.BAD_ARG.code.toByte()))
            }
            val wireIdx = readU16Le(payload, pos)
            val len = payload[pos + 2].toInt() and 0xFF
            pos += 3
            if (pos + len > payload.size) {
                return codec.encode(Link.Msg.WRITE_MANY or Link.ANSWER, seq, byteArrayOf(Status.BAD_ARG.code.toByte()))
            }
            val rec = payload.copyOfRange(pos, pos + len)
            pos += len
            target[wireIdx] = if (what == Link.What.CHANNEL && simulateMismatchProvider() && !injectedMismatchOnce) {
                injectedMismatchOnce = true
                val ch = RadioWireCodec.decodeChannel(wireIdx, rec)
                val altPower = if (ch.power == PowerLevel.LOW) PowerLevel.HIGH else PowerLevel.LOW
                RadioWireCodec.encodeChannel(ch.copy(power = altPower))
            } else {
                rec
            }
            applied++
        }
        return codec.encode(Link.Msg.WRITE_MANY or Link.ANSWER, seq, byteArrayOf(Status.OK.code.toByte(), applied.toByte()))
    }

    private fun buildHelloPayload(authorised: Boolean): ByteArray {
        val version = "0.9.0-mock".encodeToByteArray()
        return buildList<Byte> {
            add(Status.OK.code.toByte())
            add(Link.PROTOCOL.toByte())
            add(Link.MAX_PAYLOAD.toByte())
            add(if (authorised) 1 else 0)
            add(version.size.toByte()) // length-prefixed o.text()
            addAll(version.toList())
            add(0x81.toByte()) // build
            add(Link.Caps.LINE_CMDS.toByte()) // caps (no LZ in MVP)
            add(3) // layout own
            add(3) // layout found
            addAll(listOf(1, 0, 0, 0)) // lists_gen u32 LE
        }.toByteArray()
    }

    private fun readU16Le(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun writeU16Le(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }
}
