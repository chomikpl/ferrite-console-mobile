package com.rt950pro.repo.ultimate

import com.rt950pro.repo.ChannelRecord
import com.rt950pro.repo.ChannelValidator
import com.rt950pro.repo.RadioCodeplug
import com.rt950pro.repo.ValidationSeverity
import com.rt950pro.repo.ZoneRecord
import java.util.Locale

/** Six required highlight states from §5 configuration comparison. */
enum class DiffStatus { ADDED, REMOVED, MODIFIED, UNCHANGED, INVALID, UNSUPPORTED }

data class DiffOptions(
    /** When true, a removed channel at slot A and added channel at slot B with equal RX/TX are paired and reported MODIFIED (moved slot). */
    val matchChannelsByFrequency: Boolean = false,
    /** When false, UNCHANGED entries are omitted from [ConfigDiffResult.entries] (counts still include them). */
    val includeUnchanged: Boolean = true,
    /** Categories to include; empty means all categories. */
    val categories: Set<String> = emptySet(),
)

data class DiffEntry(
    val category: String,
    val key: String,
    val label: String,
    val field: String,
    val status: DiffStatus,
    val before: String,
    val after: String,
    val detail: String = "",
    val beforeIndex: Int? = null,
    val afterIndex: Int? = null,
)

data class ConfigDiffResult(
    val entries: List<DiffEntry>,
    val counts: Map<DiffStatus, Int>,
    val categoryCounts: Map<String, Map<DiffStatus, Int>>,
) {
    val totalEntries: Int get() = counts.values.sum()
    val totalChanges: Int get() = (counts[DiffStatus.ADDED] ?: 0) + (counts[DiffStatus.REMOVED] ?: 0) +
        (counts[DiffStatus.MODIFIED] ?: 0) + (counts[DiffStatus.INVALID] ?: 0) + (counts[DiffStatus.UNSUPPORTED] ?: 0)
    val identical: Boolean get() = totalChanges == 0

    fun filtered(category: String? = null, statuses: Set<DiffStatus> = DiffStatus.values().toSet()): List<DiffEntry> =
        entries.filter { (category == null || it.category == category) && it.status in statuses }
}

/**
 * Deep comparison engine over channels, frequencies, modulation, bandwidth, tones, names, zones, local metadata,
 * device settings, APRS, presets, contacts, quick messages, waypoints, DTMF memories and channel positions.
 */
object DiffEngine {

    const val CAT_CHANNELS = "channels"
    const val CAT_ZONES = "zones"
    const val CAT_SETTINGS = "settings"
    const val CAT_APRS = "aprs"
    const val CAT_PRESETS = "presets"
    const val CAT_CONTACTS = "contacts"
    const val CAT_QUICK = "quick"
    const val CAT_WAYPOINTS = "waypoints"
    const val CAT_DTMF = "dtmf"
    const val CAT_POSITIONS = "positions"
    const val CAT_LOCAL_META = "local_meta"

    fun compareCodeplugs(before: RadioCodeplug, after: RadioCodeplug, options: DiffOptions = DiffOptions()): ConfigDiffResult {
        val a = ConfigDocument(name = "before", codeplug = before)
        val b = ConfigDocument(name = "after", codeplug = after)
        return compare(a, b, options.copy(categories = options.categories.ifEmpty { setOf(CAT_CHANNELS, CAT_ZONES) }))
    }

    fun compare(before: ConfigDocument, after: ConfigDocument, options: DiffOptions = DiffOptions()): ConfigDiffResult {
        val raw = mutableListOf<DiffEntry>()

        fun enabled(cat: String) = options.categories.isEmpty() || cat in options.categories

        // 1. Channels
        if (enabled(CAT_CHANNELS)) {
            compareChannels(before.codeplug, after.codeplug, options, raw)
        }

        // 2. Zones (wire fields + local zone meta)
        if (enabled(CAT_ZONES)) {
            val zA = before.codeplug.zones.associateBy { it.id }
            val zB = after.codeplug.zones.associateBy { it.id }
            val allIds = (zA.keys + zB.keys).sorted()
            for (id in allIds) {
                val a = zA[id]
                val b = zB[id]
                val key = "zone#$id"
                when {
                    a == null -> {
                        raw += diffVal(CAT_ZONES, key, b!!.name, "zone", DiffStatus.ADDED, "", describeZone(b), afterIndex = id)
                    }
                    b == null -> {
                        raw += diffVal(CAT_ZONES, key, a.name, "zone", DiffStatus.REMOVED, describeZone(a), "", beforeIndex = id)
                    }
                    else -> {
                        compareFieldMap(CAT_ZONES, key, "Zone #${a.id} ${b.name}", zoneFields(a, before.metaBook), zoneFields(b, after.metaBook), raw, beforeIndex = id, afterIndex = id)
                    }
                }
            }
        }

        // 3. Device settings — UNSUPPORTED when one side did not read/store settings at all
        if (enabled(CAT_SETTINGS)) {
            val aHas = before.hasSettingsData
            val bHas = after.hasSettingsData
            if (!aHas || !bHas) {
                val st = DiffStatus.UNSUPPORTED
                val detail = if (!aHas && !bHas) "Neither side contains radio settings" else "Settings not available on ${if (!aHas) "left/before" else "right/after"} side (not read or absent in file)"
                raw += diffVal(CAT_SETTINGS, "settings", "Device settings", "settings", st,
                    if (aHas) "available" else "unavailable", if (bHas) "available" else "unavailable", detail)
            } else {
                val keys = (before.settingsExtras.keys + before.settingsDisplay.keys + after.settingsExtras.keys + after.settingsDisplay.keys)
                    .filterNot { it.startsWith("0 9 3") }.sorted()
                for (k in keys) {
                    val va = (before.settingsExtras[k] ?: before.settingsDisplay[k]) ?: ""
                    val vb = (after.settingsExtras[k] ?: after.settingsDisplay[k]) ?: ""
                    val status = when {
                        k !in before.settingsExtras && k !in before.settingsDisplay -> DiffStatus.ADDED
                        k !in after.settingsExtras && k !in after.settingsDisplay -> DiffStatus.REMOVED
                        va != vb -> DiffStatus.MODIFIED
                        else -> DiffStatus.UNCHANGED
                    }
                    raw += diffVal(CAT_SETTINGS, "setting:$k", k, "value", status, va, vb)
                }
                if ((before.settingsRecordHex != null) != (after.settingsRecordHex != null)) {
                    raw += diffVal(CAT_SETTINGS, "settings:record", "Raw settings record", "record", DiffStatus.UNSUPPORTED,
                        if (before.settingsRecordHex != null) "hex present" else "absent",
                        if (after.settingsRecordHex != null) "hex present" else "absent",
                        "Raw settings binary record presence differs (field-level diff uses decoded settings maps)")
                }
            }
        }

        // 4. APRS record
        if (enabled(CAT_APRS)) {
            val a = before.aprsRecord
            val b = after.aprsRecord
            when {
                a == null && b == null -> {
                    val ha = before.aprsRecordHex.orEmpty()
                    val hb = after.aprsRecordHex.orEmpty()
                    if (ha.isNotEmpty() || hb.isNotEmpty()) {
                        raw += diffVal(CAT_APRS, "aprs:raw", "APRS raw record", "record",
                            if (ha == hb) DiffStatus.UNCHANGED else DiffStatus.MODIFIED, ha.ifEmpty { "—" }, hb.ifEmpty { "—" })
                    }
                }
                a == null -> raw += diffVal(CAT_APRS, "aprs", "APRS", "record", DiffStatus.ADDED, "", "configured", afterLabel(b!!))
                b == null -> raw += diffVal(CAT_APRS, "aprs", "APRS", "record", DiffStatus.REMOVED, afterLabel(a), "", detail = beforeLabel(a))
                else -> compareFieldMap(CAT_APRS, "aprs", "APRS settings", aprsFields(a), aprsFields(b), raw)
            }
        }

        // 5. Presets (with skips)
        if (enabled(CAT_PRESETS)) {
            val pA = before.presets.associateBy { it.index }
            val pB = after.presets.associateBy { it.index }
            for (idx in (pA.keys + pB.keys).sorted()) {
                val a = pA[idx]; val b = pB[idx]
                val key = "preset#$idx"
                when {
                    a == null -> raw += diffVal(CAT_PRESETS, key, b!!.name, "preset", DiffStatus.ADDED, "", presetSummary(b), afterIndex = idx)
                    b == null -> raw += diffVal(CAT_PRESETS, key, a.name, "preset", DiffStatus.REMOVED, presetSummary(a), "", beforeIndex = idx)
                    else -> {
                        compareFieldMap(CAT_PRESETS, key, b.name, presetFields(a), presetFields(b), raw, beforeIndex = idx, afterIndex = idx)
                        if (a.validate().isNotEmpty() || b.validate().isNotEmpty()) {
                            raw += diffVal(CAT_PRESETS, "$key:invalid", b.name, "validation", DiffStatus.INVALID,
                                a.validate().joinToString("; "), b.validate().joinToString("; "), (b.validate() + a.validate()).joinToString("; "), idx, idx)
                        }
                    }
                }
            }
        }

        // 6. Contacts
        if (enabled(CAT_CONTACTS)) {
            val cA = before.contacts.groupBy { it.call.uppercase(Locale.ROOT) }
            val cB = after.contacts.groupBy { it.call.uppercase(Locale.ROOT) }
            for (call in (cA.keys + cB.keys).sorted()) {
                val a = cA[call]?.firstOrNull(); val b = cB[call]?.firstOrNull()
                val key = "contact:$call"
                val status = when {
                    a == null -> DiffStatus.ADDED
                    b == null -> DiffStatus.REMOVED
                    a.name != b.name -> DiffStatus.MODIFIED
                    else -> DiffStatus.UNCHANGED
                }
                raw += diffVal(CAT_CONTACTS, key, call, "name", status, a?.name ?: "", b?.name ?: "")
            }
        }

        // 7. Quick messages (slots 0..8)
        if (enabled(CAT_QUICK)) {
            for (slot in 0..8) {
                val a = before.quickMessages.firstOrNull { it.slot == slot }
                val b = after.quickMessages.firstOrNull { it.slot == slot }
                val hasInListA = before.quickMessages.isEmpty() && before.missingParts.contains("quick")
                val hasInListB = after.quickMessages.isEmpty() && after.missingParts.contains("quick")
                if (hasInListA || hasInListB) {
                    raw += diffVal(CAT_QUICK, "quick#$slot", "Quick #$slot", "text", DiffStatus.UNSUPPORTED, "part absent", "part absent")
                    continue
                }
                val key = "quick#$slot"
                val label = "Quick message ${slot + 1}"
                when {
                    a == null && b == null -> Unit
                    a == null -> raw += diffVal(CAT_QUICK, key, label, "text", DiffStatus.ADDED, "", b!!.text, afterIndex = slot)
                    b == null -> raw += diffVal(CAT_QUICK, key, label, "text", DiffStatus.REMOVED, a.text, "", beforeIndex = slot)
                    else -> compareFieldMap(CAT_QUICK, key, label, mapOf("own" to a.own.toString(), "text" to a.text), mapOf("own" to b.own.toString(), "text" to b.text), raw)
                }
            }
        }

        // 8. Waypoints (by name+position signature)
        if (enabled(CAT_WAYPOINTS)) {
            fun sig(w: ExtraRecordCodec.WaypointRecord) = "${w.name}|${"%.7f".format(Locale.US, w.lat)}|${"%.7f".format(Locale.US, w.lon)}"
            val wA = before.waypoints.groupBy { sig(it) }
            val wB = after.waypoints.groupBy { sig(it) }
            val keys = (wA.keys + wB.keys).sorted()
            var matchedUnchanged = 0
            for (k in keys) {
                val a = wA[k]?.firstOrNull(); val b = wB[k]?.firstOrNull()
                if (a != null && b != null) {
                    matchedUnchanged++
                    raw += diffVal(CAT_WAYPOINTS, "wp:$k", a.name, "waypoint", DiffStatus.UNCHANGED, "${a.sourceLabel} ${a.lat},${a.lon}", "${b.sourceLabel} ${b.lat},${b.lon}")
                } else if (a != null) {
                    raw += diffVal(CAT_WAYPOINTS, "wp:$k", a.name, "waypoint", DiffStatus.REMOVED, "${a.lat},${a.lon} (${a.sourceLabel})", "")
                } else if (b != null) {
                    raw += diffVal(CAT_WAYPOINTS, "wp:$k", b!!.name, "waypoint", DiffStatus.ADDED, "", "${b.lat},${b.lon} (${b.sourceLabel})")
                }
            }
            if (matchedUnchanged == 0 && before.waypoints.isEmpty() && after.waypoints.isEmpty() && (before.missingParts.contains("waypoints") || after.missingParts.contains("waypoints"))) {
                raw += diffVal(CAT_WAYPOINTS, "waypoints", "Waypoints", "part", DiffStatus.UNSUPPORTED, "part absent", "part absent")
            }
        }

        // 9. DTMF memories (by 1..16 number)
        if (enabled(CAT_DTMF)) {
            val dA = before.dtmf.associateBy { it.number }
            val dB = after.dtmf.associateBy { it.number }
            for (num in (dA.keys + dB.keys).sorted()) {
                val a = dA[num]; val b = dB[num]
                val key = "dtmf#$num"
                when {
                    a == null -> raw += diffVal(CAT_DTMF, key, "DTMF $num", "symbols", DiffStatus.ADDED, "", "${b!!.symbols} (${b.name})", afterIndex = num)
                    b == null -> raw += diffVal(CAT_DTMF, key, "DTMF $num", "symbols", DiffStatus.REMOVED, "${a.symbols} (${a.name})", "", beforeIndex = num)
                    else -> compareFieldMap(CAT_DTMF, key, "DTMF $num", mapOf("symbols" to a.symbols, "name" to a.name), mapOf("symbols" to b.symbols, "name" to b.name), raw, beforeIndex = num, afterIndex = num)
                }
            }
        }

        // 10. Positions (1-based channel index)
        if (enabled(CAT_POSITIONS)) {
            val posA = before.positions
            val posB = after.positions
            if (posA.isEmpty() && posB.isEmpty()) {
                if (before.positionsUnsupported || after.positionsUnsupported) {
                    raw += diffVal(CAT_POSITIONS, "positions", "Channel positions", "pos", DiffStatus.UNSUPPORTED, "unsupported/not read", "unsupported/not read")
                }
            } else {
                for (idx in (posA.keys + posB.keys).sorted()) {
                    val a = posA[idx]; val b = posB[idx]
                    val sa = a?.let { "${it.first},${it.second}" } ?: ""
                    val sb = b?.let { "${it.first},${it.second}" } ?: ""
                    val status = when {
                        a == null -> DiffStatus.ADDED
                        b == null -> DiffStatus.REMOVED
                        sa != sb -> DiffStatus.MODIFIED
                        else -> DiffStatus.UNCHANGED
                    }
                    raw += diffVal(CAT_POSITIONS, "pos#$idx", "Position #$idx", "pos", status, sa, sb)
                }
            }
        }

        // 11. Local metadata (channel tags/notes/favorites/groups + zone meta summary)
        if (enabled(CAT_LOCAL_META)) {
            val mA = before.channelMeta
            val mB = after.channelMeta
            for (idx in (mA.keys + mB.keys).sorted()) {
                val a = mA[idx]; val b = mB[idx]
                val sa = metaSummary(a)
                val sb = metaSummary(b)
                if (sa.isEmpty() && sb.isEmpty()) continue
                val status = when {
                    sa.isEmpty() -> DiffStatus.ADDED
                    sb.isEmpty() -> DiffStatus.REMOVED
                    sa != sb -> DiffStatus.MODIFIED
                    else -> DiffStatus.UNCHANGED
                }
                raw += diffVal(CAT_LOCAL_META, "chmeta#$idx", "Channel meta #$idx", "meta", status, sa, sb)
            }
        }

        // Mark invalid channel field values explicitly (both before and after) per §5 "Invalid values" highlight
        if (enabled(CAT_CHANNELS)) {
            addInvalidChannelEntries(before.codeplug, "before", raw)
            addInvalidChannelEntries(after.codeplug, "after", raw)
        }

        val counts = DiffStatus.values().associateWith { st -> raw.count { it.status == st } }
        val byCat = raw.groupBy { it.category }.mapValues { (_, list) -> DiffStatus.values().associateWith { st -> list.count { it.status == st } } }
        val shown = if (options.includeUnchanged) raw else raw.filter { it.status != DiffStatus.UNCHANGED }
        return ConfigDiffResult(shown, counts, byCat)
    }

    private fun addInvalidChannelEntries(cp: RadioCodeplug, side: String, raw: MutableList<DiffEntry>) {
        val report = ChannelValidator.validateForWrite(cp.channels.distinctBy { it.index }, cp.zones)
        for (issue in report.issues.filter { it.severity == ValidationSeverity.ERROR }) {
            raw += DiffEntry(
                category = CAT_CHANNELS,
                key = "invalid:$side:${issue.kind}:${issue.index}:${issue.field}",
                label = "#${issue.index} ${issue.recordName}",
                field = "invalid:${issue.field}",
                status = DiffStatus.INVALID,
                before = if (side == "before") issue.message else "",
                after = if (side == "after") issue.message else "",
                detail = issue.format(),
                beforeIndex = if (side == "before") issue.index else null,
                afterIndex = if (side == "after") issue.index else null,
            )
        }
    }

    private fun compareChannels(before: RadioCodeplug, after: RadioCodeplug, options: DiffOptions, raw: MutableList<DiffEntry>) {
        val bMap = before.channels.groupBy { it.index }.mapValues { (_, v) -> v.first() }
        val aMap = after.channels.groupBy { it.index }.mapValues { (_, v) -> v.first() }

        val addedAfterIndices = (aMap.keys - bMap.keys).toMutableSet()
        val removedBeforeIndices = (bMap.keys - aMap.keys).toMutableSet()

        if (options.matchChannelsByFrequency && addedAfterIndices.isNotEmpty() && removedBeforeIndices.isNotEmpty()) {
            val byFreq = addedAfterIndices.groupBy { idx ->
                val c = aMap[idx]!!; Triple(c.rxHz, c.txHz, c.modulation.name)
            }
            for (bIdx in removedBeforeIndices.toList().sorted()) {
                val bCh = bMap[bIdx] ?: continue
                val candidates = byFreq[Triple(bCh.rxHz, bCh.txHz, bCh.modulation.name)] ?: continue
                val matchIdx = candidates.firstOrNull { it in addedAfterIndices } ?: continue
                val aCh = aMap[matchIdx] ?: continue
                addedAfterIndices.remove(matchIdx)
                removedBeforeIndices.remove(bIdx)
                // Report under before slot as MODIFIED with slot change detail + field diffs
                compareFieldMap(CAT_CHANNELS, "ch#$bIdx", "#$bIdx -> #${aCh.index} ${bCh.name.ifBlank { aCh.name }}", channelDiffFieldsMap(bCh), channelDiffFieldsMap(aCh), raw, bIdx, matchIdx)
                raw += diffVal(CAT_CHANNELS, "ch#$bIdx:slot", bCh.name, "slot_index", DiffStatus.MODIFIED, bIdx.toString(), aCh.index.toString(), "Channel moved from slot #$bIdx to #$matchIdx (matched by frequency)", bIdx, matchIdx)
            }
        }

        for (idx in (bMap.keys + aMap.keys).sorted()) {
            val b = bMap[idx]; val a = aMap[idx]
            val key = "ch#$idx"
            val label = "#${idx} ${(a?.name ?: b?.name).orEmpty()}".trim()
            when {
                b == null -> raw += diffVal(CAT_CHANNELS, key, label, "channel", DiffStatus.ADDED, "", "RX ${formatMhz(a!!.rxHz)} MHz", afterIndex = idx)
                a == null -> raw += diffVal(CAT_CHANNELS, key, label, "channel", DiffStatus.REMOVED, "RX ${formatMhz(b.rxHz)} MHz", "", beforeIndex = idx)
                else -> {
                    compareFieldMap(CAT_CHANNELS, key, label, channelDiffFieldsMap(b), channelDiffFieldsMap(a), raw, beforeIndex = idx, afterIndex = idx)
                    if (b.name != a.name) {
                        // already covered by channelDiffFieldsMap ("name")
                    }
                }
            }
        }
    }

    private fun formatMhz(hz: Long): String = String.format(Locale.US, "%.5f", hz / 1_000_000.0).trimEnd('0').trimEnd('.')

    private fun channelDiffFieldsMap(c: ChannelRecord): Map<String, String> = linkedMapOf(
        "name" to c.name,
        "rxHz" to "${formatMhz(c.rxHz)} MHz",
        "txHz" to "${formatMhz(c.txHz)} MHz",
        "frequency_pair" to "${formatMhz(c.rxHz)} -> ${formatMhz(c.txHz)} MHz",
        "modulation" to c.modulation.name,
        "bandwidth" to if (c.modulation.isNarrow) "Narrow (NFM)" else "Wide/Standard (${c.modulation.name})",
        "power" to c.power.name,
        "rxTone" to c.rxTone.format().ifEmpty { "None" },
        "txTone" to c.txTone.format().ifEmpty { "None" },
        "duplex" to c.duplex.name,
        "offsetHz" to "${formatMhz(c.offsetHz)} MHz",
        "zones" to c.zoneIds.sorted().joinToString(","),
        "scanSkip" to c.scanSkip.toString(),
        "step" to ChannelRecord.STEP_KHZ_LABELS.getOrElse(c.step) { c.step.toString() },
        "squelch" to c.squelch.toString(),
        "busyLockout" to c.busyLockout.toString(),
        "reverse" to c.reverse.toString(),
        "rawFlags" to "0x${c.rawFlags.toString(16)}",
        "tonesByte" to c.tonesByte.toString(),
        "notes" to c.notes,
    )

    private fun zoneFields(z: ZoneRecord, metaBook: ZoneMetaBook): Map<String, String> = linkedMapOf(
        "name" to z.name,
        "scanAll" to z.scanAll.toString(),
        "shown" to z.shown.toString(),
        "byDistance" to z.byDistance.toString(),
        "resume" to z.resume.toString(),
        "dwell" to z.dwell.toString(),
        "priority1" to (z.priorityChannels.getOrNull(0)?.toString() ?: "none"),
        "priority2" to (z.priorityChannels.getOrNull(1)?.toString() ?: "none"),
        "zoneIds_wired" to z.id.toString(),
        "local.color" to (metaBook.metaFor(z.id).colorArgb?.toString(16) ?: "none"),
        "local.icon" to metaBook.metaFor(z.id).icon,
        "local.description" to metaBook.metaFor(z.id).description,
        "local.favorite" to metaBook.metaFor(z.id).favorite.toString(),
    )

    private fun aprsFields(a: ExtraRecordCodec.AprsRecord): Map<String, String> = linkedMapOf(
        "frequency" to if (a.freq5kHz == 0) "Region default" else "${formatMhz(a.freqHz)} MHz",
        "beaconMode" to a.beaconMode.toString(),
        "power" to a.power.toString(),
        "path" to a.path.toString(),
        "digi" to a.digi.toString(),
        "beaconAfterVoice" to a.beaconAfterVoice.toString(),
        "ssid" to a.ssid.toString(),
        "customPath" to a.customPath,
        "fx25" to a.fx25.toString(),
        "symbol" to a.symbol.toString(),
        "txDelay" to a.txDelay.toString(),
        "txLevel" to a.txLevel.toString(),
        "comment" to a.comment,
        "ambiguity" to a.ambiguity.toString(),
        "micE" to a.micE.toString(),
        "telemetry" to a.telemetry.toString(),
    )

    private fun presetFields(p: ExtraRecordCodec.PresetRecord): Map<String, String> = linkedMapOf(
        "name" to p.name,
        "range" to "${formatMhz(p.startHz)}–${formatMhz(p.endHz)} MHz",
        "step" to p.stepIndex.toString(),
        "mode" to p.modeLabel,
        "narrow" to p.narrow.toString(),
        "resume" to p.resumeLabel(),
        "skips" to p.skipsHz.sorted().joinToString(",") { formatMhz(it) },
    )

    private fun describeZone(z: ZoneRecord): String = "name=${z.name}, resume=${z.resume}, dwell=${z.dwell}, scanAll=${z.scanAll}"
    private fun presetSummary(p: ExtraRecordCodec.PresetRecord): String = "${p.name}: ${formatMhz(p.startHz)}–${formatMhz(p.endHz)} MHz ${p.modeLabel}"
    private fun afterLabel(a: ExtraRecordCodec.AprsRecord): String = "freq=${a.freqHz / 1_000_000.0} MHz"
    private fun afterLabel(@Suppress("UNUSED_PARAMETER") b: ExtraRecordCodec.AprsRecord?, dummy: Int = 0): String = ""
    private fun beforeLabel(a: ExtraRecordCodec.AprsRecord): String = "freq=${a.freqHz / 1_000_000.0} MHz"

    private fun afterLabel(a: ExtraRecordCodec.AprsRecord, label: Boolean): String = afterLabel(a)
    private fun metaSummary(m: ChannelMeta?): String {
        if (m == null || m.isEmpty()) return ""
        return buildList {
            if (m.favorite) add("favorite")
            if (m.tags.isNotEmpty()) add("tags=${m.tags.joinToString(",")}")
            if (m.groups.isNotEmpty()) add("groups=${m.groups.joinToString(",")}")
            if (m.notes.isNotBlank()) add("notes=${m.notes.take(60)}")
        }.joinToString("; ")
    }

    private fun afterLabelUnused() = Unit

    private fun compareFieldMap(
        cat: String, keyPrefix: String, label: String,
        beforeMap: Map<String, String>, afterMap: Map<String, String>,
        out: MutableList<DiffEntry>,
        beforeIndex: Int? = null, afterIndex: Int? = null,
    ) {
        for (field in (beforeMap.keys + afterMap.keys).toList()) {
            val inA = beforeMap.containsKey(field)
            val inB = afterMap.containsKey(field)
            val va = beforeMap[field] ?: ""
            val vb = afterMap[field] ?: ""
            val status = when {
                !inA && inB -> DiffStatus.ADDED
                inA && !inB -> DiffStatus.REMOVED
                !inA && !inB -> DiffStatus.UNSUPPORTED
                va != vb -> DiffStatus.MODIFIED
                else -> DiffStatus.UNCHANGED
            }
            if (field.startsWith("local.") || field.startsWith("frequency_pair")) {
                // Keep frequency_pair suppressed as a redundant duplicate of rxHz/txHz
                if (field == "frequency_pair") continue
            }
            out += diffVal(cat, "$keyPrefix:$field", label, field, status, va, vb, beforeIndex = beforeIndex, afterIndex = afterIndex)
        }
    }

    private fun diffVal(
        cat: String, key: String, label: String, field: String, status: DiffStatus,
        before: String, after: String, detail: String = "",
        beforeIndex: Int? = null, afterIndex: Int? = null,
    ) = DiffEntry(cat, key, label, field, status, before, after, detail, beforeIndex, afterIndex)
}
