package com.rt950pro.transport.mock

import com.rt950pro.transport.RadioTransport
import com.rt950pro.transport.TransportCaps
import com.rt950pro.transport.TransportEvent
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Deterministic failures used by integration tests and the in-app mock mode. */
data class MockFaultPlan(
    val disconnectOnWrite: Int? = null,
    val timeoutOnWrite: Int? = null,
    val malformedOnWrite: Int? = null,
    val authenticationFailureOnWrite: Int? = null,
    val partialWriteBytes: Int? = null,
    val unsupportedCapabilities: Boolean = false,
)

/**
 * Deterministic mock transport for tests.
 * Uses an unlimited buffered channel so events emitted before the reader coroutine subscribes
 * (e.g. from connect() or an inline responder) are never lost.
 *
 * - emits [incomingScript] chunks after connect()
 * - records writes
 * - optional [responder] produces incoming bytes for each write (e.g. encoded answer frame)
 */
class MockTransport(
    override val caps: TransportCaps = TransportCaps(isBle = true, mtuHint = 20),
    private val incomingScript: List<ByteArray> = emptyList(),
    private val stepDelayMs: Long = 0,
    private val responder: (suspend (ByteArray) -> ByteArray?)? = null,
    private val faultPlan: MockFaultPlan = MockFaultPlan(),
) : RadioTransport {
    private val events = Channel<TransportEvent>(Channel.UNLIMITED)
    override val incoming: Flow<TransportEvent> = events.receiveAsFlow()

    private val mutex = Mutex()
    private val _writes = mutableListOf<ByteArray>()
    val writes: List<ByteArray> get() = _writes.toList()
    private var writeCount = 0

    val faultPlanUsed: MockFaultPlan get() = faultPlan

    @Volatile
    var connected: Boolean = false
        private set

    private fun offer(event: TransportEvent) {
        try {
            events.trySend(event)
        } catch (_: ClosedSendChannelException) {
            // transport already closed; drop late event
        }
    }

    override suspend fun connect() {
        if (faultPlan.unsupportedCapabilities) {
            connected = false
            offer(TransportEvent.Closed("mock: unsupported capabilities"))
            return
        }
        connected = true
        for (chunk in incomingScript) {
            if (stepDelayMs > 0) delay(stepDelayMs)
            offer(TransportEvent.Bytes(chunk.copyOf()))
        }
    }

    override suspend fun write(bytes: ByteArray) {
        writeCount++
        val copy = bytes.copyOf()
        mutex.withLock { _writes.add(copy) }
        if (faultPlan.disconnectOnWrite == writeCount) {
            connected = false
            offer(TransportEvent.Closed("mock: injected disconnect on write $writeCount"))
            return
        }
        if (faultPlan.timeoutOnWrite == writeCount) return
        if (faultPlan.authenticationFailureOnWrite == writeCount) {
            offer(TransportEvent.Bytes(byteArrayOf(0)))
            return
        }
        if (faultPlan.malformedOnWrite == writeCount) {
            offer(TransportEvent.Bytes(byteArrayOf(0x01, 0x02, 0x03)))
            return
        }
        val request = faultPlan.partialWriteBytes?.let { copy.copyOf(minOf(it, copy.size)) } ?: copy
        val resp = responder?.invoke(request)
        if (resp != null) offer(TransportEvent.Bytes(resp))
    }

    fun emitIncoming(bytes: ByteArray) = offer(TransportEvent.Bytes(bytes.copyOf()))

    fun emitClosed(reason: String = "closed") = offer(TransportEvent.Closed(reason))

    override suspend fun setBaud(rate: Int): Boolean = false

    override suspend fun close() {
        connected = false
        offer(TransportEvent.Closed("local close"))
        events.close()
    }
}
