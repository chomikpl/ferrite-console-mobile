package com.rt950pro.repo.ultimate

import com.rt950pro.repo.ChannelRecord
import com.rt950pro.repo.RadioCodeplug
import com.rt950pro.repo.RadioRepository
import com.rt950pro.repo.RadioWireCodec
import com.rt950pro.repo.ValidationSeverity
import com.rt950pro.repo.ZoneRecord
import java.util.Locale

private fun parseZoneImportRecord(text: String): ByteArray? {
    val clean = text.trim().replace(" ", "").replace(":", "")
    if (clean.length % 2 != 0) return null
    val result = ByteArray(clean.length / 2)
    for (i in result.indices) {
        val high = clean[i * 2].digitToIntOrNull(16) ?: return null
        val low = clean[i * 2 + 1].digitToIntOrNull(16) ?: return null
        result[i] = ((high shl 4) or low).toByte()
    }
    return result
}

/**
 * Local-only zone presentation and multi-zone organisation metadata.
 *
 * IMPORTANT HARDWARE REALITY:
 * The RT-950 Pro / Ferrite wire zone record (26 bytes) has NO channel list. Radio zone membership on air
 * comes solely from each channel's single 16-bit `zone` field (`zoneIds.minOrNull()` on encode, `wireZone + 1` on decode).
 * Colors, icons, descriptions, favorites, display order, custom in-zone channel ordering and extra local
 * memberships live here locally and are NEVER written to radio zone records.
 */
data class ZoneMeta(
    val zoneId: Int,
    val colorArgb: Long? = null,
    val icon: String = "",
    val description: String = "",
    val favorite: Boolean = false,
    val localExtraChannelIndices: List<Int> = emptyList(),
    val customChannelOrder: List<Int> = emptyList(),
    val unknownFields: Map<String, Any?> = emptyMap(),
) {
    fun isEmpty(): Boolean = colorArgb == null && icon.isBlank() && description.isBlank() &&
        !favorite && localExtraChannelIndices.isEmpty() && customChannelOrder.isEmpty()

    fun toMap(): MutableMap<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        m["zoneId"] = zoneId
        m["colorArgb"] = colorArgb
        m["icon"] = icon
        m["description"] = description
        m["favorite"] = favorite
        m["localExtraChannelIndices"] = localExtraChannelIndices.distinct().sorted()
        m["customChannelOrder"] = customChannelOrder.distinct()
        for ((k, v) in unknownFields) if (!m.containsKey(k)) m[k] = v
        return m
    }

    companion object {
        fun fromMap(m: Map<String, Any?>): ZoneMeta {
            val id = m.int("zoneId")
            val known = setOf("zoneId", "colorArgb", "icon", "description", "favorite", "localExtraChannelIndices", "customChannelOrder")
            val color = when (val v = m["colorArgb"]) {
                is Number -> v.toLong()
                is String -> v.toLongOrNull() ?: v.removePrefix("#").toLongOrNull(16)?.let { it or 0xFF000000L }
                else -> null
            }
            return ZoneMeta(
                zoneId = id,
                colorArgb = color?.let { it and 0xFFFFFFFFL },
                icon = m.str("icon"),
                description = m.str("description"),
                favorite = m.bool("favorite"),
                localExtraChannelIndices = m.intList("localExtraChannelIndices").distinct().sorted(),
                customChannelOrder = m.intList("customChannelOrder").distinct(),
                unknownFields = m.filterKeys { it !in known },
            )
        }
    }
}

data class ZoneMetaBook(
    val metaByZoneId: Map<Int, ZoneMeta> = emptyMap(),
    /** Local presentation order of zone IDs (never renumbers radio zone IDs). */
    val zoneDisplayOrder: List<Int> = emptyList(),
    val unknownFields: Map<String, Any?> = emptyMap(),
) {
    fun metaFor(zoneId: Int): ZoneMeta = metaByZoneId[zoneId] ?: ZoneMeta(zoneId)

    fun updateMeta(zoneId: Int, transform: (ZoneMeta) -> ZoneMeta): ZoneMetaBook {
        if (zoneId !in ZoneRecord.MIN_ID..ZoneRecord.MAX_ID) return this
        val updated = transform(metaFor(zoneId)).copy(zoneId = zoneId)
        val next = metaByZoneId.toMutableMap()
        if (updated.isEmpty()) next.remove(zoneId) else next[zoneId] = updated
        return copy(metaByZoneId = next)
    }

    fun toggleFavorite(zoneId: Int): ZoneMetaBook = updateMeta(zoneId) { it.copy(favorite = !it.favorite) }

    fun orderedZoneIds(existingZoneIds: Collection<Int>): List<Int> {
        val existing = existingZoneIds.toSet()
        val inOrder = zoneDisplayOrder.filter { it in existing }.distinct()
        val rest = existing.filter { it !in inOrder.toSet() }.sorted()
        return inOrder + rest
    }

    /** Applies custom local channel order within a zone (extra members appended unless in custom order). */
    fun orderChannelIndices(zoneId: Int, baseIndices: List<Int>, localExtras: List<Int> = emptyList()): List<Int> {
        val meta = metaFor(zoneId)
        val pool = (baseIndices + meta.localExtraChannelIndices.filter { it in localExtras.ifEmpty { meta.localExtraChannelIndices } })
            .distinct()
        val custom = meta.customChannelOrder.filter { it in pool.toSet() }.distinct()
        val rest = pool.filter { it !in custom.toSet() }
        return custom + rest
    }

    fun removeZoneIds(ids: Collection<Int>): ZoneMetaBook {
        val set = ids.toSet()
        return copy(metaByZoneId = metaByZoneId.filterKeys { it !in set }, zoneDisplayOrder = zoneDisplayOrder.filter { it !in set })
    }

    fun remapZoneIds(oldToNew: Map<Int, Int>): ZoneMetaBook {
        val nextMeta = mutableMapOf<Int, ZoneMeta>()
        for ((oldId, m) in metaByZoneId) {
            val nid = oldToNew[oldId] ?: oldId
            nextMeta[nid] = m.copy(zoneId = nid)
        }
        return copy(
            metaByZoneId = nextMeta,
            zoneDisplayOrder = zoneDisplayOrder.map { oldToNew[it] ?: it }.distinct(),
        )
    }

    fun remapChannelIndices(oldToNew: Map<Int, Int>): ZoneMetaBook {
        val next = metaByZoneId.mapValues { (_, m) ->
            m.copy(
                localExtraChannelIndices = m.localExtraChannelIndices.map { oldToNew[it] ?: it }.distinct().sorted(),
                customChannelOrder = m.customChannelOrder.map { oldToNew[it] ?: it }.distinct(),
            )
        }
        return copy(metaByZoneId = next)
    }

    fun toMap(): MutableMap<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        m["schema"] = SCHEMA
        m["meta"] = metaByZoneId.values.sortedBy { it.zoneId }.map { it.toMap() }
        m["zoneDisplayOrder"] = zoneDisplayOrder
        for ((k, v) in unknownFields) if (!m.containsKey(k)) m[k] = v
        return m
    }

    fun toJson(pretty: Boolean = false): String = MiniJson.stringify(toMap(), pretty)

    companion object {
        const val SCHEMA = "ferrite-ultimate-zone-meta-v1"
        fun fromMap(m: Map<String, Any?>): ZoneMetaBook {
            val metas = m.list("meta").mapNotNull { (it as? Map<*, *>)?.let { raw ->
                @Suppress("UNCHECKED_CAST")
                ZoneMeta.fromMap(raw as Map<String, Any?>)
            } }.filter { it.zoneId in ZoneRecord.MIN_ID..ZoneRecord.MAX_ID }.associateBy { it.zoneId }
            val known = setOf("schema", "meta", "zoneDisplayOrder")
            return ZoneMetaBook(
                metaByZoneId = metas,
                zoneDisplayOrder = m.intList("zoneDisplayOrder").distinct(),
                unknownFields = m.filterKeys { it !in known },
            )
        }
        fun fromJson(json: String): ZoneMetaBook = fromMap(MiniJson.parseObject(json))
    }
}

enum class ZoneSortField { ID, NAME, CHANNEL_COUNT, FAVORITE, COLOR }
data class ZoneSortCriterion(val field: ZoneSortField, val ascending: Boolean = true)

enum class ZoneIssueSeverity { ERROR, WARNING, INFO }

data class ZoneIssue(
    val zoneId: Int,
    val kind: String,
    val field: String,
    val severity: ZoneIssueSeverity,
    val message: String,
)

data class ZoneDuplicateGroup(val kind: String, val zoneIds: List<Int>, val detail: String)

data class ZoneRelationship(
    val zoneId: Int,
    val wirePrimaryChannelIndices: List<Int>,
    val hydratedChannelIndices: List<Int>,
    val localExtraChannelIndices: List<Int>,
    val channelsWhoseOtherZoneListsThis: List<Int>,
    val missingChannelIndices: List<Int>,
    val exceedsWireCap: Boolean,
    val notes: List<String>,
)

data class ZoneOperationResult(
    val codeplug: RadioCodeplug,
    val metaBook: ZoneMetaBook = ZoneMetaBook(),
    val error: String? = null,
    val changedZoneIds: List<Int> = emptyList(),
) {
    val ok: Boolean get() = error == null
}

object ZoneOperations {

    fun nextFreeZoneId(zones: List<ZoneRecord>): Int? {
        val used = zones.map { it.id }.toSet()
        return (ZoneRecord.MIN_ID..ZoneRecord.MAX_ID).firstOrNull { it !in used }
    }

    private fun wireNameAscii(name: String): String {
        val trimmed = name.trim()
        val clean = buildString {
            for (c in trimmed) {
                if (length >= ZoneRecord.MAX_NAME_LEN) break
                append(if (c.code in 0x20..0x7E) c else '-')
            }
        }
        return clean
    }

    fun uniqueZoneName(base: String, existingNames: Collection<String>): String {
        val clean = wireNameAscii(base).ifBlank { "ZONE" }
        val existingUpper = existingNames.map { it.uppercase(Locale.ROOT) }.toSet()
        if (clean.uppercase(Locale.ROOT) !in existingUpper) return clean
        for (n in 2..999) {
            val suffix = " $n"
            val candidate = clean.take(ZoneRecord.MAX_NAME_LEN - suffix.length).trimEnd() + suffix
            if (candidate.uppercase(Locale.ROOT) !in existingUpper) return candidate
        }
        return clean
    }

    fun createZone(
        codeplug: RadioCodeplug,
        metaBook: ZoneMetaBook,
        name: String,
        initialChannelIndices: List<Int> = emptyList(),
        makePrimaryWireMembers: Boolean = false,
    ): ZoneOperationResult {
        val clean = wireNameAscii(name)
        if (clean.isBlank()) return ZoneOperationResult(codeplug, metaBook, error = "Zone name must not be empty")
        val id = nextFreeZoneId(codeplug.zones)
            ?: return ZoneOperationResult(codeplug, metaBook, error = "Maximum number of zones (${ZoneRecord.MAX_ID}) reached")
        val existingIds = codeplug.channels.map { it.index }.toSet()
        val validCh = initialChannelIndices.filter { it in existingIds }.distinct().sorted()
        val newZone = ZoneRecord(id = id, name = clean, channelIndices = validCh).normalized()
        val zones = (codeplug.zones + newZone).sortedBy { it.id }
        val channels = if (makePrimaryWireMembers && validCh.isNotEmpty()) {
            codeplug.channels.map { ch ->
                if (ch.index in validCh.toSet()) ch.copy(zoneIds = setOf(id)) else ch
            }
        } else codeplug.channels
        val hydrated = RadioRepository.hydrateZoneMembership(channels, zones)
        val newMeta = metaBook.copy(
            zoneDisplayOrder = (metaBook.zoneDisplayOrder + id).distinct(),
        ).updateMeta(id) { it.copy(localExtraChannelIndices = if (makePrimaryWireMembers) emptyList() else validCh) }
        return ZoneOperationResult(hydrated, newMeta, changedZoneIds = listOf(id))
    }

    fun renameZone(codeplug: RadioCodeplug, zoneId: Int, newName: String): ZoneOperationResult {
        val clean = wireNameAscii(newName)
        if (clean.isBlank()) return ZoneOperationResult(codeplug, error = "Zone name must not be empty")
        if (codeplug.zones.none { it.id == zoneId }) return ZoneOperationResult(codeplug, error = "Zone #$zoneId not found")
        val zones = codeplug.zones.map { if (it.id == zoneId) it.copy(name = clean) else it }
        return ZoneOperationResult(codeplug.copy(zones = zones), changedZoneIds = listOf(zoneId))
    }

    /**
     * Deletes a zone record. Channels whose primary wire zone was this zone become unassigned on the wire
     * unless `reassignPrimaryToZoneId` is supplied; local-only metadata for the zone is also removed.
     */
    fun deleteZone(
        codeplug: RadioCodeplug,
        metaBook: ZoneMetaBook,
        zoneId: Int,
        reassignPrimaryToZoneId: Int? = null,
    ): ZoneOperationResult {
        if (codeplug.zones.none { it.id == zoneId }) return ZoneOperationResult(codeplug, metaBook, error = "Zone #$zoneId not found")
        if (reassignPrimaryToZoneId != null && codeplug.zones.none { it.id == reassignPrimaryToZoneId }) {
            return ZoneOperationResult(codeplug, metaBook, error = "Reassign target zone #$reassignPrimaryToZoneId does not exist")
        }
        val channels = codeplug.channels.map { ch ->
            val ids = ch.zoneIds.filter { it != zoneId }.toMutableSet()
            if (ch.zoneIds.minOrNull() == zoneId && reassignPrimaryToZoneId != null) {
                ids.add(reassignPrimaryToZoneId)
            }
            ch.copy(zoneIds = ids)
        }
        val chByIdx = channels.associateBy { it.index }
        val zones = codeplug.zones.filter { it.id != zoneId }.map { z ->
            val kept = z.channelIndices.filter { idx -> chByIdx[idx]?.let { z.id in it.zoneIds } == true }
            val keptSet = kept.toSet()
            val prio = z.priorityChannels.map { p -> if (p in keptSet || p !in chByIdx) p else p }
            z.copy(channelIndices = kept, priorityChannels = listOf(prio.getOrNull(0), prio.getOrNull(1)))
        }
        val hydrated = RadioRepository.hydrateZoneMembership(channels, zones)
        return ZoneOperationResult(hydrated, metaBook.removeZoneIds(listOf(zoneId)), changedZoneIds = listOf(zoneId))
    }

    fun updateZoneSettings(
        codeplug: RadioCodeplug,
        zoneId: Int,
        scanAll: Boolean? = null,
        shown: Boolean? = null,
        byDistance: Boolean? = null,
        resume: Int? = null,
        dwell: Int? = null,
        priorityChannels: List<Int?>? = null,
    ): ZoneOperationResult {
        val target = codeplug.zones.firstOrNull { it.id == zoneId }
            ?: return ZoneOperationResult(codeplug, error = "Zone #$zoneId not found")
        val updated = target.copy(
            scanAll = scanAll ?: target.scanAll,
            shown = shown ?: target.shown,
            byDistance = byDistance ?: target.byDistance,
            resume = resume ?: target.resume,
            dwell = dwell ?: target.dwell,
            priorityChannels = (priorityChannels ?: target.priorityChannels).take(2).let { list ->
                if (list.size < 2) list + List(2 - list.size) { null } else list
            },
        )
        val zones = codeplug.zones.map { if (it.id == zoneId) updated else it }
        return ZoneOperationResult(codeplug.copy(zones = zones), changedZoneIds = listOf(zoneId))
    }

    fun duplicateZone(
        codeplug: RadioCodeplug,
        metaBook: ZoneMetaBook,
        sourceZoneId: Int,
        newName: String? = null,
        copyMembersAsLocalOnly: Boolean = true,
    ): ZoneOperationResult {
        val src = codeplug.zones.firstOrNull { it.id == sourceZoneId }
            ?: return ZoneOperationResult(codeplug, metaBook, error = "Zone #$sourceZoneId not found")
        val newId = nextFreeZoneId(codeplug.zones)
            ?: return ZoneOperationResult(codeplug, metaBook, error = "Maximum number of zones (${ZoneRecord.MAX_ID}) reached")
        val name = uniqueZoneName(newName?.takeIf { it.isNotBlank() } ?: src.name, codeplug.zones.map { it.name })
        val primaryMembers = codeplug.channels.filter { ch -> ch.zoneIds.minOrNull() == sourceZoneId }.map { it.index }
        val extraMembers = metaBook.metaFor(sourceZoneId).localExtraChannelIndices
        val allMembers = (primaryMembers + src.channelIndices + extraMembers).distinct().sorted()
        val newZone = src.copy(id = newId, name = name, channelIndices = allMembers).normalized()
        val copiedMeta = metaBook.metaFor(sourceZoneId).copy(
            zoneId = newId,
            favorite = false,
            localExtraChannelIndices = if (copyMembersAsLocalOnly) allMembers else extraMembers.filter { it in primaryMembers.toSet() },
            customChannelOrder = metaBook.metaFor(sourceZoneId).customChannelOrder.filter { it in allMembers.toSet() },
        )
        val hydrated = RadioRepository.hydrateZoneMembership(codeplug.channels, (codeplug.zones + newZone).sortedBy { it.id })
        val nextMeta = metaBook.copy(
            metaByZoneId = (metaBook.metaByZoneId + (newId to copiedMeta)),
            zoneDisplayOrder = run {
                val ord = if (metaBook.zoneDisplayOrder.contains(sourceZoneId)) metaBook.zoneDisplayOrder else metaBook.orderedZoneIds(codeplug.zones.map { it.id })
                val idx = ord.indexOf(sourceZoneId)
                if (idx >= 0) ord.toMutableList().also { it.add(idx + 1, newId) } else ord + newId
            }.distinct(),
        )
        return ZoneOperationResult(hydrated, nextMeta, changedZoneIds = listOf(newId))
    }

    /**
     * Assigns channels to a zone.
     * - [asPrimaryWireZone] = true -> sets the channel's wire primary zone (zoneIds = {zoneId}); programmable into radio zone field.
     * - [asPrimaryWireZone] = false -> adds local-only membership in ZoneMeta.localExtraChannelIndices; radio zone record unchanged.
     */
    fun assignChannels(
        codeplug: RadioCodeplug,
        metaBook: ZoneMetaBook,
        zoneId: Int,
        channelIndices: Collection<Int>,
        asPrimaryWireZone: Boolean,
    ): ZoneOperationResult {
        val zone = codeplug.zones.firstOrNull { it.id == zoneId }
            ?: return ZoneOperationResult(codeplug, metaBook, error = "Zone #$zoneId not found")
        val valid = channelIndices.distinct().filter { idx -> codeplug.channels.any { it.index == idx } }
        val invalid = channelIndices.distinct() - valid.toSet()
        if (invalid.isNotEmpty()) return ZoneOperationResult(codeplug, metaBook, error = "Unknown channel indices: ${invalid.take(10).joinToString()}")
        if (asPrimaryWireZone) {
            val ch = codeplug.channels.map { c -> if (c.index in valid.toSet()) c.copy(zoneIds = setOf(zoneId)) else c }
            val zones = codeplug.zones.map { z ->
                if (z.id == zoneId) z.copy(channelIndices = (z.channelIndices + valid).distinct().sorted())
                else z.copy(channelIndices = z.channelIndices.filter { it !in valid.toSet() })
            }
            val hydrated = RadioRepository.hydrateZoneMembership(ch, zones)
            return ZoneOperationResult(hydrated, metaBook, changedZoneIds = listOf(zoneId))
        } else {
            val updatedMeta = metaBook.updateMeta(zoneId) { m ->
                m.copy(
                    localExtraChannelIndices = (m.localExtraChannelIndices + valid).distinct().sorted(),
                    customChannelOrder = (m.customChannelOrder + valid).distinct(),
                )
            }
            val zones = codeplug.zones.map { z ->
                if (z.id == zoneId) z.copy(channelIndices = (z.channelIndices + valid).distinct().sorted()) else z
            }
            return ZoneOperationResult(codeplug.copy(zones = zones), updatedMeta, changedZoneIds = listOf(zoneId))
        }
    }

    fun removeChannels(
        codeplug: RadioCodeplug,
        metaBook: ZoneMetaBook,
        zoneId: Int,
        channelIndices: Collection<Int>,
        clearPrimaryWireZone: Boolean = false,
    ): ZoneOperationResult {
        val zone = codeplug.zones.firstOrNull { it.id == zoneId }
            ?: return ZoneOperationResult(codeplug, metaBook, error = "Zone #$zoneId not found")
        val set = channelIndices.toSet()
        val ch = codeplug.channels.map { c ->
            if (c.index !in set) c else {
                val nextIds = c.zoneIds.filter { it != zoneId }.toSet()
                if (clearPrimaryWireZone && c.zoneIds.minOrNull() == zoneId) c.copy(zoneIds = emptySet())
                else c.copy(zoneIds = nextIds)
            }
        }
        val zones = codeplug.zones.map { z ->
            if (z.id == zoneId) {
                val remaining = z.channelIndices.filterNot { it in set }
                val prio = z.priorityChannels.map { p -> if (p in set) null else p }
                z.copy(channelIndices = remaining, priorityChannels = listOf(prio.getOrNull(0), prio.getOrNull(1)))
            } else z
        }
        val updatedMeta = metaBook.updateMeta(zoneId) { m ->
            m.copy(
                localExtraChannelIndices = m.localExtraChannelIndices.filterNot { it in set },
                customChannelOrder = m.customChannelOrder.filterNot { it in set },
            )
        }
        val hydrated = RadioRepository.hydrateZoneMembership(ch, zones)
        return ZoneOperationResult(hydrated, updatedMeta, changedZoneIds = listOf(zoneId))
    }

    /** Local custom order of a zone's channel view (never renumbers radio channel slots). */
    fun reorderChannelsInZoneLocal(
        metaBook: ZoneMetaBook,
        zoneId: Int,
        newOrderedChannelIndices: List<Int>,
    ): ZoneMetaBook {
        val updated = metaBook.updateMeta(zoneId) { m -> m.copy(customChannelOrder = newOrderedChannelIndices.distinct()) }
        return updated
    }

    /** Moves one channel up (-1) or down (+1) inside the zone's effective local order. */
    fun moveChannelWithinZoneLocal(
        codeplug: RadioCodeplug,
        metaBook: ZoneMetaBook,
        zoneId: Int,
        channelIndex: Int,
        delta: Int,
    ): ZoneMetaBook {
        val base = zoneDisplayMembers(codeplug, metaBook, zoneId)
        val from = base.indexOf(channelIndex)
        if (from < 0) return metaBook
        val to = (from + delta).coerceIn(0, base.size - 1)
        if (to == from) return metaBook
        val mutable = base.toMutableList()
        mutable.removeAt(from)
        mutable.add(to, channelIndex)
        return reorderChannelsInZoneLocal(metaBook, zoneId, mutable)
    }

    fun zoneDisplayMembers(codeplug: RadioCodeplug, metaBook: ZoneMetaBook, zoneId: Int): List<Int> {
        val zone = codeplug.zones.firstOrNull { it.id == zoneId } ?: return emptyList()
        val primary = codeplug.channels.filter { it.zoneIds.minOrNull() == zoneId }.map { it.index }
        val base = (zone.channelIndices + primary).distinct().sorted()
        val validExtras = metaBook.metaFor(zoneId).localExtraChannelIndices.filter { idx -> codeplug.channels.any { it.index == idx } }
        return metaBook.orderChannelIndices(zoneId, base, validExtras)
    }

    /** Sets local zone display order (list of zone IDs). Radio zone numbers untouched. */
    fun setLocalZoneDisplayOrder(metaBook: ZoneMetaBook, orderedZoneIds: List<Int>): ZoneMetaBook =
        metaBook.copy(zoneDisplayOrder = orderedZoneIds.distinct())

    /** Renumbers zone IDs on the wire model (1..N contiguous) and remaps channel zoneIds + local meta. Explicit user action. */
    fun renumberZones(codeplug: RadioCodeplug, metaBook: ZoneMetaBook, orderedZoneIds: List<Int>): ZoneOperationResult {
        val existingIds = codeplug.zones.map { it.id }.toSet()
        if (orderedZoneIds.toSet() != existingIds || orderedZoneIds.size != codeplug.zones.size) {
            return ZoneOperationResult(codeplug, metaBook, error = "Zone order must contain each existing zone ID exactly once")
        }
        val oldToNew = orderedZoneIds.withIndex().associate { (i, oldId) -> oldId to (i + 1) }
        val reorderedZones = orderedZoneIds.map { oldId -> codeplug.zones.first { it.id == oldId }.copy(id = oldToNew[oldId]!!) }
        val channels = codeplug.channels.map { ch -> ch.copy(zoneIds = ch.zoneIds.mapNotNull { oldToNew[it] }.toSet()) }
        val hydrated = RadioRepository.hydrateZoneMembership(channels, reorderedZones)
        val nextMeta = metaBook.remapZoneIds(oldToNew).copy(zoneDisplayOrder = orderedZoneIds.map { oldToNew[it]!! })
        return ZoneOperationResult(hydrated, nextMeta, changedZoneIds = orderedZoneIds.map { oldToNew[it]!! })
    }

    fun searchAndSortZones(
        codeplug: RadioCodeplug,
        metaBook: ZoneMetaBook,
        query: String = "",
        onlyFavorites: Boolean = false,
        sort: List<ZoneSortCriterion> = listOf(ZoneSortCriterion(ZoneSortField.ID)),
        applyLocalDisplayOrder: Boolean = false,
    ): List<ZoneRecord> {
        val q = query.trim().lowercase(Locale.ROOT)
        val idOrder = metaBook.orderedZoneIds(codeplug.zones.map { it.id })
        val base = if (applyLocalDisplayOrder && sort.isEmpty()) {
            codeplug.zones.sortedBy { idOrder.indexOf(it.id).let { idx -> if (idx < 0) Int.MAX_VALUE else idx } }
        } else codeplug.zones
        val filtered = base.filter { z ->
            val m = metaBook.metaFor(z.id)
            val favOk = !onlyFavorites || m.favorite
            val qOk = q.isEmpty() || z.name.lowercase(Locale.ROOT).contains(q) ||
                z.id.toString() == q || m.description.lowercase(Locale.ROOT).contains(q) ||
                m.icon.lowercase(Locale.ROOT).contains(q)
            favOk && qOk
        }
        if (sort.isEmpty()) return filtered
        val comparator = Comparator<ZoneRecord> { a, b ->
            for (s in sort) {
                val cmp: Int = when (s.field) {
                    ZoneSortField.ID -> a.id.compareTo(b.id)
                    ZoneSortField.NAME -> a.name.lowercase(Locale.ROOT).compareTo(b.name.lowercase(Locale.ROOT))
                    ZoneSortField.CHANNEL_COUNT -> zoneDisplayMembers(codeplug, metaBook, a.id).size
                        .compareTo(zoneDisplayMembers(codeplug, metaBook, b.id).size)
                    ZoneSortField.FAVORITE -> metaBook.metaFor(b.id).favorite.compareTo(metaBook.metaFor(a.id).favorite)
                    ZoneSortField.COLOR -> (metaBook.metaFor(a.id).colorArgb ?: Long.MAX_VALUE)
                        .compareTo(metaBook.metaFor(b.id).colorArgb ?: Long.MAX_VALUE)
                }
                val adjusted = if (s.ascending) cmp else -cmp
                if (adjusted != 0) return@Comparator adjusted
            }
            a.id.compareTo(b.id)
        }
        return filtered.sortedWith(comparator)
    }

    fun detectDuplicates(codeplug: RadioCodeplug): List<ZoneDuplicateGroup> {
        val out = mutableListOf<ZoneDuplicateGroup>()
        codeplug.zones.groupBy { it.name.trim().lowercase(Locale.ROOT) }
            .filter { it.key.isNotEmpty() && it.value.size > 1 }
            .forEach { (_, grp) ->
                out += ZoneDuplicateGroup("DUPLICATE_NAME", grp.map { it.id }.sorted(), "Duplicate zone name '${grp.first().name}'")
            }
        // Identical member set + settings (ignoring name/id)
        codeplug.zones.groupBy { z ->
            val primary = codeplug.channels.filter { it.zoneIds.minOrNull() == z.id }.map { it.index }.sorted()
            listOf(primary, z.scanAll, z.shown, z.byDistance, z.resume, z.dwell, z.priorityChannels).toString()
        }.values.filter { it.size > 1 }.forEach { grp ->
            out += ZoneDuplicateGroup("IDENTICAL_CONTENT", grp.map { it.id }.sorted(), "Zones ${grp.joinToString { "#" + it.id }} have identical primary membership and settings")
        }
        return out
    }

    fun validate(
        codeplug: RadioCodeplug,
        metaBook: ZoneMetaBook = ZoneMetaBook(),
        checkWireLimits: Boolean = true,
    ): List<ZoneIssue> {
        val issues = mutableListOf<ZoneIssue>()
        val chByIndex = codeplug.channels.associateBy { it.index }
        val seenIds = mutableSetOf<Int>()
        for (z in codeplug.zones) {
            if (z.id !in ZoneRecord.MIN_ID..ZoneRecord.MAX_ID) {
                issues += ZoneIssue(z.id, "BAD_ID", "id", ZoneIssueSeverity.ERROR, "Zone ID ${z.id} outside ${ZoneRecord.MIN_ID}..${ZoneRecord.MAX_ID}")
            }
            if (!seenIds.add(z.id)) {
                issues += ZoneIssue(z.id, "DUPLICATE_ID", "id", ZoneIssueSeverity.ERROR, "Duplicate zone ID #${z.id}")
            }
            if (z.name.isBlank()) {
                issues += ZoneIssue(z.id, "EMPTY_NAME", "name", ZoneIssueSeverity.ERROR, "Zone #${z.id} name is blank")
            }
            if (z.name.length > ZoneRecord.MAX_NAME_LEN) {
                issues += ZoneIssue(z.id, "NAME_TOO_LONG", "name", ZoneIssueSeverity.ERROR, "Zone name '${z.name}' exceeds ${ZoneRecord.MAX_NAME_LEN} characters")
            }
            if (z.name.any { it.code !in 0x20..0x7E }) {
                issues += ZoneIssue(z.id, "NON_ASCII_NAME", "name", ZoneIssueSeverity.WARNING, "Zone name '${z.name}' contains non-ASCII characters; wire replaces them with '-'")
            }
            val members = zoneDisplayMembers(codeplug, metaBook, z.id)
            val primaryCount = codeplug.channels.count { it.zoneIds.minOrNull() == z.id }
            if (checkWireLimits && primaryCount > ZoneRecord.MAX_CHANNELS_PER_ZONE) {
                issues += ZoneIssue(z.id, "ZONE_FULL_256", "channels", ZoneIssueSeverity.ERROR,
                    "Zone #${z.id} has $primaryCount primary channels; radio firmware allows at most ${ZoneRecord.MAX_CHANNELS_PER_ZONE} per zone (CHAN-35)")
            }
            if (z.channelIndices.size > ZoneRecord.MAX_CHANNELS_PER_ZONE) {
                issues += ZoneIssue(z.id, "HYDRATED_OVER_256", "channelIndices", if (checkWireLimits) ZoneIssueSeverity.WARNING else ZoneIssueSeverity.INFO,
                    "Zone #${z.id} hydrated list has ${z.channelIndices.size} entries (>256); local multi-zone views are not written to the radio")
            }
            val missing = members.filter { it !in chByIndex }
            if (missing.isNotEmpty()) {
                issues += ZoneIssue(z.id, "MISSING_CHANNEL", "channelIndices", ZoneIssueSeverity.WARNING,
                    "Zone #${z.id} references missing channel indices: ${missing.take(12).joinToString()}")
            }
            if (z.resume !in 0..12) {
                issues += ZoneIssue(z.id, "BAD_RESUME", "resume", ZoneIssueSeverity.ERROR, "Zone resume value ${z.resume} out of range 0..12")
            }
            if (z.dwell !in 0..255) {
                issues += ZoneIssue(z.id, "BAD_DWELL", "dwell", ZoneIssueSeverity.ERROR, "Zone dwell value ${z.dwell} out of range 0..255")
            }
            val p0 = z.priorityChannels.getOrNull(0)
            val p1 = z.priorityChannels.getOrNull(1)
            if (p0 != null && p1 != null && p0 == p1) {
                issues += ZoneIssue(z.id, "DUPLICATE_PRIORITY", "priorityChannels", ZoneIssueSeverity.WARNING, "Priority 1 and priority 2 both point to channel #$p0")
            }
            for (p in listOf(p0, p1).filterNotNull()) {
                if (p !in chByIndex) {
                    issues += ZoneIssue(z.id, "PRIORITY_NOT_FOUND", "priorityChannels", ZoneIssueSeverity.WARNING, "Priority channel #$p does not exist")
                }
            }
            val meta = metaBook.metaFor(z.id)
            val invalidExtras = meta.localExtraChannelIndices.filter { it !in chByIndex }
            if (invalidExtras.isNotEmpty()) {
                issues += ZoneIssue(z.id, "META_EXTRA_MISSING", "localExtraChannelIndices", ZoneIssueSeverity.INFO,
                    "Local extra membership references missing channels: ${invalidExtras.take(8).joinToString()}")
            }
        }
        for (zid in metaBook.metaByZoneId.keys) {
            if (codeplug.zones.none { it.id == zid }) {
                issues += ZoneIssue(zid, "ORPHAN_META", "meta", ZoneIssueSeverity.INFO, "Metadata exists for non-existent zone #$zid")
            }
        }
        return issues
    }

    fun inspectRelationships(codeplug: RadioCodeplug, metaBook: ZoneMetaBook, zoneId: Int): ZoneRelationship? {
        val zone = codeplug.zones.firstOrNull { it.id == zoneId } ?: return null
        val primary = codeplug.channels.filter { it.zoneIds.minOrNull() == zoneId }.map { it.index }.sorted()
        val allChIndices = codeplug.channels.map { it.index }.toSet()
        val extras = metaBook.metaFor(zoneId).localExtraChannelIndices.filter { it in allChIndices }
        val hydrated = zone.channelIndices
        val otherLists = hydrated.filter { it !in primary.toSet() && it in allChIndices }
        val missing = ((hydrated + extras) - allChIndices).distinct().sorted()
        val notes = listOf(
            "Wire primary zone (radio channel 'zone' field, zoneIds.minOrNull): ${primary.size} channels",
            "Local extra memberships (ZoneMetaBook only, never sent to radio): ${extras.size} channels",
            "Hydrated zone.channelIndices (union of channel.zoneIds and local list, ${hydrated.size} entries)",
        )
        return ZoneRelationship(
            zoneId = zoneId,
            wirePrimaryChannelIndices = primary,
            hydratedChannelIndices = hydrated,
            localExtraChannelIndices = extras.sorted(),
            channelsWhoseOtherZoneListsThis = otherLists.sorted(),
            missingChannelIndices = missing,
            exceedsWireCap = primary.size > ZoneRecord.MAX_CHANNELS_PER_ZONE,
            notes = notes,
        )
    }

    /** Exports selected zones + full member channel records as a standalone JSON document preserving unknown fields. */
    fun exportZonesJson(
        codeplug: RadioCodeplug,
        metaBook: ZoneMetaBook,
        zoneIds: Collection<Int>,
        exportedAtIso: String,
    ): String {
        val selected = codeplug.zones.filter { it.id in zoneIds.toSet() }.sortedBy { it.id }
        val memberIndices = selected.flatMap { zoneDisplayMembers(codeplug, metaBook, it.id) }.toSet() +
            codeplug.channels.filter { it.zoneIds.any { zid -> zid in zoneIds } }.map { it.index }
        val root = linkedMapOf<String, Any?>(
            "format" to "ferrite-zone-export",
            "version" to 1,
            "saved" to exportedAtIso,
            "zones" to selected.map { z ->
                linkedMapOf<String, Any?>(
                    "number" to z.id,
                    "name" to z.name,
                    "record" to RadioWireCodec.encodeZone(z).toHexLower(),
                    "channelIndices" to z.channelIndices,
                    "members" to zoneDisplayMembers(codeplug, metaBook, z.id),
                    "meta" to metaBook.metaFor(z.id).toMap(),
                )
            },
            "channels" to codeplug.channels.filter { it.index in memberIndices }.sortedBy { it.index }.map { c ->
                linkedMapOf<String, Any?>(
                    "number" to c.index,
                    "name" to c.name,
                    "record" to RadioWireCodec.encodeChannel(c).toHexLower(),
                    "model" to channelToMap(c),
                )
            },
        )
        return MiniJson.stringify(root, pretty = true)
    }

    data class ZoneImportPreview(
        val zones: List<ZoneRecord>,
        val channels: List<ChannelRecord>,
        val metaBook: ZoneMetaBook,
        val errors: List<String>,
        val warnings: List<String>,
    )

    fun parseZonesImport(json: String): ZoneImportPreview {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val root = try {
            MiniJson.parseObject(json)
        } catch (e: Exception) {
            return ZoneImportPreview(emptyList(), emptyList(), ZoneMetaBook(), listOf("Invalid JSON: ${e.message}"), emptyList())
        }
        val zones = mutableListOf<ZoneRecord>()
        val channels = mutableListOf<ChannelRecord>()
        var metaBook = ZoneMetaBook()

        val zList = root.list("zones")
        zList.forEachIndexed { i, item ->
            val m = (item as? Map<*, *>)?.let { raw ->
                @Suppress("UNCHECKED_CAST")
                raw as Map<String, Any?>
            }
            if (m == null) { errors.add("Zone entry ${i + 1} is not an object"); return@forEachIndexed }
            val num = m.int("number", m.int("id", i + 1))
            if (num !in ZoneRecord.MIN_ID..ZoneRecord.MAX_ID) { errors.add("Zone #$num ID out of 1..512 range"); return@forEachIndexed }
            val recHex = m.str("record")
            val z = if (recHex.isNotBlank()) {
                val bytes = parseZoneImportRecord(recHex)
                if (bytes == null || bytes.size < 26) {
                    errors.add("Zone #$num record hex invalid (expected 26 bytes)")
                    null
                } else {
                    val decoded = RadioWireCodec.decodeZone(num - 1, bytes.copyOf(26))
                    decoded.copy(id = num)
                }
            } else {
                val nm = m.str("name")
                if (nm.isBlank()) { errors.add("Zone #$num has neither record hex nor name"); null }
                else ZoneRecord(id = num, name = nm, channelIndices = m.intList("channelIndices").ifEmpty { m.intList("channels") })
            }
            if (z != null) {
                val members = m.intList("members").ifEmpty { m.intList("channelIndices").ifEmpty { m.intList("channels") } }
                zones.add(z.copy(channelIndices = members).normalized())
                val metaObj = m.obj("meta")
                if (metaObj != null) {
                    val meta = ZoneMeta.fromMap(metaObj + ("zoneId" to z.id)).copy(zoneId = z.id)
                    metaBook = metaBook.updateMeta(z.id) { meta }
                }
            }
        }
        root.list("channels").forEachIndexed { i, item ->
            val m = (item as? Map<*, *>)?.let { raw ->
                @Suppress("UNCHECKED_CAST")
                raw as Map<String, Any?>
            }
            if (m == null) { errors.add("Channel entry ${i + 1} is not an object"); return@forEachIndexed }
            val recHex = m.str("record")
            val ch = if (recHex.isNotBlank()) {
                val bytes = parseZoneImportRecord(recHex)
                if (bytes == null || bytes.size < 40) { errors.add("Channel ${i + 1} record hex invalid"); null }
                else RadioWireCodec.decodeChannel(m.int("number", m.int("index", i + 1)) - 1, bytes)
            } else {
                m.obj("model")?.let { channelFromMap(it) } ?: runCatching {
                    channelFromMap(m)
                }.getOrNull()
            }
            if (ch != null) channels.add(ch) else errors.add("Channel entry ${i + 1} could not be decoded")
        }
        if (zones.isEmpty() && channels.isEmpty() && errors.isEmpty()) {
            warnings.add("No zones or channels found in file")
        }
        val wireValidation = com.rt950pro.repo.ChannelValidator.validateForWrite(channels.distinctBy { it.index }, zones.distinctBy { it.id })
        for (issue in wireValidation.issues.filter { it.severity == ValidationSeverity.WARNING }) {
            warnings.add(issue.message)
        }
        return ZoneImportPreview(zones, channels, metaBook, errors, warnings)
    }

    /** Applies imported zones/channels into an existing codeplug without silently discarding existing data. */
    fun mergeImportedZones(
        existing: RadioCodeplug,
        existingMeta: ZoneMetaBook,
        preview: ZoneImportPreview,
        conflictStrategy: com.rt950pro.repo.ImportConflictStrategy,
        channelConflictStrategy: com.rt950pro.repo.ImportConflictStrategy = com.rt950pro.repo.ImportConflictStrategy.KEEP_BOTH,
    ): ZoneOperationResult {
        if (preview.zones.isEmpty() && preview.channels.isEmpty()) {
            return ZoneOperationResult(existing, existingMeta, error = "Nothing valid to import")
        }
        val usedZoneIds = existing.zones.map { it.id }.toMutableSet()
        val idRemap = mutableMapOf<Int, Int>()
        val newZones = existing.zones.toMutableList()
        var metaBook = existingMeta
        val errors = mutableListOf<String>()

        for (z in preview.zones.sortedBy { it.id }) {
            val byName = newZones.firstOrNull { it.name.equals(z.name, ignoreCase = true) }
            val targetId: Int? = when {
                byName != null && byName.id == z.id -> {
                    when (conflictStrategy) {
                        com.rt950pro.repo.ImportConflictStrategy.OVERWRITE -> z.id
                        com.rt950pro.repo.ImportConflictStrategy.SKIP -> null
                        com.rt950pro.repo.ImportConflictStrategy.KEEP_BOTH -> (ZoneRecord.MIN_ID..ZoneRecord.MAX_ID).firstOrNull { it !in usedZoneIds }
                    }
                }
                byName != null -> {
                    // Same name, different number: merge into existing zone by name for zone organisation
                    byName.id
                }
                z.id !in usedZoneIds -> z.id
                else -> when (conflictStrategy) {
                    com.rt950pro.repo.ImportConflictStrategy.SKIP -> null
                    com.rt950pro.repo.ImportConflictStrategy.OVERWRITE -> z.id
                    com.rt950pro.repo.ImportConflictStrategy.KEEP_BOTH -> (ZoneRecord.MIN_ID..ZoneRecord.MAX_ID).firstOrNull { it !in usedZoneIds }
                }
            }
            if (targetId == null) {
                idRemap[z.id] = -1
                continue
            }
            idRemap[z.id] = targetId
            val existingTarget = newZones.firstOrNull { it.id == targetId }
            val mergedZone = if (existingTarget != null && (byName != null || conflictStrategy == com.rt950pro.repo.ImportConflictStrategy.OVERWRITE)) {
                z.copy(
                    id = targetId,
                    channelIndices = (existingTarget.channelIndices + z.channelIndices).distinct().sorted(),
                )
            } else z.copy(id = targetId)
            if (existingTarget != null) {
                newZones[newZones.indexOfFirst { it.id == targetId }] = mergedZone
                if (byName != null) {
                    // keep name mapping intact for imported member zoneIds remap
                }
            } else {
                newZones.add(mergedZone)
                usedZoneIds.add(targetId)
            }
            val srcMeta = existingMeta.metaFor(z.id)
            val importedMeta = metaBook.metaFor(z.id)
            val mToApply = preview.metaBook.metaFor(z.id).let { pm ->
                if (pm.isEmpty()) importedMeta.copy(zoneId = targetId) else pm.copy(zoneId = targetId)
            }
            metaBook = metaBook.updateMeta(targetId) { cur ->
                cur.copy(
                    colorArgb = mToApply.colorArgb ?: cur.colorArgb,
                    icon = mToApply.icon.ifBlank { cur.icon },
                    description = mToApply.description.ifBlank { cur.description },
                    localExtraChannelIndices = (cur.localExtraChannelIndices + mToApply.localExtraChannelIndices + srcMeta.localExtraChannelIndices).distinct().sorted(),
                )
            }
        }

        val incomingChannels = preview.channels.distinctBy { it.index }
        val remappedIncoming = incomingChannels.map { ch ->
            val mappedZones = ch.zoneIds.mapNotNull { idRemap[it] }.filter { it > 0 }.toSet()
            ch.copy(zoneIds = mappedZones)
        }
        val mergeReport = com.rt950pro.repo.CodeplugIo.mergeCodeplugs(
            RadioCodeplug(existing.channels, newZones.sortedBy { it.id }),
            RadioCodeplug(remappedIncoming, emptyList()),
            channelConflictStrategy,
        )
        val hydrated = RadioRepository.hydrateZoneMembership(mergeReport.codeplug.channels, newZones.sortedBy { it.id })
        return ZoneOperationResult(hydrated, metaBook, error = errors.firstOrNull(), changedZoneIds = idRemap.values.filter { it > 0 }.distinct())
    }
}
