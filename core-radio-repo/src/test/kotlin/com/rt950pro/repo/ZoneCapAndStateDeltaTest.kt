package com.rt950pro.repo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ZoneCapAndStateDeltaTest {
    @Test
    fun `ZoneCap splits over-256 zone matching Ferrite zonecap rs`() {
        val channels = (1..300).map { i ->
            ChannelRecord(
                index = i,
                name = "CH-$i",
                rxHz = 145_000_000L + (i % 40) * 12_500L,
                zoneIds = setOf(1),
            ).normalized()
        }
        val cp = RadioCodeplug(channels, listOf(ZoneRecord(1, "Repeaters")))
        val over = ZoneCap.findOverCapZones(cp)
        assertEquals(1, over.size)
        assertEquals(300, over.single().count)

        val split = ZoneCap.splitFullZones(cp)
        assertTrue(ZoneCap.findOverCapZones(split.codeplug).isEmpty())
        assertEquals(1, split.createdZones)
        assertEquals(0, split.unzonedChannels)
        assertEquals(256, split.codeplug.zones.first { it.id == 1 }.channelIndices.size)
        val part2 = split.codeplug.zones.first { it.id == 2 }
        assertEquals("Repeaters 2", part2.name)
        assertEquals(44, part2.channelIndices.size)
    }

    @Test
    fun `ZoneCap detects duplicate RX frequencies and truncates part names to 16 chars`() {
        assertEquals("Exactly 16 cha 2", ZoneCap.partName("Exactly 16 chars", 2))
        val chs = listOf(
            ChannelRecord(1, "A", 145_500_000L),
            ChannelRecord(2, "B", 145_675_000L),
            ChannelRecord(3, "C", 145_500_000L),
        )
        val dups = ZoneCap.findDuplicateFrequencies(chs)
        assertEquals(1, dups.size)
        assertEquals(listOf(1, 3), dups.single().channelIndices)
    }

    @Test
    fun `mergeStateDelta applies partial slot update and rejects missing baseline`() {
        val base = RadioStateSnapshot(
            activeSlot = 0,
            flags = 0,
            batteryPct = 80,
            batteryMv = 7800,
            gpsState = 2,
            satsCount = 7,
            latDeg = 50.72,
            lonDeg = 16.65,
            slots = listOf(
                SlotStateInfo(0, 0, 0, 0, 145_500_000L, 0, 2, null, "VHF"),
                SlotStateInfo(1, 0, 1, 0, 438_875_000L, 1, 1, null, "UHF"),
                SlotStateInfo(2, 16, null, null, 144_800_000L, 1, 2, null, "APRS"),
            ),
        )
        val raw = RadioControlCodec.encodeState(base)

        // Slot B only (bit 1 -> mask 0x04 because bit0=radio, bit1=slot0, bit2=slot1)
        val slotB = raw.copyOfRange(
            RadioControlCodec.STATE_RADIO_LEN + RadioControlCodec.STATE_SLOT_LEN,
            RadioControlCodec.STATE_RADIO_LEN + 2 * RadioControlCodec.STATE_SLOT_LEN,
        )
        slotB[0] = (slotB[0].toInt() or 4).toByte() // OPEN flag
        slotB[11] = (-90).toByte() // -90 dBm LE
        slotB[12] = 0xFF.toByte()

        val deltaBody = byteArrayOf(0x04) + slotB
        assertNull(RadioControlCodec.mergeStateDelta(null, deltaBody))

        val merged = assertNotNull(RadioControlCodec.mergeStateDelta(raw, deltaBody))
        val decoded = RadioControlCodec.decodeState(merged)
        assertTrue(decoded.slots[1].isOpen)
        assertEquals(-90, decoded.slots[1].signalDbm)
        assertEquals("VHF", decoded.slots[0].name)
    }
}
