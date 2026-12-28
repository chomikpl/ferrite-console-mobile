package com.rt950pro.sat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TleAndPassCalculatorTest {
    @Test
    fun `offline fallback TLEs parse with valid fields`() {
        val (list, errors) = TleParser.parse(OfflineSatCatalog.FALLBACK_TLE_TEXT, isFallback = true)
        assertTrue(errors.isEmpty(), "Unexpected errors: $errors")
        assertEquals(3, list.size)
        assertEquals(25544, list[0].noradId)
        assertEquals("ISS (ZARYA)", list[0].name)
        assertTrue(list[0].isFallback)
    }

    @Test
    fun `TLE parser detects corrupted checksum`() {
        val bad = """
            ISS
            1 25544U 98067A   26360.50000000  .00016717  00000-0  29812-3 0  9990
            2 25544  51.6400 208.9163 0006317  69.9862  25.2906 15.50000000485012
        """.trimIndent()
        val (list, errors) = TleParser.parse(bad)
        assertTrue(list.isEmpty())
        assertFalse(errors.isEmpty())
    }

    @Test
    fun `pass predictor finds ISS passes over Lower Silesia`() {
        val iss = OfflineSatCatalog.fallbackTles().first { it.noradId == 25544 }
        val obs = ObserverLocation(latDeg = 50.7289, lonDeg = 16.6512, altM = 280.0)
        val passes = SatCalculator.predictPasses(iss, obs, startMs = iss.epochMillisUtc, hoursAhead = 24, minElevationDeg = 5.0)
        assertTrue(passes.isNotEmpty(), "Expected at least one ISS pass within 24h")
        val first = passes.first()
        assertTrue(first.maxElevationDeg >= 5.0)
        assertTrue(first.losMs > first.aosMs)
        assertTrue(first.minRangeKm in 350.0..3000.0)
    }

    @Test
    fun `doppler shift has correct sign for approaching and receding satellite`() {
        val approaching = SatLookAngle(0, 180.0, 20.0, 800.0, rangeRateKmPerSec = -6.0)
        val receding = SatLookAngle(0, 0.0, 20.0, 800.0, rangeRateKmPerSec = +6.0)
        assertTrue(approaching.dopplerHz(437_800_000L) > 0)
        assertTrue(receding.dopplerHz(437_800_000L) < 0)
    }
}
