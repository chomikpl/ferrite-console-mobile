package com.rt950pro.aprs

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
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AprsCodecAndGeoTest {
    private val codec = FrameCodec()

    private fun decodeReq(wire: ByteArray): Frame =
        codec.decode(wire.copyOfRange(0, wire.size - 1)).getOrThrow()

    @Test
    fun `heard station wire round trip preserves pos course alt symbol and comment`() {
        val orig = HeardStation(
            call = "SR6DDZ",
            symKind = 1,
            symTable = '/',
            symCode = '#',
            agoSeconds = 125,
            timesHeard = 4,
            lat = 50.7289,
            lon = 16.6512,
            courseDeg = 180,
            speedKmh = 45,
            altM = 310,
            path = "WIDE1-1*",
            comment = "Dzierzoniow digi",
        )
        val encoded = byteArrayOf(1) + AprsWireCodec.encodeHeardStation(orig, includeSymbol = true)
        val (total, list) = AprsWireCodec.decodeHeardAnswer(encoded)
        assertEquals(1, total)
        assertEquals(1, list.size)
        val got = list[0]
        assertEquals("SR6DDZ", got.call)
        assertEquals('#', got.symCode)
        assertEquals(125L, got.agoSeconds)
        assertEquals(4, got.timesHeard)
        assertEquals(50.7289, got.lat!!, 0.0002)
        assertEquals(16.6512, got.lon!!, 0.0002)
        assertEquals(180, got.courseDeg)
        assertEquals(45, got.speedKmh)
        assertEquals(310, got.altM)
        assertEquals("WIDE1-1*", got.path)
        assertEquals("Dzierzoniow digi", got.comment)
    }

    @Test
    fun `message wire round trip and validation`() {
        val m = AprsMessage(inbound = true, state = AprsMsgState.UNREAD, tries = 0, agoSeconds = 12, peer = "SP6ABC-7", text = "73 de Sowa!")
        val raw = byteArrayOf(1, 0) + AprsWireCodec.encodeMessage(m)
        val (total, list) = AprsWireCodec.decodeMsgsAnswer(raw)
        assertEquals(1, total)
        assertEquals(m, list.single())

        assertFailsWith<IllegalArgumentException> { AprsWireCodec.encodeMsgSend("BAD|CALL", "hi") }
        assertFailsWith<IllegalArgumentException> { AprsWireCodec.encodeMsgSend("SP6ABC", "bad~char") }
    }

    @Test
    fun `haversine distance bearing and maidenhead locator`() {
        // Dzierzoniow (50.7289, 16.6512) to Swidnica (50.8438, 16.4886) ~ 17.2 km
        val d = AprsGeo.distanceKm(50.7289, 16.6512, 50.8438, 16.4886)
        assertTrue(d in 15.0..19.5, "Unexpected distance: $d")
        val brg = AprsGeo.bearingDeg(50.7289, 16.6512, 50.8438, 16.4886)
        assertTrue(brg in 290.0..340.0, "Unexpected bearing: $brg")
        assertEquals("JO80hr", AprsGeo.maidenhead(50.7289, 16.6512))
    }

    @Test
    fun `phone pos encodes exact 15 byte payload`() {
        val p = AprsWireCodec.encodePhonePos(50.7289, 16.6512, altM = 280, accuracyM = 8, ageSec = 0, sendInBeacon = true)
        assertEquals(15, p.size)
        assertEquals(1, p[14].toInt())
    }

    @Test
    fun `AprsClient sends MSG_SEND BEACON PHONE_POS via session`() = runTest {
        var msgSent = false
        var beaconTriggered = false
        var phonePosReceived = false
        coroutineScope {
            val t = MockTransport(responder = { raw ->
                val f = decodeReq(raw)
                when (f.type) {
                    Link.Msg.HELLO -> codec.encode(Link.Msg.HELLO or Link.ANSWER, f.seq, byteArrayOf(0, 1, 0))
                    Link.Msg.MSG_SEND -> {
                        msgSent = true
                        codec.encode(Link.Msg.MSG_SEND or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte(), 1))
                    }
                    Link.Msg.BEACON -> {
                        beaconTriggered = true
                        codec.encode(Link.Msg.BEACON or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    }
                    Link.Msg.PHONE_POS -> {
                        assertEquals(15, f.payload.size)
                        phonePosReceived = true
                        codec.encode(Link.Msg.PHONE_POS or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    }
                    else -> null
                }
            })
            val s = FerriteSession(t, this, SessionConfig(defaultTimeoutMs = 200), codec)
            s.start()
            t.connect()
            s.hello("test", wantLz = false)
            val aprs = AprsClient(s)
            assertTrue(aprs.sendMessage("SP6XYZ-9", "Test BLE"))
            aprs.triggerBeacon()
            aprs.sendPhonePosition(50.7289, 16.6512, 280, 10, true)
            assertTrue(msgSent && beaconTriggered && phonePosReceived)
            s.close()
        }
    }
}
