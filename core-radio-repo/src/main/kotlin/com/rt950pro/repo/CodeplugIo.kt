package com.rt950pro.repo

import java.util.Locale

/**
 * Zero-dependency CSV & JSON importer/exporter for RT-950 Pro channels and zones.
 *
 * Zones are resolved dynamically by name (e.g. `DDZ`, `DSW`, `PMR446`, or any custom zone)
 * so regional lists work out-of-the-box without hardcoding zone names.
 */
enum class ImportConflictStrategy { OVERWRITE, SKIP, KEEP_BOTH }

data class ImportMergeReport(
    val codeplug: RadioCodeplug,
    val added: Int,
    val overwritten: Int,
    val skipped: Int,
    val renumbered: Int,
)

object CodeplugIo {
    const val JSON_SCHEMA = "rt950pro-ferrite-v1"
    private const val CSV_HEADER =
        "index,name,rx_mhz,tx_mhz,duplex,offset_mhz,power,modulation,rx_tone,tx_tone,zones,scan_skip,notes"

    fun exportSelectedCsv(codeplug: RadioCodeplug, selectedIndices: Set<Int>): String =
        exportCsv(codeplug.copy(channels = codeplug.channels.filter { it.index in selectedIndices }))

    fun exportSelectedJson(codeplug: RadioCodeplug, selectedIndices: Set<Int>): String =
        exportJson(codeplug.copy(channels = codeplug.channels.filter { it.index in selectedIndices }))

    fun mergeCodeplugs(
        existing: RadioCodeplug,
        incoming: RadioCodeplug,
        strategy: ImportConflictStrategy,
    ): ImportMergeReport {
        val byIdx = existing.channels.associateBy { it.index }.toMutableMap()
        val reservedIndices = (existing.channels.map { it.index } + incoming.channels.map { it.index }).toMutableSet()
        var added = 0
        var overwritten = 0
        var skipped = 0
        var renumbered = 0

        for (raw in incoming.channels) {
            val ch = raw.normalized()
            if (ch.index !in byIdx) {
                byIdx[ch.index] = ch
                reservedIndices.add(ch.index)
                added++
            } else {
                when (strategy) {
                    ImportConflictStrategy.OVERWRITE -> {
                        byIdx[ch.index] = ch
                        overwritten++
                    }
                    ImportConflictStrategy.SKIP -> {
                        skipped++
                    }
                    ImportConflictStrategy.KEEP_BOTH -> {
                        val freeIdx = (ChannelRecord.MIN_INDEX..ChannelRecord.MAX_INDEX).firstOrNull { it !in reservedIndices }
                        if (freeIdx != null) {
                            byIdx[freeIdx] = ch.copy(index = freeIdx)
                            reservedIndices.add(freeIdx)
                            renumbered++
                        } else {
                            skipped++
                        }
                    }
                }
            }
        }
        val zonesById = existing.zones.associateBy { it.id }.toMutableMap()
        for (z in incoming.zones) {
            if (z.id !in zonesById) zonesById[z.id] = z
        }
        val merged = RadioRepository.hydrateZoneMembership(
            byIdx.values.sortedBy { it.index },
            zonesById.values.sortedBy { it.id },
        )
        return ImportMergeReport(merged, added, overwritten, skipped, renumbered)
    }

    fun isChirpCsv(csv: String): Boolean {
        val firstLine = csv.lineSequence().firstOrNull { it.isNotBlank() }?.lowercase(Locale.US) ?: return false
        return firstLine.contains("location") && firstLine.contains("frequency") &&
            (firstLine.contains("rtonefreq") || firstLine.contains("ctonefreq") || firstLine.contains("dtcscode"))
    }

    fun exportCsv(codeplug: RadioCodeplug): String {
        val zoneNameById = codeplug.zones.associate { it.id to it.name }
        val sb = StringBuilder()
        sb.appendLine(CSV_HEADER)
        for (raw in codeplug.channels.sortedBy { it.index }) {
            val ch = raw.normalized()
            val zoneNames = ch.zoneIds
                .mapNotNull { zoneNameById[it] }
                .ifEmpty {
                    codeplug.zones.filter { ch.index in it.channelIndices }.map { it.name }
                }
                .distinct()
                .joinToString(";")
            val fields = listOf(
                ch.index.toString(),
                ch.name,
                formatMhz(ch.rxHz),
                formatMhz(ch.txHz),
                ch.duplex.name,
                formatMhz(ch.offsetHz),
                ch.power.name,
                ch.modulation.name,
                ch.rxTone.format(),
                ch.txTone.format(),
                zoneNames,
                if (ch.scanSkip) "true" else "false",
                ch.notes,
            )
            sb.appendLine(fields.joinToString(",") { csvEscape(it) })
        }
        return sb.toString()
    }

    fun importCsv(csv: String): ImportResult {
        if (isChirpCsv(csv)) return importChirpCsv(csv)
        val lines = parseCsvLines(csv)
        if (lines.isEmpty()) {
            return ImportResult(RadioCodeplug(emptyList(), emptyList()), listOf(ImportRowError(1, "file", "Empty CSV file")))
        }
        val errors = mutableListOf<ImportRowError>()
        val channels = mutableListOf<ChannelRecord>()
        val zoneMap = LinkedHashMap<String, MutableList<Int>>() // zoneName -> channel indices
        val seenIndices = mutableSetOf<Int>()

        val firstRow = lines[0].map { it.trim().lowercase(Locale.US) }
        val hasHeader = firstRow.contains("index") || firstRow.contains("rx_mhz") || firstRow.contains("name")
        val dataStart = if (hasHeader) 1 else 0
        val col = if (hasHeader) {
            firstRow.withIndex().associate { it.value to it.index }
        } else {
            mapOf(
                "index" to 0, "name" to 1, "rx_mhz" to 2, "tx_mhz" to 3,
                "duplex" to 4, "offset_mhz" to 5, "power" to 6, "modulation" to 7,
                "rx_tone" to 8, "tx_tone" to 9, "zones" to 10, "scan_skip" to 11, "notes" to 12,
            )
        }

        fun get(row: List<String>, key: String): String =
            col[key]?.let { row.getOrNull(it)?.trim() } ?: ""

        for (i in dataStart until lines.size) {
            val row = lines[i]
            val lineNo = i + 1
            if (row.all { it.isBlank() }) continue

            val rowErrBefore = errors.size
            val idxRaw = get(row, "index")
            val index = idxRaw.toIntOrNull()
            if (index == null || index !in ChannelRecord.MIN_INDEX..ChannelRecord.MAX_INDEX) {
                errors.add(ImportRowError(lineNo, "index", "Oczekiwano ${ChannelRecord.MIN_INDEX}–${ChannelRecord.MAX_INDEX}, otrzymano '$idxRaw'"))
            } else if (!seenIndices.add(index)) {
                errors.add(ImportRowError(lineNo, "index", "Duplikat numeru kanału: $index"))
            }

            val name = get(row, "name")
            if (name.isBlank()) {
                errors.add(ImportRowError(lineNo, "name", "Nazwa kanału nie może być pusta"))
            } else if (name.length > ChannelRecord.MAX_NAME_LEN) {
                errors.add(ImportRowError(lineNo, "name", "Nazwa przekracza ${ChannelRecord.MAX_NAME_LEN} znaków"))
            }

            val rxHz = parseMhzToHz(get(row, "rx_mhz")).getOrElse {
                errors.add(ImportRowError(lineNo, "rx_mhz", it.message ?: "Błąd RX"))
                0L
            }

            val txRaw = get(row, "tx_mhz")
            val duplexRaw = get(row, "duplex").uppercase(Locale.US)
            val duplex = when (duplexRaw) {
                "", "NONE", "OFF", "SIMPLEX" -> Duplex.NONE
                "+", "PLUS" -> Duplex.PLUS
                "-", "MINUS" -> Duplex.MINUS
                "SPLIT" -> Duplex.SPLIT
                else -> {
                    errors.add(ImportRowError(lineNo, "duplex", "Nieznany duplex: '$duplexRaw'"))
                    Duplex.NONE
                }
            }

            val offsetRaw = get(row, "offset_mhz")
            val offsetHz = if (offsetRaw.isEmpty()) {
                0L
            } else {
                val parsed = offsetRaw.replace(',', '.').toDoubleOrNull()
                if (parsed == null || parsed < 0.0) {
                    errors.add(ImportRowError(lineNo, "offset_mhz", "Nieprawidłowy offset: '$offsetRaw'"))
                    0L
                } else {
                    Math.round(parsed * 1_000_000.0)
                }
            }

            val txHz = if (txRaw.isEmpty()) {
                when (duplex) {
                    Duplex.NONE -> rxHz
                    Duplex.PLUS -> rxHz + offsetHz
                    Duplex.MINUS -> (rxHz - offsetHz).coerceAtLeast(0L)
                    Duplex.SPLIT -> rxHz
                }
            } else {
                parseMhzToHz(txRaw).getOrElse {
                    errors.add(ImportRowError(lineNo, "tx_mhz", it.message ?: "Błąd TX"))
                    rxHz
                }
            }

            val powerRaw = get(row, "power").uppercase(Locale.US)
            val power = when (powerRaw) {
                "", "H", "HIGH" -> PowerLevel.HIGH
                "M", "MID", "MEDIUM" -> PowerLevel.MID
                "L", "LOW" -> PowerLevel.LOW
                else -> {
                    errors.add(ImportRowError(lineNo, "power", "Nieznana moc: '$powerRaw'"))
                    PowerLevel.HIGH
                }
            }

            val modRaw = get(row, "modulation").uppercase(Locale.US)
            val modulation = when (modRaw) {
                "", "FM" -> Modulation.FM
                "NFM", "FMN" -> Modulation.NFM
                "AM" -> Modulation.AM
                "USB" -> Modulation.USB
                "LSB" -> Modulation.LSB
                "CW" -> Modulation.CW
                "WFM" -> Modulation.WFM
                "NAM" -> Modulation.NAM
                else -> {
                    errors.add(ImportRowError(lineNo, "modulation", "Unknown modulation: '$modRaw'"))
                    Modulation.FM
                }
            }

            val rxTone = SquelchTone.parse(get(row, "rx_tone")).getOrElse {
                errors.add(ImportRowError(lineNo, "rx_tone", it.message ?: "Błąd rx_tone"))
                SquelchTone.None
            }
            val txTone = SquelchTone.parse(get(row, "tx_tone")).getOrElse {
                errors.add(ImportRowError(lineNo, "tx_tone", it.message ?: "Błąd tx_tone"))
                SquelchTone.None
            }

            val scanSkipRaw = get(row, "scan_skip").lowercase(Locale.US)
            val scanSkip = when (scanSkipRaw) {
                "", "false", "0", "no", "nie" -> false
                "true", "1", "yes", "tak" -> true
                else -> {
                    errors.add(ImportRowError(lineNo, "scan_skip", "Oczekiwano true/false, otrzymano '$scanSkipRaw'"))
                    false
                }
            }

            if (errors.size == rowErrBefore && index != null) {
                val zoneNames = get(row, "zones")
                    .split(';')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                for (zn in zoneNames) {
                    zoneMap.getOrPut(zn) { mutableListOf() }.add(index)
                }
                channels.add(
                    ChannelRecord(
                        index = index,
                        name = name,
                        rxHz = rxHz,
                        txHz = txHz,
                        duplex = duplex,
                        offsetHz = offsetHz,
                        power = power,
                        modulation = modulation,
                        rxTone = rxTone,
                        txTone = txTone,
                        scanSkip = scanSkip,
                        notes = get(row, "notes"),
                    ).normalized(),
                )
            }
        }

        val zones = zoneMap.entries.mapIndexed { idx, (zName, chList) ->
            ZoneRecord(id = idx + 1, name = zName, channelIndices = chList).normalized()
        }
        val codeplug = RadioRepository.hydrateZoneMembership(channels, zones)
        return ImportResult(codeplug, errors)
    }

    /**
     * Imports standard CHIRP CSV exports without truncating or discarding channels.
     * Supports Tone, TSQL, DTCS, Cross, Split/Offset, Power, Mode, Skip, and Comment.
     */
    fun importChirpCsv(csv: String): ImportResult {
        val lines = parseCsvLines(csv)
        if (lines.size < 2) {
            return ImportResult(RadioCodeplug(emptyList(), emptyList()), listOf(ImportRowError(1, "file", "Empty CHIRP CSV file")))
        }
        val header = lines[0].map { it.trim().lowercase(Locale.US) }
        val col = header.withIndex().associate { it.value to it.index }
        fun get(row: List<String>, key: String): String = col[key]?.let { row.getOrNull(it)?.trim() } ?: ""

        val errors = mutableListOf<ImportRowError>()
        val channels = mutableListOf<ChannelRecord>()
        val seen = mutableSetOf<Int>()

        for (i in 1 until lines.size) {
            val row = lines[i]
            val lineNo = i + 1
            if (row.all { it.isBlank() }) continue
            val before = errors.size

            val locRaw = get(row, "location")
            val loc = locRaw.toIntOrNull()?.let { it + 1 } // CHIRP Location is 0-based
            val index = if (loc == null || loc !in ChannelRecord.MIN_INDEX..ChannelRecord.MAX_INDEX) {
                errors.add(ImportRowError(lineNo, "Location", "Expected 0–${ChannelRecord.MAX_INDEX - 1}, got '$locRaw'"))
                null
            } else if (!seen.add(loc)) {
                errors.add(ImportRowError(lineNo, "Location", "Duplicate channel number: $loc"))
                null
            } else loc

            val name = get(row, "name").ifBlank { "CH-${index ?: lineNo}" }.take(ChannelRecord.MAX_NAME_LEN)
            val rxHz = parseMhzToHz(get(row, "frequency")).getOrElse {
                errors.add(ImportRowError(lineNo, "Frequency", it.message ?: "Invalid frequency"))
                0L
            }

            val duplexRaw = get(row, "duplex").lowercase(Locale.US)
            val offsetRaw = get(row, "offset").replace(',', '.').toDoubleOrNull() ?: 0.0
            val (duplex, offsetHz, txHz) = when (duplexRaw) {
                "+", "plus" -> Triple(Duplex.PLUS, Math.round(kotlin.math.abs(offsetRaw) * 1_000_000.0), rxHz + Math.round(kotlin.math.abs(offsetRaw) * 1_000_000.0))
                "-", "minus" -> Triple(Duplex.MINUS, Math.round(kotlin.math.abs(offsetRaw) * 1_000_000.0), (rxHz - Math.round(kotlin.math.abs(offsetRaw) * 1_000_000.0)).coerceAtLeast(0L))
                "split" -> {
                    val tx = Math.round(offsetRaw * 1_000_000.0)
                    Triple(Duplex.SPLIT, kotlin.math.abs(tx - rxHz), tx)
                }
                else -> Triple(Duplex.NONE, 0L, rxHz)
            }

            val modeRaw = get(row, "mode").uppercase(Locale.US)
            val mod = when {
                modeRaw == "USB" -> Modulation.USB
                modeRaw == "LSB" -> Modulation.LSB
                modeRaw == "CW" -> Modulation.CW
                modeRaw == "WFM" -> Modulation.WFM
                modeRaw == "NAM" -> Modulation.NAM
                modeRaw.contains("AM") -> Modulation.AM
                modeRaw.contains("NFM") || modeRaw == "FMN" -> Modulation.NFM
                else -> Modulation.FM
            }

            val pwrRaw = get(row, "power").uppercase(Locale.US)
            val watts = pwrRaw.removeSuffix("W").trim().replace(',', '.').toDoubleOrNull()
            val power = when {
                watts != null -> when {
                    watts <= 1.5 -> PowerLevel.LOW
                    watts <= 3.5 -> PowerLevel.MID
                    else -> PowerLevel.HIGH
                }
                pwrRaw.startsWith("L") -> PowerLevel.LOW
                pwrRaw.startsWith("M") -> PowerLevel.MID
                else -> PowerLevel.HIGH
            }

            val toneMode = get(row, "tone").uppercase(Locale.US)
            val rTone = SquelchTone.parse(get(row, "rtonefreq")).getOrDefault(SquelchTone.None)
            val cTone = SquelchTone.parse(get(row, "ctonefreq")).getOrDefault(SquelchTone.None)
            val dtcsCode = get(row, "dtcscode").toIntOrNull() ?: 23
            val dtcsPol = get(row, "dtcspolarity").uppercase(Locale.US)
            val txInv = dtcsPol.startsWith("R")
            val rxInv = dtcsPol.endsWith("R")
            val (rxTone, txTone) = when (toneMode) {
                "TONE" -> SquelchTone.None to rTone
                "TSQL" -> cTone to cTone
                "DTCS" -> SquelchTone.Dcs(dtcsCode, rxInv) to SquelchTone.Dcs(dtcsCode, txInv)
                else -> SquelchTone.None to SquelchTone.None
            }

            val scanSkip = get(row, "skip").uppercase(Locale.US) == "S"
            val notes = get(row, "comment")

            if (errors.size == before && index != null) {
                channels.add(
                    ChannelRecord(
                        index = index,
                        name = name,
                        rxHz = rxHz,
                        txHz = txHz,
                        duplex = duplex,
                        offsetHz = offsetHz,
                        power = power,
                        modulation = mod,
                        rxTone = rxTone,
                        txTone = txTone,
                        scanSkip = scanSkip,
                        notes = notes,
                    ).normalized(),
                )
            }
        }
        return ImportResult(RadioCodeplug(channels.sortedBy { it.index }, emptyList()), errors)
    }

    fun exportJson(codeplug: RadioCodeplug): String {
        val sb = StringBuilder()
        sb.appendLine("{")
        sb.appendLine("  \"schema\": \"${jsonEscape(JSON_SCHEMA)}\",")
        sb.appendLine("  \"zones\": [")
        val sortedZones = codeplug.zones.sortedBy { it.id }
        for ((i, zRaw) in sortedZones.withIndex()) {
            val z = zRaw.normalized()
            val comma = if (i < sortedZones.lastIndex) "," else ""
            val chJson = z.channelIndices.joinToString(", ")
            sb.appendLine("    {\"id\": ${z.id}, \"name\": \"${jsonEscape(z.name)}\", \"channels\": [$chJson]}$comma")
        }
        sb.appendLine("  ],")
        sb.appendLine("  \"channels\": [")
        val sortedCh = codeplug.channels.sortedBy { it.index }
        for ((i, cRaw) in sortedCh.withIndex()) {
            val c = cRaw.normalized()
            val comma = if (i < sortedCh.lastIndex) "," else ""
            val zonesJson = c.zoneIds.sorted().joinToString(", ")
            sb.appendLine(
                "    {" +
                    "\"index\": ${c.index}, " +
                    "\"name\": \"${jsonEscape(c.name)}\", " +
                    "\"rxHz\": ${c.rxHz}, " +
                    "\"txHz\": ${c.txHz}, " +
                    "\"duplex\": \"${c.duplex.name}\", " +
                    "\"offsetHz\": ${c.offsetHz}, " +
                    "\"power\": \"${c.power.name}\", " +
                    "\"modulation\": \"${c.modulation.name}\", " +
                    "\"rxTone\": \"${jsonEscape(c.rxTone.format())}\", " +
                    "\"txTone\": \"${jsonEscape(c.txTone.format())}\", " +
                    "\"zoneIds\": [$zonesJson], " +
                    "\"scanSkip\": ${c.scanSkip}, " +
                    "\"step\": ${c.step}, " +
                    "\"squelch\": ${c.squelch}, " +
                    "\"busyLockout\": ${c.busyLockout}, " +
                    "\"reverse\": ${c.reverse}, " +
                    "\"rawFlags\": ${c.rawFlags}, " +
                    "\"tonesByte\": ${c.tonesByte}, " +
                    "\"notes\": \"${jsonEscape(c.notes)}\"" +
                    "}$comma",
            )
        }
        sb.appendLine("  ]")
        sb.appendLine("}")
        return sb.toString()
    }

    @Suppress("UNCHECKED_CAST")
    fun importJson(json: String): ImportResult {
        val errors = mutableListOf<ImportRowError>()
        val root = try {
            MiniJson.parse(json) as? Map<String, Any?>
                ?: return ImportResult(
                    RadioCodeplug(emptyList(), emptyList()),
                    listOf(ImportRowError(1, "root", "Oczekiwano obiektu JSON")),
                )
        } catch (e: Exception) {
            return ImportResult(
                RadioCodeplug(emptyList(), emptyList()),
                listOf(ImportRowError(1, "json", e.message ?: "Błąd składni JSON")),
            )
        }

        val zones = mutableListOf<ZoneRecord>()
        val seenZoneIds = mutableSetOf<Int>()
        val rawZones = root["zones"] as? List<*> ?: emptyList<Any?>()
        rawZones.forEachIndexed { idx, item ->
            val obj = item as? Map<String, Any?>
            if (obj == null) {
                errors.add(ImportRowError(idx + 1, "zones", "Element strefy musi być obiektem"))
                return@forEachIndexed
            }
            val id = (obj["id"] as? Number)?.toInt()
            val name = obj["name"] as? String ?: ""
            if (id == null || id !in ZoneRecord.MIN_ID..ZoneRecord.MAX_ID) {
                errors.add(ImportRowError(idx + 1, "zones.id", "Nieprawidłowe ID strefy: $id"))
                return@forEachIndexed
            }
            if (!seenZoneIds.add(id)) {
                errors.add(ImportRowError(idx + 1, "zones.id", "Duplikat ID strefy: $id"))
                return@forEachIndexed
            }
            if (name.isBlank()) {
                errors.add(ImportRowError(idx + 1, "zones.name", "Pusta nazwa strefy #$id"))
                return@forEachIndexed
            }
            val chIndices = (obj["channels"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() } ?: emptyList()
            zones.add(ZoneRecord(id = id, name = name, channelIndices = chIndices).normalized())
        }

        val channels = mutableListOf<ChannelRecord>()
        val seenCh = mutableSetOf<Int>()
        val rawChannels = root["channels"] as? List<*> ?: emptyList<Any?>()
        rawChannels.forEachIndexed { idx, item ->
            val line = idx + 1
            val obj = item as? Map<String, Any?>
            if (obj == null) {
                errors.add(ImportRowError(line, "channels", "Element kanału musi być obiektem"))
                return@forEachIndexed
            }
            val before = errors.size
            val chIdx = (obj["index"] as? Number)?.toInt()
            if (chIdx == null || chIdx !in ChannelRecord.MIN_INDEX..ChannelRecord.MAX_INDEX) {
                errors.add(ImportRowError(line, "index", "Nieprawidłowy numer kanału: $chIdx"))
            } else if (!seenCh.add(chIdx)) {
                errors.add(ImportRowError(line, "index", "Duplikat numeru kanału: $chIdx"))
            }
            val name = (obj["name"] as? String ?: "").trim()
            if (name.isEmpty()) errors.add(ImportRowError(line, "name", "Pusta nazwa kanału"))
            val rxHz = (obj["rxHz"] as? Number)?.toLong() ?: 0L
            if (rxHz !in ChannelRecord.MIN_FREQ_HZ..ChannelRecord.MAX_FREQ_HZ) {
                errors.add(ImportRowError(line, "rxHz", "RX poza zakresem: $rxHz"))
            }
            val txHz = (obj["txHz"] as? Number)?.toLong() ?: rxHz
            val duplex = parseEnum(obj["duplex"] as? String, Duplex.NONE) {
                errors.add(ImportRowError(line, "duplex", "Nieznany duplex: '$it'"))
            }
            val offsetHz = (obj["offsetHz"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
            val power = parseEnum(obj["power"] as? String, PowerLevel.HIGH) {
                errors.add(ImportRowError(line, "power", "Nieznana moc: '$it'"))
            }
            val mod = parseEnum(obj["modulation"] as? String, Modulation.FM) {
                errors.add(ImportRowError(line, "modulation", "Nieznana modulacja: '$it'"))
            }
            val rxTone = SquelchTone.parse(obj["rxTone"] as? String ?: "").getOrElse {
                errors.add(ImportRowError(line, "rxTone", it.message ?: "Błąd rxTone"))
                SquelchTone.None
            }
            val txTone = SquelchTone.parse(obj["txTone"] as? String ?: "").getOrElse {
                errors.add(ImportRowError(line, "txTone", it.message ?: "Błąd txTone"))
                SquelchTone.None
            }
            val zoneIds = (obj["zoneIds"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() }?.toSet() ?: emptySet()
            val scanSkip = obj["scanSkip"] as? Boolean ?: false
            val step = (obj["step"] as? Number)?.toInt()?.coerceIn(0, 13) ?: ChannelRecord.DEFAULT_STEP
            val squelch = (obj["squelch"] as? Number)?.toInt()?.coerceIn(0, ChannelRecord.SQ_GLOBAL) ?: ChannelRecord.SQ_GLOBAL
            val busyLockout = obj["busyLockout"] as? Boolean ?: false
            val reverse = obj["reverse"] as? Boolean ?: false
            val rawFlags = (obj["rawFlags"] as? Number)?.toInt() ?: 0
            val tonesByte = (obj["tonesByte"] as? Number)?.toInt() ?: 0
            val notes = obj["notes"] as? String ?: ""

            if (errors.size == before && chIdx != null) {
                channels.add(
                    ChannelRecord(
                        index = chIdx,
                        name = name,
                        rxHz = rxHz,
                        txHz = txHz,
                        duplex = duplex,
                        offsetHz = offsetHz,
                        power = power,
                        modulation = mod,
                        rxTone = rxTone,
                        txTone = txTone,
                        zoneIds = zoneIds,
                        scanSkip = scanSkip,
                        notes = notes,
                        step = step,
                        squelch = squelch,
                        busyLockout = busyLockout,
                        reverse = reverse,
                        rawFlags = rawFlags,
                        tonesByte = tonesByte,
                    ).normalized(),
                )
            }
        }

        // If zones didn't list channels explicitly, merge from channel.zoneIds
        val mergedZones = zones.map { z ->
            val fromCh = channels.filter { z.id in it.zoneIds }.map { it.index }
            z.copy(channelIndices = (z.channelIndices + fromCh).distinct().sorted())
        }
        return ImportResult(RadioRepository.hydrateZoneMembership(channels, mergedZones), errors)
    }

    private inline fun <reified E : Enum<E>> parseEnum(
        raw: String?,
        default: E,
        onError: (String) -> Unit,
    ): E {
        if (raw.isNullOrBlank()) return default
        return enumValues<E>().firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
            ?: run {
                onError(raw)
                default
            }
    }

    private fun csvEscape(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else {
            value
        }

    private fun parseCsvLines(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> {
                        currentRow.add(field.toString())
                        field.clear()
                    }
                    '\r' -> {
                        if (i + 1 < text.length && text[i + 1] == '\n') i++
                        currentRow.add(field.toString())
                        field.clear()
                        rows.add(currentRow.toList())
                        currentRow.clear()
                    }
                    '\n' -> {
                        currentRow.add(field.toString())
                        field.clear()
                        rows.add(currentRow.toList())
                        currentRow.clear()
                    }
                    else -> field.append(c)
                }
            }
            i++
        }
        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(field.toString())
            rows.add(currentRow.toList())
        }
        return rows
    }

    private fun jsonEscape(value: String): String = buildString {
        for (c in value) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
            }
        }
    }

    /** Tiny recursive-descent JSON parser (zero external dependencies). */
    private object MiniJson {
        fun parse(src: String): Any? {
            val p = Parser(src)
            val v = p.parseValue()
            p.skipWs()
            if (!p.eof()) throw IllegalArgumentException("Nieoczekiwany znak na pozycji ${p.pos}")
            return v
        }

        private class Parser(private val s: String) {
            var pos = 0
            fun eof(): Boolean = pos >= s.length
            fun skipWs() {
                while (!eof() && s[pos].isWhitespace()) pos++
            }
            fun parseValue(): Any? {
                skipWs()
                if (eof()) throw IllegalArgumentException("Nieoczekiwany koniec JSON")
                return when (s[pos]) {
                    '{' -> parseObject()
                    '[' -> parseArray()
                    '"' -> parseString()
                    't' -> expect("true").let { true }
                    'f' -> expect("false").let { false }
                    'n' -> expect("null").let { null }
                    '-', in '0'..'9' -> parseNumber()
                    else -> throw IllegalArgumentException("Nieoczekiwany znak '${s[pos]}' na pozycji $pos")
                }
            }
            private fun expect(lit: String) {
                if (!s.startsWith(lit, pos)) throw IllegalArgumentException("Oczekiwano '$lit' na pozycji $pos")
                pos += lit.length
            }
            private fun parseObject(): Map<String, Any?> {
                pos++ // '{'
                val map = LinkedHashMap<String, Any?>()
                skipWs()
                if (!eof() && s[pos] == '}') {
                    pos++
                    return map
                }
                while (true) {
                    skipWs()
                    if (eof() || s[pos] != '"') throw IllegalArgumentException("Oczekiwano klucza JSON na pozycji $pos")
                    val key = parseString()
                    skipWs()
                    if (eof() || s[pos] != ':') throw IllegalArgumentException("Oczekiwano ':' na pozycji $pos")
                    pos++
                    map[key] = parseValue()
                    skipWs()
                    if (eof()) throw IllegalArgumentException("Niezamknięty obiekt JSON")
                    when (s[pos]) {
                        ',' -> pos++
                        '}' -> {
                            pos++
                            return map
                        }
                        else -> throw IllegalArgumentException("Oczekiwano ',' lub '}' na pozycji $pos")
                    }
                }
            }
            private fun parseArray(): List<Any?> {
                pos++ // '['
                val list = mutableListOf<Any?>()
                skipWs()
                if (!eof() && s[pos] == ']') {
                    pos++
                    return list
                }
                while (true) {
                    list.add(parseValue())
                    skipWs()
                    if (eof()) throw IllegalArgumentException("Niezamknięta tablica JSON")
                    when (s[pos]) {
                        ',' -> pos++
                        ']' -> {
                            pos++
                            return list
                        }
                        else -> throw IllegalArgumentException("Oczekiwano ',' lub ']' na pozycji $pos")
                    }
                }
            }
            private fun parseString(): String {
                pos++ // '"'
                val sb = StringBuilder()
                while (!eof()) {
                    val c = s[pos++]
                    if (c == '"') return sb.toString()
                    if (c == '\\') {
                        if (eof()) throw IllegalArgumentException("Niepełna sekwencja escape")
                        when (val e = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) throw IllegalArgumentException("Niepełna sekwencja \\u")
                                sb.append(s.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Nieznany escape '\\$e'")
                        }
                    } else {
                        sb.append(c)
                    }
                }
                throw IllegalArgumentException("Niezamknięty ciąg znaków JSON")
            }
            private fun parseNumber(): Number {
                val start = pos
                if (s[pos] == '-') pos++
                while (!eof() && s[pos].isDigit()) pos++
                var isFloat = false
                if (!eof() && s[pos] == '.') {
                    isFloat = true
                    pos++
                    while (!eof() && s[pos].isDigit()) pos++
                }
                if (!eof() && (s[pos] == 'e' || s[pos] == 'E')) {
                    isFloat = true
                    pos++
                    if (!eof() && (s[pos] == '+' || s[pos] == '-')) pos++
                    while (!eof() && s[pos].isDigit()) pos++
                }
                val raw = s.substring(start, pos)
                return if (isFloat) raw.toDouble() else raw.toLong()
            }
        }
    }
}
