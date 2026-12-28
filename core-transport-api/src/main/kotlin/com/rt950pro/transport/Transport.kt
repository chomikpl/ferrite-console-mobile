package com.rt950pro.transport

import kotlinx.coroutines.flow.Flow

data class TransportCaps(
    val canSetBaud: Boolean = false,
    val isBle: Boolean = false,
    val isCable: Boolean = false,
    val mtuHint: Int = 20,
)

sealed interface TransportEvent {
    data class Bytes(val data: ByteArray) : TransportEvent
    data class Closed(val reason: String) : TransportEvent
    /** GATT link (re)established; the session must start over with HELLO. */
    data object Connected : TransportEvent
}

/** Byte-stream transport (BLE GATT / mock). Implementations must be thread-safe for write(). */
interface RadioTransport {
    val caps: TransportCaps
    val incoming: Flow<TransportEvent>
    val negotiatedMtu: Int get() = 23
    val currentRate: Int get() = 9_600
    val highPriorityActive: Boolean get() = false

    suspend fun connect()
    suspend fun write(bytes: ByteArray)
    suspend fun setBaud(rate: Int): Boolean = false
    suspend fun setHighPriority(enabled: Boolean): Boolean = false
    suspend fun close()
}
