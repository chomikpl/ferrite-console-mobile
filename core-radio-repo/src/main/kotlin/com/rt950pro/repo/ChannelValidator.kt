package com.rt950pro.repo

/**
 * Severity of a pre-write / configuration validation finding.
 */
enum class ValidationSeverity { ERROR, WARNING }

/**
 * A single validation issue pinpointing exact record kind, 1-based UI index, field, and reason.
 */
data class ValidationIssue(
    val kind: RecordKind,
    val index: Int,
    val recordName: String,
    val field: String,
    val severity: ValidationSeverity,
    val message: String,
) {
    fun format(): String = "${kind.name} #$index (${recordName.ifBlank { "<empty>" }}) [$field]: $message"
}

/**
 * Result of validating a codeplug against real Ferrite Link Protocol v1 wire rules.
 */
data class ValidationReport(
    val issues: List<ValidationIssue>,
) {
    val errors: List<ValidationIssue> get() = issues.filter { it.severity == ValidationSeverity.ERROR }
    val warnings: List<ValidationIssue> get() = issues.filter { it.severity == ValidationSeverity.WARNING }
    val isValid: Boolean get() = errors.isEmpty()

    fun summary(maxItems: Int = 5): String {
        val list = if (errors.isNotEmpty()) errors else warnings
        if (list.isEmpty()) return "OK"
        val head = list.take(maxItems).joinToString("; ") { it.format() }
        val extra = if (list.size > maxItems) " (+${list.size - maxItems} more)" else ""
        return head + extra
    }
}

/**
 * Strict Ferrite Link Protocol v1 validator catching invalid channels/zones *before* opening
 * a `BEGIN` write session on the radio.
 */
object ChannelValidator {
    /** Maximum signed 32-bit offset in 10 Hz units (~21.47 GHz). */
    private const val MAX_OFFSET_10HZ: Long = Int.MAX_VALUE.toLong()
    private const val HF_FM_MIN_HZ: Long = 18_000_000L
    private val HF_MODULATIONS = setOf(Modulation.AM, Modulation.USB, Modulation.LSB, Modulation.CW)

    fun validateForWrite(
        channels: List<ChannelRecord>,
        zones: List<ZoneRecord>,
    ): ValidationReport {
        val issues = mutableListOf<ValidationIssue>()
        val zoneIdsSeen = HashSet<Int>()

        if (channels.size > RadioWireCodec.MAX_CHANNELS) {
            issues += ValidationIssue(
                RecordKind.CHANNEL, 0, "", "count", ValidationSeverity.ERROR,
                "Channel count ${channels.size} exceeds the hard limit of ${RadioWireCodec.MAX_CHANNELS}",
            )
        }
        if (zones.size > RadioWireCodec.MAX_ZONES) {
            issues += ValidationIssue(
                RecordKind.ZONE, 0, "", "count", ValidationSeverity.ERROR,
                "Zone count ${zones.size} exceeds the hard limit of ${RadioWireCodec.MAX_ZONES}",
            )
        }

        for (raw in zones) {
            val z = raw.normalized()
            if (z.id !in ZoneRecord.MIN_ID..ZoneRecord.MAX_ID) {
                issues += ValidationIssue(
                    RecordKind.ZONE, z.id, z.name, "id", ValidationSeverity.ERROR,
                    "Zone ID must be ${ZoneRecord.MIN_ID}..${ZoneRecord.MAX_ID}",
                )
            }
            if (!zoneIdsSeen.add(z.id)) {
                issues += ValidationIssue(
                    RecordKind.ZONE, z.id, z.name, "id", ValidationSeverity.ERROR,
                    "Duplicate zone ID #${z.id}",
                )
            }
            if (raw.name.trim().length > ZoneRecord.MAX_NAME_LEN) {
                issues += ValidationIssue(
                    RecordKind.ZONE, z.id, z.name, "name", ValidationSeverity.WARNING,
                    "Name exceeds ${ZoneRecord.MAX_NAME_LEN} chars and will be truncated",
                )
            }
            if (z.name.any { it.code !in 0x20..0x7E }) {
                issues += ValidationIssue(
                    RecordKind.ZONE, z.id, z.name, "name", ValidationSeverity.WARNING,
                    "Non-ASCII characters will be replaced with '-'",
                )
            }
            if (z.resume !in 0..12) {
                issues += ValidationIssue(
                    RecordKind.ZONE, z.id, z.name, "resume", ValidationSeverity.ERROR,
                    "Resume must be 0..12 (got ${z.resume})",
                )
            }
            if (z.dwell !in 0..255) {
                issues += ValidationIssue(
                    RecordKind.ZONE, z.id, z.name, "dwell", ValidationSeverity.ERROR,
                    "Dwell must be 0..255 (got ${z.dwell})",
                )
            }
            z.priorityChannels.forEachIndexed { slot, chIdx ->
                if (chIdx != null && chIdx !in ChannelRecord.MIN_INDEX..ChannelRecord.MAX_INDEX) {
                    issues += ValidationIssue(
                        RecordKind.ZONE, z.id, z.name, "priority[$slot]", ValidationSeverity.ERROR,
                        "Priority channel #$chIdx out of range ${ChannelRecord.MIN_INDEX}..${ChannelRecord.MAX_INDEX}",
                    )
                }
            }
        }

        val chIndicesSeen = HashSet<Int>()
        val zoneMemberCounts = HashMap<Int, Int>()

        for (raw in channels) {
            val ch = raw.normalized()
            if (ch.index !in ChannelRecord.MIN_INDEX..ChannelRecord.MAX_INDEX) {
                issues += ValidationIssue(
                    RecordKind.CHANNEL, ch.index, ch.name, "index", ValidationSeverity.ERROR,
                    "Channel index must be ${ChannelRecord.MIN_INDEX}..${ChannelRecord.MAX_INDEX}",
                )
            }
            if (!chIndicesSeen.add(ch.index)) {
                issues += ValidationIssue(
                    RecordKind.CHANNEL, ch.index, ch.name, "index", ValidationSeverity.ERROR,
                    "Duplicate channel index #${ch.index}",
                )
            }
            if (raw.name.trim().length > ChannelRecord.MAX_NAME_LEN) {
                issues += ValidationIssue(
                    RecordKind.CHANNEL, ch.index, ch.name, "name", ValidationSeverity.WARNING,
                    "Name exceeds ${ChannelRecord.MAX_NAME_LEN} chars and will be truncated",
                )
            }
            if (ch.name.any { it.code !in 0x20..0x7E }) {
                issues += ValidationIssue(
                    RecordKind.CHANNEL, ch.index, ch.name, "name", ValidationSeverity.WARNING,
                    "Non-ASCII characters will be replaced with '-'",
                )
            }
            if (ch.rxHz !in ChannelRecord.MIN_FREQ_HZ..ChannelRecord.MAX_FREQ_HZ) {
                issues += ValidationIssue(
                    RecordKind.CHANNEL, ch.index, ch.name, "rxHz", ValidationSeverity.ERROR,
                    "RX frequency ${formatMhz(ch.rxHz)} MHz outside ${formatMhz(ChannelRecord.MIN_FREQ_HZ)}–${formatMhz(ChannelRecord.MAX_FREQ_HZ)} MHz",
                )
            } else if (ch.rxHz < HF_FM_MIN_HZ && ch.modulation !in HF_MODULATIONS) {
                issues += ValidationIssue(
                    RecordKind.CHANNEL, ch.index, ch.name, "modulation", ValidationSeverity.ERROR,
                    "HF channels below 18 MHz require AM, USB, LSB, or CW (got ${ch.modulation.name})",
                )
            }
            when (ch.duplex) {
                Duplex.NONE -> Unit
                Duplex.PLUS, Duplex.MINUS -> {
                    val off10 = ch.offsetHz / 10L
                    if (off10 < 0L || off10 > MAX_OFFSET_10HZ) {
                        issues += ValidationIssue(
                            RecordKind.CHANNEL, ch.index, ch.name, "offsetHz", ValidationSeverity.ERROR,
                            "Offset ${formatMhz(ch.offsetHz)} MHz exceeds wire i32 limit",
                        )
                    }
                    if (ch.duplex == Duplex.MINUS && ch.txHz < ChannelRecord.MIN_FREQ_HZ) {
                        issues += ValidationIssue(
                            RecordKind.CHANNEL, ch.index, ch.name, "txHz", ValidationSeverity.ERROR,
                            "Negative/low TX frequency ${formatMhz(ch.txHz)} MHz after minus offset",
                        )
                    }
                    if (ch.duplex == Duplex.PLUS && ch.txHz > ChannelRecord.MAX_FREQ_HZ) {
                        issues += ValidationIssue(
                            RecordKind.CHANNEL, ch.index, ch.name, "txHz", ValidationSeverity.ERROR,
                            "TX frequency ${formatMhz(ch.txHz)} MHz exceeds max after plus offset",
                        )
                    }
                }
                Duplex.SPLIT -> {
                    if (ch.txHz !in ChannelRecord.MIN_FREQ_HZ..ChannelRecord.MAX_FREQ_HZ) {
                        issues += ValidationIssue(
                            RecordKind.CHANNEL, ch.index, ch.name, "txHz", ValidationSeverity.ERROR,
                            "Split TX frequency ${formatMhz(ch.txHz)} MHz outside valid range",
                        )
                    }
                }
            }
            if (ch.step !in 0..13) {
                issues += ValidationIssue(
                    RecordKind.CHANNEL, ch.index, ch.name, "step", ValidationSeverity.ERROR,
                    "Step index ${ch.step} out of range 0..13",
                )
            }
            if (ch.squelch !in 0..ChannelRecord.SQ_GLOBAL) {
                issues += ValidationIssue(
                    RecordKind.CHANNEL, ch.index, ch.name, "squelch", ValidationSeverity.ERROR,
                    "Squelch ${ch.squelch} out of range 0..${ChannelRecord.SQ_GLOBAL}",
                )
            }
            validateTone(ch, ch.rxTone, "rxTone", issues)
            validateTone(ch, ch.txTone, "txTone", issues)

            if (ch.zoneIds.size > 1) {
                issues += ValidationIssue(
                    RecordKind.CHANNEL, ch.index, ch.name, "zoneIds", ValidationSeverity.WARNING,
                    "Ferrite v1 stores one zone per channel; only #${ch.zoneIds.min()} will be written",
                )
            }
            val primaryZone = ch.zoneIds.minOrNull()
            if (primaryZone != null) {
                if (primaryZone !in ZoneRecord.MIN_ID..ZoneRecord.MAX_ID) {
                    issues += ValidationIssue(
                        RecordKind.CHANNEL, ch.index, ch.name, "zone", ValidationSeverity.ERROR,
                        "Zone ID #$primaryZone out of range ${ZoneRecord.MIN_ID}..${ZoneRecord.MAX_ID}",
                    )
                } else {
                    if (zoneIdsSeen.isNotEmpty() && primaryZone !in zoneIdsSeen) {
                        issues += ValidationIssue(
                            RecordKind.CHANNEL, ch.index, ch.name, "zone", ValidationSeverity.WARNING,
                            "Channel references zone #$primaryZone which is not in the write set",
                        )
                    }
                    zoneMemberCounts[primaryZone] = (zoneMemberCounts[primaryZone] ?: 0) + 1
                }
            }
        }

        for ((zId, count) in zoneMemberCounts) {
            if (count > ZoneRecord.MAX_CHANNELS_PER_ZONE) {
                issues += ValidationIssue(
                    RecordKind.ZONE, zId, "Zone $zId", "members", ValidationSeverity.ERROR,
                    "Zone has $count channels; hard limit is ${ZoneRecord.MAX_CHANNELS_PER_ZONE}",
                )
            }
        }

        return ValidationReport(issues)
    }

    private fun validateTone(
        ch: ChannelRecord,
        tone: SquelchTone,
        field: String,
        issues: MutableList<ValidationIssue>,
    ) {
        if (tone is SquelchTone.Dcs) {
            val h = (tone.code / 100) % 10
            val t = (tone.code / 10) % 10
            val o = tone.code % 10
            if (h > 7 || t > 7 || o > 7) {
                issues += ValidationIssue(
                    RecordKind.CHANNEL, ch.index, ch.name, field, ValidationSeverity.ERROR,
                    "DCS code ${tone.format()} contains non-octal digit (each digit must be 0–7)",
                )
            }
        }
    }
}
