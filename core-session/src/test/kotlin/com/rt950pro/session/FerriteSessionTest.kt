package com.rt950pro.session

import com.rt950pro.protocol.Frame
import com.rt950pro.protocol.FrameCodec
import com.rt950pro.protocol.Link
import com.rt950pro.protocol.Status
import com.rt950pro.transport.mock.MockTransport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@OptIn(ExperimentalCoroutinesApi::class)
class FerriteSessionTest {
    private val codec = FrameCodec()

    private fun fixture(name: String): ByteArray {
        val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("fixtures/link/$name")) { "missing fixture $name" }
        return stream.readBytes()
    }

    private fun decodeReq(wire: ByteArray): Frame =
        codec.decode(wire.copyOfRange(0, wire.size - 1)).getOrThrow()

    private suspend fun withSession(
        config: SessionConfig = SessionConfig(defaultTimeoutMs = 200),
        responder: (suspend (ByteArray) -> ByteArray?)? = null,
        block: suspend (FerriteSession, MockTransport) -> Unit,
    ) = coroutineScope {
        val transport = MockTransport(responder = responder)
        val session = FerriteSession(transport, this, config, codec)
        session.start()
        transport.connect()
        try {
            block(session, transport)
        } finally {
            session.close()
        }
    }

    @Test
    fun `hello ok sets ready`() = runTest {
        withSession(
            config = SessionConfig(defaultTimeoutMs = 200),
            responder = { req ->
                val f = decodeReq(req)
                codec.encode(Link.Msg.HELLO or Link.ANSWER, f.seq, byteArrayOf(0, 1, 2))
            },
        ) { session, transport ->
            val r = session.hello("apk")
            assertEquals(Status.OK, r.status)
            assertEquals(1, r.build)
            assertEquals(2, r.caps)
            assertEquals(SessionState.READY, session.state)
            assertEquals(1, transport.writes.size)
        }
    }

    @Test
    fun `hello not authorised sets needs auth`() = runTest {
        withSession(
            responder = { req ->
                val f = decodeReq(req)
                codec.encode(
                    Link.Msg.HELLO or Link.ANSWER,
                    f.seq,
                    byteArrayOf(Status.NOT_AUTHORISED.code.toByte(), 1, 0),
                )
            },
        ) { session, _ ->
            val r = session.hello("apk")
            assertEquals(Status.NOT_AUTHORISED, r.status)
            assertEquals(SessionState.NEEDS_AUTH, session.state)
        }
    }

    @Test
    fun `auth ok moves to ready`() = runTest {
        withSession(
            responder = { req ->
                val f = decodeReq(req)
                codec.encode(Link.Msg.AUTH or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
            },
        ) { session, _ ->
            val r = session.auth("1234")
            assertEquals(Status.OK, r.status)
            assertEquals(SessionState.READY, session.state)
        }
    }

    @Test
    fun `idempotent request retries on timeout`() = runTest {
        var count = 0
        withSession(
            config = SessionConfig(defaultTimeoutMs = 100, maxRetries = 1),
            responder = { req ->
                val f = decodeReq(req)
                count++
                if (count == 1) {
                    null
                } else {
                    codec.encode(Link.Msg.INFO or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte(), 9))
                }
            },
        ) { session, _ ->
            val ans = session.request(Link.Msg.INFO, idempotent = true, timeoutMs = 100)
            assertEquals(Status.OK, ans.status)
            assertEquals(2, count)
        }
    }

    @Test
    fun `non idempotent request does not retry on timeout`() = runTest {
        var count = 0
        withSession(
            config = SessionConfig(defaultTimeoutMs = 50, maxRetries = 3),
            responder = { req ->
                decodeReq(req)
                count++
                null
            },
        ) { session, _ ->
            assertFailsWith<LinkTimeoutException> {
                session.request(Link.Msg.WRITE, byteArrayOf(1, 2, 3), idempotent = false, timeoutMs = 50)
            }
            assertEquals(1, count)
        }
    }

    @Test
    fun `busy then ok retries for idempotent`() = runTest {
        var count = 0
        withSession(
            config = SessionConfig(defaultTimeoutMs = 200, busyBackoffMs = 10, maxRetries = 2),
            responder = { req ->
                val f = decodeReq(req)
                count++
                val st = if (count == 1) Status.BUSY else Status.OK
                codec.encode(Link.Msg.READ_MANY or Link.ANSWER, f.seq, byteArrayOf(st.code.toByte(), 0, 0))
            },
        ) { session, _ ->
            val ans = session.request(Link.Msg.READ_MANY, byteArrayOf(Link.What.CHANNEL.toByte()), idempotent = true)
            assertEquals(Status.OK, ans.status)
            assertEquals(2, count)
        }
    }

    @Test
    fun `event is demuxed and does not complete waiter`() = runTest {
        withSession(
            responder = { req ->
                val f = decodeReq(req)
                codec.encode(Link.Msg.EVENT, 7, byteArrayOf(Link.Event.STATE.toByte(), 1, 2, 3)) +
                    codec.encode(Link.Msg.INFO or Link.ANSWER, f.seq, byteArrayOf(Status.OK.code.toByte()))
            },
        ) { session, _ ->
            val collected = mutableListOf<Frame>()
            val collector = launch { session.events.collect { collected.add(it) } }
            yield() // subscribe before emitting

            val ans = session.request(Link.Msg.INFO, idempotent = true)
            yield() // let the event collector receive its frame
            assertEquals(Status.OK, ans.status)
            assertEquals(1, collected.size)
            assertEquals(Link.Msg.EVENT, collected[0].type)
            assertEquals(Link.Event.STATE, collected[0].payload[0].toInt() and 0xFF)
            collector.cancel()
        }
    }

    @Test
    fun `fixture transcript drives hello auth and read many`() = runTest {
        withSession(
            responder = { req ->
                val f = decodeReq(req)
                when (f.type) {
                    Link.Msg.HELLO -> fixture("hello_not_authorised.bin")
                    Link.Msg.AUTH -> fixture("auth_ok.bin")
                    Link.Msg.READ_MANY -> fixture("readmany_channel_resp.bin")
                    else -> null
                }
            },
        ) { session, transport ->
            val hello = session.hello("apk")
            assertEquals(Status.NOT_AUTHORISED, hello.status)
            assertEquals(SessionState.NEEDS_AUTH, session.state)

            assertEquals(Status.OK, session.auth("1234").status)
            assertEquals(SessionState.READY, session.state)

            val ans = session.request(
                Link.Msg.READ_MANY,
                byteArrayOf(Link.What.CHANNEL.toByte()),
                idempotent = false,
            )
            assertEquals(Status.OK, ans.status)
            assertContentEquals(byteArrayOf(0x02, 0x00, 0x01, 0x00, 0x01, 0xAA.toByte()), ans.rest)
            assertEquals(3, transport.writes.size)
        }
    }

    @Test
    fun `real hello answer parses pin lock and caps`() = runTest {
        var authorised = false
        withSession(
            responder = { req ->
                val f = decodeReq(req)
                val payload = buildRealHelloAnswer(authorised = authorised)
                codec.encode(Link.Msg.HELLO or Link.ANSWER, f.seq, payload)
            },
        ) { session, _ ->
            val locked = session.hello("apk")
            assertEquals(Status.OK, locked.status)
            assertEquals(1, locked.protocol)
            assertEquals(240, locked.maxPayload)
            assertEquals(false, locked.authorised)
            assertEquals("0.9.0", locked.version)
            assertEquals(0x81, locked.build)
            assertEquals(Link.Caps.LINE_CMDS, locked.caps)
            assertEquals(3, locked.layoutOwn)
            assertEquals(3, locked.layoutFound)
            assertEquals(1uL, locked.listsGen)
            assertEquals(SessionState.NEEDS_AUTH, session.state)

            authorised = true
            val unlocked = session.hello("apk")
            assertEquals(true, unlocked.authorised)
            assertEquals(SessionState.READY, session.state)
        }
    }

    private fun buildRealHelloAnswer(authorised: Boolean): ByteArray {
        val version = "0.9.0".encodeToByteArray()
        val out = mutableListOf<Byte>()
        out.add(0) // Status::Ok
        out.add(Link.PROTOCOL.toByte())
        out.add(Link.MAX_PAYLOAD.toByte())
        out.add(if (authorised) 1 else 0)
        out.add(version.size.toByte()) // length-prefixed o.text(), NO NUL terminator
        out.addAll(version.toList())
        out.add(0x81.toByte()) // build
        out.add(Link.Caps.LINE_CMDS.toByte()) // caps
        out.add(3) // layout own
        out.add(3) // layout found
        out.addAll(listOf(1, 0, 0, 0)) // lists generation (u32 LE)
        return out.toByteArray()
    }

    @Test
    fun `fixture hello request bytes are stable`() {
        val payload = byteArrayOf(1, 0, 0, 0, 0, 0, 0, 0, 0) + "apk".encodeToByteArray()
        val wire = codec.encode(Link.Msg.HELLO, 1, payload)
        assertContentEquals(fixture("hello_req.bin"), wire)
    }
}
