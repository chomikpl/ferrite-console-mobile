package com.rt950pro.repo

import com.rt950pro.protocol.Frame
import com.rt950pro.protocol.FrameCodec
import com.rt950pro.protocol.Link
import com.rt950pro.protocol.Status
import com.rt950pro.session.FerriteSession
import com.rt950pro.session.SessionConfig
import com.rt950pro.session.SessionState
import com.rt950pro.transport.mock.MockTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RadioRepositoryTest {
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

    private fun parseWriteMany(payload: ByteArray): Pair<Int, List<Pair<Int, ByteArray>>> {
        val what = payload[0].toInt() and 0xFF
        var pos = 1
        val items = mutableListOf<Pair<Int, ByteArray>>()
        while (pos < payload.size) {
            val wireIdx = readU16Le(payload, pos)
            val len = payload[pos + 2].toInt() and 0xFF
            pos += 3
            items.add(wireIdx to payload.copyOfRange(pos, pos + len))
            pos += len
        }
        return what to items
    }

    private suspend fun withReadyRepo(
        config: SessionConfig = SessionConfig(defaultTimeoutMs = 150, busyBackoffMs = 5, maxRetries = 2),
        isBle: Boolean = true,
        handler: (Frame) -> ByteArray?,
        block: suspend (RadioRepository, FerriteSession) -> Unit,
    ) = coroutineScope {
        val transport = MockTransport(responder = { raw ->
            val f = decodeReq(raw)
            if (f.type == Link.Msg.HELLO) {
                val ver = "0.9.15".encodeToByteArray()
                val hello = byteArrayOf(0, 1, 240.toByte(), 1, ver.size.toByte()) + ver +
                    byteArrayOf(0x01, Link.Caps.LINE_CMDS.toByte(), 3, 3, 42, 0, 0, 0)
                codec.encode(Link.Msg.HELLO or Link.ANSWER, f.seq, hello)
            } else {
                handler(f)
            }
        })
        val session = FerriteSession(transport, this, config, codec)
        session.start()
        transport.connect()
        try {
            val h = session.hello("test", wantLz = false)
            assertEquals(SessionState.READY, session.state)
            assertEquals(3, h.layoutOwn)
            assertEquals(3, h.layoutFound)
            assertEquals("0.9.15", h.version)
            val repo = RadioRepository(
                session = session,
                isBle = isBle,
                readTimeoutMs = 150,
                writeTimeoutMs = 150,
                helloInfoProvider = { h },
            )
            block(repo, session)
        } finally {
            session.close()
        }
    }

    private fun sampleChannels(count: Int): List<ChannelRecord> = (1..count).map { i ->
        ChannelRecord(
            index = i,
            name = "CH-$i",
            rxHz = 145_000_000L + i * 25_000L,
            duplex = if (i % 2 == 0) Duplex.MINUS else Duplex.NONE,
            offsetHz = if (i % 2 == 0) 600_000L else 0L,
            power = if (i % 3 == 0) PowerLevel.LOW else PowerLevel.HIGH,
            modulation = Modulation.FM,
            rxTone = if (i % 2 == 0) SquelchTone.Ctcss(885) else SquelchTone.None,
            txTone = if (i % 2 == 0) SquelchTone.Ctcss(885) else SquelchTone.None,
            zoneIds = setOf(1),
        ).normalized()
    }

    @Test
    fun `channel wire record is exact 41 bytes matching Nothing Phone 4a probe len=47`() {
        val ch = ChannelRecord(
            index = 1,
            name = "SR6DDZ",
            rxHz = 145_675_000L,
            duplex = Duplex.MINUS,
            offsetHz = 600_000L,
            power = PowerLevel.HIGH,
            modulation = Modulation.FM,
            rxTone = SquelchTone.Ctcss(885),
            txTone = SquelchTone.Dcs(23, inverted = true),
            zoneIds = setOf(2),
            scanSkip = true,
        ).normalized()
        val encoded = RadioWireCodec.encodeChannel(ch)
        assertEquals(41, encoded.size)
        // status(1) + nextIndex(2) + idx(2) + len(1) + record(41) == 47
        val singleFrame = encodeReadManyOk(0, 1, 4000, mapOf(0 to encoded))
        assertEquals(47, singleFrame.size)

        val decoded = RadioWireCodec.decodeChannel(0, encoded)
        assertEquals(1, decoded.index)
        assertEquals("SR6DDZ", decoded.name)
        assertEquals(145_675_000L, decoded.rxHz)
        assertEquals(145_075_000L, decoded.txHz)
        assertEquals(Duplex.MINUS, decoded.duplex)
        assertEquals(600_000L, decoded.offsetHz)
        assertEquals(PowerLevel.HIGH, decoded.power)
        assertEquals(Modulation.FM, decoded.modulation)
        assertEquals(SquelchTone.Ctcss(885), decoded.rxTone)
        assertEquals(SquelchTone.Dcs(23, inverted = true), decoded.txTone)
        assertEquals(setOf(2), decoded.zoneIds)
        assertTrue(decoded.scanSkip)
    }

    @Test
    fun `writeAndVerify uses Ferrite BEGIN(u16) WRITE_MANY(no count) END() and READ_MANY5`() = runTest {
        val ops = mutableListOf<String>()
        val storedCh = linkedMapOf<Int, ByteArray>()
        val storedZ = linkedMapOf<Int, ByteArray>()

        val channels = sampleChannels(7) // 7 * 44 + 1 = 309 -> forces 2 WRITE_MANY frames (max 5/frame)
        val zones = listOf(ZoneRecord(1, "DDZ"))

        withReadyRepo(
            handler = { f ->
                when (f.type) {
                    Link.Msg.BEGIN -> {
                        assertEquals(2, f.payload.size)
                        assertEquals(8, readU16Le(f.payload, 0)) // 1 zone + 7 channels
                        ops.add("BEGIN")
                        codec.encode(Link.Msg.BEGIN or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    }
                    Link.Msg.WRITE_MANY -> {
                        assertTrue(f.payload.size <= Link.MAX_PAYLOAD)
                        val (what, entries) = parseWriteMany(f.payload)
                        ops.add(if (what == Link.What.CHANNEL) "WRITE_MANY_CH" else "WRITE_MANY_Z")
                        entries.forEach { (idx, data) ->
                            if (what == Link.What.CHANNEL) storedCh[idx] = data else storedZ[idx] = data
                        }
                        codec.encode(Link.Msg.WRITE_MANY or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte(), entries.size.toByte()))
                    }
                    Link.Msg.END -> {
                        assertEquals(0, f.payload.size)
                        ops.add("END")
                        codec.encode(Link.Msg.END or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    }
                    Link.Msg.READ_MANY -> {
                        assertEquals(5, f.payload.size, "READ_MANY must be 5 bytes (<BHH)")
                        val what = f.payload[0].toInt() and 0xFF
                        val first = readU16Le(f.payload, 1)
                        val count = readU16Le(f.payload, 3)
                        ops.add(if (what == Link.What.CHANNEL) "READ_MANY5_CH" else "READ_MANY5_Z")
                        val src = if (what == Link.What.CHANNEL) storedCh else storedZ
                        val total = if (what == Link.What.CHANNEL) 4000 else storedZ.size
                        codec.encode(Link.Msg.READ_MANY or Link.ANSWER, f.seq, encodeReadManyOk(first, count, total, src))
                    }
                    else -> null
                }
            },
        ) { repo, _ ->
            val result = repo.writeAndVerify(channels, zones, verifyAfterWrite = true)
            assertTrue(result.ok, "Error: ${result.errorMessage}, diffs: ${result.verifyReport?.diffs}")
            assertTrue(result.committed)
            assertFalse(result.rolledBack)
            assertEquals(7, result.writtenChannels)
            assertEquals(1, result.writtenZones)
            assertTrue(result.verifyReport!!.isOk)

            assertEquals("BEGIN", ops.first())
            val endIdx = ops.indexOf("END")
            assertEquals("WRITE_MANY_Z", ops[1])
            assertEquals(2, ops.subList(1, endIdx).count { it == "WRITE_MANY_CH" })
            assertTrue(ops.subList(endIdx + 1, ops.size).all { it.startsWith("READ_MANY5_") })
        }
    }

    @Test
    fun `readChannels uses USED bitmap pagination and READ_MANY5`() = runTest {
        val ch1 = ChannelRecord(1, "DDZ-1", 145_500_000L, zoneIds = setOf(1)).normalized()
        val ch2000 = ChannelRecord(2000, "DSW-HIGH", 438_875_000L, zoneIds = setOf(2)).normalized()
        val storedCh = linkedMapOf(
            0 to RadioWireCodec.encodeChannel(ch1),
            1999 to RadioWireCodec.encodeChannel(ch2000),
        )
        var usedFrames = 0
        var firstUsedLen = 0

        withReadyRepo(
            handler = { f ->
                when (f.type) {
                    Link.Msg.USED -> {
                        usedFrames++
                        val first = readU16Le(f.payload, 1)
                        val ans = encodeUsedOk(4000, first, storedCh)
                        if (usedFrames == 1) firstUsedLen = ans.size
                        codec.encode(Link.Msg.USED or Link.ANSWER, f.seq, ans)
                    }
                    Link.Msg.READ_MANY -> {
                        assertEquals(5, f.payload.size)
                        val first = readU16Le(f.payload, 1)
                        val count = readU16Le(f.payload, 3)
                        codec.encode(Link.Msg.READ_MANY or Link.ANSWER, f.seq, encodeReadManyOk(first, count, 4000, storedCh))
                    }
                    else -> null
                }
            },
        ) { repo, _ ->
            val got = repo.readChannels()
            assertEquals(3, usedFrames) // 0, 1880, 3760
            assertEquals(240, firstUsedLen) // matches real hardware probe USED(CH) -> len=240
            assertEquals(listOf(1, 2000), got.map { it.index })
            assertEquals(setOf(1), got[0].zoneIds)
            assertEquals(setOf(2), got[1].zoneIds)
        }
    }

    @Test
    fun `write timeout does NOT blind retry and calls END()`() = runTest {
        var writeManyCalls = 0
        var endCalled = false

        withReadyRepo(
            config = SessionConfig(defaultTimeoutMs = 50, maxRetries = 3),
            handler = { f ->
                when (f.type) {
                    Link.Msg.BEGIN -> codec.encode(Link.Msg.BEGIN or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    Link.Msg.WRITE_MANY -> {
                        writeManyCalls++
                        null
                    }
                    Link.Msg.END -> {
                        endCalled = true
                        codec.encode(Link.Msg.END or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    }
                    else -> null
                }
            },
        ) { repo, _ ->
            val res = repo.writeAndVerify(sampleChannels(2), emptyList(), verifyAfterWrite = true)
            assertFalse(res.ok)
            assertFalse(res.committed)
            assertTrue(res.rolledBack)
            assertEquals(1, writeManyCalls)
            assertTrue(endCalled)
        }
    }

    @Test
    fun `read-back verify detects mismatch and retryMismatched writes only bad record`() = runTest {
        val storedCh = linkedMapOf<Int, ByteArray>()
        val writtenWireIndices = mutableListOf<Int>()
        var corruptCh2 = true

        val channels = listOf(
            ChannelRecord(1, "DDZ-1", 145_500_000L, power = PowerLevel.HIGH).normalized(),
            ChannelRecord(2, "DDZ-2", 145_675_000L, duplex = Duplex.MINUS, offsetHz = 600_000L, power = PowerLevel.HIGH, rxTone = SquelchTone.Ctcss(885)).normalized(),
            ChannelRecord(3, "DSW-1", 439_225_000L, duplex = Duplex.MINUS, offsetHz = 7_600_000L, power = PowerLevel.MID).normalized(),
        )

        withReadyRepo(
            handler = { f ->
                when (f.type) {
                    Link.Msg.BEGIN -> codec.encode(Link.Msg.BEGIN or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    Link.Msg.WRITE_MANY -> {
                        val (_, entries) = parseWriteMany(f.payload)
                        entries.forEach { (wireIdx, data) ->
                            writtenWireIndices.add(wireIdx)
                            storedCh[wireIdx] = if (wireIdx == 1 && corruptCh2) {
                                val dec = RadioWireCodec.decodeChannel(wireIdx, data)
                                RadioWireCodec.encodeChannel(dec.copy(power = PowerLevel.LOW))
                            } else {
                                data
                            }
                        }
                        codec.encode(Link.Msg.WRITE_MANY or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte(), entries.size.toByte()))
                    }
                    Link.Msg.END -> codec.encode(Link.Msg.END or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
                    Link.Msg.READ_MANY -> {
                        val first = readU16Le(f.payload, 1)
                        val count = readU16Le(f.payload, 3)
                        codec.encode(Link.Msg.READ_MANY or Link.ANSWER, f.seq, encodeReadManyOk(first, count, 4000, storedCh))
                    }
                    else -> null
                }
            },
        ) { repo, _ ->
            val first = repo.writeAndVerify(channels, emptyList(), verifyAfterWrite = true)
            assertFalse(first.ok)
            val report = assertNotNull(first.verifyReport)
            assertEquals(setOf(2), report.mismatchedChannelIndices)
            assertEquals("power", report.diffs.single().mismatches.single().field)

            writtenWireIndices.clear()
            corruptCh2 = false
            val retry = repo.retryMismatched(channels, emptyList(), report)
            assertTrue(retry.ok)
            assertEquals(listOf(1), writtenWireIndices) // wire index 1 == UI channel #2
        }
    }

    @Test
    fun `readChannels shrinks batch on BAD_ARG`() = runTest {
        val counts = mutableListOf<Int>()
        val storedCh = linkedMapOf(
            0 to RadioWireCodec.encodeChannel(ChannelRecord(1, "DDZ-1", 145_500_000L)),
            1 to RadioWireCodec.encodeChannel(ChannelRecord(2, "DSW-1", 438_875_000L)),
        )
        withReadyRepo(
            handler = { f ->
                if (f.type == Link.Msg.READ_MANY) {
                    val first = readU16Le(f.payload, 1)
                    val count = readU16Le(f.payload, 3)
                    counts.add(count)
                    if (count > 1) {
                        codec.encode(Link.Msg.READ_MANY or Link.ANSWER, f.seq, byteArrayOf(Status.BAD_ARG.code.toByte()))
                    } else {
                        codec.encode(Link.Msg.READ_MANY or Link.ANSWER, f.seq, encodeReadManyOk(first, count, 4000, storedCh))
                    }
                } else null
            },
        ) { repo, _ ->
            val got = repo.readChannels(startWireIndex = 0, maxCount = 4, useUsedBitmap = false)
            assertEquals(listOf(1, 2), got.map { it.index })
            assertEquals(listOf(4, 2, 1, 1, 1, 1), counts)
        }
    }

    @Test
    fun `BLE guards explicitly block AUDIO and STOCK_RESTORE`() = runTest {
        withReadyRepo(isBle = true, handler = { null }) { repo, _ ->
            assertFailsWith<UnsupportedOverBleException> { repo.requestAudioOverBt() }
            assertFailsWith<UnsupportedOverBleException> { repo.requestStockRestoreOverBt() }
        }
    }
}
