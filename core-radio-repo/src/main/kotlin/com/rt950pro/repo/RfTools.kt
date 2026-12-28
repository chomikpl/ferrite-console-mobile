package com.rt950pro.repo

/** Helper utilities: repeater offset calculator, CTCSS/DCS tables, and BLE link health report. */
object RfTools {
    /** All 50 standard CTCSS tones in tenths of Hz (mirrors `ferrite-app/src/slot.rs::CTCSS`). */
    val CTCSS_TENTHS: IntArray = intArrayOf(
        670, 693, 719, 744, 770, 797, 825, 854, 885, 915, 948, 974, 1000, 1035, 1072, 1109, 1148, 1188,
        1230, 1273, 1318, 1365, 1413, 1462, 1514, 1567, 1598, 1622, 1655, 1679, 1713, 1738, 1773, 1799,
        1835, 1862, 1899, 1928, 1966, 1995, 2035, 2065, 2107, 2181, 2257, 2291, 2336, 2418, 2503, 2541,
    )

    /** Common DCS codes (decimal display digits matching `D023N`..`D754I`). */
    val COMMON_DCS_CODES: IntArray = intArrayOf(
        23, 25, 26, 31, 32, 36, 43, 47, 51, 53, 54, 65, 71, 72, 73, 74,
        114, 115, 116, 122, 125, 131, 132, 134, 143, 145, 152, 155, 156, 162, 165, 172, 174,
        205, 212, 223, 225, 226, 243, 244, 245, 246, 251, 252, 255, 261, 263, 265, 266, 271, 274,
        306, 311, 315, 325, 331, 332, 343, 346, 351, 356, 364, 365, 371,
        411, 412, 413, 423, 431, 432, 445, 446, 452, 454, 455, 462, 464, 465, 466,
        503, 506, 516, 523, 526, 532, 546, 565, 606, 612, 624, 627, 631, 632, 654, 662, 664,
        703, 712, 723, 731, 732, 734, 743, 754,
    )

    data class RepeaterSuggestion(
        val rxHz: Long,
        val txHz: Long,
        val duplex: Duplex,
        val offsetHz: Long,
        val bandLabel: String,
    )

    /** Computes standard Region 1 (IARU / Poland) repeater shift suggestion for [rxHz]. */
    fun suggestRepeaterShift(rxHz: Long): RepeaterSuggestion = when (rxHz) {
        in 29_500_000L..29_700_000L -> RepeaterSuggestion(rxHz, rxHz - 100_000L, Duplex.MINUS, 100_000L, "10 m (-100 kHz)")
        in 51_000_000L..52_000_000L -> RepeaterSuggestion(rxHz, rxHz - 600_000L, Duplex.MINUS, 600_000L, "6 m (-600 kHz)")
        in 145_587_500L..145_800_000L -> RepeaterSuggestion(rxHz, rxHz - 600_000L, Duplex.MINUS, 600_000L, "2 m (-600 kHz)")
        in 438_500_000L..439_500_000L -> RepeaterSuggestion(rxHz, rxHz - 7_600_000L, Duplex.MINUS, 7_600_000L, "70 cm (-7.6 MHz)")
        in 431_000_000L..431_900_000L -> RepeaterSuggestion(rxHz, rxHz + 7_600_000L, Duplex.PLUS, 7_600_000L, "70 cm (+7.6 MHz)")
        else -> RepeaterSuggestion(rxHz, rxHz, Duplex.NONE, 0L, "Simplex / brak standardowego shiftu")
    }

    /** Generates a stepped frequency list for the quick range scanner utility. */
    fun buildScanFrequencies(startHz: Long, endHz: Long, stepHz: Long, maxSteps: Int = 200): List<Long> {
        if (stepHz <= 0L || endHz < startHz) return emptyList()
        val out = mutableListOf<Long>()
        var f = startHz
        while (f <= endHz && out.size < maxSteps) {
            out.add(f)
            f += stepHz
        }
        return out
    }

    /** Filters channels for favorites/quick-scan by optional zone ID and search query (no hardcoded zones). */
    fun filterFavoriteChannels(
        channels: List<ChannelRecord>,
        zoneId: Int? = null,
        query: String = "",
        excludeScanSkip: Boolean = false,
    ): List<ChannelRecord> {
        val q = query.trim().lowercase()
        return channels.filter { ch ->
            val zoneOk = zoneId == null || zoneId in ch.zoneIds
            val skipOk = !excludeScanSkip || !ch.scanSkip
            val qOk = q.isEmpty() ||
                ch.name.lowercase().contains(q) ||
                ch.index.toString().contains(q) ||
                formatMhz(ch.rxHz).contains(q)
            zoneOk && skipOk && qOk
        }.sortedBy { it.index }
    }

    enum class LinkGrade { DOSKONALA, DOBRA, SLABA, KRYTYCZNA, BRAK }

    data class BleLinkHealth(
        val rssiDbm: Int?,
        val txFrames: Int,
        val rxFrames: Int,
        val crcOrFrameErrors: Int,
        val timeouts: Int,
        val disconnects: Int,
    ) {
        val totalErrors: Int get() = crcOrFrameErrors + timeouts + disconnects
        val grade: LinkGrade
            get() = when {
                rssiDbm == null -> if (totalErrors == 0) LinkGrade.DOBRA else LinkGrade.SLABA
                rssiDbm >= -67 && totalErrors == 0 -> LinkGrade.DOSKONALA
                rssiDbm >= -79 && totalErrors <= 2 -> LinkGrade.DOBRA
                rssiDbm >= -88 -> LinkGrade.SLABA
                else -> LinkGrade.KRYTYCZNA
            }
    }
}
