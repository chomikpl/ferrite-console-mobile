package com.rt950pro.repo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackupAndStateTest {
    @Test
    fun `full backup JSON round trip and diff computation`() {
        val base = FullRadioBackup(
            codeplug = RadioRepository.hydrateZoneMembership(
                channels = listOf(
                    ChannelRecord(1, "DDZ-1", 145_500_000L, power = PowerLevel.HIGH, zoneIds = setOf(1)),
                    ChannelRecord(2, "DSW-1", 438_875_000L, power = PowerLevel.MID, zoneIds = setOf(2)),
                ),
                zones = listOf(ZoneRecord(1, "DDZ"), ZoneRecord(2, "DSW")),
            ),
            aprs = AprsProfileBackup(callsign = "SP6TEST", ssid = 7, path = "WIDE1-1,WIDE2-1", intervalMinutes = 10, comment = "Test"),
            tleText = "ISS\n1 25544U ...",
            settings = RadioSettingsProfile(defaultPower = PowerLevel.MID, defaultSquelch = 5, btRate = 9_600),
        )
        val json = RadioBackupIo.exportJson(base)
        val parsed = RadioBackupIo.importJson(json).getOrThrow()
        assertEquals(2, parsed.codeplug.channels.size)
        assertEquals(2, parsed.codeplug.zones.size)
        assertEquals("SP6TEST", parsed.aprs.callsign)
        assertEquals(5, parsed.settings.defaultSquelch)
        assertEquals("ISS\n1 25544U ...", parsed.tleText)

        val sameDiff = RadioBackupIo.computeBackupDiff(base, parsed)
        assertFalse(sameDiff.hasChanges)

        val modified = parsed.copy(
            codeplug = parsed.codeplug.copy(
                channels = listOf(
                    ChannelRecord(1, "DDZ-1", 145_500_000L, power = PowerLevel.LOW, zoneIds = setOf(1)),
                    ChannelRecord(3, "NEW-CH", 446_006_250L, power = PowerLevel.LOW, zoneIds = setOf(1)),
                ),
            ),
            aprs = parsed.aprs.copy(callsign = "SP6NEW"),
        )
        val diff = RadioBackupIo.computeBackupDiff(base, modified)
        assertTrue(diff.hasChanges)
        assertEquals(1, diff.addedChannels)
        assertEquals(1, diff.removedChannels)
        assertEquals(1, diff.changedChannels)
        assertTrue(diff.aprsChanged)
    }

    @Test
    fun `RadioControlCodec STATE round trip matches 103 byte Ferrite format`() {
        val snap = RadioStateSnapshot(
            activeSlot = 0,
            flags = 2, // DRY
            batteryPct = 87,
            batteryMv = 7950,
            gpsState = 2,
            satsCount = 9,
            latDeg = 50.7289,
            lonDeg = 16.6512,
            slots = listOf(
                SlotStateInfo(0, 1, 0, 0, 145_675_000L, 0, 2, -82, "SR6DDZ"),
                SlotStateInfo(1, 0, null, null, 438_875_000L, 1, 1, null, ""),
                SlotStateInfo(2, 16, null, null, 144_800_000L, 1, 2, null, "APRS"),
            ),
        )
        val raw = RadioControlCodec.encodeState(snap)
        assertEquals(103, raw.size)
        val dec = RadioControlCodec.decodeState(raw)
        assertEquals(87, dec.batteryPct)
        assertEquals(7950, dec.batteryMv)
        assertEquals(9, dec.satsCount)
        assertEquals("SR6DDZ", dec.slots[0].name)
        assertEquals(145_675_000L, dec.slots[0].freqHz)
        assertEquals(-82, dec.slots[0].signalDbm)
        assertTrue(dec.slots[2].isAprs)
    }
}
