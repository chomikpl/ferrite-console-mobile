package com.rt950pro.repo

/**
 * Generates valid, non-duplicate channel records from user-defined frequency parameters.
 * Never produces frequencies outside supported ranges or overwrites existing indices.
 */
object ChannelGenerator {
    data class Spec(
        val startHz: Long,
        val endHz: Long,
        val stepHz: Long,
        val prefix: String,
        val modulation: Modulation = Modulation.NFM,
        val power: PowerLevel = PowerLevel.MID,
        val zoneId: Int? = null,
        val rxTone: SquelchTone = SquelchTone.None,
        val txTone: SquelchTone = SquelchTone.None,
    )

    data class PreviewResult(
        val generated: List<ChannelRecord>,
        val skippedDuplicates: Int,
        val error: String? = null,
    )

    fun generate(spec: Spec, existing: List<ChannelRecord>): PreviewResult {
        if (spec.startHz < ChannelRecord.MIN_FREQ_HZ || spec.endHz > ChannelRecord.MAX_FREQ_HZ) {
            return PreviewResult(emptyList(), 0, "Frequency out of supported range")
        }
        if (spec.endHz < spec.startHz) {
            return PreviewResult(emptyList(), 0, "End frequency must be >= start frequency")
        }
        if (spec.stepHz < 100L) {
            return PreviewResult(emptyList(), 0, "Step must be at least 100 Hz")
        }
        val existingIndices = existing.map { it.index }.toMutableSet()
        val existingFreqs = existing.map { it.rxHz }.toSet()
        val out = mutableListOf<ChannelRecord>()
        var skipped = 0
        var f = spec.startHz
        var seq = 1
        while (f <= spec.endHz && existingIndices.size < ChannelRecord.MAX_INDEX) {
            if (f in existingFreqs) {
                skipped++
            } else {
                val nextIdx = (1..ChannelRecord.MAX_INDEX).firstOrNull { it !in existingIndices } ?: break
                existingIndices.add(nextIdx)
                val name = "${spec.prefix.trim().take(11)}-$seq".take(ChannelRecord.MAX_NAME_LEN)
                out.add(
                    ChannelRecord(
                        index = nextIdx,
                        name = name,
                        rxHz = f,
                        power = spec.power,
                        modulation = spec.modulation,
                        rxTone = spec.rxTone,
                        txTone = spec.txTone,
                        zoneIds = spec.zoneId?.let { setOf(it) } ?: emptySet(),
                    ).normalized(),
                )
                seq++
            }
            if (Long.MAX_VALUE - f < spec.stepHz) break
            f += spec.stepHz
        }
        return PreviewResult(out, skipped)
    }
}
