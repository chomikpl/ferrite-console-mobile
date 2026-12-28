package com.rt950pro.protocol

/** CRC-16/CCITT-FALSE (poly 0x1021, init 0xFFFF), little-endian on wire. Matches Ferrite link.rs. */
object Crc16 {
    fun of(data: ByteArray, off: Int = 0, len: Int = data.size - off): Int {
        var crc = 0xFFFF
        for (i in off until off + len) {
            crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x1021) else (crc shl 1)
                crc = crc and 0xFFFF
            }
        }
        return crc and 0xFFFF
    }
}
