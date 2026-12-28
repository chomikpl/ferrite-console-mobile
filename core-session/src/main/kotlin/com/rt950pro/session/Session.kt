package com.rt950pro.session

import com.rt950pro.protocol.DecodedFrame
import com.rt950pro.protocol.Frame
import com.rt950pro.protocol.FrameCodec
import com.rt950pro.protocol.FrameStreamDecoder
import com.rt950pro.protocol.Link
import com.rt950pro.protocol.Status
import com.rt950pro.protocol.isAnswer
import com.rt950pro.transport.RadioTransport
import com.rt950pro.transport.TransportEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

enum class SessionState { IDLE, NEEDS_AUTH, READY, CLOSED }

data class SessionConfig(
    val defaultTimeoutMs: Long = 2_000,
    val busyBackoffMs: Long = 120,
    val pendingBackoffMs: Long = 120,
    val maxRetries: Int = 2, // retries after the first attempt, for idempotent ops only
)

class FerriteException(val status: Status, message: String = "radio status: ${status.name}") : Exception(message)
class NotAuthorisedException : Exception("radio requires PIN (AUTH)")
class LinkTimeoutException(message: String = "link timeout") : Exception(message)

data class HelloResult(
    val status: Status,
    val protocol: Int? = null,
    val maxPayload: Int? = null,
    /** false when the radio's PIN lock is on: AUTH must succeed before any other request (LINK-30). */
    val authorised: Boolean? = null,
    val version: String? = null,
    val build: Int? = null,
    val caps: Int = 0,
    val layoutOwn: Int? = null,
    val layoutFound: Int? = null,
    val listsGen: ULong? = null,
    /** Legacy/short-form hello name (only in synthetic fixtures). */
    val name: String? = null,
    val rawPayload: ByteArray = byteArrayOf(),
)

data class SessionMetrics(
    val requestCount: Long = 0L,
    val timeoutCount: Long = 0L,
    val badFrameCount: Long = 0L,
    val retryCount: Long = 0L,
    val lastRttMs: Double = 0.0,
    val minRttMs: Double = 0.0,
    val maxRttMs: Double = 0.0,
    val avgRttMs: Double = 0.0,
)

class FerriteSession(
    private val transport: RadioTransport,
    private val scope: CoroutineScope,
    private val config: SessionConfig = SessionConfig(),
    private val codec: FrameCodec = FrameCodec(),
) {
    private val mutex = Mutex()
    private val decoder = FrameStreamDecoder(codec)
    private var nextSeq: Int = 1
    private var readJob: Job? = null
    private val waiters = mutableMapOf<Int, CompletableDeferred<Frame>>() // key = request seq

    private val metricsLock = Any()
    private var reqCount = 0L
    private var timeoutCount = 0L
    private var badFrameCount = 0L
    private var retryCount = 0L
    private var rttSamples = 0L
    private var rttSumMs = 0.0
    private var lastRttMs = 0.0
    private var minRttMs = Double.MAX_VALUE
    private var maxRttMs = 0.0

    fun snapshotMetrics(): SessionMetrics = synchronized(metricsLock) {
        SessionMetrics(
            requestCount = reqCount,
            timeoutCount = timeoutCount,
            badFrameCount = badFrameCount,
            retryCount = retryCount,
            lastRttMs = lastRttMs,
            minRttMs = if (rttSamples > 0) minRttMs else 0.0,
            maxRttMs = maxRttMs,
            avgRttMs = if (rttSamples > 0) rttSumMs / rttSamples else 0.0,
        )
    }

    suspend fun setHighPriority(enabled: Boolean): Boolean = transport.setHighPriority(enabled)

    /**
     * Proper Ferrite v1 baud negotiation sequence (LINK-15.1):
     * 1. Send `Link.Msg.BAUD` (0x20) with `rate: u32 LE` to radio firmware first.
     * 2. If firmware returns OK, switch the underlying transport (e.g. FF31 unlock for 115200).
     * 3. If transport switch fails, fall back safely to 9600 bps.
     */
    suspend fun negotiateBaud(rate: Int): Boolean {
        if (rate !in Link.BT_RATES) return false
        val payload = byteArrayOf(
            (rate and 0xFF).toByte(),
            ((rate ushr 8) and 0xFF).toByte(),
            ((rate ushr 16) and 0xFF).toByte(),
            ((rate ushr 24) and 0xFF).toByte(),
        )
        val resp = request(Link.Msg.BAUD, payload, timeoutMs = config.defaultTimeoutMs, idempotent = false)
        if (resp.status != Status.OK) return false
        val switched = transport.setBaud(rate)
        if (!switched) {
            // Attempt to restore radio back to default safe rate if transport rejected switch
            if (rate != Link.BT_BAUD_DEFAULT) {
                val fallback = byteArrayOf(
                    (Link.BT_BAUD_DEFAULT and 0xFF).toByte(),
                    ((Link.BT_BAUD_DEFAULT ushr 8) and 0xFF).toByte(),
                    ((Link.BT_BAUD_DEFAULT ushr 16) and 0xFF).toByte(),
                    ((Link.BT_BAUD_DEFAULT ushr 24) and 0xFF).toByte(),
                )
                runCatching { request(Link.Msg.BAUD, fallback, timeoutMs = 1_000, idempotent = false) }
            }
            return false
        }
        kotlinx.coroutines.delay(50L)
        return true
    }

    private val _events = MutableSharedFlow<Frame>(extraBufferCapacity = 128)
    val events: SharedFlow<Frame> = _events.asSharedFlow()

    @Volatile
    var state: SessionState = SessionState.IDLE
        private set

    fun start() {
        if (readJob != null) return
        readJob = scope.launch {
            transport.incoming.collect { ev ->
                when (ev) {
                    is TransportEvent.Bytes -> handleBytes(ev.data)
                    is TransportEvent.Connected -> {
                        decoder.reset() // drop any half-received frame from the old link
                        state = SessionState.IDLE // GATT up: a fresh HELLO is required
                    }
                    is TransportEvent.Closed -> {
                        state = SessionState.CLOSED
                        failAll(LinkTimeoutException("transport closed: ${ev.reason}"))
                    }
                }
            }
        }
    }

    private suspend fun handleBytes(data: ByteArray) {
        val decoded = decoder.feed(data)
        for (d in decoded) {
            when (d) {
                is DecodedFrame.Ok -> route(d.frame)
                is DecodedFrame.Bad -> synchronized(metricsLock) { badFrameCount++ }
            }
        }
    }

    private suspend fun route(frame: Frame) {
        // Events are pushed by radio as type EVENT (0x51) without 0x80 answer bit.
        if (frame.type == Link.Msg.EVENT) {
            _events.emit(frame)
            return
        }
        if (frame.isAnswer) {
            val waiter = mutex.withLock { waiters.remove(frame.seq) }
            if (waiter != null && !waiter.isCompleted) {
                waiter.complete(frame)
            } else {
                // Unmatched answer (e.g. stale after timeout) -> ignore.
            }
        } else {
            // Unsolicited non-event request from radio is unexpected; ignore.
        }
    }

    suspend fun hello(clientName: String = "rt950pro-android", wantLz: Boolean = false): HelloResult {
        require(!wantLz) { "LZ (LINK-51) is TODO_FW_HOOK for MVP; use wantLz=false" }
        val nameBytes = clientName.encodeToByteArray().take(16).toByteArray()
        val payload = ByteArray(9 + nameBytes.size)
        payload[0] = Link.PROTOCOL.toByte()
        payload[1] = if (wantLz) 1 else 0
        // bytes 2..8 reserved = 0
        nameBytes.copyInto(payload, destinationOffset = 9)
        val f = request(Link.Msg.HELLO, payload, timeoutMs = config.defaultTimeoutMs, idempotent = true)
        val st = f.status ?: Status.BAD_FRAME
        val rest = f.rest
        // Real Ferrite HELLO answer (crates/ferrite-app/src/link.rs::hello):
        // [PROTOCOL=1, MAX_PAYLOAD=240, authorised(0/1), verLen(u8), version..., build(u8), caps(u8), layoutOwn(u8), layoutFound(u8), listsGen(u32 LE), ...]
        val isRealHello = rest.size >= 4 &&
            (rest[0].toInt() and 0xFF) == Link.PROTOCOL &&
            (rest[1].toInt() and 0xFF) == Link.MAX_PAYLOAD
        val result = if (isRealHello) {
            val authorised = rest[2].toInt() != 0
            val verLen = rest[3].toInt() and 0xFF
            val verStart = 4
            val verEnd = minOf(verStart + verLen, rest.size)
            val (version, p) = if (verStart + verLen <= rest.size && verLen in 1..32 &&
                rest.copyOfRange(verStart, verEnd).all { (it.toInt() and 0xFF) in 0x20..0x7E }
            ) {
                // Standard Ferrite length-prefixed version string (o.text())
                rest.copyOfRange(verStart, verEnd).decodeToString() to verEnd
            } else {
                // Legacy NUL-terminated fallback for older synthetic fixtures
                var q = 3
                while (q < rest.size && rest[q].toInt() != 0) q++
                rest.copyOfRange(3, minOf(q, rest.size)).decodeToString() to minOf(q + 1, rest.size)
            }
            val build = rest.getOrNull(p)?.toInt()?.and(0xFF)
            val caps = rest.getOrNull(p + 1)?.toInt()?.and(0xFF) ?: 0
            val layoutOwn = rest.getOrNull(p + 2)?.toInt()?.and(0xFF)
            val layoutFound = rest.getOrNull(p + 3)?.toInt()?.and(0xFF)
            val genAt = p + 4
            val listsGen = if (genAt + 4 <= rest.size) {
                var g = 0uL
                for (i in 0 until 4) g = g or ((rest[genAt + i].toULong() and 0xFFuL) shl (8 * i))
                g
            } else null
            HelloResult(
                status = st,
                protocol = Link.PROTOCOL,
                maxPayload = Link.MAX_PAYLOAD,
                authorised = authorised,
                version = version,
                build = build,
                caps = caps,
                layoutOwn = layoutOwn,
                layoutFound = layoutFound,
                listsGen = listsGen,
                rawPayload = f.payload.copyOf(),
            )
        } else {
            // Short synthetic answer used by the base fixture set: [build, caps, name...]
            HelloResult(
                status = st,
                build = rest.getOrNull(0)?.toInt()?.and(0xFF),
                caps = rest.getOrNull(1)?.toInt()?.and(0xFF) ?: 0,
                name = rest.drop(2).toByteArray().takeWhile { it.toInt() != 0 }.toByteArray().decodeToString(),
                rawPayload = f.payload.copyOf(),
            )
        }
        state = when {
            st == Status.NOT_AUTHORISED || result.authorised == false -> SessionState.NEEDS_AUTH
            st == Status.OK -> SessionState.READY
            else -> state
        }
        return result
    }

    suspend fun auth(pinAsciiDigits: String): Frame {
        val bytes = pinAsciiDigits.encodeToByteArray()
        require(bytes.size in 4..6 && bytes.all { it in '0'.code.toByte()..'9'.code.toByte() }) {
            "PIN must be 4-6 ASCII digits"
        }
        val f = request(Link.Msg.AUTH, bytes, timeoutMs = config.defaultTimeoutMs, idempotent = false)
        if (f.status == Status.OK) state = SessionState.READY
        return f
    }

    /**
     * Send request and await matching answer.
     * Retry policy: only when [idempotent] is true (safe reads). Never blind-retry writes.
     * Busy/Pending -> backoff then retry (idempotent only).
     */
    suspend fun request(
        type: Int,
        payload: ByteArray = FrameCodec.EMPTY,
        timeoutMs: Long = config.defaultTimeoutMs,
        idempotent: Boolean,
    ): Frame {
        val attempts = if (idempotent) (config.maxRetries + 1) else 1
        var lastErr: Throwable? = null
        repeat(attempts) { attempt ->
            try {
                val frame = requestOnce(type, payload, timeoutMs)
                val st = frame.status
                if (st == Status.BUSY || st == Status.PENDING) {
                    if (!idempotent || attempt == attempts - 1) return frame
                    synchronized(metricsLock) { retryCount++ }
                    val baseDelay = if (st == Status.BUSY) config.busyBackoffMs else config.pendingBackoffMs
                    kotlinx.coroutines.delay((baseDelay * (1L shl attempt.coerceAtMost(4))).coerceAtMost(2_000L))
                    lastErr = null
                    return@repeat
                }
                if (st == Status.NOT_AUTHORISED) state = SessionState.NEEDS_AUTH
                return frame
            } catch (t: LinkTimeoutException) {
                lastErr = t
                if (!idempotent || attempt == attempts - 1) throw t
                synchronized(metricsLock) { retryCount++ }
                kotlinx.coroutines.delay((config.busyBackoffMs * (1L shl attempt.coerceAtMost(4))).coerceAtMost(2_000L))
            }
        }
        throw lastErr ?: LinkTimeoutException()
    }

    private suspend fun requestOnce(type: Int, payload: ByteArray, timeoutMs: Long): Frame {
        val seq = mutex.withLock {
            val s = nextSeq
            nextSeq = (nextSeq + 1) and 0xFF
            if (nextSeq == 0) nextSeq = 1
            s
        }
        val deferred = CompletableDeferred<Frame>()
        mutex.withLock { waiters[seq] = deferred }
        val wire = codec.encode(type, seq, payload)
        val t0 = System.nanoTime()
        synchronized(metricsLock) { reqCount++ }
        try {
            transport.write(wire)
            val answer = withTimeout(timeoutMs) { deferred.await() }
            val rttMs = (System.nanoTime() - t0) / 1_000_000.0
            synchronized(metricsLock) {
                rttSamples++
                rttSumMs += rttMs
                lastRttMs = rttMs
                if (rttMs < minRttMs) minRttMs = rttMs
                if (rttMs > maxRttMs) maxRttMs = rttMs
            }
            return answer
        } catch (t: Throwable) {
            mutex.withLock { waiters.remove(seq) }
            if (t is kotlinx.coroutines.TimeoutCancellationException) {
                synchronized(metricsLock) { timeoutCount++ }
                throw LinkTimeoutException()
            }
            throw t
        }
    }

    suspend fun close() {
        state = SessionState.CLOSED
        readJob?.cancel()
        readJob = null
        decoder.reset()
        failAll(LinkTimeoutException("session closed"))
        runCatching { transport.close() }
    }

    private suspend fun failAll(err: Throwable) {
        val ws = mutex.withLock {
            val copy = waiters.values.toList()
            waiters.clear()
            copy
        }
        ws.forEach { if (!it.isCompleted) it.completeExceptionally(err) }
    }
}
