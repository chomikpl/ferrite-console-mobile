package com.rt950pro.repo

/**
 * Separates **frequency bands / operating profiles** from **modulation modes**
 * (HF/SW and CB are frequency bands, never modulation types).
 *
 * Flags reflect real RT-950 Pro / Ferrite hardware capabilities:
 * HF/SW and Airband AM are RX-only; regional regulations apply to TX bands.
 */
data class BandProfile(
    val id: String,
    val label: String,
    val minHz: Long,
    val maxHz: Long,
    val defaultModulation: Modulation,
    val allowedModulations: Set<Modulation>,
    val defaultStepKhz: Double,
    val rxOnly: Boolean,
    val notes: String,
) {
    fun contains(freqHz: Long): Boolean = freqHz in minHz..maxHz
}

object BandProfiles {
    /** Standard Ferrite / RT-950 Pro modulation modes (distinct from bands). */
    val MODULATION_REFERENCE: List<Pair<String, String>> = listOf(
        "FM" to "Wide/standard voice FM (25 kHz spacing, VHF/UHF repeaters)",
        "NFM" to "Narrowband FM (12.5 kHz spacing, modern repeaters & PMR446)",
        "AM" to "Amplitude Modulation (Airband 118–137 MHz, CB, shortwave broadcast)",
        "WFM" to "Wideband broadcast FM (87.5–108 MHz, RX-only)",
        "NAM" to "Narrow AM (utility/HF receive, RX-only)",
    )

    val ALL: List<BandProfile> = listOf(
        BandProfile(
            id = "HF_SW",
            label = "HF / Shortwave (KF)",
            minHz = 1_800_000L,
            maxHz = 26_960_000L,
            defaultModulation = Modulation.AM,
            allowedModulations = setOf(Modulation.AM, Modulation.FM, Modulation.NFM),
            defaultStepKhz = 5.0,
            rxOnly = true,
            notes = "Receive-only on RT-950 Pro (AM/SSB via SI4732 receiver where fitted).",
        ),
        BandProfile(
            id = "CB_27",
            label = "CB 27 MHz",
            minHz = 26_965_000L,
            maxHz = 27_405_000L,
            defaultModulation = Modulation.AM,
            allowedModulations = setOf(Modulation.AM, Modulation.FM),
            defaultStepKhz = 10.0,
            rxOnly = false,
            notes = "Verify regional power & licensing rules before transmitting.",
        ),
        BandProfile(
            id = "AIRBAND",
            label = "Airband (VHF AM)",
            minHz = 118_000_000L,
            maxHz = 136_975_000L,
            defaultModulation = Modulation.AM,
            allowedModulations = setOf(Modulation.AM),
            defaultStepKhz = 8.33,
            rxOnly = true,
            notes = "Aviation receive-only band (AM, 8.33 / 25 kHz steps).",
        ),
        BandProfile(
            id = "VHF_2M",
            label = "2m Amateur VHF",
            minHz = 144_000_000L,
            maxHz = 146_000_000L,
            defaultModulation = Modulation.FM,
            allowedModulations = setOf(Modulation.FM, Modulation.NFM),
            defaultStepKhz = 12.5,
            rxOnly = false,
            notes = "IARU R1 repeaters use -0.6 MHz shift; APRS Europe on 144.800 MHz.",
        ),
        BandProfile(
            id = "UHF_70CM",
            label = "70cm Amateur UHF",
            minHz = 430_000_000L,
            maxHz = 440_000_000L,
            defaultModulation = Modulation.NFM,
            allowedModulations = setOf(Modulation.FM, Modulation.NFM),
            defaultStepKhz = 12.5,
            rxOnly = false,
            notes = "IARU R1 repeaters typically use -7.6 MHz shift.",
        ),
        BandProfile(
            id = "PMR446",
            label = "PMR446",
            minHz = 446_006_250L,
            maxHz = 446_193_750L,
            defaultModulation = Modulation.NFM,
            allowedModulations = setOf(Modulation.NFM),
            defaultStepKhz = 12.5,
            rxOnly = false,
            notes = "License-free EU channels (12.5 kHz, low power, NFM).",
        ),
    )

    fun detectBand(freqHz: Long): BandProfile? = ALL.firstOrNull { it.contains(freqHz) }

    fun isRxOnlyRecommended(freqHz: Long): Boolean = detectBand(freqHz)?.rxOnly == true

    data class RegionalPlanEntry(
        val region: String,
        val band: String,
        val rangeMhz: String,
        val mode: String,
        val license: String,
        val note: String,
    )

    /** Informational regulatory band plan reference by country/region (verify local laws before TX). */
    val REGIONAL_PLANS: List<RegionalPlanEntry> = listOf(
        RegionalPlanEntry("PL / EU (IARU R1)", "PMR446", "446.00625–446.19375", "NFM", "License-free", "0.5 W ERP max, fixed antenna, 12.5 kHz"),
        RegionalPlanEntry("PL / EU (IARU R1)", "2m Ham VHF", "144.000–146.000", "FM/NFM", "Amateur license", "Repeaters -0.6 MHz; APRS 144.800 MHz"),
        RegionalPlanEntry("PL / EU (IARU R1)", "70cm Ham UHF", "430.000–440.000", "FM/NFM", "Amateur license", "Repeaters typically -7.6 MHz"),
        RegionalPlanEntry("PL / EU (IARU R1)", "CB 27 MHz", "26.960–27.400", "AM/FM", "License-free (EU)", "Poland uses '0' ending grid (5 kHz shift)"),
        RegionalPlanEntry("PL / EU (IARU R1)", "Airband", "118.000–136.975", "AM", "RX-only", "8.33 kHz / 25 kHz aviation voice"),
        RegionalPlanEntry("US (FCC)", "FRS / GMRS", "462.5625–467.7125", "NFM/FM", "FRS free / GMRS lic.", "2 W max FRS; verify Part 95 rules"),
        RegionalPlanEntry("US (FCC)", "2m Ham VHF", "144.000–148.000", "FM/NFM", "Amateur license", "Repeaters ±0.6 MHz; APRS 144.390 MHz"),
        RegionalPlanEntry("US (FCC)", "70cm Ham UHF", "420.000–450.000", "FM/NFM", "Amateur license", "Repeaters ±5.0 MHz"),
        RegionalPlanEntry("UK (Ofcom)", "2m Ham VHF", "144.000–146.000", "FM/NFM", "Foundation/Int/Full", "Repeaters -0.6 MHz; 145.500 calling"),
        RegionalPlanEntry("UK (Ofcom)", "PMR446", "446.00625–446.19375", "NFM", "License-free", "0.5 W ERP max, 12.5 kHz"),
        RegionalPlanEntry("DE (BNetzA)", "Freenet", "149.025–149.1125", "NFM", "DE license-free", "Germany only; 1 W ERP"),
        RegionalPlanEntry("DE (BNetzA)", "2m Ham VHF", "144.000–146.000", "FM/NFM", "Amateur license", "Repeaters -0.6 MHz; APRS 144.800 MHz"),
    )

    /**
     * Compares two channels field-by-field for the Channel Comparison modal.
     */
    fun compareTwoChannels(a: ChannelRecord, b: ChannelRecord): List<Triple<String, String, String>> {
        val na = a.normalized()
        val nb = b.normalized()
        val rows = listOf(
            Triple("Name", na.name, nb.name),
            Triple("RX (MHz)", formatMhz(na.rxHz), formatMhz(nb.rxHz)),
            Triple("TX (MHz)", formatMhz(na.txHz), formatMhz(nb.txHz)),
            Triple("Duplex", na.duplex.name, nb.duplex.name),
            Triple("Offset (MHz)", formatMhz(na.offsetHz), formatMhz(nb.offsetHz)),
            Triple("Mode", na.modulation.name, nb.modulation.name),
            Triple("Power", na.power.name, nb.power.name),
            Triple("RX Tone", na.rxTone.format().ifEmpty { "None" }, nb.rxTone.format().ifEmpty { "None" }),
            Triple("TX Tone", na.txTone.format().ifEmpty { "None" }, nb.txTone.format().ifEmpty { "None" }),
            Triple("Scan Skip", if (na.scanSkip) "Yes" else "No", if (nb.scanSkip) "Yes" else "No"),
            Triple("Zones", na.zoneIds.sorted().joinToString(",").ifEmpty { "None" }, nb.zoneIds.sorted().joinToString(",").ifEmpty { "None" }),
            Triple("Step", "${na.step}", "${nb.step}"),
            Triple("Squelch", "${na.squelch}", "${nb.squelch}"),
            Triple("BCL", if (na.busyLockout) "Yes" else "No", if (nb.busyLockout) "Yes" else "No"),
        )
        return rows
    }
}
