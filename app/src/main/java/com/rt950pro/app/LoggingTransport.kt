package com.rt950pro.app

import com.rt950pro.protocol.FrameCodec
import com.rt950pro.protocol.Link
import com.rt950pro.transport.RadioTransport
import com.rt950pro.transport.TransportCaps
import com.rt950pro.transport.TransportEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach

enum class LogTag { TX, RX, BLE, SYS, ERR }

data class RawLogEntry(
    val id: Long,
    val timestamp: String,
    val tag: LogTag,
    val message: String,
)

fun ByteArray.toHexString(): String =
    joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

/** Wraps any [RadioTransport] to emit RAW TX/RX hex and link events to the diagnostics log. */
class LoggingTransport(
    private val delegate: RadioTransport,
    private val onLog: (LogTag, String) -> Unit,
    private val onBytesTx: ((Int) -> Unit)? = null,
    private val onBytesRx: ((Int) -> Unit)? = null,
    private val onError: (() -> Unit)? = null,
) : RadioTransport {
    override val caps: TransportCaps get() = delegate.caps
    override val negotiatedMtu: Int get() = delegate.negotiatedMtu
    override val currentRate: Int get() = delegate.currentRate
    override val highPriorityActive: Boolean get() = delegate.highPriorityActive

    override val incoming: Flow<TransportEvent> = delegate.incoming.onEach { ev ->
        when (ev) {
            is TransportEvent.Bytes -> {
                onBytesRx?.invoke(ev.data.size)
                onLog(LogTag.RX, "${ev.data.size} B: ${ev.data.toHexString()}")
            }
            is TransportEvent.Connected -> onLog(LogTag.BLE, "Event: Connected (re-initializing HELLO session)")
            is TransportEvent.Closed -> onLog(LogTag.BLE, "Event: Closed (${ev.reason})")
        }
    }

    override suspend fun setHighPriority(enabled: Boolean): Boolean {
        val ok = delegate.setHighPriority(enabled)
        onLog(LogTag.BLE, "setHighPriority($enabled) -> ${if (ok) "OK" else "UNSUPPORTED"}")
        return ok
    }

    override suspend fun connect() {
        onLog(LogTag.SYS, "connect() start [ble=${caps.isBle}, mtuHint=${caps.mtuHint}]")
        try {
            delegate.connect()
            onLog(LogTag.SYS, "connect() OK")
        } catch (t: Throwable) {
            onError?.invoke()
            throw t
        }
    }

    override suspend fun write(bytes: ByteArray) {
        onBytesTx?.invoke(bytes.size)
        onLog(LogTag.TX, "${bytes.size} B: ${describeTx(bytes)}")
        try {
            delegate.write(bytes)
        } catch (t: Throwable) {
            onError?.invoke()
            throw t
        }
    }

    /** Never log the AUTH payload: it is the radio PIN in ASCII, and logs can be exported. */
    private fun describeTx(bytes: ByteArray): String {
        val frame = FrameCodec().decode(bytes.copyOf((bytes.size - 1).coerceAtLeast(0))).getOrNull()
        return when {
            frame == null -> "[unparsed, not logged]"
            frame.type == Link.Msg.AUTH -> "[AUTH, PIN redacted]"
            else -> bytes.toHexString()
        }
    }

    override suspend fun setBaud(rate: Int): Boolean {
        val ok = delegate.setBaud(rate)
        onLog(LogTag.BLE, "setBaud($rate) -> ${if (ok) "OK" else "FAIL/BLOCKED"}")
        return ok
    }

    override suspend fun close() {
        onLog(LogTag.SYS, "close()")
        delegate.close()
    }
}
