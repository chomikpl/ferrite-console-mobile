package com.rt950pro.repo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CodeplugIoTest {
    private val sampleCodeplug = RadioRepository.hydrateZoneMembership(
        channels = listOf(
            ChannelRecord(
                index = 1,
                name = "SR6DDZ",
                rxHz = 145_675_000L,
                duplex = Duplex.MINUS,
                offsetHz = 600_000L,
                power = PowerLevel.HIGH,
                modulation = Modulation.FM,
                rxTone = SquelchTone.Ctcss(885),
                txTone = SquelchTone.Ctcss(885),
                notes = "Dzierżoniów, Sowa",
            ).normalized(),
            ChannelRecord(
                index = 2,
                name = "SR6DSW",
                rxHz = 438_875_000L,
                duplex = Duplex.MINUS,
                offsetHz = 7_600_000L,
                power = PowerLevel.MID,
                modulation = Modulation.NFM,
                rxTone = SquelchTone.Dcs(23, inverted = false),
                txTone = SquelchTone.Dcs(23, inverted = true),
                scanSkip = true,
                notes = "Świdnica",
            ).normalized(),
            ChannelRecord(
                index = 3,
                name = "PMR1",
                rxHz = 446_006_250L,
                power = PowerLevel.LOW,
                modulation = Modulation.NFM,
            ).normalized(),
        ),
        zones = listOf(
            ZoneRecord(1, "DDZ", listOf(1, 3)),
            ZoneRecord(2, "DSW", listOf(2, 3)),
            ZoneRecord(3, "Custom", listOf(3)),
        ),
    )

    @Test
    fun `CSV round trip preserves channels tones quotes and arbitrary zones`() {
        val csv = CodeplugIo.exportCsv(sampleCodeplug)
        val imported = CodeplugIo.importCsv(csv)
        assertFalse(imported.hasErrors, "Unexpected errors: ${imported.errors}")
        assertEquals(3, imported.codeplug.channels.size)
        assertEquals(setOf("DDZ", "DSW", "Custom"), imported.codeplug.zones.map { it.name }.toSet())

        val ch1 = imported.codeplug.channels.first { it.index == 1 }
        assertEquals("SR6DDZ", ch1.name)
        assertEquals(145_675_000L, ch1.rxHz)
        assertEquals(145_075_000L, ch1.txHz)
        assertEquals(Duplex.MINUS, ch1.duplex)
        assertEquals(SquelchTone.Ctcss(885), ch1.rxTone)
        assertEquals("Dzierżoniów, Sowa", ch1.notes)

        val ch2 = imported.codeplug.channels.first { it.index == 2 }
        assertEquals(SquelchTone.Dcs(23, inverted = false), ch2.rxTone)
        assertEquals(SquelchTone.Dcs(23, inverted = true), ch2.txTone)
        assertTrue(ch2.scanSkip)
    }

    @Test
    fun `CSV importer reports row validation errors`() {
        val badCsv = """
            index,name,rx_mhz,tx_mhz,duplex,offset_mhz,power,modulation,rx_tone,tx_tone,zones,scan_skip,notes
            1,OK_CH,145.5000,145.5000,NONE,0,HIGH,FM,,,DDZ,false,
            9999,BAD_IDX,145.5000,,NONE,0,HIGH,FM,,,DDZ,false,
            1,DUP_IDX,145.5000,,NONE,0,HIGH,FM,,,DSW,false,
            2,,9999.0,,BOGUS,-1,TURBO,SSB,999.0,D999N,DSW,maybe,
        """.trimIndent()
        val res = CodeplugIo.importCsv(badCsv)
        assertTrue(res.hasErrors)
        assertEquals(1, res.codeplug.channels.size)
        assertTrue(res.errors.any { it.line == 3 && it.field == "index" })
        assertTrue(res.errors.any { it.line == 4 && it.field == "index" })
        assertTrue(res.errors.any { it.line == 5 && it.field == "name" })
        assertTrue(res.errors.any { it.line == 5 && it.field == "rx_mhz" })
        assertTrue(res.errors.any { it.line == 5 && it.field == "duplex" })
        assertTrue(res.errors.any { it.line == 5 && it.field == "rx_tone" })
    }

    @Test
    fun `JSON round trip preserves zones and channels`() {
        val json = CodeplugIo.exportJson(sampleCodeplug)
        val imported = CodeplugIo.importJson(json)
        assertFalse(imported.hasErrors, "Unexpected errors: ${imported.errors}")
        assertEquals(sampleCodeplug.zones.size, imported.codeplug.zones.size)
        assertEquals(sampleCodeplug.channels.size, imported.codeplug.channels.size)

        val report = RadioRepository.compareCodeplug(
            expectedChannels = sampleCodeplug.channels,
            actualChannels = imported.codeplug.channels,
            expectedZones = sampleCodeplug.zones,
            actualZones = imported.codeplug.zones,
        )
        assertTrue(report.isOk, "Diffs: ${report.diffs}")
    }

    @Test
    fun `JSON importer rejects malformed syntax cleanly`() {
        val res = CodeplugIo.importJson("{broken json")
        assertTrue(res.hasErrors)
        assertTrue(res.codeplug.channels.isEmpty())
    }
}
