package com.rt950pro.repo

import com.rt950pro.protocol.Frame
import com.rt950pro.protocol.FrameCodec
import com.rt950pro.protocol.Link
import com.rt950pro.protocol.Status
import com.rt950pro.session.FerriteSession
import com.rt950pro.session.SessionConfig
import com.rt950pro.transport.mock.MockTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LiveViewTest {
    private val codec = FrameCodec()

    private fun decodeReq(wire: ByteArray): Frame =
        codec.decode(wire.copyOfRange(0, wire.size - 1)).getOrThrow()

    @Test
    fun `dict encode and decode round-trips home readback line`() {
        val raw = """card A active=1 kind=slot head="CH1" state="RX" freq=145.67500 name="DDZ-RPT" mode="FM" tone="88.5" shift="-0.6" power="H" s="S7" meter=9 rx=1 scan=0"""
        val coded = LiveViewCodec.encodeDict(raw.encodeToByteArray())
        assertTrue(coded.size < raw.length, "Dictionary coding should shrink card line (${coded.size} vs ${raw.length})")
        val decoded = LiveViewCodec.decodeDict(coded).decodeToString()
        assertEquals(raw, decoded)
    }

    @Test
    fun `compactLine strips volatile frame and ago tokens from state line`() {
        val raw = "state dark=0 theme=1 keyed=0 frame=1234 ago=50"
        val compact = LiveViewCodec.compactLine(raw.encodeToByteArray()).decodeToString()
        assertEquals("state dark=0 theme=1 keyed=0", compact)
    }

    @Test
    fun `encoder and decoder apply FULL and delta VALUE-only updates with FNV check`() {
        val enc = LiveViewEncoder()
        val dec = LiveViewDecoder()

        val frame1Lines = listOf(
            """screen Home "Home" title="DDZ"""",
            """bar lock=0 scan=0 watch=2 inbox=1 battery=86 clock=14:22""",
            """state dark=0 theme=0 keyed=0 frame=10 ago=5""",
            """card A active=1 kind=slot head="CH1" state="RX" freq=145.67500 name="DDZ-RPT" mode="FM" power="H" s="S5" meter=7 rx=1""",
            """hints "MENU" "Menu" "A/B" "Slot"""",
        )
        val ev1 = assertNotNull(enc.encodeUpdate(frame1Lines))
        val res1 = assertIs<LiveViewApplyResult.Applied>(dec.applyEvent(ev1))
        assertTrue(res1.full)
        assertEquals(5, res1.lines.size)
        assertEquals("state dark=0 theme=0 keyed=0", res1.lines[2])

        // Only battery, meter, and s-label change -> should produce compact delta op (no FULL flag)
        val frame2Lines = frame1Lines.toMutableList().apply {
            this[1] = """bar lock=0 scan=0 watch=2 inbox=1 battery=85 clock=14:23"""
            this[3] = """card A active=1 kind=slot head="CH1" state="RX" freq=145.67500 name="DDZ-RPT" mode="FM" power="H" s="S9" meter=14 rx=1"""
        }
        val ev2 = assertNotNull(enc.encodeUpdate(frame2Lines))
        assertTrue(ev2.size < ev1.size, "Delta update (${ev2.size} B) must be smaller than FULL (${ev1.size} B)")
        val res2 = assertIs<LiveViewApplyResult.Applied>(dec.applyEvent(ev2))
        assertEquals(false, res2.full)
        val snap = LiveViewParser.parse(res2.lines, seq = res2.seq)
        assertEquals(85, snap.batteryPct)
        assertEquals("14:23", snap.clockText)
        assertEquals(14, snap.cards.single().meter)
        assertEquals("S9", snap.cards.single().sLabel)
        assertEquals("145.67500", snap.cards.single().freq)

        // Identical frame produces null (nothing sent)
        assertNull(enc.encodeUpdate(frame2Lines))
    }

    @Test
    fun `decoder reports Resync on sequence gap, corrupt checksum, and truncated event`() {
        val enc = LiveViewEncoder()
        val dec = LiveViewDecoder()

        val lines = listOf("""screen Home "Home"""", """state dark=0""")
        val ev1 = assertNotNull(enc.encodeUpdate(lines))
        assertIs<LiveViewApplyResult.Applied>(dec.applyEvent(ev1))

        val ev2 = assertNotNull(enc.encodeUpdate(listOf("""screen Home "Home"""", """state dark=1""")))
        // Corrupt seq
        val badSeq = ev2.copyOf().apply { this[0] = ((this[0].toInt() + 5) and 0xFF).toByte() }
        val rSeq = assertIs<LiveViewApplyResult.Resync>(dec.applyEvent(badSeq))
        assertEquals(LiveViewResync.SEQ, rSeq.reason)

        // Corrupt FNV-1a check byte
        val badCheck = ev2.copyOf().apply { this[2] = (this[2].toInt() xor 0x55).toByte() }
        val rChk = assertIs<LiveViewApplyResult.Resync>(dec.applyEvent(badCheck))
        assertEquals(LiveViewResync.CHECK, rChk.reason)

        // Truncated header
        val rBad = assertIs<LiveViewApplyResult.Resync>(dec.applyEvent(byteArrayOf(1, 2)))
        assertEquals(LiveViewResync.BAD, rBad.reason)
    }

    @Test
    fun `parser decodes drawn t items, RGB565 colors, daylight heuristic, rows, and overlays`() {
        val lines = listOf(
            """screen Menu "Menu" title="Ustawienia"""",
            """bar lock=1 scan=0 battery=92 clock=09:05 utc=1""",
            """state dark=0 keyed=1""",
            """t 0,20,240,280,FFFF""",
            """t 10,30,12,12,F800,o""",
            """t 28,28,180,18,2,0000,-,"Glosnosc TX"""",
            """row 01 "Strefy" "DDZ" sel dot""",
            """row 02 "Blokada" "OFF" grey""",
            """hints "MENU" "OK" "EXIT" "Wstecz"""",
            """toast "Zapisano" "OK"""",
        )
        val snap = LiveViewParser.parse(lines)
        assertEquals("Menu", snap.screenId)
        assertEquals("Ustawienia", snap.title)
        assertEquals("09:05Z", snap.clockText)
        assertTrue(snap.keyed)
        assertTrue(snap.isDaylight, "Dark text on screen bg should trigger daylight theme")
        assertEquals(3, snap.items.size)
        assertIs<ScreenItem.FillRect>(snap.items[0])
        assertIs<ScreenItem.IconDot>(snap.items[1])
        val txt = assertIs<ScreenItem.DrawnText>(snap.items[2])
        assertEquals("Glosnosc TX", txt.text)
        assertEquals(2, snap.rows.size)
        assertTrue(snap.rows[0].selected)
        assertTrue(snap.rows[0].dot)
        assertTrue(snap.rows[1].grey)
        assertEquals("Zapisano", snap.toast?.head)
        assertEquals(0xFFFF0000.toInt(), rgb565ToArgb(0xF800))
    }

    @Test
    fun `LiveViewClient subscribes with TEXTS flag and reads UI fallback across MORE pages`() = runTest {
        var subPayload: ByteArray? = null
        coroutineScope {
            val transport = MockTransport(responder = { raw ->
                val f = decodeReq(raw)
                when (f.type) {
                    Link.Msg.SUBSCRIBE -> {
                        subPayload = f.payload
                        codec.encode(
                            Link.Msg.SUBSCRIBE or Link.ANSWER,
                            f.seq,
                            byteArrayOf(Status.OK.code.toByte(), f.payload[0], LiveViewCodec.DICT_VERSION.toByte()),
                        )
                    }
                    Link.Msg.UI -> {
                        val part1 = "screen Home \"Home\"\n".encodeToByteArray()
                        codec.encode(Link.Msg.UI or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte(), 1) + part1)
                    }
                    Link.Msg.MORE -> {
                        val part2 = "bar battery=88\n".encodeToByteArray()
                        codec.encode(Link.Msg.MORE or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte(), 0) + part2)
                    }
                    else -> null
                }
            })
            val session = FerriteSession(transport, this, SessionConfig(defaultTimeoutMs = 200), codec)
            session.start()
            transport.connect()
            try {
                val client = LiveViewClient(session)
                val sub = client.subscribe()
                assertEquals(LiveViewCodec.DICT_VERSION, sub.dictVersion)
                assertEquals(Link.Event.SUB_UI or Link.Event.SUB_STATE, subPayload!![0].toInt() and 0xFF)
                assertEquals(Link.Event.TEXTS, subPayload!![2].toInt() and 0xFF)

                val fallback = client.readUiReadback(what = 3)
                assertEquals(listOf("""screen Home "Home"""", "bar battery=88"), fallback)
            } finally {
                session.close()
            }
        }
    }

    @Test
    fun `write and import round-trip for 250 channels within hard 1000 limit`() {
        val channels = (1..250).map { i ->
            val idx = if (i <= 200) i else 700 + i
            ChannelRecord(
                index = idx,
                name = "CH-$idx",
                rxHz = 145_000_000L + (i % 40) * 12_500L,
                zoneIds = setOf(((i - 1) / 100) + 1),
            ).normalized()
        }
        val cp = RadioCodeplug(channels = channels, zones = (1..3).map { ZoneRecord(it, "Z$it") })

        // WRITE_MANY packing must preserve all 250 records strictly within real 240 B payload limit
        val batches = RadioWireCodec.packWriteMany(
            what = Link.What.CHANNEL,
            entries = channels.map { (it.index - 1) to RadioWireCodec.encodeChannel(it) },
        )
        assertTrue(batches.all { it.size <= Link.MAX_PAYLOAD })
        val totalBytesEntries = batches.sumOf { (it.size - 1) / (3 + RadioWireCodec.CHANNEL_WIRE_LEN) }
        assertEquals(250, totalBytesEntries)

        // CSV & JSON round-trip within hard 1000-channel limit
        val csv = CodeplugIo.exportCsv(cp)
        val csvImported = CodeplugIo.importCsv(csv)
        assertTrue(csvImported.errors.isEmpty(), "CSV errors: ${csvImported.errors}")
        assertEquals(250, csvImported.codeplug.channels.size)
        assertEquals(950, csvImported.codeplug.channels.maxOf { it.index })

        val json = CodeplugIo.exportJson(cp)
        val jsonImported = CodeplugIo.importJson(json)
        assertTrue(jsonImported.errors.isEmpty(), "JSON errors: ${jsonImported.errors}")
        assertEquals(250, jsonImported.codeplug.channels.size)
    }

    @Test
    fun `RadioInfo INFO 0x02 round-trips Ferrite firmware format`() {
        val src = RadioInfo(
            version = "0.9.15",
            channelCount = 42,
            zoneCount = 4,
            presetCount = 2,
            settingsLen = 196,
            region = 1,
            callsign = "SP6TST",
            build = 0x81,
            uidHex = "0123456789ABCDEF",
            layoutOwn = 3,
            layoutFound = 3,
            listsGen = 99uL,
        )
        val wire = RadioControlCodec.encodeInfo(src)
        val decoded = RadioControlCodec.decodeInfo(wire)
        assertEquals("0.9.15", decoded.version)
        assertEquals(42, decoded.channelCount)
        assertEquals(4, decoded.zoneCount)
        assertEquals(2, decoded.presetCount)
        assertEquals(196, decoded.settingsLen)
        assertEquals(1, decoded.region)
        assertEquals("SP6TST", decoded.callsign)
        assertEquals("tx", decoded.buildName)
        assertTrue(decoded.isTxBuild)
        assertTrue(decoded.isBenchBuild)
        assertEquals("0123456789ABCDEF", decoded.uidHex)
        assertEquals(3, decoded.layoutOwn)
        assertEquals(3, decoded.layoutFound)
        assertEquals(99uL, decoded.listsGen)
    }

    @Test
    fun `LiveViewClient sets RENEW bit when renewing subscription`() = runTest {
        var lastFlags = -1
        coroutineScope {
            val transport = MockTransport(responder = { raw ->
                val f = decodeReq(raw)
                if (f.type == Link.Msg.SUBSCRIBE) {
                    lastFlags = f.payload[2].toInt() and 0xFF
                    codec.encode(
                        Link.Msg.SUBSCRIBE or Link.ANSWER,
                        f.seq,
                        byteArrayOf(Status.OK.code.toByte(), f.payload[0], LiveViewCodec.DICT_VERSION.toByte()),
                    )
                } else null
            })
            val session = FerriteSession(transport, this, SessionConfig(defaultTimeoutMs = 200), codec)
            session.start()
            transport.connect()
            try {
                val lv = LiveViewClient(session)
                lv.subscribe(renew = false)
                assertEquals(Link.Event.TEXTS, lastFlags)
                lv.subscribe(renew = true)
                assertEquals(Link.Event.TEXTS or Link.Event.RENEW, lastFlags)
            } finally {
                session.close()
            }
        }
    }
}
