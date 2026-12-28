package com.rt950pro.repo

import com.rt950pro.protocol.Link
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BandProfilesAndLargeScaleTest {
    @Test
    fun `500 channels round-trip CSV, JSON, and WRITE_MANY with zero truncation`() {
        val channels = (1..500).map { i ->
            ChannelRecord(
                index = i,
                name = "CH-$i",
                rxHz = 144_000_000L + (i % 160) * 12_500L,
                duplex = if (i % 5 == 0) Duplex.MINUS else Duplex.NONE,
                offsetHz = if (i % 5 == 0) 600_000L else 0L,
                power = PowerLevel.entries[i % 3],
                modulation = if (i % 2 == 0) Modulation.FM else Modulation.NFM,
                rxTone = if (i % 4 == 0) SquelchTone.Ctcss(885) else SquelchTone.None,
                txTone = if (i % 6 == 0) SquelchTone.Dcs(23, inverted = i % 12 == 0) else SquelchTone.None,
                zoneIds = setOf(if (i <= 250) 1 else 2),
            ).normalized()
        }
        val cp = RadioCodeplug(
            channels = channels,
            zones = listOf(ZoneRecord(1, "Zone 1"), ZoneRecord(2, "Zone 2")),
        )
        assertTrue(ZoneCap.findOverCapZones(cp).isEmpty(), "250 per zone fits 256 cap")

        val csv = CodeplugIo.exportCsv(cp)
        val csvIn = CodeplugIo.importCsv(csv)
        assertTrue(csvIn.errors.isEmpty(), "CSV errors: ${csvIn.errors}")
        assertEquals(500, csvIn.codeplug.channels.size)

        val json = CodeplugIo.exportJson(cp)
        val jsonIn = CodeplugIo.importJson(json)
        assertTrue(jsonIn.errors.isEmpty(), "JSON errors: ${jsonIn.errors}")
        assertEquals(500, jsonIn.codeplug.channels.size)

        val batches = RadioWireCodec.packWriteMany(
            what = Link.What.CHANNEL,
            entries = channels.map { (it.index - 1) to RadioWireCodec.encodeChannel(it) },
        )
        assertTrue(batches.all { it.size <= Link.MAX_PAYLOAD })
        val totalPacked = batches.sumOf { (it.size - 1) / (3 + RadioWireCodec.CHANNEL_WIRE_LEN) }
        assertEquals(500, totalPacked)
    }

    @Test
    fun `band profiles separate HF and CB bands from modulation modes and flag RX-only`() {
        val hf = assertNotNull(BandProfiles.detectBand(7_100_000L))
        assertEquals("HF_SW", hf.id)
        assertTrue(hf.rxOnly)

        val air = assertNotNull(BandProfiles.detectBand(118_500_000L))
        assertEquals("AIRBAND", air.id)
        assertTrue(air.rxOnly)
        assertEquals(setOf(Modulation.AM), air.allowedModulations)

        val vhf = assertNotNull(BandProfiles.detectBand(145_500_000L))
        assertEquals("VHF_2M", vhf.id)
        assertFalse(vhf.rxOnly)

        val pmr = assertNotNull(BandProfiles.detectBand(446_006_250L))
        assertEquals("PMR446", pmr.id)
        assertFalse(pmr.rxOnly)
    }

    @Test
    fun `channel comparison highlights differing fields`() {
        val a = ChannelRecord(1, "VHF-1", 145_500_000L, power = PowerLevel.HIGH, rxTone = SquelchTone.Ctcss(885))
        val b = ChannelRecord(2, "VHF-2", 145_500_000L, power = PowerLevel.LOW, rxTone = SquelchTone.Dcs(23, inverted = true))
        val rows = BandProfiles.compareTwoChannels(a, b)
        val diffs = rows.filter { it.second != it.third }.map { it.first }
        assertTrue("Name" in diffs)
        assertTrue("Power" in diffs)
        assertTrue("RX Tone" in diffs)
        assertFalse("RX (MHz)" in diffs)
    }

    @Test
    fun `100, 200, and 1000 channels preserve every record without truncation`() {
        for (size in listOf(100, 200, 1000)) {
            val channels = (1..size).map { i ->
                ChannelRecord(
                    index = i,
                    name = "C$i",
                    rxHz = 144_000_000L + (i % 160) * 12_500L,
                    zoneIds = setOf(if (i % 2 == 0) 2 else 1),
                ).normalized()
            }
            val cp = RadioCodeplug(channels, listOf(ZoneRecord(1, "Zone 1"), ZoneRecord(2, "Zone 2")))
            val csvIn = CodeplugIo.importCsv(CodeplugIo.exportCsv(cp))
            assertTrue(csvIn.errors.isEmpty())
            assertEquals(size, csvIn.codeplug.channels.size)

            val jsonIn = CodeplugIo.importJson(CodeplugIo.exportJson(cp))
            assertTrue(jsonIn.errors.isEmpty())
            assertEquals(size, jsonIn.codeplug.channels.size)
        }
    }

    @Test
    fun `ChannelGenerator creates valid non-duplicate records and reports skipped duplicates`() {
        val existing = listOf(ChannelRecord(1, "PMR-1", 446_006_250L))
        val res = ChannelGenerator.generate(
            ChannelGenerator.Spec(
                startHz = 446_006_250L,
                endHz = 446_093_750L,
                stepHz = 12_500L,
                prefix = "PMR",
                modulation = Modulation.NFM,
                power = PowerLevel.LOW,
                zoneId = 1,
            ),
            existing = existing,
        )
        assertEquals(null, res.error)
        assertEquals(1, res.skippedDuplicates)
        assertEquals(7, res.generated.size) // 8 PMR slots minus 1 existing duplicate
        assertTrue(res.generated.all { it.index != 1 && 1 in it.zoneIds })
    }
}
