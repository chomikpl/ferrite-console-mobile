package com.rt950pro.repo

import com.rt950pro.protocol.Frame
import com.rt950pro.protocol.FrameCodec
import com.rt950pro.protocol.Link
import com.rt950pro.protocol.Status
import com.rt950pro.session.FerriteSession
import com.rt950pro.session.SessionConfig
import com.rt950pro.transport.RadioTransport
import com.rt950pro.transport.TransportCaps
import com.rt950pro.transport.TransportEvent
import com.rt950pro.transport.mock.MockTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RebuildVerificationTest {
    private val codec = FrameCodec()

    private fun decodeReq(wire: ByteArray): Frame =
        codec.decode(wire.copyOfRange(0, wire.size - 1)).getOrThrow()

    private fun readU16Le(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun writeU16Le(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }

    private fun encodeUsedOk(total: Int, first: Int, map: Map<Int, ByteArray>): ByteArray {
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
        return out.toByteArray()
    }

    private fun encodeReadManyOk(first: Int, count: Int, total: Int, map: Map<Int, ByteArray>): ByteArray {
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
        return arr
    }

    @Test
    fun `CHIRP CSV auto-detects and imports without dropping rows`() {
        val chirp = """
            Location,Name,Frequency,Duplex,Offset,Tone,rToneFreq,cToneFreq,DtcsCode,DtcsPolarity,RxDtcsCode,CrossMode,Mode,TStep,Skip,Power,Comment
            0,SR6DDZ,145.6750,-,0.6000,TSQL,88.5,88.5,023,NN,023,Tone->Tone,FM,12.5,,5.0W,Repeater
            1,PMR-1,446.00625,,0.0000,,88.5,88.5,023,NN,023,Tone->Tone,NFM,12.5,S,0.5W,PMR
            2,DCS-CH,439.2250,-,7.6000,DTCS,88.5,88.5,114,RN,114,Tone->Tone,NFM,12.5,,2.5W,Inverted TX
        """.trimIndent()
        assertTrue(CodeplugIo.isChirpCsv(chirp))
        val res = CodeplugIo.importCsv(chirp)
        assertTrue(res.errors.isEmpty(), "CHIRP errors: ${res.errors}")
        assertEquals(3, res.codeplug.channels.size)

        val ch1 = res.codeplug.channels[0]
        assertEquals(1, ch1.index)
        assertEquals(Duplex.MINUS, ch1.duplex)
        assertEquals(SquelchTone.Ctcss(885), ch1.rxTone)
        assertEquals(PowerLevel.HIGH, ch1.power)

        val ch2 = res.codeplug.channels[1]
        assertTrue(ch2.scanSkip)
        assertEquals(Modulation.NFM, ch2.modulation)
        assertEquals(PowerLevel.LOW, ch2.power)

        val ch3 = res.codeplug.channels[2]
        assertEquals(SquelchTone.Dcs(114, inverted = true), ch3.txTone)
        assertEquals(SquelchTone.Dcs(114, inverted = false), ch3.rxTone)
    }

    @Test
    fun `JSON round-trip preserves step, squelch, busyLockout, reverse, rawFlags, and tonesByte`() {
        val ch = ChannelRecord(
            index = 12,
            name = "FULL-META",
            rxHz = 145_700_000L,
            duplex = Duplex.SPLIT,
            txHz = 145_100_000L,
            step = 11,
            squelch = 4,
            busyLockout = true,
            reverse = true,
            rawFlags = 0x25,
            tonesByte = 0x0A,
        ).normalized()
        val json = CodeplugIo.exportJson(RadioCodeplug(listOf(ch), listOf(ZoneRecord(1, "Zone 1"))))
        val back = CodeplugIo.importJson(json)
        assertTrue(back.errors.isEmpty())
        val got = back.codeplug.channels.single()
        assertEquals(11, got.step)
        assertEquals(4, got.squelch)
        assertTrue(got.busyLockout)
        assertTrue(got.reverse)
        assertEquals(0x25, got.rawFlags)
        assertEquals(0x0A, got.tonesByte)
        assertEquals(Duplex.SPLIT, got.duplex)
        assertEquals(145_100_000L, got.txHz)
    }

    @Test
    fun `mergeCodeplugs handles OVERWRITE, SKIP, and KEEP_BOTH cleanly`() {
        val existing = RadioCodeplug(listOf(ChannelRecord(1, "OLD", 145_500_000L)), listOf(ZoneRecord(1, "Zone 1")))
        val incoming = RadioCodeplug(
            listOf(
                ChannelRecord(1, "NEW", 145_600_000L),
                ChannelRecord(2, "SECOND", 433_500_000L),
            ),
            listOf(ZoneRecord(1, "Zone 1")),
        )

        val ov = CodeplugIo.mergeCodeplugs(existing, incoming, ImportConflictStrategy.OVERWRITE)
        assertEquals(2, ov.codeplug.channels.size)
        assertEquals("NEW", ov.codeplug.channels.first { it.index == 1 }.name)
        assertEquals(1, ov.overwritten)
        assertEquals(1, ov.added)

        val sk = CodeplugIo.mergeCodeplugs(existing, incoming, ImportConflictStrategy.SKIP)
        assertEquals(2, sk.codeplug.channels.size)
        assertEquals("OLD", sk.codeplug.channels.first { it.index == 1 }.name)
        assertEquals(1, sk.skipped)

        val kb = CodeplugIo.mergeCodeplugs(existing, incoming, ImportConflictStrategy.KEEP_BOTH)
        assertEquals(3, kb.codeplug.channels.size)
        assertEquals(1, kb.renumbered)
    }

    @Test
    fun `readChannels reads 500 channels with telemetry, zero gaps, strict order, and exceeds 15 ch per sec in protocol layer`() = runTest {
        val stored = linkedMapOf<Int, ByteArray>()
        for (i in 0 until 500) {
            val ch = ChannelRecord(
                index = i + 1,
                name = "CH-${i + 1}",
                rxHz = 144_000_000L + (i % 160) * 12_500L,
                zoneIds = setOf(if (i < 250) 1 else 2),
            ).normalized()
            stored[i] = RadioWireCodec.encodeChannel(ch)
        }
        val progressEvents = mutableListOf<TransactionProgress>()
        coroutineScope {
            val transport = MockTransport(responder = { raw ->
                val f = decodeReq(raw)
                when (f.type) {
                    Link.Msg.HELLO -> {
                        val ver = "0.9.15".encodeToByteArray()
                        val h = byteArrayOf(0, 1, 240.toByte(), 1, ver.size.toByte()) + ver + byteArrayOf(1, 4, 3, 3, 1, 0, 0, 0)
                        codec.encode(Link.Msg.HELLO or Link.ANSWER, f.seq, h)
                    }
                    Link.Msg.USED -> codec.encode(Link.Msg.USED or Link.ANSWER, f.seq, encodeUsedOk(4000, readU16Le(f.payload, 1), stored))
                    Link.Msg.READ_MANY -> codec.encode(
                        Link.Msg.READ_MANY or Link.ANSWER,
                        f.seq,
                        encodeReadManyOk(readU16Le(f.payload, 1), readU16Le(f.payload, 3), 4000, stored),
                    )
                    else -> null
                }
            })
            val session = FerriteSession(transport, this, SessionConfig(defaultTimeoutMs = 500), codec)
            session.start()
            transport.connect()
            session.hello("bench", wantLz = false)
            val repo = RadioRepository(session, isBle = true, readTimeoutMs = 500)
            val got = repo.readChannels { p -> progressEvents.add(p) }
            val stats = assertNotNull(repo.lastReadStats)
            session.close()

            assertEquals(500, got.size)
            assertEquals((1..500).toList(), got.map { it.index })
            assertEquals(500, stats.succeededCount)
            assertEquals(0, stats.failedCount)
            assertEquals(0, stats.errorCount)
            assertTrue(stats.avgChPerSec >= 15.0, "Expected >= 15 ch/s in software pipeline, got ${stats.avgChPerSec}")
            assertTrue(progressEvents.any { it.telemetry != null && it.telemetry!!.processed == 500 })
        }
    }

    @Test
    fun `writeAndVerify reports partial failure when appliedCount is less than sent`() = runTest {
        val channels = (1..3).map { ChannelRecord(it, "C$it", 145_500_000L + it * 12_500L).normalized() }
        coroutineScope {
            val transport = MockTransport(responder = { raw ->
                val f = decodeReq(raw)
                when (f.type) {
                    Link.Msg.HELLO -> {
                        val ver = "0.9.15".encodeToByteArray()
                        val h = byteArrayOf(0, 1, 240.toByte(), 1, ver.size.toByte()) + ver + byteArrayOf(1, 4, 3, 3, 1, 0, 0, 0)
                        codec.encode(Link.Msg.HELLO or Link.ANSWER, f.seq, h)
                    }
                    Link.Msg.BEGIN -> codec.encode(Link.Msg.BEGIN or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    Link.Msg.WRITE_MANY -> codec.encode(Link.Msg.WRITE_MANY or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte(), 1)) // only 1 of 3 applied!
                    Link.Msg.END -> codec.encode(Link.Msg.END or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    else -> null
                }
            })
            val session = FerriteSession(transport, this, SessionConfig(defaultTimeoutMs = 200), codec)
            session.start()
            transport.connect()
            session.hello("test", wantLz = false)
            val repo = RadioRepository(session, isBle = true, writeTimeoutMs = 200)
            val res = repo.writeAndVerify(channels, emptyList(), verifyAfterWrite = false)
            session.close()

            assertFalse(res.ok, "Partial write must NOT report ok=true")
            assertEquals(1, res.writtenChannels)
            assertEquals(2, res.failedChannels)
            assertNotNull(res.stats)
        }
    }

    @Test
    fun `negotiateBaud sends BAUD frame before transport switch and rolls back on failure`() = runTest {
        val events = mutableListOf<String>()
        var failTransportSwitch = true

        val channel = kotlinx.coroutines.channels.Channel<TransportEvent>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val fakeTransport = object : RadioTransport {
            override val caps = TransportCaps(canSetBaud = true, isBle = true)
            override val incoming: Flow<TransportEvent> = kotlinx.coroutines.flow.flow {
                for (ev in channel) emit(ev)
            }
            override suspend fun connect() { channel.trySend(TransportEvent.Connected) }
            override suspend fun write(bytes: ByteArray) {
                val f = decodeReq(bytes)
                if (f.type == Link.Msg.BAUD) {
                    val rate = (f.payload[0].toInt() and 0xFF) or
                        ((f.payload[1].toInt() and 0xFF) shl 8) or
                        ((f.payload[2].toInt() and 0xFF) shl 16) or
                        ((f.payload[3].toInt() and 0xFF) shl 24)
                    events.add("BAUD:$rate")
                    channel.trySend(TransportEvent.Bytes(codec.encode(Link.Msg.BAUD or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))))
                }
            }
            override suspend fun setBaud(rate: Int): Boolean {
                events.add("SWITCH:$rate")
                return !failTransportSwitch
            }
            override suspend fun close() { channel.close() }
        }

        coroutineScope {
            val session = FerriteSession(fakeTransport, this, SessionConfig(defaultTimeoutMs = 300), codec)
            session.start()
            fakeTransport.connect()
            val failed = session.negotiateBaud(Link.BT_BAUD_FAST)
            assertFalse(failed)
            assertEquals(listOf("BAUD:115200", "SWITCH:115200", "BAUD:9600"), events)

            events.clear()
            failTransportSwitch = false
            val ok = session.negotiateBaud(Link.BT_BAUD_FAST)
            assertTrue(ok)
            assertEquals(listOf("BAUD:115200", "SWITCH:115200"), events)
            session.close()
        }
    }

    @Test
    fun `writeAndVerify and readCodeplug handle 1000 channels and 100 zones with zero truncation`() = runTest {
        val storedCh = linkedMapOf<Int, ByteArray>()
        val storedZ = linkedMapOf<Int, ByteArray>()
        val zones = (1..100).map { z -> ZoneRecord(id = z, name = "ZONE-$z") }
        val channels = (1..1000).map { i ->
            val zId = ((i - 1) / 10) + 1
            ChannelRecord(
                index = i,
                name = "CH-$i",
                rxHz = 144_000_000L + (i % 160) * 12_500L,
                duplex = if (i % 10 == 0) Duplex.MINUS else Duplex.NONE,
                offsetHz = if (i % 10 == 0) 600_000L else 0L,
                power = PowerLevel.entries[i % 3],
                modulation = if (i % 2 == 0) Modulation.FM else Modulation.NFM,
                zoneIds = setOf(zId),
            ).normalized()
        }

        coroutineScope {
            val transport = MockTransport(responder = { raw ->
                val f = decodeReq(raw)
                when (f.type) {
                    Link.Msg.HELLO -> {
                        val ver = "0.9.19".encodeToByteArray()
                        val h = byteArrayOf(0, 1, 240.toByte(), 1, ver.size.toByte()) + ver + byteArrayOf(1, 4, 3, 3, 1, 0, 0, 0)
                        codec.encode(Link.Msg.HELLO or Link.ANSWER, f.seq, h)
                    }
                    Link.Msg.BEGIN -> {
                        assertEquals(1100, readU16Le(f.payload, 0))
                        codec.encode(Link.Msg.BEGIN or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    }
                    Link.Msg.WRITE_MANY -> {
                        assertTrue(f.payload.size <= Link.MAX_PAYLOAD)
                        val what = f.payload[0].toInt() and 0xFF
                        val dst = if (what == Link.What.CHANNEL) storedCh else storedZ
                        var pos = 1
                        var applied = 0
                        while (pos < f.payload.size) {
                            val wireIdx = readU16Le(f.payload, pos)
                            val len = f.payload[pos + 2].toInt() and 0xFF
                            pos += 3
                            dst[wireIdx] = f.payload.copyOfRange(pos, pos + len)
                            pos += len
                            applied++
                        }
                        codec.encode(Link.Msg.WRITE_MANY or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte(), applied.toByte()))
                    }
                    Link.Msg.END -> codec.encode(Link.Msg.END or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    Link.Msg.USED -> {
                        val what = f.payload[0].toInt() and 0xFF
                        val src = if (what == Link.What.CHANNEL) storedCh else storedZ
                        val total = if (what == Link.What.CHANNEL) RadioWireCodec.MAX_CHANNELS else RadioWireCodec.MAX_ZONES
                        codec.encode(Link.Msg.USED or Link.ANSWER, f.seq, encodeUsedOk(total, readU16Le(f.payload, 1), src))
                    }
                    Link.Msg.READ_MANY -> {
                        val what = f.payload[0].toInt() and 0xFF
                        val src = if (what == Link.What.CHANNEL) storedCh else storedZ
                        val total = if (what == Link.What.CHANNEL) RadioWireCodec.MAX_CHANNELS else RadioWireCodec.MAX_ZONES
                        codec.encode(
                            Link.Msg.READ_MANY or Link.ANSWER,
                            f.seq,
                            encodeReadManyOk(readU16Le(f.payload, 1), readU16Le(f.payload, 3), total, src),
                        )
                    }
                    else -> null
                }
            })
            val session = FerriteSession(transport, this, SessionConfig(defaultTimeoutMs = 2_000), codec)
            session.start()
            transport.connect()
            session.hello("scale1000", wantLz = false)
            val repo = RadioRepository(session, isBle = true, readTimeoutMs = 2_000, writeTimeoutMs = 2_000)

            val writeRes = repo.writeAndVerify(channels, zones, verifyAfterWrite = true)
            assertTrue(writeRes.ok, "Write failed: ${writeRes.errorMessage}")
            assertEquals(1000, writeRes.writtenChannels)
            assertEquals(100, writeRes.writtenZones)
            assertEquals(0, writeRes.failedChannels)
            assertTrue(assertNotNull(writeRes.verifyReport).isOk)
            assertEquals(1100, writeRes.verifyReport!!.matched)

            val readCp = repo.readCodeplug()
            session.close()

            assertEquals(1000, readCp.channels.size)
            assertEquals(100, readCp.zones.size)
            assertEquals((1..1000).toList(), readCp.channels.map { it.index })
            assertEquals((1..100).toList(), readCp.zones.map { it.id })
            assertTrue(readCp.zones.all { it.channelIndices.size == 10 })
        }
    }

    @Test
    fun `regional band plans cover PL EU, US, UK, and DE`() {
        val regions = BandProfiles.REGIONAL_PLANS.map { it.region }.toSet()
        assertTrue(regions.any { it.contains("PL / EU") })
        assertTrue(regions.any { it.contains("US") })
        assertTrue(regions.any { it.contains("UK") })
        assertTrue(regions.any { it.contains("DE") })
    }

    @Test
    fun `ChannelValidator catches invalid channel 79 fields before radio write`() {
        val badDcs = ChannelRecord(79, "BAD-DCS", 145_500_000L, rxTone = SquelchTone.Dcs(28, inverted = false))
        val badFreq = ChannelRecord(79, "BAD-RX", 50_000L)
        val badStep = ChannelRecord(79, "BAD-STEP", 145_500_000L, step = 99)
        val badSq = ChannelRecord(79, "BAD-SQ", 145_500_000L, squelch = 42)
        val badMinus = ChannelRecord(79, "BAD-TX", 145_000_000L, duplex = Duplex.MINUS, offsetHz = 145_000_000L)

        val r1 = ChannelValidator.validateForWrite(listOf(badDcs), emptyList())
        assertFalse(r1.isValid)
        assertTrue(r1.errors.any { it.index == 79 && it.field == "rxTone" && it.message.contains("non-octal") })

        val r2 = ChannelValidator.validateForWrite(listOf(badFreq), emptyList())
        assertFalse(r2.isValid)
        assertTrue(r2.errors.any { it.index == 79 && it.field == "rxHz" })

        val r3 = ChannelValidator.validateForWrite(listOf(badStep), emptyList())
        assertFalse(r3.isValid)
        assertTrue(r3.errors.any { it.index == 79 && it.field == "step" })

        val r4 = ChannelValidator.validateForWrite(listOf(badSq), emptyList())
        assertFalse(r4.isValid)
        assertTrue(r4.errors.any { it.index == 79 && it.field == "squelch" })

        val r5 = ChannelValidator.validateForWrite(listOf(badMinus), emptyList())
        assertFalse(r5.isValid)
        assertTrue(r5.errors.any { it.index == 79 && it.field == "txHz" })
    }

    @Test
    fun `writeAndVerify aborts before BEGIN when pre-write validation fails on channel 79`() = runTest {
        var beginSent = false
        val channels = (1..80).map { i ->
            if (i == 79) ChannelRecord(79, "CH-79", 145_500_000L, rxTone = SquelchTone.Dcs(29))
            else ChannelRecord(i, "CH-$i", 145_500_000L + i * 12_500L)
        }
        coroutineScope {
            val transport = MockTransport(responder = { raw ->
                val f = decodeReq(raw)
                when (f.type) {
                    Link.Msg.HELLO -> {
                        val ver = "0.9.19".encodeToByteArray()
                        val h = byteArrayOf(0, 1, 240.toByte(), 1, ver.size.toByte()) + ver + byteArrayOf(1, 4, 3, 3, 1, 0, 0, 0)
                        codec.encode(Link.Msg.HELLO or Link.ANSWER, f.seq, h)
                    }
                    Link.Msg.BEGIN -> {
                        beginSent = true
                        codec.encode(Link.Msg.BEGIN or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    }
                    else -> null
                }
            })
            val session = FerriteSession(transport, this, SessionConfig(defaultTimeoutMs = 300), codec)
            session.start()
            transport.connect()
            session.hello("val79", wantLz = false)
            val repo = RadioRepository(session, isBle = true, writeTimeoutMs = 300)
            val res = repo.writeAndVerify(channels, emptyList(), verifyAfterWrite = false)
            session.close()

            assertFalse(beginSent, "BEGIN must not be sent when pre-write validation fails")
            assertFalse(res.ok)
            assertFalse(res.committed)
            assertTrue(res.errorMessage!!.contains("79"))
            assertTrue(res.errorMessage!!.contains("rxTone"))
        }
    }

    @Test
    fun `writeAndVerify preserves radio INVALID detail text and batch channel indices`() = runTest {
        var endSent = false
        val channels = (76..80).map { i -> ChannelRecord(i, "CH-$i", 145_500_000L + i * 12_500L).normalized() }
        coroutineScope {
            val transport = MockTransport(responder = { raw ->
                val f = decodeReq(raw)
                when (f.type) {
                    Link.Msg.HELLO -> {
                        val ver = "0.9.19".encodeToByteArray()
                        val h = byteArrayOf(0, 1, 240.toByte(), 1, ver.size.toByte()) + ver + byteArrayOf(1, 4, 3, 3, 1, 0, 0, 0)
                        codec.encode(Link.Msg.HELLO or Link.ANSWER, f.seq, h)
                    }
                    Link.Msg.BEGIN -> codec.encode(Link.Msg.BEGIN or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    Link.Msg.WRITE_MANY -> {
                        val reason = "bad ch79".encodeToByteArray()
                        codec.encode(Link.Msg.WRITE_MANY or Link.ANSWER, f.seq, byteArrayOf(Status.INVALID.code.toByte()) + reason)
                    }
                    Link.Msg.END -> {
                        endSent = true
                        codec.encode(Link.Msg.END or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    }
                    else -> null
                }
            })
            val session = FerriteSession(transport, this, SessionConfig(defaultTimeoutMs = 300), codec)
            session.start()
            transport.connect()
            session.hello("inv79", wantLz = false)
            val repo = RadioRepository(session, isBle = true, writeTimeoutMs = 300)
            val res = repo.writeAndVerify(channels, emptyList(), verifyAfterWrite = false)
            session.close()

            assertFalse(res.ok)
            assertFalse(res.committed)
            assertTrue(endSent, "END must be sent to close write session after INVALID")
            assertTrue(res.rolledBack)
            val msg = assertNotNull(res.errorMessage)
            assertTrue(msg.contains("INVALID"), "Expected INVALID in: $msg")
            assertTrue(msg.contains("#79"), "Expected #79 in: $msg")
            assertTrue(msg.contains("bad ch79"), "Expected radio detail text in: $msg")
        }
    }

    @Test
    fun `writeAndVerify and readCodeplug handle real-device 423 channels and 15 zones`() = runTest {
        val storedCh = linkedMapOf<Int, ByteArray>()
        val storedZ = linkedMapOf<Int, ByteArray>()
        val zones = (1..15).map { z -> ZoneRecord(id = z, name = "ZONE-$z") }
        val channels = (1..423).map { i ->
            val zId = ((i - 1) / 30) + 1
            ChannelRecord(
                index = i,
                name = "CH-$i",
                rxHz = 144_000_000L + (i % 160) * 12_500L,
                duplex = if (i % 7 == 0) Duplex.MINUS else Duplex.NONE,
                offsetHz = if (i % 7 == 0) 600_000L else 0L,
                power = PowerLevel.entries[i % 3],
                modulation = if (i % 2 == 0) Modulation.FM else Modulation.NFM,
                rxTone = if (i == 79) SquelchTone.Dcs(23, inverted = false) else SquelchTone.None,
                zoneIds = setOf(zId.coerceAtMost(15)),
            ).normalized()
        }

        coroutineScope {
            val transport = MockTransport(responder = { raw ->
                val f = decodeReq(raw)
                when (f.type) {
                    Link.Msg.HELLO -> {
                        val ver = "0.9.19".encodeToByteArray()
                        val h = byteArrayOf(0, 1, 240.toByte(), 1, ver.size.toByte()) + ver + byteArrayOf(1, 4, 3, 3, 1, 0, 0, 0)
                        codec.encode(Link.Msg.HELLO or Link.ANSWER, f.seq, h)
                    }
                    Link.Msg.BEGIN -> codec.encode(Link.Msg.BEGIN or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    Link.Msg.WRITE_MANY -> {
                        val what = f.payload[0].toInt() and 0xFF
                        val dst = if (what == Link.What.CHANNEL) storedCh else storedZ
                        var pos = 1
                        var applied = 0
                        while (pos < f.payload.size) {
                            val wireIdx = readU16Le(f.payload, pos)
                            val len = f.payload[pos + 2].toInt() and 0xFF
                            pos += 3
                            dst[wireIdx] = f.payload.copyOfRange(pos, pos + len)
                            pos += len
                            applied++
                        }
                        codec.encode(Link.Msg.WRITE_MANY or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte(), applied.toByte()))
                    }
                    Link.Msg.END -> codec.encode(Link.Msg.END or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    Link.Msg.USED -> {
                        val what = f.payload[0].toInt() and 0xFF
                        val src = if (what == Link.What.CHANNEL) storedCh else storedZ
                        val total = if (what == Link.What.CHANNEL) RadioWireCodec.MAX_CHANNELS else RadioWireCodec.MAX_ZONES
                        codec.encode(Link.Msg.USED or Link.ANSWER, f.seq, encodeUsedOk(total, readU16Le(f.payload, 1), src))
                    }
                    Link.Msg.READ_MANY -> {
                        val what = f.payload[0].toInt() and 0xFF
                        val src = if (what == Link.What.CHANNEL) storedCh else storedZ
                        val total = if (what == Link.What.CHANNEL) RadioWireCodec.MAX_CHANNELS else RadioWireCodec.MAX_ZONES
                        codec.encode(
                            Link.Msg.READ_MANY or Link.ANSWER,
                            f.seq,
                            encodeReadManyOk(readU16Le(f.payload, 1), readU16Le(f.payload, 3), total, src),
                        )
                    }
                    else -> null
                }
            })
            val session = FerriteSession(transport, this, SessionConfig(defaultTimeoutMs = 2_000), codec)
            session.start()
            transport.connect()
            session.hello("dev423", wantLz = false)
            val repo = RadioRepository(session, isBle = true, readTimeoutMs = 2_000, writeTimeoutMs = 2_000)

            val w = repo.writeAndVerify(channels, zones, verifyAfterWrite = true)
            assertTrue(w.ok, "423ch write failed: ${w.errorMessage}")
            assertEquals(423, w.writtenChannels)
            assertEquals(15, w.writtenZones)
            assertEquals(438, assertNotNull(w.verifyReport).matched)

            val readBack = repo.readCodeplug()
            session.close()
            assertEquals(423, readBack.channels.size)
            assertEquals(15, readBack.zones.size)
            assertEquals(SquelchTone.Dcs(23, inverted = false), readBack.channels.first { it.index == 79 }.rxTone)
        }
    }

    @Test
    fun `RadioWireCodec round-trips USB, LSB, CW, WFM, NAM and validator enforces HF 18 MHz rule`() {
        val hfUsb = ChannelRecord(393, "20M PH1", 14_200_000L, modulation = Modulation.USB)
        val hfLsb = ChannelRecord(394, "40M PH1", 7_100_000L, modulation = Modulation.LSB)
        val hfCw = ChannelRecord(395, "40M CW", 7_020_000L, modulation = Modulation.CW)
        val hfAm = ChannelRecord(396, "RWM 14.9", 14_996_000L, modulation = Modulation.AM)
        val wfm = ChannelRecord(397, "FM BCAST", 98_500_000L, modulation = Modulation.WFM)
        val nam = ChannelRecord(398, "AIR NAM", 121_800_000L, modulation = Modulation.NAM)

        for (ch in listOf(hfUsb, hfLsb, hfCw, hfAm, wfm, nam)) {
            val decoded = RadioWireCodec.decodeChannel(ch.index - 1, RadioWireCodec.encodeChannel(ch))
            assertEquals(ch.modulation, decoded.modulation, "Mode mismatch for ${ch.name}")
        }

        val validReport = ChannelValidator.validateForWrite(listOf(hfUsb, hfLsb, hfCw, hfAm, wfm, nam), emptyList())
        assertTrue(validReport.isValid, "Expected HF SSB/CW/AM to be valid: ${validReport.summary()}")

        val badHfFm = ChannelRecord(393, "BAD 20M FM", 14_200_000L, modulation = Modulation.FM)
        val badReport = ChannelValidator.validateForWrite(listOf(badHfFm), emptyList())
        assertFalse(badReport.isValid)
        assertTrue(badReport.errors.any { it.index == 393 && it.field == "modulation" && it.message.contains("18 MHz") })

        val ok10mFm = ChannelRecord(418, "10M FM", 29_600_000L, modulation = Modulation.FM)
        assertTrue(ChannelValidator.validateForWrite(listOf(ok10mFm), emptyList()).isValid)
    }
}
