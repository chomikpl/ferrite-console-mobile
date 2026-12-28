package com.rt950pro.protocol

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FrameCodecTest {
    private val codec = FrameCodec()

    @Test
    fun `hello frame matches golden`() {
        val payload = byteArrayOf(1, 0, 0, 0, 0, 0, 0, 0, 0) + "apk".encodeToByteArray()
        val wire = codec.encode(Link.Msg.HELLO, 0x01, payload)
        assertContentEquals(hex("04010101010101010101010661706bd2ed00"), wire)
    }

    @Test
    fun `info answer decodes`() {
        val dec = codec.decode(hex("0382010852543935300482")) // without delim
        assertTrue(dec.isSuccess)
        val f = dec.getOrThrow()
        assertEquals(0x82, f.type)
        assertEquals(0x01, f.seq)
        assertEquals(Status.OK, f.status)
        assertEquals("RT950", f.rest.decodeToString())
    }

    @Test
    fun `bad crc rejected`() {
        val dec = codec.decode(hex("0302090364e7"))
        assertTrue(dec.isFailure)
    }

    @Test
    fun `round trip request and answer`() {
        val req = codec.encode(Link.Msg.READ, 7, byteArrayOf(Link.What.CHANNEL.toByte(), 12, 0, 0, 0, 64))
        val raw = req.copyOfRange(0, req.size - 1)
        val f = codec.decode(raw).getOrThrow()
        assertEquals(Link.Msg.READ, f.type)
        assertEquals(7, f.seq)
        assertEquals(6, f.payload.size)
        assertEquals(Link.What.CHANNEL, f.payload[0].toInt() and 0xFF)
    }

    @Test
    fun `stream decoder handles fragments and sync bytes`() {
        val p = byteArrayOf(1, 0, 0, 0, 0, 0, 0, 0, 0) + "apk".encodeToByteArray()
        val wire = codec.encode(Link.Msg.HELLO, 1, p)
        val noisy = byteArrayOf(0x00, 0x00) + wire.copyOfRange(0, 5) + wire.copyOfRange(5, wire.size) + byteArrayOf(0x00)
        val sd = FrameStreamDecoder(codec)
        val out = sd.feed(noisy)
        assertEquals(1, out.size)
        val ok = assertIs<DecodedFrame.Ok>(out[0])
        assertEquals(Link.Msg.HELLO, ok.frame.type)
    }

    @Test
    fun `stream decoder reports bad frame but resyncs`() {
        val good = codec.encode(Link.Msg.INFO, 2)
        val bad = hex("0302090364e700")
        val sd = FrameStreamDecoder(codec)
        val out = sd.feed(bad + good)
        assertEquals(2, out.size)
        assertIs<DecodedFrame.Bad>(out[0])
        val ok = assertIs<DecodedFrame.Ok>(out[1])
        assertEquals(Link.Msg.INFO, ok.frame.requestType)
    }

    private fun hex(s: String): ByteArray = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
