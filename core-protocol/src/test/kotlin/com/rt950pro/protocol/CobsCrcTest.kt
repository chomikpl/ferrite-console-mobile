package com.rt950pro.protocol

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CobsCrcTest {
    @Test
    fun `crc16 ccitt false known vector`() {
        // Common CCITT-FALSE check value for "123456789" is 0x29B1.
        assertEquals(0x29B1, Crc16.of("123456789".encodeToByteArray()))
    }

    @Test
    fun `cobs vectors match ferrite`() {
        assertContentEquals(hex("01"), Cobs.encode(byteArrayOf()))
        assertContentEquals(hex("0101"), Cobs.encode(byteArrayOf(0x00)))
        assertContentEquals(hex("04010203"), Cobs.encode(byteArrayOf(0x01, 0x02, 0x03)))
        assertNull(Cobs.decode(hex("0001"))) // malformed
    }

    @Test
    fun `cobs round trip`() {
        val cases = listOf(
            byteArrayOf(),
            byteArrayOf(0),
            byteArrayOf(1, 2, 3),
            ByteArray(254) { 0x7 },
            ByteArray(255) { 0x5 },
            byteArrayOf(0, 0, 1, 0, 2, 3, 0),
        )
        for (c in cases) {
            val enc = Cobs.encode(c)
            val dec = Cobs.decode(enc)
            assertContentEquals(c, dec)
        }
    }

    private fun hex(s: String): ByteArray = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
