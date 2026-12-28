package com.rt950pro.repo

import java.util.Locale

enum class Duplex { NONE, PLUS, MINUS, SPLIT }

enum class Modulation(val wireId: Int, val isNarrow: Boolean = false) {
    FM(0, false),
    NFM(1, true),
    AM(2, false),
    USB(3, false),
    LSB(4, false),
    CW(5, false),
    WFM(6, false),
    NAM(7, true);

    companion object {
        fun fromWire(modeId: Int, narrow: Boolean): Modulation = when (modeId) {
            0 -> if (narrow) NFM else FM
            1 -> NFM
            2 -> AM
            3 -> USB
            4 -> LSB
            5 -> CW
            6 -> WFM
            7 -> NAM
            else -> FM
        }
    }
}

enum class PowerLevel { LOW, MID, HIGH }

enum class RecordKind { CHANNEL, ZONE }

sealed interface SquelchTone {
    data object None : SquelchTone

    /** CTCSS tone stored as tenths of Hz (e.g. 885 == 88.5 Hz). */
    data class Ctcss(val tenthsHz: Int) : SquelchTone {
        init {
            require(tenthsHz in 600..2600) { "CTCSS out of range: $tenthsHz" }
        }
    }

    /** DCS code (e.g. 23 -> D023N or D023I). */
    data class Dcs(val code: Int, val inverted: Boolean = false) : SquelchTone {
        init {
            require(code in 1..777) { "DCS out of range: $code" }
        }
    }

    fun format(): String = when (this) {
        None -> ""
        is Ctcss -> String.format(Locale.US, "%d.%d", tenthsHz / 10, tenthsHz % 10)
        is Dcs -> String.format(Locale.US, "D%03d%s", code, if (inverted) "I" else "N")
    }

    companion object {
        fun parse(raw: String): Result<SquelchTone> {
            val s = raw.trim().uppercase(Locale.US)
            if (s.isEmpty() || s == "NONE" || s == "OFF" || s == "-") return Result.success(None)
            if (s.startsWith("D")) {
                val inverted = s.endsWith("I")
                val digits = s.drop(1).trimEnd('N', 'I')
                val code = digits.toIntOrNull()
                    ?: return Result.failure(IllegalArgumentException("Invalid DCS code: '$raw'"))
                if (code !in 1..777) {
                    return Result.failure(IllegalArgumentException("DCS code out of range 001–777: '$raw'"))
                }
                return Result.success(Dcs(code, inverted))
            }
            val normalized = s.removeSuffix("HZ").trim().replace(',', '.')
            val hz = normalized.toDoubleOrNull()
                ?: return Result.failure(IllegalArgumentException("Invalid CTCSS tone: '$raw'"))
            val tenths = Math.round(hz * 10.0).toInt()
            if (tenths !in 600..2600) {
                return Result.failure(IllegalArgumentException("CTCSS tone out of range 60.0–260.0 Hz: '$raw'"))
            }
            return Result.success(Ctcss(tenths))
        }
    }
}

data class ChannelRecord(
    val index: Int,
    val name: String,
    val rxHz: Long,
    val txHz: Long = rxHz,
    val duplex: Duplex = Duplex.NONE,
    val offsetHz: Long = 0L,
    val power: PowerLevel = PowerLevel.HIGH,
    val modulation: Modulation = Modulation.FM,
    val rxTone: SquelchTone = SquelchTone.None,
    val txTone: SquelchTone = SquelchTone.None,
    val zoneIds: Set<Int> = emptySet(),
    val scanSkip: Boolean = false,
    val notes: String = "",
    // Optional Ferrite wire fields preserved on round-trip
    val step: Int = DEFAULT_STEP,
    val squelch: Int = SQ_GLOBAL,
    val busyLockout: Boolean = false,
    val reverse: Boolean = false,
    val rawFlags: Int = 0,
    val tonesByte: Int = 0,
) {
    fun normalized(): ChannelRecord {
        val cleanName = name.trim().take(MAX_NAME_LEN)
        val computedTx = when (duplex) {
            Duplex.NONE -> rxHz
            Duplex.PLUS -> rxHz + kotlin.math.abs(offsetHz)
            Duplex.MINUS -> (rxHz - kotlin.math.abs(offsetHz)).coerceAtLeast(0L)
            Duplex.SPLIT -> txHz
        }
        val computedOffset = when (duplex) {
            Duplex.NONE -> 0L
            Duplex.PLUS, Duplex.MINUS -> kotlin.math.abs(offsetHz)
            Duplex.SPLIT -> kotlin.math.abs(txHz - rxHz)
        }
        return copy(
            name = cleanName,
            txHz = computedTx,
            offsetHz = computedOffset,
        )
    }

    companion object {
        const val MIN_INDEX: Int = 1
        const val MAX_INDEX: Int = 4000
        const val MAX_NAME_LEN: Int = 16
        const val MIN_FREQ_HZ: Long = 100_000L
        const val MAX_FREQ_HZ: Long = 1_300_000_000L
        const val DEFAULT_STEP: Int = 10 // 12.5 kHz in Ferrite STEPS
        const val SQ_GLOBAL: Int = 10
        val STEP_KHZ_LABELS: List<String> = listOf(
            "0.01", "0.1", "1.0", "2.5", "5.0", "6.25", "8.33", "9.0", "10.0",
            "12.5", "15.0", "20.0", "25.0", "50.0",
        )
    }
}

data class ZoneRecord(
    val id: Int,
    val name: String,
    val channelIndices: List<Int> = emptyList(),
    // Optional Ferrite ZoneCfg fields preserved on round-trip
    val scanAll: Boolean = true,
    val shown: Boolean = true,
    val byDistance: Boolean = false,
    val resume: Int = 0,
    val dwell: Int = 255,
    val priorityChannels: List<Int?> = listOf(null, null),
) {
    fun normalized(): ZoneRecord = copy(
        name = name.trim().take(MAX_NAME_LEN),
        channelIndices = channelIndices.filter { it in ChannelRecord.MIN_INDEX..ChannelRecord.MAX_INDEX }.distinct().sorted(),
    )

    companion object {
        const val MIN_ID: Int = 1
        const val MAX_ID: Int = 512
        const val MAX_NAME_LEN: Int = 16
        const val MAX_CHANNELS_PER_ZONE: Int = 256
    }
}

data class RadioCodeplug(
    val channels: List<ChannelRecord>,
    val zones: List<ZoneRecord>,
)

data class FieldMismatch(
    val field: String,
    val expected: String,
    val actual: String,
)

data class RecordDiff(
    val kind: RecordKind,
    val index: Int,
    val name: String,
    val mismatches: List<FieldMismatch>,
)

data class VerifyReport(
    val totalChecked: Int,
    val matched: Int,
    val diffs: List<RecordDiff>,
) {
    val isOk: Boolean get() = diffs.isEmpty()
    val mismatchedChannelIndices: Set<Int>
        get() = diffs.filter { it.kind == RecordKind.CHANNEL }.map { it.index }.toSet()
    val mismatchedZoneIds: Set<Int>
        get() = diffs.filter { it.kind == RecordKind.ZONE }.map { it.index }.toSet()
}

enum class TxStage {
    IDLE,
    BEGIN,
    WRITE_CHANNELS,
    WRITE_ZONES,
    END_COMMIT,
    ROLLBACK,
    VERIFY_READ,
    DONE,
    FAILED,
    CANCELLED,
}

data class TransferTelemetry(
    val processed: Int,
    val total: Int,
    val currentRateChPerSec: Double,
    val avgRateChPerSec: Double,
    val elapsedMs: Long,
    val etaMs: Long?,
    val errorCount: Int,
    val bytesTransferred: Long,
    val framesTransferred: Int,
)

data class TransferStats(
    val succeededCount: Int = 0,
    val failedCount: Int = 0,
    val errorCount: Int = 0,
    val durationMs: Long = 0L,
    val avgChPerSec: Double = 0.0,
    val peakChPerSec: Double = 0.0,
    val bytesTransferred: Long = 0L,
    val framesTransferred: Int = 0,
    val timestampMs: Long = 0L,
)

data class TransactionProgress(
    val stage: TxStage,
    val current: Int,
    val total: Int,
    val message: String,
    val telemetry: TransferTelemetry? = null,
)

data class WriteResult(
    val ok: Boolean,
    val committed: Boolean,
    val rolledBack: Boolean,
    val writtenChannels: Int,
    val writtenZones: Int,
    val verifyReport: VerifyReport?,
    val errorMessage: String? = null,
    val failedChannels: Int = 0,
    val stats: TransferStats? = null,
)

class UnsupportedOverBleException(
    val feature: String,
    message: String,
) : Exception(message)

/** Snapshot of exact READ_MANY query parameters for diagnostics and UI display. */
data class ReadManyDiagnostics(
    val what: Int,
    val whatName: String,
    val startIndex: Int,
    val count: Int,
    val chunkSize: Int,
    val maxPayload: Int,
    val layoutOwn: Int? = null,
    val layoutFound: Int? = null,
    val listsGen: ULong? = null,
    val payloadHex: String = "",
    val responseHex: String = "",
    val statusName: String = "",
    val usedCount: Int? = null,
    val attemptedChunks: List<Int> = emptyList(),
    val triedZeroBased: Boolean = false,
) {
    fun shortSummary(): String = buildString {
        append("what=").append(whatName).append('(').append(what).append(')')
        append(" start=").append(startIndex)
        append(" count=").append(count)
        append(" chunk=").append(chunkSize)
        if (usedCount != null) {
            append(" used=").append(usedCount)
        }
        if (layoutOwn != null || layoutFound != null) {
            append(" layout=").append(layoutOwn ?: "?").append('/').append(layoutFound ?: "?")
        }
        if (listsGen != null) {
            append(" gen=").append(listsGen)
        }
        if (triedZeroBased) {
            append(" zeroBasedProbe=true")
        }
    }
}

class ReadManyException(
    val statusCode: String,
    message: String,
    val diagnostics: ReadManyDiagnostics,
) : Exception(message)

data class ImportRowError(
    val line: Int,
    val field: String,
    val reason: String,
)

data class ImportResult(
    val codeplug: RadioCodeplug,
    val errors: List<ImportRowError>,
) {
    val hasErrors: Boolean get() = errors.isNotEmpty()
}

fun formatMhz(hz: Long): String =
    String.format(Locale.US, "%.4f", hz / 1_000_000.0)

fun parseMhzToHz(raw: String): Result<Long> {
    val normalized = raw.trim().replace(',', '.')
    val value = normalized.toDoubleOrNull()
        ?: return Result.failure(IllegalArgumentException("Invalid frequency (MHz): '$raw'"))
    val hz = Math.round(value * 1_000_000.0)
    if (hz < ChannelRecord.MIN_FREQ_HZ || hz > ChannelRecord.MAX_FREQ_HZ) {
        return Result.failure(IllegalArgumentException("Frequency out of range 0.1–1300 MHz: '$raw'"))
    }
    return Result.success(hz)
}
