package com.rt950pro.repo

/**
 * Real Ferrite zone capacity rules mirrored 1:1 from `console-main/core/src/zonecap.rs` (CHAN-35, decision 333):
 * - A zone holds at most 256 channels; "no zone" has no limit.
 * - Up to 4000 channels and 512 zones total (no artificial 85-channel or low cap).
 * - Over-full zones are split into `"<name> 2"`, `"<name> 3"`, ... keeping names within 16 characters.
 */
object ZoneCap {
    const val MAX_CHANNELS_PER_ZONE: Int = ZoneRecord.MAX_CHANNELS_PER_ZONE // 256
    const val MAX_ZONES: Int = ZoneRecord.MAX_ID // 512

    data class OverCapZone(val id: Int, val name: String, val count: Int)

    data class SplitResult(
        val codeplug: RadioCodeplug,
        val notes: List<String>,
        val createdZones: Int,
        val unzonedChannels: Int,
    )

    data class DuplicateFreqGroup(
        val rxHz: Long,
        val channelIndices: List<Int>,
    )

    fun partName(base: String, partNumber: Int): String {
        val suffix = " $partNumber"
        val clean = base.trimEnd()
        val keep = (ZoneRecord.MAX_NAME_LEN - suffix.length).coerceAtLeast(0)
        return clean.take(keep).trimEnd() + suffix
    }

    fun findOverCapZones(codeplug: RadioCodeplug): List<OverCapZone> =
        codeplug.zones.mapNotNull { z ->
            val count = codeplug.channels.count { z.id in it.zoneIds }
            if (count > MAX_CHANNELS_PER_ZONE) OverCapZone(z.id, z.name.trimEnd(), count) else null
        }.sortedBy { it.id }

    fun findDuplicateFrequencies(channels: List<ChannelRecord>): List<DuplicateFreqGroup> =
        channels
            .groupBy { it.rxHz }
            .filter { it.value.size > 1 }
            .map { (rx, list) -> DuplicateFreqGroup(rx, list.map { it.index }.sorted()) }
            .sortedBy { it.rxHz }

    fun splitFullZones(codeplug: RadioCodeplug): SplitResult {
        val over = findOverCapZones(codeplug)
        if (over.isEmpty()) {
            return SplitResult(codeplug, emptyList(), 0, 0)
        }
        val zones = codeplug.zones.map { it.copy() }.toMutableList()
        val channels = codeplug.channels.map { it.copy() }.toMutableList()
        val notes = mutableListOf<String>()
        var created = 0
        var unzonedTotal = 0

        for (o in over) {
            val src = zones.firstOrNull { it.id == o.id } ?: continue
            val members = channels
                .withIndex()
                .filter { o.id in it.value.zoneIds }
                .sortedBy { it.value.index }
            if (members.size <= MAX_CHANNELS_PER_ZONE) continue

            val overflow = members.drop(MAX_CHANNELS_PER_ZONE)
            val createdNames = mutableListOf<Pair<String, Int>>()
            var unzoned = 0
            var k = 2

            for (chunk in overflow.chunked(MAX_CHANNELS_PER_ZONE)) {
                if (zones.size >= MAX_ZONES) {
                    for (iv in chunk) {
                        channels[iv.index] = iv.value.copy(zoneIds = iv.value.zoneIds - o.id)
                    }
                    unzoned += chunk.size
                    continue
                }
                val newName = generateSequence { partName(src.name, k++) }
                    .first { cand -> zones.none { it.name.trimEnd().equals(cand, ignoreCase = true) } }
                val usedIds = zones.map { it.id }.toSet()
                val newId = (1..MAX_ZONES).firstOrNull { it !in usedIds } ?: break
                zones.add(
                    src.copy(
                        id = newId,
                        name = newName,
                        channelIndices = chunk.map { it.value.index }.sorted(),
                        priorityChannels = listOf(null, null),
                    ),
                )
                for (iv in chunk) {
                    channels[iv.index] = iv.value.copy(zoneIds = (iv.value.zoneIds - o.id) + newId)
                }
                createdNames.add(newName to chunk.size)
                created++
            }
            unzonedTotal += unzoned
            val movedStr = createdNames.joinToString(", ") { "${it.second} -> ${it.first}" }
            val note = buildString {
                append("Strefa ${o.name} miała ${o.count} kanałów (max $MAX_CHANNELS_PER_ZONE)")
                if (movedStr.isNotEmpty()) append(": przeniesiono ($movedStr)")
                if (unzoned > 0) append("; $unzoned bez strefy (limit $MAX_ZONES stref)")
            }
            notes.add(note)
        }
        return SplitResult(
            codeplug = RadioRepository.hydrateZoneMembership(channels, zones),
            notes = notes,
            createdZones = created,
            unzonedChannels = unzonedTotal,
        )
    }

    /** Built-in non-hardcoded quick channel templates (EU/Poland ham & PMR446). */
    fun standardTemplates(startIndex: Int): List<ChannelRecord> {
        val base = startIndex.coerceIn(1, ChannelRecord.MAX_INDEX - 10)
        return listOf(
            ChannelRecord(base, "VHF-CALL", 145_500_000L, power = PowerLevel.HIGH, modulation = Modulation.FM),
            ChannelRecord(base + 1, "UHF-CALL", 433_500_000L, power = PowerLevel.HIGH, modulation = Modulation.FM),
            ChannelRecord(base + 2, "APRS-EU", 144_800_000L, power = PowerLevel.MID, modulation = Modulation.NFM),
            ChannelRecord(base + 3, "PMR446-1", 446_006_250L, power = PowerLevel.LOW, modulation = Modulation.NFM),
        )
    }
}
