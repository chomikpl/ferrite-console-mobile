package com.rt950pro.repo

import com.rt950pro.protocol.Frame
import com.rt950pro.protocol.FrameCodec
import com.rt950pro.protocol.Link
import com.rt950pro.protocol.Status
import com.rt950pro.session.FerriteException
import com.rt950pro.session.FerriteSession
import com.rt950pro.session.SessionConfig
import com.rt950pro.transport.mock.MockTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RadioControlAndToolsTest {
    private val codec = FrameCodec()

    private fun decodeReq(wire: ByteArray): Frame =
        codec.decode(wire.copyOfRange(0, wire.size - 1)).getOrThrow()

    @Test
    fun `SLOT FREQ mask matches Ferrite VFO and FREQ (0x21)`() {
        val p = RadioControlCodec.encodeSlotFreq(0, 145_675_000L)
        assertEquals(6, p.size)
        assertEquals(0, p[0].toInt())
        assertEquals(0x21, p[1].toInt() and 0xFF) // VFO (0x20) | FREQ (0x01)
        val f10 = (p[2].toLong() and 0xFFL) or
            ((p[3].toLong() and 0xFFL) shl 8) or
            ((p[4].toLong() and 0xFFL) shl 16) or
            ((p[5].toLong() and 0xFFL) shl 24)
        assertEquals(14_567_500L, f10)
    }

    @Test
    fun `KEY PTT and keypad codes match Ferrite LINK-19 and LINK-20`() {
        assertContentEquals(byteArrayOf(0x80.toByte(), 0x01, 0xFF.toByte()), RadioControlCodec.encodePttOn())
        assertContentEquals(byteArrayOf(0x80.toByte(), 0x02), RadioControlCodec.encodePttAlive())
        assertContentEquals(byteArrayOf(0x80.toByte(), 0x00), RadioControlCodec.encodePttOff())

        assertContentEquals(byteArrayOf(6, 2), RadioControlCodec.encodeKey(RadioControlCodec.RadioKey.MENU))
        assertContentEquals(byteArrayOf(9, 2), RadioControlCodec.encodeKey(RadioControlCodec.RadioKey.EXIT))
        assertContentEquals(byteArrayOf(0, 2), RadioControlCodec.encodeKey(RadioControlCodec.RadioKey.SIDE1))
        assertContentEquals(byteArrayOf(1, 2), RadioControlCodec.encodeKey(RadioControlCodec.RadioKey.SIDE2))
        assertContentEquals(byteArrayOf(2, 2), RadioControlCodec.encodeKey(RadioControlCodec.RadioKey.VM))
        assertContentEquals(byteArrayOf(3, 2), RadioControlCodec.encodeKey(RadioControlCodec.RadioKey.SLOT))
        assertContentEquals(byteArrayOf(0x81.toByte(), 0xFF.toByte()), RadioControlCodec.encodeKnob(-1))
        assertContentEquals(byteArrayOf(0x81.toByte(), 20), RadioControlCodec.encodeKnob(99)) // clamped
    }

    @Test
    fun `humanizeStatus explains BAD_ARG BUSY NOT_AUTHORISED clearly`() {
        assertTrue(RadioControlCodec.humanizeStatus(Status.BAD_ARG).contains("BAD_ARG"))
        assertTrue(RadioControlCodec.humanizeStatus(Status.BUSY).contains("zajęte"))
        assertTrue(RadioControlCodec.humanizeStatus(Status.NOT_AUTHORISED).contains("PIN"))
        assertTrue(RadioControlCodec.humanizeStatus(Status.REFUSED, "PTT").startsWith("PTT:"))
    }

    @Test
    fun `repeater offset calculator returns IARU Region 1 shifts`() {
        val vhf = RfTools.suggestRepeaterShift(145_675_000L)
        assertEquals(Duplex.MINUS, vhf.duplex)
        assertEquals(145_075_000L, vhf.txHz)

        val uhf = RfTools.suggestRepeaterShift(438_875_000L)
        assertEquals(Duplex.MINUS, uhf.duplex)
        assertEquals(431_275_000L, uhf.txHz)

        val simplex = RfTools.suggestRepeaterShift(446_006_250L)
        assertEquals(Duplex.NONE, simplex.duplex)
    }

    @Test
    fun `CTCSS DCS tables and scanner filters work without hardcoded zones`() {
        assertEquals(50, RfTools.CTCSS_TENTHS.size)
        assertEquals(104, RfTools.COMMON_DCS_CODES.size)
        assertEquals(5, RfTools.buildScanFrequencies(145_500_000L, 145_600_000L, 25_000L).size)
        assertTrue(RfTools.buildScanFrequencies(145_600_000L, 145_500_000L, 25_000L).isEmpty())

        val chs = listOf(
            ChannelRecord(1, "DDZ-1", 145_500_000L, zoneIds = setOf(1)),
            ChannelRecord(2, "DDZ-SKIP", 145_525_000L, zoneIds = setOf(1), scanSkip = true),
            ChannelRecord(3, "DSW-1", 438_875_000L, zoneIds = setOf(2)),
        )
        assertEquals(listOf(1), RfTools.filterFavoriteChannels(chs, zoneId = 1, excludeScanSkip = true).map { it.index })
        assertEquals(listOf(3), RfTools.filterFavoriteChannels(chs, query = "438.8").map { it.index })
    }

    @Test
    fun `BLE link health grades RSSI and error counts`() {
        assertEquals(RfTools.LinkGrade.DOSKONALA, RfTools.BleLinkHealth(-60, 10, 10, 0, 0, 0).grade)
        assertEquals(RfTools.LinkGrade.DOBRA, RfTools.BleLinkHealth(-75, 10, 10, 1, 0, 0).grade)
        assertEquals(RfTools.LinkGrade.SLABA, RfTools.BleLinkHealth(-84, 10, 10, 0, 0, 0).grade)
        assertEquals(RfTools.LinkGrade.KRYTYCZNA, RfTools.BleLinkHealth(-95, 10, 10, 0, 0, 0).grade)
    }

    @Test
    fun `MockTransport contract test for keypad knob quiet and PTT refusal`() = runTest {
        val seenKeys = mutableListOf<Int>()
        var quietSeen = -1
        var pttRefused = true

        coroutineScope {
            val transport = MockTransport(responder = { raw ->
                val f = decodeReq(raw)
                when (f.type) {
                    Link.Msg.HELLO -> codec.encode(Link.Msg.HELLO or Link.ANSWER, f.seq, byteArrayOf(0, 1, 0))
                    Link.Msg.KEY -> {
                        val code = f.payload[0].toInt() and 0xFF
                        seenKeys.add(code)
                        if (code == 0x80 && f.payload[1].toInt() == 1 && pttRefused) {
                            codec.encode(Link.Msg.KEY or Link.ANSWER, f.seq, byteArrayOf(Status.INVALID.code.toByte()) + "band locked".encodeToByteArray())
                        } else {
                            codec.encode(Link.Msg.KEY or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                        }
                    }
                    Link.Msg.TUNE -> {
                        if (f.payload[1].toInt() == RadioControlCodec.TuneOp.QUIET) {
                            quietSeen = f.payload[2].toInt() and 0xFF
                        }
                        codec.encode(Link.Msg.TUNE or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    }
                    else -> null
                }
            })
            val session = FerriteSession(transport, this, SessionConfig(defaultTimeoutMs = 200), codec)
            session.start()
            transport.connect()
            session.hello("test", wantLz = false)
            val ctrl = RadioControlClient(session)

            ctrl.pressKey(RadioControlCodec.RadioKey.MENU)
            ctrl.pressKey(RadioControlCodec.RadioKey.SIDE1)
            ctrl.turnKnob(2)
            ctrl.setSlotQuiet(0, 1)
            assertEquals(1, quietSeen)

            val ex = assertFailsWith<FerriteException> { ctrl.pttOn(0) }
            assertTrue(ex.message!!.contains("band locked"))

            pttRefused = false
            ctrl.pttOn(0)
            ctrl.pttAlive()
            ctrl.pttOff()
            assertEquals(listOf(6, 0, 0x81, 0x80, 0x80, 0x80, 0x80), seenKeys)

            session.close()
        }
    }
}
