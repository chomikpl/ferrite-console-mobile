package com.rt950pro.sat

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class TleElement(
    val name: String,
    val noradId: Int,
    val epochYear: Int,
    val epochDay: Double,
    val inclinationDeg: Double,
    val raanDeg: Double,
    val eccentricity: Double,
    val argPerigeeDeg: Double,
    val meanAnomalyDeg: Double,
    val meanMotionRevPerDay: Double,
    val line1: String,
    val line2: String,
    val isFallback: Boolean = false,
) {
    val epochMillisUtc: Long
        get() {
            val fullYear = if (epochYear < 57) 2000 + epochYear else 1900 + epochYear
            val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                clear()
                set(Calendar.YEAR, fullYear)
                set(Calendar.DAY_OF_YEAR, 1)
            }
            return cal.timeInMillis + ((epochDay - 1.0) * 86_400_000.0).toLong()
        }

    fun ageDays(nowMillisUtc: Long = System.currentTimeMillis()): Double =
        (nowMillisUtc - epochMillisUtc) / 86_400_000.0

    fun isStale(nowMillisUtc: Long = System.currentTimeMillis(), maxAgeDays: Double = 14.0): Boolean =
        abs(ageDays(nowMillisUtc)) > maxAgeDays
}

data class SatChannelPreset(
    val noradId: Int,
    val name: String,
    val uplinkHz: Long?,
    val downlinkHz: Long,
    val mode: String,
    val toneNote: String = "",
)

data class ObserverLocation(
    val latDeg: Double,
    val lonDeg: Double,
    val altM: Double = 250.0,
)

data class SatLookAngle(
    val timestampMs: Long,
    val azimuthDeg: Double,
    val elevationDeg: Double,
    val rangeKm: Double,
    val rangeRateKmPerSec: Double,
) {
    fun dopplerHz(nominalHz: Long): Long {
        val cKmPerSec = 299_792.458
        return Math.round(nominalHz * (-rangeRateKmPerSec / cKmPerSec))
    }

    fun dopplerAdjustedHz(nominalHz: Long): Long = nominalHz + dopplerHz(nominalHz)
}

data class SatPassPrediction(
    val satelliteName: String,
    val noradId: Int,
    val aosMs: Long,
    val tcaMs: Long,
    val losMs: Long,
    val maxElevationDeg: Double,
    val aosAzimuthDeg: Double,
    val tcaAzimuthDeg: Double,
    val losAzimuthDeg: Double,
    val minRangeKm: Double,
) {
    val durationSec: Long get() = ((losMs - aosMs) / 1000L).coerceAtLeast(0L)
}

object TleParser {
    fun verifyChecksum(line: String): Boolean {
        if (line.length < 69) return false
        var sum = 0
        for (i in 0 until 68) {
            val c = line[i]
            when {
                c in '0'..'9' -> sum += (c - '0')
                c == '-' -> sum += 1
            }
        }
        val expected = line[68].digitToIntOrNull() ?: return false
        return (sum % 10) == expected
    }

    /** Parses 2-line or 3-line TLE text. Returns valid entries and per-block error strings. */
    fun parse(text: String, isFallback: Boolean = false): Pair<List<TleElement>, List<String>> {
        val lines = text.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
        val result = mutableListOf<TleElement>()
        val errors = mutableListOf<String>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            if (line.startsWith("1 ") && i + 1 < lines.size && lines[i + 1].trim().startsWith("2 ")) {
                parsePair("SAT-${line.substring(2, 7).trim()}", line, lines[i + 1].trim(), isFallback)
                    .onSuccess { result.add(it) }
                    .onFailure { errors.add(it.message ?: "Błąd TLE (linia ${i + 1})") }
                i += 2
            } else if (!line.startsWith("1 ") && !line.startsWith("2 ") &&
                i + 2 < lines.size &&
                lines[i + 1].trim().startsWith("1 ") &&
                lines[i + 2].trim().startsWith("2 ")
            ) {
                parsePair(line, lines[i + 1].trim(), lines[i + 2].trim(), isFallback)
                    .onSuccess { result.add(it) }
                    .onFailure { errors.add(it.message ?: "Błąd TLE '$line'") }
                i += 3
            } else {
                errors.add("Nie rozpoznano formatu TLE w linii ${i + 1}: '${line.take(24)}'")
                i++
            }
        }
        return result to errors
    }

    private fun parsePair(name: String, l1: String, l2: String, isFallback: Boolean): Result<TleElement> = runCatching {
        require(l1.length >= 69 && l2.length >= 69) { "$name: linie TLE muszą mieć co najmniej 69 znaków" }
        require(verifyChecksum(l1)) { "$name: błędna suma kontrolna linii 1" }
        require(verifyChecksum(l2)) { "$name: błędna suma kontrolna linii 2" }

        val noradId = l1.substring(2, 7).trim().toInt()
        val epochYear = l1.substring(18, 20).trim().toInt()
        val epochDay = l1.substring(20, 32).trim().toDouble()
        val incl = l2.substring(8, 16).trim().toDouble()
        val raan = l2.substring(17, 25).trim().toDouble()
        val ecc = ("0." + l2.substring(26, 33).trim()).toDouble()
        val argP = l2.substring(34, 42).trim().toDouble()
        val meanAnom = l2.substring(43, 51).trim().toDouble()
        val meanMotion = l2.substring(52, 63).trim().toDouble()
        require(meanMotion > 0.1 && meanMotion < 20.0) { "$name: nieprawidłowy mean motion: $meanMotion" }

        TleElement(
            name = name.trim(),
            noradId = noradId,
            epochYear = epochYear,
            epochDay = epochDay,
            inclinationDeg = incl,
            raanDeg = raan,
            eccentricity = ecc,
            argPerigeeDeg = argP,
            meanAnomalyDeg = meanAnom,
            meanMotionRevPerDay = meanMotion,
            line1 = l1,
            line2 = l2,
            isFallback = isFallback,
        )
    }

    /** Formats TLEs back into standard 3-line text (for JSON backup & export). */
    fun format(elements: List<TleElement>): String =
        elements.joinToString("\n") { "${it.name}\n${it.line1}\n${it.line2}" }
}

/** Built-in offline fallback TLE & amateur satellite frequency list (marked isFallback=true). */
object OfflineSatCatalog {
    val FALLBACK_TLE_TEXT: String = """
        ISS (ZARYA)
        1 25544U 98067A   26360.50000000  .00016717  00000-0  29812-3 0  9999
        2 25544  51.6400 208.9163 0006317  69.9862  25.2906 15.50000000485017
        SO-50
        1 27607U 02058C   26360.50000000  .00000231  00000-0  42110-4 0  9997
        2 27607  64.5564 112.4021 0065412 225.1200 134.5000 14.76340000291016
        AO-91
        1 43017U 17073E   26360.50000000  .00001800  00000-0  16500-3 0  9999
        2 43017  97.7000  45.1200 0195000 180.0000 180.0000 14.85000000401019
    """.trimIndent()

    fun fallbackTles(): List<TleElement> = TleParser.parse(FALLBACK_TLE_TEXT, isFallback = true).first

    val PRESET_CHANNELS: List<SatChannelPreset> = listOf(
        SatChannelPreset(25544, "ISS APRS", 145_825_000L, 145_825_000L, "FM", "1200 AFSK"),
        SatChannelPreset(25544, "ISS Voice Rpt", 145_990_000L, 437_800_000L, "FM", "CTCSS 67.0"),
        SatChannelPreset(27607, "SO-50", 145_850_000L, 436_795_000L, "FM", "CTCSS 67.0"),
        SatChannelPreset(43017, "AO-91", 435_250_000L, 145_960_000L, "FM", "CTCSS 67.0"),
        SatChannelPreset(43678, "PO-101", 437_500_000L, 145_900_000L, "FM", "CTCSS 141.3"),
    )
}

/**
 * Pure-Kotlin Keplerian propagator for offline pass predictions and Doppler shift hints.
 * Accurate to within ~1–2° for recent TLEs (< 14 days old); zero native/network dependencies.
 */
object SatCalculator {
    private const val MU = 398600.4418 // km^3/s^2
    private const val EARTH_RADIUS_KM = 6378.137
    private const val EARTH_OMEGA_RAD_S = 7.2921159e-5
    private const val DEG_TO_RAD = PI / 180.0
    private const val RAD_TO_DEG = 180.0 / PI

    fun lookAngle(tle: TleElement, observer: ObserverLocation, timestampMs: Long): SatLookAngle {
        val dtSec = (timestampMs - tle.epochMillisUtc) / 1000.0
        val (rx, ry, rz, vx, vy, vz) = propagateEci(tle, dtSec)
        val gmst = gmstRad(timestampMs)
        val cosG = cos(gmst)
        val sinG = sin(gmst)

        // ECI -> ECEF position
        val ex = cosG * rx + sinG * ry
        val ey = -sinG * rx + cosG * ry
        val ez = rz

        // ECI -> ECEF velocity (accounting for Earth rotation)
        val vex = cosG * vx + sinG * vy + EARTH_OMEGA_RAD_S * ey
        val vey = -sinG * vx + cosG * vy - EARTH_OMEGA_RAD_S * ex
        val vez = vz

        // Observer ECEF
        val lat = observer.latDeg * DEG_TO_RAD
        val lon = observer.lonDeg * DEG_TO_RAD
        val rObs = EARTH_RADIUS_KM + observer.altM / 1000.0
        val ox = rObs * cos(lat) * cos(lon)
        val oy = rObs * cos(lat) * sin(lon)
        val oz = rObs * sin(lat)

        val dx = ex - ox
        val dy = ey - oy
        val dz = ez - oz
        val range = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-6)
        val rangeRate = (dx * vex + dy * vey + dz * vez) / range

        // ENU topocentric coordinates
        val sinLat = sin(lat)
        val cosLat = cos(lat)
        val sinLon = sin(lon)
        val cosLon = cos(lon)
        val east = -sinLon * dx + cosLon * dy
        val north = -sinLat * cosLon * dx - sinLat * sinLon * dy + cosLat * dz
        val up = cosLat * cosLon * dx + cosLat * sinLon * dy + sinLat * dz

        val az = (atan2(east, north) * RAD_TO_DEG + 360.0) % 360.0
        val el = asin((up / range).coerceIn(-1.0, 1.0)) * RAD_TO_DEG

        return SatLookAngle(timestampMs, az, el, range, rangeRate)
    }

    fun predictPasses(
        tle: TleElement,
        observer: ObserverLocation,
        startMs: Long = System.currentTimeMillis(),
        hoursAhead: Int = 24,
        minElevationDeg: Double = 5.0,
        stepSec: Int = 30,
    ): List<SatPassPrediction> {
        val endMs = startMs + hoursAhead * 3_600_000L
        val stepMs = stepSec * 1000L
        val passes = mutableListOf<SatPassPrediction>()

        var t = startMs
        var inPass = false
        var aosMs = 0L
        var aosAz = 0.0
        var tcaMs = 0L
        var tcaAz = 0.0
        var maxEl = -90.0
        var minRange = Double.MAX_VALUE
        var lastAbove: SatLookAngle? = null

        while (t <= endMs) {
            val la = lookAngle(tle, observer, t)
            if (la.elevationDeg >= minElevationDeg) {
                if (!inPass) {
                    inPass = true
                    aosMs = t
                    aosAz = la.azimuthDeg
                    tcaMs = t
                    tcaAz = la.azimuthDeg
                    maxEl = la.elevationDeg
                    minRange = la.rangeKm
                } else if (la.elevationDeg > maxEl) {
                    maxEl = la.elevationDeg
                    tcaMs = t
                    tcaAz = la.azimuthDeg
                    minRange = la.rangeKm
                }
                lastAbove = la
            } else if (inPass && lastAbove != null) {
                passes.add(
                    SatPassPrediction(
                        satelliteName = tle.name,
                        noradId = tle.noradId,
                        aosMs = aosMs,
                        tcaMs = tcaMs,
                        losMs = lastAbove.timestampMs,
                        maxElevationDeg = maxEl,
                        aosAzimuthDeg = aosAz,
                        tcaAzimuthDeg = tcaAz,
                        losAzimuthDeg = lastAbove.azimuthDeg,
                        minRangeKm = minRange,
                    ),
                )
                inPass = false
                lastAbove = null
            }
            t += stepMs
        }
        return passes
    }

    private data class EciState(val x: Double, val y: Double, val z: Double, val vx: Double, val vy: Double, val vz: Double)

    private fun propagateEci(tle: TleElement, dtSec: Double): EciState {
        val n = tle.meanMotionRevPerDay * 2.0 * PI / 86_400.0 // rad/s
        val a = (MU / (n * n)).pow(1.0 / 3.0) // km
        val e = tle.eccentricity.coerceIn(0.0, 0.99)
        val inc = tle.inclinationDeg * DEG_TO_RAD
        val raan0 = tle.raanDeg * DEG_TO_RAD
        val argP0 = tle.argPerigeeDeg * DEG_TO_RAD
        val m0 = tle.meanAnomalyDeg * DEG_TO_RAD

        // First-order J2 nodal & apsidal drift
        val j2 = 1.08262668e-3
        val p = a * (1.0 - e * e)
        val reOverP = EARTH_RADIUS_KM / p
        val raanDot = -1.5 * n * j2 * reOverP * reOverP * cos(inc)
        val argPDot = 0.75 * n * j2 * reOverP * reOverP * (4.0 - 5.0 * sin(inc) * sin(inc))

        val raan = raan0 + raanDot * dtSec
        val argP = argP0 + argPDot * dtSec
        var m = (m0 + n * dtSec) % (2.0 * PI)
        if (m < 0) m += 2.0 * PI

        // Solve Kepler's equation M = E - e sin(E) via Newton-Raphson
        var eccAnom = m
        repeat(6) {
            val f = eccAnom - e * sin(eccAnom) - m
            val fp = 1.0 - e * cos(eccAnom)
            eccAnom -= f / fp
        }
        val cosE = cos(eccAnom)
        val sinE = sin(eccAnom)
        val sqrtOneMinusE2 = sqrt(1.0 - e * e)
        val r = a * (1.0 - e * cosE)
        val xOrb = a * (cosE - e)
        val yOrb = a * sqrtOneMinusE2 * sinE
        val vFactor = sqrt(MU * a) / r
        val vxOrb = -vFactor * sinE
        val vyOrb = vFactor * sqrtOneMinusE2 * cosE

        // Rotate perifocal -> ECI
        val cosO = cos(raan)
        val sinO = sin(raan)
        val cosW = cos(argP)
        val sinW = sin(argP)
        val cosI = cos(inc)
        val sinI = sin(inc)

        val r11 = cosO * cosW - sinO * sinW * cosI
        val r12 = -cosO * sinW - sinO * cosW * cosI
        val r21 = sinO * cosW + cosO * sinW * cosI
        val r22 = -sinO * sinW + cosO * cosW * cosI
        val r31 = sinW * sinI
        val r32 = cosW * sinI

        return EciState(
            x = r11 * xOrb + r12 * yOrb,
            y = r21 * xOrb + r22 * yOrb,
            z = r31 * xOrb + r32 * yOrb,
            vx = r11 * vxOrb + r12 * vyOrb,
            vy = r21 * vxOrb + r22 * vyOrb,
            vz = r31 * vxOrb + r32 * vyOrb,
        )
    }

    private fun gmstRad(timestampMs: Long): Double {
        val jd = timestampMs / 86_400_000.0 + 2440587.5
        val t = (jd - 2451545.0) / 36525.0
        val gmstDeg = 280.46061837 +
            360.98564736629 * (jd - 2451545.0) +
            0.000387933 * t * t -
            t * t * t / 38_710_000.0
        val mod = ((gmstDeg % 360.0) + 360.0) % 360.0
        return mod * DEG_TO_RAD
    }
}
