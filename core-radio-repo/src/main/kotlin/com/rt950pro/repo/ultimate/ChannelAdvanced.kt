package com.rt950pro.repo.ultimate

import com.rt950pro.repo.ChannelRecord
import com.rt950pro.repo.ChannelValidator
import com.rt950pro.repo.Duplex
import com.rt950pro.repo.Modulation
import com.rt950pro.repo.PowerLevel
import com.rt950pro.repo.RadioCodeplug
import com.rt950pro.repo.RadioRepository
import com.rt950pro.repo.SquelchTone
import com.rt950pro.repo.ZoneRecord
import java.util.Locale

/** Fields that a channel template can selectively overwrite. Index is never in a template. */
enum class TemplateField {
    NAME, RX_HZ, DUPLEX_OFFSET, MODULATION, POWER, RX_TONE, TX_TONE,
    SCAN_SKIP, STEP, SQUELCH, BUSY_LOCKOUT, REVERSE, ZONE_IDS, NOTES, RAW_FLAGS,
}

data class ChannelTemplate(
    val id: String,
    val name: String,
    val description: String = "",
    val fields: Set<TemplateField>,
    val values: ChannelRecord,
    val tags: List<String> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = createdAtMs,
    val builtIn: Boolean = false,
    val unknownFields: Map<String, Any?> = emptyMap(),
) {
    fun applyTo(target: ChannelRecord, selectedFields: Set<TemplateField> = fields): ChannelRecord {
        val f = selectedFields
        var c = target
        if (TemplateField.NAME in f) c = c.copy(name = values.name)
        if (TemplateField.RX_HZ in f) c = c.copy(rxHz = values.rxHz)
        if (TemplateField.DUPLEX_OFFSET in f) c = c.copy(duplex = values.duplex, offsetHz = values.offsetHz, txHz = values.txHz)
        if (TemplateField.MODULATION in f) c = c.copy(modulation = values.modulation)
        if (TemplateField.POWER in f) c = c.copy(power = values.power)
        if (TemplateField.RX_TONE in f) c = c.copy(rxTone = values.rxTone)
        if (TemplateField.TX_TONE in f) c = c.copy(txTone = values.txTone)
        if (TemplateField.SCAN_SKIP in f) c = c.copy(scanSkip = values.scanSkip)
        if (TemplateField.STEP in f) c = c.copy(step = values.step)
        if (TemplateField.SQUELCH in f) c = c.copy(squelch = values.squelch)
        if (TemplateField.BUSY_LOCKOUT in f) c = c.copy(busyLockout = values.busyLockout)
        if (TemplateField.REVERSE in f) c = c.copy(reverse = values.reverse)
        if (TemplateField.ZONE_IDS in f) c = c.copy(zoneIds = values.zoneIds)
        if (TemplateField.NOTES in f) c = c.copy(notes = values.notes)
        if (TemplateField.RAW_FLAGS in f) c = c.copy(rawFlags = values.rawFlags, tonesByte = values.tonesByte)
        return c.normalized()
    }

    fun applyToMany(channels: List<ChannelRecord>, selectedFields: Set<TemplateField> = fields): List<ChannelRecord> =
        channels.map { applyTo(it, selectedFields) }

    fun toMap(): MutableMap<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        m["id"] = id
        m["name"] = name
        m["description"] = description
        m["fields"] = fields.map { it.name }.sorted()
        m["values"] = channelToMap(values)
        m["tags"] = tags
        m["createdAtMs"] = createdAtMs
        m["updatedAtMs"] = updatedAtMs
        m["builtIn"] = builtIn
        for ((k, v) in unknownFields) if (!m.containsKey(k)) m[k] = v
        return m
    }

    companion object {
        val ALL_FIELDS: Set<TemplateField> = TemplateField.values().toSet()

        fun fromMap(m: Map<String, Any?>): ChannelTemplate? {
            val id = m.str("id").ifBlank { return null }
            val fields = m.stringList("fields").mapNotNull {
                runCatching { TemplateField.valueOf(it) }.getOrNull()
            }.toSet()
            val values = m.obj("values")?.let { channelFromMap(it) } ?: ChannelRecord(1, m.str("name"), 145_500_000L)
            val known = setOf("id", "name", "description", "fields", "values", "tags", "createdAtMs", "updatedAtMs", "builtIn")
            return ChannelTemplate(
                id = id,
                name = m.str("name", "Template"),
                description = m.str("description"),
                fields = fields,
                values = values,
                tags = m.stringList("tags"),
                createdAtMs = m.long("createdAtMs", System.currentTimeMillis()),
                updatedAtMs = m.long("updatedAtMs", System.currentTimeMillis()),
                builtIn = m.bool("builtIn", false),
                unknownFields = m.filterKeys { it !in known },
            )
        }

        fun builtInTemplates(): List<ChannelTemplate> {
            val now = System.currentTimeMillis()
            val defaultsFields = setOf(
                TemplateField.DUPLEX_OFFSET, TemplateField.MODULATION, TemplateField.POWER,
                TemplateField.RX_TONE, TemplateField.TX_TONE, TemplateField.STEP,
            )
            return listOf(
                ChannelTemplate("builtin_nfm_simplex", "NFM Simplex (no tone)", "12.5 kHz narrow FM, high power, no CTCSS forced", defaultsFields, ChannelRecord(1, "NFM", 145_500_000L, power = PowerLevel.HIGH, modulation = Modulation.NFM), builtIn = true, createdAtMs = now, updatedAtMs = now),
                ChannelTemplate("builtin_vhf_repeater", "2 m Repeater (-600 kHz)", "Negative 600 kHz shift, NFM — tone left to template choice (none preset)", defaultsFields - TemplateField.RX_TONE - TemplateField.TX_TONE, ChannelRecord(1, "RPT", 145_600_000L, duplex = Duplex.MINUS, offsetHz = 600_000L, modulation = Modulation.NFM), builtIn = true, createdAtMs = now, updatedAtMs = now),
                ChannelTemplate("builtin_uhf_repeater", "70 cm Repeater (-7.6 MHz)", "Negative 7.6 MHz shift, NFM — tones untouched unless selected", defaultsFields - TemplateField.RX_TONE - TemplateField.TX_TONE, ChannelRecord(1, "UHF", 438_500_000L, duplex = Duplex.MINUS, offsetHz = 7_600_000L, modulation = Modulation.NFM), builtIn = true, createdAtMs = now, updatedAtMs = now),
                ChannelTemplate("builtin_airband", "Airband AM (RX)", "AM wideband receive 118–137 MHz, RX-only flag", defaultsFields + TemplateField.RAW_FLAGS, ChannelRecord(1, "AIR", 121_500_000L, power = PowerLevel.LOW, modulation = Modulation.AM, rawFlags = 4), builtIn = true, createdAtMs = now, updatedAtMs = now),
                ChannelTemplate("builtin_pmr446", "PMR446 NFM", "NFM low power for PMR446 channels", setOf(TemplateField.MODULATION, TemplateField.POWER, TemplateField.STEP, TemplateField.SCAN_SKIP), ChannelRecord(1, "PMR", 446_006_250L, power = PowerLevel.LOW, modulation = Modulation.NFM, step = 5), builtIn = true, createdAtMs = now, updatedAtMs = now),
            )
        }
    }
}

fun channelToMap(c: ChannelRecord): MutableMap<String, Any?> = linkedMapOf(
    "index" to c.index, "name" to c.name, "rxHz" to c.rxHz, "txHz" to c.txHz,
    "duplex" to c.duplex.name, "offsetHz" to c.offsetHz, "power" to c.power.name,
    "modulation" to c.modulation.name, "rxTone" to c.rxTone.format(), "txTone" to c.txTone.format(),
    "zoneIds" to c.zoneIds.sorted(), "scanSkip" to c.scanSkip, "notes" to c.notes,
    "step" to c.step, "squelch" to c.squelch, "busyLockout" to c.busyLockout,
    "reverse" to c.reverse, "rawFlags" to c.rawFlags, "tonesByte" to c.tonesByte,
)

fun channelFromMap(m: Map<String, Any?>): ChannelRecord {
    val rx = m.long("rxHz", 145_500_000L)
    val duplex = runCatching { Duplex.valueOf(m.str("duplex", "NONE")) }.getOrDefault(Duplex.NONE)
    return ChannelRecord(
        index = m.int("index", 1),
        name = m.str("name", ""),
        rxHz = rx,
        txHz = m.long("txHz", rx),
        duplex = duplex,
        offsetHz = m.long("offsetHz", 0L),
        power = runCatching { PowerLevel.valueOf(m.str("power", "HIGH")) }.getOrDefault(PowerLevel.HIGH),
        modulation = runCatching { Modulation.valueOf(m.str("modulation", "FM")) }.getOrDefault(Modulation.FM),
        rxTone = SquelchTone.parse(m.str("rxTone", "")).getOrDefault(SquelchTone.None),
        txTone = SquelchTone.parse(m.str("txTone", "")).getOrDefault(SquelchTone.None),
        zoneIds = m.intList("zoneIds").toSet(),
        scanSkip = m.bool("scanSkip", false),
        notes = m.str("notes", ""),
        step = m.int("step", ChannelRecord.DEFAULT_STEP),
        squelch = m.int("squelch", ChannelRecord.SQ_GLOBAL),
        busyLockout = m.bool("busyLockout", false),
        reverse = m.bool("reverse", false),
        rawFlags = m.int("rawFlags", 0),
        tonesByte = m.int("tonesByte", 0),
    ).normalized()
}

data class ChannelMeta(
    val index: Int,
    val tags: List<String> = emptyList(),
    val notes: String = "",
    val groups: List<String> = emptyList(),
    val favorite: Boolean = false,
) {
    fun isEmpty(): Boolean = tags.isEmpty() && notes.isBlank() && groups.isEmpty() && !favorite
    fun toMap(): Map<String, Any?> = mapOf("index" to index, "tags" to tags, "notes" to notes, "groups" to groups, "favorite" to favorite)
    companion object {
        fun fromMap(m: Map<String, Any?>): ChannelMeta = ChannelMeta(
            index = m.int("index"), tags = m.stringList("tags"),
            notes = m.str("notes"), groups = m.stringList("groups"), favorite = m.bool("favorite"),
        )
    }
}

data class ChannelHistoryRecord(
    val timestampMs: Long,
    val label: String,
    val snapshot: ChannelRecord,
    val metaSnapshot: ChannelMeta? = null,
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "timestampMs" to timestampMs, "label" to label, "snapshot" to channelToMap(snapshot),
        "meta" to metaSnapshot?.toMap(),
    )
    companion object {
        fun fromMap(m: Map<String, Any?>): ChannelHistoryRecord? {
            val sm = m.obj("snapshot") ?: return null
            return ChannelHistoryRecord(
                timestampMs = m.long("timestampMs"), label = m.str("label"),
                snapshot = channelFromMap(sm),
                metaSnapshot = m.obj("meta")?.let { ChannelMeta.fromMap(it) },
            )
        }
    }
}

data class RecentEditRecord(val index: Int, val timestampMs: Long, val label: String)

/** Local-only per-channel metadata, history and recency ledger keyed by 1-based channel index. */
data class ChannelMetaBook(
    val metaByIndex: Map<Int, ChannelMeta> = emptyMap(),
    val historyByIndex: Map<Int, List<ChannelHistoryRecord>> = emptyMap(),
    val recentlyEdited: List<RecentEditRecord> = emptyList(),
) {
    fun metaFor(index: Int): ChannelMeta = metaByIndex[index] ?: ChannelMeta(index)
    val favoriteIndices: Set<Int> get() = metaByIndex.values.filter { it.favorite }.map { it.index }.toSet()

    fun allTags(): List<String> = metaByIndex.values.flatMap { it.tags }.distinct().sortedBy { it.lowercase(Locale.ROOT) }
    fun allGroups(): List<String> = metaByIndex.values.flatMap { it.groups }.distinct().sortedBy { it.lowercase(Locale.ROOT) }

    fun updateMeta(index: Int, label: String = "Metadata edit", transform: (ChannelMeta) -> ChannelMeta): ChannelMetaBook {
        if (index !in ChannelRecord.MIN_INDEX..ChannelRecord.MAX_INDEX) return this
        val updated = transform(metaFor(index)).copy(index = index)
        val nextMap = metaByIndex.toMutableMap()
        if (updated.isEmpty()) nextMap.remove(index) else nextMap[index] = updated
        val now = System.currentTimeMillis()
        val prevHistory = historyByIndex[index].orEmpty()
        val entry = ChannelHistoryRecord(now, label, ChannelRecord(index, "", 145_500_000L), updated)
        // Only store lightweight meta history entry in recentlyEdited; full channel snapshots added via recordChannelSnapshots.
        return copy(
            metaByIndex = nextMap,
            recentlyEdited = (listOf(RecentEditRecord(index, now, label)) + recentlyEdited.filterNot { it.index == index }).take(MAX_RECENT),
            historyByIndex = if (prevHistory.lastOrNull()?.label == label && now - prevHistory.last().timestampMs < 1500L) historyByIndex else {
                historyByIndex + (index to (prevHistory + entry).takeLast(MAX_HISTORY_PER_CHANNEL))
            },
        )
    }

    fun toggleFavorite(index: Int): ChannelMetaBook = updateMeta(index, "Favorite toggled") { it.copy(favorite = !it.favorite) }

    fun recordChannelEdits(
        before: Map<Int, ChannelRecord>,
        afterChannels: List<ChannelRecord>,
        label: String,
        nowMs: Long = System.currentTimeMillis(),
    ): ChannelMetaBook {
        var hist = historyByIndex
        val touched = mutableListOf<Int>()
        for (ch in afterChannels) {
            val b = before[ch.index]
            if (b == null || channelDiffFields(b, ch).isNotEmpty()) {
                val list = (hist[ch.index].orEmpty() + ChannelHistoryRecord(nowMs, label, ch.normalized())).takeLast(MAX_HISTORY_PER_CHANNEL)
                hist = hist + (ch.index to list)
                touched.add(ch.index)
            }
        }
        // Also record removals in history as tombstone label under their previous index
        val removed = before.keys - afterChannels.map { it.index }.toSet()
        for (idx in removed) {
            val old = before[idx] ?: continue
            val list = (hist[idx].orEmpty() + ChannelHistoryRecord(nowMs, "$label (removed)", old)).takeLast(MAX_HISTORY_PER_CHANNEL)
            hist = hist + (idx to list)
        }
        val nowRecents = touched.map { RecentEditRecord(it, nowMs, label) } + recentlyEdited.filterNot { it.index in touched }
        return copy(
            historyByIndex = hist,
            recentlyEdited = nowRecents.sortedByDescending { it.timestampMs }.take(MAX_RECENT),
        )
    }

    fun removeIndices(indices: Collection<Int>): ChannelMetaBook {
        val set = indices.toSet()
        return copy(
            metaByIndex = metaByIndex.filterKeys { it !in set },
            historyByIndex = historyByIndex.filterKeys { it !in set },
            recentlyEdited = recentlyEdited.filterNot { it.index in set },
        )
    }

    fun remapIndices(oldToNew: Map<Int, Int>): ChannelMetaBook {
        val newMeta = mutableMapOf<Int, ChannelMeta>()
        for ((idx, m) in metaByIndex) {
            val ni = oldToNew[idx] ?: idx
            newMeta[ni] = m.copy(index = ni)
        }
        val newHist = mutableMapOf<Int, List<ChannelHistoryRecord>>()
        for ((idx, h) in historyByIndex) {
            val ni = oldToNew[idx] ?: idx
            newHist[ni] = h.map { it.copy(snapshot = it.snapshot.copy(index = ni)) } + (newHist[ni] ?: emptyList())
        }
        return copy(
            metaByIndex = newMeta,
            historyByIndex = newHist,
            recentlyEdited = recentlyEdited.map { it.copy(index = oldToNew[it.index] ?: it.index) },
        )
    }

    fun toMap(): Map<String, Any?> = mapOf(
        "schema" to SCHEMA,
        "meta" to metaByIndex.values.sortedBy { it.index }.map { it.toMap() },
        "recentlyEdited" to recentlyEdited.map { mapOf("index" to it.index, "timestampMs" to it.timestampMs, "label" to it.label) },
        "history" to historyByIndex.entries.sortedBy { it.key }.associate { (k, v) -> k.toString() to v.map { it.toMap() } },
    )

    fun toJson(): String = MiniJson.stringify(toMap())

    companion object {
        const val SCHEMA = "ferrite-ultimate-channel-meta-v1"
        const val MAX_HISTORY_PER_CHANNEL = 50
        const val MAX_RECENT = 150

        fun fromMap(m: Map<String, Any?>): ChannelMetaBook {
            val metaList = m.list("meta").mapNotNull { it.asJsonObjectOrNull()?.let { o -> ChannelMeta.fromMap(o) } }.associateBy { it.index }
            val recents = m.list("recentlyEdited").mapNotNull { o ->
                (o as? Map<String, Any?>)?.let { RecentEditRecord(it.int("index"), it.long("timestampMs"), it.str("label")) }
            }.take(MAX_RECENT)
            val histObj = m.obj("history") ?: emptyMap()
            val hist = histObj.entries.mapNotNull { (k, v) ->
                val key = k.toIntOrNull() ?: return@mapNotNull null
                val arr = (v as? List<*>)?.mapNotNull { (it as? Map<String, Any?>)?.let { o -> ChannelHistoryRecord.fromMap(o) } } ?: emptyList()
                key to arr
            }.toMap()
            return ChannelMetaBook(metaList, hist, recents)
        }

        fun fromJson(json: String): ChannelMetaBook = fromMap(MiniJson.parseObject(json))
    }
}

enum class BandwidthFilter { ANY, NARROW, WIDE }
enum class ToneFilter { ANY, NONE, CTCSS, DCS, RX_TONE_SET, TX_TONE_SET, TX_TONE_EMPTY }
enum class RxOnlyFilter { ANY, WIRE_RX_ONLY_FLAG, NO_DUPLEX_SHIFT }

data class ChannelFilterSpec(
    val query: String = "",
    val nameQuery: String = "",
    val rxMinHz: Long? = null,
    val rxMaxHz: Long? = null,
    val txMinHz: Long? = null,
    val txMaxHz: Long? = null,
    val modulations: Set<Modulation> = emptySet(),
    val bandwidth: BandwidthFilter = BandwidthFilter.ANY,
    val powers: Set<PowerLevel> = emptySet(),
    val toneFilter: ToneFilter = ToneFilter.ANY,
    val ctcssTenthsHz: Int? = null,
    val dcsCode: Int? = null,
    val zoneId: Int? = null,
    val onlyUnzoned: Boolean = false,
    val rxOnlyFilter: RxOnlyFilter = RxOnlyFilter.ANY,
    val scanSkip: Boolean? = null,
    val busyLockout: Boolean? = null,
    val reverse: Boolean? = null,
    val duplexes: Set<Duplex> = emptySet(),
    val favoritesOnly: Boolean = false,
    val tags: Set<String> = emptySet(),
    val matchAllTags: Boolean = false,
    val group: String? = null,
    val hasNotes: Boolean? = null,
    val recentlyEditedOnly: Boolean = false,
    val onlyProblematic: Boolean = false,
) {
    val isActive: Boolean
        get() = query.isNotBlank() || nameQuery.isNotBlank() || rxMinHz != null || rxMaxHz != null ||
            txMinHz != null || txMaxHz != null || modulations.isNotEmpty() || bandwidth != BandwidthFilter.ANY ||
            powers.isNotEmpty() || toneFilter != ToneFilter.ANY || ctcssTenthsHz != null || dcsCode != null ||
            zoneId != null || onlyUnzoned || rxOnlyFilter != RxOnlyFilter.ANY || scanSkip != null || busyLockout != null ||
            reverse != null || duplexes.isNotEmpty() || favoritesOnly || tags.isNotEmpty() || group != null ||
            hasNotes != null || recentlyEditedOnly || onlyProblematic

    fun matches(ch: ChannelRecord, meta: ChannelMeta, recentlyIndices: Set<Int>, problematicIndices: Set<Int>): Boolean {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isNotEmpty()) {
            val hay = "${ch.name} ${ch.notes} ${ch.rxHz} ${meta.notes} ${meta.tags.joinToString(" ")} ${meta.groups.joinToString(" ")}".lowercase(Locale.ROOT)
            if (q.split(Regex("\\s+")).any { it !in hay }) return false
        }
        if (nameQuery.isNotBlank() && !ch.name.lowercase(Locale.ROOT).contains(nameQuery.trim().lowercase(Locale.ROOT))) return false
        if (rxMinHz != null && ch.rxHz < rxMinHz) return false
        if (rxMaxHz != null && ch.rxHz > rxMaxHz) return false
        if (txMinHz != null && ch.txHz < txMinHz) return false
        if (txMaxHz != null && ch.txHz > txMaxHz) return false
        if (modulations.isNotEmpty() && ch.modulation !in modulations) return false
        val narrow = ch.modulation.isNarrow || ch.modulation == Modulation.NFM || ch.modulation == Modulation.NAM
        if (bandwidth == BandwidthFilter.NARROW && !narrow) return false
        if (bandwidth == BandwidthFilter.WIDE && narrow) return false
        if (powers.isNotEmpty() && ch.power !in powers) return false
        when (toneFilter) {
            ToneFilter.ANY -> Unit
            ToneFilter.NONE -> if (ch.rxTone != SquelchTone.None || ch.txTone != SquelchTone.None) return false
            ToneFilter.CTCSS -> if (ch.rxTone !is SquelchTone.Ctcss && ch.txTone !is SquelchTone.Ctcss) return false
            ToneFilter.DCS -> if (ch.rxTone !is SquelchTone.Dcs && ch.txTone !is SquelchTone.Dcs) return false
            ToneFilter.RX_TONE_SET -> if (ch.rxTone == SquelchTone.None) return false
            ToneFilter.TX_TONE_SET -> if (ch.txTone == SquelchTone.None) return false
            ToneFilter.TX_TONE_EMPTY -> if (ch.txTone != SquelchTone.None) return false
        }
        if (ctcssTenthsHz != null) {
            val hit = (ch.rxTone as? SquelchTone.Ctcss)?.tenthsHz == ctcssTenthsHz || (ch.txTone as? SquelchTone.Ctcss)?.tenthsHz == ctcssTenthsHz
            if (!hit) return false
        }
        if (dcsCode != null) {
            val hit = (ch.rxTone as? SquelchTone.Dcs)?.code == dcsCode || (ch.txTone as? SquelchTone.Dcs)?.code == dcsCode
            if (!hit) return false
        }
        if (zoneId != null && zoneId !in ch.zoneIds) return false
        if (onlyUnzoned && ch.zoneIds.isNotEmpty()) return false
        if (rxOnlyFilter == RxOnlyFilter.WIRE_RX_ONLY_FLAG && (ch.rawFlags and 4) == 0) return false
        if (rxOnlyFilter == RxOnlyFilter.NO_DUPLEX_SHIFT && ch.duplex != Duplex.NONE) return false
        if (scanSkip != null && ch.scanSkip != scanSkip) return false
        if (busyLockout != null && ch.busyLockout != busyLockout) return false
        if (reverse != null && ch.reverse != reverse) return false
        if (duplexes.isNotEmpty() && ch.duplex !in duplexes) return false
        if (favoritesOnly && !meta.favorite) return false
        if (tags.isNotEmpty()) {
            val lower = meta.tags.map { it.lowercase(Locale.ROOT) }
            val ok = if (matchAllTags) tags.all { it.lowercase(Locale.ROOT) in lower } else tags.any { it.lowercase(Locale.ROOT) in lower }
            if (!ok) return false
        }
        if (group != null && meta.groups.none { it.equals(group, ignoreCase = true) }) return false
        val noteText = ch.notes + meta.notes
        if (hasNotes == true && noteText.isBlank()) return false
        if (hasNotes == false && noteText.isNotBlank()) return false
        if (recentlyEditedOnly && ch.index !in recentlyIndices) return false
        if (onlyProblematic && ch.index !in problematicIndices) return false
        return true
    }

    companion object {
        fun filter(
            channels: List<ChannelRecord>,
            spec: ChannelFilterSpec,
            book: ChannelMetaBook = ChannelMetaBook(),
            problematic: Set<Int> = emptySet(),
        ): List<ChannelRecord> {
            val recent = book.recentlyEdited.map { it.index }.toSet()
            if (!spec.isActive) return channels
            return channels.filter { spec.matches(it, book.metaFor(it.index), recent, problematic) }
        }
    }
}

enum class ChannelSortField { INDEX, NAME, RX_HZ, TX_HZ, MODULATION, POWER, RX_TONE, TX_TONE, ZONE, SCAN_SKIP, STEP, FAVORITE }

data class SortCriterion(val field: ChannelSortField, val ascending: Boolean = true)

object ChannelSorter {
    fun sort(
        channels: List<ChannelRecord>,
        criteria: List<SortCriterion>,
        book: ChannelMetaBook = ChannelMetaBook(),
    ): List<ChannelRecord> {
        if (criteria.isEmpty()) return channels.sortedBy { it.index }
        return channels.sortedWith(Comparator { a, b ->
            for (c in criteria) {
                val cmp: Int = when (c.field) {
                    ChannelSortField.INDEX -> a.index.compareTo(b.index)
                    ChannelSortField.NAME -> a.name.compareTo(b.name, ignoreCase = true)
                    ChannelSortField.RX_HZ -> a.rxHz.compareTo(b.rxHz)
                    ChannelSortField.TX_HZ -> a.txHz.compareTo(b.txHz)
                    ChannelSortField.MODULATION -> a.modulation.name.compareTo(b.modulation.name)
                    ChannelSortField.POWER -> a.power.ordinal.compareTo(b.power.ordinal)
                    ChannelSortField.RX_TONE -> a.rxTone.format().compareTo(b.rxTone.format())
                    ChannelSortField.TX_TONE -> a.txTone.format().compareTo(b.txTone.format())
                    ChannelSortField.ZONE -> (a.zoneIds.minOrNull() ?: Int.MAX_VALUE).compareTo(b.zoneIds.minOrNull() ?: Int.MAX_VALUE)
                    ChannelSortField.SCAN_SKIP -> a.scanSkip.compareTo(b.scanSkip)
                    ChannelSortField.STEP -> a.step.compareTo(b.step)
                    ChannelSortField.FAVORITE -> book.metaFor(a.index).favorite.compareTo(book.metaFor(b.index).favorite)
                }
                if (cmp != 0) return@Comparator if (c.ascending) cmp else -cmp
            }
            a.index.compareTo(b.index)
        })
    }
}

enum class SmartNameStyle { BAND_MODE, FREQ_BAND, ZONE_SEQUENCE, CALLSIGN_BAND, CUSTOM_PATTERN }

object SmartChannelNaming {
    fun bandShort(rxHz: Long): String = when (rxHz) {
        in 1_800_000L..3_500_000L -> "160m"
        in 3_500_000L..7_000_000L -> "80m"
        in 7_000_000L..10_500_000L -> "40m"
        in 14_000_000L..18_500_000L -> "20m"
        in 21_000_000L..30_000_000L -> "10m"
        in 26_965_000L..27_405_000L -> "CB"
        in 50_000_000L..54_000_000L -> "6m"
        in 87_500_000L..108_000_000L -> "BC"
        in 118_000_000L..137_000_000L -> "AIR"
        in 136_000_000L..174_000_000L -> "2m"
        in 400_000_000L..470_000_000L -> "70cm"
        in 1_240_000_000L..1_300_000_000L -> "23cm"
        else -> "RF"
    }

    fun generate(
        ch: ChannelRecord,
        style: SmartNameStyle,
        zoneNames: Map<Int, String> = emptyMap(),
        sequenceInZone: Int? = null,
        customPattern: String = "{band}{mod}{n}",
    ): String {
        val band = bandShort(ch.rxHz).uppercase(Locale.US)
        val mod = ch.modulation.name
        val baseName = ch.name.uppercase(Locale.US).replace(Regex("[^A-Z0-9]"), "").take(6)
        val callSignLike = baseName.ifBlank { "CH" }
        val zone = zoneNames[ch.zoneIds.minOrNull()]?.uppercase(Locale.US)?.replace(Regex("[^A-Z0-9]"), "")?.take(5).orEmpty()
        val n = (sequenceInZone ?: ch.index).toString()
        val freqShort = String.format(Locale.US, "%.2f", ch.rxHz / 1_000_000.0).replace(".", "")
        val raw = when (style) {
            SmartNameStyle.BAND_MODE -> "$band-$mod"
            SmartNameStyle.FREQ_BAND -> "$band$freqShort"
            SmartNameStyle.ZONE_SEQUENCE -> (if (zone.isNotEmpty()) "$zone$n" else "${band}C$n")
            SmartNameStyle.CALLSIGN_BAND -> "$callSignLike$band"
            SmartNameStyle.CUSTOM_PATTERN -> customPattern
                .replace("{band}", band)
                .replace("{mod}", mod)
                .replace("{freq}", String.format(Locale.US, "%.3f", ch.rxHz / 1_000_000.0))
                .replace("{f}", freqShort)
                .replace("{name}", ch.name)
                .replace("{n}", n)
                .replace("{zone}", zone)
        }
        val clean = raw.uppercase(Locale.US).map { c ->
            if (c in 'A'..'Z' || c in '0'..'9' || c == '-' || c == '_' || c == '.') c else '-'
        }.joinToString("").take(ChannelRecord.MAX_NAME_LEN).trim('-')
        return clean.ifEmpty { "CH${ch.index}".take(16) }
    }
}

data class ChannelDuplicateGroup(
    val reason: String,
    val channels: List<ChannelRecord>,
    val exactMatch: Boolean,
)

enum class ChannelConflictType {
    DUPLICATE_SLOT_INDEX, SAME_RX_CONFLICTING_SHIFT, SAME_RX_CONFLICTING_TONES,
    DUPLICATE_NAME, VALIDATION_ERROR, VALIDATION_WARNING,
}

data class ChannelConflict(
    val type: ChannelConflictType,
    val indices: List<Int>,
    val detail: String,
    val isError: Boolean,
)

object ChannelAnalyzer {
    fun findDuplicates(channels: List<ChannelRecord>): List<ChannelDuplicateGroup> {
        val out = mutableListOf<ChannelDuplicateGroup>()
        // Exact duplicates (frequency + TX + mode + tones)
        channels.groupBy {
            listOf(it.rxHz, it.txHz, it.modulation.wireId, it.modulation.isNarrow, it.rxTone.format(), it.txTone.format(), it.duplex.name)
        }.values.filter { it.size > 1 }.forEach { grp ->
            out += ChannelDuplicateGroup("Identical RX/TX, mode and tones", grp.sortedBy { it.index }, exactMatch = true)
        }
        // Same RX but differing tone/TX settings (partial overlap)
        val exactSets = out.flatMap { g -> g.channels.map { it.index } }.toSet()
        channels.filter { it.index !in exactSets || true }.groupBy { it.rxHz }.values.filter { it.size > 1 }.forEach { grp ->
            val alreadyExact = out.any { g -> g.exactMatch && g.channels.map { it.index }.toSet() == grp.map { it.index }.toSet() }
            if (!alreadyExact) {
                out += ChannelDuplicateGroup("Same RX frequency ${formatMhzPlain(grp.first().rxHz)} MHz with differing settings", grp.sortedBy { it.index }, exactMatch = false)
            }
        }
        return out.sortedByDescending { it.exactMatch }
    }

    fun findConflicts(channels: List<ChannelRecord>, zones: List<ZoneRecord>): List<ChannelConflict> {
        val out = mutableListOf<ChannelConflict>()
        channels.groupBy { it.index }.filter { it.value.size > 1 }.forEach { (idx, grp) ->
            out += ChannelConflict(ChannelConflictType.DUPLICATE_SLOT_INDEX, listOf(idx), "Slot #$idx used by ${grp.size} channel entries", isError = true)
        }
        channels.groupBy { it.rxHz }.filter { it.value.size > 1 }.forEach { (_, grp) ->
            val shifts = grp.map { Triple(it.duplex, it.offsetHz, it.txHz) }.distinct()
            if (shifts.size > 1) {
                val distinctPairs = grp.map { it.duplex to it.offsetHz }.distinct()
                // Flag conflicting TX targets on the same RX channel frequency only when offsets disagree AND it isn't just an offset-less variant
                if (distinctPairs.size > 1 && shifts.size > 1 && grp.map { it.txHz }.distinct().size > 1) {
                    out += ChannelConflict(
                        ChannelConflictType.SAME_RX_CONFLICTING_SHIFT,
                        grp.map { it.index }.sorted(),
                        "Same RX ${formatMhzPlain(grp.first().rxHz)} MHz but different TX targets: ${grp.map { formatMhzPlain(it.txHz) }.distinct().joinToString(", ")} MHz",
                        isError = false,
                    )
                }
            }
        }
        val distinctChannels = channels.distinctBy { it.index }
        distinctChannels.groupBy { it.name.trim().lowercase(Locale.ROOT) }.filter { it.key.isNotEmpty() && it.value.size > 1 }.forEach { (_, grp) ->
            out += ChannelConflict(
                ChannelConflictType.DUPLICATE_NAME,
                grp.map { it.index }.sorted(),
                "Duplicate name '${grp.first().name}' on channels ${grp.joinToString { "#" + it.index }}",
                isError = false,
            )
        }
        val validation = ChannelValidator.validateForWrite(distinctChannels, zones)
        for (issue in validation.issues) {
            out += ChannelConflict(
                if (issue.severity == com.rt950pro.repo.ValidationSeverity.ERROR) ChannelConflictType.VALIDATION_ERROR else ChannelConflictType.VALIDATION_WARNING,
                listOf(issue.index),
                issue.message,
                isError = issue.severity == com.rt950pro.repo.ValidationSeverity.ERROR,
            )
        }
        return out.distinctBy { Triple(it.type, it.indices, it.detail) }
    }

    fun problematicChannelIndices(conflicts: List<ChannelConflict>): Set<Int> =
        conflicts.filter { it.isError }.flatMap { it.indices }.toSet()

    fun compareTwo(a: ChannelRecord, b: ChannelRecord): List<FieldComparison> {
        val fields = listOf(
            Triple("index", a.index.toString(), b.index.toString()),
            Triple("name", a.name, b.name),
            Triple("rxMHz", formatMhzPlain(a.rxHz), formatMhzPlain(b.rxHz)),
            Triple("txMHz", formatMhzPlain(a.txHz), formatMhzPlain(b.txHz)),
            Triple("duplex", a.duplex.name, b.duplex.name),
            Triple("offsetMHz", formatMhzPlain(a.offsetHz), formatMhzPlain(b.offsetHz)),
            Triple("modulation", a.modulation.name, b.modulation.name),
            Triple("power", a.power.name, b.power.name),
            Triple("rxTone", a.rxTone.format().ifEmpty { "—" }, b.rxTone.format().ifEmpty { "—" }),
            Triple("txTone", a.txTone.format().ifEmpty { "—" }, b.txTone.format().ifEmpty { "—" }),
            Triple("zones", a.zoneIds.sorted().joinToString(","), b.zoneIds.sorted().joinToString(",")),
            Triple("scanSkip", a.scanSkip.toString(), b.scanSkip.toString()),
            Triple("step", ChannelRecord.STEP_KHZ_LABELS.getOrElse(a.step) { a.step.toString() }, ChannelRecord.STEP_KHZ_LABELS.getOrElse(b.step) { b.step.toString() }),
            Triple("squelch", a.squelch.toString(), b.squelch.toString()),
            Triple("busyLockout", a.busyLockout.toString(), b.busyLockout.toString()),
            Triple("reverse", a.reverse.toString(), b.reverse.toString()),
            Triple("rawFlags", "0x${a.rawFlags.toString(16)}", "0x${b.rawFlags.toString(16)}"),
            Triple("notes", a.notes, b.notes),
        )
        return fields.map { (f, va, vb) -> FieldComparison(f, va, vb, va == vb) }
    }
}

data class FieldComparison(val field: String, val a: String, val b: String, val equal: Boolean)

fun channelDiffFields(a: ChannelRecord, b: ChannelRecord): List<String> =
    ChannelAnalyzer.compareTwo(a, b).filterNot { it.equal || it.field == "index" }.map { it.field }

private fun formatMhzPlain(hz: Long): String = String.format(Locale.US, "%.5f", hz / 1_000_000.0).trimEnd('0').trimEnd('.')

data class SlotOperationResult(
    val codeplug: RadioCodeplug,
    val changedIndices: List<Int> = emptyList(),
    val oldToNewIndex: Map<Int, Int> = emptyMap(),
    val error: String? = null,
) {
    val ok: Boolean get() = error == null
}

object ChannelOperations {
    /** First N free 1-based channel slots starting at startFrom, never overlapping each other. */
    fun freeSlots(existing: Collection<ChannelRecord>, count: Int, startFrom: Int = 1): List<Int> {
        val used = existing.map { it.index }.toHashSet()
        val result = mutableListOf<Int>()
        var candidate = startFrom.coerceAtLeast(1)
        while (result.size < count && candidate <= ChannelRecord.MAX_INDEX) {
            if (candidate !in used) result.add(candidate)
            candidate++
        }
        return result
    }

    fun duplicate(
        codeplug: RadioCodeplug,
        sourceIndices: Collection<Int>,
        explicitTargetSlots: List<Int>? = null,
        nameSuffix: String = " CP",
        overwriteConfirmed: Boolean = false,
    ): SlotOperationResult {
        val srcs = codeplug.channels.filter { it.index in sourceIndices }.sortedBy { it.index }
        if (srcs.isEmpty()) return SlotOperationResult(codeplug, error = "No source channels selected")
        val existingByIdx = codeplug.channels.associateBy { it.index }
        val targets: List<Int> = if (explicitTargetSlots != null) {
            if (explicitTargetSlots.size != srcs.size) return SlotOperationResult(codeplug, error = "Target slot count must match source count")
            if (explicitTargetSlots.any { it !in ChannelRecord.MIN_INDEX..ChannelRecord.MAX_INDEX }) {
                return SlotOperationResult(codeplug, error = "Target slot out of range 1..4000")
            }
            if (explicitTargetSlots.size != explicitTargetSlots.distinct().size) {
                return SlotOperationResult(codeplug, error = "Target slots contain duplicates")
            }
            val occupied = explicitTargetSlots.filter { it in existingByIdx }
            if (occupied.isNotEmpty() && !overwriteConfirmed) {
                return SlotOperationResult(codeplug, error = "Target slots already occupied: ${occupied.take(8).joinToString()}" + if (occupied.size > 8) "…" else "")
            }
            explicitTargetSlots
        } else {
            val free = freeSlots(codeplug.channels, srcs.size)
            if (free.size < srcs.size) return SlotOperationResult(codeplug, error = "Not enough free channel slots (${free.size}/${srcs.size})")
            free
        }
        val newOnes = srcs.zip(targets).map { (src, t) ->
            src.copy(index = t, name = (src.name.take((16 - nameSuffix.length).coerceAtLeast(1)) + nameSuffix)).normalized()
        }
        val mergedMap = (codeplug.channels.filterNot { it.index in targets } + newOnes).associateBy { it.index }
        val merged = mergedMap.values.sortedBy { it.index }
        val hydrated = RadioRepository.hydrateZoneMembership(merged, codeplug.zones)
        val mapping = srcs.map { it.index }.zip(targets).toMap()
        return SlotOperationResult(hydrated, targets.sorted(), mapping)
    }

    fun copyToSlots(
        codeplug: RadioCodeplug,
        sourceIndices: List<Int>,
        targetSlots: List<Int>,
        overwriteConfirmed: Boolean = false,
    ): SlotOperationResult {
        if (sourceIndices.isEmpty() || targetSlots.isEmpty()) return SlotOperationResult(codeplug, error = "No channels or target slots specified")
        if (targetSlots.any { it !in ChannelRecord.MIN_INDEX..ChannelRecord.MAX_INDEX }) return SlotOperationResult(codeplug, error = "Target slot out of range 1..4000")
        val occupied = targetSlots.filter { t -> codeplug.channels.any { it.index == t } }
        if (occupied.isNotEmpty() && !overwriteConfirmed) {
            return SlotOperationResult(codeplug, error = "Target slots already occupied (confirm overwrite): ${occupied.take(8).joinToString()}")
        }
        val srcByIdx = codeplug.channels.associateBy { it.index }
        val replacements = mutableListOf<ChannelRecord>()
        for (i in targetSlots.indices) {
            val src = srcByIdx[sourceIndices[i % sourceIndices.size]] ?: continue
            replacements.add(src.copy(index = targetSlots[i]).normalized())
        }
        val mergedMap = (codeplug.channels.filterNot { it.index in targetSlots } + replacements).associateBy { it.index }
        val hydrated = RadioRepository.hydrateZoneMembership(mergedMap.values.sortedBy { it.index }, codeplug.zones)
        return SlotOperationResult(hydrated, targetSlots.sorted())
    }

    fun moveToSlots(
        codeplug: RadioCodeplug,
        sourceIndices: List<Int>,
        targetSlots: List<Int>,
        overwriteConfirmed: Boolean = false,
    ): SlotOperationResult {
        if (sourceIndices.isEmpty()) return SlotOperationResult(codeplug, error = "No channels selected to move")
        if (sourceIndices.size != targetSlots.size) return SlotOperationResult(codeplug, error = "Target slot count must match selected channel count")
        if (targetSlots.any { it !in ChannelRecord.MIN_INDEX..ChannelRecord.MAX_INDEX }) return SlotOperationResult(codeplug, error = "Target slot out of range 1..4000")
        val srcSet = sourceIndices.toSet()
        val outsideOccupants = targetSlots.filter { t -> t !in srcSet && codeplug.channels.any { it.index == t } }
        if (outsideOccupants.isNotEmpty() && !overwriteConfirmed) {
            return SlotOperationResult(codeplug, error = "Target slots occupied by other channels: ${outsideOccupants.take(8).joinToString()}")
        }
        val moved = codeplug.channels.filter { it.index in srcSet }.sortedBy { it.index }
        val oldToNew = moved.map { it.index }.zip(targetSlots).toMap()
        val newByIdx = mutableMapOf<Int, ChannelRecord>()
        for (ch in codeplug.channels) {
            when {
                ch.index in srcSet -> Unit // placed below
                ch.index in targetSlots -> if (overwriteConfirmed) Unit // displaced
                else -> newByIdx[ch.index] = ch
            }
        }
        moved.forEachIndexed { i, ch -> newByIdx[targetSlots[i]] = ch.copy(index = targetSlots[i]).normalized() }
        val mergedList = newByIdx.values.sortedBy { it.index }
        val updatedZones = updateZonesForRenumber(codeplug.zones, oldToNew, displacedRemoved = targetSlots.filter { it !in srcSet }.toSet())
        val hydrated = RadioRepository.hydrateZoneMembership(mergedList, updatedZones)
        return SlotOperationResult(hydrated, targetSlots.sorted(), oldToNew)
    }

    /**
     * Reorders selected channels to the given ordered index list by RENUMBERING radio slot numbers.
     * Also remaps zone priorityChannels and channelIndices and returns old->new index mapping for meta book.
     */
    fun renumberOrdered(codeplug: RadioCodeplug, orderedExistingChannels: List<ChannelRecord>): SlotOperationResult {
        val oldByIdx = codeplug.channels.associateBy { it.index }
        if (orderedExistingChannels.map { it.index }.toSet() != oldByIdx.keys) {
            return SlotOperationResult(codeplug, error = "Reordered list must contain exactly the existing channel set")
        }
        val oldToNew = mutableMapOf<Int, Int>()
        val renumbered = orderedExistingChannels.mapIndexed { i, ch ->
            val newIdx = i + 1
            oldToNew[ch.index] = newIdx
            ch.copy(index = newIdx)
        }
        val updatedZones = updateZonesForRenumber(codeplug.zones, oldToNew, displacedRemoved = emptySet())
        val hydrated = RadioRepository.hydrateZoneMembership(renumbered, updatedZones)
        return SlotOperationResult(hydrated, hydrated.channels.map { it.index }, oldToNew)
    }

    private fun updateZonesForRenumber(zones: List<ZoneRecord>, oldToNew: Map<Int, Int>, displacedRemoved: Set<Int>): List<ZoneRecord> {
        return zones.map { z ->
            val newPrio = z.priorityChannels.map { p ->
                when {
                    p == null -> null
                    p in oldToNew -> oldToNew[p]
                    p in displacedRemoved -> null
                    else -> p
                }
            }
            val newIndices = z.channelIndices.mapNotNull { ci -> oldToNew[ci] ?: if (ci in displacedRemoved) null else ci }.distinct().sorted()
            z.copy(priorityChannels = newPrio, channelIndices = newIndices)
        }
    }
}

data class GeneratorDefaults(
    val modulation: Modulation = Modulation.NFM,
    val power: PowerLevel = PowerLevel.HIGH,
    val rxTone: SquelchTone = SquelchTone.None,
    val txTone: SquelchTone = SquelchTone.None,
    val duplex: Duplex = Duplex.NONE,
    val offsetHz: Long = 0L,
    val namePrefix: String = "",
    val zoneId: Int? = null,
    val scanSkip: Boolean = false,
)

data class ParsedFreqLine(
    val lineNumber: Int,
    val rawLine: String,
    val channel: ChannelRecord?,
    val error: String? = null,
    val duplicateOfLine: Int? = null,
)

data class FrequencyListPreview(
    val lines: List<ParsedFreqLine>,
    val assignedChannels: List<ChannelRecord>,
    val errors: List<ParsedFreqLine>,
    val duplicateLines: List<ParsedFreqLine>,
    val existingIndexCollisions: Int,
)

object FrequencyListGenerator {
    /** Parses user frequency list lines into validated channels with a preview before adding. */
    fun preview(
        text: String,
        defaults: GeneratorDefaults = GeneratorDefaults(),
        existing: List<ChannelRecord> = emptyList(),
        zones: List<ZoneRecord> = emptyList(),
        startSlot: Int = 1,
        smartStyle: SmartNameStyle? = null,
    ): FrequencyListPreview {
        val parsed = mutableListOf<ParsedFreqLine>()
        val seenFreqSig = mutableMapOf<String, Int>()
        for ((idx, rawLine) in text.lineSequence().withIndex()) {
            val lineNo = idx + 1
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("//")) continue
            val ch = parseLine(trimmed, defaults)
            if (ch.isFailure) {
                parsed += ParsedFreqLine(lineNo, trimmed, null, ch.exceptionOrNull()?.message ?: "Parse error")
                continue
            }
            val c = ch.getOrThrow()
            val sig = "${c.rxHz}/${c.txHz}/${c.modulation.name}/${c.rxTone.format()}/${c.txTone.format()}"
            val dupOf = seenFreqSig[sig]
            if (dupOf == null) seenFreqSig[sig] = lineNo
            parsed += ParsedFreqLine(lineNo, trimmed, c, duplicateOfLine = dupOf)
        }

        val usedSlots = existing.map { it.index }.toMutableSet()
        val zoneMap = zones.associate { it.id to it.name }
        val assigned = mutableListOf<ChannelRecord>()
        val finalLines = parsed.map { pl ->
            val c = pl.channel ?: return@map pl
            var slot = maxOf(1, startSlot)
            while (slot in usedSlots && slot <= ChannelRecord.MAX_INDEX) slot++
            if (slot > ChannelRecord.MAX_INDEX) {
                return@map pl.copy(error = "No free channel slots left", channel = null)
            }
            usedSlots.add(slot)
            val zoneIds = if (defaults.zoneId != null) setOf(defaults.zoneId) else emptySet()
            var withName = c.copy(index = slot, zoneIds = zoneIds, scanSkip = defaults.scanSkip).normalized()
            if (defaults.namePrefix.isNotBlank() || smartStyle != null) {
                withName = if (defaults.namePrefix.isNotBlank()) {
                    val seq = assigned.count { it.zoneIds == zoneIds } + 1
                    (defaults.namePrefix + seq).take(ChannelRecord.MAX_NAME_LEN)
                } else {
                    SmartChannelNaming.generate(withName, smartStyle!!, zoneMap, assigned.size + 1)
                }.let { withName.copy(name = it) }
            }
            assigned.add(withName)
            pl.copy(channel = withName)
        }
        val valid = finalLines.filter { it.error == null && it.duplicateOfLine == null }
        val dups = finalLines.filter { it.duplicateOfLine != null && it.error == null }
        val errs = finalLines.filter { it.error != null }
        return FrequencyListPreview(
            lines = finalLines,
            assignedChannels = valid.mapNotNull { it.channel },
            errors = errs,
            duplicateLines = dups,
            existingIndexCollisions = 0,
        )
    }

    fun commit(existingCodeplug: RadioCodeplug, preview: FrequencyListPreview): RadioCodeplug {
        val merged = (existingCodeplug.channels + preview.assignedChannels).sortedBy { it.index }
        return RadioRepository.hydrateZoneMembership(merged, existingCodeplug.zones)
    }

    fun parseLine(line: String, defaults: GeneratorDefaults = GeneratorDefaults()): Result<ChannelRecord> {
        // Optional `name` after `:` or `=` token like name=XYZ
        var work = line.trim()
        var explicitName: String? = null
        val colonIdx = work.indexOf(" : ")
        if (colonIdx > 0) {
            explicitName = work.substring(colonIdx + 3).trim()
            work = work.substring(0, colonIdx).trim()
        } else {
            val nameEq = Regex("""(?:^|\s)name=(?:"([^"]+)"|(\S+))""", RegexOption.IGNORE_CASE).find(work)
            if (nameEq != null) {
                explicitName = (nameEq.groupValues[1].ifEmpty { nameEq.groupValues[2] }).trim()
                work = (work.removeRange(nameEq.range).trim())
            }
        }
        val tokens = work.split(Regex("[,;\\s]+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return Result.failure(IllegalArgumentException("Empty line"))

        fun parseFreqToken(tok: String): Long? {
            val t = tok.trim().uppercase(Locale.US)
            return when {
                t.endsWith("KHZ") -> t.dropLast(3).replace(',', '.').toDoubleOrNull()?.let { Math.round(it * 1_000.0) }
                t.endsWith("MHZ") -> t.dropLast(3).replace(',', '.').toDoubleOrNull()?.let { Math.round(it * 1_000_000.0) }
                t.endsWith("HZ") -> t.dropLast(2).replace(',', '.').toDoubleOrNull()?.let { Math.round(it) }
                else -> {
                    val v = t.replace(',', '.').toDoubleOrNull() ?: return null
                    // Frequencies < 2000 are MHz; larger values are Hz
                    if (v < 2000.0) Math.round(v * 1_000_000.0) else Math.round(v)
                }
            }
        }

        val firstFreq = parseFreqToken(tokens[0])
            ?: return Result.failure(IllegalArgumentException("Invalid frequency '${tokens[0]}'"))
        if (firstFreq < ChannelRecord.MIN_FREQ_HZ || firstFreq > ChannelRecord.MAX_FREQ_HZ) {
            return Result.failure(IllegalArgumentException("Frequency ${formatMhzPlain(firstFreq)} MHz outside 0.1–1300 MHz"))
        }

        var rxHz = firstFreq
        var txHz: Long? = null
        var duplex = defaults.duplex
        var offsetHz = defaults.offsetHz
        var modulation = defaults.modulation
        var power = defaults.power
        var rxTone = defaults.rxTone
        var txTone = defaults.txTone
        val rest = tokens.drop(1)
        val restNames = mutableListOf<String>()
        for (tok in rest) {
            val up = tok.uppercase(Locale.US)
            when {
                up in listOf("FM", "NFM", "AM", "USB", "LSB", "CW", "WFM", "NAM") ->
                    modulation = Modulation.valueOf(up)
                up in listOf("LOW", "L", "PWR_LOW") -> power = PowerLevel.LOW
                up in listOf("MID", "M", "PWR_MID") -> power = PowerLevel.MID
                up in listOf("HIGH", "H", "PWR_HIGH") -> power = PowerLevel.HIGH
                up.startsWith("TX:") -> {
                    val f = parseFreqToken(tok.substring(3)) ?: return Result.failure(IllegalArgumentException("Invalid TX frequency '$tok'"))
                    txHz = f
                }
                up.startsWith("DUPLEX=") -> {
                    duplex = runCatching { Duplex.valueOf(up.removePrefix("DUPLEX=")) }.getOrElse {
                        return Result.failure(IllegalArgumentException("Unknown duplex '$tok'"))
                    }
                }
                up.startsWith("TONE:") || up.startsWith("T:") -> {
                    val s = SquelchTone.parse(tok.substringAfter(':')).getOrElse {
                        return Result.failure(IllegalArgumentException("Invalid tone '$tok'"))
                    }
                    rxTone = s; txTone = s
                }
                up.startsWith("RX:") && tok.length > 3 && (tok[3].isDigit() || tok[3] == 'D') -> {
                    val st = SquelchTone.parse(tok.substring(3)).getOrNull()
                    if (st != null) rxTone = st else {
                        val f = parseFreqToken(tok.substring(3)) ?: return Result.failure(IllegalArgumentException("Invalid token '$tok'"))
                        rxHz = f
                    }
                }
                (up.startsWith("+") || up.startsWith("-")) && up.length > 1 -> {
                    val offHz = parseFreqToken(up.substring(1)) ?: return Result.failure(IllegalArgumentException("Invalid offset '$tok'"))
                    offsetHz = offHz
                    duplex = if (up.startsWith("+")) Duplex.PLUS else Duplex.MINUS
                }
                SquelchTone.parse(tok).isSuccess && (tok.startsWith("D") || (tok.contains('.') && tok.removePrefix("-").toDoubleOrNull()?.let { it in 60.0..260.0 } == true)) -> {
                    val st = SquelchTone.parse(tok).getOrThrow()
                    // Bare tone sets TX tone only unless rxTone was explicitly requested via TONE:
                    txTone = st
                    if (defaults.rxTone != SquelchTone.None) rxTone = defaults.rxTone
                }
                up.startsWith("RPT:") -> {
                    val off = parseFreqToken(tok.substring(4)) ?: return Result.failure(IllegalArgumentException("Invalid offset '$tok'"))
                    offsetHz = off; duplex = Duplex.MINUS
                }
                else -> {
                    val f = parseFreqToken(tok)
                    if (f != null && f in 1_000_000L..1_300_000_000L && txHz == null && duplex == Duplex.NONE && !up.startsWith("T:")) {
                        txHz = f
                    } else {
                        restNames.add(tok)
                    }
                }
            }
        }
        if (duplex == Duplex.NONE && txHz != null && txHz != rxHz) {
            duplex = if (txHz > rxHz) Duplex.PLUS else Duplex.MINUS
            offsetHz = kotlin.math.abs(txHz - rxHz)
        }
        if (duplex == Duplex.SPLIT && txHz != null) {
            offsetHz = kotlin.math.abs(txHz - rxHz)
        }
        val autoName = if (!explicitName.isNullOrBlank()) explicitName
            else if (restNames.isNotEmpty()) restNames.joinToString(" ")
            else {
                val mb = when (firstFreq) {
                    in 136_000_000L..174_000_000L -> "2M"
                    in 400_000_000L..470_000_000L -> "70CM"
                    else -> "CH"
                }
                "$mb-${(firstFreq / 10_000L) % 100000}"
            }
        val rec = ChannelRecord(
            index = 1,
            name = autoName.take(ChannelRecord.MAX_NAME_LEN),
            rxHz = rxHz,
            txHz = txHz ?: firstFreq,
            duplex = duplex,
            offsetHz = offsetHz,
            power = power,
            modulation = modulation,
            rxTone = rxTone,
            txTone = txTone,
        ).normalized()
        return Result.success(rec)
    }
}

/** Generates evenly spaced frequency lists for band exploration or channel creation. */
object FrequencyListMath {
    fun generateRange(startHz: Long, endHz: Long, stepHz: Long, maxItems: Int = 4000): List<Long> {
        require(stepHz > 0L) { "Step must be positive" }
        require(startHz in ChannelRecord.MIN_FREQ_HZ..ChannelRecord.MAX_FREQ_HZ && endHz <= ChannelRecord.MAX_FREQ_HZ) { "Range outside 0.1–1300 MHz" }
        val lo = minOf(startHz, endHz)
        val hi = maxOf(startHz, endHz)
        val count = ((hi - lo) / stepHz + 1).coerceAtMost(maxItems.toLong()).toInt()
        return List(count) { lo + it * stepHz }
    }
}
